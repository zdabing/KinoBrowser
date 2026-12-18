(function () {
    'use strict';
    if (window.__zbrowserPageTranslatorInstalled) return;
    window.__zbrowserPageTranslatorInstalled = true;
    if (window.top !== window.self) return;

    const __translateToken = typeof window.__zbrowserTranslateToken === 'string' ? window.__zbrowserTranslateToken : '';
    try { delete window.__zbrowserTranslateToken; } catch (_) {}

    const STYLE_ID = '__zb_translate_css';
    const BI_CLASS = '__zb_tr_bi';
    const BI_INLINE_CLASS = '__zb_tr_bi_inline';
    const REP_CLASS = '__zb_tr_rep';

    const SKIP_TAGS = new Set([
        'SCRIPT', 'STYLE', 'NOSCRIPT', 'CODE', 'PRE', 'KBD', 'SAMP', 'VAR',
        'TEXTAREA', 'INPUT', 'SELECT', 'OPTION', 'SVG', 'MATH', 'CANVAS',
        'VIDEO', 'AUDIO', 'IFRAME', 'OBJECT', 'EMBED', 'HEAD', 'META', 'LINK', 'TITLE'
    ]);
    const INTERACTIVE_OR_MEDIA_SELECTOR = 'input,textarea,select,option,svg,math,canvas,video,audio,iframe,object,embed';
    const INLINE_TAGS = new Set(['A', 'BUTTON', 'SPAN', 'LABEL', 'STRONG', 'EM', 'B', 'I', 'SMALL', 'TD', 'TH']);
    const BLOCK_DESCENDANT_SELECTOR = 'p,div,h1,h2,h3,h4,h5,h6,li,ul,ol,table,section,article,main,header,footer,nav,blockquote,figcaption,dt,dd,summary';

    let active = false;
    let currentMode = 'OFF'; // OFF | BILINGUAL | REPLACE
    let currentTargetLang = 'zh-CN';
    let sessionId = 0;
    let nextReqId = 1;
    let hadBatchError = false;

    let items = [];
    const trackedElements = new WeakSet();
    const pendingQueue = [];
    const queuedSet = new Set();
    const inFlightBatches = new Map(); // reqId -> { sessionId, targetLang, items: [] }

    let ioObserver = null;
    let domObserver = null;
    let rescanTimer = null;
    let statusTimer = null;

    function emitHost(type, data) {
        try {
            if (window.__zbHostBridge && typeof window.__zbHostBridge.postMessage === 'function') {
                window.__zbHostBridge.postMessage(JSON.stringify({ type: type, data: data }));
                return true;
            }
            if (type === 'translateBatch' && window.ZBrowserBridge && typeof window.ZBrowserBridge.onTranslateBatch === 'function') {
                window.ZBrowserBridge.onTranslateBatch(JSON.stringify(data || {}));
                return true;
            }
            if (type === 'translateStatus' && window.ZBrowserBridge && typeof window.ZBrowserBridge.onTranslateStatus === 'function') {
                window.ZBrowserBridge.onTranslateStatus(JSON.stringify(data || {}));
                return true;
            }
        } catch (_) {}
        return false;
    }

    function ensureStyleInjected() {
        if (document.getElementById(STYLE_ID)) return;
        const root = document.head || document.documentElement;
        if (!root) return;
        const style = document.createElement('style');
        style.id = STYLE_ID;
        style.textContent =
            '.' + BI_CLASS + ' { display:block!important; margin-top:3px!important; font-size:0.94em!important; line-height:1.48!important; opacity:0.92!important; color:inherit!important; }\n' +
            '.' + BI_INLINE_CLASS + ' { display:inline!important; margin-left:4px!important; opacity:0.90!important; color:inherit!important; }\n' +
            '.' + REP_CLASS + ' { display:inline!important; color:inherit!important; }';
        root.appendChild(style);
    }

    function removeStyle() {
        const el = document.getElementById(STYLE_ID);
        if (el) el.remove();
    }

    function isTextAlreadyTargetLang(text, targetLang) {
        const sample = text.replace(/[\s\d\p{P}\p{S}]/gu, '');
        if (sample.length < 2) return true;
        if (targetLang === 'zh-CN' || targetLang === 'zh-TW') {
            const cjk = (sample.match(/[\u4E00-\u9FFF]/g) || []).length;
            const kana = (sample.match(/[\u3040-\u30FF]/g) || []).length;
            return kana === 0 && (cjk / sample.length) >= 0.55;
        }
        if (targetLang === 'ja') {
            const kana = (sample.match(/[\u3040-\u30FF]/g) || []).length;
            return (kana / sample.length) >= 0.18;
        }
        if (targetLang === 'ko') {
            const hangul = (sample.match(/[\uAC00-\uD7AF\u1100-\u11FF]/g) || []).length;
            return (hangul / sample.length) >= 0.30;
        }
        if (targetLang === 'en') {
            const ascii = (sample.match(/[A-Za-z]/g) || []).length;
            return (ascii / sample.length) >= 0.85;
        }
        return false;
    }

    function isWorthTranslating(text) {
        const clean = (text || '').replace(/\s+/g, ' ').trim();
        if (clean.length < 2 || clean.length > 1800) return false;
        if (/^https?:\/\/\S+$/i.test(clean)) return false;
        return /\p{L}/u.test(clean);
    }

    function isHiddenOrExcluded(el) {
        if (!el || el.nodeType !== 1) return true;
        if (SKIP_TAGS.has(el.tagName)) return true;
        if (el.classList && (
            el.classList.contains(BI_CLASS) ||
            el.classList.contains(BI_INLINE_CLASS) ||
            el.classList.contains(REP_CLASS) ||
            el.classList.contains('__zb_ad_collapsed') ||
            el.classList.contains('__zb_anti_ab_hidden') ||
            el.classList.contains('notranslate')
        )) {
            return true;
        }
        if (el.getAttribute && el.getAttribute('translate') === 'no') return true;
        if (el.isContentEditable) return true;
        try {
            const st = window.getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden') return true;
        } catch (_) {}
        return false;
    }

    function hasBlockChildWithText(el) {
        try {
            const nested = el.querySelectorAll(BLOCK_DESCENDANT_SELECTOR);
            for (let i = 0; i < nested.length; i++) {
                const child = nested[i];
                if (isHiddenOrExcluded(child)) continue;
                if ((child.textContent || '').trim().length >= 2) return true;
            }
        } catch (_) {}
        return false;
    }

    function hasInteractiveOrMediaChild(el) {
        try {
            return Boolean(el.querySelector && el.querySelector(INTERACTIVE_OR_MEDIA_SELECTOR));
        } catch (_) {
            return false;
        }
    }

    function collectLeafTextAndCheckInline(el, textOut, state) {
        for (let child = el.firstChild; child; child = child.nextSibling) {
            if (child.nodeType === 3) {
                const v = child.nodeValue || '';
                if (v.trim().length > 0) {
                    textOut.push(v);
                }
            } else if (child.nodeType === 1) {
                if (child.classList && (child.classList.contains(BI_CLASS) || child.classList.contains(BI_INLINE_CLASS) || child.classList.contains(REP_CLASS))) {
                    continue;
                }
                if (child.tagName === 'BR') {
                    textOut.push(' ');
                    state.hasInlineMarkup = true;
                    continue;
                }
                if (SKIP_TAGS.has(child.tagName)) {
                    if (child.tagName === 'CODE' || child.tagName === 'VAR' || child.tagName === 'KBD') {
                        const codeTxt = (child.textContent || '').trim();
                        if (codeTxt) textOut.push(codeTxt);
                    }
                    state.hasInlineMarkup = true;
                    continue;
                }
                if (isHiddenOrExcluded(child)) continue;
                state.hasInlineMarkup = true;
                collectLeafTextAndCheckInline(child, textOut, state);
            }
        }
    }

    function collectDirectTextNodes(el) {
        const nodes = [];
        for (let child = el.firstChild; child; child = child.nextSibling) {
            if (child.nodeType === 3) {
                const v = child.nodeValue || '';
                if (v.trim().length > 0) nodes.push(child);
            }
        }
        return nodes;
    }

    function pruneDetachedItems() {
        if (items.length === 0) return;
        items = items.filter(function (it) { return it && it.el && it.el.isConnected; });
    }

    function collectTranslatableItems(rootEl) {
        const body = rootEl || document.body;
        if (!body) return [];
        pruneDetachedItems();
        const added = [];
        const stack = [body];
        while (stack.length > 0) {
            const el = stack.pop();
            if (!el || el.nodeType !== 1 || isHiddenOrExcluded(el)) continue;
            if (trackedElements.has(el)) continue;

            if (el !== body && !hasBlockChildWithText(el) && !hasInteractiveOrMediaChild(el)) {
                const parts = [];
                const inlineState = { hasInlineMarkup: false };
                collectLeafTextAndCheckInline(el, parts, inlineState);
                const combined = parts.join(' ').replace(/\s+/g, ' ').trim();
                if (isWorthTranslating(combined)) {
                    const directNodes = inlineState.hasInlineMarkup ? [] : collectDirectTextNodes(el);
                    const origValues = directNodes.map(function (n) { return n.nodeValue || ''; });
                    const origChildNodes = inlineState.hasInlineMarkup ? Array.prototype.slice.call(el.childNodes) : null;
                    trackedElements.add(el);
                    const item = {
                        el: el,
                        hasInlineMarkup: inlineState.hasInlineMarkup,
                        textNodes: directNodes,
                        origValues: origValues,
                        origChildNodes: origChildNodes,
                        origCombined: combined,
                        isInline: INLINE_TAGS.has(el.tagName),
                        translationsByLang: Object.create(null),
                        biNode: null,
                        repNode: null,
                        replacedActive: false
                    };
                    items.push(item);
                    added.push(item);
                    continue;
                }
            }

            const children = el.children;
            if (children && children.length > 0) {
                for (let i = children.length - 1; i >= 0; i--) {
                    stack.push(children[i]);
                }
            }
        }
        return added;
    }

    function restoreOriginalDom(item) {
        if (item.biNode && item.biNode.parentNode) {
            item.biNode.parentNode.removeChild(item.biNode);
        }
        item.biNode = null;

        if (item.hasInlineMarkup) {
            if (item.replacedActive && item.origChildNodes) {
                if (item.repNode && item.repNode.parentNode) {
                    item.repNode.parentNode.removeChild(item.repNode);
                }
                item.repNode = null;
                while (item.el.firstChild) {
                    item.el.removeChild(item.el.firstChild);
                }
                for (let i = 0; i < item.origChildNodes.length; i++) {
                    item.el.appendChild(item.origChildNodes[i]);
                }
                item.replacedActive = false;
            }
        } else {
            for (let i = 0; i < item.textNodes.length; i++) {
                if (item.textNodes[i].nodeValue !== item.origValues[i]) {
                    item.textNodes[i].nodeValue = item.origValues[i];
                }
            }
        }
    }

    function applyItemRender(item, mode, targetLang) {
        if (!item || !item.el || !item.el.isConnected) return;
        const translated = item.translationsByLang[targetLang];

        if (mode === 'OFF' || !translated) {
            restoreOriginalDom(item);
            return;
        }

        if (mode === 'REPLACE') {
            if (item.biNode && item.biNode.parentNode) {
                item.biNode.parentNode.removeChild(item.biNode);
            }
            item.biNode = null;

            if (item.hasInlineMarkup) {
                if (!item.replacedActive) {
                    item.origChildNodes = Array.prototype.slice.call(item.el.childNodes);
                    while (item.el.firstChild) {
                        item.el.removeChild(item.el.firstChild);
                    }
                    const rep = document.createElement('span');
                    rep.setAttribute('translate', 'no');
                    rep.className = REP_CLASS;
                    item.repNode = rep;
                    item.el.appendChild(rep);
                    item.replacedActive = true;
                }
                if (item.repNode) {
                    item.repNode.textContent = translated;
                }
            } else if (item.textNodes.length > 0) {
                item.textNodes[0].nodeValue = translated;
                for (let i = 1; i < item.textNodes.length; i++) {
                    item.textNodes[i].nodeValue = '';
                }
            }
            return;
        }

        if (mode === 'BILINGUAL') {
            restoreOriginalDom(item);
            if (translated.trim() === item.origCombined) {
                return;
            }
            if (!item.biNode || !item.biNode.isConnected) {
                const node = document.createElement('span');
                node.setAttribute('translate', 'no');
                node.className = item.isInline ? BI_INLINE_CLASS : BI_CLASS;
                item.biNode = node;
                item.el.appendChild(node);
            }
            item.biNode.textContent = translated;
        }
    }

    function applyModeToAll(mode, targetLang) {
        for (let i = 0; i < items.length; i++) {
            applyItemRender(items[i], mode, targetLang);
        }
    }

    function needsTranslationForLang(item, targetLang) {
        if (!item || !item.el || !item.el.isConnected) return false;
        if (item.translationsByLang[targetLang]) return false;
        if (isTextAlreadyTargetLang(item.origCombined, targetLang)) {
            item.translationsByLang[targetLang] = item.origCombined;
            return false;
        }
        return true;
    }

    function enqueueItem(item) {
        if (!active || currentMode === 'OFF' || hadBatchError) return;
        if (!needsTranslationForLang(item, currentTargetLang)) return;
        if (queuedSet.has(item)) return;
        queuedSet.add(item);
        pendingQueue.push(item);
    }

    function enqueueItemsWithPriority(candidateList) {
        const list = candidateList || items;
        const vh = window.innerHeight || document.documentElement.clientHeight || 800;
        const margin = 320;
        const visible = [];
        const rest = [];
        for (let i = 0; i < list.length; i++) {
            const item = list[i];
            if (!needsTranslationForLang(item, currentTargetLang)) continue;
            let inView = false;
            try {
                const rect = item.el.getBoundingClientRect();
                inView = rect.bottom >= -120 && rect.top <= vh + margin;
            } catch (_) {}
            if (inView) visible.push(item);
            else rest.push(item);
        }
        for (let i = 0; i < visible.length; i++) enqueueItem(visible[i]);
        if (ioObserver) {
            for (let i = 0; i < rest.length; i++) {
                try { ioObserver.observe(rest[i].el); } catch (_) { enqueueItem(rest[i]); }
            }
        } else {
            for (let i = 0; i < rest.length; i++) enqueueItem(rest[i]);
        }
    }

    function emitStatus(errorMsg) {
        if (statusTimer !== null) {
            clearTimeout(statusTimer);
            statusTimer = null;
        }
        let translatedCount = 0;
        let totalCount = 0;
        for (let i = 0; i < items.length; i++) {
            if (!items[i].el.isConnected) continue;
            totalCount++;
            if (items[i].translationsByLang[currentTargetLang]) translatedCount++;
        }
        const effectiveError = errorMsg || '';
        emitHost('translateStatus', {
            mode: currentMode,
            targetLang: currentTargetLang,
            isTranslating: !effectiveError && !hadBatchError && active && currentMode !== 'OFF' && (pendingQueue.length > 0 || inFlightBatches.size > 0),
            translatedBlocks: translatedCount,
            totalBlocks: totalCount,
            error: effectiveError
        });
    }

    function scheduleStatus() {
        if (statusTimer !== null || hadBatchError) return;
        statusTimer = setTimeout(function () {
            statusTimer = null;
            if (!hadBatchError) emitStatus('');
        }, 120);
    }

    function pumpQueue() {
        if (!active || currentMode === 'OFF' || hadBatchError) return;
        while (inFlightBatches.size < 2 && pendingQueue.length > 0) {
            const batchItems = [];
            let charBudget = 0;
            while (pendingQueue.length > 0 && batchItems.length < 12) {
                const next = pendingQueue.shift();
                queuedSet.delete(next);
                if (!needsTranslationForLang(next, currentTargetLang)) continue;
                const len = next.origCombined.length;
                if (batchItems.length > 0 && charBudget + len > 1800) {
                    queuedSet.add(next);
                    pendingQueue.unshift(next);
                    break;
                }
                batchItems.push(next);
                charBudget += len;
            }
            if (batchItems.length === 0) continue;

            const reqId = nextReqId++;
            inFlightBatches.set(reqId, {
                sessionId: sessionId,
                targetLang: currentTargetLang,
                items: batchItems
            });
            emitHost('translateBatch', {
                reqId: reqId,
                targetLang: currentTargetLang,
                texts: batchItems.map(function (it) { return it.origCombined; })
            });
        }
        scheduleStatus();
    }

    function ensureObservers() {
        if (!ioObserver && typeof IntersectionObserver === 'function') {
            ioObserver = new IntersectionObserver(function (entries) {
                if (!active || currentMode === 'OFF' || hadBatchError) return;
                let enqueued = false;
                for (let i = 0; i < entries.length; i++) {
                    const entry = entries[i];
                    if (!entry.isIntersecting) continue;
                    try { ioObserver.unobserve(entry.target); } catch (_) {}
                    for (let j = 0; j < items.length; j++) {
                        if (items[j].el === entry.target) {
                            enqueueItem(items[j]);
                            enqueued = true;
                            break;
                        }
                    }
                }
                if (enqueued) pumpQueue();
            }, { rootMargin: '280px 0px' });
        }

        if (!domObserver && document.body && typeof MutationObserver === 'function') {
            domObserver = new MutationObserver(function (mutations) {
                if (!active || currentMode === 'OFF' || hadBatchError) return;
                let sawNewElements = false;
                for (let i = 0; i < mutations.length; i++) {
                    const added = mutations[i].addedNodes;
                    if (!added) continue;
                    for (let j = 0; j < added.length; j++) {
                        const n = added[j];
                        if (n && n.nodeType === 1 && !n.classList.contains(BI_CLASS) && !n.classList.contains(BI_INLINE_CLASS) && !n.classList.contains(REP_CLASS)) {
                            sawNewElements = true;
                            break;
                        }
                    }
                    if (sawNewElements) break;
                }
                if (!sawNewElements || rescanTimer !== null) return;
                rescanTimer = setTimeout(function () {
                    rescanTimer = null;
                    if (!active || currentMode === 'OFF' || hadBatchError) return;
                    const newlyFound = collectTranslatableItems(document.body);
                    if (newlyFound.length > 0) {
                        enqueueItemsWithPriority(newlyFound);
                        pumpQueue();
                    }
                }, 380);
            });
            domObserver.observe(document.body, { childList: true, subtree: true });
        }
    }

    function teardownObservers() {
        if (ioObserver) {
            try { ioObserver.disconnect(); } catch (_) {}
            ioObserver = null;
        }
        if (domObserver) {
            try { domObserver.disconnect(); } catch (_) {}
            domObserver = null;
        }
        if (rescanTimer !== null) {
            clearTimeout(rescanTimer);
            rescanTimer = null;
        }
    }

    window.__zbrowserTranslateCommand = function (cmd, token) {
        if (!__translateToken || token !== __translateToken) return;
        if (!cmd || typeof cmd !== 'object') return;
        const action = String(cmd.action || 'start');
        const nextMode = String(cmd.mode || 'BILINGUAL');
        const nextLang = String(cmd.targetLang || currentTargetLang || 'zh-CN');

        if (action === 'stop') {
            active = false;
            hadBatchError = false;
            currentMode = 'OFF';
            sessionId++;
            pendingQueue.length = 0;
            queuedSet.clear();
            inFlightBatches.clear();
            teardownObservers();
            applyModeToAll('OFF', currentTargetLang);
            removeStyle();
            emitStatus('');
            return;
        }

        const langChanged = nextLang !== currentTargetLang;
        currentTargetLang = nextLang;
        currentMode = nextMode;

        if (nextMode === 'OFF') {
            active = false;
            hadBatchError = false;
            sessionId++;
            pendingQueue.length = 0;
            queuedSet.clear();
            inFlightBatches.clear();
            teardownObservers();
            applyModeToAll('OFF', currentTargetLang);
            emitStatus('');
            return;
        }

        active = true;
        hadBatchError = false;
        ensureStyleInjected();
        ensureObservers();

        if (action === 'start' || langChanged) {
            sessionId++;
            pendingQueue.length = 0;
            queuedSet.clear();
            inFlightBatches.clear();
        }

        collectTranslatableItems(document.body);
        applyModeToAll(currentMode, currentTargetLang);
        enqueueItemsWithPriority(items);
        pumpQueue();
        emitStatus('');
    };

    window.__zbrowserTranslateResponse = function (reqId, translations, errorMsg, token) {
        if (!__translateToken || token !== __translateToken) return;
        const batch = inFlightBatches.get(reqId);
        inFlightBatches.delete(reqId);
        if (!batch || batch.sessionId !== sessionId || !active || currentMode === 'OFF' || hadBatchError) {
            if (!hadBatchError) pumpQueue();
            return;
        }

        if (errorMsg) {
            hadBatchError = true;
            sessionId++;
            pendingQueue.length = 0;
            queuedSet.clear();
            inFlightBatches.clear();
            emitStatus(String(errorMsg));
            return;
        }

        if (Array.isArray(translations)) {
            for (let i = 0; i < batch.items.length; i++) {
                const item = batch.items[i];
                const tr = typeof translations[i] === 'string' ? translations[i] : '';
                if (tr) {
                    item.translationsByLang[batch.targetLang] = tr;
                    if (batch.targetLang === currentTargetLang) {
                        applyItemRender(item, currentMode, currentTargetLang);
                    }
                }
            }
        }
        pumpQueue();
        emitStatus('');
    };
})();
