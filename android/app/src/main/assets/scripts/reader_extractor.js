(function () {
    'use strict';
    var NEGATIVE_RE = /comment|comment-list|reply|sidebar|widget|banner|advert|ad-|ads-|promo|sponsor|share|social|related|recommend|footer|header|nav|menu|breadcrumb|popup|modal|cookie|login|signup/i;
    var POSITIVE_RE = /article|content|entry|post|story|main|body|text|detail|chapter|blog|markdown|prose|rich_media_content/i;
    var SKIP_TAGS = {
        SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, SVG: 1, CANVAS: 1, NAV: 1,
        ASIDE: 1, FOOTER: 1, HEADER: 1, FORM: 1, BUTTON: 1, INPUT: 1,
        SELECT: 1, TEXTAREA: 1, IFRAME: 1, DIALOG: 1
    };

    function cleanText(s) {
        return String(s || '').replace(/\u00a0/g, ' ').replace(/[ \t\r\n]+/g, ' ').trim();
    }

    function isVisible(el) {
        if (!el || el.nodeType !== 1) return false;
        if (SKIP_TAGS[el.tagName]) return false;
        try {
            var st = window.getComputedStyle(el);
            if (!st || st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity) === 0) {
                return false;
            }
        } catch (_) {}
        return true;
    }

    function isNoisy(el) {
        if (!el || el.nodeType !== 1) return false;
        var cls = (typeof el.className === 'string' ? el.className : '') + ' ' + (el.id || '');
        if (!cls.trim()) return false;
        if (POSITIVE_RE.test(cls)) return false;
        return NEGATIVE_RE.test(cls);
    }

    function scoreElement(el) {
        if (!el || !isVisible(el) || isNoisy(el)) return -1;
        var ps = el.querySelectorAll ? el.querySelectorAll('p, pre, blockquote') : [];
        var textLen = 0;
        var pCount = 0;
        for (var i = 0; i < ps.length; i++) {
            var t = cleanText(ps[i].innerText || ps[i].textContent);
            if (t.length >= 20) {
                textLen += t.length;
                pCount++;
            }
        }
        if (textLen < 80) {
            var ownText = cleanText(el.innerText || el.textContent);
            textLen = ownText.length;
        }
        if (textLen < 120) return -1;
        var links = el.querySelectorAll ? el.querySelectorAll('a') : [];
        var linkTextLen = 0;
        for (var j = 0; j < links.length; j++) {
            linkTextLen += cleanText(links[j].textContent).length;
        }
        var linkDensity = textLen > 0 ? (linkTextLen / textLen) : 1;
        if (linkDensity > 0.45 && pCount < 3) return -1;
        var cls = (typeof el.className === 'string' ? el.className : '') + ' ' + (el.id || '');
        var bonus = 0;
        if (el.tagName === 'ARTICLE') bonus += 600;
        else if (el.tagName === 'MAIN' || (el.getAttribute && el.getAttribute('role') === 'main')) bonus += 400;
        if (POSITIVE_RE.test(cls)) bonus += 350;
        if (NEGATIVE_RE.test(cls)) bonus -= 400;
        return (textLen * (1 - Math.min(linkDensity, 0.8))) + (pCount * 35) + bonus;
    }

    function findBestRoot() {
        var candidates = [];
        var preferred = document.querySelectorAll('article, main, [role="main"], .article-content, .post-content, .entry-content, #js_content, #article_content');
        for (var i = 0; i < preferred.length; i++) candidates.push(preferred[i]);
        var fallbacks = document.querySelectorAll('section, div');
        var limit = Math.min(fallbacks.length, 320);
        for (var j = 0; j < limit; j++) candidates.push(fallbacks[j]);

        var best = null;
        var bestScore = 0;
        for (var k = 0; k < candidates.length; k++) {
            var s = scoreElement(candidates[k]);
            if (s > bestScore) {
                bestScore = s;
                best = candidates[k];
            }
        }
        return best || document.body;
    }

    function resolveImgSrc(img) {
        if (!img || !img.getAttribute) return '';
        var cand = img.currentSrc ||
            img.getAttribute('data-src') ||
            img.getAttribute('data-original') ||
            img.getAttribute('data-lazy-src') ||
            img.getAttribute('src') || '';
        cand = String(cand).trim();
        if (!cand || cand.indexOf('data:') === 0) return '';
        try {
            var abs = new URL(cand, window.location.href).toString();
            if (!/^https?:\/\//i.test(abs)) return '';
            var nw = img.naturalWidth || parseInt(img.getAttribute('width') || '0', 10) || (img.clientWidth || 0);
            var nh = img.naturalHeight || parseInt(img.getAttribute('height') || '0', 10) || (img.clientHeight || 0);
            if ((nw > 0 && nw < 90) || (nh > 0 && nh < 60)) return '';
            return abs;
        } catch (_) {
            return '';
        }
    }

    function extractTitle() {
        var og = document.querySelector('meta[property="og:title"]');
        var h1 = document.querySelector('article h1, main h1, h1');
        var h1Text = h1 ? cleanText(h1.innerText || h1.textContent) : '';
        var ogText = og ? cleanText(og.getAttribute('content')) : '';
        var docTitle = cleanText(document.title);
        if (h1Text.length >= 4 && h1Text.length <= 120) return h1Text;
        if (ogText.length >= 4) return ogText;
        return docTitle;
    }

    function extractByline() {
        var m = document.querySelector('meta[name="author"], meta[property="article:published_time"]');
        var el = document.querySelector('[rel="author"], .author, .byline, .post-meta, .article-meta');
        var txt = el ? cleanText(el.innerText || el.textContent) : '';
        if (txt.length >= 2 && txt.length <= 80) return txt;
        return m ? cleanText(m.getAttribute('content')).slice(0, 60) : '';
    }

    function extract() {
        var root = findBestRoot();
        if (!root) {
            return { ok: false, reason: '当前页面无可提取的正文内容' };
        }
        var title = extractTitle();
        var byline = extractByline();
        var siteMeta = document.querySelector('meta[property="og:site_name"]');
        var siteName = (siteMeta && cleanText(siteMeta.getAttribute('content'))) || (window.location.hostname || '').replace(/^www\./, '');

        var blocks = [];
        var seenText = Object.create(null);
        var seenImg = Object.create(null);
        var totalChars = 0;

        function pushBlock(type, text, src) {
            if (blocks.length >= 260) return;
            if (type === 'img') {
                if (!src || seenImg[src]) return;
                seenImg[src] = 1;
                blocks.push({ type: 'img', text: cleanText(text), src: src });
                return;
            }
            var t = cleanText(text);
            if (!t) return;
            if (type === 'p' && t.length < 4) return;
            if (t === title && blocks.length === 0) return;
            var sig = type + ':' + t.slice(0, 120);
            if (seenText[sig]) return;
            seenText[sig] = 1;
            totalChars += t.length;
            blocks.push({ type: type, text: t, src: '' });
        }

        function walk(node) {
            if (!node || blocks.length >= 260) return;
            if (node.nodeType === 1) {
                if (!isVisible(node) || isNoisy(node)) return;
                var tag = node.tagName;
                if (tag === 'IMG') {
                    var src = resolveImgSrc(node);
                    if (src) pushBlock('img', node.getAttribute('alt') || '', src);
                    return;
                }
                if (tag === 'H1' || tag === 'H2' || tag === 'H3' || tag === 'H4') {
                    pushBlock('h2', node.innerText || node.textContent, '');
                    return;
                }
                if (tag === 'PRE') {
                    var rawCode = String(node.innerText || node.textContent || '').trim();
                    if (rawCode.length > 0 && rawCode.length <= 4000) {
                        totalChars += rawCode.length;
                        blocks.push({ type: 'code', text: rawCode, src: '' });
                    }
                    return;
                }
                if (tag === 'BLOCKQUOTE') {
                    pushBlock('quote', node.innerText || node.textContent, '');
                    return;
                }
                if (tag === 'P' || tag === 'LI') {
                    var pImgs = node.querySelectorAll ? node.querySelectorAll('img') : [];
                    var txt = node.innerText || node.textContent;
                    if (cleanText(txt).length > 0) {
                        pushBlock('p', tag === 'LI' ? ('• ' + cleanText(txt)) : txt, '');
                    }
                    for (var i = 0; i < pImgs.length; i++) {
                        var s = resolveImgSrc(pImgs[i]);
                        if (s) pushBlock('img', pImgs[i].getAttribute('alt') || '', s);
                    }
                    return;
                }
                var children = node.children || [];
                if (children.length === 0) {
                    var leaf = cleanText(node.innerText || node.textContent);
                    if (leaf.length >= 25) pushBlock('p', leaf, '');
                    return;
                }
                for (var c = 0; c < children.length; c++) {
                    walk(children[c]);
                }
            }
        }

        walk(root);

        if (totalChars < 100 || blocks.length === 0) {
            return { ok: false, reason: '当前页面正文内容较少，暂不适合阅读模式' };
        }
        return {
            ok: true,
            title: title,
            byline: byline,
            siteName: siteName,
            blocks: blocks
        };
    }

    try {
        return JSON.stringify(extract());
    } catch (e) {
        return JSON.stringify({ ok: false, reason: '正文解析失败' });
    }
})();
