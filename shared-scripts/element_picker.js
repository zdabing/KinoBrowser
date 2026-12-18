(function () {
    'use strict';
    if (window.__zbElementPickerInstalled) return;
    window.__zbElementPickerInstalled = true;

    var BOX_ID = '__zb_element_picker_box';
    var state = {
        active: false,
        token: '',
        target: null,
        box: null
    };

    function isSafeCssIdent(str) {
        return /^[a-zA-Z_-][a-zA-Z0-9_-]{0,48}$/.test(str);
    }

    function looksRandomToken(str) {
        if (!str || str.length > 36) return true;
        var digits = (str.match(/\d/g) || []).length;
        return digits >= 5;
    }

    function segmentFor(el) {
        if (!el || el.nodeType !== 1) return '';
        var tag = (el.tagName || 'div').toLowerCase();
        if (el.id && isSafeCssIdent(el.id) && !looksRandomToken(el.id)) {
            return '#' + el.id;
        }
        var classes = [];
        if (el.classList && el.classList.length) {
            for (var i = 0; i < el.classList.length && classes.length < 2; i++) {
                var c = el.classList[i];
                if (isSafeCssIdent(c) && !looksRandomToken(c)) {
                    classes.push('.' + c);
                }
            }
        }
        return tag + classes.join('');
    }

    function computeSelector(el) {
        if (!el || el.nodeType !== 1) return '';
        var seg = segmentFor(el);
        if (seg.indexOf('#') === 0) return seg;

        try {
            if (seg.indexOf('.') >= 0 && document.querySelectorAll(seg).length <= 3) {
                return seg;
            }
        } catch (_) {}

        var parts = [seg];
        var cur = el.parentElement;
        var depth = 0;
        while (cur && cur !== document.body && cur !== document.documentElement && depth < 2) {
            var pSeg = segmentFor(cur);
            if (!pSeg) break;
            parts.unshift(pSeg);
            if (pSeg.indexOf('#') === 0) break;
            cur = cur.parentElement;
            depth++;
        }
        return parts.join(' > ');
    }

    function ensureBox() {
        if (state.box && state.box.parentNode) return state.box;
        var box = document.getElementById(BOX_ID);
        if (!box) {
            box = document.createElement('div');
            box.id = BOX_ID;
            box.style.cssText = 'position:fixed;pointer-events:none;z-index:2147483647;' +
                'border:2px dashed #ef4444;background:rgba(239,68,68,0.16);border-radius:6px;' +
                'box-sizing:border-box;display:none;transition:all 80ms ease-out;';
            (document.documentElement || document.body).appendChild(box);
        }
        state.box = box;
        return box;
    }

    function highlightElement(el) {
        var box = ensureBox();
        if (!el || !el.getBoundingClientRect) {
            box.style.display = 'none';
            return;
        }
        var rect = el.getBoundingClientRect();
        box.style.display = 'block';
        box.style.left = Math.max(0, rect.left) + 'px';
        box.style.top = Math.max(0, rect.top) + 'px';
        box.style.width = Math.max(4, rect.width) + 'px';
        box.style.height = Math.max(4, rect.height) + 'px';
    }

    function notifyPicked(el) {
        if (!el) return;
        var sel = computeSelector(el);
        var count = 0;
        try {
            if (sel) count = document.querySelectorAll(sel).length;
        } catch (_) {}
        var p = el.parentElement;
        var canExpand = Boolean(p && p !== document.body && p !== document.documentElement);
        try {
            var b = window.__zbHostBridge;
            if (b && typeof b.postMessage === 'function') {
                b.postMessage(JSON.stringify({
                    type: 'elementPicked',
                    token: state.token,
                    isTopFrame: true,
                    data: {
                        selector: sel,
                        tagName: (el.tagName || '').toLowerCase(),
                        matchCount: count,
                        canExpandParent: canExpand
                    }
                }));
            }
        } catch (_) {}
    }

    function onClickCapture(ev) {
        if (!state.active) return;
        var target = ev.target;
        if (!target || target.id === BOX_ID || target === document.documentElement || target === document.body) {
            return;
        }
        ev.preventDefault();
        ev.stopPropagation();
        if (typeof ev.stopImmediatePropagation === 'function') {
            ev.stopImmediatePropagation();
        }
        state.target = target;
        highlightElement(target);
        notifyPicked(target);
    }

    function repositionOnScroll() {
        if (state.active && state.target) {
            highlightElement(state.target);
        }
    }

    window.__zbStartElementPicker = function (tok) {
        state.token = String(tok || '');
        state.active = true;
        state.target = null;
        var box = ensureBox();
        box.style.display = 'none';
        document.addEventListener('click', onClickCapture, true);
        window.addEventListener('scroll', repositionOnScroll, true);
    };

    window.__zbPickerExpandParent = function (tok) {
        if (!state.active || String(tok || '') !== state.token || !state.target) return;
        var p = state.target.parentElement;
        if (p && p !== document.body && p !== document.documentElement) {
            state.target = p;
            highlightElement(p);
            notifyPicked(p);
        }
    };

    window.__zbPickerExit = function (tok) {
        if (tok && state.token && String(tok) !== state.token) return;
        state.active = false;
        state.target = null;
        document.removeEventListener('click', onClickCapture, true);
        window.removeEventListener('scroll', repositionOnScroll, true);
        if (state.box && state.box.parentNode) {
            state.box.parentNode.removeChild(state.box);
        }
        state.box = null;
    };
})();
