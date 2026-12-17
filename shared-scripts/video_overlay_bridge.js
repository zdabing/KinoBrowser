(function () {
    'use strict';
    if (window.__zbrowserOverlayBridgeInstalled) return;
    window.__zbrowserOverlayBridgeInstalled = true;

    const IS_TOP = (function () { try { return window.top === window.self; } catch (_) { return false; } })();
    const __videoCmdToken = typeof window.__zbVideoCmdToken === 'string' ? window.__zbVideoCmdToken : '';
    try { delete window.__zbVideoCmdToken; } catch (_) {}
    const SAFE_IFRAME_ACTIONS = {
        enterFullscreen: 1,
        exitFullscreen: 1,
        togglePlay: 1,
        play: 1,
        pause: 1,
        seekTo: 1,
        seekBy: 1,
        setSpeed: 1,
        setAspect: 1,
        setLoop: 1
    };
    // A "real" video must be at least this big on screen (CSS px). Filters ad pixels, hidden preloaders,
    // background loops and 0x0 placeholders that used to make the floating bar pop up with no video.
    const MIN_VIDEO_W = 120;
    const MIN_VIDEO_H = 68;
    const CHILD_STALE_MS = 6000;

    let lastSentAt = 0;
    let lastSignature = '';
    let lastGeomSignature = '';
    let lastEmittedBuffering = false;
    let hadVideoLast = false;
    // iframe element -> { payload, at }
    const childReports = new Map();
    const trackedShadowRoots = [];
    const videoTelemetry = new WeakMap();

    function getTelemetry(v) {
        let st = videoTelemetry.get(v);
        if (!st) {
            st = { waitingSince: 0, waitingTime: 0, lastTime: v ? (v.currentTime || 0) : 0, lastAdvanceAt: 0, seekTimer: 0 };
            if (v) videoTelemetry.set(v, st);
        }
        return st;
    }

    function computeIsBuffering(v) {
        if (!v || v.paused || v.ended) return false;
        const st = getTelemetry(v);
        const now = Date.now();
        const curTime = Number.isFinite(v.currentTime) ? v.currentTime : 0;
        if (st.lastAdvanceAt > 0 && (now - st.lastAdvanceAt) < 1200 && Math.abs(curTime - st.waitingTime) > 0.05) {
            return false;
        }
        if (st.waitingSince > 0 && (now - st.waitingSince) >= 280) {
            return true;
        }
        if (v.readyState < 2 && (st.lastAdvanceAt === 0 || (now - st.lastAdvanceAt) > 1000)) {
            return true;
        }
        return false;
    }

    // Fullscreen state for rotation / site-script re-assertion & clean restoration
    let fsActive = false;
    let fsTargetEl = null;
    let fsIsVideo = false;
    let fsAspectFit = 'contain';
    let fsReassertTimers = [];

    // Track open ShadowRoots created after document_start so custom video players are never invisible.
    try {
        const origAttachShadow = Element.prototype && Element.prototype.attachShadow;
        if (typeof origAttachShadow === 'function') {
            Element.prototype.attachShadow = function (init) {
                const sr = origAttachShadow.call(this, init);
                if (sr && init && init.mode === 'open') {
                    trackedShadowRoots.push(sr);
                }
                return sr;
            };
        }
    } catch (_) {}

    function getLiveShadowRoots() {
        for (let i = trackedShadowRoots.length - 1; i >= 0; i--) {
            const sr = trackedShadowRoots[i];
            if (!sr || !sr.host || !sr.host.isConnected) {
                trackedShadowRoots.splice(i, 1);
            }
        }
        return trackedShadowRoots;
    }

    function queryAllDeep(tagName, forceScanDom) {
        const out = [];
        const seen = new Set();
        const addAll = function (list) {
            if (!list) return;
            for (let i = 0; i < list.length; i++) {
                const el = list[i];
                if (!seen.has(el)) {
                    seen.add(el);
                    out.push(el);
                }
            }
        };
        try {
            addAll(document.getElementsByTagName(tagName));
        } catch (_) {}
        const roots = getLiveShadowRoots();
        for (let i = 0; i < roots.length; i++) {
            try { addAll(roots[i].querySelectorAll(tagName)); } catch (_) {}
        }
        if (forceScanDom && out.length === 0 && document.documentElement) {
            const scan = function (root, depth) {
                if (!root || depth > 6) return;
                try {
                    const all = root.querySelectorAll('*');
                    for (let i = 0; i < all.length; i++) {
                        const sr = all[i].shadowRoot;
                        if (sr) {
                            addAll(sr.querySelectorAll(tagName));
                            scan(sr, depth + 1);
                        }
                    }
                } catch (_) {}
            };
            scan(document, 0);
        }
        return out;
    }

    function viewportSize() {
        const de = document.documentElement;
        return {
            w: Math.round(window.innerWidth || (de && de.clientWidth) || 0),
            h: Math.round(window.innerHeight || (de && de.clientHeight) || 0)
        };
    }

    function isRenderedVideo(v, rect) {
        if (!v || !v.isConnected) return false;
        if (rect.width < MIN_VIDEO_W || rect.height < MIN_VIDEO_H) return false;
        try {
            const st = window.getComputedStyle(v);
            if (st.display === 'none' || st.visibility === 'hidden' || Number(st.opacity) === 0) return false;
        } catch (_) {}
        // A video with no source at all and never started is just a placeholder.
        if (!v.currentSrc && !v.src && !v.querySelector('source') && v.readyState === 0) return false;
        return true;
    }

    function pickPrimaryVideo() {
        const fsVideo = fsTargetEl && fsIsVideo && fsTargetEl.isConnected
            ? fsTargetEl
            : queryAllDeep('video', false).find(function (el) { return el.classList && el.classList.contains('__zb_fs_active'); });
        if (fsVideo && fsVideo.isConnected) return fsVideo;
        const videos = queryAllDeep('video', false);
        if (!videos.length) return null;
        let best = null;
        let bestScore = -1;
        for (let i = 0; i < videos.length; i++) {
            const v = videos[i];
            const rect = v.getBoundingClientRect();
            if (!isRenderedVideo(v, rect)) continue;
            const area = rect.width * rect.height;
            const playingBonus = (!v.paused && !v.ended) ? 1e9 : 0;
            const startedBonus = (v.currentTime > 0 || v.readyState >= 2) ? 1e8 : 0;
            const score = playingBonus + startedBonus + area;
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    /**
     * Fullscreen target: prefer rendered main feature (> 90s) over short pre-roll ads.
     * Fallback to an offscreen/styled playing <video> with a source only when allowUnrendered is true.
     */
    function pickFullscreenVideo(allowUnrendered) {
        const videos = queryAllDeep('video', true);
        let best = null;
        let bestScore = -1;
        for (let i = 0; i < videos.length; i++) {
            const v = videos[i];
            const rect = v.getBoundingClientRect();
            if (!isRenderedVideo(v, rect)) continue;
            const dur = Number.isFinite(v.duration) ? v.duration : (v.duration === Infinity ? 1e6 : 0);
            const featureBonus = dur > 90 ? 2e9 : 0;
            const playingBonus = (!v.paused && !v.ended) ? 1e9 : 0;
            const score = featureBonus + playingBonus + rect.width * rect.height;
            if (score > bestScore) { bestScore = score; best = v; }
        }
        if (best) return best;
        const primary = pickPrimaryVideo();
        if (primary) return primary;
        if (!allowUnrendered) return null;

        let fallback = null;
        let fallbackScore = -1;
        for (let i = 0; i < videos.length; i++) {
            const v = videos[i];
            if (!v || !v.isConnected) continue;
            const hasSrc = Boolean(v.currentSrc || v.src || v.querySelector('source') || v.readyState > 0);
            if (!hasSrc) continue;
            const dur = Number.isFinite(v.duration) ? v.duration : (v.duration === Infinity ? 1e6 : 0);
            const featureBonus = dur > 90 ? 2e9 : 0;
            const playingBonus = (!v.paused && !v.ended) ? 1e9 : 0;
            const readyBonus = v.readyState >= 2 ? 1e8 : 0;
            const score = featureBonus + playingBonus + readyBonus;
            if (score > fallbackScore) { fallbackScore = score; fallback = v; }
        }
        return fallback;
    }

    function pickFullscreenIframe(preferReportedOnly) {
        const now = Date.now();
        let bestReported = null;
        let bestReportedScore = -1;
        childReports.forEach(function (entry, frameEl) {
            if (!frameEl || !frameEl.isConnected || now - entry.at > CHILD_STALE_MS || !entry.payload || !entry.payload.hasVideo) {
                return;
            }
            if (frameEl.classList && frameEl.classList.contains('__zb_ad_collapsed')) return;
            const s = scorePayload(entry.payload);
            if (s > bestReportedScore) {
                bestReportedScore = s;
                bestReported = frameEl;
            }
        });
        if (bestReported || preferReportedOnly) return bestReported;

        const frames = queryAllDeep('iframe', true);
        let best = null;
        let bestScore = -1;
        for (let i = 0; i < frames.length; i++) {
            const f = frames[i];
            if (!f || !f.isConnected) continue;
            if (f.classList && f.classList.contains('__zb_ad_collapsed')) continue;
            let r;
            try { r = f.getBoundingClientRect(); } catch (_) { continue; }
            if (r.width < 160 || r.height < 90) continue;
            const area = Math.max(0, r.width) * Math.max(0, r.height);
            const meta = (f.id || '') + ' ' + (f.className || '') + ' ' + (f.src || '');
            const bonus = (f.hasAttribute('allowfullscreen') || f.hasAttribute('webkitallowfullscreen') || /player|video|embed|play/i.test(meta)) ? 1e8 : 0;
            const score = bonus + area;
            if (score > bestScore) { bestScore = score; best = f; }
        }
        return best;
    }

    const FS_CSS_TEXT =
        'video.__zb_fs_active{position:fixed!important;inset:0!important;top:0!important;left:0!important;right:0!important;bottom:0!important;width:100%!important;height:100%!important;max-width:none!important;max-height:none!important;min-width:100%!important;min-height:100%!important;margin:0!important;padding:0!important;transform:none!important;z-index:2147483647!important;background:#000!important;visibility:visible!important;opacity:1!important;display:block!important;object-fit:var(--zb-fit,contain)!important;}' +
        'video.__zb_fs_active::-webkit-media-controls{display:none!important;}' +
        'iframe.__zb_fs_frame{position:fixed!important;inset:0!important;top:0!important;left:0!important;right:0!important;bottom:0!important;width:100%!important;height:100%!important;max-width:none!important;max-height:none!important;min-width:100%!important;min-height:100%!important;margin:0!important;padding:0!important;border:0!important;transform:none!important;z-index:2147483647!important;background:#000!important;visibility:visible!important;opacity:1!important;display:block!important;}' +
        '.__zb_fs_ancestor{transform:none!important;filter:none!important;backdrop-filter:none!important;-webkit-backdrop-filter:none!important;perspective:none!important;contain:none!important;container-type:normal!important;container:none!important;content-visibility:visible!important;isolation:auto!important;will-change:auto!important;overflow:visible!important;clip-path:none!important;mask:none!important;-webkit-mask:none!important;z-index:2147483647!important;opacity:1!important;visibility:visible!important;}' +
        'html.__zb_fs_lock,body.__zb_fs_lock{overflow:hidden!important;width:100vw!important;height:100vh!important;height:100dvh!important;margin:0!important;padding:0!important;background:#000!important;}' +
        'body.__zb_fs_lock>*:not(.__zb_fs_ancestor):not(.__zb_fs_frame):not(.__zb_fs_active){visibility:hidden!important;pointer-events:none!important;}';

    function ensureFsStyleInContainer(container) {
        if (!container || typeof container.querySelector !== 'function') return;
        try {
            if (container.querySelector('#__zb_fs_style')) return;
            const st = document.createElement('style');
            st.id = '__zb_fs_style';
            st.textContent = FS_CSS_TEXT;
            container.appendChild(st);
        } catch (_) {}
    }

    function ensureFsStyles(targetEl) {
        ensureFsStyleInContainer(document.head || document.documentElement);
        let root = targetEl && targetEl.getRootNode ? targetEl.getRootNode() : null;
        while (root && root !== document) {
            ensureFsStyleInContainer(root);
            const host = root.host;
            root = host && host.getRootNode ? host.getRootNode() : null;
        }
    }

    function walkAncestorsDeep(el, cb) {
        let cur = el;
        while (cur) {
            let next = cur.parentElement;
            if (!next) {
                const root = cur.getRootNode ? cur.getRootNode() : null;
                if (root && root !== document && root.host) {
                    next = root.host;
                }
            }
            if (!next || next === document.documentElement) break;
            cb(next);
            cur = next;
        }
    }

    function applyFullscreenInlineStyles(el, isVideo) {
        if (!el || !el.style) return;
        if (typeof el.__zbOrigCssText !== 'string') {
            el.__zbOrigCssText = el.getAttribute('style') || '';
        }
        try {
            const s = el.style;
            s.setProperty('position', 'fixed', 'important');
            s.setProperty('inset', '0', 'important');
            s.setProperty('top', '0', 'important');
            s.setProperty('left', '0', 'important');
            s.setProperty('right', '0', 'important');
            s.setProperty('bottom', '0', 'important');
            s.setProperty('width', '100%', 'important');
            s.setProperty('height', '100%', 'important');
            s.setProperty('max-width', 'none', 'important');
            s.setProperty('max-height', 'none', 'important');
            s.setProperty('min-width', '100%', 'important');
            s.setProperty('min-height', '100%', 'important');
            s.setProperty('margin', '0', 'important');
            s.setProperty('padding', '0', 'important');
            s.setProperty('transform', 'none', 'important');
            s.setProperty('z-index', '2147483647', 'important');
            s.setProperty('background', '#000', 'important');
            s.setProperty('visibility', 'visible', 'important');
            s.setProperty('opacity', '1', 'important');
            s.setProperty('display', 'block', 'important');
            if (isVideo) {
                s.setProperty('object-fit', fsAspectFit || 'contain', 'important');
            } else {
                s.setProperty('border', '0', 'important');
            }
        } catch (_) {}
    }

    function restoreFullscreenInlineStyles(el) {
        if (!el) return;
        try {
            if (typeof el.__zbOrigCssText === 'string') {
                if (el.__zbOrigCssText) el.setAttribute('style', el.__zbOrigCssText);
                else el.removeAttribute('style');
                delete el.__zbOrigCssText;
            }
        } catch (_) {}
    }

    function clearFsTimers() {
        for (let i = 0; i < fsReassertTimers.length; i++) {
            clearTimeout(fsReassertTimers[i]);
        }
        fsReassertTimers = [];
    }

    function reassertActiveFullscreen() {
        if (!fsActive || !fsTargetEl || !fsTargetEl.isConnected) return;
        const expectedClass = fsIsVideo ? '__zb_fs_active' : '__zb_fs_frame';
        if (fsTargetEl.classList.contains(expectedClass) &&
            fsTargetEl.style &&
            fsTargetEl.style.position === 'fixed' &&
            fsTargetEl.style.zIndex === '2147483647' &&
            document.documentElement &&
            document.documentElement.classList.contains('__zb_fs_lock')) {
            return;
        }
        ensureFsStyles(fsTargetEl);
        fsTargetEl.classList.add(expectedClass);
        applyFullscreenInlineStyles(fsTargetEl, fsIsVideo);
        walkAncestorsDeep(fsTargetEl, function (anc) {
            anc.classList.add('__zb_fs_ancestor');
        });
        if (document.documentElement) document.documentElement.classList.add('__zb_fs_lock');
        if (document.body) document.body.classList.add('__zb_fs_lock');
    }

    function scheduleFsReassert() {
        clearFsTimers();
        fsReassertTimers.push(setTimeout(reassertActiveFullscreen, 350));
    }

    function computeBufferedSec(v) {
        try {
            if (!v || !v.buffered || v.buffered.length === 0) return 0;
            const cur = Number.isFinite(v.currentTime) ? v.currentTime : 0;
            for (let i = 0; i < v.buffered.length; i++) {
                const start = v.buffered.start(i);
                const end = v.buffered.end(i);
                if (cur >= start - 0.5 && cur <= end + 0.5) return end;
            }
            return v.buffered.end(v.buffered.length - 1);
        } catch (_) {
            return 0;
        }
    }

    function buildLocalPayload(v) {
        if (v.preload !== 'auto') {
            try { v.preload = 'auto'; } catch (_) {}
        }
        const rect = v.getBoundingClientRect();
        return {
            hasVideo: true,
            playing: !v.paused && !v.ended,
            currentSrc: v.currentSrc || v.src || '',
            poster: v.poster || '',
            title: document.title || '',
            durationSec: Number.isFinite(v.duration) ? v.duration : 0,
            currentTimeSec: Number.isFinite(v.currentTime) ? v.currentTime : 0,
            bufferedSec: computeBufferedSec(v),
            playbackRate: v.playbackRate || 1.0,
            isBuffering: computeIsBuffering(v),
            videoWidth: v.videoWidth || 0,
            videoHeight: v.videoHeight || 0,
            rectTop: Math.round(rect.top),
            rectBottom: Math.round(rect.bottom),
            rectLeft: Math.round(rect.left),
            rectRight: Math.round(rect.right)
        };
    }

    function scorePayload(p) {
        const area = Math.max(0, p.rectRight - p.rectLeft) * Math.max(0, p.rectBottom - p.rectTop);
        return (p.playing ? 1e9 : 0) + ((p.currentTimeSec > 0) ? 1e8 : 0) + area;
    }

    /** Best video among this frame's own <video>s and those reported (already translated) by child iframes. */
    function resolveBestPayload() {
        const own = pickPrimaryVideo();
        let best = own ? buildLocalPayload(own) : null;
        const now = Date.now();
        childReports.forEach(function (entry, frameEl) {
            if (!frameEl.isConnected || now - entry.at > CHILD_STALE_MS || !entry.payload || !entry.payload.hasVideo) {
                if (!frameEl.isConnected || now - entry.at > CHILD_STALE_MS) childReports.delete(frameEl);
                return;
            }
            let fr;
            try { fr = frameEl.getBoundingClientRect(); } catch (_) { return; }
            if (fr.width < MIN_VIDEO_W || fr.height < MIN_VIDEO_H) return;
            const p = Object.assign({}, entry.payload);
            // Translate the child's viewport coordinates into ours and clip to the iframe box.
            const offX = fr.left + (frameEl.clientLeft || 0);
            const offY = fr.top + (frameEl.clientTop || 0);
            p.rectTop = Math.round(Math.max(fr.top, p.rectTop + offY));
            p.rectBottom = Math.round(Math.min(fr.bottom, p.rectBottom + offY));
            p.rectLeft = Math.round(Math.max(fr.left, p.rectLeft + offX));
            p.rectRight = Math.round(Math.min(fr.right, p.rectRight + offX));
            if (p.rectBottom - p.rectTop < MIN_VIDEO_H / 2 || p.rectRight - p.rectLeft < MIN_VIDEO_W / 2) return;
            if (!best || scorePayload(p) > scorePayload(best)) best = p;
        });
        return best;
    }

    function postToHost(payload, sig) {
        try {
            if (window.__zbHostBridge && typeof window.__zbHostBridge.postMessage === 'function') {
                window.__zbHostBridge.postMessage(JSON.stringify({ type: 'videoState', data: payload }));
                return;
            }
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onActiveVideoState === 'function') {
                window.ZBrowserBridge.onActiveVideoState(sig);
            }
        } catch (_) {}
    }

    function emitState(force) {
        const hasAny = queryAllDeep('video', false).length > 0 || childReports.size > 0;
        if (!hasAny && !hadVideoLast && !force) return;

        const best = hasAny ? resolveBestPayload() : null;
        const vp = viewportSize();
        let payload;
        if (best) {
            payload = Object.assign(best, { isTopFrame: IS_TOP, viewportHeight: vp.h, viewportWidth: vp.w });
        } else {
            payload = {
                hasVideo: false, isTopFrame: IS_TOP, playing: false, currentSrc: '', poster: '',
                title: document.title || '', durationSec: 0, currentTimeSec: 0, bufferedSec: 0,
                playbackRate: 1.0, isBuffering: false, videoWidth: 0, videoHeight: 0,
                rectTop: 0, rectBottom: 0, rectLeft: 0, rectRight: 0,
                viewportHeight: vp.h, viewportWidth: vp.w
            };
        }
        const hasVideoNow = Boolean(best);
        const visibilityChanged = hasVideoNow !== hadVideoLast;
        hadVideoLast = hasVideoNow;

        // Geometry changes (scroll / resize / layout) are sent right away so the floating bar tracks the
        // video corner smoothly; other fields (time, buffer) are throttled.
        const geomSig = [payload.hasVideo, payload.rectTop, payload.rectBottom, payload.rectLeft, payload.rectRight, vp.w, vp.h].join(',');
        const geomChanged = geomSig !== lastGeomSignature;
        const bufferingChanged = Boolean(payload.isBuffering) !== lastEmittedBuffering;
        const now = Date.now();
        if (!force && !geomChanged && !visibilityChanged && !bufferingChanged && now - lastSentAt < 450) return;

        const sig = JSON.stringify(payload);
        if (!force && sig === lastSignature) return;
        lastSignature = sig;
        lastGeomSignature = geomSig;
        lastEmittedBuffering = Boolean(payload.isBuffering);
        lastSentAt = now;

        if (IS_TOP) {
            postToHost(payload, sig);
        } else {
            // Child frames report to their parent, which translates coordinates; only the top frame
            // talks to the app. This fixes the bar landing in the wrong place for iframe players.
            try { window.parent.postMessage({ __zbChildVideo: payload }, '*'); } catch (_) {}
        }
    }

    function matchChildFrame(evSource) {
        const frames = queryAllDeep('iframe', true);
        for (let i = 0; i < frames.length; i++) {
            try {
                if (frames[i].contentWindow === evSource) return frames[i];
            } catch (_) {}
        }
        return null;
    }

    window.addEventListener('message', function (ev) {
        const data = ev && ev.data;
        if (!data || !data.__zbChildVideo || !ev.source) return;
        const matched = matchChildFrame(ev.source);
        if (matched) {
            childReports.set(matched, { payload: data.__zbChildVideo, at: Date.now() });
            emitState(false);
        }
    });

    const GEOM_THROTTLE_MS = 60;
    let geomRafPending = false;
    let geomTimerPending = false;
    let lastGeomEmitMs = 0;
    let cachedVideoRef = null;
    function scheduleGeometryEmit() {
        if (fsActive) return;
        const hasCached = cachedVideoRef && cachedVideoRef.isConnected;
        if (!hadVideoLast && !hasCached && childReports.size === 0 && queryAllDeep('video', false).length === 0) return;
        const now = Date.now();
        const elapsed = now - lastGeomEmitMs;
        if (elapsed >= GEOM_THROTTLE_MS) {
            if (geomRafPending) return;
            geomRafPending = true;
            requestAnimationFrame(function () {
                geomRafPending = false;
                lastGeomEmitMs = Date.now();
                cachedVideoRef = pickPrimaryVideo();
                emitState(false);
            });
        } else if (!geomTimerPending) {
            geomTimerPending = true;
            setTimeout(function () {
                geomTimerPending = false;
                lastGeomEmitMs = Date.now();
                cachedVideoRef = pickPrimaryVideo();
                emitState(false);
            }, GEOM_THROTTLE_MS - elapsed);
        }
    }
    window.addEventListener('scroll', scheduleGeometryEmit, { passive: true, capture: true });
    window.addEventListener('resize', function () {
        if (fsActive) reassertActiveFullscreen();
        scheduleGeometryEmit();
    }, { passive: true });
    if (window.visualViewport) {
        window.visualViewport.addEventListener('resize', function () {
            if (fsActive) reassertActiveFullscreen();
            scheduleGeometryEmit();
        }, { passive: true });
        window.visualViewport.addEventListener('scroll', scheduleGeometryEmit, { passive: true });
    }
    document.addEventListener('play', function (ev) {
        const v = ev && ev.target;
        if (v && v.tagName === 'VIDEO') {
            const st = getTelemetry(v);
            st.waitingSince = 0;
            if (st.seekTimer) { clearTimeout(st.seekTimer); st.seekTimer = 0; }
        }
        emitState(true);
    }, true);
    document.addEventListener('pause', function () { emitState(true); }, true);
    document.addEventListener('loadedmetadata', function () { emitState(true); }, true);
    document.addEventListener('emptied', function () { emitState(true); }, true);
    document.addEventListener('ended', function () { emitState(true); }, true);
    ['playing', 'canplay', 'canplaythrough', 'seeked'].forEach(function (evtName) {
        document.addEventListener(evtName, function (ev) {
            const v = ev && ev.target;
            if (!v || v.tagName !== 'VIDEO') return;
            const st = getTelemetry(v);
            st.waitingSince = 0;
            if (st.seekTimer) { clearTimeout(st.seekTimer); st.seekTimer = 0; }
            st.lastTime = Number.isFinite(v.currentTime) ? v.currentTime : 0;
            st.lastAdvanceAt = Date.now();
            emitState(true);
        }, true);
    });
    ['waiting', 'stalled'].forEach(function (evtName) {
        document.addEventListener(evtName, function (ev) {
            const v = ev && ev.target;
            if (!v || v.tagName !== 'VIDEO' || v.paused || v.ended) return;
            const st = getTelemetry(v);
            if (!st.waitingSince) {
                st.waitingSince = Date.now();
                st.waitingTime = Number.isFinite(v.currentTime) ? v.currentTime : 0;
            }
            if (st.seekTimer) clearTimeout(st.seekTimer);
            st.seekTimer = setTimeout(function () {
                st.seekTimer = 0;
                emitState(true);
            }, 300);
        }, true);
    });
    document.addEventListener('seeking', function (ev) {
        const v = ev && ev.target;
        if (!v || v.tagName !== 'VIDEO') return;
        const st = getTelemetry(v);
        st.waitingSince = Date.now();
        st.waitingTime = Number.isFinite(v.currentTime) ? v.currentTime : 0;
        if (st.seekTimer) clearTimeout(st.seekTimer);
        st.seekTimer = setTimeout(function () {
            st.seekTimer = 0;
            emitState(true);
        }, 350);
    }, true);
    document.addEventListener('timeupdate', function (ev) {
        const v = ev && ev.target;
        if (!v || v.tagName !== 'VIDEO' || v.paused || v.ended) return;
        const curTime = Number.isFinite(v.currentTime) ? v.currentTime : 0;
        const st = getTelemetry(v);
        if (Math.abs(curTime - st.lastTime) > 0.02) {
            st.lastTime = curTime;
            st.lastAdvanceAt = Date.now();
            st.waitingSince = 0;
            if (st.seekTimer) {
                clearTimeout(st.seekTimer);
                st.seekTimer = 0;
            }
            if (lastEmittedBuffering) {
                emitState(true);
            }
        }
    }, true);
    try {
        if (typeof ResizeObserver === 'function') {
            new ResizeObserver(scheduleGeometryEmit).observe(document.documentElement);
        }
    } catch (_) {}

    function clearAllFullscreenMarkersInRoot(root) {
        if (!root || typeof root.querySelectorAll !== 'function') return;
        try {
            root.querySelectorAll('video.__zb_fs_active').forEach(function (v) {
                v.classList.remove('__zb_fs_active');
                if (typeof v.__zbOrigControls === 'boolean') { v.controls = v.__zbOrigControls; delete v.__zbOrigControls; }
                restoreFullscreenInlineStyles(v);
            });
            root.querySelectorAll('iframe.__zb_fs_frame').forEach(function (f) {
                f.classList.remove('__zb_fs_frame');
                restoreFullscreenInlineStyles(f);
            });
            root.querySelectorAll('.__zb_fs_ancestor').forEach(function (e) { e.classList.remove('__zb_fs_ancestor'); });
        } catch (_) {}
    }

    function relayCmdToFrames(cmd) {
        if (!cmd || !cmd.action) return;
        const frames = queryAllDeep('iframe', true);
        if (cmd.action === 'startMseRecord' || cmd.action === 'stopMseRecord') {
            const origin = window.location && window.location.origin;
            if (!origin || origin === 'null') return;
            for (let i = 0; i < frames.length; i++) {
                try { frames[i].contentWindow.postMessage({ __zbVideoCmd: cmd }, origin); } catch (_) {}
            }
            return;
        }
        if (!SAFE_IFRAME_ACTIONS[cmd.action]) return;
        const forwarded = { action: cmd.action, val: cmd.val, txt: cmd.txt };
        for (let i = 0; i < frames.length; i++) {
            try { frames[i].contentWindow.postMessage({ __zbVideoCmd: forwarded }, '*'); } catch (_) {}
        }
    }

    function handleVideoCmd(cmd) {
        try {
            if (!cmd || !cmd.action) return;
            if (cmd.action === 'startMseRecord' || cmd.action === 'stopMseRecord') {
                if (!__videoCmdToken || cmd.__tok !== __videoCmdToken) return;
                relayCmdToFrames(cmd);
                if (cmd.action === 'startMseRecord') {
                    if (typeof window.__zbStartMseRecord === 'function') {
                        window.__zbStartMseRecord(cmd.txt, Number(cmd.val || 0) >= 1, __videoCmdToken);
                    }
                } else {
                    if (typeof window.__zbStopMseRecord === 'function') {
                        window.__zbStopMseRecord(true, __videoCmdToken);
                    }
                }
                return;
            }
            relayCmdToFrames(cmd);
            const action = cmd.action, val = cmd.val, txt = cmd.txt;
            if (action === 'exitFullscreen') {
                fsActive = false;
                clearFsTimers();
                if (fsTargetEl) {
                    if (fsIsVideo && typeof fsTargetEl.__zbOrigControls === 'boolean') {
                        fsTargetEl.controls = fsTargetEl.__zbOrigControls;
                        delete fsTargetEl.__zbOrigControls;
                    }
                    fsTargetEl.classList.remove('__zb_fs_active', '__zb_fs_frame');
                    restoreFullscreenInlineStyles(fsTargetEl);
                }
                fsTargetEl = null;
                fsIsVideo = false;
                clearAllFullscreenMarkersInRoot(document);
                getLiveShadowRoots().forEach(clearAllFullscreenMarkersInRoot);
                if (document.documentElement) document.documentElement.classList.remove('__zb_fs_lock');
                if (document.body) document.body.classList.remove('__zb_fs_lock');
                if (typeof window.__zbSavedScrollY === 'number') {
                    const sy = window.__zbSavedScrollY;
                    delete window.__zbSavedScrollY;
                    try { window.scrollTo(0, sy); } catch (_) {}
                }
                emitState(true);
                return;
            }

            if (action === 'enterFullscreen') {
                const videoEl = pickFullscreenVideo(false);
                let target = videoEl;
                let isVideo = Boolean(videoEl);
                if (!target) {
                    const reportedFrame = pickFullscreenIframe(true);
                    if (reportedFrame) {
                        target = reportedFrame;
                        isVideo = false;
                    }
                }
                if (!target) {
                    const fallbackVideo = pickFullscreenVideo(true);
                    if (fallbackVideo) {
                        target = fallbackVideo;
                        isVideo = true;
                    }
                }
                if (!target) {
                    const fallbackFrame = pickFullscreenIframe(false);
                    if (fallbackFrame) {
                        target = fallbackFrame;
                        isVideo = false;
                    }
                }
                if (!target) return;

                if (typeof window.__zbSavedScrollY !== 'number') window.__zbSavedScrollY = window.scrollY || 0;
                if (isVideo) {
                    if (typeof target.__zbOrigControls !== 'boolean') target.__zbOrigControls = Boolean(target.controls);
                    target.controls = false;
                    if (target.paused && !target.ended) { try { target.play(); } catch (_) {} }
                }
                fsActive = true;
                fsTargetEl = target;
                fsIsVideo = isVideo;
                reassertActiveFullscreen();
                scheduleFsReassert();
                emitState(true);
                return;
            }

            if (action === 'setAspect') {
                fsAspectFit = txt || 'contain';
                if (fsActive && fsIsVideo && fsTargetEl) {
                    try {
                        fsTargetEl.style.setProperty('--zb-fit', fsAspectFit);
                        fsTargetEl.style.setProperty('object-fit', fsAspectFit, 'important');
                    } catch (_) {}
                }
            }

            const v = (fsIsVideo && fsTargetEl && fsTargetEl.isConnected)
                ? fsTargetEl
                : pickFullscreenVideo(true);
            if (!v) return;
            if (action === 'togglePlay') {
                if (v.paused || v.ended) { try { v.play(); } catch (_) {} } else { try { v.pause(); } catch (_) {} }
            } else if (action === 'play') {
                try { v.play(); } catch (_) {}
            } else if (action === 'pause') {
                try { v.pause(); } catch (_) {}
            } else if (action === 'seekTo' || action === 'seekBy') {
                const targetTime = action === 'seekTo'
                    ? Math.max(0, Number(val) || 0)
                    : Math.max(0, (v.currentTime || 0) + (Number(val) || 0));
                const st = getTelemetry(v);
                st.waitingSince = Date.now();
                st.waitingTime = targetTime;
                if (st.seekTimer) clearTimeout(st.seekTimer);
                st.seekTimer = setTimeout(function () {
                    st.seekTimer = 0;
                    emitState(true);
                }, 350);
                try { v.currentTime = targetTime; } catch (_) {}
            } else if (action === 'setSpeed') {
                try { v.playbackRate = Math.max(0.25, Math.min(4.0, Number(val) || 1.0)); } catch (_) {}
            } else if (action === 'setAspect') {
                try {
                    v.style.setProperty('--zb-fit', fsAspectFit);
                    if (fsActive) v.style.setProperty('object-fit', fsAspectFit, 'important');
                } catch (_) {}
            } else if (action === 'setLoop') {
                try { v.loop = Boolean(val); } catch (_) {}
            }
            emitState(true);
        } catch (_) {}
    }

    window.__zbHandleVideoCmd = handleVideoCmd;

    window.addEventListener('message', function (ev) {
        const cmd = ev && ev.data && ev.data.__zbVideoCmd;
        if (!cmd || !cmd.action) return;
        const pageOrigin = window.location && window.location.origin;
        const isSameOrigin = Boolean(ev.origin && pageOrigin && pageOrigin !== 'null' && ev.origin === pageOrigin);
        const isParentSafeCmd = (ev.source === window.parent || ev.source === window.top) &&
            ev.source !== window &&
            Boolean(SAFE_IFRAME_ACTIONS[cmd.action]);
        if (!isSameOrigin && !isParentSafeCmd) {
            return;
        }
        handleVideoCmd(cmd);
    });

    setInterval(function () {
        // Child frames heartbeat so the parent doesn't expire a static (paused) iframe video.
        if (document.visibilityState === 'visible') emitState(!IS_TOP && hadVideoLast);
    }, 2500);
})();
