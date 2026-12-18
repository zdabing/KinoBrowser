(function () {
    'use strict';
    if (window.__zbrowserSiteAdaptersInstalled) return;
    window.__zbrowserSiteAdaptersInstalled = true;

    const leaseApi = window.ZBrowserTokenLease;
    if (!leaseApi) return;

    // 1. Generic Query-Expiry Observer (watches expires=/exp=/hdnts on sniffed stream URLs)
    function extractExpiryMs(rawUrl) {
        try {
            const u = new URL(rawUrl, window.location.href);
            let raw = u.searchParams.get('expires') || u.searchParams.get('exp');
            if (!raw) {
                const hdnts = u.searchParams.get('hdnts') || '';
                const m = hdnts.match(/(?:^|~)exp=(\d+)/i);
                if (m) raw = m[1];
            }
            if (!raw) return 0;
            const n = Number(raw);
            if (!Number.isFinite(n) || n <= 0) return 0;
            return n < 1e12 ? n * 1000 : n;
        } catch (_) {
            return 0;
        }
    }

    // Hook fetch to notice signed playlist responses carrying expires/exp/hdnts
    try {
        const origFetch = window.fetch;
        if (typeof origFetch === 'function') {
            window.fetch = function (input) {
                try {
                    const url = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
                    if (url && /\.(m3u8|mpd)(\?|$)/i.test(url)) {
                        const expMs = extractExpiryMs(url);
                        if (expMs > Date.now()) {
                            try {
                                activeSignedUrl = new URL(url, window.location.href).href;
                            } catch (_) {
                                activeSignedUrl = url;
                            }
                            leaseApi.reportLease(activeSignedUrl, expMs);
                        }
                    }
                } catch (_) {}
                return origFetch.apply(this, arguments);
            };
        }
    } catch (_) {}

    // 2. Signed Player SDK Lease Adapter (forwards apiSecretIssuedAt & HMAC signature cleanly)
    let playerCfg = null;
    let activeSignedUrl = '';

    function computeNow(cfg) {
        const diff = Number(cfg.timeDiff) || 0;
        return Date.now() - (Math.abs(diff) > 20000 ? diff : 0);
    }

    async function refreshSignedPlayerToken() {
        if (!playerCfg || !playerCfg.apiSecret || !playerCfg.movieId || !playerCfg.sessionId) {
            throw new Error('missing_player_sdk_config');
        }
        const timestamp = Math.floor(computeNow(playerCfg) / 1000);
        const encoder = new TextEncoder();
        const key = await crypto.subtle.importKey(
            'raw',
            encoder.encode(playerCfg.apiSecret),
            { name: 'HMAC', hash: 'SHA-256' },
            false,
            ['sign']
        );
        const sigBytes = await crypto.subtle.sign(
            'HMAC',
            key,
            encoder.encode(playerCfg.movieId + '|' + timestamp + '|' + playerCfg.sessionId)
        );
        const signature = btoa(String.fromCharCode.apply(null, new Uint8Array(sigBytes)));

        const controller = new AbortController();
        const timer = setTimeout(function () { controller.abort(); }, 8000);
        try {
            const resp = await fetch('/api/token/generate', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    sessionId: playerCfg.sessionId,
                    movieId: playerCfg.movieId,
                    guidId: playerCfg.guidId,
                    apiSecretIssuedAt: playerCfg.apiSecretIssuedAt,
                    timestamp: timestamp,
                    url: window.location.href,
                    signature: signature
                }),
                signal: controller.signal
            });
            if (!resp.ok) {
                throw new Error('token_http_' + resp.status);
            }
            const body = await resp.json();
            const data = body && body.data;
            if (!data || !data.token || !data.expires) {
                throw new Error('invalid_token_payload');
            }
            const base = playerCfg.initialSignedUrl || playerCfg.signedUrl || activeSignedUrl;
            if (!base) {
                throw new Error('missing_base_stream_url');
            }
            const nextUrl = leaseApi.applyTokenParams(base, data);
            const expiresAtMs = Number(data.expires) * 1000;
            activeSignedUrl = nextUrl;
            return {
                streamUrl: nextUrl,
                expiresAtMs: expiresAtMs,
                pageUrl: window.location.href
            };
        } finally {
            clearTimeout(timer);
        }
    }

    leaseApi.registerAdapter({
        priority: 100,
        matches: function () { return Boolean(playerCfg && playerCfg.apiSecret); },
        refresh: refreshSignedPlayerToken
    });

    try {
        const existing = Object.getOwnPropertyDescriptor(window, 'createPlayer');
        if (!existing || existing.configurable) {
            const prevGetter = existing && existing.get;
            const prevSetter = existing && existing.set;
            let originalCreatePlayer = prevGetter ? undefined : window.createPlayer;
            function wrapForLease(fn) {
                if (typeof fn !== 'function' || fn.__zbLeaseWrapped) return fn;
                const wrapped = function (options) {
                    if (options && typeof options === 'object') {
                        playerCfg = options;
                        const initialUrl = options.initialSignedUrl || options.signedUrl || options.m3u8Url;
                        if (initialUrl && options.initialToken && options.initialExpires) {
                            const full = leaseApi.applyTokenParams(initialUrl, {
                                token: options.initialToken,
                                expires: options.initialExpires,
                                tokenPath: options.initialTokenPath
                            });
                            activeSignedUrl = full;
                            leaseApi.reportLease(full, Number(options.initialExpires) * 1000);
                        } else if (initialUrl) {
                            activeSignedUrl = new URL(initialUrl, window.location.href).href;
                            leaseApi.reportLease(activeSignedUrl, extractExpiryMs(activeSignedUrl));
                        }
                    }
                    return fn.apply(this, arguments);
                };
                try { Object.defineProperty(wrapped, '__zbLeaseWrapped', { value: true, configurable: true }); } catch (_) {}
                return wrapped;
            }
            Object.defineProperty(window, 'createPlayer', {
                configurable: true,
                enumerable: true,
                get: function () {
                    const base = prevGetter ? prevGetter.call(window) : originalCreatePlayer;
                    return typeof base === 'function' ? wrapForLease(base) : base;
                },
                set: function (fn) {
                    const next = typeof fn === 'function' ? wrapForLease(fn) : fn;
                    if (prevSetter) prevSetter.call(window, next);
                    else originalCreatePlayer = next;
                }
            });
        }
    } catch (_) {}
})();
