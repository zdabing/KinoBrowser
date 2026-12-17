use std::collections::BTreeMap;

#[derive(Debug, Clone, uniffi::Record)]
pub struct BookmarkRecord {
    pub id: String,
    pub title: String,
    pub url: String,
    pub folder: String,
    pub created_at_ms: i64,
}

fn unescape_html(raw: &str) -> String {
    raw.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
}

fn escape_html(raw: &str) -> String {
    raw.replace('&', "&amp;")
        .replace('<', "&lt;")
        .replace('>', "&gt;")
        .replace('"', "&quot;")
}

fn extract_attr_ci(tag: &str, attr_name: &str) -> Option<String> {
    let lower = tag.to_ascii_lowercase();
    let needle_dq = format!("{}=\"", attr_name.to_ascii_lowercase());
    if let Some(pos) = lower.find(&needle_dq) {
        let start = pos + needle_dq.len();
        if let Some(end) = tag[start..].find('"') {
            return Some(unescape_html(&tag[start..start + end]));
        }
    }
    let needle_sq = format!("{}='", attr_name.to_ascii_lowercase());
    if let Some(pos) = lower.find(&needle_sq) {
        let start = pos + needle_sq.len();
        if let Some(end) = tag[start..].find('\'') {
            return Some(unescape_html(&tag[start..start + end]));
        }
    }
    None
}

pub fn parse_bookmarks_html_internal(html: &str) -> Vec<BookmarkRecord> {
    let mut out = Vec::new();
    let mut current_folder = "默认书签".to_string();
    let mut seq = 0i64;

    for raw_line in html.lines() {
        let line = raw_line.trim();
        let lower = line.to_ascii_lowercase();

        if let Some(h3_start) = lower.find("<h3") {
            if let Some(gt_rel) = line[h3_start..].find('>') {
                let text_start = h3_start + gt_rel + 1;
                if let Some(close_rel) = lower[text_start..].find("</h3>") {
                    let folder = unescape_html(line[text_start..text_start + close_rel].trim());
                    if !folder.is_empty() {
                        current_folder = folder;
                    }
                }
            }
        }

        if let Some(a_start) = lower.find("<a ") {
            if let Some(gt_rel) = line[a_start..].find('>') {
                let tag = &line[a_start..a_start + gt_rel];
                let text_start = a_start + gt_rel + 1;
                let title_raw = if let Some(close_rel) = lower[text_start..].find("</a>") {
                    &line[text_start..text_start + close_rel]
                } else {
                    ""
                };
                if let Some(href) = extract_attr_ci(tag, "href") {
                    let trimmed_href = href.trim();
                    if trimmed_href.starts_with("http://") || trimmed_href.starts_with("https://") {
                        let add_date_ms = extract_attr_ci(tag, "add_date")
                            .and_then(|v| v.parse::<i64>().ok())
                            .map(|secs| if secs < 1_000_000_000_000 { secs * 1000 } else { secs })
                            .unwrap_or(0);
                        let title = unescape_html(title_raw.trim());
                        seq += 1;
                        out.push(BookmarkRecord {
                            id: format!("imp_{seq}"),
                            title: if title.is_empty() {
                                trimmed_href.to_string()
                            } else {
                                title
                            },
                            url: trimmed_href.to_string(),
                            folder: current_folder.clone(),
                            created_at_ms: add_date_ms,
                        });
                    }
                }
            }
        }
    }

    out
}

pub fn export_bookmarks_html_internal(bookmarks: &[BookmarkRecord]) -> String {
    let mut grouped: BTreeMap<String, Vec<&BookmarkRecord>> = BTreeMap::new();
    for bm in bookmarks {
        let folder = if bm.folder.trim().is_empty() {
            "默认书签".to_string()
        } else {
            bm.folder.clone()
        };
        grouped.entry(folder).or_default().push(bm);
    }

    let mut sb = String::from(
        "<!DOCTYPE NETSCAPE-Bookmark-file-1>\n\
         <!-- This is an automatically generated file.\n\
              It will be read and overwritten.\n\
              DO NOT EDIT! -->\n\
         <META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n\
         <TITLE>Bookmarks</TITLE>\n\
         <H1>Bookmarks</H1>\n\
         <DL><p>\n",
    );

    for (folder, items) in grouped {
        sb.push_str(&format!(
            "    <DT><H3>{}</H3>\n    <DL><p>\n",
            escape_html(&folder)
        ));
        for bm in items {
            let add_sec = (bm.created_at_ms / 1000).max(0);
            sb.push_str(&format!(
                "        <DT><A HREF=\"{}\" ADD_DATE=\"{}\">{}</A>\n",
                escape_html(&bm.url),
                add_sec,
                escape_html(&bm.title)
            ));
        }
        sb.push_str("    </DL><p>\n");
    }
    sb.push_str("</DL><p>\n");
    sb
}
