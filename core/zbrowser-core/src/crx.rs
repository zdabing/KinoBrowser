use crate::error::CoreError;
use serde_json::{json, Value};
use std::fs;
use std::io::Cursor;
use std::path::Path;
use url::Url;
use zip::ZipArchive;

#[derive(Debug, Clone, uniffi::Record)]
pub struct ConvertedExtensionInfo {
    pub extension_id: String,
    pub name: String,
    pub version: String,
    pub description: String,
    pub unpacked_dir: String,
    pub default_popup: Option<String>,
    pub options_page: Option<String>,
}

fn read_u32_le(bytes: &[u8], offset: usize) -> Option<u32> {
    let slice = bytes.get(offset..offset + 4)?;
    Some(u32::from_le_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

fn extract_zip_slice(archive_bytes: &[u8]) -> Result<&[u8], CoreError> {
    if archive_bytes.starts_with(b"Cr24") {
        let version = read_u32_le(archive_bytes, 4).ok_or_else(|| CoreError::ParseError {
            detail: "Truncated CRX header".to_string(),
        })?;
        let zip_offset = match version {
            2 => {
                let pub_len = read_u32_le(archive_bytes, 8).ok_or_else(|| CoreError::ParseError {
                    detail: "Missing CRX2 pubkey length".to_string(),
                })? as usize;
                let sig_len = read_u32_le(archive_bytes, 12).ok_or_else(|| CoreError::ParseError {
                    detail: "Missing CRX2 signature length".to_string(),
                })? as usize;
                16usize
                    .checked_add(pub_len)
                    .and_then(|v| v.checked_add(sig_len))
                    .ok_or_else(|| CoreError::ParseError {
                        detail: "CRX2 header length overflow".to_string(),
                    })?
            }
            3 => {
                let header_size = read_u32_le(archive_bytes, 8).ok_or_else(|| CoreError::ParseError {
                    detail: "Missing CRX3 header size".to_string(),
                })? as usize;
                12usize
                    .checked_add(header_size)
                    .ok_or_else(|| CoreError::ParseError {
                        detail: "CRX3 header length overflow".to_string(),
                    })?
            }
            other => {
                return Err(CoreError::ParseError {
                    detail: format!("Unsupported CRX version: {other}"),
                });
            }
        };
        if zip_offset >= archive_bytes.len() {
            return Err(CoreError::ParseError {
                detail: "CRX header exceeds file size".to_string(),
            });
        }
        return Ok(&archive_bytes[zip_offset..]);
    }

    if archive_bytes.starts_with(b"PK\x03\x04") {
        return Ok(archive_bytes);
    }

    Err(CoreError::ParseError {
        detail: "Unrecognized extension archive (expected CRX2/CRX3/ZIP/XPI)".to_string(),
    })
}

fn sanitize_id_slug(raw: &str) -> String {
    let cleaned: String = raw
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() || c == '-' || c == '_' || c == '.' {
                c.to_ascii_lowercase()
            } else {
                '_'
            }
        })
        .collect();
    cleaned.trim_matches('_').to_string()
}

pub fn convert_crx_or_zip_to_gecko_dir(
    archive_bytes: &[u8],
    dest_root_dir: &str,
    hint_id: Option<&str>,
) -> Result<ConvertedExtensionInfo, CoreError> {
    let zip_bytes = extract_zip_slice(archive_bytes)?;
    let mut archive = ZipArchive::new(Cursor::new(zip_bytes)).map_err(|e| CoreError::ParseError {
        detail: format!("Failed to open extension ZIP: {e}"),
    })?;

    // Inspect manifest.json first to determine extension ID & metadata
    let manifest_raw = {
        let mut manifest_entry = archive.by_name("manifest.json").map_err(|_| CoreError::ParseError {
            detail: "Extension archive missing manifest.json".to_string(),
        })?;
        let mut text = String::new();
        std::io::Read::read_to_string(&mut manifest_entry, &mut text)?;
        text
    };

    let mut manifest: Value = serde_json::from_str(&manifest_raw).map_err(|e| CoreError::ParseError {
        detail: format!("Invalid manifest.json: {e}"),
    })?;

    let name = manifest
        .get("name")
        .and_then(Value::as_str)
        .unwrap_or("ZBrowser Extension")
        .to_string();
    let version = manifest
        .get("version")
        .and_then(Value::as_str)
        .unwrap_or("1.0.0")
        .to_string();
    let description = manifest
        .get("description")
        .and_then(Value::as_str)
        .unwrap_or("")
        .to_string();

    let existing_gecko_id = manifest
        .pointer("/browser_specific_settings/gecko/id")
        .and_then(Value::as_str)
        .or_else(|| manifest.pointer("/applications/gecko/id").and_then(Value::as_str))
        .map(str::to_string);

    let safe_slug = hint_id
        .map(sanitize_id_slug)
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| {
            let s = sanitize_id_slug(&name);
            if s.is_empty() {
                "ext".to_string()
            } else {
                s
            }
        });

    let extension_id = existing_gecko_id.unwrap_or_else(|| {
        if safe_slug.contains('@') {
            safe_slug.clone()
        } else {
            format!("{safe_slug}@zbrowser.ext")
        }
    });

    let dir_name = sanitize_id_slug(&extension_id);
    let target_dir = Path::new(dest_root_dir).join(dir_name);
    if target_dir.exists() {
        let _ = fs::remove_dir_all(&target_dir);
    }
    fs::create_dir_all(&target_dir)?;

    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|e| CoreError::ParseError {
            detail: format!("ZIP entry error: {e}"),
        })?;
        let Some(rel_path) = entry.enclosed_name() else {
            continue;
        };
        let out_path = target_dir.join(rel_path);
        if entry.is_dir() {
            fs::create_dir_all(&out_path)?;
        } else {
            if let Some(parent) = out_path.parent() {
                fs::create_dir_all(parent)?;
            }
            let mut out_file = fs::File::create(&out_path)?;
            std::io::copy(&mut entry, &mut out_file)?;
        }
    }

    // Patch manifest.json for GeckoView WebExtension compatibility
    if let Some(root_obj) = manifest.as_object_mut() {
        let bss = root_obj
            .entry("browser_specific_settings")
            .or_insert_with(|| json!({}));
        if let Some(bss_obj) = bss.as_object_mut() {
            let gecko = bss_obj.entry("gecko").or_insert_with(|| json!({}));
            if let Some(gecko_obj) = gecko.as_object_mut() {
                gecko_obj
                    .entry("id")
                    .or_insert_with(|| Value::String(extension_id.clone()));
            }
        }

        if let Some(bg_obj) = root_obj.get_mut("background").and_then(Value::as_object_mut) {
            if !bg_obj.contains_key("scripts") {
                if let Some(sw) = bg_obj.get("service_worker").and_then(Value::as_str).map(str::to_string) {
                    bg_obj.insert("scripts".to_string(), json!([sw]));
                }
            }
        }
    }

    let patched_json = serde_json::to_string_pretty(&manifest).map_err(|e| CoreError::ParseError {
        detail: format!("Failed to serialize manifest.json: {e}"),
    })?;
    fs::write(target_dir.join("manifest.json"), patched_json)?;

    let default_popup = manifest
        .pointer("/action/default_popup")
        .and_then(Value::as_str)
        .or_else(|| manifest.pointer("/browser_action/default_popup").and_then(Value::as_str))
        .map(str::to_string);

    let options_page = manifest
        .pointer("/options_ui/page")
        .and_then(Value::as_str)
        .or_else(|| manifest.get("options_page").and_then(Value::as_str))
        .map(str::to_string);

    Ok(ConvertedExtensionInfo {
        extension_id,
        name,
        version,
        description,
        unpacked_dir: target_dir.to_string_lossy().to_string(),
        default_popup,
        options_page,
    })
}

fn is_chrome_store_id(s: &str) -> bool {
    s.len() == 32 && s.chars().all(|c| ('a'..='p').contains(&c))
}

pub fn chrome_web_store_crx_url(store_url_or_id: &str) -> Result<String, CoreError> {
    let trimmed = store_url_or_id.trim();
    if is_chrome_store_id(trimmed) {
        return Ok(format!(
            "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=131.0.0.0&acceptformat=crx2,crx3&x=id%3D{trimmed}%26uc"
        ));
    }

    let parsed = Url::parse(trimmed)?;
    if let Some(seg) = parsed
        .path_segments()
        .and_then(|mut segs| segs.rfind(|s| is_chrome_store_id(s)))
    {
        return Ok(format!(
            "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=131.0.0.0&acceptformat=crx2,crx3&x=id%3D{seg}%26uc"
        ));
    }

    Err(CoreError::InvalidUrl {
        detail: "Could not find 32-char Chrome Web Store extension ID".to_string(),
    })
}
