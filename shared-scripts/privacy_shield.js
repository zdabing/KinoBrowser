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

    let activeCfg = Object.assign({}, defaultCfg, window.__zbrowserPrivacyConfig || {});
    const __privUpdateToken = typeof window.__zbrowserPrivacyToken === 'string' ? window.__zbrowserPrivacyToken : '';
    try { delete window.__zbrowserPrivacyToken; } catch (_) {}
    let cachedExempt = false;
    let measureProbeCount = 0;

    function recomputeExempt() {
        try {
            const host = (window.location && window.location.hostname || '').toLowerCase();
            if (!host || !Array.isArray(activeCfg.exemptHosts)) {
                cachedExempt = false;
                return;
            }
            cachedExempt = activeCfg.exemptHosts.some(function (h) {
                const norm = String(h || '').trim().toLowerCase();
                return norm && (host === norm || host.endsWith('.' + norm));
            });
        } catch (_) {
            cachedExempt = false;
        }
    }
    recomputeExempt();

    window.__zbrowserUpdatePrivacyConfig = function (nextCfg, token) {
        if (!__privUpdateToken || token !== __privUpdateToken) return;
        activeCfg = Object.assign({}, defaultCfg, nextCfg || {});
        recomputeExempt();
    };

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

    const originKey = (window.location && window.location.origin) || 'about:blank';
    let cachedRng = mulberry32(hashString(originKey + '|' + String(activeCfg.sessionSeed || 0x5A425257)));
    const originJitter = (cachedRng() - 0.5) * 1e-4;

    // Pull live config from GeckoView background extension if available
    try {
        if (typeof browser !== 'undefined' && browser.runtime && typeof browser.runtime.sendMessage === 'function') {
            browser.runtime.sendMessage({ type: 'getPrivacyConfig' }).then(function (resp) {
                let parsed = resp;
                if (typeof resp === 'string') {
                    try { parsed = JSON.parse(resp); } catch (_) { parsed = null; }
                }
                if (parsed && typeof parsed === 'object') {
                    activeCfg = Object.assign({}, defaultCfg, parsed);
                    window.__zbrowserPrivacyConfig = activeCfg;
                    recomputeExempt();
                    cachedRng = mulberry32(hashString(originKey + '|' + String(activeCfg.sessionSeed || 0x5A425257)));
                }
            }).catch(function () {});
        }
    } catch (_) {}

    // 1. Canvas Fingerprint Protection
    try {
        const canvasHasVectorOrText = new WeakSet();
        const proto2d = CanvasRenderingContext2D.prototype;
        const origGetImageData = proto2d.getImageData;
        const origPutImageData = proto2d.putImageData;
        const origDrawImage = proto2d.drawImage;

        ['fillText', 'strokeText', 'fillRect', 'strokeRect', 'fill', 'stroke', 'arc', 'ellipse', 'bezierCurveTo', 'quadraticCurveTo'].forEach(function (methodName) {
            const origMethod = proto2d[methodName];
            if (typeof origMethod === 'function') {
                proto2d[methodName] = function () {
                    if (this && this.canvas) {
                        canvasHasVectorOrText.add(this.canvas);
                    }
                    return origMethod.apply(this, arguments);
                };
            }
        });

        function shouldFarbleCanvas(canvas) {
            return Boolean(activeCfg.canvasProtection && !cachedExempt && canvas && canvasHasVectorOrText.has(canvas));
        }

        function perturbImageData(img) {
            if (!img || !img.data) return;
            const data = img.data;
            const totalPixels = Math.floor(data.length / 4);
            if (totalPixels < 4) return;
            const pixelStep = Math.max(1, Math.floor(totalPixels / 32));
            const rng = mulberry32(hashString(originKey + '|' + String(activeCfg.sessionSeed || 0x5A425257) + '|' + img.width + 'x' + img.height));
            for (let px = 0; px < totalPixels; px += pixelStep) {
                const alphaOffset = px * 4 + 3;
                if (data[alphaOffset] === 0) continue;
                const ch = Math.floor(rng() * 3);
                const offset = px * 4 + ch;
                const delta = rng() > 0.5 ? 1 : -1;
                data[offset] = Math.max(0, Math.min(255, data[offset] + delta));
            }
        }

        proto2d.getImageData = function () {
            const img = origGetImageData.apply(this, arguments);
            if (shouldFarbleCanvas(this && this.canvas)) {
                perturbImageData(img);
            }
            return img;
        };

        const origToDataURL = HTMLCanvasElement.prototype.toDataURL;
        HTMLCanvasElement.prototype.toDataURL = function () {
            if (shouldFarbleCanvas(this) && this.width > 0 && this.height > 0 && this.width <= 1024 && this.height <= 1024) {
                try {
                    const copy = document.createElement('canvas');
                    copy.width = this.width;
                    copy.height = this.height;
                    const copyCtx = copy.getContext('2d');
                    if (copyCtx) {
                        origDrawImage.call(copyCtx, this, 0, 0);
                        const img = origGetImageData.call(copyCtx, 0, 0, copy.width, copy.height);
                        perturbImageData(img);
                        origPutImageData.call(copyCtx, img, 0, 0);
                        return origToDataURL.apply(copy, arguments);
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
                if (activeCfg.webglProtection && !cachedExempt) {
                    if (param === 37445) return 'ZBrowser Standard GPU';
                    if (param === 37446) return 'OpenGL ES 3.2 Standard Renderer';
                }
                return origGetParam.apply(this, arguments);
            };
        }
        if (typeof WebGLRenderingContext !== 'undefined') patchWebGL(WebGLRenderingContext.prototype);
        if (typeof WebGL2RenderingContext !== 'undefined') patchWebGL(WebGL2RenderingContext.prototype);
    } catch (_) {}

    // 3. AudioContext Fingerprint Protection (skip large streaming audio buffers for zero playback lag)
    try {
        if (typeof AudioBuffer !== 'undefined' && AudioBuffer.prototype.getChannelData) {
            const origGetChannelData = AudioBuffer.prototype.getChannelData;
            AudioBuffer.prototype.getChannelData = function () {
                const data = origGetChannelData.apply(this, arguments);
                if (activeCfg.audioProtection && !cachedExempt && data && data.length > 0 && data.length <= 65536) {
                    const stride = Math.max(1, Math.floor(data.length / 16));
                    for (let i = 0; i < data.length; i += stride) {
                        data[i] += originJitter * 0.01;
                    }
                }
                return data;
            };
        }
    } catch (_) {}

    // 4. Font Measure (fast, no per-call Proxy allocations) & Hardware Concurrency/Memory Normalization
    try {
        const origMeasureText = CanvasRenderingContext2D.prototype.measureText;
        CanvasRenderingContext2D.prototype.measureText = function () {
            const metrics = origMeasureText.apply(this, arguments);
            if (activeCfg.fontHardwareProtection && !cachedExempt && metrics && measureProbeCount < 32) {
                measureProbeCount++;
                try {
                    const baseWidth = metrics.width;
                    Object.defineProperty(metrics, 'width', {
                        configurable: true,
                        get: function () { return baseWidth + originJitter; }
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
                        if (activeCfg.fontHardwareProtection && !cachedExempt) return 4;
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
                            if (activeCfg.fontHardwareProtection && !cachedExempt) return 4;
                            return memDesc && memDesc.get ? memDesc.get.call(this) : 4;
                        }
                    });
                }
            }
        }
    } catch (_) {}

    // 5. WebRTC Local IP Leak Guard
    try {
        ['RTCPeerConnection', 'webkitRTCPeerConnection', 'mozRTCPeerConnection'].forEach(function (name) {
            const OrigRtc = window[name];
            if (typeof OrigRtc === 'function') {
                const WrappedRtc = function (config, constraints) {
                    if (activeCfg.webrtcGuard && !cachedExempt) {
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
