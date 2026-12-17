use crate::error::CoreError;
use url::Url;

#[derive(Debug, Clone, uniffi::Record)]
pub struct DashRepresentation {
    pub id: String,
    pub url: String,
    pub mime_type: String,
    pub codecs: String,
    pub width: i32,
    pub height: i32,
    pub bandwidth_bps: i64,
    pub is_audio: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ParsedDashManifest {
    pub duration_secs: f64,
    pub video_tracks: Vec<DashRepresentation>,
    pub audio_tracks: Vec<DashRepresentation>,
}

fn extract_attr(tag: &str, name: &str) -> Option<String> {
    let pattern_dq = format!("{name}=\"");
    if let Some(pos) = tag.find(&pattern_dq) {
        let rest = &tag[pos + pattern_dq.len()..];
        if let Some(end) = rest.find('"') {
            return Some(rest[..end].to_string());
        }
    }
    let pattern_sq = format!("{name}='");
    if let Some(pos) = tag.find(&pattern_sq) {
        let rest = &tag[pos + pattern_sq.len()..];
        if let Some(end) = rest.find('\'') {
            return Some(rest[..end].to_string());
        }
    }
    None
}

fn parse_iso8601_duration(raw: &str) -> f64 {
    let s = raw.trim();
    if !s.starts_with('P') {
        return 0.0;
    }
    let mut total = 0.0;
    let time_part = s.split('T').nth(1).unwrap_or("");
    let mut num_buf = String::new();
    for ch in time_part.chars() {
        if ch.is_ascii_digit() || ch == '.' {
            num_buf.push(ch);
        } else {
            let val = num_buf.parse::<f64>().unwrap_or(0.0);
            num_buf.clear();
            match ch {
                'H' | 'h' => total += val * 3600.0,
                'M' | 'm' => total += val * 60.0,
                'S' | 's' => total += val,
                _ => {}
            }
        }
    }
    total
}

fn extract_tag_inner<'a>(block: &'a str, tag_name: &str) -> Option<&'a str> {
    let open = format!("<{tag_name}");
    let close = format!("</{tag_name}>");
    let start = block.find(&open)?;
    let after_open = &block[start..];
    let gt = after_open.find('>')?;
    let content_start = start + gt + 1;
    let end = block[content_start..].find(&close)?;
    Some(block[content_start..content_start + end].trim())
}

pub fn parse_mpd_internal(base_url: &str, content: &str) -> Result<ParsedDashManifest, CoreError> {
    let base = Url::parse(base_url)?;
    let Some(mpd_start) = content.find("<MPD") else {
        return Err(CoreError::ParseError {
            detail: "Missing <MPD> root element".to_string(),
        });
    };

    let mpd_open_end = content[mpd_start..]
        .find('>')
        .map(|e| mpd_start + e)
        .unwrap_or(content.len());
    let mpd_header = &content[mpd_start..mpd_open_end];
    let duration_secs = extract_attr(mpd_header, "mediaPresentationDuration")
        .map(|d| parse_iso8601_duration(&d))
        .unwrap_or(0.0);

    let mpd_base_url = extract_tag_inner(content, "BaseURL")
        .and_then(|u| base.join(u).ok())
        .unwrap_or_else(|| base.clone());

    let mut video_tracks = Vec::new();
    let mut audio_tracks = Vec::new();

    let mut search_pos = 0usize;
    while let Some(as_rel) = content[search_pos..].find("<AdaptationSet") {
        let as_start = search_pos + as_rel;
        let as_end = content[as_start..]
            .find("</AdaptationSet>")
            .map(|e| as_start + e + "</AdaptationSet>".len())
            .unwrap_or(content.len());
        let as_block = &content[as_start..as_end];
        let as_header_end = as_block.find('>').unwrap_or(as_block.len());
        let as_header = &as_block[..as_header_end];

        let as_mime = extract_attr(as_header, "mimeType").unwrap_or_default();
        let as_content_type = extract_attr(as_header, "contentType").unwrap_or_default();
        let as_codecs = extract_attr(as_header, "codecs").unwrap_or_default();
        let as_base = extract_tag_inner(as_block, "BaseURL")
            .and_then(|u| mpd_base_url.join(u).ok())
            .unwrap_or_else(|| mpd_base_url.clone());

        let mut rep_pos = 0usize;
        while let Some(rep_rel) = as_block[rep_pos..].find("<Representation") {
            let rep_start = rep_pos + rep_rel;
            let rep_tag_end = as_block[rep_start..]
                .find('>')
                .map(|e| rep_start + e)
                .unwrap_or(as_block.len());
            let rep_header = &as_block[rep_start..rep_tag_end];
            let self_closing = rep_header.ends_with('/');
            let rep_end = if self_closing {
                rep_tag_end + 1
            } else {
                as_block[rep_start..]
                    .find("</Representation>")
                    .map(|e| rep_start + e + "</Representation>".len())
                    .unwrap_or(rep_tag_end + 1)
            };
            let rep_block = &as_block[rep_start..rep_end];

            let id = extract_attr(rep_header, "id")
                .unwrap_or_else(|| format!("rep_{}", video_tracks.len() + audio_tracks.len()));
            let mime_type = extract_attr(rep_header, "mimeType")
                .unwrap_or_else(|| as_mime.clone());
            let codecs = extract_attr(rep_header, "codecs")
                .unwrap_or_else(|| as_codecs.clone());
            let width = extract_attr(rep_header, "width")
                .and_then(|v| v.parse::<i32>().ok())
                .unwrap_or(0);
            let height = extract_attr(rep_header, "height")
                .and_then(|v| v.parse::<i32>().ok())
                .unwrap_or(0);
            let bandwidth_bps = extract_attr(rep_header, "bandwidth")
                .and_then(|v| v.parse::<i64>().ok())
                .unwrap_or(0);

            let resolved_url = extract_tag_inner(rep_block, "BaseURL")
                .and_then(|u| as_base.join(u).ok())
                .unwrap_or_else(|| as_base.clone())
                .to_string();

            let is_audio = as_content_type.eq_ignore_ascii_case("audio")
                || mime_type.to_ascii_lowercase().starts_with("audio/");

            let track = DashRepresentation {
                id,
                url: resolved_url,
                mime_type,
                codecs,
                width,
                height,
                bandwidth_bps,
                is_audio,
            };

            if is_audio {
                audio_tracks.push(track);
            } else {
                video_tracks.push(track);
            }

            rep_pos = rep_end;
        }

        search_pos = as_end;
    }

    video_tracks.sort_by(|a, b| b.height.cmp(&a.height).then(b.bandwidth_bps.cmp(&a.bandwidth_bps)));
    audio_tracks.sort_by_key(|a| std::cmp::Reverse(a.bandwidth_bps));

    Ok(ParsedDashManifest {
        duration_secs,
        video_tracks,
        audio_tracks,
    })
}
