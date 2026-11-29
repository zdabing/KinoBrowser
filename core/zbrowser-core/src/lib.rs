pub mod adblock;
pub mod backup;
pub mod bookmarks_html;
pub mod crx;
pub mod crypto;
pub mod dash;
pub mod downloader;
pub mod error;
pub mod hls;
pub mod token;

pub use adblock::FilterListSubscription;
pub use bookmarks_html::BookmarkRecord;
pub use crx::ConvertedExtensionInfo;
pub use dash::{DashRepresentation, ParsedDashManifest};
pub use downloader::{DownloadEngine, DownloadTaskSnapshot, DownloadTaskState, EnqueueMediaRequest};
pub use error::CoreError;
pub use hls::{MediaSegment, ParsedPlaylist, StreamVariant, SubtitleTrack};

uniffi::setup_scaffolding!();

#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_string()
}

#[uniffi::export]
pub fn parse_m3u8(base_url: String, content: String) -> Result<ParsedPlaylist, CoreError> {
    hls::parse_m3u8_internal(&base_url, &content)
}

#[uniffi::export]
pub fn parse_mpd(base_url: String, content: String) -> Result<ParsedDashManifest, CoreError> {
    dash::parse_mpd_internal(&base_url, &content)
}

#[uniffi::export]
pub fn patch_token_url(fresh_url: String, target_url: String) -> String {
    token::patch_token_url_internal(&fresh_url, &target_url)
}

#[uniffi::export]
pub fn decrypt_aes128_segment(
    ciphertext: Vec<u8>,
    key: Vec<u8>,
    iv_hex: Option<String>,
    media_sequence: i64,
) -> Result<Vec<u8>, CoreError> {
    crypto::decrypt_aes128_cbc_internal(&ciphertext, &key, iv_hex.as_deref(), media_sequence)
}

#[uniffi::export]
pub fn should_block_ad(url: String, page_host: String) -> bool {
    adblock::should_block_ad_internal(&url, &page_host)
}

#[uniffi::export]
pub fn add_ad_filter_rules(rules: Vec<String>) {
    adblock::add_custom_rules_internal(rules);
}

#[uniffi::export]
pub fn init_adblock_storage(storage_dir: String) -> Vec<FilterListSubscription> {
    adblock::init_adblock_storage_internal(&storage_dir)
}

#[uniffi::export]
pub fn list_adblock_subscriptions() -> Vec<FilterListSubscription> {
    adblock::list_adblock_subscriptions_internal()
}

#[uniffi::export]
pub fn set_adblock_subscription_enabled(id: String, enabled: bool) -> Vec<FilterListSubscription> {
    adblock::set_adblock_subscription_enabled_internal(&id, enabled)
}

#[uniffi::export]
pub fn add_adblock_subscription(
    name: String,
    url: String,
) -> Result<Vec<FilterListSubscription>, CoreError> {
    adblock::add_adblock_subscription_internal(&name, &url)
}

#[uniffi::export]
pub fn remove_adblock_subscription(id: String) -> Vec<FilterListSubscription> {
    adblock::remove_adblock_subscription_internal(&id)
}

#[uniffi::export]
pub fn refresh_adblock_subscriptions(force: bool) -> Vec<FilterListSubscription> {
    adblock::refresh_adblock_subscriptions_internal(force)
}

#[uniffi::export]
pub fn get_adblock_bundle_version() -> u64 {
    adblock::get_adblock_bundle_version_internal()
}

#[uniffi::export]
pub fn export_adblock_bundle_json() -> String {
    adblock::export_adblock_bundle_json_internal()
}

#[uniffi::export]
pub fn get_cosmetic_selectors_for_host(host: String) -> Vec<String> {
    adblock::get_cosmetic_selectors_for_host_internal(&host)
}

#[uniffi::export]
pub fn convert_extension_package(
    archive_bytes: Vec<u8>,
    dest_root_dir: String,
    hint_id: Option<String>,
) -> Result<ConvertedExtensionInfo, CoreError> {
    crx::convert_crx_or_zip_to_gecko_dir(&archive_bytes, &dest_root_dir, hint_id.as_deref())
}

#[uniffi::export]
pub fn resolve_chrome_crx_download_url(store_url_or_id: String) -> Result<String, CoreError> {
    crx::chrome_web_store_crx_url(&store_url_or_id)
}

#[uniffi::export]
pub fn encrypt_backup_payload(
    plaintext_json: String,
    passphrase: String,
) -> Result<Vec<u8>, CoreError> {
    backup::encrypt_backup_internal(&plaintext_json, &passphrase)
}

#[uniffi::export]
pub fn decrypt_backup_payload(
    encrypted_bytes: Vec<u8>,
    passphrase: String,
) -> Result<String, CoreError> {
    backup::decrypt_backup_internal(&encrypted_bytes, &passphrase)
}

#[uniffi::export]
pub fn parse_bookmarks_html(html: String) -> Vec<BookmarkRecord> {
    bookmarks_html::parse_bookmarks_html_internal(&html)
}

#[uniffi::export]
pub fn export_bookmarks_html(bookmarks: Vec<BookmarkRecord>) -> String {
    bookmarks_html::export_bookmarks_html_internal(&bookmarks)
}

#[cfg(test)]
mod tests {
    use super::*;
    use aes::Aes128;
    use cbc::Encryptor;
    use cipher::{block_padding::Pkcs7, BlockEncryptMut, KeyIvInit};
    use std::io::{Cursor, Write};
    use zip::write::SimpleFileOptions;

    #[test]
    fn parses_master_and_media_m3u8() {
        let master = r#"#EXTM3U
#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Chinese",LANGUAGE="zh",DEFAULT=YES,URI="subs/zh.vtt"
#EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2",FRAME-RATE=30.0
1080p/index.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=1800000,RESOLUTION=1280x720
720p/index.m3u8
"#;
        let parsed = parse_m3u8(
            "https://cdn.example.com/video/master.m3u8".to_string(),
            master.to_string(),
        )
        .unwrap();
        assert!(parsed.is_master);
        assert_eq!(parsed.variants.len(), 2);
        assert_eq!(parsed.variants[0].width, 1920);
        assert_eq!(parsed.variants[0].height, 1080);
        assert_eq!(
            parsed.variants[0].url,
            "https://cdn.example.com/video/1080p/index.m3u8"
        );
        assert_eq!(parsed.subtitles.len(), 1);
        assert!(parsed.subtitles[0].is_default);

        let media = r#"#EXTM3U
#EXT-X-TARGETDURATION:6
#EXT-X-MEDIA-SEQUENCE:10
#EXT-X-KEY:METHOD=AES-128,URI="enc.key",IV=0x0000000000000000000000000000000A
#EXTINF:5.5,
seg0.ts
#EXTINF:4.5,
seg1.ts
#EXT-X-ENDLIST
"#;
        let media_parsed = parse_m3u8(
            "https://cdn.example.com/video/1080p/index.m3u8".to_string(),
            media.to_string(),
        )
        .unwrap();
        assert!(!media_parsed.is_master);
        assert!(!media_parsed.is_live);
        assert_eq!(media_parsed.media_sequence, 10);
        assert_eq!(media_parsed.segments.len(), 2);
        assert!((media_parsed.total_duration_secs - 10.0).abs() < 0.001);
        assert_eq!(
            media_parsed.segments[0].key_uri.as_deref(),
            Some("https://cdn.example.com/video/1080p/enc.key")
        );
    }

    #[test]
    fn parses_dash_mpd_tracks_and_duration() {
        let mpd = r#"<?xml version="1.0" encoding="utf-8"?>
<MPD mediaPresentationDuration="PT1H2M30.5S">
  <Period>
    <AdaptationSet contentType="video" mimeType="video/mp4">
      <Representation id="1080p" bandwidth="4200000" width="1920" height="1080" codecs="avc1.640028">
        <BaseURL>video_1080.mp4</BaseURL>
      </Representation>
      <Representation id="720p" bandwidth="1800000" width="1280" height="720" codecs="avc1.4d401f">
        <BaseURL>video_720.mp4</BaseURL>
      </Representation>
    </AdaptationSet>
    <AdaptationSet contentType="audio" mimeType="audio/mp4">
      <Representation id="aud1" bandwidth="128000" codecs="mp4a.40.2">
        <BaseURL>audio_128.m4a</BaseURL>
      </Representation>
    </AdaptationSet>
  </Period>
</MPD>"#;
        let parsed = parse_mpd(
            "https://cdn.example.com/dash/manifest.mpd".to_string(),
            mpd.to_string(),
        )
        .unwrap();
        assert!((parsed.duration_secs - 3750.5).abs() < 0.01);
        assert_eq!(parsed.video_tracks.len(), 2);
        assert_eq!(parsed.audio_tracks.len(), 1);
        assert_eq!(
            parsed.video_tracks[0].url,
            "https://cdn.example.com/dash/video_1080.mp4"
        );
        assert_eq!(
            parsed.audio_tracks[0].url,
            "https://cdn.example.com/dash/audio_128.m4a"
        );
    }

    #[test]
    fn converts_crx3_and_patches_manifest_for_geckoview() {
        let mut zip_buf = Vec::new();
        {
            let mut zw = zip::ZipWriter::new(Cursor::new(&mut zip_buf));
            let opts = SimpleFileOptions::default();
            zw.start_file("manifest.json", opts).unwrap();
            zw.write_all(
                br#"{
                  "manifest_version": 3,
                  "name": "Demo Translator",
                  "version": "2.1.0",
                  "background": { "service_worker": "sw.js" },
                  "action": { "default_popup": "popup.html" }
                }"#,
            )
            .unwrap();
            zw.start_file("sw.js", opts).unwrap();
            zw.write_all(b"console.log('ok');").unwrap();
            zw.finish().unwrap();
        }

        let mut crx3 = Vec::new();
        crx3.extend_from_slice(b"Cr24");
        crx3.extend_from_slice(&3u32.to_le_bytes());
        crx3.extend_from_slice(&4u32.to_le_bytes());
        crx3.extend_from_slice(&[1, 2, 3, 4]);
        crx3.extend_from_slice(&zip_buf);

        let tmp = std::env::temp_dir().join("zbrowser_crx_test");
        let info = convert_extension_package(
            crx3,
            tmp.to_string_lossy().to_string(),
            Some("cjpalhdlnbpafiamejdnhcphjbkeiagm".to_string()),
        )
        .unwrap();

        assert_eq!(info.name, "Demo Translator");
        assert_eq!(info.extension_id, "cjpalhdlnbpafiamejdnhcphjbkeiagm@zbrowser.ext");
        assert_eq!(info.default_popup.as_deref(), Some("popup.html"));

        let patched = std::fs::read_to_string(
            std::path::Path::new(&info.unpacked_dir).join("manifest.json"),
        )
        .unwrap();
        assert!(patched.contains("browser_specific_settings"));
        assert!(patched.contains("\"scripts\""));
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn resolves_chrome_web_store_url() {
        let url = resolve_chrome_crx_download_url(
            "https://chromewebstore.google.com/detail/ublock-origin/cjpalhdlnbpafiamejdnhcphjbkeiagm"
                .to_string(),
        )
        .unwrap();
        assert!(url.contains("id%3Dcjpalhdlnbpafiamejdnhcphjbkeiagm%26uc"));
    }

    #[test]
    fn encrypted_backup_round_trip_and_wrong_passphrase() {
        let payload = r#"{"bookmarks":[{"title":"GitHub","url":"https://github.com"}]}"#.to_string();
        let encrypted = encrypt_backup_payload(payload.clone(), "StrongPass!2026".to_string()).unwrap();
        assert!(encrypted.starts_with(b"ZBK1"));

        let decrypted = decrypt_backup_payload(encrypted.clone(), "StrongPass!2026".to_string()).unwrap();
        assert_eq!(decrypted, payload);

        let wrong = decrypt_backup_payload(encrypted, "WrongPass".to_string());
        assert!(wrong.is_err());
    }

    #[test]
    fn netscape_bookmarks_html_round_trip() {
        let items = vec![
            BookmarkRecord {
                id: "1".to_string(),
                title: "GitHub & Code".to_string(),
                url: "https://github.com".to_string(),
                folder: "开发".to_string(),
                created_at_ms: 1700000000000,
            },
            BookmarkRecord {
                id: "2".to_string(),
                title: "YouTube".to_string(),
                url: "https://m.youtube.com".to_string(),
                folder: "视频".to_string(),
                created_at_ms: 1700000005000,
            },
        ];
        let html = export_bookmarks_html(items);
        let parsed = parse_bookmarks_html(html);
        assert_eq!(parsed.len(), 2);
        assert_eq!(parsed[0].title, "GitHub & Code");
        assert_eq!(parsed[0].folder, "开发");
        assert_eq!(parsed[1].url, "https://m.youtube.com");
    }

    #[test]
    fn aes128_cbc_decrypt_round_trip() {
        let key = b"0123456789abcdef";
        let iv = [0u8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 5];
        let plaintext = b"ZBrowser-HLS-TS-Payload-Check";
        let mut buf = vec![0u8; plaintext.len() + 16];
        buf[..plaintext.len()].copy_from_slice(plaintext);
        let ct = Encryptor::<Aes128>::new_from_slices(key, &iv)
            .unwrap()
            .encrypt_padded_mut::<Pkcs7>(&mut buf, plaintext.len())
            .unwrap()
            .to_vec();

        let decrypted = decrypt_aes128_segment(ct, key.to_vec(), None, 5).unwrap();
        assert_eq!(decrypted, plaintext);
    }

    #[test]
    fn patch_token_url_preserves_target_resolution_and_decodes_token_path() {
        let fresh = "https://cdn.example.com/720p/index.m3u8?token=NEW_TOK&expires=1799999999&token_path=%2Fvideo%2Fabc";
        let target = "https://cdn.example.com/1080p/index.m3u8?quality=high&token=OLD_TOK&expires=1700000000&token_path=/old";
        let patched = patch_token_url(fresh.to_string(), target.to_string());
        assert!(patched.starts_with("https://cdn.example.com/1080p/index.m3u8?"));
        assert!(patched.contains("quality=high"));
        assert!(patched.contains("token=NEW_TOK"));
        assert!(patched.contains("expires=1799999999"));
        assert!(!patched.contains("OLD_TOK"));
        assert!(!patched.contains("%252F"));
    }

    #[test]
    fn adblock_protects_first_party_and_blocks_known_ad_hosts() {
        assert!(!should_block_ad(
            "https://cdn.mysite.com/video/1080p.m3u8".to_string(),
            "mysite.com".to_string()
        ));
        assert!(should_block_ad(
            "https://googleads.g.doubleclick.net/pagead/ads".to_string(),
            "mysite.com".to_string()
        ));
    }

    #[test]
    fn adblock_passes_adblock_tester_matrix_without_false_positives() {
        let host = "adblock-tester.com".to_string();
        let blocked_cases = [
            "https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js",
            "https://an.yandex.ru/system/context.js",
            "https://www.googletagmanager.com/gtag/js?id=G-EPK7X69JWC",
            "https://static.hotjar.com/c/hotjar-1639117.js?sv=6",
            "https://mc.yandex.ru/metrika/tag.js",
            "https://js.sentry-cdn.com/98eefed2636036c3bdb8377b11ff28fe.min.js",
            "https://browser.sentry-cdn.com/7.81.1/bundle.tracing.replay.min.js",
            "https://d2wy8f7a9ursnm.cloudfront.net/v4/bugsnag.min.js",
            "https://ymatuhin.ru/ads/ads.js",
            "https://static.cloudflareinsights.com/beacon.min.js/v1",
            "https://adblock-tester.com/banners/pr_advertising_ads_banner.gif",
            "https://adblock-tester.com/banners/pr_advertising_ads_banner.png",
            "https://adblock-tester.com/banners/pr_advertising_ads_banner.swf?v=1",
        ];
        for url in blocked_cases {
            assert!(should_block_ad(url.to_string(), host.clone()), "expected blocked: {url}");
        }

        let allowed_cases = [
            ("https://adblock-tester.com/src.cd761dad.js", "adblock-tester.com"),
            ("https://cdn.libvio.io/video/master.m3u8", "libvio.io"),
            ("https://supjav.com/455086.html", "supjav.com"),
        ];
        for (url, page_host) in allowed_cases {
            assert!(!should_block_ad(url.to_string(), page_host.to_string()), "false positive: {url}");
        }
    }

    #[test]
    fn adblock_parses_abp_rules_and_cosmetic_selectors() {
        let count = adblock::test_parse_rules(
            r#"! Title: Test List
||tracker.example.org^$third-party
@@||safe.example.org^
@@||cloudfront.net/safe-asset.js
||googleapis.com^$third-party,domain=bad.example
0.0.0.0 bad.adnetwork.test
demo.site##.ad-box
demo.site##div:has(.ad)
"#,
        );
        assert!(count >= 4);
        assert!(should_block_ad(
            "https://sub.tracker.example.org/collect".to_string(),
            "demo.site".to_string()
        ));
        assert!(should_block_ad(
            "https://bad.adnetwork.test/banner.js".to_string(),
            "demo.site".to_string()
        ));
        assert!(!should_block_ad(
            "https://cdn.safe.example.org/player.js".to_string(),
            "demo.site".to_string()
        ));
        assert!(should_block_ad(
            "https://d2wy8f7a9ursnm.cloudfront.net/v4/bugsnag.min.js".to_string(),
            "adblock-tester.com".to_string()
        ));
        assert!(!should_block_ad(
            "https://ajax.googleapis.com/ajax/libs/jquery/3.7.1/jquery.min.js".to_string(),
            "example.org".to_string()
        ));
        let selectors = get_cosmetic_selectors_for_host("sub.demo.site".to_string());
        assert_eq!(selectors, vec![".ad-box".to_string()]);

        let bundle = export_adblock_bundle_json();
        assert!(bundle.contains("\"version\":"));
        assert!(bundle.contains("tracker.example.org"));
        assert!(bundle.contains("safe.example.org"));
    }

    #[test]
    fn relay_queue_and_attempt_tracking() {
        let engine = DownloadEngine::new().unwrap();
        let tmp = std::env::temp_dir().join("zbrowser_test_relay");
        engine
            .enqueue_media_task(EnqueueMediaRequest {
                task_id: "t1".to_string(),
                title: "Test Video".to_string(),
                page_url: "https://example.com/watch".to_string(),
                stream_url: "https://cdn.example.com/master.m3u8?token=1".to_string(),
                audio_url: None,
                subtitle_url: Some("https://cdn.example.com/subs/zh.vtt".to_string()),
                playlist_group: "Watch Later".to_string(),
                cache_dir: tmp.to_string_lossy().to_string(),
                output_path: tmp.join("out.mp4").to_string_lossy().to_string(),
                referer: "https://example.com/".to_string(),
                user_agent: "ZBrowser/1.0".to_string(),
                cookie: "".to_string(),
                concurrency: 4,
                total_bytes_estimate: 1024,
            })
            .unwrap();

        let snap = engine
            .mark_relay_needed("t1".to_string(), "HTTP 403".to_string())
            .unwrap();
        assert_eq!(snap.state, DownloadTaskState::Relaying);
        assert_eq!(engine.tasks_needing_relay().len(), 1);

        let resumed = engine
            .apply_relay_url(
                "t1".to_string(),
                "https://cdn.example.com/master.m3u8?token=2".to_string(),
            )
            .unwrap();
        assert_eq!(resumed.relay_attempts, 1);
        assert!(resumed.stream_url.contains("token=2"));
        assert!(engine.tasks_needing_relay().is_empty());
        let _ = engine.cancel_task("t1".to_string());
    }

    #[test]
    fn parses_hls_map_byterange_and_auth_inheritance() {
        let m3u8 = r#"#EXTM3U
#EXT-X-VERSION:7
#EXT-X-TARGETDURATION:4
#EXT-X-MAP:URI="init.mp4",BYTERANGE="720@0"
#EXTINF:4.0,
#EXT-X-BYTERANGE:1000@720
media.mp4
#EXTINF:4.0,
#EXT-X-BYTERANGE:1500
media.mp4
#EXT-X-ENDLIST
"#;
        let parsed = parse_m3u8(
            "https://cdn.example.com/v/list.m3u8?token=abc&expires=999".to_string(),
            m3u8.to_string(),
        )
        .unwrap();
        assert_eq!(
            parsed.init_segment_url.as_deref(),
            Some("https://cdn.example.com/v/init.mp4?token=abc&expires=999")
        );
        assert_eq!(parsed.init_byte_range.as_deref(), Some("720@0"));
        assert_eq!(parsed.segments.len(), 2);
        assert_eq!(
            parsed.segments[0].url,
            "https://cdn.example.com/v/media.mp4?token=abc&expires=999"
        );
        assert_eq!(parsed.segments[0].byte_range.as_deref(), Some("1000@720"));
        assert_eq!(parsed.segments[1].byte_range.as_deref(), Some("1500@1720"));
    }

    #[test]
    fn detects_ts_and_fmp4_containers() {
        let mut ts_buf = vec![0u8; 192];
        ts_buf[0] = 0x47;
        ts_buf[188] = 0x47;
        assert_eq!(downloader::detect_container_by_header(&ts_buf), "ts");

        let fmp4_buf = b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00";
        assert_eq!(downloader::detect_container_by_header(fmp4_buf), "fmp4");
        assert_eq!(
            downloader::detect_container_by_url("https://cdn.example.com/seg_01.m4s?tok=1"),
            "fmp4"
        );
    }

    #[test]
    fn persists_and_recovers_download_tasks_on_restart() {
        let db_dir = std::env::temp_dir().join("zbrowser_persist_test");
        let _ = std::fs::remove_dir_all(&db_dir);
        let cache_dir = db_dir.join("cache_t1");

        {
            let engine1 = DownloadEngine::new().unwrap();
            engine1
                .init_storage(db_dir.to_string_lossy().to_string())
                .unwrap();
            engine1
                .enqueue_media_task(EnqueueMediaRequest {
                    task_id: "persist-1".to_string(),
                    title: "Persist Demo".to_string(),
                    page_url: "https://example.com/watch".to_string(),
                    stream_url: "https://example.com/video.mp4".to_string(),
                    audio_url: None,
                    subtitle_url: None,
                    playlist_group: "默认".to_string(),
                    cache_dir: cache_dir.to_string_lossy().to_string(),
                    output_path: db_dir.join("out.mp4").to_string_lossy().to_string(),
                    referer: "https://example.com/".to_string(),
                    user_agent: "ZBrowser/1.0".to_string(),
                    cookie: "".to_string(),
                    concurrency: 4,
                    total_bytes_estimate: 2048,
                })
                .unwrap();
            engine1.mark_muxing("persist-1".to_string()).unwrap();
        }

        let engine2 = DownloadEngine::new().unwrap();
        let recovered = engine2
            .init_storage(db_dir.to_string_lossy().to_string())
            .unwrap();
        assert_eq!(recovered.len(), 1);
        assert_eq!(recovered[0].task_id, "persist-1");
        assert_eq!(recovered[0].state, DownloadTaskState::Paused);
        let _ = std::fs::remove_dir_all(&db_dir);
    }

    #[test]
    fn strips_fake_png_prefix_and_preserves_fmp4_and_clean_ts() {
        let mut disguised = vec![0x89u8, b'P', b'N', b'G', 0x0d, 0x0a, 0x1a, 0x0a];
        disguised.resize(70, 0xAA);
        for pkt in 0..4 {
            let mut ts_pkt = vec![0x11u8; 188];
            ts_pkt[0] = 0x47;
            ts_pkt[1] = pkt;
            disguised.extend_from_slice(&ts_pkt);
        }
        assert_eq!(downloader::detect_container_by_header(&disguised), "ts");
        let stripped = downloader::strip_disguised_ts_prefix(disguised);
        assert_eq!(stripped.len(), 4 * 188);
        assert_eq!(stripped[0], 0x47);
        assert_eq!(stripped[188], 0x47);

        let fmp4 = b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00mdat\x47\x00".to_vec();
        assert_eq!(downloader::detect_container_by_header(&fmp4), "fmp4");
        assert_eq!(downloader::strip_disguised_ts_prefix(fmp4.clone()), fmp4);

        let mut clean_ts = Vec::with_capacity(4 * 188);
        for _ in 0..4 {
            let mut pkt = vec![0x22u8; 188];
            pkt[0] = 0x47;
            clean_ts.extend_from_slice(&pkt);
        }
        assert_eq!(downloader::detect_container_by_header(&clean_ts), "ts");
        assert_eq!(
            downloader::strip_disguised_ts_prefix(clean_ts.clone()),
            clean_ts
        );
    }

    #[test]
    fn repairs_corrupted_first_ts_sync_byte_without_dropping_packet() {
        let mut flipped = Vec::with_capacity(4 * 188);
        for idx in 0..4u8 {
            let mut pkt = vec![0x33u8; 188];
            pkt[0] = if idx == 0 { 0x00 } else { 0x47 };
            pkt[1] = idx + 1;
            flipped.extend_from_slice(&pkt);
        }
        assert_eq!(downloader::detect_container_by_header(&flipped), "ts");
        let repaired = downloader::strip_disguised_ts_prefix(flipped);
        assert_eq!(repaired.len(), 4 * 188);
        assert_eq!(repaired[0], 0x47);
        assert_eq!(repaired[1], 1);
        assert_eq!(repaired[188], 0x47);
    }
}
