(function () {
    'use strict';

    /**
     * Single source of truth for page-world media & MSE interception:
     * - fetch & XHR response Content-Type + #EXTM3U / <MPD / JSON body sniffing + subtitle Content-Type
     * - URL.createObjectURL / TextDecoder / atob inline #EXTM3U interception
     * - MediaSource.addSourceBuffer & SourceBuffer.appendBuffer MSE chunk recorder
     *
     * Communicates solely via standardized window.postMessage events so media_sniffer.js
     * stays a thin transport adapter.
     */
    function installPageSnifferCore() {
        if (window.__zbStreamHookInstalled) return;
        window.__zbStreamHookInstalled = true;

        var SKIP_RE = /\.(js|css|svg|ico|woff2?|ttf|map|png|jpe?g|gif|webp)(\?|$|#)/i;
        var DIRECT_MEDIA_URL_RE = /(?:\.(?:m3u8|mpd|mp4|webm|m4v|mov|flv|vtt|srt|ass|ssa)(?:\?|$|#)|videoplayback|mpegurl|dash\+xml)/i;
        var TEXT_MEDIA_HINT_RE = /\.(?:m3u8|mpd|mp4|webm)/i;
        var EMBEDDED_MEDIA_RE = /https?:\\?\/\\?\/[^"'\s<>\\]+\.(?:m3u8|mpd|mp4|webm)(?:\?[^"'\s<>\\]*)?/gi;
        var INLINE_ATTR_URI_RE = /URI="([^"]+)"/g;
        var seenRemoteHlsCount = 0;

        function isHttpHref(raw) {
            return typeof raw === 'string' && /^https?:\/\//i.test(raw.trim());
        }

        function emitSniffed(url, kind) {
            if (!url || typeof url !== 'string' || url.indexOf('blob:') === 0 || url.indexOf('data:') === 0) return;
            if (kind === 'hls' || /\.m3u8(\?|$|#)/i.test(url)) {
                seenRemoteHlsCount += 1;
            }
            try { window.postMessage({ __zbSniffedMedia: { url: url, kind: kind || '' } }, '*'); } catch (_) {}
        }

        function emitSubtitle(url) {
            if (!url || typeof url !== 'string' || url.indexOf('blob:') === 0 || url.indexOf('data:') === 0) return;
            try { window.postMessage({ __zbSniffedSubtitle: { url: url } }, '*'); } catch (_) {}
        }

        function isProprietaryM3u8(text) {
            return text.indexOf('#GAZE-U4') !== -1 ||
                text.indexOf('\n!u4') !== -1 ||
                text.indexOf('\r\n!u4') !== -1;
        }

        function emitInlineM3u8(content) {
            if (!content || typeof content !== 'string') return;
            var trimmed = content.trim();
            if (trimmed.indexOf('#EXTM3U') !== 0) return;
            if (isProprietaryM3u8(trimmed)) {
                try { window.postMessage({ __zbInlineM3u8: { content: trimmed } }, '*'); } catch (_) {}
                return;
            }
            // Normal hls.js / video.js flows pass network-fetched M3U8 buffers through TextDecoder / Blob;
            // those buffers contain relative URIs (or duplicate an already-sniffed remote .m3u8 URL).
            // Never emit them as standalone inline manifests, otherwise they become 127.0.0.1/inline/ URLs.
            if (seenRemoteHlsCount > 0) return;
            var lines = trimmed.split(/\r?\n/);
            var uriLines = [];
            var isMaster = false;
            for (var i = 0; i < lines.length; i++) {
                var line = lines[i].trim();
                if (!line) continue;
                if (line.charCodeAt(0) === 35) {
                    if (line.indexOf('#EXT-X-STREAM-INF:') === 0) isMaster = true;
                    if (line.indexOf('URI="') !== -1) {
                        INLINE_ATTR_URI_RE.lastIndex = 0;
                        var m;
                        while ((m = INLINE_ATTR_URI_RE.exec(line)) !== null) {
                            var attrUri = (m[1] || '').trim();
                            if (attrUri && !isHttpHref(attrUri) && attrUri.indexOf('data:') !== 0) {
                                return;
                            }
                        }
                    }
                } else {
                    if (!isHttpHref(line)) return;
                    uriLines.push(line);
                }
            }
            if (!uriLines.length) return;
            if (isMaster) {
                for (var j = 0; j < uriLines.length; j++) {
                    emitSniffed(uriLines[j], 'hls');
                }
                return;
            }
            try { window.postMessage({ __zbInlineM3u8: { content: trimmed } }, '*'); } catch (_) {}
        }

        // Runtime createPlayer(options) hook + /api/token/generate observer (aligned with m3u8-dl StreamDock)
        function normalizeTokenSessionOptions(options) {
            if (!options || typeof options !== 'object' || Array.isArray(options)) return null;
            var href = (window.location && window.location.href) ? String(window.location.href) : '';
            if (!isHttpHref(href)) return null;
            function readStr(key) {
                var val = options[key];
                if (typeof val === 'string') return val.replace(/\\\//g, '/').trim();
                if (typeof val === 'number' && Number.isFinite(val)) return String(val);
                return '';
            }
            var movieId = readStr('movieId');
            var sessionId = readStr('sessionId');
            var apiSecret = readStr('apiSecret');
            if (!movieId || !sessionId || !apiSecret) return null;
            var playerOrigin = '';
            try { playerOrigin = new URL(href).origin; } catch (_) { return null; }
            var guidId = readStr('guidId');
            var issuedRaw = options.apiSecretIssuedAt;
            var timeDiffRaw = Number(options.timeDiff);
            var payload = {
                origin: playerOrigin,
                playerUrl: href.split('#')[0],
                sessionId: sessionId,
                movieId: movieId,
                guidId: guidId,
                apiSecret: apiSecret,
                timeDiffMs: Number.isFinite(timeDiffRaw) ? Math.trunc(timeDiffRaw) : 0
            };
            if (issuedRaw !== undefined && issuedRaw !== null && issuedRaw !== '') {
                payload.apiSecretIssuedAt = issuedRaw;
            }
            return payload;
        }

        function captureCreatePlayerCall(options) {
            try {
                var sess = normalizeTokenSessionOptions(options);
                if (sess) {
                    window.postMessage({ __zbTokenSession: sess }, '*');
                }
            } catch (_) {}
        }

        (function installCreatePlayerHook() {
            try {
                function wrapCreatePlayer(fn) {
                    if (typeof fn !== 'function' || fn.__zbCreatePlayerWrapped) return fn;
                    var wrapped = function () {
                        if (arguments.length > 0) captureCreatePlayerCall(arguments[0]);
                        return fn.apply(this, arguments);
                    };
                    try {
                        Object.defineProperty(wrapped, '__zbCreatePlayerWrapped', { value: true, configurable: true });
                    } catch (_) {}
                    return wrapped;
                }
                var desc = Object.getOwnPropertyDescriptor(window, 'createPlayer');
                if (desc && desc.configurable === false) {
                    if (typeof window.createPlayer === 'function') {
                        window.createPlayer = wrapCreatePlayer(window.createPlayer);
                    }
                    return;
                }
                var origGetter = desc && desc.get;
                var origSetter = desc && desc.set;
                var currentFn = (!origGetter && typeof window.createPlayer === 'function')
                    ? wrapCreatePlayer(window.createPlayer)
                    : undefined;
                Object.defineProperty(window, 'createPlayer', {
                    configurable: true,
                    enumerable: true,
                    get: function () {
                        var val = origGetter ? origGetter.call(window) : currentFn;
                        return typeof val === 'function' ? wrapCreatePlayer(val) : val;
                    },
                    set: function (nextFn) {
                        var wrapped = typeof nextFn === 'function' ? wrapCreatePlayer(nextFn) : nextFn;
                        if (origSetter) origSetter.call(window, wrapped);
                        else currentFn = wrapped;
                    }
                });
            } catch (_) {}
        })();

        function isTokenGenerateEndpoint(rawUrl) {
            try {
                var u = new URL(rawUrl, window.location.href);
                return u.pathname.slice(-19) === '/api/token/generate';
            } catch (_) {
                return false;
            }
        }

        function handleTokenRefreshBody(rawUrl, status, bodyText) {
            if (status < 200 || status >= 300 || !bodyText || !isTokenGenerateEndpoint(rawUrl)) return;
            try {
                var parsed = JSON.parse(bodyText);
                var data = (parsed && parsed.data && typeof parsed.data === 'object') ? parsed.data : parsed;
                if (!data) return;
                var token = String(data.token || '').trim();
                var expires = (data.expires !== undefined && data.expires !== null) ? String(data.expires).trim() : '';
                if (!token || !expires) return;
                var tokenPath = String(data.tokenPath || data.token_path || '').trim();
                var vid = (data.vid !== undefined && data.vid !== null) ? String(data.vid).trim() : '';
                window.postMessage({
                    __zbTokenRefresh: {
                        token: token,
                        expires: expires,
                        tokenPath: tokenPath,
                        vid: vid
                    }
                }, '*');
            } catch (_) {}
        }

        function isSubtitleCt(ct) {
            return ct.indexOf('text/vtt') !== -1 ||
                ct.indexOf('application/x-subrip') !== -1 ||
                ct.indexOf('text/srt') !== -1 ||
                ct.indexOf('text/x-srt') !== -1 ||
                ct.indexOf('text/x-ass') !== -1 ||
                ct.indexOf('text/x-ssa') !== -1;
        }

        function sniffText(url, text) {
            if (!text || typeof text !== 'string' || text.length < 7) return;
            var head = text.slice(0, 256).trimStart();
            if (head.indexOf('#EXTM3U') === 0) {
                emitSniffed(url, 'hls');
                return;
            }
            if (head.indexOf('<MPD') !== -1) {
                emitSniffed(url, 'dash');
                return;
            }
            if (text.length < 262144 && (head.charAt(0) === '{' || head.charAt(0) === '[')) {
                if (!TEXT_MEDIA_HINT_RE.test(text)) return;
                var matches = text.match(EMBEDDED_MEDIA_RE);
                if (matches && matches.length) {
                    for (var i = 0; i < Math.min(matches.length, 3); i++) {
                        var clean = matches[i].replace(/\\\//g, '/');
                        var k = /\.m3u8(\?|$|#)/i.test(clean) ? 'hls' : (/\.mpd(\?|$|#)/i.test(clean) ? 'dash' : 'mp4');
                        emitSniffed(clean, k);
                    }
                }
            }
        }

        // 1. TextDecoder & atob inline #EXTM3U capture
        if (typeof window.TextDecoder === 'function' && window.TextDecoder.prototype && typeof window.TextDecoder.prototype.decode === 'function') {
            var origDecode = window.TextDecoder.prototype.decode;
            window.TextDecoder.prototype.decode = function () {
                var out = origDecode.apply(this, arguments);
                try {
                    if (typeof out === 'string' && out.length > 60) {
                        var c0 = out.charCodeAt(0);
                        if (c0 === 35 || c0 === 10 || c0 === 13 || c0 === 32 || c0 === 65279) {
                            var trimmed = out.trimStart();
                            if (trimmed.indexOf('#EXTM3U') === 0) {
                                emitInlineM3u8(trimmed);
                            }
                        }
                    }
                } catch (_) {}
                return out;
            };
        }

        if (typeof window.atob === 'function') {
            var origAtob = window.atob;
            window.atob = function () {
                var out = origAtob.apply(this, arguments);
                try {
                    if (typeof out === 'string' && out.length > 60 && out.charCodeAt(0) === 35 && out.indexOf('#EXTM3U') === 0) {
                        emitInlineM3u8(out);
                    }
                } catch (_) {}
                return out;
            };
        }

        // 2. Universal MSE SourceBuffer.appendBuffer interceptor (captures 100% decrypted fMP4/WebM streams)
        if (typeof window.MediaSource === 'function' && window.MediaSource.prototype && window.SourceBuffer && window.SourceBuffer.prototype) {
            var sbSeq = 0;
            var mseInitByBuffer = {};
            var mseRecentChunks = [];
            var mseRecentBytes = 0;
            var MAX_RECENT_BYTES = 6 * 1024 * 1024;
            window.__zbMseRecActive = false;

            function isMseInitChunk(u8, mime) {
                if (!u8 || u8.byteLength < 8) return false;
                var m = String(mime || '').toLowerCase();
                // WebM EBML header: 0x1A 0x45 0xDF 0xA3
                if (u8[0] === 0x1a && u8[1] === 0x45 && u8[2] === 0xdf && u8[3] === 0xa3) {
                    return true;
                }
                if (m.indexOf('webm') !== -1) {
                    return false;
                }
                // ISO-BMFF top-level box check (ftyp or moov at start)
                var b0 = String.fromCharCode(u8[4], u8[5], u8[6], u8[7]);
                return b0 === 'ftyp' || b0 === 'moov';
            }

            function postMseChunk(track, bufferId, mime, isInit, u8, keepCopy) {
                var msg = {
                    __zbMseChunk: {
                        track: track,
                        bufferId: bufferId || '',
                        mime: mime || '',
                        isInit: Boolean(isInit),
                        bytes: keepCopy ? u8.slice() : u8
                    }
                };
                try {
                    window.postMessage(msg, '*', [msg.__zbMseChunk.bytes.buffer]);
                } catch (_) {
                    try {
                        window.postMessage({
                            __zbMseChunk: {
                                track: track,
                                bufferId: bufferId || '',
                                mime: mime || '',
                                isInit: Boolean(isInit),
                                bytes: u8
                            }
                        }, '*');
                    } catch (__) {}
                }
            }

            window.addEventListener('message', function (ev) {
                if (!ev || ev.source !== window || !ev.data || !ev.data.__zbMseControl) return;
                var ctrl = ev.data.__zbMseControl;
                if (ctrl.active) {
                    window.__zbMseRecActive = true;
                    Object.keys(mseInitByBuffer).forEach(function (bid) {
                        var entry = mseInitByBuffer[bid];
                        if (entry && entry.bytes) {
                            postMseChunk(entry.track, entry.bufferId, entry.mime, true, entry.bytes, true);
                        }
                    });
                    for (var r = 0; r < mseRecentChunks.length; r++) {
                        var item = mseRecentChunks[r];
                        postMseChunk(item.track, item.bufferId, item.mime, item.isInit, item.bytes, false);
                    }
                    mseRecentChunks = [];
                    mseRecentBytes = 0;
                } else {
                    window.__zbMseRecActive = false;
                }
            });

            var origAddSb = window.MediaSource.prototype.addSourceBuffer;
            window.MediaSource.prototype.addSourceBuffer = function (mime) {
                var sb = origAddSb.apply(this, arguments);
                try {
                    var rawMime = String(mime || '').trim();
                    var m = rawMime.toLowerCase();
                    sb.__zbTrack = m.indexOf('audio/') === 0 ? 'audio' : 'video';
                    sb.__zbMime = rawMime;
                    sb.__zbBufferId = 'sb' + (++sbSeq);
                } catch (_) {}
                return sb;
            };

            var origAppend = window.SourceBuffer.prototype.appendBuffer;
            window.SourceBuffer.prototype.appendBuffer = function (data) {
                try {
                    var byteLen = data ? (data.byteLength || 0) : 0;
                    if (byteLen > 0) {
                        var track = this.__zbTrack || 'video';
                        var bufferId = this.__zbBufferId || track;
                        var mime = this.__zbMime || '';
                        var shouldCapture = window.__zbMseRecActive || byteLen <= MAX_RECENT_BYTES;
                        if (shouldCapture) {
                            var u8 = data instanceof ArrayBuffer
                                ? new Uint8Array(data).slice()
                                : new Uint8Array(data.buffer, data.byteOffset || 0, byteLen).slice();
                            if (u8.byteLength > 0) {
                                var isInit = isMseInitChunk(u8, mime);
                                if (isInit) {
                                    mseInitByBuffer[bufferId] = {
                                        track: track,
                                        bufferId: bufferId,
                                        mime: mime,
                                        bytes: u8.slice()
                                    };
                                }
                                if (window.__zbMseRecActive) {
                                    postMseChunk(track, bufferId, mime, isInit, u8, false);
                                } else if (u8.byteLength <= MAX_RECENT_BYTES) {
                                    while (mseRecentBytes + u8.byteLength > MAX_RECENT_BYTES && mseRecentChunks.length > 0) {
                                        var evicted = mseRecentChunks.shift();
                                        mseRecentBytes -= (evicted && evicted.bytes) ? evicted.bytes.byteLength : 0;
                                    }
                                    mseRecentChunks.push({
                                        track: track,
                                        bufferId: bufferId,
                                        mime: mime,
                                        isInit: isInit,
                                        bytes: u8
                                    });
                                    mseRecentBytes += u8.byteLength;
                                }
                            }
                        }
                    }
                } catch (_) {}
                return origAppend.apply(this, arguments);
            };
        }

        // 3. Blob URL #EXTM3U sniffer
        if (window.URL && typeof window.URL.createObjectURL === 'function') {
            var origCreateObjUrl = window.URL.createObjectURL;
            window.URL.createObjectURL = function (obj) {
                var res = origCreateObjUrl.apply(this, arguments);
                try {
                    if (obj && typeof obj.text === 'function' && obj.size >= 7 && obj.size < 4 * 1024 * 1024) {
                        var btype = (obj.type || '').toLowerCase();
                        if (!btype || btype.indexOf('mpegurl') !== -1 || btype.indexOf('text') !== -1 || btype.indexOf('octet-stream') !== -1 || btype.indexOf('application') !== -1) {
                            obj.text().then(function (txt) {
                                if (txt && txt.trimStart().indexOf('#EXTM3U') === 0) {
                                    emitInlineM3u8(txt);
                                }
                            }).catch(function () {});
                        }
                    }
                } catch (_) {}
                return res;
            };
        }

        // 4. fetch response-header + body sniffer
        if (typeof window.fetch === 'function') {
            var origFetch = window.fetch;
            function readHeadTextBounded(resp, maxBytes, cb) {
                try {
                    var cloned = resp.clone();
                    if (!cloned.body || typeof cloned.body.getReader !== 'function' || typeof TextDecoder !== 'function') {
                        cloned.text().then(cb).catch(function () {});
                        return;
                    }
                    var reader = cloned.body.getReader();
                    var dec = new TextDecoder('utf-8');
                    var acc = '';
                    var total = 0;
                    function pump() {
                        reader.read().then(function (res) {
                            if (res.done) {
                                acc += dec.decode();
                                cb(acc);
                                return;
                            }
                            var val = res.value;
                            if (val && val.byteLength) {
                                total += val.byteLength;
                                acc += dec.decode(val, { stream: true });
                            }
                            if (total >= maxBytes) {
                                try { reader.cancel(); } catch (_) {}
                                cb(acc);
                                return;
                            }
                            pump();
                        }).catch(function () {});
                    }
                    pump();
                } catch (_) {}
            }
            window.fetch = function (input) {
                var reqUrl = typeof input === 'string' ? input : (input && input.url ? input.url : '');
                if (reqUrl && DIRECT_MEDIA_URL_RE.test(reqUrl)) emitSniffed(reqUrl, '');
                var p = origFetch.apply(this, arguments);
                if (reqUrl && !SKIP_RE.test(reqUrl) && p && typeof p.then === 'function') {
                    p.then(function (resp) {
                        try {
                            if (!resp || !resp.ok) return;
                            var finalUrl = resp.url || reqUrl;
                            var ct = (resp.headers && resp.headers.get('content-type') || '').toLowerCase();
                            if (isSubtitleCt(ct)) { emitSubtitle(finalUrl); return; }
                            if (ct.indexOf('mpegurl') !== -1) { emitSniffed(finalUrl, 'hls'); return; }
                            if (ct.indexOf('dash+xml') !== -1) { emitSniffed(finalUrl, 'dash'); return; }
                            if (ct.indexOf('video/') === 0 && ct.indexOf('mp2t') === -1) {
                                emitSniffed(finalUrl, ct.indexOf('webm') !== -1 ? 'webm' : 'mp4');
                                return;
                            }
                            if (ct.indexOf('text/html') !== -1 || ct.indexOf('text/css') !== -1 ||
                                ct.indexOf('javascript') !== -1 || ct.indexOf('image/') === 0 ||
                                ct.indexOf('font/') === 0 || ct.indexOf('audio/') === 0) {
                                return;
                            }
                            var cl = parseInt(resp.headers && resp.headers.get('content-length') || '0', 10);
                            if (cl > 262144) return;
                            if (isTokenGenerateEndpoint(finalUrl)) {
                                resp.clone().text().then(function (txt) {
                                    handleTokenRefreshBody(finalUrl, resp.status, txt);
                                }).catch(function () {});
                                return;
                            }
                            if (!ct || ct.indexOf('text/plain') !== -1 || ct.indexOf('octet-stream') !== -1 || ct.indexOf('xml') !== -1 || ct.indexOf('json') !== -1) {
                                if (cl > 0) {
                                    resp.clone().text().then(function (txt) { sniffText(finalUrl, txt); }).catch(function () {});
                                } else {
                                    readHeadTextBounded(resp, 131072, function (txt) { sniffText(finalUrl, txt); });
                                }
                            }
                        } catch (_) {}
                    }).catch(function () {});
                }
                return p;
            };
        }

        // 5. XMLHttpRequest response-header + body sniffer
        if (typeof window.XMLHttpRequest === 'function') {
            var origOpen = XMLHttpRequest.prototype.open;
            var origSend = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.open = function (method, url) {
                this.__zbUrl = typeof url === 'string' ? url : '';
                if (this.__zbUrl && DIRECT_MEDIA_URL_RE.test(this.__zbUrl)) emitSniffed(this.__zbUrl, '');
                return origOpen.apply(this, arguments);
            };
            XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                if (xhr.__zbUrl && !SKIP_RE.test(xhr.__zbUrl)) {
                    xhr.addEventListener('load', function () {
                        try {
                            if (xhr.status && xhr.status >= 300) return;
                            var finalUrl = xhr.responseURL || xhr.__zbUrl;
                            var ct = (xhr.getResponseHeader('content-type') || '').toLowerCase();
                            if (isSubtitleCt(ct)) { emitSubtitle(finalUrl); return; }
                            if (ct.indexOf('mpegurl') !== -1) { emitSniffed(finalUrl, 'hls'); return; }
                            if (ct.indexOf('dash+xml') !== -1) { emitSniffed(finalUrl, 'dash'); return; }
                            if (ct.indexOf('video/') === 0 && ct.indexOf('mp2t') === -1) {
                                emitSniffed(finalUrl, ct.indexOf('webm') !== -1 ? 'webm' : 'mp4');
                                return;
                            }
                            if (ct.indexOf('text/html') !== -1 || ct.indexOf('text/css') !== -1 ||
                                ct.indexOf('javascript') !== -1 || ct.indexOf('image/') === 0 ||
                                ct.indexOf('font/') === 0 || ct.indexOf('audio/') === 0) {
                                return;
                            }
                            if (xhr.responseType === '' || xhr.responseType === 'text') {
                                if (isTokenGenerateEndpoint(finalUrl)) {
                                    handleTokenRefreshBody(finalUrl, xhr.status || 200, xhr.responseText);
                                } else if (xhr.responseText && xhr.responseText.length <= 262144) {
                                    sniffText(finalUrl, xhr.responseText);
                                }
                            } else if (xhr.responseType === 'blob' && xhr.response && typeof xhr.response.text === 'function' && xhr.response.size >= 7 && xhr.response.size <= 262144) {
                                xhr.response.text().then(function (txt) { sniffText(finalUrl, txt); }).catch(function () {});
                            } else if (xhr.responseType === 'arraybuffer' && xhr.response && xhr.response.byteLength >= 7 && xhr.response.byteLength <= 262144) {
                                var bytes = new Uint8Array(xhr.response, 0, Math.min(64, xhr.response.byteLength));
                                var prefix = '';
                                for (var i = 0; i < bytes.length; i++) prefix += String.fromCharCode(bytes[i]);
                                sniffText(finalUrl, prefix);
                            }
                        } catch (_) {}
                    });
                }
                return origSend.apply(this, arguments);
            };
        }
    }

    installPageSnifferCore();
})();
