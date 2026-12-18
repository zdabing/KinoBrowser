use crate::error::CoreError;
use adblock::cosmetic_filter_cache::ProceduralOrActionFilter;
use adblock::engine::Engine;
use adblock::lists::{parse_filter, FilterFormat, FilterSet, ParseOptions, ParsedLine};
use adblock::request::Request;
use futures_util::future::join_all;
use once_cell::sync::Lazy;
use reqwest::header::{CONTENT_TYPE, ETAG, IF_NONE_MATCH};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::{HashMap, HashSet};
use std::fmt::Write as _;
use std::net::IpAddr;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, OnceLock, RwLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use url::Url;

const AUTO_REFRESH_INTERVAL_MS: i64 = 24 * 3600 * 1000;
const MAX_SUBSCRIPTION_BYTES: usize = 25 * 1024 * 1024;
const MAX_COSMETIC_PAGE_CACHE: usize = 32;
const MAX_SITE_HIDE_SELECTORS: usize = 2_500;
const MAX_STYLE_RULES: usize = 200;
const MAX_GENERIC_SELECTORS_PER_QUERY: usize = 400;
const MAX_INJECTED_SCRIPT_BYTES: usize = 128 * 1024;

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
    "/banners/pr_advertising",
    "/ad_banners/",
    "/ads/banner",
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
    "/inpage-push",
    "inpagepush",
];

const AD_SUBDOMAIN_PREFIXES: &[&str] = &[
    "ad.",
    "ads.",
    "adx.",
    "ad1.",
    "ad2.",
    "adserver.",
    "adservice.",
    "pop.",
    "popup.",
    "popunder.",
    "smartpop.",
    "syndication.",
    "click.",
    "clicks.",
    "trk.",
    "tracker.",
    "pixel.",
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

#[derive(Debug, Clone, uniffi::Record)]
pub struct AdBlockDecision {
    pub blocked: bool,
    pub important: bool,
    pub matched_exception: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct CosmeticPageResources {
    pub hide_selectors: Vec<String>,
    pub style_rules: Vec<String>,
    pub generichide: bool,
}

struct CompiledAdEngine {
    engine: Engine,
    bundle_version: u64,
    page_cosmetic_exceptions: RwLock<HashMap<String, (bool, HashSet<String>)>>,
}

impl Default for CompiledAdEngine {
    fn default() -> Self {
        Self {
            engine: Engine::default(),
            bundle_version: 1,
            page_cosmetic_exceptions: RwLock::new(HashMap::new()),
        }
    }
}

struct AdBlockStore {
    storage_dir: Option<PathBuf>,
    subscriptions: Vec<FilterListSubscription>,
    compiled: CompiledAdEngine,
    custom_rules: Vec<String>,
}

static ADBLOCK_STORE: Lazy<RwLock<AdBlockStore>> = Lazy::new(|| {
    let subs = default_subscriptions();
    let compiled = compile_from_disk_and_baseline(&subs, None, &[], 1);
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
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "ublock_filters".to_string(),
            name: "uBlock Filters（补充与反绕过）".to_string(),
            url: "https://ublockorigin.github.io/uAssets/filters/filters.txt".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "ublock_quick_fixes".to_string(),
            name: "uBlock 快速修复（反广告拦截弹窗）".to_string(),
            url: "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "adguard_chinese".to_string(),
            name: "AdGuard 中文广告规则".to_string(),
            url: "https://filters.adtidy.org/extension/ublock/filters/224.txt".to_string(),
            enabled: true,
            rule_count: 0,
            last_updated_ms: 0,
            etag: None,
            last_error: None,
            is_builtin: true,
        },
        FilterListSubscription {
            id: "fanboy_annoyance".to_string(),
            name: "Fanboy 烦人元素与弹窗".to_string(),
            url: "https://easylist.to/easylist/fanboy-annoyance.txt".to_string(),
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

static ADBLOCK_WRITE_LOCK: OnceLock<Mutex<()>> = OnceLock::new();
static ADBLOCK_TMP_SEQ: AtomicU64 = AtomicU64::new(1);

fn write_atomic(path: &Path, bytes: &[u8]) {
    use std::io::Write;
    let _guard = ADBLOCK_WRITE_LOCK.get_or_init(|| Mutex::new(())).lock();
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let seq = ADBLOCK_TMP_SEQ.fetch_add(1, Ordering::Relaxed);
    let tmp = PathBuf::from(format!("{}.{}.{}.tmp", path.display(), std::process::id(), seq));
    let write_ok = std::fs::File::create(&tmp).and_then(|mut f| {
        f.write_all(bytes)?;
        f.sync_all()
    });
    if write_ok.is_ok() {
        if std::fs::rename(&tmp, path).is_err() {
            let _ = std::fs::remove_file(&tmp);
        }
    } else {
        let _ = std::fs::remove_file(&tmp);
    }
}

fn save_subscriptions_meta(dir: &Path, subs: &[FilterListSubscription]) {
    if let Ok(json_bytes) = serde_json::to_vec_pretty(subs) {
        write_atomic(&dir.join("subscriptions.json"), &json_bytes);
    }
}

const MULTI_LABEL_PUBLIC_SUFFIXES: &[&str] = &[
    "co.uk", "org.uk", "ac.uk",
    "com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn",
    "co.jp", "ne.jp", "or.jp",
    "com.hk", "com.tw", "com.au", "co.kr", "com.sg", "com.my", "com.vn", "com.br",
    "github.io", "pages.dev", "vercel.app", "netlify.app", "appspot.com",
];

fn registrable_suffix(host: &str) -> String {
    let clean = host.trim().trim_end_matches('.').to_ascii_lowercase();
    let parts: Vec<&str> = clean.split('.').filter(|s| !s.is_empty()).collect();
    if parts.len() <= 2 {
        clean
    } else {
        let last_two = format!("{}.{}", parts[parts.len() - 2], parts[parts.len() - 1]);
        if parts.len() >= 3 && MULTI_LABEL_PUBLIC_SUFFIXES.contains(&last_two.as_str()) {
            format!("{}.{}", parts[parts.len() - 3], last_two)
        } else {
            last_two
        }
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

fn is_safe_css_selector(sel: &str) -> bool {
    let t = sel.trim();
    if t.len() < 2 || t.len() > 260 {
        return false;
    }
    let lower = t.to_ascii_lowercase();
    if lower.contains("+js(")
        || lower.contains(":-abp-")
        || lower.contains(":has-text(")
        || lower.contains(":matches-css")
        || lower.contains(":matches-attr(")
        || lower.contains(":matches-path(")
        || lower.contains(":min-text-length(")
        || lower.contains(":nth-ancestor(")
        || lower.contains(":upward(")
        || lower.contains(":xpath(")
        || lower.contains(":remove")
        || lower.contains(":style(")
        || lower.contains(":watch-attr(")
        || lower.contains(":others(")
        || t.contains('{')
        || t.contains('}')
        || t.contains('\r')
        || t.contains('\n')
    {
        return false;
    }
    let mut paren_depth = 0i32;
    let mut bracket_depth = 0i32;
    for ch in t.chars() {
        match ch {
            '(' => paren_depth += 1,
            ')' => {
                paren_depth -= 1;
                if paren_depth < 0 {
                    return false;
                }
            }
            '[' => bracket_depth += 1,
            ']' => {
                bracket_depth -= 1;
                if bracket_depth < 0 {
                    return false;
                }
            }
            _ => {}
        }
    }
    paren_depth == 0 && bracket_depth == 0
}

fn detect_filter_format(text: &str) -> FilterFormat {
    let mut sampled = 0usize;
    let mut hosts_like = 0usize;
    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('!') || line.starts_with('#') || line.starts_with('[') {
            continue;
        }
        sampled += 1;
        if line.starts_with("0.0.0.0 ")
            || line.starts_with("0.0.0.0\t")
            || line.starts_with("127.0.0.1 ")
            || line.starts_with("127.0.0.1\t")
            || line.starts_with("::1 ")
            || line.starts_with("::1\t")
        {
            hosts_like += 1;
        }
        if sampled >= 50 {
            break;
        }
    }
    if sampled >= 3 && hosts_like * 5 >= sampled * 3 {
        FilterFormat::Hosts
    } else {
        FilterFormat::Standard
    }
}

/// Converts inline `0.0.0.0 host` / `127.0.0.1 host` lines inside a mixed Standard list
/// into `||host^` rules so `adblock::FilterSet` in `Standard` mode handles both cleanly.
fn normalize_mixed_standard_list(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    for raw_line in text.lines() {
        let line = raw_line.trim();
        if let Some(rest) = line
            .strip_prefix("0.0.0.0")
            .or_else(|| line.strip_prefix("127.0.0.1"))
        {
            if rest.starts_with(char::is_whitespace) {
                let host = rest
                    .split('#')
                    .next()
                    .unwrap_or("")
                    .trim()
                    .to_ascii_lowercase();
                if looks_like_valid_host(&host) && host != "localhost" && !is_protected_cdn_host(&host) {
                    out.push_str("||");
                    out.push_str(&host);
                    out.push_str("^\n");
                    continue;
                }
            }
        }
        out.push_str(raw_line);
        out.push('\n');
    }
    out
}

/// Validates a downloaded filter subscription before persisting it to disk so HTML error pages,
/// captive portal pages, JSON blobs, or truncated junk never overwrite valid cached rules.
pub(crate) fn validate_filter_list_content(body: &str, is_builtin: bool) -> Result<i32, String> {
    let trimmed = body.trim_start_matches('\u{feff}').trim();
    if trimmed.is_empty() {
        return Err("规则内容为空".to_string());
    }

    let mut head_end = trimmed.len().min(1024);
    while head_end > 0 && !trimmed.is_char_boundary(head_end) {
        head_end -= 1;
    }
    let head_lower = trimmed[..head_end].to_ascii_lowercase();

    if head_lower.starts_with("<!doctype")
        || head_lower.starts_with("<html")
        || head_lower.starts_with("<head")
        || head_lower.starts_with("<body")
        || head_lower.starts_with("<?xml")
        || head_lower.contains("<html")
        || head_lower.contains("<title>")
        || head_lower.contains("<script")
    {
        return Err("订阅返回了 HTML/XML 页面而非过滤规则".to_string());
    }
    if head_lower.starts_with('{')
        || (head_lower.starts_with('[')
            && !head_lower.starts_with("[adblock")
            && !head_lower.starts_with("[ublock"))
    {
        return Err("订阅返回了 JSON 数据而非过滤规则".to_string());
    }

    let has_adblock_header =
        head_lower.contains("[adblock") || head_lower.contains("[ublock") || head_lower.contains("! title:");

    let format = detect_filter_format(trimmed);
    let opts = ParseOptions {
        format,
        ..ParseOptions::default()
    };

    let mut valid_rules = 0i32;
    let mut invalid_lines = 0i32;

    for raw_line in trimmed.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('!') || line.starts_with('[') {
            continue;
        }
        if matches!(format, FilterFormat::Hosts) && line.starts_with('#') {
            continue;
        }
        match parse_filter(line, false, opts) {
            Ok(ParsedLine::Network(_)) | Ok(ParsedLine::Cosmetic(_)) => {
                valid_rules += 1;
            }
            Err(_) => {
                invalid_lines += 1;
            }
        }
    }

    let min_rules = if is_builtin { 10 } else { 1 };
    if valid_rules < min_rules {
        return Err(format!("有效过滤规则过少 ({valid_rules} 条)，已保留本地缓存"));
    }
    if !has_adblock_header && valid_rules < 10 && invalid_lines > valid_rules.saturating_mul(4) {
        return Err("订阅内容格式异常，已保留本地缓存".to_string());
    }

    Ok(valid_rules)
}

fn build_baseline_filter_text() -> String {
    let mut text = String::with_capacity(4096);
    for h in BASELINE_BLOCKED_HOSTS {
        text.push_str("||");
        text.push_str(h);
        text.push_str("^\n");
    }
    for hint in FIRST_PARTY_AD_PATH_HINTS {
        text.push('*');
        text.push_str(hint);
        text.push_str("*\n");
    }
    for hint in THIRD_PARTY_PATH_HINTS {
        text.push('*');
        text.push_str(hint);
        text.push_str("*$third-party\n");
    }
    text
}

fn normalize_custom_rule_to_abp(raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() || trimmed.starts_with('!') {
        return None;
    }
    if trimmed.starts_with("||")
        || trimmed.starts_with("@@")
        || trimmed.starts_with('/')
        || trimmed.starts_with('*')
        || trimmed.contains("##")
        || trimmed.contains("#@#")
        || trimmed.contains("#?#")
        || trimmed.contains('$')
    {
        return Some(trimmed.to_string());
    }
    let lower = trimmed.to_ascii_lowercase();
    if looks_like_valid_host(&lower) {
        Some(format!("||{lower}^"))
    } else {
        Some(format!("*{lower}*"))
    }
}

fn compute_engine_cache_fingerprint(
    subs: &[FilterListSubscription],
    dir: &Path,
    custom_rules: &[String],
) -> String {
    let mut hasher = Sha256::new();
    hasher.update(b"kino-adblock-v2-0.13.7\n");
    for h in BASELINE_BLOCKED_HOSTS {
        hasher.update(h.as_bytes());
        hasher.update(b"\n");
    }
    for hint in FIRST_PARTY_AD_PATH_HINTS {
        hasher.update(hint.as_bytes());
        hasher.update(b"\n");
    }
    for hint in THIRD_PARTY_PATH_HINTS {
        hasher.update(hint.as_bytes());
        hasher.update(b"\n");
    }
    for sub in subs.iter().filter(|s| s.enabled) {
        hasher.update(b"sub:");
        hasher.update(sub.id.as_bytes());
        hasher.update(b":");
        let file_path = cache_file_for_sub(dir, &sub.id);
        if let Ok(meta) = std::fs::metadata(&file_path) {
            hasher.update(meta.len().to_le_bytes());
            let mtime_ns = meta
                .modified()
                .ok()
                .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
                .map(|d| d.as_nanos())
                .unwrap_or(0);
            hasher.update(mtime_ns.to_le_bytes());
        } else {
            hasher.update(b"missing");
        }
        hasher.update(b"\n");
    }
    for rule in custom_rules {
        hasher.update(b"custom:");
        hasher.update(rule.as_bytes());
        hasher.update(b"\n");
    }
    let digest = hasher.finalize();
    let mut hex = String::with_capacity(64);
    for b in digest {
        let _ = write!(&mut hex, "{b:02x}");
    }
    hex
}

fn compile_from_disk_and_baseline(
    subs: &[FilterListSubscription],
    storage_dir: Option<&Path>,
    custom_rules: &[String],
    bundle_version: u64,
) -> CompiledAdEngine {
    let fingerprint = storage_dir.map(|dir| compute_engine_cache_fingerprint(subs, dir, custom_rules));
    if let (Some(dir), Some(fp)) = (storage_dir, fingerprint.as_deref()) {
        let sha_path = dir.join("adblock_engine.sha256");
        let dat_path = dir.join("adblock_engine.dat");
        if let (Ok(saved_fp), Ok(dat_bytes)) = (
            std::fs::read_to_string(&sha_path),
            std::fs::read(&dat_path),
        ) {
            if saved_fp.trim() == fp {
                let mut engine = Engine::default();
                if engine.deserialize(&dat_bytes).is_ok() {
                    engine.use_resources(crate::scriptlets::builtin_scriptlet_resources());
                    return CompiledAdEngine {
                        engine,
                        bundle_version: bundle_version.max(1),
                        page_cosmetic_exceptions: RwLock::new(HashMap::new()),
                    };
                }
            }
        }
    }

    let mut filter_set = FilterSet::new(false);
    filter_set.add_filter_list(build_baseline_filter_text(), ParseOptions::default());

    if let Some(dir) = storage_dir {
        for sub in subs.iter().filter(|s| s.enabled) {
            let file_path = cache_file_for_sub(dir, &sub.id);
            if let Ok(content) = std::fs::read_to_string(&file_path) {
                let format = detect_filter_format(&content);
                if matches!(format, FilterFormat::Hosts) {
                    filter_set.add_filter_list(
                        content,
                        ParseOptions {
                            format: FilterFormat::Hosts,
                            ..ParseOptions::default()
                        },
                    );
                } else {
                    filter_set.add_filter_list(
                        normalize_mixed_standard_list(&content),
                        ParseOptions::default(),
                    );
                }
            }
        }
    }

    if !custom_rules.is_empty() {
        let mut custom_text = String::new();
        for rule in custom_rules {
            if let Some(abp_rule) = normalize_custom_rule_to_abp(rule) {
                custom_text.push_str(&abp_rule);
                custom_text.push('\n');
            }
        }
        if !custom_text.is_empty() {
            filter_set.add_filter_list(custom_text, ParseOptions::default());
        }
    }

    let mut engine = Engine::new_with_filter_set(filter_set);
    engine.use_resources(crate::scriptlets::builtin_scriptlet_resources());
    if let (Some(dir), Some(fp)) = (storage_dir, fingerprint.as_deref()) {
        let serialized = engine.serialize();
        if !serialized.is_empty() {
            write_atomic(&dir.join("adblock_engine.dat"), &serialized);
            write_atomic(&dir.join("adblock_engine.sha256"), fp.as_bytes());
        }
    }

    CompiledAdEngine {
        engine,
        bundle_version: bundle_version.max(1),
        page_cosmetic_exceptions: RwLock::new(HashMap::new()),
    }
}

pub fn add_custom_rules_internal(rules: Vec<String>) {
    let (subs_copy, dir_opt, normalized, next_ver) = {
        let Ok(mut guard) = ADBLOCK_STORE.write() else {
            return;
        };
        let mut normalized = Vec::with_capacity(rules.len());
        for r in rules {
            let trimmed = r.trim().to_string();
            if !trimmed.is_empty() && !normalized.iter().any(|x: &String| x.eq_ignore_ascii_case(&trimmed)) {
                normalized.push(trimmed);
            }
        }
        guard.custom_rules = normalized.clone();
        (
            guard.subscriptions.clone(),
            guard.storage_dir.clone(),
            normalized,
            guard.compiled.bundle_version + 1,
        )
    };

    let compiled = compile_from_disk_and_baseline(&subs_copy, dir_opt.as_deref(), &normalized, next_ver);
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.compiled = compiled;
    }
}

fn infer_request_type_from_url(url_lower: &str) -> &'static str {
    let clean = url_lower.split(['?', '#']).next().unwrap_or(url_lower);
    if clean.ends_with(".js") || clean.ends_with(".mjs") {
        "script"
    } else if clean.ends_with(".css") {
        "stylesheet"
    } else if clean.ends_with(".png")
        || clean.ends_with(".jpg")
        || clean.ends_with(".jpeg")
        || clean.ends_with(".gif")
        || clean.ends_with(".webp")
        || clean.ends_with(".avif")
        || clean.ends_with(".svg")
        || clean.ends_with(".ico")
    {
        "image"
    } else if clean.ends_with(".woff")
        || clean.ends_with(".woff2")
        || clean.ends_with(".ttf")
        || clean.ends_with(".otf")
    {
        "font"
    } else if clean.ends_with(".m3u8")
        || clean.ends_with(".mpd")
        || clean.ends_with(".mp4")
        || clean.ends_with(".webm")
        || clean.ends_with(".ts")
        || clean.ends_with(".m4s")
    {
        "media"
    } else if clean.ends_with(".html") || clean.ends_with(".htm") {
        "subdocument"
    } else if url_lower.starts_with("ws://") || url_lower.starts_with("wss://") {
        "websocket"
    } else {
        "other"
    }
}

fn normalize_request_type(raw: &str, url_lower: &str) -> &'static str {
    match raw.trim().to_ascii_lowercase().as_str() {
        "script" => "script",
        "image" => "image",
        "stylesheet" | "style" => "stylesheet",
        "iframe" | "frame" | "subdocument" | "sub_frame" => "subdocument",
        "document" | "main_frame" => "document",
        "font" => "font",
        "media" | "video" | "audio" => "media",
        "xmlhttprequest" | "xhr" | "fetch" | "empty" => "xmlhttprequest",
        "websocket" => "websocket",
        "ping" | "beacon" => "ping",
        "object" | "embed" => "object",
        _ => infer_request_type_from_url(url_lower),
    }
}

pub fn check_ad_request_internal(
    url: &str,
    page_url: &str,
    request_type: &str,
) -> AdBlockDecision {
    let Ok(parsed) = Url::parse(url) else {
        return AdBlockDecision {
            blocked: false,
            important: false,
            matched_exception: false,
        };
    };
    let scheme = parsed.scheme();
    if !matches!(scheme, "http" | "https" | "ws" | "wss") {
        return AdBlockDecision {
            blocked: false,
            important: false,
            matched_exception: false,
        };
    }
    let Some(host) = parsed.host_str() else {
        return AdBlockDecision {
            blocked: false,
            important: false,
            matched_exception: false,
        };
    };

    let host_lower = host.to_ascii_lowercase();
    let full_lower = url.to_ascii_lowercase();
    let is_media = is_media_stream_url(&full_lower);

    let effective_source = if page_url.trim().is_empty() {
        ""
    } else if page_url.contains("://") {
        page_url.trim()
    } else {
        ""
    };
    let source_owned;
    let source_url_str = if !effective_source.is_empty() {
        effective_source
    } else if !page_url.trim().is_empty() {
        source_owned = format!("https://{}/", page_url.trim());
        &source_owned
    } else {
        url
    };

    let page_host_lower = Url::parse(source_url_str)
        .ok()
        .and_then(|u| u.host_str().map(|h| h.to_ascii_lowercase()))
        .unwrap_or_default();

    let is_same_site = !page_host_lower.is_empty()
        && (host_lower == page_host_lower
            || host_lower.ends_with(&format!(".{page_host_lower}"))
            || page_host_lower.ends_with(&format!(".{host_lower}"))
            || registrable_suffix(&host_lower) == registrable_suffix(&page_host_lower));

    if is_same_site && is_media {
        return AdBlockDecision {
            blocked: false,
            important: false,
            matched_exception: false,
        };
    }

    let req_type = normalize_request_type(request_type, &full_lower);

    let Ok(guard) = ADBLOCK_STORE.read() else {
        return AdBlockDecision {
            blocked: false,
            important: false,
            matched_exception: false,
        };
    };

    if let Ok(req) = Request::new(url, source_url_str, req_type, "get") {
        let result = guard.compiled.engine.check_network_request(&req);
        let matched_exception = result.exception.is_some() && !result.important;
        if matched_exception {
            return AdBlockDecision {
                blocked: false,
                important: false,
                matched_exception: true,
            };
        }
        if result.should_block() {
            return AdBlockDecision {
                blocked: true,
                important: result.important,
                matched_exception: false,
            };
        }
    }

    if !is_same_site && !is_media && AD_SUBDOMAIN_PREFIXES.iter().any(|p| host_lower.starts_with(p)) {
        return AdBlockDecision {
            blocked: true,
            important: false,
            matched_exception: false,
        };
    }

    AdBlockDecision {
        blocked: false,
        important: false,
        matched_exception: false,
    }
}

fn cache_key_for_page(page_url: &str) -> String {
    if let Ok(parsed) = Url::parse(page_url) {
        if let Some(host) = parsed.host_str() {
            return format!("{}://{}", parsed.scheme(), host.to_ascii_lowercase());
        }
    }
    page_url.trim().to_ascii_lowercase()
}

pub fn get_cosmetic_resources_for_url_internal(page_url: &str) -> CosmeticPageResources {
    let trimmed = page_url.trim();
    if trimmed.is_empty() {
        return CosmeticPageResources {
            hide_selectors: Vec::new(),
            style_rules: Vec::new(),
            generichide: false,
        };
    }
    let normalized_url = if trimmed.contains("://") {
        trimmed.to_string()
    } else {
        format!("https://{trimmed}/")
    };

    let Ok(guard) = ADBLOCK_STORE.read() else {
        return CosmeticPageResources {
            hide_selectors: Vec::new(),
            style_rules: Vec::new(),
            generichide: false,
        };
    };

    let res = guard.compiled.engine.url_cosmetic_resources(&normalized_url);

    let key = cache_key_for_page(&normalized_url);
    if let Ok(mut cache) = guard.compiled.page_cosmetic_exceptions.write() {
        if cache.len() >= MAX_COSMETIC_PAGE_CACHE {
            if let Some(first_key) = cache.keys().next().cloned() {
                cache.remove(&first_key);
            }
        }
        cache.insert(key, (res.generichide, res.exceptions.clone()));
    }

    let mut hide_selectors: Vec<String> = res
        .hide_selectors
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| is_safe_css_selector(s))
        .collect();
    hide_selectors.sort();
    hide_selectors.dedup();
    hide_selectors.truncate(MAX_SITE_HIDE_SELECTORS);

    let mut style_rules = Vec::new();
    for raw_action in res.procedural_actions {
        if style_rules.len() >= MAX_STYLE_RULES {
            break;
        }
        if let Ok(parsed) = serde_json::from_str::<ProceduralOrActionFilter>(&raw_action) {
            if let Some((sel, style)) = parsed.as_css() {
                let sel_trim = sel.trim();
                let style_trim = style.trim();
                if is_safe_css_selector(sel_trim)
                    && !style_trim.is_empty()
                    && !style_trim.contains('{')
                    && !style_trim.contains('}')
                {
                    style_rules.push(format!("{sel_trim}{{{style_trim}}}"));
                }
            }
        }
    }

    CosmeticPageResources {
        hide_selectors,
        style_rules,
        generichide: res.generichide,
    }
}

pub fn get_injected_script_for_url_internal(page_url: &str) -> String {
    let trimmed = page_url.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let normalized_url = if trimmed.contains("://") {
        trimmed.to_string()
    } else {
        format!("https://{trimmed}/")
    };

    let Ok(guard) = ADBLOCK_STORE.read() else {
        return String::new();
    };

    let res = guard.compiled.engine.url_cosmetic_resources(&normalized_url);
    let script = res.injected_script.trim();
    if script.is_empty() || script.len() > MAX_INJECTED_SCRIPT_BYTES {
        return String::new();
    }
    script.to_string()
}

pub fn get_hidden_class_id_selectors_internal(
    page_url: &str,
    classes: &[String],
    ids: &[String],
) -> Vec<String> {
    if (classes.is_empty() && ids.is_empty()) || page_url.trim().is_empty() {
        return Vec::new();
    }
    let normalized_url = if page_url.contains("://") {
        page_url.trim().to_string()
    } else {
        format!("https://{}/", page_url.trim())
    };
    let key = cache_key_for_page(&normalized_url);

    let Ok(guard) = ADBLOCK_STORE.read() else {
        return Vec::new();
    };

    let cached_pair = guard
        .compiled
        .page_cosmetic_exceptions
        .read()
        .ok()
        .and_then(|c| c.get(&key).cloned());

    let (generichide, exceptions) = match cached_pair {
        Some(pair) => pair,
        None => {
            let res = guard.compiled.engine.url_cosmetic_resources(&normalized_url);
            let pair = (res.generichide, res.exceptions);
            if let Ok(mut cache) = guard.compiled.page_cosmetic_exceptions.write() {
                if cache.len() >= MAX_COSMETIC_PAGE_CACHE {
                    if let Some(first_key) = cache.keys().next().cloned() {
                        cache.remove(&first_key);
                    }
                }
                cache.insert(key, pair.clone());
            }
            pair
        }
    };

    if generichide {
        return Vec::new();
    }

    let raw = guard
        .compiled
        .engine
        .hidden_class_id_selectors(classes, ids, &exceptions);

    let mut out: Vec<String> = raw
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| is_safe_css_selector(s))
        .collect();
    out.sort();
    out.dedup();
    out.truncate(MAX_GENERIC_SELECTORS_PER_QUERY);
    out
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

    let (custom_rules_copy, next_ver) = ADBLOCK_STORE
        .read()
        .map(|g| (g.custom_rules.clone(), g.compiled.bundle_version + 1))
        .unwrap_or_else(|_| (Vec::new(), 1));
    let compiled = compile_from_disk_and_baseline(&subs, Some(&dir), &custom_rules_copy, next_ver);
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
    let (subs_copy, dir_opt, custom_rules, next_ver) = {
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
            guard.custom_rules.clone(),
            guard.compiled.bundle_version + 1,
        )
    };

    let compiled = compile_from_disk_and_baseline(&subs_copy, dir_opt.as_deref(), &custom_rules, next_ver);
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
    let (subs_copy, dir_opt, custom_rules, next_ver) = {
        let Ok(mut guard) = ADBLOCK_STORE.write() else {
            return Vec::new();
        };
        guard.subscriptions.retain(|s| s.id != id || s.is_builtin);
        (
            guard.subscriptions.clone(),
            guard.storage_dir.clone(),
            guard.custom_rules.clone(),
            guard.compiled.bundle_version + 1,
        )
    };
    if let Some(ref dir) = dir_opt {
        let _ = std::fs::remove_file(cache_file_for_sub(dir, id));
        save_subscriptions_meta(dir, &subs_copy);
    }
    let compiled = compile_from_disk_and_baseline(&subs_copy, dir_opt.as_deref(), &custom_rules, next_ver);
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        guard.compiled = compiled;
        return guard.subscriptions.clone();
    }
    subs_copy
}

fn is_disallowed_redirect_host(url: &Url) -> bool {
    let Some(host) = url.host_str() else {
        return true;
    };
    let lower = host.to_ascii_lowercase();
    if lower == "localhost"
        || lower.ends_with(".local")
        || lower.ends_with(".lan")
        || lower.ends_with(".internal")
        || lower.ends_with(".home")
    {
        return true;
    }
    if let Ok(ip) = lower.trim_matches(['[', ']']).parse::<IpAddr>() {
        return match ip {
            IpAddr::V4(v4) => {
                v4.is_loopback()
                    || v4.is_private()
                    || v4.is_link_local()
                    || v4.is_unspecified()
                    || v4.is_broadcast()
            }
            IpAddr::V6(v6) => v6.is_loopback() || v6.is_unspecified(),
        };
    }
    false
}

fn is_disallowed_content_type(content_type: &str) -> bool {
    let lower = content_type.to_ascii_lowercase();
    lower.contains("text/html")
        || lower.contains("application/xhtml")
        || lower.contains("application/json")
        || lower.contains("image/")
        || lower.contains("application/octet-stream")
}

async fn fetch_single_subscription(
    client: reqwest::Client,
    dir: PathBuf,
    mut sub: FilterListSubscription,
    force: bool,
    now: i64,
) -> (FilterListSubscription, bool) {
    if !sub.enabled {
        return (sub, false);
    }
    let cache_exists = cache_file_for_sub(&dir, &sub.id).exists();
    if !force
        && cache_exists
        && sub.last_updated_ms > 0
        && (now - sub.last_updated_ms) < AUTO_REFRESH_INTERVAL_MS
    {
        return (sub, false);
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
                return (sub, false);
            }
            if !resp.status().is_success() {
                sub.last_error = Some(format!("HTTP {status}"));
                return (sub, false);
            }
            let content_type = resp
                .headers()
                .get(CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("")
                .to_string();
            if is_disallowed_content_type(&content_type) {
                sub.last_error = Some(format!("响应类型异常 ({content_type})，已保留本地缓存"));
                return (sub, false);
            }
            if resp
                .content_length()
                .is_some_and(|len| len as usize > MAX_SUBSCRIPTION_BYTES)
            {
                sub.last_error = Some("规则文件过大，已保留本地缓存".to_string());
                return (sub, false);
            }
            let new_etag = resp
                .headers()
                .get(ETAG)
                .and_then(|v| v.to_str().ok())
                .map(str::to_string);
            match resp.text().await {
                Ok(body) => {
                    if body.len() > MAX_SUBSCRIPTION_BYTES {
                        sub.last_error = Some("规则文件过大，已保留本地缓存".to_string());
                        return (sub, false);
                    }
                    match validate_filter_list_content(&body, sub.is_builtin) {
                        Ok(count) => {
                            write_atomic(&cache_file_for_sub(&dir, &sub.id), body.as_bytes());
                            sub.rule_count = count;
                            sub.last_updated_ms = now_ms();
                            if new_etag.is_some() {
                                sub.etag = new_etag;
                            }
                            sub.last_error = None;
                            return (sub, true);
                        }
                        Err(reason) => {
                            sub.last_error = Some(reason);
                        }
                    }
                }
                Err(e) => sub.last_error = Some(e.to_string()),
            }
        }
        Err(e) => {
            sub.last_error = Some(e.to_string());
        }
    }
    (sub, false)
}

pub fn refresh_adblock_subscriptions_internal(force: bool) -> Vec<FilterListSubscription> {
    let (storage_dir, subs_snapshot) = {
        let Ok(guard) = ADBLOCK_STORE.read() else {
            return Vec::new();
        };
        (guard.storage_dir.clone(), guard.subscriptions.clone())
    };
    let Some(dir) = storage_dir else {
        return subs_snapshot;
    };

    let now = now_ms();
    let rt = match tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
    {
        Ok(r) => r,
        Err(_) => return subs_snapshot,
    };

    let redirect_policy = reqwest::redirect::Policy::custom(|attempt| {
        if attempt.previous().len() >= 3 {
            return attempt.error("Too many redirects for filter subscription");
        }
        let target = attempt.url();
        if target.scheme() != "https" {
            return attempt.error("Refusing non-HTTPS redirect for filter subscription");
        }
        if is_disallowed_redirect_host(target) {
            return attempt.error("Refusing private or local redirect host");
        }
        attempt.follow()
    });

    let client = match reqwest::Client::builder()
        .redirect(redirect_policy)
        .connect_timeout(Duration::from_secs(12))
        .read_timeout(Duration::from_secs(20))
        .user_agent("KinoBrowser-AdBlock/2.0")
        .build()
    {
        Ok(c) => c,
        Err(_) => return subs_snapshot,
    };

    let results = rt.block_on(join_all(subs_snapshot.into_iter().map(|sub| {
        fetch_single_subscription(client.clone(), dir.clone(), sub, force, now)
    })));
    let fetched_by_id: HashMap<String, (FilterListSubscription, bool)> = results
        .into_iter()
        .map(|(sub, changed)| (sub.id.clone(), (sub, changed)))
        .collect();

    // Merge fetched metadata into the latest store snapshot so concurrent user add/remove/toggle edits are preserved.
    let (merged_subs, latest_custom_rules, latest_ver, needs_recompile) = {
        let Ok(guard) = ADBLOCK_STORE.read() else {
            return Vec::new();
        };
        let mut any_changed = false;
        let merged: Vec<FilterListSubscription> = guard
            .subscriptions
            .iter()
            .map(|cur| {
                if let Some((fetched, changed)) = fetched_by_id.get(&cur.id) {
                    if *changed {
                        any_changed = true;
                    }
                    FilterListSubscription {
                        id: cur.id.clone(),
                        name: cur.name.clone(),
                        url: cur.url.clone(),
                        enabled: cur.enabled,
                        is_builtin: cur.is_builtin,
                        rule_count: if cur.enabled { fetched.rule_count } else { cur.rule_count },
                        last_updated_ms: fetched.last_updated_ms,
                        etag: fetched.etag.clone(),
                        last_error: fetched.last_error.clone(),
                    }
                } else {
                    cur.clone()
                }
            })
            .collect();
        (merged, guard.custom_rules.clone(), guard.compiled.bundle_version, any_changed)
    };

    let next_compiled = if needs_recompile {
        Some(compile_from_disk_and_baseline(
            &merged_subs,
            Some(&dir),
            &latest_custom_rules,
            latest_ver + 1,
        ))
    } else {
        None
    };

    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        // Re-apply onto current guard.subscriptions in case another edit arrived during compilation.
        let merged_by_id: HashMap<String, FilterListSubscription> = merged_subs
            .into_iter()
            .map(|s| (s.id.clone(), s))
            .collect();
        for cur in &mut guard.subscriptions {
            if let Some(m) = merged_by_id.get(&cur.id) {
                cur.rule_count = m.rule_count;
                cur.last_updated_ms = m.last_updated_ms;
                cur.etag = m.etag.clone();
                cur.last_error = m.last_error.clone();
            }
        }
        if let Some(c) = next_compiled {
            guard.compiled = c;
        }
        save_subscriptions_meta(&dir, &guard.subscriptions);
        return guard.subscriptions.clone();
    }
    Vec::new()
}

pub fn get_adblock_bundle_version_internal() -> u64 {
    ADBLOCK_STORE
        .read()
        .map(|g| g.compiled.bundle_version)
        .unwrap_or(1)
}

#[cfg(test)]
pub(crate) fn test_parse_rules(raw: &str) -> i32 {
    if let Ok(mut guard) = ADBLOCK_STORE.write() {
        let format = detect_filter_format(raw);
        let opts = ParseOptions {
            format,
            ..ParseOptions::default()
        };
        let count = raw
            .lines()
            .filter(|l| {
                let t = l.trim();
                !t.is_empty()
                    && !t.starts_with('!')
                    && !t.starts_with('[')
                    && !(matches!(format, FilterFormat::Hosts) && t.starts_with('#'))
                    && matches!(
                        parse_filter(t, false, opts),
                        Ok(ParsedLine::Network(_)) | Ok(ParsedLine::Cosmetic(_))
                    )
            })
            .count() as i32;

        let mut filter_set = FilterSet::new(false);
        filter_set.add_filter_list(build_baseline_filter_text(), ParseOptions::default());

        if matches!(format, FilterFormat::Hosts) {
            filter_set.add_filter_list(raw.to_string(), opts);
        } else {
            filter_set.add_filter_list(
                normalize_mixed_standard_list(raw),
                ParseOptions::default(),
            );
        }

        guard.compiled = CompiledAdEngine {
            engine: Engine::new_with_filter_set(filter_set),
            bundle_version: guard.compiled.bundle_version + 1,
            page_cosmetic_exceptions: RwLock::new(HashMap::new()),
        };
        return count;
    }
    0
}

#[cfg(test)]
mod adblock_psl_tests {
    use super::registrable_suffix;

    #[test]
    fn registrable_suffix_handles_multi_label_public_suffixes() {
        assert_eq!(registrable_suffix("a.co.uk"), "a.co.uk");
        assert_eq!(registrable_suffix("b.co.uk"), "b.co.uk");
        assert_ne!(registrable_suffix("a.co.uk"), registrable_suffix("b.co.uk"));
        assert_eq!(registrable_suffix("cdn.video.co.uk"), "video.co.uk");
        assert_eq!(registrable_suffix("sub.user.github.io"), "user.github.io");
    }
}
