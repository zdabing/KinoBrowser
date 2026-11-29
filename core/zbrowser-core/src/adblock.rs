use crate::error::CoreError;
use once_cell::sync::Lazy;
use reqwest::header::{ETAG, IF_NONE_MATCH};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::RwLock;
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use url::Url;

const AUTO_REFRESH_INTERVAL_MS: i64 = 24 * 3600 * 1000;
const BUNDLE_HOST_CAP: usize = 20_000;
const BUNDLE_HINT_CAP: usize = 400;

const BASELINE_BLOCKED_HOSTS: &[&str] = &[
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "adservice.google.com",
    "pagead2.googlesyndication.com",
    "google-analytics.com",
    "googletagmanager.com",
    "an.yandex.ru",
    "mc.yandex.ru",
    "sentry-cdn.com",
    "sentry.io",
    "bugsnag.com",
    "d2wy8f7a9ursnm.cloudfront.net",
    "hotjar.com",
    "cloudflareinsights.com",
    "popads.net",
    "popcash.net",
    "propellerads.com",
    "exoclick.com",
    "exosrv.com",
    "exdynsrv.com",
    "juicyads.com",
    "jads.co",
    "adtng.com",
    "trafficjunky.net",
    "trafficfactory.biz",
    "adsterra.com",
    "onclickalgo.com",
    "onclkds.com",
    "onclickmax.com",
    "onclickperformance.com",
    "realsrv.com",
    "tsyndicate.com",
    "magsrv.com",
    "hilltopads.net",
    "clickadu.com",
    "clickadilla.com",
    "admaven.com",
    "monetag.com",
    "alwingulla.com",
    "saawsedge.com",
    "strpst.com",
    "stripchat.com",
    "stripst.com",
    "striptracking.com",
    "doppiocdn.com",
    "doppiocdn.net",
    "doppiocdn.org",
    "doppiocdn.live",
    "xlirdr.com",
    "rmhfrtnd.com",
    "bngpt.com",
    "bongacams.com",
    "chaturbate.com",
    "myavlive.com",
    "livejasmin.com",
    "cam4.com",
    "awempire.com",
    "mnaspm.com",
    "o333o.com",
    "trafficstars.com",
    "ts-srv.com",
    "adspyglass.com",
    "adsco.re",
    "twinrdengine.com",
    "topcreativeformat.com",
    "highperformanceformat.com",
    "profitablecpmrate.com",
    "effectivegatecpm.com",
    "greentrafsa.com",
    "eix304.com",
    "luugy.com",
    "attirecideryeah.com",
    "acscdn.com",
    "dtscout.com",
    "betterbanner.org",
    "pushame.com",
    "wpadmngr.com",
    "bidgear.com",
    "criteo.com",
    "criteo.net",
    "taboola.com",
    "outbrain.com",
    "mgid.com",
    "adnxs.com",
    "rubiconproject.com",
    "pubmatic.com",
    "openx.net",
    "revcontent.com",
    "bidvertiser.com",
    "a-ads.com",
    "adskeeper.co.uk",
    "adcash.com",
    "ero-advertising.com",
    "plugrush.com",
    "adblade.com",
    "infolinks.com",
    "adform.net",
    "smartadserver.com",
    "scorecardresearch.com",
    "quantserve.com",
    "histats.com",
    "statcounter.com",
    "doubleverify.com",
    "moatads.com",
    "connect.facebook.net",
    "union.baidu.com",
    "cpro.baidu.com",
    "pos.baidu.com",
    "hm.baidu.com",
    "eclick.baidu.com",
    "tanx.com",
    "alimama.com",
    "cnzz.com",
    "51.la",
    "miaozhen.com",
    "pangle-global.com",
    "pangolin-sdk-toutiao.com",
    "ads.youtube.com",
    "ads-twitter.com",
    "amazon-adsystem.com",
    "media.net",
    "casalemedia.com",
    "adsrvr.org",
];

const FIRST_PARTY_AD_PATH_HINTS: &[&str] = &[
    "/banners/pr_advertising",
    "_ads_banner",
    "/ads/ads.js",
    "/pagead/",
    "/vast.xml",
    "/vpaid",
    "/popunder",
    "/adserver/",
    "/ads/prebid",
    "/banner_ad",
    "/adclick",
];

const THIRD_PARTY_PATH_HINTS: &[&str] = &[
    "bugsnag.min.js",
    "bugsnag.js",
    "/banners/",
    "campaignid=",
    "campaigntype=",
    "creativeid=",
    "smartpop",
    "traffictype=",
    "trafficsubtype=",
    "banneriframe",
    "stripcash",
    "widgetv4universal",
    "widgetv4",
    "spotid=",
    "dovr=true",
    "/ad?",
    "zoneid=",
    "idzone=",
    "adzone=",
    "/inpage",
];

const AD_SUBDOMAIN_PREFIXES: &[&str] = &[
    "ad.",
    "ads.",
    "adx.",
    "ad1.",
    "ad2.",
    "adserver.",
    "pop.",
    "popup.",
    "popunder.",
    "smartpop.",
    "syndication.",
    "banner.",
    "banners.",
    "click.",
    "clicks.",
    "trk.",
    "tracker.",
    "pixel.",
    "creative.",
    "promo.",
    "delivery.",
    "aff.",
];

const PROTECTED_CDN_HOSTS: &[&str] = &[
    "cloudfront.net",
    "cloudflare.com",
    "googleapis.com",
    "gstatic.com",
    "jsdelivr.net",
    "unpkg.com",
    "cdnjs.cloudflare.com",
    "akamaized.net",
    "fastly.net",
    "amazonaws.com",
    "github.com",
    "githubusercontent.com",
    "apple.com",
    "microsoft.com",
    "mozilla.org",
    "baidu.com",
    "qq.com",
    "sinaimg.cn",
    "alicdn.com",
    "byteimg.com",
    "bilivideo.com",
    "hdslb.com",
];

fn is_protected_cdn_host(host_lower: &str) -> bool {
    PROTECTED_CDN_HOSTS
        .iter()
        .any(|cdn| host_lower == *cdn || host_lower.ends_with(&format!(".{cdn}")))
}

#[derive(Debug, Clone, Serialize, Deserialize, uniffi::Record)]
#[serde(rename_all = "camelCase")]
pub struct FilterListSubscription {
    pub id: String,
    pub name: String,
    pub url: String,
    pub enabled: bool,
    pub rule_count: i32,
    pub last_updated_ms: i64,
    pub etag: Option<String>,
    pub last_error: Option<String>,
    pub is_builtin: bool,
}

#[derive(Default)]
struct CompiledAdEngine {
    blocked_hosts: HashSet<String>,
    third_party_blocked_hosts: HashSet<String>,
    allow_hosts: HashSet<String>,
    first_party_paths: Vec<String>,
    third_party_paths: Vec<String>,
    domain_cosmetics: HashMap<String, Vec<String>>,
    total_rules: usize,
    bundle_version: u64,
    cached_bundle_json: String,
}

struct AdBlockStore {
    storage_dir: Option<PathBuf>,
    subscriptions: Vec<FilterListSubscription>,
    compiled: CompiledAdEngine,
    custom_rules: Vec<String>,
}

static ADBLOCK_STORE: Lazy<RwLock<AdBlockStore>> = Lazy::new(|| {
    let subs = default_subscriptions();
    let compiled = compile_from_disk_and_baseline(&subs, None, 1);
    let store = AdBlockStore {
        storage_dir: None,
        subscriptions: subs,
        compiled,
        custom_rules: Vec::new(),
    };
    RwLock::new(store)
});

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

fn default_subscriptions() -> Vec<FilterListSubscription> {
    vec![
        FilterListSubscription {
            id: "easylist".to_string(),
            name: "EasyList（通用广告规则）".to_string(),
            url: "https://easylist.to/easylist/easylist.txt".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "easyprivacy".to_string(),
            name: "EasyPrivacy（追踪与监控拦截）".to_string(),
            url: "https://easylist.to/easylist/easyprivacy.txt".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "peterlowe".to_string(),
            name: "Peter Lowe 广告与追踪域名表".to_string(),
            url: "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "easylist_china".to_string(),
            name: "EasyList China（中文站点规则）".to_string(),
            url: "https://easylist-downloads.adblockplus.org/easylistchina.txt".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "adguard_mobile".to_string(),
            name: "AdGuard 移动端广告规则".to_string(),
            url: "https://filters.adtidy.org/extension/ublock/filters/11.txt".to_string(),
            enabled: false,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
    ]
}

fn cache_file_for_sub(dir: &Path, sub_id: &str) -> PathBuf {
    let safe_id: String = sub_id
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '_' || c == '-' { c } else { '_' })
        .collect();
    dir.join(format!("list_{safe_id}.txt"))
}

fn write_atomic(path: &Path, bytes: &[u8]) {
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let tmp = PathBuf::from(format!("{}.part", path.display()));
    if std::fs::write(&tmp, bytes).is_ok() {
        let _ = std::fs::rename(&tmp, path);
    }
}

fn save_subscriptions_meta(dir: &Path, subs: &[FilterListSubscription]) {
    if let Ok(json_bytes) = serde_json::to_vec_pretty(subs) {
        write_atomic(&dir.join("subscriptions.json"), &json_bytes);
    }
}

fn registrable_suffix(host: &str) -> String {
    let parts: Vec<&str> = host.split('.').filter(|s| !s.is_empty()).collect();
    if parts.len() <= 2 {
        host.to_ascii_lowercase()
    } else {
        format!(
            "{}.{}",
            parts[parts.len() - 2].to_ascii_lowercase(),
            parts[parts.len() - 1].to_ascii_lowercase()
        )
    }
}

fn is_media_stream_url(lower_url: &str) -> bool {
    let clean = lower_url.split(['?', '#']).next().unwrap_or(lower_url);
    clean.ends_with(".m3u8")
        || clean.ends_with(".mpd")
        || clean.ends_with(".mp4")
        || clean.ends_with(".webm")
        || clean.ends_with(".ts")
        || clean.ends_with(".m4s")
        || clean.ends_with(".html")
        || clean.ends_with(".htm")
}

fn looks_like_valid_host(raw: &str) -> bool {
    let h = raw.trim().trim_end_matches('.');
    if h.len() < 4 || !h.contains('.') || h.contains('*') || h.contains('/') || h.contains(' ') {
        return false;
    }
    h.chars()
        .all(|c| c.is_ascii_alphanumeric() || c == '.' || c == '-' || c == '_')
}

fn host_matches_set(host_lower: &str, set: &HashSet<String>) -> bool {
    if set.contains(host_lower) {
        return true;
    }
    let mut rest = host_lower;
    while let Some(pos) = rest.find('.') {
        rest = &rest[pos + 1..];
        if set.contains(rest) {
            return true;
        }
    }
    false
}

fn is_safe_css_selector(sel: &str) -> bool {
    let t = sel.trim();
    if t.len() < 2 || t.len() > 220 {
        return false;
    }
    !t.contains(":has(")
        && !t.contains(":-abp-")
        && !t.contains(":xpath(")
        && !t.contains(":matches-path(")
        && !t.contains(":upward(")
        && !t.contains(":+js(")
        && !t.contains('{')
        && !t.contains('}')
}

fn parse_filter_text_into(text: &str, engine: &mut CompiledAdEngine) -> i32 {
    let mut parsed_count = 0_i32;
    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('!') || line.starts_with('[') {
            continue;
        }

        // Cosmetic rules: domain.com##.ad-slot
        if let Some((domains_part, selector)) = line.split_once("##") {
            if domains_part.is_empty()
                || domains_part.contains("#@#")
                || line.contains("#@#")
                || line.contains("#?#")
                || !is_safe_css_selector(selector)
            {
                continue;
            }
            let sel_owned = selector.trim().to_string();
            for raw_dom in domains_part.split(',') {
                let d = raw_dom.trim().to_ascii_lowercase();
                if d.is_empty() || d.starts_with('~') || !looks_like_valid_host(&d) {
                    continue;
                }
                let list = engine.domain_cosmetics.entry(d).or_default();
                if list.len() < 80 && !list.contains(&sel_owned) {
                    list.push(sel_owned.clone());
                    parsed_count += 1;
                }
            }
            continue;
        }
        if line.contains("#@#") || line.contains("#?#") || line.contains("##") {
            continue;
        }

        // Exception rules: only honor pure whole-host exceptions (@@||host^), never path exceptions like @@||cloudfront.net/path
        if let Some(after_at) = line.strip_prefix("@@") {
            if let Some(body) = after_at.strip_prefix("||") {
                let (pattern, opts) = match body.split_once('$') {
                    Some((p, o)) => (p.trim(), o.trim()),
                    None => (body.trim(), ""),
                };
                let opts_lower = opts.to_ascii_lowercase();
                if !opts_lower.contains("domain=")
                    && !opts_lower.contains("elemhide")
                    && !opts_lower.contains("generichide")
                {
                    if let Some(host_raw) = pattern.strip_suffix('^') {
                        if !host_raw.contains('/') && !host_raw.contains('*') {
                            let h = host_raw.trim().to_ascii_lowercase();
                            if looks_like_valid_host(&h) {
                                engine.allow_hosts.insert(h);
                                parsed_count += 1;
                            }
                        }
                    }
                }
            }
            continue;
        }

        // Hosts file format: 0.0.0.0 bad.host / 127.0.0.1 bad.host
        if let Some(host_cand) = line
            .strip_prefix("0.0.0.0")
            .or_else(|| line.strip_prefix("127.0.0.1"))
        {
            let h = host_cand
                .split('#')
                .next()
                .unwrap_or("")
                .trim()
                .to_ascii_lowercase();
            if looks_like_valid_host(&h) && h != "localhost" && !is_protected_cdn_host(&h) {
                engine.blocked_hosts.insert(h);
                parsed_count += 1;
            }
            continue;
        }

        // Split options
        let (pattern_raw, opts_raw) = match line.split_once('$') {
            Some((p, o)) => (p.trim(), o.trim()),
            None => (line, ""),
        };
        if pattern_raw.is_empty() {
            continue;
        }

        let mut third_party_only = false;
        let mut reject_rule = false;
        if !opts_raw.is_empty() {
            for raw_opt in opts_raw.split(',') {
                let opt = raw_opt.trim().to_ascii_lowercase();
                if opt.is_empty() {
                    continue;
                }
                if opt == "third-party" || opt == "3p" {
                    third_party_only = true;
                    continue;
                }
                if matches!(
                    opt.as_str(),
                    "script" | "xmlhttprequest" | "xhr" | "ping" | "beacon" | "all" | "important"
                ) {
                    continue;
                }
                reject_rule = true;
                break;
            }
        }
        if reject_rule {
            continue;
        }

        // Domain anchor rule: ||example.com^ or ||example.com^$third-party
        if let Some(after_pipes) = pattern_raw.strip_prefix("||") {
            if let Some(host_raw) = after_pipes.strip_suffix('^') {
                if !host_raw.contains('/') && !host_raw.contains('*') && !host_raw.contains('^') {
                    let h = host_raw.to_ascii_lowercase();
                    if looks_like_valid_host(&h) && !is_protected_cdn_host(&h) {
                        if third_party_only {
                            engine.third_party_blocked_hosts.insert(h);
                        } else {
                            engine.blocked_hosts.insert(h);
                        }
                        parsed_count += 1;
                    }
                }
            }
            continue;
        }

        // Keep path matching strictly to curated hints so EasyList path rules never cause 800-loop scans
        if pattern_raw.starts_with('/') && !pattern_raw.ends_with('/') && !pattern_raw.contains('*') {
            let clean_path = pattern_raw.trim_end_matches('^');
            if clean_path.len() >= 6 && clean_path.len() <= 80 {
                parsed_count += 1;
            }
        }
    }
    parsed_count
}

fn build_bundle_json(engine: &CompiledAdEngine) -> String {
    let mut hosts: Vec<&str> = Vec::with_capacity(
        BUNDLE_HOST_CAP.min(engine.blocked_hosts.len() + engine.third_party_blocked_hosts.len()),
    );
    let mut seen: HashSet<&str> = HashSet::with_capacity(hosts.capacity());

    for base in BASELINE_BLOCKED_HOSTS {
        if hosts.len() >= BUNDLE_HOST_CAP {
            break;
        }
        if seen.insert(*base) {
            hosts.push(*base);
        }
    }
    for h in &engine.blocked_hosts {
        if hosts.len() >= BUNDLE_HOST_CAP {
            break;
        }
        if seen.insert(h.as_str()) {
            hosts.push(h.as_str());
        }
    }
    for h in &engine.third_party_blocked_hosts {
        if hosts.len() >= BUNDLE_HOST_CAP {
            break;
        }
        if seen.insert(h.as_str()) {
            hosts.push(h.as_str());
        }
    }

    let allow_hosts: Vec<&str> = engine
        .allow_hosts
        .iter()
        .take(2000)
        .map(String::as_str)
        .collect();
    let third_party_hints: Vec<&str> = engine
        .third_party_paths
        .iter()
        .take(BUNDLE_HINT_CAP)
        .map(String::as_str)
        .collect();

    let payload = AdBlockBundlePayload {
        version: engine.bundle_version,
        hosts,
        allow_hosts,
        first_party_hints: &engine.first_party_paths,
        third_party_hints,
        total_rules: engine.total_rules,
    };
    serde_json::to_string(&payload).unwrap_or_else(|_| "{}".to_string())
}

fn finalize_compiled(engine: &mut CompiledAdEngine, bundle_version: u64) {
    let baseline_set: HashSet<&str> = BASELINE_BLOCKED_HOSTS.iter().copied().collect();
    engine
        .blocked_hosts
        .retain(|h| baseline_set.contains(h.as_str()) || !host_matches_set(h, &engine.allow_hosts));
    engine.third_party_blocked_hosts.retain(|h| {
        !engine.blocked_hosts.contains(h)
            && (baseline_set.contains(h.as_str()) || !host_matches_set(h, &engine.allow_hosts))
    });
    engine.total_rules = engine.blocked_hosts.len()
        + engine.third_party_blocked_hosts.len()
        + engine.first_party_paths.len()
        + engine.third_party_paths.len()
        + engine.domain_cosmetics.values().map(Vec::len).sum::<usize>();
    engine.bundle_version = bundle_version.max(1);
    engine.cached_bundle_json = build_bundle_json(engine);
}

fn compile_from_disk_and_baseline(
    subs: &[FilterListSubscription],
    storage_dir: Option<&Path>,
    bundle_version: u64,
) -> CompiledAdEngine {
    let mut engine = CompiledAdEngine::default();
    for h in BASELINE_BLOCKED_HOSTS {
        engine.blocked_hosts.insert((*h).to_string());
    }
    for hint in FIRST_PARTY_AD_PATH_HINTS {
        engine.first_party_paths.push((*hint).to_string());
    }
    for hint in THIRD_PARTY_PATH_HINTS {
        engine.third_party_paths.push((*hint).to_string());
    }

    if let Some(dir) = storage_dir {
        for sub in subs.iter().filter(|s| s.enabled) {
            let file_path = cache_file_for_sub(dir, &sub.id);
            if let Ok(content) = std::fs::read_to_string(&file_path) {
                parse_filter_text_into(&content, &mut engine);
            }
        }
    }

    finalize_compiled(&mut engine, bundle_version);
    engine
}

pub fn add_custom_rules_internal(rules: Vec<String>) {
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        for r in rules {
            let trimmed = r.trim().to_ascii_lowercase();
            if !trimmed.is_empty() && !guard.custom_rules.contains(&trimmed) {
                guard.custom_rules.push(trimmed);
            }
        }
    }
}

pub fn should_block_ad_internal(url: &str, page_host: &str) -> bool {
    let Ok(parsed) = Url::parse(url) else {
        return false;
    };
    let Some(host) = parsed.host_str() else {
        return false;
    };
    let host_lower = host.to_ascii_lowercase();
    let page_lower = page_host.trim().to_ascii_lowercase();
    let full_lower = url.to_ascii_lowercase();
    let is_media = is_media_stream_url(&full_lower);

    let Ok(guard) = ADBLOCK_STORE.read() else {
        return false;
    };

    if host_matches_set(&host_lower, &guard.compiled.allow_hosts) {
        return false;
    }

    let is_same_site = !page_lower.is_empty()
        && (host_lower == page_lower
            || host_lower.ends_with(&format!(".{page_lower}"))
            || page_lower.ends_with(&format!(".{host_lower}"))
            || registrable_suffix(&host_lower) == registrable_suffix(&page_lower));

    if is_same_site {
        if is_media {
            return false;
        }
        return guard
            .compiled
            .first_party_paths
            .iter()
            .any(|hint| full_lower.contains(hint.as_str()))
            || guard.custom_rules.iter().any(|r| full_lower.contains(r.as_str()));
    }

    if host_matches_set(&host_lower, &guard.compiled.blocked_hosts)
        || host_matches_set(&host_lower, &guard.compiled.third_party_blocked_hosts)
    {
        return true;
    }

    if AD_SUBDOMAIN_PREFIXES.iter().any(|p| host_lower.starts_with(p)) {
        return true;
    }

    if !is_media
        && (guard
            .compiled
            .first_party_paths
            .iter()
            .any(|hint| full_lower.contains(hint.as_str()))
            || guard
                .compiled
                .third_party_paths
                .iter()
                .any(|hint| full_lower.contains(hint.as_str())))
    {
        return true;
    }

    guard.custom_rules.iter().any(|rule| full_lower.contains(rule.as_str()))
}

pub fn init_adblock_storage_internal(storage_dir: &str) -> Vec<FilterListSubscription> {
    let dir = PathBuf::from(storage_dir);
    let _ = std::fs::create_dir_all(&dir);
    let meta_path = dir.join("subscriptions.json");

    let mut subs = if meta_path.exists() {
        std::fs::read_to_string(&meta_path)
            .ok()
            .and_then(|raw| serde_json::from_str::<Vec<FilterListSubscription>>(&raw).ok())
            .unwrap_or_default()
    } else {
        Vec::new()
    };

    for def in default_subscriptions() {
        if !subs.iter().any(|s| s.id == def.id) {
            subs.push(def);
        }
    }

    let next_ver = ADBLOCK_STORE
        .read()
        .map(|g| g.compiled.bundle_version + 1)
        .unwrap_or(1);
    let compiled = compile_from_disk_and_baseline(&subs, Some(&dir), next_ver);
    save_subscriptions_meta(&dir, &subs);

    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.storage_dir = Some(dir);
        guard.subscriptions = subs;
        guard.compiled = compiled;
        return guard.subscriptions.clone();
    }
    subs
}

pub fn list_adblock_subscriptions_internal() -> Vec<FilterListSubscription> {
    ADBLOCK_STORE
        .read()
        .map(|g| g.subscriptions.clone())
        .unwrap_or_default()
}

pub fn set_adblock_subscription_enabled_internal(
    id: &str,
    enabled: bool,
) -> Vec<FilterListSubscription> {
    let (subs_copy, dir_opt, next_ver) = {
        let Ok(mut guard) = ADBLOCK_STORE.write() else {
            return Vec::new();
        };
        for sub in &mut guard.subscriptions {
            if sub.id == id {
                sub.enabled = enabled;
            }
        }
        (
            guard.subscriptions.clone(),
            guard.storage_dir.clone(),
            guard.compiled.bundle_version + 1,
        )
    };

    let compiled = compile_from_disk_and_baseline(&subs_copy, dir_opt.as_deref(), next_ver);
    if let Some(ref dir) = dir_opt {
        save_subscriptions_meta(dir, &subs_copy);
    }
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.compiled = compiled;
        return guard.subscriptions.clone();
    }
    subs_copy
}

pub fn add_adblock_subscription_internal(
    name: &str,
    url: &str,
) -> Result<Vec<FilterListSubscription>, CoreError> {
    let clean_url = url.trim().to_string();
    let parsed = Url::parse(&clean_url).map_err(|_| CoreError::ParseError {
        detail: "无效的订阅规则链接".to_string(),
    })?;
    if parsed.scheme() != "http" && parsed.scheme() != "https" {
        return Err(CoreError::ParseError {
            detail: "订阅链接必须以 http:// 或 https:// 开头".to_string(),
        });
    }
    let clean_name = if name.trim().is_empty() {
        parsed.host_str().unwrap_or("自定义规则列表").to_string()
    } else {
        name.trim().to_string()
    };
    let id = format!("custom_{}", now_ms());

    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.subscriptions.push(FilterListSubscription {
            id,
            name: clean_name,
            url: clean_url,
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: false,
        });
        if let Some(dir) = guard.storage_dir.clone() {
            save_subscriptions_meta(&dir, &guard.subscriptions);
        }
        return Ok(guard.subscriptions.clone());
    }
    Ok(Vec::new())
}

pub fn remove_adblock_subscription_internal(id: &str) -> Vec<FilterListSubscription> {
    let (subs_copy, dir_opt, next_ver) = {
        let Ok(mut guard) = ADBLOCK_STORE.write() else {
            return Vec::new();
        };
        guard.subscriptions.retain(|s| s.id != id || s.is_builtin);
        (
            guard.subscriptions.clone(),
            guard.storage_dir.clone(),
            guard.compiled.bundle_version + 1,
        )
    };
    if let Some(ref dir) = dir_opt {
        let _ = std::fs::remove_file(cache_file_for_sub(dir, id));
        save_subscriptions_meta(dir, &subs_copy);
    }
    let compiled = compile_from_disk_and_baseline(&subs_copy, dir_opt.as_deref(), next_ver);
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.compiled = compiled;
        return guard.subscriptions.clone();
    }
    subs_copy
}

pub fn refresh_adblock_subscriptions_internal(force: bool) -> Vec<FilterListSubscription> {
    let (storage_dir, subs_snapshot, cur_ver) = {
        let Ok(guard) = ADBLOCK_STORE.read() else {
            return Vec::new();
        };
        (
            guard.storage_dir.clone(),
            guard.subscriptions.clone(),
            guard.compiled.bundle_version,
        )
    };
    let Some(dir) = storage_dir else {
        return subs_snapshot;
    };

    let now = now_ms();
    let mut updated_subs = subs_snapshot;
    let mut rules_changed = false;

    let rt = match tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
    {
        Ok(r) => r,
        Err(_) => return updated_subs,
    };

    let client = match reqwest::Client::builder()
        .connect_timeout(Duration::from_secs(12))
        .read_timeout(Duration::from_secs(20))
        .user_agent("ZBrowser-AdBlock/1.4")
        .build()
    {
        Ok(c) => c,
        Err(_) => return updated_subs,
    };

    rt.block_on(async {
        for sub in &mut updated_subs {
            if !sub.enabled {
                continue;
            }
            let cache_exists = cache_file_for_sub(&dir, &sub.id).exists();
            if !force
                && cache_exists
                && sub.last_updated_ms > 0
                && (now - sub.last_updated_ms) < AUTO_REFRESH_INTERVAL_MS
            {
                continue;
            }
            let mut req = client.get(&sub.url);
            if let Some(ref etag) = sub.etag {
                if cache_exists && !etag.is_empty() {
                    req = req.header(IF_NONE_MATCH, etag.as_str());
                }
            }
            match req.send().await {
                Ok(resp) => {
                    let status = resp.status().as_u16();
                    if status == 304 && cache_exists {
                        sub.last_updated_ms = now_ms();
                        sub.last_error = None;
                    } else if resp.status().is_success() {
                        let new_etag = resp
                            .headers()
                            .get(ETAG)
                            .and_then(|v| v.to_str().ok())
                            .map(str::to_string);
                        match resp.text().await {
                            Ok(body) if !body.is_empty() => {
                                let mut tmp_engine = CompiledAdEngine::default();
                                let count = parse_filter_text_into(&body, &mut tmp_engine);
                                write_atomic(&cache_file_for_sub(&dir, &sub.id), body.as_bytes());
                                sub.rule_count = count;
                                sub.last_updated_ms = now_ms();
                                if new_etag.is_some() {
                                    sub.etag = new_etag;
                                }
                                sub.last_error = None;
                                rules_changed = true;
                            }
                            Ok(_) => sub.last_error = Some("规则内容为空".to_string()),
                            Err(e) => sub.last_error = Some(e.to_string()),
                        }
                    } else {
                        sub.last_error = Some(format!("HTTP {status}"));
                    }
                }
                Err(e) => {
                    sub.last_error = Some(e.to_string());
                }
            }
        }
    });

    let next_compiled = if rules_changed {
        Some(compile_from_disk_and_baseline(
            &updated_subs,
            Some(&dir),
            cur_ver + 1,
        ))
    } else {
        None
    };
    save_subscriptions_meta(&dir, &updated_subs);

    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.subscriptions = updated_subs.clone();
        if let Some(c) = next_compiled {
            guard.compiled = c;
        }
        return guard.subscriptions.clone();
    }
    updated_subs
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct AdBlockBundlePayload<'a> {
    version: u64,
    hosts: Vec<&'a str>,
    allow_hosts: Vec<&'a str>,
    first_party_hints: &'a [String],
    third_party_hints: Vec<&'a str>,
    total_rules: usize,
}

pub fn get_adblock_bundle_version_internal() -> u64 {
    ADBLOCK_STORE
        .read()
        .map(|g| g.compiled.bundle_version)
        .unwrap_or(1)
}

pub fn export_adblock_bundle_json_internal() -> String {
    ADBLOCK_STORE
        .read()
        .map(|g| g.compiled.cached_bundle_json.clone())
        .unwrap_or_else(|_| "{}".to_string())
}

pub fn get_cosmetic_selectors_for_host_internal(host: &str) -> Vec<String> {
    let host_lower = host.trim().to_ascii_lowercase();
    if host_lower.is_empty() {
        return Vec::new();
    }
    let Ok(guard) = ADBLOCK_STORE.read() else {
        return Vec::new();
    };
    let mut out = Vec::new();
    let suffix = registrable_suffix(&host_lower);
    if let Some(sels) = guard.compiled.domain_cosmetics.get(&host_lower) {
        out.extend(sels.iter().cloned());
    }
    if suffix != host_lower {
        if let Some(sels) = guard.compiled.domain_cosmetics.get(&suffix) {
            for s in sels {
                if out.len() >= 80 {
                    break;
                }
                if !out.contains(s) {
                    out.push(s.clone());
                }
            }
        }
    }
    out.truncate(80);
    out
}

#[cfg(test)]
pub(crate) fn test_parse_rules(raw: &str) -> i32 {
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        let count = parse_filter_text_into(raw, &mut guard.compiled);
        let next_ver = guard.compiled.bundle_version + 1;
        finalize_compiled(&mut guard.compiled, next_ver);
        return count;
    }
    0
}
