(function () {
    'use strict';
    if (window.__zbrowserOverlayBridgeInstalled) return;
    window.__zbrowserOverlayBridgeInstalled = true;

    let lastSentAt = 0;
    let lastSignature = '';

    function pickPrimaryVideo() {
        const videos = Array.from(document.querySelectorAll('video'));
        if (!videos.length) return null;
        let best = null;
        let bestScore = -1;
        for (const v of videos) {
            const rect = v.getBoundingClientRect();
            const area = Math.max(0, rect.width) * Math.max(0, rect.height);
            const playingBonus = (!v.paused && !v.ended) ? 1e9 : 0;
            const score = playingBonus + area;
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    function emitState(force) {
        const now = Date.now();
        if (!force && now - lastSentAt < 350) return;

        const v = pickPrimaryVideo();
        const payload = v ? (function () {
            const rect = v.getBoundingClientRect();
            return {
                hasVideo: true,
                playing: !v.paused && !v.ended,
                currentSrc: v.currentSrc || v.src || '',
                poster: v.poster || '',
                title: document.title || '',
                durationSec: Number.isFinite(v.duration) ? v.duration : 0,
                currentTimeSec: Number.isFinite(v.currentTime) ? v.currentTime : 0,
                videoWidth: v.videoWidth || 0,
                videoHeight: v.videoHeight || 0,
                rectTop: Math.round(rect.top),
                rectBottom: Math.round(rect.bottom),
                rectLeft: Math.round(rect.left),
                rectRight: Math.round(rect.right)
            };
        })() : {
            hasVideo: false,
            playing: false,
            currentSrc: '',
            poster: '',
            title: document.title || '',
            durationSec: 0,
            currentTimeSec: 0,
            videoWidth: 0,
            videoHeight: 0,
            rectTop: 0,
            rectBottom: 0,
            rectLeft: 0,
            rectRight: 0
        };

        const sig = JSON.stringify(payload);
        if (!force && sig === lastSignature) return;
        lastSignature = sig;
        lastSentAt = now;

        try {
            if (window.ZBrowserBridge && typeof window.ZBrowserBridge.onActiveVideoState === 'function') {
                window.ZBrowserBridge.onActiveVideoState(sig);
            }
        } catch (_) {}
    }

    window.addEventListener('scroll', function () { emitState(false); }, { passive: true });
    window.addEventListener('resize', function () { emitState(false); }, { passive: true });
    document.addEventListener('play', function () { emitState(true); }, true);
    document.addEventListener('pause', function () { emitState(true); }, true);
    document.addEventListener('loadedmetadata', function () { emitState(true); }, true);
    setInterval(function () { emitState(false); }, 1200);
})();
