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
        var preferred = document.querySelectorAll('article, main, [role="main"], .article-content, .post-content, .entry-content, #js_content, #article_content, #content, #chaptercontent, #BookText, #nr, #nr1, .read-content, .content_read, .txtnav, .showtxt');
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

    function extractNavLinks() {
        var curHref = '';
        try {
            curHref = String(window.location.href || '').split('#')[0];
        } catch (_) {}
        var prevUrl = '';
        var prevLabel = '';
        var nextUrl = '';
        var nextLabel = '';
        var tocUrl = '';
        var tocLabel = '';

        var PREV_TEXT_RE = /^(?:上一章|上一节|上一回|上一页|上页|前一章|上一篇|<<?\s*上一|prev(?:ious)?(?:\s+(?:chapter|page))?)$/i;
        var NEXT_TEXT_RE = /^(?:下一章|下一节|下一回|下一页|下页|后一章|下一篇|继续阅读|next(?:\s+(?:chapter|page))?\s*>>?)$/i;
        var TOC_TEXT_RE = /^(?:目录|章节目录|全部章节|章节列表|返回目录|返回书页|返回目录页|书页|contents|chapters)$/i;
        var PREV_HINT_RE = /\b(?:prev|previous|prev_page|prevchap|shangyiye|pb_prev|pt_prev)\b/i;
        var NEXT_HINT_RE = /\b(?:next|next_page|nextchap|xiayiye|pb_next|pt_next)\b/i;
        var TOC_HINT_RE = /\b(?:toc|mulu|catalog|chapter[-_]?list|index|pb_mulu|pt_mulu)\b/i;

        var links = document.querySelectorAll('a[href]');
        for (var i = 0; i < links.length; i++) {
            var a = links[i];
            if (!isVisible(a)) continue;
            var rawHref = String(a.getAttribute('href') || '').trim();
            if (!rawHref || rawHref.charAt(0) === '#' || /^javascript:/i.test(rawHref)) continue;
            var abs = '';
            try {
                abs = new URL(rawHref, window.location.href).toString();
            } catch (_) {
                continue;
            }
            if (!/^https?:\/\//i.test(abs)) continue;
            var absNoHash = abs.split('#')[0];
            if (curHref && absNoHash === curHref) continue;

            var txt = cleanText(a.innerText || a.textContent).replace(/[《》<>〈〉\[\]()]/g, '').trim();
            var rel = String(a.getAttribute('rel') || '').toLowerCase();
            var hint = (a.id || '') + ' ' + (typeof a.className === 'string' ? a.className : '');

            if (!prevUrl && (rel === 'prev' || PREV_TEXT_RE.test(txt) || (PREV_HINT_RE.test(hint) && txt.length <= 16))) {
                prevUrl = abs;
                prevLabel = txt || '上一章';
                continue;
            }
            if (!nextUrl && (rel === 'next' || NEXT_TEXT_RE.test(txt) || (NEXT_HINT_RE.test(hint) && txt.length <= 16))) {
                nextUrl = abs;
                nextLabel = txt || '下一章';
                continue;
            }
            if (!tocUrl && (TOC_TEXT_RE.test(txt) || (TOC_HINT_RE.test(hint) && /目录|章|index|toc|list|书/i.test(txt)))) {
                tocUrl = abs;
                tocLabel = txt || '目录';
            }
        }
        return {
            prevUrl: prevUrl,
            prevLabel: prevLabel,
            nextUrl: nextUrl,
            nextLabel: nextLabel,
            tocUrl: tocUrl,
            tocLabel: tocLabel
        };
    }

    var BLOCK_CONTAINER_TAGS = {
        P: 1, DIV: 1, SECTION: 1, ARTICLE: 1, UL: 1, OL: 1, PRE: 1, BLOCKQUOTE: 1,
        H1: 1, H2: 1, H3: 1, H4: 1, TABLE: 1
    };

    function hasBlockChildElement(el) {
        var ch = el.children || [];
        for (var i = 0; i < ch.length; i++) {
            if (BLOCK_CONTAINER_TAGS[ch[i].tagName]) return true;
        }
        return false;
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
        var nav = extractNavLinks();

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
                if (tag === 'DIV' || tag === 'SECTION' || tag === 'ARTICLE' || tag === 'MAIN') {
                    if (!hasBlockChildElement(node)) {
                        var rawBrText = String(node.innerText || node.textContent || '');
                        if (rawBrText.trim().length > 0) {
                            var splitStartLen = blocks.length;
                            var rawLines = rawBrText.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split(/\n+/);
                            for (var r = 0; r < rawLines.length; r++) {
                                var seg = cleanText(rawLines[r]);
                                if (seg.length >= 4) pushBlock('p', seg, '');
                            }
                            if (blocks.length > splitStartLen) {
                                var inlineImgs = node.querySelectorAll ? node.querySelectorAll('img') : [];
                                for (var ii = 0; ii < inlineImgs.length; ii++) {
                                    var isrc = resolveImgSrc(inlineImgs[ii]);
                                    if (isrc) pushBlock('img', inlineImgs[ii].getAttribute('alt') || '', isrc);
                                }
                                return;
                            }
                        }
                    }
                }
                var children = node.children || [];
                if (children.length === 0) {
                    var leaf = cleanText(node.innerText || node.textContent);
                    if (leaf.length >= 25) pushBlock('p', leaf, '');
                    return;
                }
                var walkCursor = 0;
                var childNodes = node.childNodes || [];
                var directBuf = '';
                function flushDirectBuf() {
                    if (!directBuf.trim()) {
                        directBuf = '';
                        return;
                    }
                    var pieces = directBuf.replace(/\r\n/g, '\n').replace(/\r/g, '\n').split(/\n+/);
                    for (var pi = 0; pi < pieces.length; pi++) {
                        var line = cleanText(pieces[pi]);
                        if (line.length >= 12) pushBlock('p', line, '');
                    }
                    directBuf = '';
                }
                for (walkCursor = 0; walkCursor < childNodes.length; walkCursor++) {
                    var cn = childNodes[walkCursor];
                    if (cn.nodeType === 3) {
                        directBuf += cn.nodeValue || '';
                    } else if (cn.nodeType === 1) {
                        if (cn.tagName === 'BR') {
                            directBuf += '\n';
                        } else {
                            flushDirectBuf();
                            walk(cn);
                        }
                    }
                }
                flushDirectBuf();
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
            prevUrl: nav.prevUrl,
            prevLabel: nav.prevLabel,
            nextUrl: nav.nextUrl,
            nextLabel: nav.nextLabel,
            tocUrl: nav.tocUrl,
            tocLabel: nav.tocLabel,
            isNovel: Boolean(nav.nextUrl || nav.prevUrl || nav.tocUrl),
            blocks: blocks
        };
    }

    try {
        return JSON.stringify(extract());
    } catch (e) {
        return JSON.stringify({ ok: false, reason: '正文解析失败' });
    }
})();
