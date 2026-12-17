(function () {
    'use strict';
    if (window.__zbSharedHelpers) return;

    function computeBufferedSec(video) {
        try {
            if (!video || !video.buffered || video.buffered.length === 0) return 0;
            return video.buffered.end(video.buffered.length - 1) || 0;
        } catch (_) {
            return 0;
        }
    }

    function computeEffectiveReferer(targetUrl) {
        try {
            const pageHref = window.location.href || '';
            if (!/^https?:\/\//i.test(pageHref)) return '';
            const metaRef = document.querySelector('meta[name="referrer"]');
            const rawPolicy = ((metaRef && metaRef.getAttribute('content')) || document.referrerPolicy || 'strict-origin-when-cross-origin')
                .trim()
                .toLowerCase();
            const policy = rawPolicy === 'never' ? 'no-referrer'
                : (rawPolicy === 'always' ? 'unsafe-url'
                    : (rawPolicy === 'default' ? 'strict-origin-when-cross-origin' : rawPolicy));
            const from = new URL(pageHref);
            const to = new URL(targetUrl, pageHref);
            const same = from.origin === to.origin;
            const downgrade = from.protocol === 'https:' && to.protocol === 'http:';
            if (policy === 'no-referrer' || (policy === 'same-origin' && !same)) return '';
            if (policy === 'unsafe-url') return from.href;
            if (downgrade && policy !== 'origin' && policy !== 'origin-when-cross-origin') return '';
            if (policy === 'no-referrer-when-downgrade' || (same && policy !== 'origin' && policy !== 'strict-origin')) {
                return from.href;
            }
            return from.origin + '/';
        } catch (_) {
            return '';
        }
    }

    function computeEffectiveOrigin(targetUrl) {
        try {
            const pageOrigin = window.location.origin || '';
            if (!/^https?:\/\//i.test(pageOrigin)) return '';
            const to = new URL(targetUrl, window.location.href);
            if (!/^https?:$/i.test(to.protocol)) return '';
            return to.origin !== pageOrigin ? pageOrigin : '';
        } catch (_) {
            return '';
        }
    }

    const GENERIC_TITLE_RE = /^(?:loading|player|video\s*player|untitled|document|index|play|watch|home|just\s*a\s*moment|attention\s*required|checking\s*your\s*browser|404|403|502|503|加载中|正在加载|请稍候|缓冲中|播放器|视频播放|在线播放|视频详情|无标题|未知视频|首页|未命名)(?:[\s.!…·-]+)?$/i;
    const TITLE_NOISE_SEGMENT_RE = /^(?:(?:免费)?(?:在线|高清|超清|蓝光|流畅)?(?:观看|播放|完整版|未删减)|播放器|影视官网|[a-z0-9-]+(?:\.[a-z0-9-]+)+)$/i;
    const VIDEO_LD_TYPE_RE = /^(?:videoobject|movie|tvepisode|tvseries|episode|clip)$/i;

    function cleanTitleCandidate(raw, host) {
        let text = String(raw || '').replace(/\s+/g, ' ').trim();
        if (!text || text.length < 2 || /^https?:\/\//i.test(text)) return '';
        const lowerHost = String(host || '').replace(/^www\./i, '').toLowerCase();
        while (true) {
            const match = text.match(/^(.*?)\s*[-_|—·]\s*([^-_|—·]+)$/);
            if (!match) break;
            const head = match[1].trim();
            const tail = match[2].trim();
            const tailNorm = tail.replace(/^www\./i, '').toLowerCase();
            if (head.length >= 2 && (!tail || TITLE_NOISE_SEGMENT_RE.test(tail) || (lowerHost && tailNorm === lowerHost))) {
                text = head;
            } else {
                break;
            }
        }
        const textNorm = text.replace(/^www\./i, '').toLowerCase();
        if (!text || text.length < 2 || GENERIC_TITLE_RE.test(text) || (lowerHost && textNorm === lowerHost)) return '';
        return text.slice(0, 160);
    }

    function findJsonLdTitle(node, host, depth) {
        const d = depth || 0;
        if (!node || d > 4) return '';
        if (Array.isArray(node)) {
            for (let i = 0; i < node.length; i++) {
                const hit = findJsonLdTitle(node[i], host, d + 1);
                if (hit) return hit;
            }
            return '';
        }
        if (typeof node !== 'object') return '';
        const rawTypes = Array.isArray(node['@type']) ? node['@type'] : [node['@type']];
        const matched = rawTypes.some(function (t) {
            return typeof t === 'string' && VIDEO_LD_TYPE_RE.test(t.replace(/^https?:\/\/schema\.org\//i, ''));
        });
        if (matched) {
            const hit = cleanTitleCandidate(node.name || node.headline, host);
            if (hit) return hit;
        }
        if (node['@graph']) {
            const hit = findJsonLdTitle(node['@graph'], host, d + 1);
            if (hit) return hit;
        }
        return '';
    }

    function extractCleanPageTitle() {
        try {
            if (typeof document === 'undefined') return '';
            const href = (window.location && window.location.href) || '';
            let host = '';
            try { host = href ? new URL(href).hostname : ''; } catch (_) { host = ''; }
            if (typeof document.querySelectorAll === 'function') {
                const ldScripts = document.querySelectorAll('script[type="application/ld+json"]');
                for (let i = 0; i < ldScripts.length; i++) {
                    const raw = (ldScripts[i].textContent || '').trim();
                    if (!raw) continue;
                    try {
                        const hit = findJsonLdTitle(JSON.parse(raw), host, 0);
                        if (hit) return hit;
                    } catch (_) {}
                }
            }
            if (typeof document.querySelector === 'function') {
                const metaSelectors = [
                    'meta[property="og:title"]',
                    'meta[name="twitter:title"]',
                    'meta[name="title"]',
                    '[itemprop="name"]'
                ];
                for (let i = 0; i < metaSelectors.length; i++) {
                    try {
                        const el = document.querySelector(metaSelectors[i]);
                        const candidate = (el && ((el.getAttribute && el.getAttribute('content')) || el.textContent)) || '';
                        const hit = cleanTitleCandidate(candidate, host);
                        if (hit) return hit;
                    } catch (_) {}
                }
                const headingSelectors = [
                    'h1.video-title', 'h1.title', '.video-title', '.vod-title', '.play-title',
                    '.player-title', '.media-title', '#video-title', '[data-video-title]',
                    'main h1', 'article h1', 'h1'
                ];
                for (let i = 0; i < headingSelectors.length; i++) {
                    try {
                        const el = document.querySelector(headingSelectors[i]);
                        const candidate = (el && ((el.getAttribute && el.getAttribute('data-video-title')) || el.textContent)) || '';
                        const hit = cleanTitleCandidate(candidate, host);
                        if (hit) return hit;
                    } catch (_) {}
                }
            }
            return cleanTitleCandidate(document.title || '', host) || (document.title || '').trim();
        } catch (_) {
            return (typeof document !== 'undefined' && document.title) ? document.title : '';
        }
    }

    function findCreatePlayerBlock(text) {
        const match = /\bcreatePlayer\s*\(\s*\{/i.exec(String(text || ''));
        if (!match) return '';
        const start = match.index + match[0].length - 1;
        const rest = text.slice(start);
        let depth = 0;
        let quote = '';
        let escaped = false;
        for (let i = 0; i < rest.length; i++) {
            const ch = rest[i];
            if (quote) {
                if (escaped) escaped = false;
                else if (ch === '\\') escaped = true;
                else if (ch === quote) quote = '';
                continue;
            }
            if (ch === "'" || ch === '"' || ch === '`') {
                quote = ch;
            } else if (ch === '{') {
                depth += 1;
            } else if (ch === '}') {
                depth -= 1;
                if (depth === 0) return rest.slice(0, i + 1);
            }
        }
        return '';
    }

    function extractJsScalarField(block, name) {
        const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        const re = new RegExp('(?:^|[{\\s,])(?:["\']?' + escaped + '["\']?)\\s*:\\s*(?:"([^"\\r\\n\\\\]*(?:\\\\.[^"\\r\\n\\\\]*)*)"|\'([^\'\\r\\n\\\\]*(?:\\\\.[^\'\\r\\n\\\\]*)*)\'|(-?\\d+(?:\\.\\d+)?))', 'm');
        const m = re.exec(block);
        if (!m) return undefined;
        if (m[1] !== undefined) return m[1].replace(/\\\//g, '/');
        if (m[2] !== undefined) return m[2].replace(/\\\//g, '/');
        if (m[3] !== undefined) {
            const n = Number(m[3]);
            return Number.isFinite(n) ? n : m[3];
        }
        return undefined;
    }

    let lastTokenSessionKey = '';
    function publishNormalizedTokenSession(rawObj, onCaptured) {
        if (!rawObj || typeof rawObj !== 'object' || typeof onCaptured !== 'function') return false;
        const href = (window.location && window.location.href) || '';
        if (!/^https?:\/\//i.test(href)) return false;
        let playerUrl = '';
        let origin = '';
        try {
            const u = new URL(rawObj.playerUrl || href, href);
            if (!/^https?:$/i.test(u.protocol)) return false;
            u.hash = '';
            playerUrl = u.href;
            origin = u.origin;
        } catch (_) {
            return false;
        }
        const readStr = function (key) {
            const v = rawObj[key];
            if (typeof v === 'string') return v.replace(/\\\//g, '/').trim();
            if (typeof v === 'number' && Number.isFinite(v)) return String(v);
            return '';
        };
        const movieId = readStr('movieId');
        const sessionId = readStr('sessionId');
        const apiSecret = readStr('apiSecret');
        if (!movieId || !sessionId || !apiSecret) return false;
        const guidId = readStr('guidId');
        const issuedRaw = rawObj.apiSecretIssuedAt;
        const timeDiffVal = rawObj.timeDiffMs !== undefined ? Number(rawObj.timeDiffMs) : Number(rawObj.timeDiff);
        const key = origin + '|' + movieId + '|' + sessionId + '|' + apiSecret;
        if (key === lastTokenSessionKey) return true;
        lastTokenSessionKey = key;

        const payload = {
            origin: origin,
            playerUrl: playerUrl,
            sessionId: sessionId,
            movieId: movieId,
            guidId: guidId,
            apiSecret: apiSecret,
            timeDiffMs: Number.isFinite(timeDiffVal) ? Math.trunc(timeDiffVal) : 0
        };
        if (issuedRaw !== undefined && issuedRaw !== null && issuedRaw !== '') {
            payload.apiSecretIssuedAt = issuedRaw;
        }
        try {
            const docCookie = (typeof document !== 'undefined' && typeof document.cookie === 'string')
                ? document.cookie.trim()
                : '';
            if (docCookie && !/[\r\n\0]/.test(docCookie) && origin === window.location.origin) {
                payload.cookie = docCookie;
            }
        } catch (_) {}
        onCaptured(payload);
        return true;
    }

    function scanCreatePlayerTokenSession(onCaptured) {
        try {
            if (typeof onCaptured !== 'function') return;
            const href = (window.location && window.location.href) || '';
            if (!/^https?:\/\//i.test(href)) return;
            const scripts = document.querySelectorAll('script:not([src])');
            for (let i = 0; i < scripts.length; i++) {
                const txt = scripts[i].textContent || '';
                if (!txt || txt.indexOf('createPlayer') === -1) continue;
                const block = findCreatePlayerBlock(txt);
                if (!block) continue;
                let parsedObj = null;
                try {
                    const candidate = JSON.parse(block);
                    if (candidate && typeof candidate === 'object' && !Array.isArray(candidate)) {
                        parsedObj = candidate;
                    }
                } catch (_) {
                    parsedObj = null;
                }
                if (!parsedObj) {
                    parsedObj = {};
                    const fields = ['movieId', 'sessionId', 'guidId', 'apiSecret', 'apiSecretIssuedAt', 'timeDiff'];
                    for (let f = 0; f < fields.length; f++) {
                        const val = extractJsScalarField(block, fields[f]);
                        if (val !== undefined) parsedObj[fields[f]] = val;
                    }
                }
                if (publishNormalizedTokenSession(parsedObj, onCaptured)) return;
            }
        } catch (_) {}
    }

    function isStandaloneInlineM3u8(content) {
        if (!content || typeof content !== 'string') return false;
        const trimmed = content.trim();
        if (trimmed.indexOf('#EXTM3U') !== 0) return false;
        if (trimmed.indexOf('#GAZE-U4') !== -1 || trimmed.indexOf('\n!u4') !== -1 || trimmed.indexOf('\r\n!u4') !== -1) {
            return true;
        }
        const lines = trimmed.split(/\r?\n/);
        let uriCount = 0;
        for (let i = 0; i < lines.length; i++) {
            const line = lines[i].trim();
            if (!line) continue;
            if (line.charCodeAt(0) === 35) {
                if (line.indexOf('URI="') !== -1) {
                    const re = /URI="([^"]+)"/g;
                    let m;
                    while ((m = re.exec(line)) !== null) {
                        const u = (m[1] || '').trim();
                        if (u && !/^https?:\/\//i.test(u) && u.indexOf('data:') !== 0) return false;
                    }
                }
            } else {
                if (!/^https?:\/\//i.test(line)) return false;
                uriCount += 1;
            }
        }
        return uriCount > 0;
    }

    function createMseController(opts) {
        const pickVideo = opts.pickVideo;
        const onEnded = opts.onEnded;
        let mseEndpoint = '';
        let mseUploadChain = Promise.resolve();
        let mseFastTimer = null;

        function stop(restoreVideo) {
            mseEndpoint = '';
            if (mseFastTimer) {
                clearInterval(mseFastTimer);
                mseFastTimer = null;
            }
            try { window.postMessage({ __zbMseControl: { active: false } }, '*'); } catch (_) {}
            if (restoreVideo) {
                const v = pickVideo();
                if (v) {
                    try {
                        v.muted = false;
                        v.playbackRate = 1.0;
                    } catch (_) {}
                }
            }
        }

        function findContiguousBufferedEnd(video, curTime) {
            try {
                if (!video || !video.buffered || video.buffered.length === 0) return -1;
                for (let i = 0; i < video.buffered.length; i++) {
                    const s = video.buffered.start(i);
                    const e = video.buffered.end(i);
                    if (curTime >= s - 0.15 && curTime <= e + 0.15) {
                        return e;
                    }
                }
            } catch (_) {}
            return -1;
        }

        function enqueueUpload(track, bytes, meta) {
            if (!mseEndpoint || !bytes || !bytes.byteLength) return;
            const info = meta || {};
            const target = mseEndpoint +
                '&track=' + encodeURIComponent(track || 'video') +
                '&bid=' + encodeURIComponent(info.bufferId || '') +
                '&mime=' + encodeURIComponent(info.mime || '') +
                '&init=' + (info.isInit ? '1' : '0');
            const payload = bytes;
            mseUploadChain = mseUploadChain.then(function () {
                if (!mseEndpoint) return;
                return fetch(target, {
                    method: 'POST',
                    body: payload,
                    keepalive: payload.byteLength < 60 * 1024
                }).catch(function () {});
            });
        }

        function start(endpoint, fastMode) {
            stop(false);
            mseEndpoint = String(endpoint || '');
            if (!mseEndpoint) return;
            try { window.postMessage({ __zbMseControl: { active: true } }, '*'); } catch (_) {}
            const v = pickVideo();
            if (v) {
                try {
                    if (v.paused || v.ended) {
                        const p = v.play();
                        if (p && typeof p.catch === 'function') p.catch(function () {});
                    }
                } catch (_) {}
                if (fastMode) {
                    try {
                        v.muted = true;
                        v.playbackRate = 8.0;
                    } catch (_) {}
                    let lastJumpedBufEnd = -1;
                    mseFastTimer = setInterval(function () {
                        const vid = pickVideo();
                        if (!vid || !mseEndpoint) {
                            stop(true);
                            return;
                        }
                        const dur = Number.isFinite(vid.duration) ? vid.duration : 0;
                        const cur = Number.isFinite(vid.currentTime) ? vid.currentTime : 0;
                        const contigEnd = findContiguousBufferedEnd(vid, cur);
                        if (vid.ended || (dur > 10 && cur >= dur - 1.2)) {
                            mseUploadChain.finally(function () {
                                stop(true);
                                if (typeof onEnded === 'function') onEnded();
                            });
                            return;
                        }
                        if (vid.paused) {
                            try {
                                const p = vid.play();
                                if (p && typeof p.catch === 'function') p.catch(function () {});
                            } catch (_) {}
                        }
                        if (contigEnd > cur + 2.2 && (dur <= 0 || contigEnd < dur - 0.6)) {
                            if (lastJumpedBufEnd < 0 || contigEnd >= lastJumpedBufEnd + 1.2 || contigEnd - cur > 6.0) {
                                lastJumpedBufEnd = contigEnd;
                                try { vid.currentTime = Math.max(cur + 1.0, contigEnd - 0.8); } catch (_) {}
                            }
                        }
                    }, 150);
                }
            }
        }

        return {
            start: start,
            stop: stop,
            enqueueUpload: enqueueUpload
        };
    }

    window.__zbSharedHelpers = {
        computeBufferedSec: computeBufferedSec,
        computeEffectiveReferer: computeEffectiveReferer,
        computeEffectiveOrigin: computeEffectiveOrigin,
        extractCleanPageTitle: extractCleanPageTitle,
        publishNormalizedTokenSession: publishNormalizedTokenSession,
        scanCreatePlayerTokenSession: scanCreatePlayerTokenSession,
        isStandaloneInlineM3u8: isStandaloneInlineM3u8,
        createMseController: createMseController
    };
})();
