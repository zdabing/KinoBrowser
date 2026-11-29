(function () {
    'use strict';
    if (window.__zbrowserPrivacyInstalled) return;
    window.__zbrowserPrivacyInstalled = true;

    const defaultCfg = {
        canvasProtection: true,
        webglProtection: true,
        audioProtection: true,
        fontHardwareProtection: true,
        webrtcGuard: true,
        exemptHosts: [],
        sessionSeed: 0x5A425257
    };

    function getConfig() {
        return Object.assign({}, defaultCfg, window.__zbrowserPrivacyConfig || {});
    }

    function isExempt(cfg) {
        try {
            const host = (window.location && window.location.hostname || '').toLowerCase();
            if (!host || !Array.isArray(cfg.exemptHosts)) return false;
            return cfg.exemptHosts.some(function (h) {
                const norm = String(h || '').trim().toLowerCase();
                return norm && (host === norm || host.endsWith('.' + norm));
            });
        } catch (_) {
            return false;
        }
    }

    function hashString(str) {
        let h = 2166136261 >>> 0;
        for (let i = 0; i < str.length; i++) {
            h ^= str.charCodeAt(i);
            h = Math.imul(h, 16777619);
        }
        return h >>> 0;
    }

    function mulberry32(seed) {
        let a = seed >>> 0;
        return function () {
            a |= 0;
            a = (a + 0x6D2B79F5) | 0;
            let t = Math.imul(a ^ (a >>> 15), 1 | a);
            t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
            return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
        };
    }

    function originPrng(cfg) {
        const origin = (window.location && window.location.origin) || 'about:blank';
        return mulberry32(hashString(origin + '|' + String(cfg.sessionSeed || 0x5A425257)));
    }

    // Pull live config from GeckoView background extension if available
    try {
        if (typeof browser !== 'undefined' && browser.runtime && typeof browser.runtime.sendMessage === 'function') {
            browser.runtime.sendMessage({ type: 'getPrivacyConfig' }).then(function (resp) {
                var parsed = resp;
                if (typeof resp === 'string') {
                    try { parsed = JSON.parse(resp); } catch (_) { parsed = null; }
                }
                if (parsed && typeof parsed === 'object') {
                    window.__zbrowserPrivacyConfig = Object.assign({}, getConfig(), parsed);
                }
            }).catch(function () {});
        }
    } catch (_) {}

    // 1. Canvas Fingerprint Protection
    try {
        const origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
        CanvasRenderingContext2D.prototype.getImageData = function () {
            const img = origGetImageData.apply(this, arguments);
            const cfg = getConfig();
            if (cfg.canvasProtection && !isExempt(cfg) && img && img.data && img.data.length >= 16) {
                const rng = originPrng(cfg);
                const step = Math.max(4, Math.floor(img.data.length / 32));
                for (let i = 0; i < img.data.length; i += step) {
                    const delta = rng() > 0.5 ? 1 : -1;
                    img.data[i] = Math.max(0, Math.min(255, img.data[i] + delta));
                }
            }
            return img;
        };

        const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
        HTMLCanvasElement.prototype.toDataURL = function () {
            const cfg = getConfig();
            if (cfg.canvasProtection && !isExempt(cfg) && this.width > 0 && this.height > 0 && this.width <= 512 && this.height <= 512) {
                try {
                    const ctx = this.getContext('2d');
                    if (ctx) {
                        const rng = originPrng(cfg);
                        const px = origGetImageData.call(ctx, 0, 0, 1, 1);
                        if (px && px.data && px.data.length >= 4) {
                            px.data[0] = px.data[0] ^ (rng() > 0.5 ? 1 : 0);
                            ctx.putImageData(px, 0, 0);
                        }
                    }
                } catch (_) {}
            }
            return origToDataURL.apply(this, arguments);
        };
    } catch (_) {}

    // 2. WebGL Vendor/Renderer Normalization
    try {
        function patchWebGL(proto) {
            if (!proto || !proto.getParameter) return;
            const origGetParam = proto.getParameter;
            proto.getParameter = function (param) {
                const cfg = getConfig();
                if (cfg.webglProtection && !isExempt(cfg)) {
                    if (param === 37445) return 'ZBrowser Standard GPU';
                    if (param === 37446) return 'OpenGL ES 3.2 Standard Renderer';
                }
                return origGetParam.apply(this, arguments);
            };
        }
        if (typeof WebGLRenderingContext !== 'undefined') patchWebGL(WebGLRenderingContext.prototype);
        if (typeof WebGL2RenderingContext !== 'undefined') patchWebGL(WebGL2RenderingContext.prototype);
    } catch (_) {}

    // 3. AudioContext Fingerprint Protection
    try {
        if (typeof AudioBuffer !== 'undefined' && AudioBuffer.prototype.getChannelData) {
            const origGetChannelData = AudioBuffer.prototype.getChannelData;
            AudioBuffer.prototype.getChannelData = function () {
                const data = origGetChannelData.apply(this, arguments);
                const cfg = getConfig();
                if (cfg.audioProtection && !isExempt(cfg) && data && data.length > 0) {
                    const rng = originPrng(cfg);
                    const stride = Math.max(1, Math.floor(data.length / 24));
                    for (let i = 0; i < data.length; i += stride) {
                        data[i] += (rng() - 0.5) * 1e-6;
                    }
                }
                return data;
            };
        }
    } catch (_) {}

    // 4. Font Measure & Hardware Concurrency/Memory Normalization
    try {
        const origMeasureText = CanvasRenderingContext2D.prototype.measureText;
        CanvasRenderingContext2D.prototype.measureText = function () {
            const metrics = origMeasureText.apply(this, arguments);
            const cfg = getConfig();
            if (cfg.fontHardwareProtection && !isExempt(cfg) && metrics) {
                try {
                    const rng = originPrng(cfg);
                    const jitter = (rng() - 0.5) * 1e-4;
                    const baseWidth = metrics.width;
                    return new Proxy(metrics, {
                        get: function (target, prop) {
                            if (prop === 'width') return baseWidth + jitter;
                            const val = target[prop];
                            return typeof val === 'function' ? val.bind(target) : val;
                        }
                    });
                } catch (_) {}
            }
            return metrics;
        };

        if (navigator) {
            const hwDesc = Object.getOwnPropertyDescriptor(Navigator.prototype, 'hardwareConcurrency');
            if (!hwDesc || hwDesc.configurable) {
                Object.defineProperty(Navigator.prototype, 'hardwareConcurrency', {
                    configurable: true,
                    get: function () {
                        const cfg = getConfig();
                        if (cfg.fontHardwareProtection && !isExempt(cfg)) return 4;
                        return hwDesc && hwDesc.get ? hwDesc.get.call(this) : 4;
                    }
                });
            }
            if ('deviceMemory' in navigator) {
                const memDesc = Object.getOwnPropertyDescriptor(Navigator.prototype, 'deviceMemory');
                if (!memDesc || memDesc.configurable) {
                    Object.defineProperty(Navigator.prototype, 'deviceMemory', {
                        configurable: true,
                        get: function () {
                            const cfg = getConfig();
                            if (cfg.fontHardwareProtection && !isExempt(cfg)) return 4;
                            return memDesc && memDesc.get ? memDesc.get.call(this) : 4;
                        }
                    });
                }
            }
        }
    } catch (_) {}

    // 5. WebRTC Local IP Leak Guard (force relay ICE without breaking players)
    try {
        ['RTCPeerConnection', 'webkitRTCPeerConnection', 'mozRTCPeerConnection'].forEach(function (name) {
            const OrigRtc = window[name];
            if (typeof OrigRtc === 'function') {
                const WrappedRtc = function (config, constraints) {
                    const cfg = getConfig();
                    if (cfg.webrtcGuard && !isExempt(cfg)) {
                        try {
                            const nextConfig = Object.assign({}, config || {}, { iceTransportPolicy: 'relay' });
                            return constraints !== undefined
                                ? new OrigRtc(nextConfig, constraints)
                                : new OrigRtc(nextConfig);
                        } catch (_) {}
                    }
                    return constraints !== undefined
                        ? new OrigRtc(config, constraints)
                        : new OrigRtc(config);
                };
                WrappedRtc.prototype = OrigRtc.prototype;
                try {
                    Object.setPrototypeOf(WrappedRtc, OrigRtc);
                } catch (_) {}
                window[name] = WrappedRtc;
            }
        });
    } catch (_) {}
})();
