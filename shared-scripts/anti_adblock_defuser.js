(function () {
    'use strict';
    if (window.__zbrowserAntiAdblockInstalled) return;
    window.__zbrowserAntiAdblockInstalled = true;

    const defaultCfg = {
        adBlockEnabled: true,
        adExemptHosts: []
    };

    let activeCfg = Object.assign({}, defaultCfg, window.__zbrowserPrivacyConfig || {});
    const __defuserToken = typeof window.__zbrowserDefuserToken === 'string' ? window.__zbrowserDefuserToken : '';
    try { delete window.__zbrowserDefuserToken; } catch (_) {}

    const STYLE_ID = '__zb_anti_adblock_css';
    const HIDDEN_CLASS = '__zb_anti_ab_hidden';
    const SCROLL_UNLOCK_ATTR = 'data-zb-scroll-unlocked';
    const BLUR_UNLOCK_ATTR = 'data-zb-blur-unlocked';

    // Only unambiguous wall/framework containers go into static CSS so technical articles are never hidden.
    const STATIC_WALL_SELECTORS = [
        '.fc-ab-root',
        '.fc-dialog-overlay',
        '.fc-dialog-container',
        '#adblock-notice',
        '.adblock-notice',
        '#adblock-modal',
        '.adblock-modal',
        '.adblock-overlay',
        '.adblock-wall',
        '#adblock-wall',
        '.adb-overlay',
        '#adb-modal',
        '.ab-detected-overlay'
    ];
    const DYNAMIC_WALL_SELECTORS = STATIC_WALL_SELECTORS.concat([
        '[class*="anti-adblock"]',
        '[id*="anti-adblock"]',
        '[class*="adblock-detect"]',
        '[id*="adblock-detect"]'
    ]);
    const DYNAMIC_WALL_QUERY = DYNAMIC_WALL_SELECTORS.join(',');
    const CANDIDATE_CONTAINER_QUERY =
        'body > div, body > section, body > aside, ' +
        '#app > div, #root > div, #__next > div, #__nuxt > div, ' +
        '[role="dialog"], [aria-modal="true"], ' +
        '[class*="modal"], [class*="dialog"], [class*="overlay"], [class*="popup"], [class*="mask"], ' +
        '[id*="modal"], [id*="overlay"]';

    const CN_WALL_RE = /(?:(?:检测到|发现|您(?:已|正在)?(?:开启|启用|使用)).{0,24}(?:广告拦截|广告屏蔽|去广告|屏蔽插件|ad\s*block))|(?:(?:请|麻烦|为了继续).{0,20}(?:关闭|停用|禁用|暂停|白名单).{0,24}(?:广告拦截|广告屏蔽|屏蔽插件|ad\s*block))/i;
    const EN_WALL_RE = /(?:(?:ad\s*block(?:er|ing)?|advertising\s+blocker).{0,50}(?:detected|enabled|turn\s+off|disable|pause|whitelist|allow\s+ads))|(?:(?:please|kindly|looks\s+like).{0,30}(?:disable|turn\s+off|pause|whitelist|using).{0,35}(?:ad\s*block(?:er|ing)?))/i;
    const PROTECTED_TAGS = new Set(['HTML', 'BODY', 'MAIN', 'ARTICLE', 'NAV', 'HEADER', 'FOOTER']);

    function isHostExempt(list) {
        try {
            const host = (window.location && window.location.hostname || '').toLowerCase();
            if (!host || !Array.isArray(list)) return false;
            return list.some(function (h) {
                const norm = String(h || '').trim().toLowerCase();
                return norm && (host === norm || host.endsWith('.' + norm));
            });
        } catch (_) {
            return false;
        }
    }

    function isAdShieldActive() {
        if (!window.location || window.location.href === 'about:blank') return false;
        return Boolean(activeCfg.adBlockEnabled) && !isHostExempt(activeCfg.adExemptHosts);
    }

    function setSafePrimitiveFlag(name, value) {
        try {
            const cur = window[name];
            if (cur !== undefined && typeof cur === 'object' && cur !== null) return;
            window[name] = value;
        } catch (_) {}
    }

    function installDocumentStartShims() {
        if (!isAdShieldActive()) return;
        setSafePrimitiveFlag('canRunAds', true);
        setSafePrimitiveFlag('isAdBlockActive', false);
        setSafePrimitiveFlag('adblock', false);
        setSafePrimitiveFlag('adBlockDetected', false);
        setSafePrimitiveFlag('noBlocker', true);
        setSafePrimitiveFlag('adsLoaded', true);
        setSafePrimitiveFlag('adblockEnabled', false);
        setSafePrimitiveFlag('google_ad_status', 1);

        try {
            const Detector = function () {};
            Detector.prototype.setOption = function () { return this; };
            Detector.prototype.check = function () { return false; };
            Detector.prototype.emitEvent = function () { return this; };
            Detector.prototype.clearEvent = function () { return this; };
            Detector.prototype.on = function (detected, fn) {
                if (!detected && typeof fn === 'function') { setTimeout(fn, 0); }
                return this;
            };
            Detector.prototype.onDetected = function () { return this; };
            Detector.prototype.onNotDetected = function (fn) {
                if (typeof fn === 'function') { setTimeout(fn, 0); }
                return this;
            };
            if (typeof window.FuckAdBlock !== 'function') window.FuckAdBlock = Detector;
            if (typeof window.BlockAdBlock !== 'function') window.BlockAdBlock = Detector;
            if (!window.fuckAdBlock) window.fuckAdBlock = new Detector();
            if (!window.blockAdBlock) window.blockAdBlock = new Detector();
            if (!window.sniffAdBlock) window.sniffAdBlock = new Detector();
        } catch (_) {}

        try {
            if (typeof window.admiral === 'undefined') {
                window.admiral = function () {};
            }
        } catch (_) {}
    }

    function ensureStyleInjected() {
        if (!isAdShieldActive()) {
            const old = document.getElementById(STYLE_ID);
            if (old) old.remove();
            return;
        }
        if (document.getElementById(STYLE_ID)) return;
        const root = document.head || document.documentElement;
        if (!root) return;
        const style = document.createElement('style');
        style.id = STYLE_ID;
        style.textContent = STATIC_WALL_SELECTORS.concat(['.' + HIDDEN_CLASS]).join(',') +
            ' { display:none!important; visibility:hidden!important; opacity:0!important; pointer-events:none!important; width:0!important; height:0!important; }';
        root.appendChild(style);
    }

    function isProtectedElement(el) {
        if (!el || el.nodeType !== 1) return true;
        if (PROTECTED_TAGS.has(el.tagName)) return true;
        if (el.id === 'app' || el.id === 'root' || el.id === '__next' || el.id === '__nuxt') return true;
        if (el.classList && (el.classList.contains('__zb_fs_frame') || el.classList.contains('__zb_fs_active'))) {
            return true;
        }
        try {
            if (el.querySelector && el.querySelector('video, audio, input[type="password"]')) return true;
        } catch (_) {}
        return false;
    }

    function hideBackdropSibling(el) {
        try {
            const vw = window.innerWidth || document.documentElement.clientWidth || 360;
            const vh = window.innerHeight || document.documentElement.clientHeight || 640;
            const candidates = [el.previousElementSibling, el.nextElementSibling];
            for (let i = 0; i < candidates.length; i++) {
                const sib = candidates[i];
                if (!sib || isProtectedElement(sib) || sib.classList.contains(HIDDEN_CLASS)) continue;
                const st = window.getComputedStyle(sib);
                if (st.position !== 'fixed' && st.position !== 'absolute') continue;
                const rect = sib.getBoundingClientRect();
                if (rect.width >= vw * 0.75 && rect.height >= vh * 0.75) {
                    const txt = (sib.textContent || '').trim();
                    const hasMedia = sib.querySelector && sib.querySelector('img, video, audio, form, input');
                    if (txt.length <= 20 && !hasMedia) {
                        sib.classList.add(HIDDEN_CLASS);
                    }
                }
            }
        } catch (_) {}
    }

    function unlockPageScroll() {
        try {
            const targets = [document.documentElement, document.body];
            for (let i = 0; i < targets.length; i++) {
                const node = targets[i];
                if (!node) continue;
                const st = window.getComputedStyle(node);
                if (st.overflow === 'hidden' || st.overflowY === 'hidden') {
                    node.style.setProperty('overflow', 'auto', 'important');
                    node.style.setProperty('overflow-y', 'auto', 'important');
                    node.setAttribute(SCROLL_UNLOCK_ATTR, '1');
                }
                if (node === document.body && st.position === 'fixed') {
                    node.style.setProperty('position', 'static', 'important');
                    node.setAttribute(SCROLL_UNLOCK_ATTR, '1');
                }
                if (st.filter && st.filter.indexOf('blur(') !== -1) {
                    node.style.setProperty('filter', 'none', 'important');
                    node.setAttribute(BLUR_UNLOCK_ATTR, '1');
                }
            }
            const blurRoots = document.querySelectorAll('#app, #root, #__next, #__nuxt, main, body > div');
            for (let i = 0; i < blurRoots.length; i++) {
                const el = blurRoots[i];
                if (!el || el.classList.contains(HIDDEN_CLASS)) continue;
                const st = window.getComputedStyle(el);
                if (st.filter && st.filter.indexOf('blur(') !== -1) {
                    el.style.setProperty('filter', 'none', 'important');
                    el.setAttribute(BLUR_UNLOCK_ATTR, '1');
                }
            }
        } catch (_) {}
    }

    let scanTimer = null;
    function scanAndDefuseWalls() {
        if (!isAdShieldActive() || !document.body) return;
        ensureStyleInjected();
        let defusedAny = false;

        try {
            const known = document.querySelectorAll(DYNAMIC_WALL_QUERY);
            for (let i = 0; i < known.length; i++) {
                const el = known[i];
                if (!el || isProtectedElement(el) || el.classList.contains(HIDDEN_CLASS)) continue;
                const text = (el.textContent || '').replace(/\s+/g, ' ').trim();
                if (text.length > 1600) continue;
                const st = window.getComputedStyle(el);
                const isFloating = st.position === 'fixed' || st.position === 'sticky' || st.position === 'absolute';
                if (isFloating || CN_WALL_RE.test(text) || EN_WALL_RE.test(text)) {
                    el.classList.add(HIDDEN_CLASS);
                    hideBackdropSibling(el);
                    defusedAny = true;
                }
            }
        } catch (_) {}

        try {
            const vw = window.innerWidth || document.documentElement.clientWidth || 360;
            const vh = window.innerHeight || document.documentElement.clientHeight || 640;
            const minW = vw * 0.30;
            const minH = vh * 0.25;
            const rawCandidates = document.querySelectorAll(CANDIDATE_CONTAINER_QUERY);
            const seen = new Set();
            for (let i = 0; i < rawCandidates.length; i++) {
                const el = rawCandidates[i];
                if (!el || seen.has(el)) continue;
                seen.add(el);
                if (isProtectedElement(el) || el.classList.contains(HIDDEN_CLASS)) continue;
                const st = window.getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden') continue;
                if (st.position !== 'fixed' && st.position !== 'sticky') continue;
                const z = parseInt(st.zIndex, 10);
                if (isNaN(z) || z < 50) continue;
                const rect = el.getBoundingClientRect();
                if (rect.width < minW || rect.height < minH) continue;
                const text = (el.textContent || '').replace(/\s+/g, ' ').trim();
                if (text.length < 16 || text.length > 1600) continue;
                if (CN_WALL_RE.test(text) || EN_WALL_RE.test(text)) {
                    el.classList.add(HIDDEN_CLASS);
                    hideBackdropSibling(el);
                    defusedAny = true;
                }
            }
        } catch (_) {}

        if (defusedAny) {
            unlockPageScroll();
        }
    }

    function scheduleScan(delayMs) {
        if (!isAdShieldActive()) return;
        if (scanTimer !== null) return;
        scanTimer = setTimeout(function () {
            scanTimer = null;
            scanAndDefuseWalls();
        }, typeof delayMs === 'number' ? delayMs : 160);
    }

    function clearDefusedState() {
        const styleEl = document.getElementById(STYLE_ID);
        if (styleEl) styleEl.remove();
        try {
            document.querySelectorAll('.' + HIDDEN_CLASS).forEach(function (el) {
                el.classList.remove(HIDDEN_CLASS);
            });
            document.querySelectorAll('[' + SCROLL_UNLOCK_ATTR + ']').forEach(function (el) {
                el.style.removeProperty('overflow');
                el.style.removeProperty('overflow-y');
                el.style.removeProperty('position');
                el.removeAttribute(SCROLL_UNLOCK_ATTR);
            });
            document.querySelectorAll('[' + BLUR_UNLOCK_ATTR + ']').forEach(function (el) {
                el.style.removeProperty('filter');
                el.removeAttribute(BLUR_UNLOCK_ATTR);
            });
        } catch (_) {}
    }

    window.__zbrowserUpdateAntiAdblockConfig = function (nextCfg, token) {
        if (!__defuserToken || token !== __defuserToken) return;
        activeCfg = Object.assign({}, defaultCfg, nextCfg || {});
        if (isAdShieldActive()) {
            installDocumentStartShims();
            ensureStyleInjected();
            scheduleScan(40);
        } else {
            clearDefusedState();
        }
    };

    installDocumentStartShims();
    ensureStyleInjected();

    let observerInstalled = false;
    function ensureObserver() {
        if (observerInstalled || !document.documentElement || typeof MutationObserver !== 'function') return;
        if (window.top !== window.self && (!window.location.hostname || window.location.href === 'about:blank')) return;
        observerInstalled = true;
        new MutationObserver(function (mutations) {
            if (!isAdShieldActive()) return;
            for (let i = 0; i < mutations.length; i++) {
                if (mutations[i].addedNodes && mutations[i].addedNodes.length > 0) {
                    scheduleScan(160);
                    return;
                }
            }
        }).observe(document.documentElement, { childList: true, subtree: true });
    }
    ensureObserver();

    document.addEventListener('DOMContentLoaded', function () {
        ensureStyleInjected();
        scheduleScan(80);
    }, { once: true });

    window.addEventListener('load', function () {
        scheduleScan(120);
        setTimeout(function () { scheduleScan(0); }, 1000);
        setTimeout(function () { scheduleScan(0); }, 2800);
    }, { once: true });
})();
