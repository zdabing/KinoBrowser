use crate::error::CoreError;
use url::Url;

#[derive(Debug, Clone, uniffi::Record)]
pub struct StreamVariant {
    pub url: String,
    pub resolution: String,
    pub width: i32,
    pub height: i32,
    pub bandwidth_bps: i64,
    pub codecs: String,
    pub frame_rate: f64,
    pub estimated_bytes: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MediaSegment {
    pub index: i32,
    pub url: String,
    pub duration_secs: f64,
    pub key_uri: Option<String>,
    pub key_iv_hex: Option<String>,
    pub byte_range: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct SubtitleTrack {
    pub url: String,
    pub language: String,
    pub name: String,
    pub is_default: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ParsedPlaylist {
    pub is_master: bool,
    pub media_sequence: i64,
    pub target_duration_secs: f64,
    pub total_duration_secs: f64,
    pub is_live: bool,
    pub init_segment_url: Option<String>,
    pub init_byte_range: Option<String>,
    pub variants: Vec<StreamVariant>,
    pub segments: Vec<MediaSegment>,
    pub subtitles: Vec<SubtitleTrack>,
}

fn parse_attr_list(raw: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    let mut chars = raw.chars().peekable();
    while chars.peek().is_some() {
        while matches!(chars.peek(), Some(' ' | ',')) {
            chars.next();
        }
        let mut key = String::new();
        while let Some(&c) = chars.peek() {
            if c == '=' {
                chars.next();
                break;
            }
            key.push(c);
            chars.next();
        }
        let mut val = String::new();
        if matches!(chars.peek(), Some('"')) {
            chars.next();
            for c in chars.by_ref() {
                if c == '"' {
                    break;
                }
                val.push(c);
            }
        } else {
            while let Some(&c) = chars.peek() {
                if c == ',' {
                    break;
                }
                val.push(c);
                chars.next();
            }
        }
        let k = key.trim().to_uppercase();
        if !k.is_empty() {
            out.push((k, val.trim().to_string()));
        }
    }
    out
}

fn get_attr(attrs: &[(String, String)], key: &str) -> Option<String> {
    attrs
        .iter()
        .find(|(k, _)| k == key)
        .map(|(_, v)| v.clone())
}

fn has_auth_query_params(url: &Url) -> bool {
    url.query_pairs().any(|(k, _)| {
        matches!(
            k.to_ascii_lowercase().as_str(),
            "token"
                | "expires"
                | "token_path"
                | "vid"
                | "sign"
                | "sig"
                | "signature"
                | "auth_key"
                | "hdnts"
                | "policy"
                | "key-pair-id"
                | "x-amz-signature"
                | "x-amz-credential"
                | "x-amz-security-token"
                | "wssecret"
                | "wstime"
                | "txsecret"
                | "txtime"
                | "t"
                | "e"
                | "key"
                | "auth"
        )
    })
}

fn resolve_url(base: &Url, rel: &str) -> Result<String, CoreError> {
    let trimmed = rel.trim();
    let mut joined = base.join(trimmed)?;
    if !trimmed.contains('?')
        && joined.query().is_none()
        && joined.origin() == base.origin()
        && has_auth_query_params(base)
    {
        if let Some(q) = base.query() {
            joined.set_query(Some(q));
        }
    }
    Ok(joined.to_string())
}

fn normalize_byterange(
    raw: Option<String>,
    resolved_uri: &str,
    last_end: &mut std::collections::HashMap<String, u64>,
) -> Option<String> {
    let spec = raw?.trim().to_string();
    if spec.is_empty() {
        return None;
    }
    if let Some((len_s, off_s)) = spec.split_once('@') {
        let len = len_s.trim().parse::<u64>().ok()?;
        let off = off_s.trim().parse::<u64>().ok()?;
        last_end.insert(resolved_uri.to_string(), off.saturating_add(len));
        Some(format!("{len}@{off}"))
    } else {
        let len = spec.parse::<u64>().ok()?;
        let off = *last_end.get(resolved_uri).unwrap_or(&0);
        last_end.insert(resolved_uri.to_string(), off.saturating_add(len));
        Some(format!("{len}@{off}"))
    }
}

pub fn parse_m3u8_internal(base_url: &str, content: &str) -> Result<ParsedPlaylist, CoreError> {
    let base = Url::parse(base_url)?;
    let trimmed = content.trim();
    if !trimmed.contains("#EXTM3U") {
        return Err(CoreError::ParseError {
            detail: "Missing #EXTM3U header".to_string(),
        });
    }

    let mut is_master = false;
    let mut media_sequence: i64 = 0;
    let mut target_duration_secs: f64 = 0.0;
    let mut total_duration_secs: f64 = 0.0;
    let mut is_live = true;
    let mut init_segment_url: Option<String> = None;
    let mut init_byte_range: Option<String> = None;

    let mut variants = Vec::new();
    let mut segments = Vec::new();
    let mut subtitles = Vec::new();

    let mut pending_stream_inf: Option<Vec<(String, String)>> = None;
    let mut pending_extinf: Option<f64> = None;
    let mut pending_byterange: Option<String> = None;
    let mut current_key_uri: Option<String> = None;
    let mut current_key_iv: Option<String> = None;
    let mut seg_index: i32 = 0;
    let mut last_byterange_end: std::collections::HashMap<String, u64> =
        std::collections::HashMap::new();

    for raw_line in trimmed.lines() {
        let line = raw_line.trim();
        if line.is_empty() {
            continue;
        }

        if let Some(rest) = line.strip_prefix("#EXT-X-STREAM-INF:") {
            is_master = true;
            pending_stream_inf = Some(parse_attr_list(rest));
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-MEDIA:") {
            let attrs = parse_attr_list(rest);
            let media_type = get_attr(&attrs, "TYPE").unwrap_or_default().to_uppercase();
            if media_type == "SUBTITLES" {
                if let Some(uri) = get_attr(&attrs, "URI") {
                    subtitles.push(SubtitleTrack {
                        url: resolve_url(&base, &uri)?,
                        language: get_attr(&attrs, "LANGUAGE").unwrap_or_default(),
                        name: get_attr(&attrs, "NAME").unwrap_or_else(|| "Subtitles".to_string()),
                        is_default: get_attr(&attrs, "DEFAULT")
                            .map(|v| v.eq_ignore_ascii_case("YES"))
                            .unwrap_or(false),
                    });
                }
            }
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-MEDIA-SEQUENCE:") {
            media_sequence = rest.trim().parse::<i64>().unwrap_or(0);
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-TARGETDURATION:") {
            target_duration_secs = rest.trim().parse::<f64>().unwrap_or(0.0);
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-MAP:") {
            let attrs = parse_attr_list(rest);
            if let Some(uri) = get_attr(&attrs, "URI").filter(|s| !s.is_empty()) {
                let resolved_map = resolve_url(&base, &uri)?;
                init_byte_range = normalize_byterange(
                    get_attr(&attrs, "BYTERANGE"),
                    &resolved_map,
                    &mut last_byterange_end,
                );
                init_segment_url = Some(resolved_map);
            }
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-KEY:") {
            let attrs = parse_attr_list(rest);
            let method = get_attr(&attrs, "METHOD").unwrap_or_default().to_uppercase();
            if method == "NONE" {
                current_key_uri = None;
                current_key_iv = None;
            } else if method == "AES-128" {
                current_key_uri = match get_attr(&attrs, "URI") {
                    Some(u) => Some(resolve_url(&base, &u)?),
                    None => None,
                };
                current_key_iv = get_attr(&attrs, "IV");
            }
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXTINF:") {
            let dur_str = rest.split(',').next().unwrap_or("0").trim();
            pending_extinf = Some(dur_str.parse::<f64>().unwrap_or(0.0));
            continue;
        }
        if let Some(rest) = line.strip_prefix("#EXT-X-BYTERANGE:") {
            pending_byterange = Some(rest.trim().to_string());
            continue;
        }
        if line == "#EXT-X-ENDLIST" {
            is_live = false;
            continue;
        }
        if line.starts_with('#') {
            continue;
        }

        let resolved = resolve_url(&base, line)?;
        if let Some(attrs) = pending_stream_inf.take() {
            let bandwidth = get_attr(&attrs, "BANDWIDTH")
                .and_then(|v| v.parse::<i64>().ok())
                .unwrap_or(0);
            let resolution = get_attr(&attrs, "RESOLUTION").unwrap_or_default();
            let (width, height) = parse_resolution(&resolution);
            let codecs = get_attr(&attrs, "CODECS").unwrap_or_default();
            let frame_rate = get_attr(&attrs, "FRAME-RATE")
                .and_then(|v| v.parse::<f64>().ok())
                .unwrap_or(0.0);
            variants.push(StreamVariant {
                url: resolved,
                resolution: if resolution.is_empty() && height > 0 {
                    format!("{width}x{height}")
                } else {
                    resolution
                },
                width,
                height,
                bandwidth_bps: bandwidth,
                codecs,
                frame_rate,
                estimated_bytes: 0,
            });
        } else {
            let dur = pending_extinf.take().unwrap_or(0.0);
            total_duration_secs += dur;
            let byte_range = normalize_byterange(
                pending_byterange.take(),
                &resolved,
                &mut last_byterange_end,
            );
            segments.push(MediaSegment {
                index: seg_index,
                url: resolved,
                duration_secs: dur,
                key_uri: current_key_uri.clone(),
                key_iv_hex: current_key_iv.clone(),
                byte_range,
            });
            seg_index += 1;
        }
    }

    if !is_master && total_duration_secs <= 0.0 && !segments.is_empty() {
        total_duration_secs = segments.len() as f64 * target_duration_secs;
    }

    Ok(ParsedPlaylist {
        is_master,
        media_sequence,
        target_duration_secs,
        total_duration_secs,
        is_live: if is_master { false } else { is_live },
        init_segment_url,
        init_byte_range,
        variants,
        segments,
        subtitles,
    })
}

fn parse_resolution(res: &str) -> (i32, i32) {
    let mut parts = res.split(['x', 'X']);
    let w = parts
        .next()
        .and_then(|s| s.trim().parse::<i32>().ok())
        .unwrap_or(0);
    let h = parts
        .next()
        .and_then(|s| s.trim().parse::<i32>().ok())
        .unwrap_or(0);
    (w, h)
}
