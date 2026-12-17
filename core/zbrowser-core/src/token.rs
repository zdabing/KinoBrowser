use url::Url;

const AUTH_QUERY_KEYS: &[&str] = &[
    "token",
    "expires",
    "token_path",
    "sig",
    "signature",
    "exp",
    "hdnts",
    "key",
    "auth",
    "md5",
    "t",
    "e",
    "hash",
];

fn normalize_token_path_value(val: &str) -> String {
    if val.starts_with("%2f") || val.starts_with("%2F") {
        // Avoid double-encoding when query builder serializes it again.
        val.replace("%2F", "/").replace("%2f", "/")
    } else {
        val.to_string()
    }
}

/// Transfers updated authorization query parameters from `fresh_url` onto `target_url`
/// while preserving `target_url`'s path (resolution) and non-auth parameters.
pub fn patch_token_url_internal(fresh_url: &str, target_url: &str) -> String {
    let Ok(fresh) = Url::parse(fresh_url) else {
        return target_url.to_string();
    };
    let Ok(mut target) = Url::parse(target_url) else {
        return fresh_url.to_string();
    };

    let fresh_auth_params: Vec<(String, String)> = fresh
        .query_pairs()
        .filter(|(k, _)| {
            let lower = k.to_ascii_lowercase();
            AUTH_QUERY_KEYS.contains(&lower.as_str())
        })
        .map(|(k, v)| {
            let value = if k.eq_ignore_ascii_case("token_path") {
                normalize_token_path_value(&v)
            } else {
                v.into_owned()
            };
            (k.into_owned(), value)
        })
        .collect();

    if fresh_auth_params.is_empty() {
        return fresh_url.to_string();
    }

    let preserved_params: Vec<(String, String)> = target
        .query_pairs()
        .filter(|(k, _)| {
            let lower = k.to_ascii_lowercase();
            !AUTH_QUERY_KEYS.contains(&lower.as_str())
        })
        .map(|(k, v)| (k.into_owned(), v.into_owned()))
        .collect();

    {
        let mut pairs = target.query_pairs_mut();
        pairs.clear();
        for (k, v) in preserved_params {
            pairs.append_pair(&k, &v);
        }
        for (k, v) in fresh_auth_params {
            pairs.append_pair(&k, &v);
        }
    }

    target.to_string()
}

#[derive(Debug, Clone)]
pub struct TokenLeaseState {
    pub stream_url: String,
    pub expires_at_ms: i64,
}

impl TokenLeaseState {
    pub fn needs_refresh(&self, now_ms: i64, lead_ms: i64) -> bool {
        self.expires_at_ms > 0 && (self.expires_at_ms - now_ms) <= lead_ms
    }
}
