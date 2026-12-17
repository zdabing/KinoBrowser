use url::Url;

const AUTH_PATH_HINTS: &[&str] = &[
    "/oauth",
    "/authorize",
    "/login",
    "/signin",
    "/sso",
    "/callback",
];

const AUTH_QUERY_KEYS: &[&str] = &[
    "redirect_uri",
    "code_challenge",
    "state",
    "oauth_token",
];

const SIGNED_QUERY_KEYS: &[&str] = &[
    "signature",
    "sig",
    "x-amz-signature",
    "x-goog-signature",
    "policy",
    "key-pair-id",
    "token",
    "expires",
    "auth_key",
    "sign",
];

const MEDIA_EXT_SUFFIXES: &[&str] = &[".m3u8", ".mpd", ".mp4", ".webm", ".ts", ".m4s"];

const GLOBAL_TRACKING_KEYS: &[&str] = &[
    "fbclid",
    "gclid",
    "gclsrc",
    "dclid",
    "gbraid",
    "wbraid",
    "msclkid",
    "yclid",
    "ysclid",
    "twclid",
    "ttclid",
    "li_fat_id",
    "mc_cid",
    "mc_eid",
    "igshid",
    "igsh",
    "_ga",
    "_gl",
    "_hsenc",
    "_hsmi",
    "hsctatracking",
    "mkt_tok",
    "vero_conv",
    "vero_id",
    "oly_anon_id",
    "oly_enc_id",
    "wickedid",
    "s_cid",
    "rb_clickid",
    "srsltid",
    "stm_source",
    "stm_medium",
    "stm_campaign",
    "stm_term",
    "stm_content",
    "ref_src",
    "ref_url",
    "hmb_campaign",
    "hmb_medium",
    "hmb_source",
    "pk_campaign",
    "pk_kwd",
    "pk_source",
    "pk_medium",
    "pk_content",
    "mtm_campaign",
    "mtm_kwd",
    "mtm_source",
    "mtm_medium",
    "mtm_content",
    "sc_cid",
    "icid",
];

const BILIBILI_KEYS: &[&str] = &[
    "spm_id_from",
    "from_spmid",
    "vd_source",
    "buvid",
    "share_source",
    "share_medium",
    "share_plat",
    "share_session_id",
    "share_tag",
    "share_times",
    "share_from",
    "bbid",
    "unique_k",
    "is_story_h5",
    "plat_id",
    "live_from",
    "seid",
    "bsource",
];

const YOUTUBE_KEYS: &[&str] = &["si", "pp", "feature", "kw"];
const SPOTIFY_KEYS: &[&str] = &["si", "nd", "dlsi"];

const ALIBABA_KEYS: &[&str] = &[
    "spm",
    "scm",
    "pvid",
    "algo_pvid",
    "algo_exp_id",
    "utparam",
    "bxsign",
    "ali_trackid",
    "ns",
    "abbucket",
    "xxc",
    "pricetid",
];

const JD_KEYS: &[&str] = &["cu", "ad_od", "gx", "gxd"];

const AMAZON_EXACT_KEYS: &[&str] = &[
    "tag",
    "linkcode",
    "linkid",
    "ref_",
    "qid",
    "spla",
    "dib",
    "dib_tag",
    "crid",
    "sprefix",
    "ascsubtag",
];

const XHS_KEYS: &[&str] = &[
    "xsec_source",
    "apptime",
    "share_id",
    "is_from_webapp",
    "sender_device",
];

const DOUYIN_KEYS: &[&str] = &[
    "share_id",
    "is_from_webapp",
    "sender_device",
    "previous_page",
    "enter_from",
];

const WEIBO_KEYS: &[&str] = &["from", "wm", "mark_id", "refer_flag"];

fn host_matches(host_lower: &str, domain: &str) -> bool {
    host_lower == domain || host_lower.ends_with(&format!(".{domain}"))
}

fn is_google_host(host_lower: &str) -> bool {
    if host_lower == "google.com" || host_lower.ends_with(".google.com") {
        return true;
    }
    if let Some(rest) = host_lower.strip_prefix("google.") {
        return !rest.is_empty() && rest.chars().all(|c| c.is_ascii_alphabetic() || c == '.');
    }
    host_lower.contains(".google.")
}

fn is_amazon_host(host_lower: &str) -> bool {
    host_lower.starts_with("amazon.") || host_lower.contains(".amazon.")
}

fn should_bypass_cleaning(parsed: &Url) -> bool {
    let scheme = parsed.scheme();
    if scheme != "http" && scheme != "https" {
        return true;
    }
    let path_lower = parsed.path().to_ascii_lowercase();
    if MEDIA_EXT_SUFFIXES.iter().any(|ext| path_lower.ends_with(ext)) {
        return true;
    }
    if AUTH_PATH_HINTS.iter().any(|hint| path_lower.contains(hint)) {
        return true;
    }
    for (k, _) in parsed.query_pairs() {
        let key_lower = k.to_ascii_lowercase();
        if AUTH_QUERY_KEYS.contains(&key_lower.as_str())
            || SIGNED_QUERY_KEYS.contains(&key_lower.as_str())
        {
            return true;
        }
    }
    false
}

fn try_unwrap_redirect(parsed: &Url) -> Option<String> {
    let host_lower = parsed.host_str()?.to_ascii_lowercase();
    let path_lower = parsed.path().to_ascii_lowercase();

    let target_keys: &[&str] = if is_google_host(&host_lower) && path_lower == "/url" {
        &["q", "url"]
    } else if (host_lower == "l.facebook.com" || host_lower == "lm.facebook.com")
        && path_lower == "/l.php"
    {
        &["u"]
    } else if matches!(
        host_lower.as_str(),
        "link.zhihu.com" | "link.juejin.cn" | "link.csdn.net" | "link.jianshu.com"
    ) {
        &["target", "t"]
    } else if host_lower == "out.reddit.com" {
        &["url"]
    } else if host_lower == "t.umblr.com" {
        &["z"]
    } else {
        return None;
    };

    for key in target_keys {
        for (k, v) in parsed.query_pairs() {
            if k.eq_ignore_ascii_case(key) {
                let candidate = v.trim();
                if candidate.starts_with("http://") || candidate.starts_with("https://") {
                    if let Ok(target_url) = Url::parse(candidate) {
                        return Some(target_url.into());
                    }
                }
            }
        }
    }
    None
}

fn should_strip_param(host_lower: &str, path_lower: &str, key_lower: &str) -> bool {
    if key_lower.starts_with("utm_") || GLOBAL_TRACKING_KEYS.contains(&key_lower) {
        return true;
    }

    if host_matches(host_lower, "bilibili.com") || host_matches(host_lower, "b23.tv") {
        if BILIBILI_KEYS.contains(&key_lower) {
            return true;
        }
        if key_lower == "mid" && path_lower.contains("/video/") {
            return true;
        }
    }

    if host_matches(host_lower, "youtube.com") || host_matches(host_lower, "youtu.be") {
        if YOUTUBE_KEYS.contains(&key_lower) {
            return true;
        }
    }

    if host_lower == "open.spotify.com" && SPOTIFY_KEYS.contains(&key_lower) {
        return true;
    }

    if (host_matches(host_lower, "taobao.com")
        || host_matches(host_lower, "tmall.com")
        || host_matches(host_lower, "aliexpress.com")
        || host_matches(host_lower, "1688.com"))
        && ALIBABA_KEYS.contains(&key_lower)
    {
        return true;
    }

    if host_matches(host_lower, "jd.com") && JD_KEYS.contains(&key_lower) {
        return true;
    }

    if is_amazon_host(host_lower)
        && (key_lower.starts_with("pf_rd_")
            || key_lower.starts_with("pd_rd_")
            || AMAZON_EXACT_KEYS.contains(&key_lower))
    {
        return true;
    }

    if host_matches(host_lower, "xiaohongshu.com") && XHS_KEYS.contains(&key_lower) {
        return true;
    }

    if (host_matches(host_lower, "douyin.com") || host_matches(host_lower, "iesdouyin.com"))
        && DOUYIN_KEYS.contains(&key_lower)
    {
        return true;
    }

    if (host_matches(host_lower, "weibo.com") || host_matches(host_lower, "weibo.cn"))
        && WEIBO_KEYS.contains(&key_lower)
    {
        return true;
    }

    false
}

/// Strips known tracking query parameters and unwraps pure-query redirect wrappers
/// without touching auth/OAuth flows or signed media URLs.
pub fn clean_tracking_url_internal(raw_url: &str) -> String {
    let Ok(parsed) = Url::parse(raw_url) else {
        return raw_url.to_string();
    };
    if should_bypass_cleaning(&parsed) {
        return raw_url.to_string();
    }

    let (working_url, unwrapped) = match try_unwrap_redirect(&parsed) {
        Some(target) => match Url::parse(&target) {
            Ok(next) => {
                if should_bypass_cleaning(&next) {
                    return target;
                }
                (next, true)
            }
            Err(_) => (parsed, false),
        },
        None => (parsed, false),
    };

    let host_lower = working_url
        .host_str()
        .unwrap_or("")
        .to_ascii_lowercase();
    let path_lower = working_url.path().to_ascii_lowercase();

    let mut kept_pairs: Vec<(String, String)> = Vec::new();
    let mut removed_any = false;
    for (k, v) in working_url.query_pairs() {
        let key_lower = k.to_ascii_lowercase();
        if should_strip_param(&host_lower, &path_lower, &key_lower) {
            removed_any = true;
        } else {
            kept_pairs.push((k.into_owned(), v.into_owned()));
        }
    }

    if !removed_any && !unwrapped {
        return raw_url.to_string();
    }
    if !removed_any && unwrapped {
        return working_url.into();
    }

    let mut rebuilt = working_url;
    if kept_pairs.is_empty() {
        rebuilt.set_query(None);
    } else {
        rebuilt.query_pairs_mut().clear().extend_pairs(kept_pairs);
    }
    rebuilt.into()
}
