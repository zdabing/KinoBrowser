(function () {
    'use strict';
    if (window.__zbrowserTokenLeaseInstalled) return;
    window.__zbrowserTokenLeaseInstalled = true;

    const adapters = [];
    let currentLease = null;
    let lastNotifiedKey = '';
    let pendingRefresh = null;
    let failureCount = 0;
    let nextAttemptAtMs = 0;
    let leaseTimer = null;

    function notifyUpdated(lease) {
        currentLease = lease;
        const key = String((lease && lease.streamUrl) || '') + '|' + String((lease && lease.expiresAtMs) || 0);
        if (key === lastNotifiedKey) return;
        lastNotifiedKey = key;
        try {
            if (window.__zbHostBridge && typeof window.__zbHostBridge.postMessage === 'function') {
                window.__zbHostBridge.postMessage(JSON.stringify({ type: 'tokenUpdated', data: lease }));
                return;
            }
            if (window.ZBrowserAuth && typeof window.ZBrowserAuth.onTokenUpdated === 'function') {
                window.ZBrowserAuth.onTokenUpdated(JSON.stringify(lease));
            }
        } catch (_) {}
    }

    function notifyError(reason) {
        try {
            const payload = {
                pageUrl: window.location.href,
                reason: String(reason || 'refresh_failed'),
                failures: failureCount
            };
            if (window.__zbHostBridge && typeof window.__zbHostBridge.postMessage === 'function') {
                window.__zbHostBridge.postMessage(JSON.stringify({ type: 'tokenError', data: payload }));
                return;
            }
            if (window.ZBrowserAuth && typeof window.ZBrowserAuth.onTokenError === 'function') {
                window.ZBrowserAuth.onTokenError(JSON.stringify(payload));
            }
        } catch (_) {}
    }

    function normalizeTokenPath(urlStr, tokenPath) {
        if (!tokenPath || typeof tokenPath !== 'string') return tokenPath;
        if (/^%2f/i.test(tokenPath)) {
            try { return decodeURIComponent(tokenPath); } catch (_) {}
        }
        return tokenPath;
    }

    function applyTokenParams(baseSignedUrl, data) {
        const parsed = new URL(baseSignedUrl, window.location.href);
        if (data.token) parsed.searchParams.set('token', String(data.token));
        if (data.expires) parsed.searchParams.set('expires', String(data.expires));
        if (data.tokenPath) parsed.searchParams.set('token_path', normalizeTokenPath(parsed.href, data.tokenPath));
        return parsed.href;
    }

    async function runRefresh(force) {
        const now = Date.now();
        if (!force && now < nextAttemptAtMs) return currentLease;
        if (pendingRefresh) return pendingRefresh;

        const activeAdapter = adapters.find(function (a) {
            try { return a.matches(window.location.href); } catch (_) { return false; }
        });

        pendingRefresh = (async function () {
            if (!activeAdapter || typeof activeAdapter.refresh !== 'function') {
                throw new Error('no_matching_lease_adapter');
            }
            const result = await activeAdapter.refresh();
            if (!result || !result.streamUrl) {
                throw new Error('empty_refresh_result');
            }
            failureCount = 0;
            nextAttemptAtMs = 0;
            notifyUpdated(result);
            return result;
        })().catch(function (err) {
            failureCount += 1;
            const backoffMs = Math.min(failureCount * 3000, 30000);
            nextAttemptAtMs = Date.now() + backoffMs;
            notifyError(err && err.message ? err.message : err);
            return null;
        }).finally(function () {
            pendingRefresh = null;
        });

        return pendingRefresh;
    }

    function scheduleMonitor() {
        if (leaseTimer) clearInterval(leaseTimer);
        leaseTimer = setInterval(function () {
            if (!currentLease || !currentLease.expiresAtMs) return;
            const remainingMs = Number(currentLease.expiresAtMs) - Date.now();
            if (remainingMs < 15000) {
                runRefresh(false);
            }
        }, 3000);
    }

    window.ZBrowserTokenLease = {
        registerAdapter: function (adapter) {
            if (adapter && typeof adapter.matches === 'function') {
                adapters.push(adapter);
                adapters.sort(function (a, b) {
                    return (Number(b && b.priority) || 0) - (Number(a && a.priority) || 0);
                });
            }
        },
        reportLease: function (streamUrl, expiresAtMs, extra) {
            if (!streamUrl) return;
            notifyUpdated(Object.assign({
                streamUrl: streamUrl,
                expiresAtMs: Number(expiresAtMs) || 0,
                pageUrl: window.location.href
            }, extra || {}));
            scheduleMonitor();
        },
        applyTokenParams: applyTokenParams
    };

    window.__zbrowserTriggerTokenRefresh = function () {
        return runRefresh(true);
    };
})();
