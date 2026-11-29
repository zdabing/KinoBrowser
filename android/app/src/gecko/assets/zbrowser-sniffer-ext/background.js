(function () {
    'use strict';

    const NATIVE_APP = 'zbrowserSniffer';
    const PLAYLIST_URL_RE = /\.(m3u8|mpd)(\?|$|#)/i;
    const VIDEO_URL_RE = /\.(mp4|webm|mov|m4v|flv)(\?|$|#)/i;
    const FAST_SKIP_RE = /\.(ts|m4s|aac|png|jpe?g|webp|gif|svg|ico|woff2?|ttf|css)(\?|$|#)/i;
    const SEEN_TTL_MS = 15000;

    const BLOCKED_AD_HOSTS = [
        'doubleclick.net', 'googlesyndication.com', 'googleadservices.com', 'adservice.google.com',
        'google-analytics.com', 'googletagmanager.com', 'an.yandex.ru', 'sentry-cdn.com', 'sentry.io', 'bugsnag.com', 'd2wy8f7a9ursnm.cloudfront.net',
        'popads.net', 'popcash.net', 'propellerads.com', 'exoclick.com', 'exosrv.com', 'exdynsrv.com',
        'juicyads.com', 'jads.co', 'adtng.com', 'trafficjunky.net', 'trafficfactory.biz',
        'adsterra.com', 'onclickalgo.com', 'onclkds.com', 'onclickmax.com', 'onclickperformance.com',
        'realsrv.com', 'tsyndicate.com', 'magsrv.com', 'hilltopads.net', 'clickadu.com', 'clickadilla.com',
        'admaven.com', 'monetag.com', 'alwingulla.com',
        'saawsedge.com', 'strpst.com', 'stripchat.com', 'stripst.com', 'striptracking.com',
        'doppiocdn.com', 'doppiocdn.net', 'doppiocdn.org', 'doppiocdn.live',
        'xlirdr.com', 'rmhfrtnd.com', 'bngpt.com', 'bongacams.com', 'chaturbate.com',
        'myavlive.com', 'livejasmin.com', 'cam4.com', 'awempire.com', 'mnaspm.com', 'o333o.com',
        'trafficstars.com', 'ts-srv.com', 'adspyglass.com', 'adsco.re', 'twinrdengine.com',
        'topcreativeformat.com', 'highperformanceformat.com', 'profitablecpmrate.com', 'effectivegatecpm.com',
        'greentrafsa.com', 'eix304.com', 'luugy.com', 'attirecideryeah.com',
        'acscdn.com', 'dtscout.com', 'betterbanner.org', 'pushame.com', 'wpadmngr.com', 'bidgear.com',
        'criteo.com', 'criteo.net', 'taboola.com', 'outbrain.com', 'mgid.com',
        'adnxs.com', 'rubiconproject.com', 'pubmatic.com', 'openx.net', 'revcontent.com',
        'bidvertiser.com', 'a-ads.com', 'adskeeper.co.uk', 'adcash.com', 'ero-advertising.com',
        'plugrush.com', 'adblade.com', 'infolinks.com', 'adform.net', 'smartadserver.com',
        'scorecardresearch.com', 'quantserve.com', 'hotjar.com', 'histats.com', 'statcounter.com',
        'cloudflareinsights.com', 'doubleverify.com', 'moatads.com', 'mc.yandex.ru', 'connect.facebook.net',
        'union.baidu.com', 'cpro.baidu.com', 'pos.baidu.com', 'hm.baidu.com', 'eclick.baidu.com',
        'tanx.com', 'alimama.com', 'cnzz.com', '51.la', 'miaozhen.com',
        'pangle-global.com', 'pangolin-sdk-toutiao.com', 'ads.youtube.com', 'amazon-adsystem.com',
        'media.net', 'casalemedia.com', 'adsrvr.org'
    ];
    const AD_SUBDOMAIN_RE = /^(ad[sx]?\d*|adserver|pop(under|up)?|smartpop|syndication|banners?|clicks?|trk|tracker|pixel|creative|promo|delivery|aff)\./i;
    const FIRST_PARTY_AD_HINTS = [
        '/banners/pr_advertising', '_ads_banner', '/ads/ads.js', '/pagead/',
        '/adserver/', '/vast.xml', '/vpaid', '/popunder', '/ads/prebid', '/banner_ad', '/adclick'
    ];
    const BLOCKED_PATH_HINTS = [
        '/vast.xml', '/vpaid', '/popunder', '/pagead/', '/ads/prebid', '/adserver/', '/adclick', '/banner_ad',
        '/banners/', '/ads/ads.js', 'bugsnag.min.js', 'bugsnag.js', 'campaignid=', 'campaigntype=', 'creativeid=', 'smartpop', 'traffictype=',
        'trafficsubtype=', 'banneriframe', 'stripcash', 'widgetv4universal', 'widgetv4',
        'zoneid=', 'idzone=', 'adzone=', '/inpage', '/ad?', 'spotid=', 'dovr=', 'type=300x250', 'type=300x100'
    ];
    const POPUNDER_URL_RE = /(?:\/4\/\d{6,}\b|\/\d{6,}\/?\?var=[a-z0-9]{5,}|\/ad\?[^#]*spotid=|\bdovr=true\b)/i;
    const MEDIA_EXT_RE = /\.(m3u8|mpd|mp4|webm|ts|m4s|html|htm)(\?|$|#)/i;
    const MULTI_PART_TLDS = new Set([
        'com.cn', 'net.cn', 'org.cn', 'co.uk', 'org.uk', 'com.vn', 'com.tw', 'com.hk', 'co.jp', 'co.kr', 'com.au'
    ]);

    const reqHeadersById = new Map();
    const seenUrls = new Map();
    const tabMainHosts = new Map();

    let adConfig = {
        adBlockEnabled: true,
        popupBlockerEnabled: true,
        adExemptHosts: [],
        popupExemptHosts: [],
        customAdRules: []
    };

    let dynamicBlockedHosts = new Set(BLOCKED_AD_HOSTS);
    let dynamicAllowHosts = new Set();
    let firstPartyHintsRe = compileHintsRegex(FIRST_PARTY_AD_HINTS);
    let thirdPartyHintsRe = compileHintsRegex(BLOCKED_PATH_HINTS);
    let loadedBundleVersion = -1;
    let lastConfigCheckAt = 0;
    let bundleFetchInFlight = false;

    function compileHintsRegex(list) {
        if (!Array.isArray(list) || list.length === 0) return null;
        const escaped = list
            .map(function (s) { return String(s || '').trim().replace(/[.*+?^${}()|[\]\\]/g, '\\$&'); })
            .filter(Boolean);
        if (escaped.length === 0) return null;
        try {
            return new RegExp('(?:' + escaped.join('|') + ')', 'i');
        } catch (_) {
            return null;
        }
    }

    function sendNative(type, data) {
        try {
            browser.runtime.sendNativeMessage(NATIVE_APP, { type: type, data: data });
        } catch (_) {}
    }

    function refreshAdBlockBundle() {
        if (bundleFetchInFlight) return;
        bundleFetchInFlight = true;
        try {
            browser.runtime.sendNativeMessage(NATIVE_APP, { type: 'getAdBlockBundle' }).then(function (resp) {
                bundleFetchInFlight = false;
                let parsed = resp;
                if (typeof resp === 'string') {
                    try { parsed = JSON.parse(resp); } catch (_) { parsed = null; }
                }
                if (!parsed || typeof parsed !== 'object') return;
                if (Array.isArray(parsed.hosts)) {
                    const nextSet = new Set(BLOCKED_AD_HOSTS);
                    for (let i = 0; i < parsed.hosts.length; i++) {
                        nextSet.add(String(parsed.hosts[i]).toLowerCase());
                    }
                    dynamicBlockedHosts = nextSet;
                }
                if (Array.isArray(parsed.allowHosts)) {
                    dynamicAllowHosts = new Set(parsed.allowHosts.map(function (x) { return String(x).toLowerCase(); }));
                }
                if (Array.isArray(parsed.firstPartyHints)) {
                    const mergedFirst = new Set(FIRST_PARTY_AD_HINTS);
                    parsed.firstPartyHints.forEach(function (h) { mergedFirst.add(String(h).toLowerCase()); });
                    firstPartyHintsRe = compileHintsRegex(Array.from(mergedFirst));
                }
                if (Array.isArray(parsed.thirdPartyHints)) {
                    const mergedThird = new Set(BLOCKED_PATH_HINTS);
                    parsed.thirdPartyHints.forEach(function (h) { mergedThird.add(String(h).toLowerCase()); });
                    thirdPartyHintsRe = compileHintsRegex(Array.from(mergedThird));
                }
                loadedBundleVersion = typeof parsed.version === 'number'
                    ? parsed.version
                    : (typeof adConfig.bundleVersion === 'number' ? adConfig.bundleVersion : 1);
            }).catch(function () {
                bundleFetchInFlight = false;
            });
        } catch (_) {
            bundleFetchInFlight = false;
        }
    }

    function refreshAdConfig(forceBundle) {
        const now = Date.now();
        if (!forceBundle && lastConfigCheckAt > 0 && (now - lastConfigCheckAt) < 30000) return;
        lastConfigCheckAt = now;
        try {
            browser.runtime.sendNativeMessage(NATIVE_APP, { type: 'getAdBlockConfig' }).then(function (resp) {
                let parsed = resp;
                if (typeof resp === 'string') {
                    try { parsed = JSON.parse(resp); } catch (_) { parsed = null; }
                }
                if (parsed && typeof parsed === 'object') {
                    adConfig = Object.assign({}, adConfig, parsed);
                }
                const targetVer = typeof adConfig.bundleVersion === 'number' ? adConfig.bundleVersion : 1;
                if (forceBundle || loadedBundleVersion < 0 || loadedBundleVersion !== targetVer) {
                    refreshAdBlockBundle();
                }
            }).catch(function () {});
        } catch (_) {}
    }
    refreshAdConfig(true);

    function extractHost(url) {
        if (!url || typeof url !== 'string') return '';
        const schemeIdx = url.indexOf('://');
        const start = schemeIdx !== -1 ? schemeIdx + 3 : 0;
        let end = url.length;
        for (let i = start; i < end; i++) {
            const ch = url.charCodeAt(i);
            if (ch === 47 || ch === 63 || ch === 35 || ch === 58) {
                end = i;
                break;
            }
        }
        if (end <= start) return '';
        const raw = url.slice(start, end);
        const atIdx = raw.lastIndexOf('@');
        return (atIdx !== -1 ? raw.slice(atIdx + 1) : raw).toLowerCase();
    }

    function registrableDomain(host) {
        if (!host) return '';
        const parts = host.split('.').filter(Boolean);
        if (parts.length <= 2) return host;
        const tail2 = parts[parts.length - 2] + '.' + parts[parts.length - 1];
        if (MULTI_PART_TLDS.has(tail2) && parts.length >= 3) {
            return parts[parts.length - 3] + '.' + tail2;
        }
        return tail2;
    }

    function isHostExempt(pageHost, list) {
        if (!pageHost || !Array.isArray(list)) return false;
        return list.some(function (h) {
            const norm = String(h || '').trim().toLowerCase();
            return norm && (pageHost === norm || pageHost.endsWith('.' + norm));
        });
    }

    function hostMatchesSet(host, set) {
        if (!host || !set || set.size === 0) return false;
        if (set.has(host)) return true;
        let idx = host.indexOf('.');
        while (idx !== -1) {
            const tail = host.slice(idx + 1);
            if (set.has(tail)) return true;
            idx = host.indexOf('.', idx + 1);
        }
        return false;
    }

    function shouldBlockRequest(url, pageHost) {
        if (!adConfig.adBlockEnabled) return false;
        if (isHostExempt(pageHost, adConfig.adExemptHosts)) return false;
        const reqHost = extractHost(url);
        if (!reqHost) return false;
        if (hostMatchesSet(reqHost, dynamicAllowHosts)) {
            return false;
        }
        const isMedia = MEDIA_EXT_RE.test(url);
        const sameSite = Boolean(pageHost && registrableDomain(reqHost) === registrableDomain(pageHost));
        const hasCustom = Array.isArray(adConfig.customAdRules) && adConfig.customAdRules.length > 0;

        if (sameSite) {
            if (!isMedia && firstPartyHintsRe && firstPartyHintsRe.test(url)) {
                return true;
            }
            if (hasCustom) {
                const lower = url.toLowerCase();
                for (let i = 0; i < adConfig.customAdRules.length; i++) {
                    const rule = String(adConfig.customAdRules[i] || '').trim().toLowerCase();
                    if (rule && lower.indexOf(rule) !== -1) return true;
                }
            }
            return false;
        }

        if (hostMatchesSet(reqHost, dynamicBlockedHosts)) {
            return true;
        }
        if (AD_SUBDOMAIN_RE.test(reqHost)) {
            return true;
        }
        if (!isMedia && ((firstPartyHintsRe && firstPartyHintsRe.test(url)) || (thirdPartyHintsRe && thirdPartyHintsRe.test(url)))) {
            return true;
        }
        if (POPUNDER_URL_RE.test(url)) return true;
        if (hasCustom) {
            const lower = url.toLowerCase();
            for (let i = 0; i < adConfig.customAdRules.length; i++) {
                const rule = String(adConfig.customAdRules[i] || '').trim().toLowerCase();
                if (rule && lower.indexOf(rule) !== -1) return true;
            }
        }
        return false;
    }

    function headerValue(headers, targetName) {
        if (!Array.isArray(headers)) return '';
        const lower = targetName.toLowerCase();
        for (let i = 0; i < headers.length; i++) {
            const h = headers[i];
            if (h && h.name && h.name.toLowerCase() === lower) {
                return h.value || '';
            }
        }
        return '';
    }

    function normalizeMediaUrl(url) {
        try {
            const u = new URL(url);
            u.hash = '';
            if (u.hostname.toLowerCase().endsWith('googlevideo.com') && u.pathname.includes('/videoplayback')) {
                const mime = (u.searchParams.get('mime') || '').toLowerCase();
                if (!mime.startsWith('video')) return '';
                u.searchParams.delete('range');
                u.searchParams.delete('rn');
                u.searchParams.delete('rbuf');
            }
            return u.toString();
        } catch (_) {}
        return url;
    }

    function markSeenIfNew(url) {
        const now = Date.now();
        const prev = seenUrls.get(url);
        if (prev && (now - prev) < SEEN_TTL_MS) return false;
        seenUrls.set(url, now);
        if (seenUrls.size > 400) {
            const firstKey = seenUrls.keys().next().value;
            seenUrls.delete(firstKey);
        }
        return true;
    }

    try {
        browser.webRequest.onBeforeRequest.addListener(
            function (details) {
                if (!details || !details.url) return;
                if (details.type === 'main_frame') {
                    seenUrls.clear();
                    reqHeadersById.clear();
                    const host = extractHost(details.url);
                    if (typeof details.tabId === 'number' && host) {
                        tabMainHosts.set(details.tabId, host);
                    }
                    refreshAdConfig();
                    return;
                }
                const pageHost = (typeof details.tabId === 'number' && tabMainHosts.get(details.tabId)) ||
                    extractHost(details.documentUrl || details.originUrl || '');
                if (shouldBlockRequest(details.url, pageHost)) {
                    sendNative('adBlocked', { url: details.url, pageHost: pageHost });
                    return { cancel: true };
                }
            },
            {
                urls: ['http://*/*', 'https://*/*'],
                types: ['main_frame', 'sub_frame', 'script', 'xmlhttprequest', 'image', 'beacon', 'ping', 'object', 'other']
            },
            ['blocking']
        );
        sendNative('extReady', { blocking: true });
    } catch (err) {
        sendNative('extError', { message: String(err && err.message || err) });
    }

    const SNIFFER_REQ_FILTER = {
        urls: ['<all_urls>'],
        types: ['media', 'xmlhttprequest', 'other', 'sub_frame']
    };

    browser.webRequest.onBeforeSendHeaders.addListener(
        function (details) {
            if (!details || !details.requestId || !details.url) return;
            if (FAST_SKIP_RE.test(details.url)) return;
            reqHeadersById.set(details.requestId, {
                referer: headerValue(details.requestHeaders, 'Referer') || details.originUrl || details.documentUrl || '',
                origin: headerValue(details.requestHeaders, 'Origin') || '',
                userAgent: headerValue(details.requestHeaders, 'User-Agent') || navigator.userAgent || '',
                cookie: headerValue(details.requestHeaders, 'Cookie') || ''
            });
            if (reqHeadersById.size > 200) {
                const firstKey = reqHeadersById.keys().next().value;
                reqHeadersById.delete(firstKey);
            }
        },
        SNIFFER_REQ_FILTER,
        ['requestHeaders']
    );

    browser.webRequest.onHeadersReceived.addListener(
        function (details) {
            if (!details || !details.url) return;
            if (details.statusCode && details.statusCode >= 300) return;

            const rawUrl = details.url;
            if (FAST_SKIP_RE.test(rawUrl)) {
                reqHeadersById.delete(details.requestId);
                return;
            }

            const ct = headerValue(details.responseHeaders, 'Content-Type').toLowerCase();
            const clHeader = headerValue(details.responseHeaders, 'Content-Length');
            const contentLength = clHeader ? parseInt(clHeader, 10) : -1;

            const isPlaylistMime = ct.includes('mpegurl') || ct.includes('dash+xml');
            const isVideoMime =
                ct.startsWith('video/mp4') ||
                ct.startsWith('video/webm') ||
                ct.startsWith('video/quicktime') ||
                ct.startsWith('video/x-flv') ||
                (ct.startsWith('video/') && !ct.includes('mp2t'));

            const isPlaylistUrl = PLAYLIST_URL_RE.test(rawUrl);
            const isVideoUrl = VIDEO_URL_RE.test(rawUrl);
            const isYoutubeVideo = /googlevideo\.com\/videoplayback/i.test(rawUrl);

            if (!isPlaylistUrl && !isPlaylistMime && !isVideoUrl && !isVideoMime && !isYoutubeVideo) {
                reqHeadersById.delete(details.requestId);
                return;
            }
            if (!isPlaylistUrl && !isPlaylistMime && contentLength > 0 && contentLength < 65536) {
                reqHeadersById.delete(details.requestId);
                return;
            }

            const finalUrl = normalizeMediaUrl(rawUrl);
            if (!finalUrl || !markSeenIfNew(finalUrl)) return;

            const hdrs = reqHeadersById.get(details.requestId) || {};
            reqHeadersById.delete(details.requestId);

            let kind = 'media';
            if (/\.m3u8(\?|$|#)/i.test(finalUrl) || ct.includes('mpegurl')) kind = 'hls';
            else if (/\.mpd(\?|$|#)/i.test(finalUrl) || ct.includes('dash+xml')) kind = 'dash';
            else if (/\.mp4(\?|$|#)/i.test(finalUrl) || ct.includes('mp4')) kind = 'mp4';
            else if (/\.webm(\?|$|#)/i.test(finalUrl) || ct.includes('webm')) kind = 'webm';

            sendNative('media', {
                url: finalUrl,
                kind: kind,
                pageUrl: details.documentUrl || details.originUrl || finalUrl,
                pageTitle: '',
                poster: '',
                durationSec: 0,
                referer: hdrs.referer || details.documentUrl || '',
                origin: hdrs.origin || '',
                userAgent: hdrs.userAgent || navigator.userAgent || '',
                cookie: hdrs.cookie || ''
            });
        },
        SNIFFER_REQ_FILTER,
        ['responseHeaders']
    );

    browser.runtime.onMessage.addListener(function (msg) {
        if (!msg || !msg.type) return;
        if (msg.type === 'getPrivacyConfig') {
            try {
                return browser.runtime.sendNativeMessage(NATIVE_APP, { type: 'getPrivacyConfig' });
            } catch (_) {
                return Promise.resolve({});
            }
        }
        if (msg.type === 'getAdBlockConfig') {
            return Promise.resolve(adConfig);
        }
        if (msg.type === 'getCosmeticSelectors') {
            try {
                return browser.runtime.sendNativeMessage(NATIVE_APP, { type: 'getCosmeticSelectors', data: msg.data });
            } catch (_) {
                return Promise.resolve('[]');
            }
        }
        if (msg.type === 'refreshAdBlockConfig') {
            refreshAdConfig(true);
            return;
        }
        sendNative(msg.type, msg.data);
    });
})();
