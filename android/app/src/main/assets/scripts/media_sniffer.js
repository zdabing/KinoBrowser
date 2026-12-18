(function () {
    'use strict';
    if (window.__zbrowserSnifferInstalled) return;
    window.__zbrowserSnifferInstalled = true;

    const __mseToken = typeof window.__zbMseToken === 'string' ? window.__zbMseToken : '';
    try { delete window.__zbMseToken; } catch (_) {}

    const MEDIA_REGEX = /\.(m3u8|mpd|mp4|webm|m4v|mov|flv)(\?|$|#)/i;
    const SUBTITLE_REGEX = /\.(vtt|srt|ass|ssa)(\?|$|#)/i;
    const SEEN_TTL_MS = 5000;
    const seenUrls = new Map();
    let lastSubtitleJson = '';
    let lastInlineSig = '';

    function resolveUrl(raw) {
        if (!raw || typeof raw !== 'string') return '';
        const trimmed = raw.trim();
        if (!trimmed || trimmed.startsWith('blob:') || trimmed.startsWith('data:')) return '';
        try {
            const urlObj = new URL(trimmed, window.location.href);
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

    function detectKind(url) {
        if (/\.m3u8(\?|$|#)/i.test(url)) return 'hls';
        if (/\.mpd(\?|$|#)/i.test(url)) return 'dash';
        if (/\.mp4(\?|$|#)/i.test(url) || /mime=video%2Fmp4|mime=video\/mp4/i.test(url)) return 'mp4';
        if (/\.webm(\?|$|#)/i.test(url) || /mime=video%2Fwebm|mime=video\/webm/i.test(url)) return 'webm';
        return 'media';
    }

    function postHost(type, data) {
        try {
            if (window.__zbHostBridge && typeof window.__zbHostBridge.postMessage === 'function') {
                window.__zbHostBridge.postMessage(JSON.stringify({ type: type, data: data }));
                return true;
            }
        } catch (_) {}
        return false;
    }

    function reportSingleSubtitle(rawUrl) {
        const subUrl = resolveUrl(rawUrl);
        if (!subUrl) return;
        const now = Date.now();
        const prev = seenUrls.get('sub:' + subUrl);
        if (prev && (now - prev) < SEEN_TTL_MS) return;
        seenUrls.set('sub:' + subUrl, now);
        try {
            const pathOnly = subUrl.split(/[?#]/)[0];
            const label = decodeURIComponent(pathOnly.split('/').pop() || '外挂字幕').slice(0, 40);
            const list = [{ url: subUrl, label: label, lang: '', isDefault: true }];
            if (postHost('subtitles', list)) return;
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onSubtitlesDetected === 'function') {
                window.ZBrowserBridge.onSubtitlesDetected(JSON.stringify(list));
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserSubtitles: list }, '*');
            }
        } catch (_) {}
    }

    function reportInlineM3u8(txt) {
        if (!txt || typeof txt !== 'string') return;
        const trimmed = txt.trimStart();
        if (trimmed.indexOf('#EXTM3U') !== 0) return;
        const helpers = window.__zbSharedHelpers;
        if (helpers && typeof helpers.isStandaloneInlineM3u8 === 'function' && !helpers.isStandaloneInlineM3u8(trimmed)) {
            return;
        }
        const sig = trimmed.length + ':' + trimmed.slice(0, 96);
        if (sig === lastInlineSig) return;
        lastInlineSig = sig;
        try {
            const cleanTitle = (helpers && helpers.extractCleanPageTitle)
                ? helpers.extractCleanPageTitle()
                : (document.title || '');
            const titleArg = window.top === window.self ? cleanTitle : '';
            if (postHost('inlineM3u8', { content: trimmed, pageTitle: titleArg })) return;
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onInlineM3u8Detected === 'function') {
                window.ZBrowserBridge.onInlineM3u8Detected(trimmed, titleArg);
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserInlineM3u8: { content: trimmed } }, '*');
            }
        } catch (_) {}
    }

    function sendTokenSessionPayload(payload) {
        if (!payload || typeof payload !== 'object') return;
        try {
            if (postHost('tokenSession', payload)) return;
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onTokenSessionCaptured === 'function') {
                window.ZBrowserBridge.onTokenSessionCaptured(JSON.stringify(payload));
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserTokenSession: payload }, '*');
            }
        } catch (_) {}
    }

    function sendTokenRefreshPayload(payload) {
        if (!payload || typeof payload !== 'object' || !payload.token || !payload.expires) return;
        try {
            if (postHost('tokenRefresh', payload)) return;
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onSignedTokenRefreshed === 'function') {
                window.ZBrowserBridge.onSignedTokenRefreshed(JSON.stringify(payload));
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserTokenRefresh: payload }, '*');
            }
        } catch (_) {}
    }

    function reportMedia(rawUrl, sourceTag, explicitKind) {
        const url = resolveUrl(rawUrl);
        if (!url) return;
        if (!explicitKind && SUBTITLE_REGEX.test(url)) {
            reportSingleSubtitle(url);
            return;
        }
        const fromVideoEl = sourceTag === 'video-element' || sourceTag === 'source-element';
        const pathOnly = url.split(/[?#]/)[0];
        if (!fromVideoEl && !explicitKind && /\.(php|asp|aspx|jsp|html?|js|css|json)(\/|$)/i.test(pathOnly)) return;
        const isYtVideo = /googlevideo\.com\/videoplayback/i.test(url);
        if (!explicitKind && !MEDIA_REGEX.test(pathOnly) && !fromVideoEl && !isYtVideo) return;
        const now = Date.now();
        const prev = seenUrls.get(url);
        if (prev && (now - prev) < SEEN_TTL_MS) return;
        seenUrls.set(url, now);

        const helpers = window.__zbSharedHelpers;
        const effectiveReferer = (helpers && helpers.computeEffectiveReferer)
            ? helpers.computeEffectiveReferer(url)
            : '';
        const effectiveOrigin = (helpers && helpers.computeEffectiveOrigin)
            ? helpers.computeEffectiveOrigin(url)
            : '';
        const cleanTitle = (helpers && helpers.extractCleanPageTitle)
            ? helpers.extractCleanPageTitle()
            : (document.title || '');

        const videoEl = document.querySelector('video');
        const payload = {
            url: url,
            kind: explicitKind || detectKind(url),
            source: sourceTag || 'dom',
            pageUrl: window.location.href,
            pageTitle: cleanTitle,
            poster: (videoEl && videoEl.poster) ? resolveUrl(videoEl.poster) : '',
            durationSec: (videoEl && Number.isFinite(videoEl.duration)) ? videoEl.duration : 0,
            width: (videoEl && videoEl.videoWidth) ? videoEl.videoWidth : 0,
            height: (videoEl && videoEl.videoHeight) ? videoEl.videoHeight : 0,
            isTopFrame: window.top === window.self,
            referer: effectiveReferer,
            origin: effectiveOrigin,
            referrer: document.referrer || ''
        };

        try {
            if (postHost('media', payload)) return;
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onMediaDetected === 'function') {
                window.ZBrowserBridge.onMediaDetected(JSON.stringify(payload));
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserMedia: payload }, '*');
            }
        } catch (_) {}
    }

    function reportSubtitlesFromDom() {
        try {
            const tracks = Array.from(document.querySelectorAll('video track[src]')).map(function (t) {
                return {
                    url: resolveUrl(t.getAttribute('src')),
                    label: t.label || t.srclang || 'Subtitles',
                    lang: t.srclang || '',
                    isDefault: Boolean(t.default)
                };
            }).filter(function (item) { return Boolean(item.url); });

            const json = JSON.stringify(tracks);
            if (json === lastSubtitleJson) return;
            lastSubtitleJson = json;

            if (postHost('subtitles', tracks)) return;
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onSubtitlesDetected === 'function') {
                window.ZBrowserBridge.onSubtitlesDetected(json);
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserSubtitles: tracks }, '*');
            }
        } catch (_) {}
    }

    // Shared MSE upload + chase controller (single source in token_session_sniffer.js)
    const mseController = (window.__zbSharedHelpers && window.__zbSharedHelpers.createMseController)
        ? window.__zbSharedHelpers.createMseController({
            pickVideo: function () {
                const vs = document.getElementsByTagName('video');
                return vs.length ? vs[0] : null;
            },
            onEnded: function () {
                try {
                    if (postHost('mseRecordEnded', {})) return;
                    if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onMseRecordEnded === 'function') {
                        window.ZBrowserBridge.onMseRecordEnded();
                    }
                } catch (_) {}
            }
        })
        : { start: function () {}, stop: function () {}, enqueueUpload: function () {} };

    window.__zbStartMseRecord = function (endpoint, fastMode, tok) {
        if (!__mseToken || tok !== __mseToken) return;
        mseController.start(endpoint, fastMode);
    };
    window.__zbStopMseRecord = function (restoreVideo, tok) {
        if (!__mseToken || tok !== __mseToken) return;
        mseController.stop(restoreVideo);
    };

    // Bridge standardized events from same-window page_sniffer_core.js to ZBrowserBridge
    window.addEventListener('message', function (ev) {
        if (!ev || ev.source !== window || !ev.data) return;
        const d = ev.data;
        if (d.__zbSniffedMedia && d.__zbSniffedMedia.url) {
            reportMedia(d.__zbSniffedMedia.url, 'net-core', d.__zbSniffedMedia.kind || '');
        } else if (d.__zbSniffedSubtitle && d.__zbSniffedSubtitle.url) {
            reportSingleSubtitle(d.__zbSniffedSubtitle.url);
        } else if (d.__zbInlineM3u8 && d.__zbInlineM3u8.content) {
            reportInlineM3u8(d.__zbInlineM3u8.content);
        } else if (d.__zbTokenSession && typeof d.__zbTokenSession === 'object') {
            const helpers = window.__zbSharedHelpers;
            if (helpers && typeof helpers.publishNormalizedTokenSession === 'function') {
                helpers.publishNormalizedTokenSession(d.__zbTokenSession, sendTokenSessionPayload);
            } else {
                sendTokenSessionPayload(d.__zbTokenSession);
            }
        } else if (d.__zbTokenRefresh && typeof d.__zbTokenRefresh === 'object') {
            sendTokenRefreshPayload(d.__zbTokenRefresh);
        } else if (d.__zbMseChunk && d.__zbMseChunk.bytes) {
            mseController.enqueueUpload(d.__zbMseChunk.track, d.__zbMseChunk.bytes, {
                bufferId: d.__zbMseChunk.bufferId || '',
                mime: d.__zbMseChunk.mime || '',
                isInit: Boolean(d.__zbMseChunk.isInit)
            });
        } else if (window.top === window.self) {
            if (d.__zbrowserMedia && window.ZBrowserBridge && typeof window.ZBrowserBridge.onMediaDetected === 'function') {
                const media = d.__zbrowserMedia;
                if (media && media.url && !seenUrls.has(media.url)) {
                    seenUrls.set(media.url, Date.now());
                    window.ZBrowserBridge.onMediaDetected(JSON.stringify(media));
                }
            } else if (d.__zbrowserSubtitles && window.ZBrowserBridge && typeof window.ZBrowserBridge.onSubtitlesDetected === 'function') {
                window.ZBrowserBridge.onSubtitlesDetected(JSON.stringify(d.__zbrowserSubtitles));
            } else if (d.__zbrowserInlineM3u8 && d.__zbrowserInlineM3u8.content) {
                reportInlineM3u8(d.__zbrowserInlineM3u8.content);
            } else if (d.__zbrowserTokenSession && typeof d.__zbrowserTokenSession === 'object') {
                sendTokenSessionPayload(d.__zbrowserTokenSession);
            } else if (d.__zbrowserTokenRefresh && typeof d.__zbrowserTokenRefresh === 'object') {
                sendTokenRefreshPayload(d.__zbrowserTokenRefresh);
            }
        }
    });

    // Hook HTMLMediaElement.src property
    try {
        const desc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src');
        if (desc && desc.set && desc.configurable) {
            Object.defineProperty(HTMLMediaElement.prototype, 'src', {
                configurable: true,
                enumerable: desc.enumerable,
                get: function () { return desc.get.call(this); },
                set: function (val) {
                    reportMedia(val, 'video-element');
                    return desc.set.call(this, val);
                }
            });
        }
    } catch (_) {}

    // Hook setAttribute('src', ...)
    try {
        const origSetAttr = Element.prototype.setAttribute;
        Element.prototype.setAttribute = function (name, value) {
            if (typeof name === 'string' && name.toLowerCase() === 'src' && (this.tagName === 'VIDEO' || this.tagName === 'SOURCE')) {
                reportMedia(value, 'setAttribute');
            }
            return origSetAttr.apply(this, arguments);
        };
    } catch (_) {}

    function scanCreatePlayerTokenSession() {
        if (window.__zbSharedHelpers && window.__zbSharedHelpers.scanCreatePlayerTokenSession) {
            window.__zbSharedHelpers.scanCreatePlayerTokenSession(sendTokenSessionPayload);
        }
    }

    function scanDom() {
        try {
            const videos = document.getElementsByTagName('video');
            for (let i = 0; i < videos.length; i++) {
                const v = videos[i];
                if (v.currentSrc) reportMedia(v.currentSrc, 'video-element');
                if (v.src) reportMedia(v.src, 'video-element');
                const sources = v.getElementsByTagName('source');
                for (let j = 0; j < sources.length; j++) {
                    reportMedia(sources[j].getAttribute('src'), 'source-element');
                }
            }
            if (videos.length > 0) {
                reportSubtitlesFromDom();
            }
        } catch (_) {}
    }

    let domScanTimer = null;
    function scheduleDomScan(mutations) {
        if (domScanTimer) return;
        let relevant = false;
        for (let i = 0; i < mutations.length; i++) {
            const m = mutations[i];
            if (m.type === 'attributes') {
                const tag = m.target && m.target.tagName;
                if (tag === 'VIDEO' || tag === 'SOURCE' || tag === 'TRACK') {
                    relevant = true;
                    break;
                }
            } else if (m.addedNodes && m.addedNodes.length) {
                for (let j = 0; j < m.addedNodes.length; j++) {
                    const n = m.addedNodes[j];
                    if (n && n.nodeType === 1) {
                        const tag = n.tagName;
                        if (tag === 'VIDEO' || tag === 'SOURCE' || tag === 'TRACK' || tag === 'IFRAME' ||
                            (n.getElementsByTagName && n.getElementsByTagName('video').length > 0)) {
                            relevant = true;
                            break;
                        }
                    }
                }
                if (relevant) break;
            }
        }
        if (!relevant) return;
        domScanTimer = setTimeout(function () {
            domScanTimer = null;
            scanDom();
        }, 600);
    }

    if (document.documentElement) {
        new MutationObserver(scheduleDomScan).observe(document.documentElement, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ['src', 'poster', 'label', 'srclang']
        });
    }
    document.addEventListener('DOMContentLoaded', function () {
        scanDom();
        scanCreatePlayerTokenSession();
    }, { once: true });
    window.addEventListener('load', function () {
        scanDom();
        scanCreatePlayerTokenSession();
    }, { once: true });
    window.addEventListener('pageshow', function (ev) {
        if (!ev || !ev.persisted) return;
        seenUrls.clear();
        lastSubtitleJson = '';
        scanDom();
        scanCreatePlayerTokenSession();
    });
})();
