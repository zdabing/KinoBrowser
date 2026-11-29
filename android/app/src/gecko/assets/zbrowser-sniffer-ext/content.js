(function () {
    'use strict';
    if (window.__zbrowserExtContentInstalled) return;
    window.__zbrowserExtContentInstalled = true;

    const NATIVE_APP = 'zbrowserSniffer';
    const MEDIA_REGEX = /\.(m3u8|mpd|mp4|webm|m4v|mov|flv)(\?|$|#)/i;
    const SEEN_TTL_MS = 15000;
    const seen = new Map();
    let lastSubs = '';
    let lastStateSig = '';
    let lastRectSig = '';
    let fsTimer = null;
    let fsVideo = null;
    let controlPort = null;
    let mutationDebounceTimer = null;
    let scrollRafPending = false;
    let cachedRect = { top: 0, bottom: 0, left: 0, right: 0 };
    let rectDirty = true;
    let lastVideoIframe = null;
    let lastChildRect = null;
    let lastCosmeticHost = '';
    let adRulesConfig = { adBlockEnabled: true, popupBlockerEnabled: true, adExemptHosts: [], popupExemptHosts: [] };

    function emit(type, data) {
        try {
            if (browser.runtime && typeof browser.runtime.sendNativeMessage === 'function') {
                browser.runtime.sendNativeMessage(NATIVE_APP, { type: type, data: data }).catch(function () {
                    try { browser.runtime.sendMessage({ type: type, data: data }); } catch (_) {}
                });
                return;
            }
        } catch (_) {}
        try {
            browser.runtime.sendMessage({ type: type, data: data });
        } catch (_) {}
    }

    const AD_URL_RE = /(?:creative\.|smartpop|banneriframe|widgetv4|stripcash|campaignid=|campaigntype=|zoneid=|idzone=|adzone=|greentrafsa|xlirdr|magsrv|realsrv|exosrv|exdynsrv|tsyndicate|stripchat|strpst|bngpt|juicyads|adspyglass|trafficstars|popads|adsterra|googlesyndication|doubleclick|eix304|luugy|attirecideryeah|spotid=|dovr=)/i;
    const AD_ATTR_RE = /universal\s*widget|advert|ad[_-]?frame|google_ads|ad[_-]?banner|banner[_-]?ad/i;

    function syncAdRulesAndCosmetics(forceCosmetics) {
        try {
            if (browser.runtime && typeof browser.runtime.sendMessage === 'function') {
                browser.runtime.sendMessage({ type: 'getAdBlockConfig' }).then(function (cfg) {
                    if (cfg && typeof cfg === 'object') {
                        adRulesConfig = cfg;
                        applyCosmeticHiding();
                        applySiteCosmetics(Boolean(forceCosmetics));
                        collapseAdContainers();
                    }
                }).catch(function () {});
            }
        } catch (_) {}
    }

    function applySiteCosmetics(force) {
        if (window.top !== window.self) return;
        const prev = document.getElementById('__zb_site_cosmetic_css');
        if (!adRulesConfig.adBlockEnabled || isHostWhitelisted(adRulesConfig.adExemptHosts)) {
            if (prev) prev.remove();
            lastCosmeticHost = '';
            return;
        }
        const host = (window.location && window.location.hostname || '').toLowerCase();
        if (!host) return;
        if (!force && host === lastCosmeticHost && prev) return;
        lastCosmeticHost = host;
        try {
            browser.runtime.sendMessage({ type: 'getCosmeticSelectors', data: { host: host } }).then(function (resp) {
                let arr = resp;
                if (typeof resp === 'string') {
                    try { arr = JSON.parse(resp); } catch (_) { arr = null; }
                }
                if (!Array.isArray(arr) || arr.length === 0) return;
                const oldEl = document.getElementById('__zb_site_cosmetic_css');
                if (oldEl) oldEl.remove();
                const st = document.createElement('style');
                st.id = '__zb_site_cosmetic_css';
                st.textContent = arr.join(', ') + ' { display: none !important; visibility: hidden !important; height: 0 !important; min-height: 0 !important; pointer-events: none !important; }';
                (document.head || document.documentElement).appendChild(st);
            }).catch(function () {});
        } catch (_) {}
    }

    function isHostWhitelisted(list) {
        const host = (window.location && window.location.hostname || '').toLowerCase();
        if (!host || !Array.isArray(list)) return false;
        return list.some(function (h) {
            const norm = String(h || '').trim().toLowerCase();
            return norm && (host === norm || host.endsWith('.' + norm));
        });
    }

    function applyCosmeticHiding() {
        const existing = document.getElementById('__zb_cosmetic_ad_css');
        if (!adRulesConfig.adBlockEnabled || isHostWhitelisted(adRulesConfig.adExemptHosts)) {
            if (existing) existing.remove();
            return;
        }
        if (existing) return;
        const st = document.createElement('style');
        st.id = '__zb_cosmetic_ad_css';
        st.textContent = [
            'ins.adsbygoogle, .adsbygoogle, [id^="google_ads_iframe"], [id^="div-gpt-ad"],',
            '[class*="ad-banner"], [id*="ad_banner"], [class*="ad_banner"],',
            '[class*="banner-ad"], [class*="banner_ad"], [class*="adsbox"],',
            '[class*="ad-container"], [class*="ad_container"], [class*="ad-wrapper"], [class*="ad_wrapper"],',
            '[class*="ad-slot"], [class*="ad-unit"], [class*="pop-ad"], [class*="float-ad"], [id*="float_ad"],',
            '[class*="sticky-ad"],',
            'iframe[src*="creative."], iframe[src*="smartpop"], iframe[src*="bannerIframe"], iframe[src*="WidgetV4"],',
            'iframe[src*="syndication."], iframe[src*="greentrafsa"], iframe[src*="xlirdr"], iframe[src*="magsrv"],',
            'iframe[src*="realsrv"], iframe[src*="exosrv"], iframe[src*="stripchat"], iframe[src*="juicyads"],',
            'iframe[src*="trafficstars"], iframe[src*="adspyglass"], iframe[src*="popads"], iframe[src*="adsterra"],',
            'iframe[src*="eix304"], iframe[src*="spotid="], iframe[src*="/ad?"],',
            'iframe[src*="bngpt"], .__zb_ad_collapsed {',
            '  display: none !important; visibility: hidden !important; pointer-events: none !important;',
            '  height: 0 !important; min-height: 0 !important; max-height: 0 !important;',
            '  margin: 0 !important; padding: 0 !important; border: 0 !important; overflow: hidden !important;',
            '}'
        ].join('\n');
        (document.head || document.documentElement).appendChild(st);
    }

    function isSameSiteUrl(rawUrl) {
        if (!rawUrl || rawUrl === 'about:blank') return false;
        try {
            const h = new URL(rawUrl, window.location.href).hostname.toLowerCase();
            const cur = (window.location.hostname || '').toLowerCase();
            return Boolean(h && cur && (h === cur || h.endsWith('.' + cur) || cur.endsWith('.' + h)));
        } catch (_) {
            return false;
        }
    }

    function collapseEmptyWrappers(startEl) {
        let wrapper = startEl ? startEl.parentElement : null;
        for (let depth = 0; depth < 2 && wrapper; depth++) {
            if (wrapper === document.body || wrapper === document.documentElement) break;
            const idLower = (wrapper.id || '').toLowerCase();
            if (idLower === 'app' || idLower === 'main' || idLower === 'content' || idLower === 'root') break;
            const tag = wrapper.tagName;
            if (tag === 'MAIN' || tag === 'NAV' || tag === 'HEADER' || tag === 'FOOTER' || tag === 'ARTICLE') break;
            if (wrapper.querySelector('video, article, nav, main, h1, h2, h3, form, input')) break;
            const txt = (wrapper.innerText || '').trim();
            if (txt.length >= 25) break;
            wrapper.classList.add('__zb_ad_collapsed');
            wrapper = wrapper.parentElement;
        }
    }

    const PLAYER_HINT_RE = /player|video|macplayer|dplayer|artplayer|jwplayer|playleft|stui-player/i;

    function neutralizeVideoClickOverlays() {
        try {
            const vid = document.querySelector('video');
            if (!vid) return;
            applyCosmeticHiding();
            const vr = vid.getBoundingClientRect();
            const links = document.querySelectorAll('a[href]');
            let checked = 0;
            for (let i = 0; i < links.length && checked < 30; i++) {
                const a = links[i];
                if (a.classList.contains('__zb_ad_collapsed')) continue;
                const href = (a.getAttribute('href') || '').trim();
                if (!href || !/^https?:\/\//i.test(href) || isSameSiteUrl(href)) continue;
                if ((a.textContent || '').trim().length > 0) continue;
                if (a.querySelector('video')) continue;
                checked++;
                const r = a.getBoundingClientRect();
                if (r.width < 180 || r.height < 100) continue;
                const overlapsVideo = vr.width > 0 && vr.height > 0 &&
                    r.right > vr.left && r.left < vr.right &&
                    r.bottom > vr.top && r.top < vr.bottom;
                const st = window.getComputedStyle(a);
                const highOverlay = (st.position === 'fixed' || st.position === 'absolute') && (parseInt(st.zIndex, 10) || 0) >= 100;
                if (overlapsVideo || highOverlay) {
                    a.classList.add('__zb_ad_collapsed');
                }
            }
        } catch (_) {}
    }

    function collapseAdContainers() {
        neutralizeVideoClickOverlays();
        if (window.top !== window.self) return;
        if (!adRulesConfig.adBlockEnabled || isHostWhitelisted(adRulesConfig.adExemptHosts)) return;
        try {
            const iframes = document.querySelectorAll('iframe');
            for (let i = 0; i < iframes.length; i++) {
                const f = iframes[i];
                if (f.classList.contains('__zb_ad_collapsed') || f.classList.contains('__zb_fs_frame')) continue;
                const src = (f.getAttribute('src') || '').trim();
                const meta = [f.title || '', f.name || '', f.id || '', f.className || ''].join(' ');
                const r = f.getBoundingClientRect();
                const w = Math.round(r.width);
                const h = Math.round(r.height);
                const sameSite = isSameSiteUrl(src);
                const isBlankAd = !src || src === 'about:blank';
                const isBannerStrip = h > 0 && h <= 125 && w >= 240;
                const isBoxAd = w >= 295 && w <= 305 && h >= 245 && h <= 255;
                const explicitAdSrc = !sameSite && Boolean(src) && AD_URL_RE.test(src);

                const parentMeta = f.parentElement ? ((f.parentElement.id || '') + ' ' + (f.parentElement.className || '')) : '';
                if (!explicitAdSrc && (
                    f.hasAttribute('allowfullscreen') ||
                    f.hasAttribute('webkitallowfullscreen') ||
                    f.hasAttribute('mozallowfullscreen') ||
                    (f.getAttribute('allow') || '').toLowerCase().indexOf('fullscreen') !== -1 ||
                    PLAYER_HINT_RE.test(meta + ' ' + parentMeta)
                )) {
                    continue;
                }

                const pr = f.parentElement ? f.parentElement.getBoundingClientRect() : null;
                const parentIsBanner = Boolean(pr && Math.round(pr.height) > 0 && Math.round(pr.height) <= 125 && Math.round(pr.width) >= 240);

                let isAd = false;
                if (explicitAdSrc) {
                    isAd = true;
                } else if (AD_ATTR_RE.test(meta) && (isBlankAd || !sameSite)) {
                    isAd = true;
                } else if (isBlankAd && (isBannerStrip || isBoxAd || (w === 0 && h === 0 && parentIsBanner))) {
                    isAd = true;
                } else if (!sameSite && (isBannerStrip || isBoxAd)) {
                    isAd = true;
                }

                if (isAd) {
                    f.classList.add('__zb_ad_collapsed');
                    collapseEmptyWrappers(f);
                }
            }

            const adLinks = document.querySelectorAll('a[href]');
            for (let i = 0; i < adLinks.length; i++) {
                const a = adLinks[i];
                if (a.classList.contains('__zb_ad_collapsed')) continue;
                const href = a.getAttribute('href') || '';
                if (!href || href.startsWith('#') || isSameSiteUrl(href)) continue;
                if (!AD_URL_RE.test(href) && !/\/click|\/go\.|\/out\?|redirect|campaign|affiliate|smartpop/i.test(href)) continue;
                const img = a.querySelector('img');
                if (!img) continue;
                const r = img.getBoundingClientRect();
                const w = Math.round(r.width);
                const h = Math.round(r.height);
                if (h > 0 && h <= 130 && w >= 200) {
                    a.classList.add('__zb_ad_collapsed');
                    collapseEmptyWrappers(a);
                }
            }
        } catch (_) {}
    }

    // Anti-popup window.open interceptor
    try {
        const origOpen = window.open;
        window.open = function (url, target, features) {
            if (adRulesConfig.popupBlockerEnabled && !isHostWhitelisted(adRulesConfig.popupExemptHosts)) {
                const rawUrl = String(url || '').trim();
                let block = !rawUrl || rawUrl === 'about:blank' || /^javascript:/i.test(rawUrl);
                if (!block && rawUrl) {
                    try {
                        const targetHost = new URL(rawUrl, window.location.href).hostname.toLowerCase();
                        const curHost = (window.location.hostname || '').toLowerCase();
                        if (targetHost && curHost && targetHost !== curHost && !targetHost.endsWith('.' + curHost) && !curHost.endsWith('.' + targetHost)) {
                            block = true;
                        }
                    } catch (_) {}
                }
                if (block) {
                    emit('adBlocked', { url: rawUrl || window.location.href });
                    return { closed: false, focus: function () {}, blur: function () {}, close: function () {}, location: { href: rawUrl || window.location.href } };
                }
            }
            return origOpen.apply(this, arguments);
        };
    } catch (_) {}

    function ensureFullscreenStyle() {
        if (document.getElementById('__zb_fs_style')) return;
        const style = document.createElement('style');
        style.id = '__zb_fs_style';
        style.textContent = [
            'video.__zb_fs_active {',
            '  position: fixed !important;',
            '  inset: 0 !important;',
            '  top: 0 !important;',
            '  left: 0 !important;',
            '  width: 100vw !important;',
            '  height: 100vh !important;',
            '  max-width: none !important;',
            '  max-height: none !important;',
            '  min-width: 100vw !important;',
            '  min-height: 100vh !important;',
            '  margin: 0 !important;',
            '  padding: 0 !important;',
            '  transform: none !important;',
            '  z-index: 2147483647 !important;',
            '  background: #000 !important;',
            '  object-fit: var(--zb-fit, contain) !important;',
            '}',
            'video.__zb_fs_active::-webkit-media-controls { display: none !important; }',
            'iframe.__zb_fs_frame {',
            '  position: fixed !important;',
            '  inset: 0 !important;',
            '  top: 0 !important;',
            '  left: 0 !important;',
            '  width: 100vw !important;',
            '  height: 100vh !important;',
            '  max-width: none !important;',
            '  max-height: none !important;',
            '  min-width: 100vw !important;',
            '  min-height: 100vh !important;',
            '  border: 0 !important;',
            '  margin: 0 !important;',
            '  padding: 0 !important;',
            '  transform: none !important;',
            '  z-index: 2147483647 !important;',
            '  background: #000 !important;',
            '}',
            '.__zb_fs_ancestor {',
            '  transform: none !important;',
            '  filter: none !important;',
            '  perspective: none !important;',
            '  contain: none !important;',
            '  overflow: visible !important;',
            '  clip-path: none !important;',
            '  mask: none !important;',
            '  z-index: 2147483647 !important;',
            '  opacity: 1 !important;',
            '  visibility: visible !important;',
            '}',
            'html.__zb_fs_lock, body.__zb_fs_lock {',
            '  overflow: hidden !important;',
            '  width: 100vw !important;',
            '  height: 100vh !important;',
            '  background: #000 !important;',
            '}',
            'body.__zb_fs_lock > *:not(.__zb_fs_ancestor):not(.__zb_fs_frame):not(.__zb_fs_active) {',
            '  visibility: hidden !important;',
            '  opacity: 0 !important;',
            '  pointer-events: none !important;',
            '}'
        ].join('\n');
        (document.head || document.documentElement).appendChild(style);
    }

    function markAncestors(el) {
        let cur = el ? el.parentElement : null;
        while (cur && cur !== document.body && cur !== document.documentElement) {
            cur.classList.add('__zb_fs_ancestor');
            cur = cur.parentElement;
        }
        if (document.documentElement) document.documentElement.classList.add('__zb_fs_lock');
        if (document.body) document.body.classList.add('__zb_fs_lock');
    }

    function findPrimaryVideoIframe() {
        if (lastVideoIframe && document.contains(lastVideoIframe)) return lastVideoIframe;
        const frames = document.querySelectorAll('iframe');
        let best = null;
        let bestScore = -1;
        for (let i = 0; i < frames.length; i++) {
            const f = frames[i];
            if (f.classList.contains('__zb_ad_collapsed')) continue;
            const r = f.getBoundingClientRect();
            const w = Math.round(r.width);
            const h = Math.round(r.height);
            if (w < 200 || h < 120) continue;
            const meta = [f.id || '', f.className || '', f.src || ''].join(' ');
            const bonus = (f.hasAttribute('allowfullscreen') || PLAYER_HINT_RE.test(meta)) ? 1e6 : 0;
            const score = bonus + (w * h);
            if (score > bestScore) {
                bestScore = score;
                best = f;
            }
        }
        return best;
    }

    function expandFrameElement(frame) {
        if (!frame) return;
        ensureFullscreenStyle();
        if (typeof window.__zbSavedScrollY !== 'number') {
            window.__zbSavedScrollY = window.scrollY || 0;
        }
        try { window.scrollTo(0, 0); } catch (_) {}
        frame.classList.add('__zb_fs_frame');
        markAncestors(frame);
    }

    function clearAllFullscreenClasses() {
        document.querySelectorAll('video.__zb_fs_active').forEach(function (v) {
            v.classList.remove('__zb_fs_active');
            if (typeof v.__zbOrigControls === 'boolean') {
                v.controls = v.__zbOrigControls;
                delete v.__zbOrigControls;
            }
        });
        document.querySelectorAll('iframe.__zb_fs_frame').forEach(function (f) {
            f.classList.remove('__zb_fs_frame');
        });
        document.querySelectorAll('.__zb_fs_ancestor').forEach(function (el) {
            el.classList.remove('__zb_fs_ancestor');
        });
        if (document.documentElement) document.documentElement.classList.remove('__zb_fs_lock');
        if (document.body) document.body.classList.remove('__zb_fs_lock');
        if (typeof window.__zbSavedScrollY === 'number') {
            const y = window.__zbSavedScrollY;
            delete window.__zbSavedScrollY;
            try { window.scrollTo(0, y); } catch (_) {}
        }
    }

    function computeBufferedSec(v) {
        try {
            if (!v || !v.buffered || v.buffered.length === 0) return 0;
            const cur = Number.isFinite(v.currentTime) ? v.currentTime : 0;
            for (let i = 0; i < v.buffered.length; i++) {
                const start = v.buffered.start(i);
                const end = v.buffered.end(i);
                if (cur >= start - 0.5 && cur <= end + 0.5) {
                    return end;
                }
            }
            return v.buffered.end(v.buffered.length - 1);
        } catch (_) {
            return 0;
        }
    }

    function resolveUrl(raw) {
        if (!raw || typeof raw !== 'string') return '';
        const t = raw.trim();
        if (!t || t.startsWith('blob:') || t.startsWith('data:')) return '';
        try {
            const urlObj = new URL(t, window.location.href);
            urlObj.hash = '';
            if (!/^https?:$/i.test(urlObj.protocol)) return '';
            if (urlObj.hostname.toLowerCase().endsWith('googlevideo.com') && urlObj.pathname.includes('/videoplayback')) {
                const mime = (urlObj.searchParams.get('mime') || '').toLowerCase();
                if (mime && !mime.startsWith('video')) return '';
                urlObj.searchParams.delete('range');
                urlObj.searchParams.delete('rn');
                urlObj.searchParams.delete('rbuf');
            }
            return urlObj.toString();
        } catch (_) {
            return '';
        }
    }

    function pickPrimaryVideo() {
        if (fsVideo && document.contains(fsVideo)) return fsVideo;
        const videos = document.querySelectorAll('video');
        if (!videos.length) return null;
        let best = null;
        let bestScore = -1;
        for (let i = 0; i < videos.length; i++) {
            const v = videos[i];
            const rect = v.getBoundingClientRect();
            const w = Math.max(rect.width || 0, v.videoWidth || 0);
            const h = Math.max(rect.height || 0, v.videoHeight || 0);
            if (w < 160 || h < 90) continue;
            const score = (!v.paused && !v.ended ? 1e6 : 0) + (w * h);
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    function publishVideoRect(rectObj) {
        let out = rectObj;
        if (window.top === window.self && out.bottom > 0) {
            if (out.bottom < 30 || out.top > (window.innerHeight || 900) - 20) {
                out = { top: -1, bottom: -1, left: 0, right: 0 };
            }
        }
        const sig = out.top + ',' + out.bottom + ',' + out.left + ',' + out.right;
        if (sig === lastRectSig) return;
        lastRectSig = sig;
        if (window.top === window.self) {
            emit('videoRect', {
                rectTop: out.top,
                rectBottom: out.bottom,
                rectLeft: out.left,
                rectRight: out.right
            });
        } else {
            try {
                window.parent.postMessage({ __zbVideoRect: out }, '*');
            } catch (_) {}
        }
    }

    function reportMediaUrl(rawUrl, allowAnyHttp) {
        const url = resolveUrl(rawUrl);
        if (!url) return;
        if (!allowAnyHttp && !MEDIA_REGEX.test(url)) return;
        const now = Date.now();
        const prev = seen.get(url);
        if (prev && (now - prev) < SEEN_TTL_MS) return;
        seen.set(url, now);

        const v = pickPrimaryVideo();
        let kind = 'media';
        if (/\.m3u8(\?|$|#)/i.test(url)) kind = 'hls';
        else if (/\.mpd(\?|$|#)/i.test(url)) kind = 'dash';
        else if (/\.mp4(\?|$|#)/i.test(url) || /mime=video%2Fmp4|mime=video\/mp4/i.test(url)) kind = 'mp4';
        else if (/\.webm(\?|$|#)/i.test(url) || /mime=video%2Fwebm|mime=video\/webm/i.test(url)) kind = 'webm';

        emit('media', {
            url: url,
            kind: kind,
            pageUrl: window.location.href,
            pageTitle: document.title || '',
            isTopFrame: window.top === window.self,
            poster: v && v.poster ? resolveUrl(v.poster) : '',
            durationSec: v && Number.isFinite(v.duration) ? v.duration : 0,
            videoWidth: v ? (v.videoWidth || 0) : 0,
            videoHeight: v ? (v.videoHeight || 0) : 0,
            referer: window.location.href,
            userAgent: navigator.userAgent || '',
            cookie: ''
        });
    }

    function scanVideos(force, updateRect) {
        const videos = document.querySelectorAll('video');
        for (let i = 0; i < videos.length; i++) {
            const v = videos[i];
            if (v.currentSrc) reportMediaUrl(v.currentSrc, true);
            if (v.src) reportMediaUrl(v.src, true);
            const sources = v.querySelectorAll('source[src]');
            for (let j = 0; j < sources.length; j++) {
                reportMediaUrl(sources[j].getAttribute('src'), true);
            }
        }

        const trackEls = document.querySelectorAll('video track[src]');
        if (trackEls.length > 0) {
            const tracks = Array.from(trackEls).map(function (t) {
                return {
                    url: resolveUrl(t.getAttribute('src')),
                    label: t.label || t.srclang || 'Subtitles',
                    lang: t.srclang || '',
                    isDefault: Boolean(t.default)
                };
            }).filter(function (item) { return Boolean(item.url); });
            const subJson = JSON.stringify(tracks);
            if (tracks.length && subJson !== lastSubs) {
                lastSubs = subJson;
                emit('subtitles', tracks);
            }
        }

        const v = pickPrimaryVideo();
        if (v && (updateRect || rectDirty)) {
            rectDirty = false;
            const r = v.getBoundingClientRect();
            if (r.width > 40 && r.height > 40) {
                cachedRect = {
                    top: Math.round(r.top),
                    bottom: Math.round(r.bottom),
                    left: Math.round(r.left),
                    right: Math.round(r.right)
                };
                publishVideoRect(cachedRect);
            }
        }

        const isTop = window.top === window.self;
        if (isTop || v) {
            const payload = v ? {
                hasVideo: true,
                isTopFrame: isTop,
                playing: !v.paused && !v.ended,
                currentSrc: resolveUrl(v.currentSrc || v.src || ''),
                poster: v.poster ? resolveUrl(v.poster) : '',
                title: document.title || '',
                durationSec: Number.isFinite(v.duration) ? v.duration : 0,
                currentTimeSec: Number.isFinite(v.currentTime) ? v.currentTime : 0,
                bufferedSec: computeBufferedSec(v),
                playbackRate: v.playbackRate || 1.0,
                isBuffering: Boolean(!v.paused && !v.ended && v.readyState < 3),
                videoWidth: v.videoWidth || 0,
                videoHeight: v.videoHeight || 0,
                rectTop: isTop ? cachedRect.top : 0,
                rectBottom: isTop ? cachedRect.bottom : 0,
                rectLeft: isTop ? cachedRect.left : 0,
                rectRight: isTop ? cachedRect.right : 0
            } : {
                hasVideo: false, isTopFrame: isTop, playing: false, currentSrc: '', poster: '',
                title: document.title || '', durationSec: 0, currentTimeSec: 0,
                bufferedSec: 0, playbackRate: 1.0, isBuffering: false,
                videoWidth: 0, videoHeight: 0, rectTop: 0, rectBottom: 0, rectLeft: 0, rectRight: 0
            };
            const sig = JSON.stringify(payload);
            if (force || sig !== lastStateSig) {
                lastStateSig = sig;
                emit('videoState', payload);
            }
        }
    }

    function handleControlCommand(cmd) {
        if (!cmd || !cmd.action) return;
        const action = cmd.action;
        if (action === 'exitFullscreen') {
            if (fsTimer) {
                clearInterval(fsTimer);
                fsTimer = null;
            }
            fsVideo = null;
            clearAllFullscreenClasses();
            rectDirty = true;
            if (window.top !== window.self) {
                try { window.parent.postMessage({ __zbFsCmd: 'restoreIframe' }, '*'); } catch (_) {}
            }
            scanVideos(true, true);
            return;
        }

        if (action === 'enterFullscreen') {
            const fv = pickPrimaryVideo();
            if (fv) {
                ensureFullscreenStyle();
                fsVideo = fv;
                if (typeof window.__zbSavedScrollY !== 'number') {
                    window.__zbSavedScrollY = window.scrollY || 0;
                }
                try { window.scrollTo(0, 0); } catch (_) {}
                if (typeof fv.__zbOrigControls !== 'boolean') {
                    fv.__zbOrigControls = Boolean(fv.controls);
                }
                fv.controls = false;
                fv.classList.add('__zb_fs_active');
                markAncestors(fv);
                if (window.top !== window.self) {
                    try { window.parent.postMessage({ __zbFsCmd: 'expandIframe' }, '*'); } catch (_) {}
                    if (window.top !== window.parent) {
                        try { window.top.postMessage({ __zbFsCmd: 'expandIframe', fromGrandchild: true }, '*'); } catch (_) {}
                    }
                }
                if (fv.paused && !fv.ended) {
                    try { fv.play().catch(function () {}); } catch (_) {}
                }
                if (!fsTimer) {
                    fsTimer = setInterval(function () { scanVideos(true, false); }, 400);
                }
                scanVideos(true, false);
            } else if (window.top === window.self) {
                const f = findPrimaryVideoIframe();
                if (f) expandFrameElement(f);
            }
            return;
        }

        const v = pickPrimaryVideo();
        if (!v) return;

        switch (action) {
            case 'togglePlay':
                if (v.paused || v.ended) {
                    try { v.play().catch(function () {}); } catch (_) {}
                } else {
                    try { v.pause(); } catch (_) {}
                }
                scanVideos(true, false);
                break;
            case 'play':
                try { v.play().catch(function () {}); } catch (_) {}
                scanVideos(true, false);
                break;
            case 'pause':
                try { v.pause(); } catch (_) {}
                scanVideos(true, false);
                break;
            case 'seekTo': {
                const maxDur = Number.isFinite(v.duration) ? v.duration : 1e9;
                const target = Math.max(0, Math.min(maxDur, Number(cmd.value) || 0));
                try { v.currentTime = target; } catch (_) {}
                scanVideos(true, false);
                break;
            }
            case 'seekBy': {
                const maxDur = Number.isFinite(v.duration) ? v.duration : 1e9;
                const target = Math.max(0, Math.min(maxDur, (v.currentTime || 0) + (Number(cmd.value) || 0)));
                try { v.currentTime = target; } catch (_) {}
                scanVideos(true, false);
                break;
            }
            case 'setSpeed': {
                const rate = Math.max(0.25, Math.min(4.0, Number(cmd.value) || 1.0));
                try { v.playbackRate = rate; } catch (_) {}
                scanVideos(true, false);
                break;
            }
            case 'setAspect':
                try { v.style.setProperty('--zb-fit', cmd.text || 'contain'); } catch (_) {}
                break;
            case 'setLoop':
                try { v.loop = Boolean(cmd.value); } catch (_) {}
                break;
        }
    }

    window.addEventListener('message', function (e) {
        const d = e && e.data;
        if (!d || typeof d !== 'object') return;
        if (typeof d.__zbFsCmd === 'string') {
            if (d.__zbFsCmd === 'expandIframe') {
                const frames = document.querySelectorAll('iframe');
                let targetFrame = null;
                for (let i = 0; i < frames.length; i++) {
                    if (frames[i].contentWindow === e.source) {
                        targetFrame = frames[i];
                        break;
                    }
                }
                if (!targetFrame) {
                    targetFrame = findPrimaryVideoIframe();
                }
                if (targetFrame) {
                    expandFrameElement(targetFrame);
                }
                if (window.top !== window.self) {
                    try { window.parent.postMessage({ __zbFsCmd: 'expandIframe' }, '*'); } catch (_) {}
                }
            } else if (d.__zbFsCmd === 'restoreIframe') {
                clearAllFullscreenClasses();
                rectDirty = true;
                if (window.top !== window.self) {
                    try { window.parent.postMessage({ __zbFsCmd: 'restoreIframe' }, '*'); } catch (_) {}
                }
            }
            return;
        }
        if (d.__zbVideoRect && typeof d.__zbVideoRect.bottom === 'number') {
            const frames = document.querySelectorAll('iframe');
            for (let i = 0; i < frames.length; i++) {
                if (frames[i].contentWindow === e.source) {
                    lastVideoIframe = frames[i];
                    lastChildRect = d.__zbVideoRect;
                    const fr = frames[i].getBoundingClientRect();
                    const shifted = {
                        top: Math.round(fr.top + d.__zbVideoRect.top),
                        bottom: Math.round(fr.top + d.__zbVideoRect.bottom),
                        left: Math.round(fr.left + d.__zbVideoRect.left),
                        right: Math.round(fr.left + d.__zbVideoRect.right)
                    };
                    cachedRect = shifted;
                    publishVideoRect(shifted);
                    break;
                }
            }
        }
    });

    function connectControlPort() {
        if (!browser.runtime || typeof browser.runtime.connectNative !== 'function') return;
        try {
            controlPort = browser.runtime.connectNative(NATIVE_APP);
            controlPort.onMessage.addListener(function (msg) {
                if (msg && msg.action === 'refreshAdConfig') {
                    syncAdRulesAndCosmetics(true);
                } else {
                    handleControlCommand(msg);
                }
            });
            controlPort.onDisconnect.addListener(function () {
                controlPort = null;
                setTimeout(connectControlPort, 1500);
            });
        } catch (_) {
            setTimeout(connectControlPort, 1500);
        }
    }
    connectControlPort();
    syncAdRulesAndCosmetics();

    try {
        browser.runtime.onMessage.addListener(function (msg) {
            if (!msg) return;
            if (msg.type === 'pauseVideos') {
                document.querySelectorAll('video').forEach(function (v) {
                    try { v.pause(); } catch (_) {}
                });
            } else if (msg.action) {
                handleControlCommand(msg);
            }
        });
    } catch (_) {}

    function hasMediaTag(node) {
        if (!node || node.nodeType !== 1) return false;
        const tag = node.tagName;
        if (tag === 'VIDEO' || tag === 'IFRAME' || tag === 'SOURCE' || tag === 'INS') return true;
        return typeof node.querySelector === 'function' && Boolean(node.querySelector('video, iframe, ins.adsbygoogle'));
    }

    if (document.documentElement) {
        new MutationObserver(function (mutations) {
            let relevant = false;
            for (let i = 0; i < mutations.length; i++) {
                const m = mutations[i];
                if (m.type === 'attributes') {
                    if (m.target && (m.target.tagName === 'VIDEO' || m.target.tagName === 'SOURCE' || m.target.tagName === 'IFRAME')) {
                        relevant = true;
                        break;
                    }
                } else if (m.addedNodes && m.addedNodes.length) {
                    for (let j = 0; j < m.addedNodes.length; j++) {
                        if (hasMediaTag(m.addedNodes[j])) {
                            relevant = true;
                            break;
                        }
                    }
                    if (relevant) break;
                }
            }
            if (!relevant || mutationDebounceTimer) return;
            mutationDebounceTimer = setTimeout(function () {
                mutationDebounceTimer = null;
                collapseAdContainers();
                rectDirty = true;
                scanVideos(false, true);
            }, 600);
        }).observe(document.documentElement, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ['src', 'poster']
        });
    }

    function refreshIframeVideoRect() {
        if (lastVideoIframe && document.contains(lastVideoIframe) && lastChildRect) {
            const fr = lastVideoIframe.getBoundingClientRect();
            const shifted = {
                top: Math.round(fr.top + lastChildRect.top),
                bottom: Math.round(fr.top + lastChildRect.bottom),
                left: Math.round(fr.left + lastChildRect.left),
                right: Math.round(fr.left + lastChildRect.right)
            };
            cachedRect = shifted;
            publishVideoRect(shifted);
        }
    }

    window.addEventListener('scroll', function () {
        if (scrollRafPending) return;
        scrollRafPending = true;
        requestAnimationFrame(function () {
            scrollRafPending = false;
            rectDirty = true;
            refreshIframeVideoRect();
            scanVideos(false, true);
        });
    }, { passive: true });
    window.addEventListener('resize', function () {
        rectDirty = true;
        refreshIframeVideoRect();
        scanVideos(false, true);
    }, { passive: true });

    document.addEventListener('play', function () { rectDirty = true; scanVideos(true, true); }, true);
    document.addEventListener('pause', function () { scanVideos(true, false); }, true);
    document.addEventListener('loadedmetadata', function () { rectDirty = true; scanVideos(true, true); }, true);
    document.addEventListener('seeking', function () { scanVideos(true, false); }, true);
    document.addEventListener('seeked', function () { scanVideos(true, false); }, true);
    document.addEventListener('waiting', function () { scanVideos(true, false); }, true);
    document.addEventListener('playing', function () { scanVideos(true, false); }, true);

    let lastTimeUpdateAt = 0;
    document.addEventListener('timeupdate', function () {
        const now = Date.now();
        const interval = fsVideo ? 450 : 1200;
        if (now - lastTimeUpdateAt >= interval) {
            lastTimeUpdateAt = now;
            scanVideos(Boolean(fsVideo), false);
        }
    }, true);

    document.addEventListener('DOMContentLoaded', function () {
        syncAdRulesAndCosmetics();
        collapseAdContainers();
        rectDirty = true;
        scanVideos(false, true);
    }, { once: true });

    window.addEventListener('load', function () {
        collapseAdContainers();
        setTimeout(collapseAdContainers, 1200);
    }, { once: true });

    setInterval(function () {
        if (document.visibilityState === 'visible') {
            scanVideos(false, false);
        }
    }, 2000);
})();
