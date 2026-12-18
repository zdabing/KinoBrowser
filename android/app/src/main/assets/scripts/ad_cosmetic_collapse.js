(function () {
    'use strict';
    if (window.__zbrowserAdCollapseInstalled) return;
    window.__zbrowserAdCollapseInstalled = true;

    const defaultCfg = {
        adBlockEnabled: true,
        popupBlockerEnabled: true,
        adExemptHosts: [],
        popupExemptHosts: []
    };

    let activeCfg = Object.assign({}, defaultCfg, window.__zbrowserPrivacyConfig || {});
    const __adShieldUpdateToken = typeof window.__zbrowserAdShieldToken === 'string' ? window.__zbrowserAdShieldToken : '';
    try { delete window.__zbrowserAdShieldToken; } catch (_) {}
    const collapsedElements = new Set();
    // URLs (and origin+pathname fallbacks) the native network filter refused. The element that
    // requested them would otherwise keep its reserved box and leave a blank gap in the page.
    const blockedResourceUrls = new Set();
    const blockedResourcePaths = new Set();
    const BLOCKED_RESOURCE_LIMIT = 300;
    let scanScheduled = false;
    let pendingFullScan = false;
    const pendingRoots = new Set();

    // Dynamic generic cosmetic class/id querying against Rust adblock-rust engine.
    const sentClasses = new Set();
    const sentIds = new Set();
    const appliedGenericSelectors = new Set();
    const pendingQueryClasses = new Set();
    const pendingQueryIds = new Set();
    let cosmeticQueryTimer = null;

    const STYLE_ID = '__zb_cosmetic_ad_css';
    const SITE_STYLE_ID = '__zb_cosmetic_adblock';
    const GENERIC_STYLE_ID = '__zb_cosmetic_generic';
    const COLLAPSE_RULE_BODY =
        'display:none!important;visibility:hidden!important;opacity:0!important;pointer-events:none!important;' +
        'width:0!important;min-width:0!important;height:0!important;min-height:0!important;max-height:0!important;' +
        'flex:0 0 0!important;aspect-ratio:auto!important;' +
        'margin:0!important;padding:0!important;border:0!important;overflow:hidden!important;';

    const BASELINE_AD_SELECTORS = [
        'ins.adsbygoogle',
        '.adsbygoogle',
        '[id^="div-gpt-ad"]',
        '[id^="google_ads_iframe"]',
        '[id^="google_ads_frame"]',
        'amp-ad',
        'amp-embed',
        'amp-sticky-ad',
        '[id^="taboola-"]',
        '.trc_related_container',
        '.OUTBRAIN',
        '[data-widget-id^="outbrain"]',
        '[id^="rc-widget-"]',
        '[id^="BAIDU_SSP__wrapper"]',
        '.ad-slot:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad_slot:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad-unit:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad_unit:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad-banner:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad_banner:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.banner-ad:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.banner_ad:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad-placeholder:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.ad_placeholder:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.advertisement-box:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        '.sponsored-ad:not(.adsbox):not(.afs_ads):not(.pub_300x250):not(.text-ad)',
        'iframe[src*="doubleclick.net"]',
        'iframe[src*="googlesyndication.com"]',
        'iframe[src*="googleadservices.com"]',
        'iframe[src*="adnxs.com"]',
        'iframe[src*="rubiconproject.com"]',
        'iframe[src*="pubmatic.com"]',
        'iframe[src*="criteo."]',
        'iframe[src*="exoclick.com"]',
        'iframe[src*="exosrv.com"]',
        'iframe[src*="exdynsrv.com"]',
        'iframe[src*="magsrv.com"]',
        'iframe[src*="realsrv.com"]',
        'iframe[src*="tsyndicate.com"]',
        'iframe[src*="juicyads.com"]',
        'iframe[src*="jads.co"]',
        'iframe[src*="trafficjunky.net"]',
        'iframe[src*="trafficstars.com"]',
        'iframe[src*="adspyglass.com"]',
        'iframe[src*="adsterra.com"]',
        'iframe[src*="popads.net"]',
        'iframe[src*="propellerads.com"]',
        'iframe[src*="clickadu.com"]',
        'iframe[src*="hilltopads.net"]',
        'iframe[src*="a-ads.com"]',
        'iframe[src*="xlirdr.com"]',
        'iframe[src*="bngpt.com"]',
        'iframe[src*="strpst.com"]',
        'iframe[src*="stripcash"]',
        'iframe[src*="bannerIframe"]',
        'iframe[src*="WidgetV4"]',
        'iframe[src*="smartpop"]',
        'iframe[src*="spotid="]',
        'iframe[src*="pos.baidu.com"]',
        'iframe[src*="cpro.baidu.com"]',
        '.__zb_ad_collapsed'
    ];
    const BASELINE_QUERY_SELECTOR = BASELINE_AD_SELECTORS.slice(0, -1).join(',');

    const EXPLICIT_PLACEHOLDER_SELECTOR =
        '[data-ad-slot],[data-ad-client],[data-ad-unit],[data-google-query-id],[data-ad-status="unfilled"],' +
        '[aria-label="Advertisement"],[aria-label="广告"],' +
        '[class*="ad-"],[class*="ad_"],[id*="ad-"],[id*="ad_"],[class*="gg-"],[class*="gg_"]';

    const KNOWN_AD_URL_RE = /(?:doubleclick\.net|googlesyndication\.com|googleadservices\.com|adservice\.google\.com|adnxs\.com|rubiconproject\.com|pubmatic\.com|openx\.net|criteo\.(?:com|net)|taboola\.com|outbrain\.com|mgid\.com|revcontent\.com|exoclick\.com|exosrv\.com|exdynsrv\.com|magsrv\.com|realsrv\.com|tsyndicate\.com|juicyads\.com|jads\.co|trafficjunky\.net|trafficstars\.com|adspyglass\.com|adsterra\.com|popads\.net|popcash\.net|propellerads\.com|clickadu\.com|hilltopads\.net|a-ads\.com|xlirdr\.com|bngpt\.com|strpst\.com|stripchat\.com|pos\.baidu\.com|cpro\.baidu\.com|union\.baidu\.com|eclick\.baidu\.com|alimama\.com|smartpop|banneriframe|widgetv4|stripcash|campaignid=|campaigntype=|zoneid=|idzone=|adzone=|spotid=|dovr=)/i;
    const AD_FRAME_ATTR_RE = /(?:^|[\s_-])(?:google_ads|div-gpt-ad|adsbygoogle|adframe|ad_frame|ad-frame|banner_ad|ad_banner)(?:$|[\s_-])/i;
    const PROTECTED_EMBED_RE = /(?:turnstile|recaptcha|hcaptcha|challenges\.cloudflare|player|video|embed|youtube|vimeo|bilibili|dplayer|artplayer|jwplayer|oauth|login|signin|auth)/i;
    const AD_LABEL_RE = /^(?:广告|赞助|推广|广告位|ad|ads|advertisement|sponsored|promoted)$/i;
    const PROTECTED_WRAPPER_IDS = new Set(['app', 'root', 'main', 'content', '__next', '__nuxt', 'page', 'wrapper', 'container']);
    const PROTECTED_WRAPPER_TAGS = new Set(['HTML', 'BODY', 'MAIN', 'ARTICLE', 'NAV', 'HEADER', 'FOOTER', 'ASIDE', 'FORM', 'TABLE', 'UL', 'OL']);
    const PROTECTED_CONTAINER_ATTR_RE = /(?:^|[\s_-])(?:app|root|main|content|list|feed|grid|row|col|column|section|article|post|player|video|comment|comments|header|footer|nav|sidebar|modal|dialog|drawer|swiper|carousel|tabs|panel)(?:$|[\s_-])/i;
    const EXPLICIT_AD_WRAPPER_RE = /(?:^|[\s_-])(?:ad|ads|adv|advert|advertisement|advertising|dfp|adsbygoogle|div-gpt-ad|gpt-ad|adslot|ad-slot|ad_slot|adunit|ad-unit|ad_unit|adbox|adbanner|ad-banner|ad_banner|banner-ad|banner_ad|ad-wrap|ad_wrap|ad-wrapper|ad_wrapper|ad-container|ad_container|ad-holder|ad_holder|ad-block|ad_block|ad-area|ad_area|ad-space|ad_space|ad-frame|ad_frame|ad-row|ad_row|ad-section|ad_section|ad-mid|ad_mid|ad-middle|ad_middle|ad-infeed|ad_infeed|ad-card|ad_card|ad-item|ad_item|sponsor|sponsored|promoted|taboola|outbrain|guanggao|tuiguang|gg-box|gg_box|gg-wrap|gg_wrap|gg-banner|gg_banner|cpro|baiduss)(?:$|[\s_-])/i;
    const BAIT_CLASS_OR_ID_RE = /(?:^|[\s_-])(?:adsbox|pub_300x250|pub_300x250m|pub_728x90|text-ad|textAd|text_ad|text_ads|text-ads|text-ad-links|ad-bait|ad_bait|afs_ads|ad-detector|ad_detector|adblock-bait)(?:$|[\s_-])/i;
    const BAIT_SELECTOR_RE = /^(?:[.#](?:adsbox|pub_300x250|pub_300x250m|pub_728x90|text-ad|textAd|text_ad|text_ads|text-ads|afs_ads|ad-bait|ad_bait))$/i;
    const BLOCKED_MEDIA_TAGS = 'video, audio, canvas, svg, picture, article, main, nav, form, input, textarea, select, button, h1, h2, p';

    function emitHost(type, data) {
        try {
            if (window.__zbHostBridge && typeof window.__zbHostBridge.postMessage === 'function') {
                window.__zbHostBridge.postMessage(JSON.stringify({ type: type, data: data }));
                return true;
            }
            if (type === 'popupBlocked' && window.ZBrowserBridge && typeof window.ZBrowserBridge.onPopupBlocked === 'function') {
                window.ZBrowserBridge.onPopupBlocked(String((data && data.url) || ''));
                return true;
            }
            if (type === 'adBlocked' && window.ZBrowserBridge && typeof window.ZBrowserBridge.onAdBlocked === 'function') {
                window.ZBrowserBridge.onAdBlocked(String((data && data.url) || ''));
                return true;
            }
            if (type === 'cosmeticQuery' && window.ZBrowserBridge && typeof window.ZBrowserBridge.onCosmeticQuery === 'function') {
                window.ZBrowserBridge.onCosmeticQuery(JSON.stringify(data || {}));
                return true;
            }
        } catch (_) {}
        return false;
    }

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
        return Boolean(activeCfg.adBlockEnabled) && !isHostExempt(activeCfg.adExemptHosts);
    }

    function isSameSiteUrl(rawUrl) {
        if (!rawUrl || rawUrl === 'about:blank' || rawUrl.indexOf('data:') === 0 || rawUrl.indexOf('javascript:') === 0) {
            return false;
        }
        try {
            const target = new URL(rawUrl, window.location.href).hostname.toLowerCase();
            const cur = (window.location.hostname || '').toLowerCase();
            return Boolean(target && cur && (target === cur || target.endsWith('.' + cur) || cur.endsWith('.' + target)));
        } catch (_) {
            return false;
        }
    }

    function isDetectorBaitElement(el) {
        if (!el || el.nodeType !== 1) return false;
        try {
            const attr = (el.id || '') + ' ' + (typeof el.className === 'string' ? el.className : '');
            if (!BAIT_CLASS_OR_ID_RE.test(attr)) return false;
            if (el.querySelector && el.querySelector('iframe, img[src], video, ins.adsbygoogle')) return false;
            const txt = (el.textContent || '').trim();
            return txt.length <= 12;
        } catch (_) {
            return false;
        }
    }

    function markCollapsed(el) {
        if (!el || !el.classList || el.classList.contains('__zb_fs_frame') || el.classList.contains('__zb_fs_active')) {
            return false;
        }
        if (isDetectorBaitElement(el)) {
            return false;
        }
        el.classList.add('__zb_ad_collapsed');
        collapsedElements.add(el);
        return true;
    }

    function clearCollapsedState() {
        const baselineEl = document.getElementById(STYLE_ID);
        if (baselineEl) baselineEl.remove();
        const siteEl = document.getElementById(SITE_STYLE_ID);
        if (siteEl) siteEl.remove();
        const genericEl = document.getElementById(GENERIC_STYLE_ID);
        if (genericEl) genericEl.remove();
        appliedGenericSelectors.clear();
        sentClasses.clear();
        sentIds.clear();
        pendingQueryClasses.clear();
        pendingQueryIds.clear();
        collapsedElements.forEach(function (el) {
            try { el.classList.remove('__zb_ad_collapsed'); } catch (_) {}
        });
        collapsedElements.clear();
        try {
            document.querySelectorAll('.__zb_ad_collapsed').forEach(function (el) {
                el.classList.remove('__zb_ad_collapsed');
            });
        } catch (_) {}
    }

    function applyCosmeticHiding() {
        const existing = document.getElementById(STYLE_ID);
        if (!isAdShieldActive()) {
            clearCollapsedState();
            return;
        }
        if (existing) return;
        const root = document.head || document.documentElement;
        if (!root) return;
        const style = document.createElement('style');
        style.id = STYLE_ID;
        style.textContent = BASELINE_AD_SELECTORS.map(function (sel) {
            return sel + ' {' + COLLAPSE_RULE_BODY + '}';
        }).join('\n');
        root.appendChild(style);
    }

    function isIgnorableChild(child, pendingCollapseSet) {
        if (!child || child.nodeType !== 1) return true;
        const tag = child.tagName;
        if (tag === 'SCRIPT' || tag === 'STYLE' || tag === 'NOSCRIPT' || tag === 'LINK' || tag === 'META') {
            return true;
        }
        if ((pendingCollapseSet && pendingCollapseSet.has(child)) ||
            (child.classList && child.classList.contains('__zb_ad_collapsed'))) {
            return true;
        }
        try {
            if (window.getComputedStyle(child).display === 'none') return true;
        } catch (_) {}
        if (!child.querySelector('img, iframe, video, canvas, svg')) {
            const txt = (child.textContent || '').trim();
            if (!txt || AD_LABEL_RE.test(txt)) return true;
        }
        return false;
    }

    function hasExplicitAdAttribute(el) {
        if (!el || !el.hasAttribute) return false;
        return el.hasAttribute('data-ad-slot') ||
            el.hasAttribute('data-ad-client') ||
            el.hasAttribute('data-ad-unit') ||
            el.hasAttribute('data-google-query-id') ||
            el.getAttribute('data-ad-status') === 'unfilled' ||
            el.getAttribute('aria-label') === 'Advertisement' ||
            el.getAttribute('aria-label') === '广告';
    }

    function isLiveVisibleAsset(asset, toCollapse) {
        if (!asset || toCollapse.has(asset) || (asset.classList && asset.classList.contains('__zb_ad_collapsed'))) {
            return false;
        }
        if (asset.tagName === 'IMG' && asset.complete && asset.naturalWidth === 0) {
            return false;
        }
        try {
            return window.getComputedStyle(asset).display !== 'none';
        } catch (_) {
            return true;
        }
    }

    function collectEmptyAdWrappers(adEl, toCollapse) {
        let wrapper = adEl ? adEl.parentElement : null;
        for (let depth = 0; depth < 5 && wrapper; depth++) {
            if (wrapper === document.body || wrapper === document.documentElement) break;
            if (PROTECTED_WRAPPER_TAGS.has(wrapper.tagName)) break;
            if (toCollapse.has(wrapper) || (wrapper.classList && wrapper.classList.contains('__zb_ad_collapsed'))) {
                wrapper = wrapper.parentElement;
                continue;
            }
            const idLower = (wrapper.id || '').toLowerCase();
            if (PROTECTED_WRAPPER_IDS.has(idLower)) break;
            if (wrapper.classList && wrapper.classList.contains('__zb_fs_ancestor')) break;

            const wrapperAttr = (wrapper.id || '') + ' ' + (typeof wrapper.className === 'string' ? wrapper.className : '');
            const isExplicitAd = hasExplicitAdAttribute(wrapper) || EXPLICIT_AD_WRAPPER_RE.test(wrapperAttr);
            if (PROTECTED_CONTAINER_ATTR_RE.test(wrapperAttr) && !isExplicitAd) {
                break;
            }

            let st;
            try { st = window.getComputedStyle(wrapper); } catch (_) { st = null; }
            if (st && (st.display === 'grid' || st.display === 'inline-grid') && !isExplicitAd) break;

            let rect;
            try { rect = wrapper.getBoundingClientRect(); } catch (_) { break; }
            const maxHeight = isExplicitAd ? 900 : 650;
            if (rect && rect.height > maxHeight) break;

            if (wrapper.querySelector(BLOCKED_MEDIA_TAGS)) break;

            const nonCollapsedAssets = wrapper.querySelectorAll('img:not(.__zb_ad_collapsed), iframe:not(.__zb_ad_collapsed)');
            let hasLiveAsset = false;
            for (let i = 0; i < nonCollapsedAssets.length; i++) {
                if (isLiveVisibleAsset(nonCollapsedAssets[i], toCollapse)) {
                    hasLiveAsset = true;
                    break;
                }
            }
            if (hasLiveAsset) break;

            let allChildrenSafe = true;
            const children = wrapper.children;
            for (let i = 0; i < children.length; i++) {
                if (!isIgnorableChild(children[i], toCollapse)) {
                    allChildrenSafe = false;
                    break;
                }
            }
            if (!allChildrenSafe) break;

            const txt = (wrapper.textContent || '').trim();
            if (txt && !AD_LABEL_RE.test(txt)) break;

            toCollapse.add(wrapper);
            wrapper = wrapper.parentElement;
        }
    }

    function collectEmptyExplicitAdPlaceholders(scanRoots, toCollapse) {
        try {
            for (let rIdx = 0; rIdx < scanRoots.length; rIdx++) {
                const candidates = queryRootMatches(scanRoots[rIdx], EXPLICIT_PLACEHOLDER_SELECTOR);
                for (let i = 0; i < candidates.length; i++) {
                    const el = candidates[i];
                    if (el === document.body || el === document.documentElement) continue;
                    if (toCollapse.has(el) || (el.classList && el.classList.contains('__zb_ad_collapsed'))) continue;
                    if (PROTECTED_WRAPPER_TAGS.has(el.tagName)) continue;
                    const idLower = (el.id || '').toLowerCase();
                    if (PROTECTED_WRAPPER_IDS.has(idLower)) continue;
                    if (el.classList && (el.classList.contains('__zb_fs_frame') || el.classList.contains('__zb_fs_ancestor'))) continue;

                    const attr = (el.id || '') + ' ' + (typeof el.className === 'string' ? el.className : '');
                    const explicitAttr = hasExplicitAdAttribute(el);
                    const explicitName = EXPLICIT_AD_WRAPPER_RE.test(attr);
                    if (!explicitAttr && !explicitName) continue;
                    if (!explicitAttr && PROTECTED_CONTAINER_ATTR_RE.test(attr)) continue;

                    let rect;
                    try { rect = el.getBoundingClientRect(); } catch (_) { continue; }
                    if (!rect || rect.height < 16 || rect.height > 900) continue;

                    if (el.querySelector(BLOCKED_MEDIA_TAGS)) continue;

                    const assets = el.querySelectorAll('img:not(.__zb_ad_collapsed), iframe:not(.__zb_ad_collapsed)');
                    let hasLive = false;
                    for (let k = 0; k < assets.length; k++) {
                        if (isLiveVisibleAsset(assets[k], toCollapse)) {
                            hasLive = true;
                            break;
                        }
                    }
                    if (hasLive) continue;

                    let allChildrenSafe = true;
                    const children = el.children;
                    for (let k = 0; k < children.length; k++) {
                        if (!isIgnorableChild(children[k], toCollapse)) {
                            allChildrenSafe = false;
                            break;
                        }
                    }
                    if (!allChildrenSafe) continue;

                    const txt = (el.textContent || '').trim();
                    if (txt && !AD_LABEL_RE.test(txt)) continue;

                    toCollapse.add(el);
                    collectEmptyAdWrappers(el, toCollapse);
                }
            }
        } catch (_) {}
    }

    function collectVideoClickOverlays(toCollapse) {
        try {
            const vid = document.querySelector('video');
            if (!vid) return;
            const vr = vid.getBoundingClientRect();
            const links = document.querySelectorAll('a[href]');
            let checked = 0;
            for (let i = 0; i < links.length && checked < 30; i++) {
                const a = links[i];
                if (a.classList.contains('__zb_ad_collapsed') || toCollapse.has(a)) continue;
                const href = (a.getAttribute('href') || '').trim();
                if (!href || !/^https?:\/\//i.test(href) || isSameSiteUrl(href)) continue;
                if ((a.textContent || '').trim().length > 0) continue;
                if (a.querySelector('video')) continue;
                const explicitAdHref = KNOWN_AD_URL_RE.test(href);
                if (!explicitAdHref && a.querySelector('img, svg, picture, canvas')) continue;
                checked++;
                const r = a.getBoundingClientRect();
                if (r.width < 180 || r.height < 100) continue;
                const overlapsVideo = vr.width > 0 && vr.height > 0 &&
                    r.right > vr.left && r.left < vr.right &&
                    r.bottom > vr.top && r.top < vr.bottom;
                const st = window.getComputedStyle(a);
                const highOverlay = (st.position === 'fixed' || st.position === 'absolute') && (parseInt(st.zIndex, 10) || 0) >= 100;
                const coversLargeViewport = r.width >= (window.innerWidth || 360) * 0.5 && r.height >= (window.innerHeight || 640) * 0.35;
                if (overlapsVideo || (highOverlay && (explicitAdHref || coversLargeViewport))) {
                    toCollapse.add(a);
                }
            }
        } catch (_) {}
    }

    function queryRootMatches(root, selector) {
        const list = [];
        try {
            if (root && root !== document && typeof root.matches === 'function' && root.matches(selector)) {
                list.push(root);
            }
            const found = (root && typeof root.querySelectorAll === 'function')
                ? root.querySelectorAll(selector)
                : document.querySelectorAll(selector);
            for (let i = 0; i < found.length; i++) list.push(found[i]);
        } catch (_) {}
        return list;
    }

    function collectSelectorMatches(scanRoots, selectors, toCollapse) {
        if (!Array.isArray(selectors) || !selectors.length) return;
        const clean = selectors.filter(function (s) { return typeof s === 'string' && s.trim(); });
        if (!clean.length) return;
        const combined = clean.join(',');
        for (let rIdx = 0; rIdx < scanRoots.length; rIdx++) {
            const root = scanRoots[rIdx];
            let matched = [];
            let batchOk = false;
            try {
                matched = queryRootMatches(root, combined);
                batchOk = matched.length > 0 || Boolean(root && typeof root.querySelectorAll === 'function');
            } catch (_) {}
            if (!batchOk) {
                for (let s = 0; s < clean.length; s++) {
                    const perSel = queryRootMatches(root, clean[s]);
                    for (let k = 0; k < perSel.length; k++) matched.push(perSel[k]);
                }
            }
            for (let j = 0; j < matched.length; j++) {
                const el = matched[j];
                if (el.tagName === 'IFRAME' && el.classList && el.classList.contains('__zb_fs_frame')) continue;
                toCollapse.add(el);
                collectEmptyAdWrappers(el, toCollapse);
            }
        }
    }

    function scanAndCollapseAds(roots) {
        ensureObserverInstalled();
        if (!isAdShieldActive()) {
            clearCollapsedState();
            return;
        }
        applyCosmeticHiding();

        const scanRoots = (Array.isArray(roots) && roots.length)
            ? roots.filter(function (r) { return r && (r === document || r.isConnected !== false); })
            : [document];
        if (!scanRoots.length) scanRoots.push(document);

        const toCollapse = new Set();
        // Phase 1: Batch DOM reads (no class mutations during layout reads)
        collectVideoClickOverlays(toCollapse);

        try {
            const siteSelectors = (Array.isArray(window.__zbSiteCosmeticSelectors) && window.__zbSiteCosmeticSelectors.length)
                ? window.__zbSiteCosmeticSelectors.filter(function (s) { return typeof s === 'string' && s.trim(); })
                : [];
            const genericSelectors = appliedGenericSelectors.size ? Array.from(appliedGenericSelectors) : [];

            for (let rIdx = 0; rIdx < scanRoots.length; rIdx++) {
                const root = scanRoots[rIdx];
                const matchedAds = queryRootMatches(root, BASELINE_QUERY_SELECTOR);
                for (let j = 0; j < matchedAds.length; j++) {
                    const el = matchedAds[j];
                    if (el.tagName === 'IFRAME' && el.classList.contains('__zb_fs_frame')) continue;
                    toCollapse.add(el);
                    collectEmptyAdWrappers(el, toCollapse);
                }

                const iframes = queryRootMatches(root, 'iframe');
                for (let i = 0; i < iframes.length; i++) {
                    const f = iframes[i];
                    if (toCollapse.has(f) || f.classList.contains('__zb_ad_collapsed') || f.classList.contains('__zb_fs_frame')) continue;
                    const src = (f.getAttribute('src') || f.getAttribute('data-src') || '').trim();
                    const meta = [f.title || '', f.name || '', f.id || '', f.className || ''].join(' ');
                    if (isSameSiteUrl(src)) continue;

                    const explicitAdSrc = Boolean(src) && KNOWN_AD_URL_RE.test(src);
                    const explicitAdAttr = AD_FRAME_ATTR_RE.test(meta);
                    const parentMeta = f.parentElement ? ((f.parentElement.id || '') + ' ' + (f.parentElement.className || '')) : '';
                    const isProtected = !explicitAdSrc && (
                        f.hasAttribute('allowfullscreen') ||
                        f.hasAttribute('webkitallowfullscreen') ||
                        f.hasAttribute('mozallowfullscreen') ||
                        (f.getAttribute('allow') || '').toLowerCase().indexOf('fullscreen') !== -1 ||
                        PROTECTED_EMBED_RE.test(src + ' ' + meta + ' ' + parentMeta)
                    );
                    if (isProtected) continue;

                    if (explicitAdSrc || explicitAdAttr) {
                        toCollapse.add(f);
                        collectEmptyAdWrappers(f, toCollapse);
                    }
                }
            }

            if (siteSelectors.length) {
                collectSelectorMatches(scanRoots, siteSelectors, toCollapse);
            }
            if (genericSelectors.length) {
                collectSelectorMatches(scanRoots, genericSelectors, toCollapse);
            }
        } catch (_) {}

        collectBlockedResourceElements(scanRoots, toCollapse);
        collectEmptyExplicitAdPlaceholders(scanRoots, toCollapse);

        // Phase 2: Batch DOM writes (single style invalidation pass)
        toCollapse.forEach(function (el) {
            markCollapsed(el);
        });

        for (let rIdx = 0; rIdx < scanRoots.length; rIdx++) {
            scheduleCosmeticQuery(scanRoots[rIdx]);
        }
    }

    function normalizeResourceUrl(raw) {
        if (!raw) return '';
        try {
            const u = new URL(raw, window.location.href);
            u.hash = '';
            return u.href;
        } catch (_) {
            return String(raw);
        }
    }

    function extractResourceOriginPath(raw) {
        if (!raw) return '';
        try {
            const u = new URL(raw, window.location.href);
            if (!u.pathname || u.pathname.length <= 1) return '';
            return u.origin + u.pathname;
        } catch (_) {
            return '';
        }
    }

    function isUrlMatchedBlocked(raw) {
        const norm = normalizeResourceUrl(raw);
        if (norm && blockedResourceUrls.has(norm)) return true;
        const originPath = extractResourceOriginPath(raw);
        return Boolean(originPath && blockedResourcePaths.has(originPath));
    }

    function collectBlockedResourceElements(scanRoots, toCollapse) {
        try {
            for (let rIdx = 0; rIdx < scanRoots.length; rIdx++) {
                const nodes = queryRootMatches(scanRoots[rIdx], 'iframe[src], iframe[data-src], frame[src], img, embed[src], object[data], script[src]');
                for (let i = 0; i < nodes.length; i++) {
                    const el = nodes[i];
                    if (toCollapse.has(el) || (el.classList && el.classList.contains('__zb_ad_collapsed'))) continue;
                    if (el.classList && el.classList.contains('__zb_fs_frame')) continue;
                    const tag = el.tagName;
                    let src = '';
                    if (tag === 'IMG') {
                        src = el.currentSrc || el.getAttribute('src') || el.getAttribute('data-src') || '';
                    } else if (tag === 'OBJECT') {
                        src = el.getAttribute('data') || '';
                    } else {
                        src = el.getAttribute('src') || el.getAttribute('data-src') || '';
                    }
                    if (!src) continue;

                    let matched = isUrlMatchedBlocked(src);
                    if (!matched && tag === 'IMG' && el.complete && el.naturalWidth === 0 && !isSameSiteUrl(src)) {
                        const parentAnchor = el.closest ? el.closest('a[href]') : null;
                        const parentHref = parentAnchor ? (parentAnchor.getAttribute('href') || '').trim() : '';
                        if (KNOWN_AD_URL_RE.test(src) || (parentHref && !isSameSiteUrl(parentHref) && KNOWN_AD_URL_RE.test(parentHref))) {
                            matched = true;
                        }
                    }
                    if (!matched) continue;

                    if (tag === 'SCRIPT') {
                        // The script itself is invisible; only collapse a now-empty ad slot around it.
                        collectEmptyAdWrappers(el, toCollapse);
                        continue;
                    }
                    if (el.closest && el.closest('video, audio, .__zb_fs_ancestor')) continue;
                    toCollapse.add(el);
                    const anchor = el.closest ? el.closest('a[href]') : null;
                    if (anchor && anchor.children && anchor.children.length === 1 && !(anchor.textContent || '').trim()) {
                        toCollapse.add(anchor);
                        collectEmptyAdWrappers(anchor, toCollapse);
                    } else {
                        collectEmptyAdWrappers(el, toCollapse);
                    }
                }
            }
        } catch (_) {}
    }

    function harvestElementTokens(el) {
        if (!el || el.nodeType !== 1) return;
        const id = typeof el.id === 'string' ? el.id.trim() : '';
        if (id && id.length <= 80 && id.indexOf('__zb_') !== 0 && !sentIds.has(id)) {
            sentIds.add(id);
            pendingQueryIds.add(id);
        }
        const cl = el.classList;
        if (cl && cl.length) {
            for (let i = 0; i < cl.length; i++) {
                const c = cl[i];
                if (c && c.length <= 80 && c.indexOf('__zb_') !== 0 && !sentClasses.has(c)) {
                    sentClasses.add(c);
                    pendingQueryClasses.add(c);
                }
            }
        }
    }

    function harvestClassIdTokens(root) {
        try {
            if (!root) return;
            if (root !== document) {
                harvestElementTokens(root);
            }
            const nodes = (typeof root.querySelectorAll === 'function')
                ? root.querySelectorAll('[class],[id]')
                : document.querySelectorAll('[class],[id]');
            const cap = Math.min(nodes.length, 1500);
            for (let i = 0; i < cap; i++) {
                harvestElementTokens(nodes[i]);
            }
        } catch (_) {}
    }

    function flushCosmeticQuery() {
        cosmeticQueryTimer = null;
        if (!isAdShieldActive() || window.__zbGenericHide) {
            pendingQueryClasses.clear();
            pendingQueryIds.clear();
            return;
        }
        const classes = [];
        for (const c of pendingQueryClasses) {
            classes.push(c);
            pendingQueryClasses.delete(c);
            if (classes.length >= 400) break;
        }
        const ids = [];
        for (const id of pendingQueryIds) {
            ids.push(id);
            pendingQueryIds.delete(id);
            if (ids.length >= 400) break;
        }
        if (classes.length || ids.length) {
            emitHost('cosmeticQuery', {
                url: window.location.href,
                classes: classes,
                ids: ids
            });
        }
        if (pendingQueryClasses.size > 0 || pendingQueryIds.size > 0) {
            cosmeticQueryTimer = setTimeout(flushCosmeticQuery, 120);
        }
    }

    function scheduleCosmeticQuery(root) {
        if (!isAdShieldActive() || window.__zbGenericHide) return;
        harvestClassIdTokens(root || document);
        if (pendingQueryClasses.size === 0 && pendingQueryIds.size === 0) return;
        if (cosmeticQueryTimer !== null) return;
        cosmeticQueryTimer = setTimeout(flushCosmeticQuery, 120);
    }

    function scheduleScan(root) {
        if (root === document || !root) {
            pendingFullScan = true;
            pendingRoots.clear();
        } else if (!pendingFullScan && pendingRoots.size < 24) {
            pendingRoots.add(root);
        } else if (!pendingFullScan) {
            pendingFullScan = true;
            pendingRoots.clear();
        }
        if (scanScheduled) return;
        scanScheduled = true;
        const flush = function () {
            scanScheduled = false;
            const useFull = pendingFullScan;
            const list = useFull ? [document] : Array.from(pendingRoots);
            pendingFullScan = false;
            pendingRoots.clear();
            scanAndCollapseAds(list);
        };
        if (typeof window.requestAnimationFrame === 'function') {
            window.requestAnimationFrame(flush);
        } else {
            setTimeout(flush, 32);
        }
    }

    document.addEventListener('error', function (ev) {
        if (!isAdShieldActive()) return;
        const target = ev && ev.target;
        if (!target || target.nodeType !== 1) return;
        const tag = target.tagName;
        if (tag !== 'IMG' && tag !== 'IFRAME') return;
        const src = (target.currentSrc || target.getAttribute('src') || '').trim();
        if (!src || isSameSiteUrl(src)) return;
        const anchor = target.closest ? target.closest('a[href]') : null;
        const href = anchor ? (anchor.getAttribute('href') || '').trim() : '';
        if (KNOWN_AD_URL_RE.test(src) || isUrlMatchedBlocked(src) || (href && !isSameSiteUrl(href) && KNOWN_AD_URL_RE.test(href))) {
            const batch = new Set();
            batch.add(target);
            if (anchor && anchor.children && anchor.children.length === 1) {
                batch.add(anchor);
                collectEmptyAdWrappers(anchor, batch);
            } else {
                collectEmptyAdWrappers(target, batch);
            }
            batch.forEach(function (el) { markCollapsed(el); });
        }
    }, true);

    try {
        const origOpen = window.open;
        window.open = function (url) {
            if (activeCfg.popupBlockerEnabled && !isHostExempt(activeCfg.popupExemptHosts)) {
                const rawUrl = String(url || '').trim();
                let block = !rawUrl || rawUrl === 'about:blank' || /^javascript:/i.test(rawUrl);
                if (!block && rawUrl && !isSameSiteUrl(rawUrl) && KNOWN_AD_URL_RE.test(rawUrl)) {
                    block = true;
                }
                if (block) {
                    emitHost('popupBlocked', { url: rawUrl || window.location.href });
                    return {
                        closed: false,
                        focus: function () {},
                        blur: function () {},
                        close: function () {},
                        location: { href: rawUrl || window.location.href }
                    };
                }
            }
            return origOpen.apply(this, arguments);
        };
    } catch (_) {}

    window.__zbrowserUpdateAdShieldConfig = function (nextCfg, token) {
        if (!__adShieldUpdateToken || token !== __adShieldUpdateToken) return;
        activeCfg = Object.assign({}, defaultCfg, nextCfg || {});
        if (isAdShieldActive()) {
            applyCosmeticHiding();
            scheduleScan(document);
        } else {
            clearCollapsedState();
        }
    };

    window.__zbrowserCollapseEmptyAdSlots = function () {
        scheduleScan(document);
    };

    window.__zbrowserApplyCosmeticSelectors = function (selectors) {
        if (!isAdShieldActive() || !Array.isArray(selectors) || !selectors.length) return;
        const toCollapse = new Set();
        collectSelectorMatches([document], selectors, toCollapse);
        toCollapse.forEach(function (el) { markCollapsed(el); });
    };

    window.__zbrowserApplyGenericCosmeticSelectors = function (selectors) {
        if (!isAdShieldActive() || !Array.isArray(selectors) || !selectors.length) return;
        const fresh = [];
        for (let i = 0; i < selectors.length; i++) {
            const sel = typeof selectors[i] === 'string' ? selectors[i].trim() : '';
            if (!sel || appliedGenericSelectors.has(sel) || BAIT_SELECTOR_RE.test(sel)) continue;
            appliedGenericSelectors.add(sel);
            fresh.push(sel);
        }
        if (!fresh.length) return;

        const root = document.head || document.documentElement;
        if (root) {
            let style = document.getElementById(GENERIC_STYLE_ID);
            if (!style) {
                style = document.createElement('style');
                style.id = GENERIC_STYLE_ID;
                root.appendChild(style);
            }
            const cssAppend = fresh.map(function (sel) {
                return sel + ' {' + COLLAPSE_RULE_BODY + '}';
            }).join('\n');
            style.textContent = style.textContent ? (style.textContent + '\n' + cssAppend) : cssAppend;
        }

        const toCollapse = new Set();
        collectSelectorMatches([document], fresh, toCollapse);
        toCollapse.forEach(function (el) { markCollapsed(el); });
    };

    // Called by the native layer with the URLs it just blocked in shouldInterceptRequest.
    window.__zbrowserCollapseBlockedResources = function (urls) {
        if (!isAdShieldActive() || !Array.isArray(urls) || !urls.length) return;
        for (let i = 0; i < urls.length; i++) {
            const n = normalizeResourceUrl(urls[i]);
            if (n) {
                if (blockedResourceUrls.size >= BLOCKED_RESOURCE_LIMIT) {
                    const first = blockedResourceUrls.values().next().value;
                    blockedResourceUrls.delete(first);
                }
                blockedResourceUrls.add(n);
            }
            const p = extractResourceOriginPath(urls[i]);
            if (p) {
                if (blockedResourcePaths.size >= BLOCKED_RESOURCE_LIMIT) {
                    const firstPath = blockedResourcePaths.values().next().value;
                    blockedResourcePaths.delete(firstPath);
                }
                blockedResourcePaths.add(p);
            }
        }
        scheduleScan(document);
    };

    applyCosmeticHiding();

    function nodeHasAdCandidate(node) {
        if (!node || node.nodeType !== 1) return false;
        const tag = node.tagName;
        if (tag === 'IFRAME' || tag === 'INS' || tag === 'AMP-AD' || tag === 'AMP-EMBED' || tag === 'AMP-STICKY-AD') {
            return true;
        }
        if (typeof node.matches === 'function') {
            try {
                if (node.matches('.adsbygoogle, [id^="div-gpt-ad"], .ad-slot, .ad_slot, .ad-unit, .ad_unit, .ad-banner, .ad_banner, .banner-ad, .banner_ad, .ad-placeholder, .ad_placeholder, [data-ad-slot], [data-ad-client], [class*="ad-"], [class*="ad_"], [id*="ad-"], [id*="ad_"]')) {
                    return true;
                }
            } catch (_) {}
        }
        if (typeof node.querySelector === 'function') {
            try {
                if (node.querySelector('iframe, ins.adsbygoogle, .adsbygoogle, [id^="div-gpt-ad"], .ad-slot, .ad_slot, .ad-unit, .ad_unit, .ad-banner, .ad_banner, .banner-ad, .banner_ad, [data-ad-slot], [data-ad-client]')) {
                    return true;
                }
            } catch (_) {}
        }
        return false;
    }

    let observerInstalled = false;
    function ensureObserverInstalled() {
        if (observerInstalled || !document.documentElement || typeof MutationObserver !== 'function') return;
        if (window.top !== window.self && (!window.location.hostname || window.location.href === 'about:blank')) {
            return;
        }
        observerInstalled = true;
        new MutationObserver(function (mutations) {
            if (!isAdShieldActive()) return;
            for (let i = 0; i < mutations.length; i++) {
                const m = mutations[i];
                const added = m.addedNodes;
                if (!added || !added.length) continue;
                for (let j = 0; j < added.length; j++) {
                    const n = added[j];
                    if (n && n.nodeType === 1) {
                        scheduleCosmeticQuery(n);
                        if (nodeHasAdCandidate(n)) {
                            scheduleScan(n);
                        }
                    }
                }
            }
        }).observe(document.documentElement, { childList: true, subtree: true });
    }
    ensureObserverInstalled();

    document.addEventListener('DOMContentLoaded', function () { scheduleScan(document); }, { once: true });
    window.addEventListener('load', function () {
        scheduleScan(document);
        setTimeout(function () { scheduleScan(document); }, 1000);
    }, { once: true });
})();
