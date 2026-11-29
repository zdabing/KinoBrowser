(function () {
    'use strict';
    if (window.__zbrowserSnifferInstalled) return;
    window.__zbrowserSnifferInstalled = true;

    const MEDIA_REGEX = /\.(m3u8|mpd|mp4|webm|m4v|mov|flv)(\?|$|#)/i;
    const SUBTITLE_REGEX = /\.(vtt|srt|ass|ssa)(\?|$|#)/i;
    const SEEN_TTL_MS = 5000;
    const seenUrls = new Map();
    let lastSubtitleJson = '';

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

    function reportMedia(rawUrl, sourceTag) {
        const url = resolveUrl(rawUrl);
        if (!url) return;
        if (SUBTITLE_REGEX.test(url)) {
            reportSubtitlesFromDom();
            return;
        }
        const fromVideoEl = sourceTag === 'video-element' || sourceTag === 'source-element';
        const isYtVideo = /googlevideo\.com\/videoplayback/i.test(url);
        if (!MEDIA_REGEX.test(url) && !fromVideoEl && !isYtVideo) return;
        const now = Date.now();
        const prev = seenUrls.get(url);
        if (prev && (now - prev) < SEEN_TTL_MS) return;
        seenUrls.set(url, now);

        const videoEl = document.querySelector('video');
        const payload = {
            url: url,
            kind: detectKind(url),
            source: sourceTag || 'dom',
            pageUrl: window.location.href,
            pageTitle: document.title || '',
            poster: (videoEl && videoEl.poster) ? resolveUrl(videoEl.poster) : '',
            durationSec: (videoEl && Number.isFinite(videoEl.duration)) ? videoEl.duration : 0,
            width: (videoEl && videoEl.videoWidth) ? videoEl.videoWidth : 0,
            height: (videoEl && videoEl.videoHeight) ? videoEl.videoHeight : 0,
            isTopFrame: window.top === window.self,
            referrer: document.referrer || ''
        };

        try {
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

            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onSubtitlesDetected === 'function') {
                window.ZBrowserBridge.onSubtitlesDetected(json);
            } else if (window.top !== window.self && window.top) {
                window.top.postMessage({ __zbrowserSubtitles: tracks }, '*');
            }
        } catch (_) {}
    }

    if (window.top === window.self) {
        window.addEventListener('message', function (ev) {
            if (!ev || !ev.data) return;
            if (ev.data.__zbrowserMedia && window.ZBrowserBridge && typeof window.ZBrowserBridge.onMediaDetected === 'function') {
                const media = ev.data.__zbrowserMedia;
                if (media && media.url && !seenUrls.has(media.url)) {
                    seenUrls.set(media.url, Date.now());
                    window.ZBrowserBridge.onMediaDetected(JSON.stringify(media));
                }
            }
            if (ev.data.__zbrowserSubtitles && window.ZBrowserBridge && typeof window.ZBrowserBridge.onSubtitlesDetected === 'function') {
                window.ZBrowserBridge.onSubtitlesDetected(JSON.stringify(ev.data.__zbrowserSubtitles));
            }
        });
    }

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

    // Hook fetch
    try {
        const origFetch = window.fetch;
        if (typeof origFetch === 'function') {
            window.fetch = function (input) {
                try {
                    const url = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                    if (url) reportMedia(url, 'fetch');
                } catch (_) {}
                return origFetch.apply(this, arguments);
            };
        }
    } catch (_) {}

    // Hook XMLHttpRequest.open
    try {
        const origOpen = XMLHttpRequest.prototype.open;
        XMLHttpRequest.prototype.open = function (method, url) {
            try {
                if (typeof url === 'string') reportMedia(url, 'xhr');
            } catch (_) {}
            return origOpen.apply(this, arguments);
        };
    } catch (_) {}

    function scanDom() {
        try {
            document.querySelectorAll('video').forEach(function (v) {
                if (v.currentSrc) reportMedia(v.currentSrc, 'video-element');
                if (v.src) reportMedia(v.src, 'video-element');
                v.querySelectorAll('source[src]').forEach(function (s) {
                    reportMedia(s.getAttribute('src'), 'source-element');
                });
            });
            reportSubtitlesFromDom();
        } catch (_) {}
    }

    if (document.documentElement) {
        new MutationObserver(scanDom).observe(document.documentElement, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ['src', 'poster', 'label', 'srclang']
        });
    }
    document.addEventListener('DOMContentLoaded', scanDom, { once: true });
    window.addEventListener('load', scanDom, { once: true });
})();
