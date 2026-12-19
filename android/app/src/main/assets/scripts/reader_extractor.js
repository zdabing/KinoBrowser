(function () {
    'use strict';
    var NEGATIVE_RE = /comment|comment-list|reply|sidebar|widget|banner|advert|ad-|ads-|promo|sponsor|share|social|related|recommend|footer|header|nav|menu|breadcrumb|popup|modal|cookie|login|signup/i;
    var POSITIVE_RE = /article|content|entry|post|story|main|body|text|detail|chapter|blog|markdown|prose|rich_media_content/i;
    var SKIP_TAGS = {
        SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, SVG: 1, CANVAS: 1, NAV: 1,
        ASIDE: 1, FOOTER: 1, HEADER: 1, FORM: 1, BUTTON: 1, INPUT: 1,
        SELECT: 1, TEXTAREA: 1, IFRAME: 1, DIALOG: 1
    };
    var BLOCK_CONTAINER_TAGS = {
        P: 1, DIV: 1, SECTION: 1, ARTICLE: 1, UL: 1, OL: 1, PRE: 1, BLOCKQUOTE: 1,
        H1: 1, H2: 1, H3: 1, H4: 1, TABLE: 1
    };

    function cleanText(s) {
        return String(s || '').replace(/\u00a0/g, ' ').replace(/[ \t\r\n]+/g, ' ').trim();
    }

    function isVisible(el, isDetached) {
        if (!el || el.nodeType !== 1) return false;
        if (SKIP_TAGS[el.tagName]) return false;
        if (el.hasAttribute && el.hasAttribute('hidden')) return false;
        if (isDetached) {
            var stInline = el.style;
            if (stInline && (stInline.display === 'none' || stInline.visibility === 'hidden' || stInline.opacity === '0')) {
                return false;
            }
            return true;
        }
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

    function buildRemovedChecker(doc, removeSelectors) {
        var list = Array.isArray(removeSelectors) ? removeSelectors : [];
        if (list.length === 0) {
            return function () { return false; };
        }
        var useWeakSet = typeof WeakSet === 'function';
        var set = useWeakSet ? new WeakSet() : [];
        var hasAny = false;
        for (var i = 0; i < list.length; i++) {
            var sel = String(list[i] || '').trim();
            if (!sel) continue;
            try {
                var nodes = doc.querySelectorAll(sel);
                for (var j = 0; j < nodes.length; j++) {
                    hasAny = true;
                    if (useWeakSet) set.add(nodes[j]);
                    else set.push(nodes[j]);
                }
            } catch (_) {}
        }
        if (!hasAny) {
            return function () { return false; };
        }
        return function (el) {
            if (!el || el.nodeType !== 1) return false;
            return useWeakSet ? set.has(el) : (set.indexOf(el) !== -1);
        };
    }

    function extractNodeText(node, isDetached, isRemovedFn, preserveNewlines) {
        if (!node) return '';
        var buf = '';
        function rec(n) {
            if (!n) return;
            if (n.nodeType === 3) {
                buf += n.nodeValue || '';
                return;
            }
            if (n.nodeType !== 1) return;
            if (isRemovedFn(n)) return;
            var tag = n.tagName;
            if (tag === 'BR') {
                buf += '\n';
                return;
            }
            if (!isVisible(n, isDetached)) return;
            var isBlock = Boolean(preserveNewlines && BLOCK_CONTAINER_TAGS[tag]);
            if (isBlock && buf.length > 0 && buf.charAt(buf.length - 1) !== '\n') {
                buf += '\n';
            }
            var ch = n.childNodes || [];
            for (var i = 0; i < ch.length; i++) {
                rec(ch[i]);
            }
            if (isBlock && buf.length > 0 && buf.charAt(buf.length - 1) !== '\n') {
                buf += '\n';
            }
        }
        rec(node);
        return buf;
    }

    function scoreElement(el, isDetached, isRemovedFn) {
        if (!el || !isVisible(el, isDetached) || isRemovedFn(el) || isNoisy(el)) return -1;
        var ps = el.querySelectorAll ? el.querySelectorAll('p, pre, blockquote') : [];
        var textLen = 0;
        var pCount = 0;
        for (var i = 0; i < ps.length; i++) {
            if (isRemovedFn(ps[i])) continue;
            var t = cleanText(extractNodeText(ps[i], isDetached, isRemovedFn, false));
            if (t.length >= 20) {
                textLen += t.length;
                pCount++;
            }
        }
        if (textLen < 80) {
            var ownText = cleanText(extractNodeText(el, isDetached, isRemovedFn, false));
            textLen = ownText.length;
        }
        if (textLen < 120) return -1;
        var links = el.querySelectorAll ? el.querySelectorAll('a') : [];
        var linkTextLen = 0;
        for (var j = 0; j < links.length; j++) {
            if (isRemovedFn(links[j])) continue;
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

    function findBestRoot(doc, isDetached, isRemovedFn) {
        var candidates = [];
        var preferred = doc.querySelectorAll('article, main, [role="main"], .article-content, .post-content, .entry-content, #js_content, #article_content, #content, #chaptercontent, #BookText, #nr, #nr1, .read-content, .content_read, .txtnav, .showtxt');
        for (var i = 0; i < preferred.length; i++) candidates.push(preferred[i]);
        var fallbacks = doc.querySelectorAll('section, div');
        var limit = Math.min(fallbacks.length, 320);
        for (var j = 0; j < limit; j++) candidates.push(fallbacks[j]);

        var best = null;
        var bestScore = 0;
        for (var k = 0; k < candidates.length; k++) {
            var s = scoreElement(candidates[k], isDetached, isRemovedFn);
            if (s > bestScore) {
                bestScore = s;
                best = candidates[k];
            }
        }
        return best || doc.body;
    }

    function resolveImgSrc(img, pageUrl) {
        if (!img || !img.getAttribute) return '';
        var cand = img.currentSrc ||
            img.getAttribute('data-src') ||
            img.getAttribute('data-original') ||
            img.getAttribute('data-lazy-src') ||
            img.getAttribute('src') || '';
        cand = String(cand).trim();
        if (!cand || cand.indexOf('data:') === 0) return '';
        try {
            var abs = new URL(cand, pageUrl).toString();
            if (!/^https?:\/\//i.test(abs)) return '';
            var nw = img.naturalWidth || parseInt(img.getAttribute('width') || '0', 10) || (img.clientWidth || 0);
            var nh = img.naturalHeight || parseInt(img.getAttribute('height') || '0', 10) || (img.clientHeight || 0);
            if ((nw > 0 && nw < 90) || (nh > 0 && nh < 60)) return '';
            return abs;
        } catch (_) {
            return '';
        }
    }

    function extractTitle(doc, siteRule, isDetached, isRemovedFn) {
        if (siteRule && siteRule.titleSelector) {
            try {
                var ruleEl = doc.querySelector(siteRule.titleSelector);
                if (ruleEl) {
                    var ruleTxt = cleanText(extractNodeText(ruleEl, isDetached, isRemovedFn, false) || ruleEl.textContent);
                    if (ruleTxt.length >= 1) return ruleTxt;
                }
            } catch (_) {}
        }
        var og = doc.querySelector('meta[property="og:title"]');
        var h1 = doc.querySelector('article h1, main h1, h1');
        var h1Text = h1 ? cleanText(extractNodeText(h1, isDetached, isRemovedFn, false) || h1.textContent) : '';
        var ogText = og ? cleanText(og.getAttribute('content')) : '';
        var docTitle = cleanText(doc.title);
        if (h1Text.length >= 4 && h1Text.length <= 120) return h1Text;
        if (ogText.length >= 4) return ogText;
        return docTitle;
    }

    function extractByline(doc, isDetached, isRemovedFn) {
        var m = doc.querySelector('meta[name="author"], meta[property="article:published_time"]');
        var el = doc.querySelector('[rel="author"], .author, .byline, .post-meta, .article-meta');
        var txt = el ? cleanText(extractNodeText(el, isDetached, isRemovedFn, false) || el.textContent) : '';
        if (txt.length >= 2 && txt.length <= 80) return txt;
        return m ? cleanText(m.getAttribute('content')).slice(0, 60) : '';
    }

    function resolveRuleLink(doc, selector, baseUrl, curHref, fallbackLabel) {
        if (!selector) return null;
        try {
            var el = doc.querySelector(selector);
            if (!el) return null;
            var anchor = null;
            if (el.tagName === 'A' && el.getAttribute && el.getAttribute('href')) {
                anchor = el;
            } else if (el.querySelector) {
                anchor = el.querySelector('a[href]');
            }
            if (!anchor && el.closest) {
                anchor = el.closest('a[href]');
            }
            if (!anchor) return null;
            var rawHref = String(anchor.getAttribute('href') || '').trim();
            if (!rawHref || rawHref.charAt(0) === '#' || /^javascript:/i.test(rawHref)) return null;
            var abs = new URL(rawHref, baseUrl).toString();
            if (!/^https?:\/\//i.test(abs)) return null;
            if (curHref && abs.split('#')[0] === curHref) return null;
            var txt = cleanText(anchor.textContent).replace(/[《》<>〈〉\[\]()]/g, '').trim();
            return { url: abs, label: txt || fallbackLabel };
        } catch (_) {
            return null;
        }
    }

    function extractNavLinks(doc, pageUrl, siteRule, isDetached) {
        var curHref = '';
        try {
            curHref = String(pageUrl || '').split('#')[0];
        } catch (_) {}
        var prevUrl = '';
        var prevLabel = '';
        var nextUrl = '';
        var nextLabel = '';
        var tocUrl = '';
        var tocLabel = '';

        if (siteRule) {
            var rPrev = resolveRuleLink(doc, siteRule.prevSelector, pageUrl, curHref, '上一章');
            if (rPrev) { prevUrl = rPrev.url; prevLabel = rPrev.label; }
            var rNext = resolveRuleLink(doc, siteRule.nextSelector, pageUrl, curHref, '下一章');
            if (rNext) { nextUrl = rNext.url; nextLabel = rNext.label; }
            var rToc = resolveRuleLink(doc, siteRule.tocSelector, pageUrl, curHref, '目录');
            if (rToc) { tocUrl = rToc.url; tocLabel = rToc.label; }
        }

        if (prevUrl && nextUrl && tocUrl) {
            return {
                prevUrl: prevUrl, prevLabel: prevLabel,
                nextUrl: nextUrl, nextLabel: nextLabel,
                tocUrl: tocUrl, tocLabel: tocLabel
            };
        }

        var PREV_TEXT_RE = /^(?:上一章|上一节|上一回|上一页|上页|前一章|上一篇|<<?\s*上一|prev(?:ious)?(?:\s+(?:chapter|page))?)$/i;
        var NEXT_TEXT_RE = /^(?:下一章|下一节|下一回|下一页|下页|后一章|下一篇|继续阅读|next(?:\s+(?:chapter|page))?\s*>>?)$/i;
        var TOC_TEXT_RE = /^(?:目录|章节目录|全部章节|章节列表|返回目录|返回书页|返回目录页|书页|contents|chapters)$/i;
        var PREV_HINT_RE = /\b(?:prev|previous|prev_page|prevchap|shangyiye|pb_prev|pt_prev)\b/i;
        var NEXT_HINT_RE = /\b(?:next|next_page|nextchap|xiayiye|pb_next|pt_next)\b/i;
        var TOC_HINT_RE = /\b(?:toc|mulu|catalog|chapter[-_]?list|index|pb_mulu|pt_mulu)\b/i;

        var links = doc.querySelectorAll('a[href]');
        for (var i = 0; i < links.length; i++) {
            var a = links[i];
            if (!isVisible(a, isDetached)) continue;
            var rawHref = String(a.getAttribute('href') || '').trim();
            if (!rawHref || rawHref.charAt(0) === '#' || /^javascript:/i.test(rawHref)) continue;
            var abs = '';
            try {
                abs = new URL(rawHref, pageUrl).toString();
            } catch (_) {
                continue;
            }
            if (!/^https?:\/\//i.test(abs)) continue;
            var absNoHash = abs.split('#')[0];
            if (curHref && absNoHash === curHref) continue;

            var txt = cleanText(a.textContent).replace(/[《》<>〈〉\[\]()]/g, '').trim();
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

    function hasBlockChildElement(el) {
        var ch = el.children || [];
        for (var i = 0; i < ch.length; i++) {
            if (BLOCK_CONTAINER_TAGS[ch[i].tagName]) return true;
        }
        return false;
    }

    return function extractFromDocument(doc, pageUrl, siteRule, isDetached) {
        try {
            if (!doc) {
                return JSON.stringify({ ok: false, reason: '当前页面无可提取的正文内容' });
            }
            var safeUrl = String(pageUrl || (typeof window !== 'undefined' && window.location ? window.location.href : ''));
            var detached = Boolean(isDetached);
            var rule = (siteRule && typeof siteRule === 'object') ? siteRule : null;
            var isRemovedFn = buildRemovedChecker(doc, rule ? rule.removeSelectors : null);

            var roots = [];
            var ruleApplied = false;
            if (rule && rule.contentSelector) {
                try {
                    var matched = doc.querySelectorAll(rule.contentSelector);
                    if (matched && matched.length > 0) {
                        for (var mi = 0; mi < matched.length; mi++) {
                            if (!isRemovedFn(matched[mi])) roots.push(matched[mi]);
                        }
                        if (roots.length > 0) ruleApplied = true;
                    }
                } catch (_) {}
            }
            if (roots.length === 0) {
                var bestRoot = findBestRoot(doc, detached, isRemovedFn);
                if (bestRoot) roots.push(bestRoot);
            }
            if (roots.length === 0) {
                return JSON.stringify({ ok: false, reason: '当前页面无可提取的正文内容' });
            }

            var title = extractTitle(doc, rule, detached, isRemovedFn);
            var byline = extractByline(doc, detached, isRemovedFn);
            var siteMeta = doc.querySelector('meta[property="og:site_name"]');
            var parsedHost = '';
            try { parsedHost = new URL(safeUrl).hostname || ''; } catch (_) {}
            var siteName = (siteMeta && cleanText(siteMeta.getAttribute('content'))) || parsedHost.replace(/^www\./, '');
            var nav = extractNavLinks(doc, safeUrl, rule, detached);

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
                if (node.nodeType !== 1) return;
                if (isRemovedFn(node)) return;
                if (!isVisible(node, detached)) return;
                if (!ruleApplied && isNoisy(node)) return;

                var tag = node.tagName;
                if (tag === 'IMG') {
                    var src = resolveImgSrc(node, safeUrl);
                    if (src) pushBlock('img', node.getAttribute('alt') || '', src);
                    return;
                }
                if (tag === 'H1' || tag === 'H2' || tag === 'H3' || tag === 'H4') {
                    pushBlock('h2', extractNodeText(node, detached, isRemovedFn, false), '');
                    return;
                }
                if (tag === 'PRE') {
                    var rawCode = extractNodeText(node, detached, isRemovedFn, true).trim();
                    if (rawCode.length > 0 && rawCode.length <= 4000) {
                        totalChars += rawCode.length;
                        blocks.push({ type: 'code', text: rawCode, src: '' });
                    }
                    return;
                }
                if (tag === 'BLOCKQUOTE') {
                    pushBlock('quote', extractNodeText(node, detached, isRemovedFn, false), '');
                    return;
                }
                if (tag === 'P' || tag === 'LI') {
                    var pImgs = node.querySelectorAll ? node.querySelectorAll('img') : [];
                    var txt = extractNodeText(node, detached, isRemovedFn, false);
                    if (cleanText(txt).length > 0) {
                        pushBlock('p', tag === 'LI' ? ('• ' + cleanText(txt)) : txt, '');
                    }
                    for (var i = 0; i < pImgs.length; i++) {
                        if (isRemovedFn(pImgs[i])) continue;
                        var s = resolveImgSrc(pImgs[i], safeUrl);
                        if (s) pushBlock('img', pImgs[i].getAttribute('alt') || '', s);
                    }
                    return;
                }
                if (tag === 'DIV' || tag === 'SECTION' || tag === 'ARTICLE' || tag === 'MAIN') {
                    if (!hasBlockChildElement(node)) {
                        var rawBrText = extractNodeText(node, detached, isRemovedFn, true);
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
                                    if (isRemovedFn(inlineImgs[ii])) continue;
                                    var isrc = resolveImgSrc(inlineImgs[ii], safeUrl);
                                    if (isrc) pushBlock('img', inlineImgs[ii].getAttribute('alt') || '', isrc);
                                }
                                return;
                            }
                        }
                    }
                }
                var children = node.children || [];
                if (children.length === 0) {
                    var leaf = cleanText(extractNodeText(node, detached, isRemovedFn, false));
                    if (leaf.length >= 25) pushBlock('p', leaf, '');
                    return;
                }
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
                for (var wc = 0; wc < childNodes.length; wc++) {
                    var cn = childNodes[wc];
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

            for (var ri = 0; ri < roots.length; ri++) {
                walk(roots[ri]);
            }

            if (totalChars < 100 || blocks.length === 0) {
                return JSON.stringify({ ok: false, reason: '当前页面正文内容较少，暂不适合阅读模式' });
            }
            return JSON.stringify({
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
                ruleApplied: Boolean(ruleApplied),
                matchedRuleName: (ruleApplied && rule && rule.name) ? String(rule.name) : '',
                blocks: blocks
            });
        } catch (e) {
            return JSON.stringify({ ok: false, reason: '正文解析失败' });
        }
    };
})()
