use crate::crypto::decrypt_aes128_cbc_internal;
use crate::error::CoreError;
use crate::hls::{parse_m3u8_internal, MediaSegment, ParsedPlaylist};
use crate::token::{patch_token_url_internal, TokenLeaseState};
use reqwest::header::{
    HeaderMap, HeaderValue, ACCEPT_ENCODING, AUTHORIZATION, COOKIE, IF_RANGE, LOCATION, RANGE,
    REFERER, USER_AGENT,
};
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncSeekExt, AsyncWriteExt};
use url::Url;

pub const MAX_RELAY_ATTEMPTS: i32 = 30;
const RELAY_COOLDOWN_MS: i64 = 3_000;
const SPEED_WINDOW_MS: i64 = 3_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DownloadTaskState {
    Queued,
    Downloading,
    RefreshingToken,
    Relaying,
    Muxing,
    Paused,
    Completed,
    Failed,
}

impl DownloadTaskState {
    fn as_str(self) -> &'static str {
        match self {
            Self::Queued => "queued",
            Self::Downloading => "downloading",
            Self::RefreshingToken => "refreshing_token",
            Self::Relaying => "relaying",
            Self::Muxing => "muxing",
            Self::Paused => "paused",
            Self::Completed => "completed",
            Self::Failed => "failed",
        }
    }

    fn from_persisted(raw: &str) -> Self {
        match raw {
            "completed" => Self::Completed,
            "failed" => Self::Failed,
            "queued" => Self::Queued,
            "paused" | "downloading" | "refreshing_token" | "relaying" | "muxing" => Self::Paused,
            _ => Self::Paused,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct DownloadTaskSnapshot {
    pub task_id: String,
    pub title: String,
    pub page_url: String,
    pub stream_url: String,
    pub audio_url: Option<String>,
    pub subtitle_url: Option<String>,
    pub audio_path: Option<String>,
    pub subtitle_path: Option<String>,
    pub playlist_group: String,
    pub state: DownloadTaskState,
    pub completed_segments: i32,
    pub total_segments: i32,
    pub failed_segments: i32,
    pub downloaded_bytes: i64,
    pub total_bytes_estimate: i64,
    pub speed_bytes_per_sec: i64,
    pub eta_seconds: i64,
    pub container_type: String,
    pub created_at_ms: i64,
    pub relay_attempts: i32,
    pub max_relay_attempts: i32,
    pub output_path: String,
    pub error_message: Option<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct EnqueueMediaRequest {
    pub task_id: String,
    pub title: String,
    pub page_url: String,
    pub stream_url: String,
    pub audio_url: Option<String>,
    pub subtitle_url: Option<String>,
    pub playlist_group: String,
    pub cache_dir: String,
    pub output_path: String,
    pub referer: String,
    pub user_agent: String,
    pub cookie: String,
    pub concurrency: i32,
    pub total_bytes_estimate: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct PersistedTask {
    task_id: String,
    title: String,
    page_url: String,
    stream_url: String,
    audio_url: Option<String>,
    subtitle_url: Option<String>,
    audio_path: Option<String>,
    subtitle_path: Option<String>,
    playlist_group: String,
    cache_dir: String,
    output_path: String,
    referer: String,
    user_agent: String,
    cookie: String,
    concurrency: i32,
    state: String,
    completed_segments: i32,
    total_segments: i32,
    failed_segments: i32,
    downloaded_bytes: i64,
    total_bytes_estimate: i64,
    container_type: String,
    created_at_ms: i64,
    #[serde(default)]
    relay_attempts: i32,
    error_message: Option<String>,
    segment_paths: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct DirectFileState {
    url: String,
    etag: Option<String>,
    last_modified: Option<String>,
    total: Option<u64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct SegmentStateRecord {
    index: i32,
    status: String,
    size: u64,
    error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
struct PlaybackSegmentEntry {
    index: i32,
    file: String,
    url: String,
    duration_secs: f64,
    byte_range: Option<String>,
    key_uri: Option<String>,
    key_iv_hex: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase")]
struct HlsPlaybackManifest {
    version: u32,
    media_sequence: i64,
    target_duration_secs: f64,
    is_live: bool,
    seg_ext: String,
    init_segment_file: Option<String>,
    init_segment_url: Option<String>,
    init_byte_range: Option<String>,
    keys_hex: HashMap<String, String>,
    segments: Vec<PlaybackSegmentEntry>,
}

fn bytes_to_hex(bytes: &[u8]) -> String {
    const HEX: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(bytes.len() * 2);
    for &b in bytes {
        out.push(HEX[(b >> 4) as usize] as char);
        out.push(HEX[(b & 0x0f) as usize] as char);
    }
    out
}

fn build_hls_playback_manifest(
    parsed: &ParsedPlaylist,
    seg_ext: &str,
    key_cache: &HashMap<String, Vec<u8>>,
) -> HlsPlaybackManifest {
    let keys_hex = key_cache
        .iter()
        .map(|(uri, bytes)| (uri.clone(), bytes_to_hex(bytes)))
        .collect();
    let segments = parsed
        .segments
        .iter()
        .map(|s| PlaybackSegmentEntry {
            index: s.index,
            file: format!("seg_{:06}.{seg_ext}", s.index),
            url: s.url.clone(),
            duration_secs: s.duration_secs,
            byte_range: s.byte_range.clone(),
            key_uri: s.key_uri.clone(),
            key_iv_hex: s.key_iv_hex.clone(),
        })
        .collect();
    HlsPlaybackManifest {
        version: 1,
        media_sequence: parsed.media_sequence,
        target_duration_secs: parsed.target_duration_secs,
        is_live: parsed.is_live,
        seg_ext: seg_ext.to_string(),
        init_segment_file: parsed.init_segment_url.as_ref().map(|_| "init.mp4".to_string()),
        init_segment_url: parsed.init_segment_url.clone(),
        init_byte_range: parsed.init_byte_range.clone(),
        keys_hex,
        segments,
    }
}

struct TaskInternal {
    task_id: String,
    title: String,
    page_url: String,
    stream_url: String,
    audio_url: Option<String>,
    subtitle_url: Option<String>,
    audio_path: Option<String>,
    subtitle_path: Option<String>,
    playlist_group: String,
    cache_dir: String,
    output_path: String,
    referer: String,
    user_agent: String,
    cookie: String,
    concurrency: i32,
    state: DownloadTaskState,
    completed_segments: i32,
    total_segments: i32,
    failed_segments: i32,
    downloaded_bytes: i64,
    total_bytes_estimate: i64,
    speed_bytes_per_sec: i64,
    eta_seconds: i64,
    container_type: String,
    created_at_ms: i64,
    relay_attempts: i32,
    last_relay_at_ms: i64,
    lease: TokenLeaseState,
    error_message: Option<String>,
    cancel_flag: Arc<AtomicBool>,
    is_running: bool,
    active_generation: u64,
    next_relay_after_ms: i64,
    segment_paths: Vec<String>,
}

impl TaskInternal {
    fn snapshot(&self) -> DownloadTaskSnapshot {
        DownloadTaskSnapshot {
            task_id: self.task_id.clone(),
            title: self.title.clone(),
            page_url: self.page_url.clone(),
            stream_url: self.stream_url.clone(),
            audio_url: self.audio_url.clone(),
            subtitle_url: self.subtitle_url.clone(),
            audio_path: self.audio_path.clone(),
            subtitle_path: self.subtitle_path.clone(),
            playlist_group: self.playlist_group.clone(),
            state: self.state,
            completed_segments: self.completed_segments,
            total_segments: self.total_segments,
            failed_segments: self.failed_segments,
            downloaded_bytes: self.downloaded_bytes,
            total_bytes_estimate: self.total_bytes_estimate,
            speed_bytes_per_sec: self.speed_bytes_per_sec,
            eta_seconds: self.eta_seconds,
            container_type: self.container_type.clone(),
            created_at_ms: self.created_at_ms,
            relay_attempts: self.relay_attempts,
            max_relay_attempts: MAX_RELAY_ATTEMPTS,
            output_path: self.output_path.clone(),
            error_message: self.error_message.clone(),
        }
    }

    fn to_persisted(&self) -> PersistedTask {
        PersistedTask {
            task_id: self.task_id.clone(),
            title: self.title.clone(),
            page_url: self.page_url.clone(),
            stream_url: self.stream_url.clone(),
            audio_url: self.audio_url.clone(),
            subtitle_url: self.subtitle_url.clone(),
            audio_path: self.audio_path.clone(),
            subtitle_path: self.subtitle_path.clone(),
            playlist_group: self.playlist_group.clone(),
            cache_dir: self.cache_dir.clone(),
            output_path: self.output_path.clone(),
            referer: self.referer.clone(),
            user_agent: self.user_agent.clone(),
            cookie: self.cookie.clone(),
            concurrency: self.concurrency,
            state: self.state.as_str().to_string(),
            completed_segments: self.completed_segments,
            total_segments: self.total_segments,
            failed_segments: self.failed_segments,
            downloaded_bytes: self.downloaded_bytes,
            total_bytes_estimate: self.total_bytes_estimate,
            container_type: self.container_type.clone(),
            created_at_ms: self.created_at_ms,
            relay_attempts: self.relay_attempts,
            error_message: self.error_message.clone(),
            segment_paths: self.segment_paths.clone(),
        }
    }

    fn from_persisted(p: PersistedTask) -> Self {
        Self {
            task_id: p.task_id,
            title: p.title,
            page_url: p.page_url,
            stream_url: p.stream_url.clone(),
            audio_url: p.audio_url,
            subtitle_url: p.subtitle_url,
            audio_path: p.audio_path,
            subtitle_path: p.subtitle_path,
            playlist_group: p.playlist_group,
            cache_dir: p.cache_dir,
            output_path: p.output_path,
            referer: p.referer,
            user_agent: p.user_agent,
            cookie: p.cookie,
            concurrency: p.concurrency.clamp(1, 24),
            state: DownloadTaskState::from_persisted(&p.state),
            completed_segments: p.completed_segments,
            total_segments: p.total_segments,
            failed_segments: p.failed_segments,
            downloaded_bytes: p.downloaded_bytes,
            total_bytes_estimate: p.total_bytes_estimate,
            speed_bytes_per_sec: 0,
            eta_seconds: 0,
            container_type: p.container_type,
            created_at_ms: p.created_at_ms,
            relay_attempts: p.relay_attempts.max(0),
            last_relay_at_ms: 0,
            lease: TokenLeaseState {
                stream_url: p.stream_url,
                expires_at_ms: 0,
            },
            error_message: p.error_message,
            cancel_flag: Arc::new(AtomicBool::new(false)),
            is_running: false,
            active_generation: 0,
            next_relay_after_ms: 0,
            segment_paths: p.segment_paths,
        }
    }
}

fn is_fmp4_header(buf: &[u8]) -> bool {
    if buf.len() < 8 {
        return false;
    }
    matches!(
        &buf[4..8],
        b"ftyp" | b"styp" | b"moov" | b"moof" | b"sidx" | b"ssix" | b"uuid" | b"free" | b"skip"
    )
}

pub fn find_ts_sync_offset(buf: &[u8]) -> Option<usize> {
    if is_fmp4_header(buf) {
        return None;
    }
    if buf.len() > 376 && buf[0] != 0x47 && buf[188] == 0x47 && buf[376] == 0x47 {
        return Some(0);
    }
    let limit = buf.len().min(65_536);
    for (i, &b) in buf.iter().enumerate().take(limit) {
        if b != 0x47 {
            continue;
        }
        let matched = if i + 564 < buf.len() {
            buf[i + 188] == 0x47 && buf[i + 376] == 0x47 && buf[i + 564] == 0x47
        } else if i + 376 < buf.len() {
            buf[i + 188] == 0x47 && buf[i + 376] == 0x47
        } else if i + 188 < buf.len() {
            buf[i + 188] == 0x47
        } else {
            i == 0 && buf.len() >= 4
        };
        if matched {
            return Some(i);
        }
    }
    None
}

pub fn strip_disguised_ts_prefix(mut bytes: Vec<u8>) -> Vec<u8> {
    if is_fmp4_header(&bytes) {
        return bytes;
    }
    if !bytes.is_empty()
        && bytes[0] != 0x47
        && bytes.len() > 376
        && bytes[188] == 0x47
        && bytes[376] == 0x47
    {
        bytes[0] = 0x47;
        let aligned = (bytes.len() / 188) * 188;
        bytes.truncate(aligned);
        return bytes;
    }
    if let Some(offset) = find_ts_sync_offset(&bytes) {
        let rem = bytes.len() - offset;
        let aligned = if rem >= 376 { (rem / 188) * 188 } else { rem };
        if offset > 0 || aligned != bytes.len() {
            return bytes[offset..offset + aligned].to_vec();
        }
    }
    bytes
}

pub fn detect_container_by_header(buf: &[u8]) -> &'static str {
    if is_fmp4_header(buf) {
        return "fmp4";
    }
    if find_ts_sync_offset(buf).is_some() {
        return "ts";
    }
    "unknown"
}

pub fn detect_container_by_url(url: &str) -> &'static str {
    let clean = url.split(['?', '#']).next().unwrap_or(url);
    let ext = Path::new(clean)
        .extension()
        .and_then(|s| s.to_str())
        .map(|s| s.to_ascii_lowercase());
    match ext.as_deref() {
        Some("m4s" | "m4v" | "m4a" | "cmfv" | "cmfa") => "fmp4",
        Some("mp4") => "mp4",
        Some("ts" | "m2ts" | "mts") => "ts",
        _ => "unknown",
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
        return clean;
    }
    let last_two = format!("{}.{}", parts[parts.len() - 2], parts[parts.len() - 1]);
    if parts.len() >= 3 && MULTI_LABEL_PUBLIC_SUFFIXES.contains(&last_two.as_str()) {
        format!("{}.{}", parts[parts.len() - 3], last_two)
    } else {
        last_two
    }
}

fn shares_cookie_scope(source_url: &str, target_url: &str) -> bool {
    let Ok(src) = Url::parse(source_url) else {
        return false;
    };
    let Ok(dst) = Url::parse(target_url) else {
        return false;
    };
    if src.origin() == dst.origin() {
        return true;
    }
    let Some(h1) = src.host_str() else {
        return false;
    };
    let Some(h2) = dst.host_str() else {
        return false;
    };
    registrable_suffix(h1) == registrable_suffix(h2)
}

fn build_scoped_headers(
    source_url: &str,
    target_url: &str,
    referer: &str,
    user_agent: &str,
    cookie: &str,
) -> HeaderMap {
    let mut headers = HeaderMap::new();
    if !referer.trim().is_empty() {
        if let Ok(val) = HeaderValue::from_str(referer.trim()) {
            headers.insert(REFERER, val);
        }
    }
    if !user_agent.trim().is_empty() {
        if let Ok(val) = HeaderValue::from_str(user_agent.trim()) {
            headers.insert(USER_AGENT, val);
        }
    }
    if !cookie.trim().is_empty() && shares_cookie_scope(source_url, target_url) {
        if let Ok(val) = HeaderValue::from_str(cookie.trim()) {
            headers.insert(COOKIE, val);
        }
    }
    headers
}

#[derive(Debug, Clone, Copy)]
struct ByteRangeSpec {
    length: u64,
    offset: u64,
}

fn parse_byte_range(raw: &str) -> Option<ByteRangeSpec> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let (len_s, off_s) = trimmed.split_once('@')?;
    let length = len_s.trim().parse::<u64>().ok()?;
    let offset = off_s.trim().parse::<u64>().ok()?;
    if length == 0 {
        return None;
    }
    Some(ByteRangeSpec { length, offset })
}

fn apply_range_header(base: &HeaderMap, range: Option<ByteRangeSpec>) -> HeaderMap {
    let mut out = base.clone();
    if let Some(r) = range {
        let end = r.offset.saturating_add(r.length).saturating_sub(1);
        if let Ok(val) = HeaderValue::from_str(&format!("bytes={}-{end}", r.offset)) {
            out.insert(RANGE, val);
        }
    }
    out
}

fn slice_if_needed(bytes: Vec<u8>, range: Option<ByteRangeSpec>, status_code: u16) -> Vec<u8> {
    if status_code != 200 {
        return bytes;
    }
    let Some(r) = range else {
        return bytes;
    };
    let start = r.offset as usize;
    if start >= bytes.len() {
        return bytes;
    }
    let end = start.saturating_add(r.length as usize).min(bytes.len());
    bytes[start..end].to_vec()
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

struct SpeedWindow {
    samples: Mutex<VecDeque<(i64, u64)>>,
}

impl SpeedWindow {
    fn new() -> Self {
        Self {
            samples: Mutex::new(VecDeque::from([(now_epoch_ms(), 0)])),
        }
    }

    fn compute_speed_bps(&self, total_network_bytes: u64) -> i64 {
        let now = now_epoch_ms();
        let Ok(mut smp) = self.samples.lock() else {
            return 0;
        };
        smp.push_back((now, total_network_bytes));
        while smp.len() > 2 && smp[1].0 < now - SPEED_WINDOW_MS {
            smp.pop_front();
        }
        let first = smp.front().copied().unwrap_or((now, total_network_bytes));
        let elapsed_ms = (now - first.0).max(1) as f64;
        let delta = total_network_bytes.saturating_sub(first.1) as f64;
        ((delta * 1000.0) / elapsed_ms).max(0.0) as i64
    }
}

static PERSIST_LOCK: OnceLock<Mutex<()>> = OnceLock::new();
static TMP_FILE_SEQ: AtomicU64 = AtomicU64::new(1);

fn write_json_atomic_locked<T: Serialize>(path: &Path, value: &T) {
    use std::io::Write;
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    let seq = TMP_FILE_SEQ.fetch_add(1, Ordering::Relaxed);
    let tmp = PathBuf::from(format!("{}.{}.{}.tmp", path.display(), std::process::id(), seq));
    if let Ok(bytes) = serde_json::to_vec(value) {
        let write_ok = std::fs::File::create(&tmp).and_then(|mut f| {
            f.write_all(&bytes)?;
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
}

fn write_json_atomic_sync<T: Serialize>(path: &Path, value: &T) {
    let _guard = PERSIST_LOCK.get_or_init(|| Mutex::new(())).lock();
    write_json_atomic_locked(path, value);
}

fn persist_tasks_atomic(
    storage_path: &Arc<RwLock<Option<PathBuf>>>,
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
) {
    let _guard = PERSIST_LOCK.get_or_init(|| Mutex::new(())).lock();
    let path_opt = storage_path.read().ok().and_then(|g| g.clone());
    let Some(path) = path_opt else {
        return;
    };
    let persisted: Vec<PersistedTask> = match tasks.read() {
        Ok(guard) => guard.values().map(TaskInternal::to_persisted).collect(),
        Err(_) => return,
    };
    write_json_atomic_locked(&path, &persisted);
}

#[derive(uniffi::Object)]
pub struct DownloadEngine {
    runtime: tokio::runtime::Runtime,
    client: reqwest::Client,
    tasks: Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: Arc<RwLock<Option<PathBuf>>>,
}

#[uniffi::export]
impl DownloadEngine {
    #[uniffi::constructor]
    pub fn new() -> Result<Self, CoreError> {
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .build()
            .map_err(|e| CoreError::IoError {
                detail: format!("Failed to build Tokio runtime: {e}"),
            })?;
        let client = reqwest::Client::builder()
            .redirect(reqwest::redirect::Policy::none())
            .read_timeout(Duration::from_secs(30))
            .connect_timeout(Duration::from_secs(15))
            .build()?;
        Ok(Self {
            runtime,
            client,
            tasks: Arc::new(RwLock::new(HashMap::new())),
            storage_path: Arc::new(RwLock::new(None)),
        })
    }

    pub fn init_storage(&self, storage_dir: String) -> Result<Vec<DownloadTaskSnapshot>, CoreError> {
        let dir = PathBuf::from(&storage_dir);
        std::fs::create_dir_all(&dir)?;
        let file_path = dir.join("tasks.json");
        {
            let mut sp = self.storage_path.write().map_err(|_| CoreError::IoError {
                detail: "Storage lock poisoned".to_string(),
            })?;
            *sp = Some(file_path.clone());
        }

        if file_path.exists() {
            match std::fs::read_to_string(&file_path) {
                Ok(raw) => match serde_json::from_str::<Vec<PersistedTask>>(&raw) {
                    Ok(records) => {
                        let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                            detail: "Task store lock poisoned".to_string(),
                        })?;
                        for rec in records {
                            guard.entry(rec.task_id.clone()).or_insert_with(|| {
                                TaskInternal::from_persisted(rec)
                            });
                        }
                    }
                    Err(_) => {
                        let backup = dir.join(format!("tasks.json.corrupt.{}", now_epoch_ms()));
                        let _ = std::fs::rename(&file_path, &backup);
                    }
                },
                Err(_) => {
                    let backup = dir.join(format!("tasks.json.corrupt.{}", now_epoch_ms()));
                    let _ = std::fs::rename(&file_path, &backup);
                }
            }
        }
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(self.list_tasks())
    }

    pub fn enqueue_media_task(
        &self,
        req: EnqueueMediaRequest,
    ) -> Result<DownloadTaskSnapshot, CoreError> {
        let EnqueueMediaRequest {
            task_id,
            title,
            page_url,
            stream_url,
            audio_url,
            subtitle_url,
            playlist_group,
            cache_dir,
            output_path,
            referer,
            user_agent,
            cookie,
            concurrency,
            total_bytes_estimate,
        } = req;
        std::fs::create_dir_all(&cache_dir)?;
        let initial_container = if stream_url.to_ascii_lowercase().contains(".m3u8") {
            "ts"
        } else {
            let detected = detect_container_by_url(&stream_url);
            if detected == "unknown" {
                "mp4"
            } else {
                detected
            }
        };
        let task = TaskInternal {
            task_id: task_id.clone(),
            title,
            page_url,
            stream_url: stream_url.clone(),
            audio_url: audio_url.filter(|s| !s.trim().is_empty()),
            subtitle_url: subtitle_url.filter(|s| !s.trim().is_empty()),
            audio_path: None,
            subtitle_path: None,
            playlist_group,
            cache_dir,
            output_path,
            referer,
            user_agent,
            cookie,
            concurrency: concurrency.clamp(1, 24),
            state: DownloadTaskState::Queued,
            completed_segments: 0,
            total_segments: 0,
            failed_segments: 0,
            downloaded_bytes: 0,
            total_bytes_estimate: total_bytes_estimate.max(0),
            speed_bytes_per_sec: 0,
            eta_seconds: 0,
            container_type: initial_container.to_string(),
            created_at_ms: now_epoch_ms(),
            relay_attempts: 0,
            last_relay_at_ms: 0,
            lease: TokenLeaseState {
                stream_url,
                expires_at_ms: 0,
            },
            error_message: None,
            cancel_flag: Arc::new(AtomicBool::new(false)),
            is_running: false,
            active_generation: 0,
            next_relay_after_ms: 0,
            segment_paths: Vec::new(),
        };
        let snap = task.snapshot();
        {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            guard.insert(task_id, task);
        }
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(snap)
    }

    pub fn start_or_resume_task(&self, task_id: String) -> Result<DownloadTaskSnapshot, CoreError> {
        let (
            generation,
            page_url,
            stream_url,
            audio_url,
            subtitle_url,
            cache_dir,
            output_path,
            referer,
            user_agent,
            cookie,
            concurrency,
            cancel_flag,
            snap,
        ) = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            if task.is_running && !task.cancel_flag.load(Ordering::SeqCst) {
                return Ok(task.snapshot());
            }
            let new_flag = Arc::new(AtomicBool::new(false));
            task.cancel_flag = Arc::clone(&new_flag);
            task.is_running = true;
            task.active_generation = task.active_generation.saturating_add(1);
            task.state = DownloadTaskState::Downloading;
            task.failed_segments = 0;
            task.error_message = None;
            (
                task.active_generation,
                task.page_url.clone(),
                task.stream_url.clone(),
                task.audio_url.clone(),
                task.subtitle_url.clone(),
                task.cache_dir.clone(),
                task.output_path.clone(),
                task.referer.clone(),
                task.user_agent.clone(),
                task.cookie.clone(),
                task.concurrency,
                new_flag,
                task.snapshot(),
            )
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);

        let tasks = Arc::clone(&self.tasks);
        let storage_path = Arc::clone(&self.storage_path);
        let client = self.client.clone();
        self.runtime.spawn(async move {
            run_download_job(
                client,
                tasks,
                storage_path,
                task_id,
                generation,
                page_url,
                stream_url,
                audio_url,
                subtitle_url,
                cache_dir,
                output_path,
                referer,
                user_agent,
                cookie,
                concurrency,
                cancel_flag,
            )
            .await;
        });

        Ok(snap)
    }

    pub fn retry_failed_segments(&self, task_id: String) -> Result<DownloadTaskSnapshot, CoreError> {
        {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            task.failed_segments = 0;
            task.error_message = None;
        }
        self.start_or_resume_task(task_id)
    }

    pub fn pause_task(&self, task_id: String) -> Result<DownloadTaskSnapshot, CoreError> {
        let snap = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            task.cancel_flag.store(true, Ordering::SeqCst);
            task.is_running = false;
            if task.state != DownloadTaskState::Completed {
                task.state = DownloadTaskState::Paused;
                task.speed_bytes_per_sec = 0;
                task.eta_seconds = 0;
            }
            task.snapshot()
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(snap)
    }

    pub fn cancel_task(&self, task_id: String) -> Result<(), CoreError> {
        let cache_dir = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let Some(task) = guard.remove(&task_id) else {
                return Err(CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                });
            };
            task.cancel_flag.store(true, Ordering::SeqCst);
            task.cache_dir
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        let _ = std::fs::remove_dir_all(cache_dir);
        Ok(())
    }

    pub fn update_task_token(
        &self,
        task_id: String,
        new_stream_url: String,
        expires_at_ms: i64,
    ) -> Result<DownloadTaskSnapshot, CoreError> {
        let snap = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            let patched = patch_token_url_internal(&new_stream_url, &task.stream_url);
            task.stream_url = patched.clone();
            task.lease = TokenLeaseState {
                stream_url: patched,
                expires_at_ms,
            };
            task.snapshot()
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(snap)
    }

    pub fn mark_relay_needed(
        &self,
        task_id: String,
        reason: String,
    ) -> Result<DownloadTaskSnapshot, CoreError> {
        let now_ms = now_epoch_ms();
        let res = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            task.cancel_flag.store(true, Ordering::SeqCst);
            task.is_running = false;
            if task.state == DownloadTaskState::Relaying {
                task.relay_attempts += 1;
                task.last_relay_at_ms = now_ms;
                if task.relay_attempts >= MAX_RELAY_ATTEMPTS {
                    task.state = DownloadTaskState::Failed;
                    task.error_message =
                        Some(format!("Relay limit exceeded ({MAX_RELAY_ATTEMPTS}): {reason}"));
                    task.eta_seconds = 0;
                    Err(CoreError::RelayLimitExceeded {
                        detail: task.error_message.clone().unwrap_or_default(),
                    })
                } else {
                    let shift = (task.relay_attempts - 1).clamp(0, 4) as u32;
                    let backoff_ms = (1_500i64 << shift).min(15_000);
                    task.next_relay_after_ms = now_ms + backoff_ms;
                    task.state = DownloadTaskState::Relaying;
                    task.speed_bytes_per_sec = 0;
                    task.eta_seconds = 0;
                    task.error_message = Some(reason);
                    Ok(task.snapshot())
                }
            } else if task.relay_attempts >= MAX_RELAY_ATTEMPTS {
                task.state = DownloadTaskState::Failed;
                task.error_message =
                    Some(format!("Relay limit exceeded ({MAX_RELAY_ATTEMPTS}): {reason}"));
                task.eta_seconds = 0;
                Err(CoreError::RelayLimitExceeded {
                    detail: task.error_message.clone().unwrap_or_default(),
                })
            } else {
                task.next_relay_after_ms = 0;
                task.state = DownloadTaskState::Relaying;
                task.speed_bytes_per_sec = 0;
                task.eta_seconds = 0;
                task.error_message = Some(reason);
                Ok(task.snapshot())
            }
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        res
    }

    pub fn apply_relay_url(
        &self,
        task_id: String,
        fresh_url: String,
    ) -> Result<DownloadTaskSnapshot, CoreError> {
        let wait_ms = {
            let now_ms = now_epoch_ms();
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;

            if task.relay_attempts >= MAX_RELAY_ATTEMPTS {
                task.state = DownloadTaskState::Failed;
                task.error_message = Some("Relay retry limit exceeded".to_string());
                task.eta_seconds = 0;
                drop(guard);
                persist_tasks_atomic(&self.storage_path, &self.tasks);
                return Err(CoreError::RelayLimitExceeded {
                    detail: "Relay retry limit exceeded".to_string(),
                });
            }

            let elapsed = now_ms - task.last_relay_at_ms;
            if task.last_relay_at_ms > 0 && (0..RELAY_COOLDOWN_MS).contains(&elapsed) {
                (RELAY_COOLDOWN_MS - elapsed) as u64
            } else {
                0
            }
        };

        if wait_ms > 0 {
            std::thread::sleep(Duration::from_millis(wait_ms.min(RELAY_COOLDOWN_MS as u64)));
        }

        {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;

            if task.relay_attempts >= MAX_RELAY_ATTEMPTS {
                task.state = DownloadTaskState::Failed;
                task.error_message = Some("Relay retry limit exceeded".to_string());
                task.eta_seconds = 0;
                drop(guard);
                persist_tasks_atomic(&self.storage_path, &self.tasks);
                return Err(CoreError::RelayLimitExceeded {
                    detail: "Relay retry limit exceeded".to_string(),
                });
            }

            task.relay_attempts += 1;
            task.last_relay_at_ms = now_epoch_ms();
            task.next_relay_after_ms = 0;
            task.stream_url = patch_token_url_internal(&fresh_url, &task.stream_url);
            task.lease.stream_url = task.stream_url.clone();
            task.error_message = None;
        }
        self.start_or_resume_task(task_id)
    }

    pub fn mark_muxing(&self, task_id: String) -> Result<DownloadTaskSnapshot, CoreError> {
        let snap = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            task.state = DownloadTaskState::Muxing;
            task.speed_bytes_per_sec = 0;
            task.eta_seconds = 0;
            task.snapshot()
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(snap)
    }

    pub fn mark_failed(&self, task_id: String, reason: String) -> Result<DownloadTaskSnapshot, CoreError> {
        let snap = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            task.state = DownloadTaskState::Failed;
            task.speed_bytes_per_sec = 0;
            task.eta_seconds = 0;
            task.error_message = Some(reason);
            task.snapshot()
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(snap)
    }

    pub fn mark_completed(
        &self,
        task_id: String,
        output_path: String,
    ) -> Result<DownloadTaskSnapshot, CoreError> {
        let snap = {
            let mut guard = self.tasks.write().map_err(|_| CoreError::IoError {
                detail: "Task store lock poisoned".to_string(),
            })?;
            let task = guard
                .get_mut(&task_id)
                .ok_or_else(|| CoreError::TaskNotFound {
                    detail: format!("Unknown task: {task_id}"),
                })?;
            task.state = DownloadTaskState::Completed;
            task.output_path = output_path;
            task.speed_bytes_per_sec = 0;
            task.eta_seconds = 0;
            task.failed_segments = 0;
            task.error_message = None;
            task.snapshot()
        };
        persist_tasks_atomic(&self.storage_path, &self.tasks);
        Ok(snap)
    }

    pub fn get_task_snapshot(&self, task_id: String) -> Result<DownloadTaskSnapshot, CoreError> {
        let guard = self.tasks.read().map_err(|_| CoreError::IoError {
            detail: "Task store lock poisoned".to_string(),
        })?;
        guard
            .get(&task_id)
            .map(TaskInternal::snapshot)
            .ok_or_else(|| CoreError::TaskNotFound {
                detail: format!("Unknown task: {task_id}"),
            })
    }

    pub fn list_tasks(&self) -> Vec<DownloadTaskSnapshot> {
        match self.tasks.read() {
            Ok(guard) => {
                let mut list: Vec<DownloadTaskSnapshot> =
                    guard.values().map(TaskInternal::snapshot).collect();
                list.sort_by_key(|a| std::cmp::Reverse(a.created_at_ms));
                list
            }
            Err(_) => Vec::new(),
        }
    }

    pub fn tasks_needing_relay(&self) -> Vec<DownloadTaskSnapshot> {
        let now_ms = now_epoch_ms();
        match self.tasks.read() {
            Ok(guard) => guard
                .values()
                .filter(|t| t.state == DownloadTaskState::Relaying && now_ms >= t.next_relay_after_ms)
                .map(TaskInternal::snapshot)
                .collect(),
            Err(_) => Vec::new(),
        }
    }

    pub fn completed_segment_paths(&self, task_id: String) -> Result<Vec<String>, CoreError> {
        let guard = self.tasks.read().map_err(|_| CoreError::IoError {
            detail: "Task store lock poisoned".to_string(),
        })?;
        let task = guard
            .get(&task_id)
            .ok_or_else(|| CoreError::TaskNotFound {
                detail: format!("Unknown task: {task_id}"),
            })?;
        Ok(task.segment_paths.clone())
    }
}

#[allow(clippy::too_many_arguments)]
async fn download_optional_subtitle(
    client: &reqwest::Client,
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    task_id: &str,
    subtitle_url: Option<&str>,
    cache_dir: &str,
    cred_source: &str,
    referer: &str,
    user_agent: &str,
    cookie: &str,
    cancel_flag: &AtomicBool,
) {
    let Some(sub_url) = subtitle_url else {
        return;
    };
    if sub_url.trim().is_empty() {
        return;
    }
    let hdrs = build_scoped_headers(cred_source, sub_url, referer, user_agent, cookie);
    if let Ok((bytes, _)) = fetch_bytes_checked(client, sub_url, &hdrs, cancel_flag, None).await {
        let ext = if sub_url.to_ascii_lowercase().contains(".srt") {
            "srt"
        } else {
            "vtt"
        };
        let sub_path = Path::new(cache_dir)
            .join(format!("subtitle.{ext}"))
            .to_string_lossy()
            .to_string();
        if tokio::fs::write(&sub_path, &bytes).await.is_ok() {
            if let Ok(mut guard) = tasks.write() {
                if let Some(t) = guard.get_mut(task_id) {
                    t.subtitle_path = Some(sub_path);
                }
            }
        }
    }
}

struct RunningGuard {
    tasks: Arc<RwLock<HashMap<String, TaskInternal>>>,
    task_id: String,
    generation: u64,
}

impl Drop for RunningGuard {
    fn drop(&mut self) {
        if let Ok(mut guard) = self.tasks.write() {
            if let Some(t) = guard.get_mut(&self.task_id) {
                if t.active_generation == self.generation {
                    t.is_running = false;
                }
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
async fn run_download_job(
    client: reqwest::Client,
    tasks: Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: Arc<RwLock<Option<PathBuf>>>,
    task_id: String,
    generation: u64,
    page_url: String,
    stream_url: String,
    audio_url: Option<String>,
    subtitle_url: Option<String>,
    cache_dir: String,
    output_path: String,
    referer: String,
    user_agent: String,
    cookie: String,
    concurrency: i32,
    cancel_flag: Arc<AtomicBool>,
) {
    let _running_guard = RunningGuard {
        tasks: Arc::clone(&tasks),
        task_id: task_id.clone(),
        generation,
    };
    let cred_source = if !page_url.trim().is_empty() {
        page_url.as_str()
    } else {
        stream_url.as_str()
    };

    download_optional_subtitle(
        &client,
        &tasks,
        &task_id,
        subtitle_url.as_deref(),
        &cache_dir,
        cred_source,
        &referer,
        &user_agent,
        &cookie,
        &cancel_flag,
    )
    .await;

    if !stream_url.to_ascii_lowercase().contains(".m3u8") {
        let fallback_playlist = download_direct_or_dash(
            &client,
            &tasks,
            &storage_path,
            &task_id,
            cred_source,
            &stream_url,
            audio_url.as_deref(),
            &cache_dir,
            &output_path,
            &referer,
            &user_agent,
            &cookie,
            &cancel_flag,
        )
        .await;
        if let Some(playlist_text) = fallback_playlist {
            download_hls_playlist(
                &client,
                &tasks,
                &storage_path,
                &task_id,
                cred_source,
                &stream_url,
                Some(playlist_text),
                &cache_dir,
                &referer,
                &user_agent,
                &cookie,
                concurrency,
                &cancel_flag,
            )
            .await;
        }
        return;
    }

    download_hls_playlist(
        &client,
        &tasks,
        &storage_path,
        &task_id,
        cred_source,
        &stream_url,
        None,
        &cache_dir,
        &referer,
        &user_agent,
        &cookie,
        concurrency,
        &cancel_flag,
    )
    .await;
}

#[allow(clippy::too_many_arguments)]
async fn download_hls_playlist(
    client: &reqwest::Client,
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: &Arc<RwLock<Option<PathBuf>>>,
    task_id: &str,
    cred_source: &str,
    stream_url: &str,
    prefetched_text: Option<String>,
    cache_dir: &str,
    referer: &str,
    user_agent: &str,
    cookie: &str,
    concurrency: i32,
    cancel_flag: &Arc<AtomicBool>,
) {
    let pre_cached: Option<(i32, String, Vec<String>)> = tasks.read().ok().and_then(|g| {
        let t = g.get(task_id)?;
        if t.total_segments > 0 && t.segment_paths.len() >= t.total_segments as usize {
            Some((t.total_segments, t.container_type.clone(), t.segment_paths.clone()))
        } else {
            None
        }
    });
    if let Some((total_segs, container, paths)) = pre_cached {
        let mut all_present = !paths.is_empty();
        let mut total_cached_bytes: i64 = 0;
        for p in &paths {
            match tokio::fs::metadata(p).await {
                Ok(m) if m.len() > 0 => total_cached_bytes += m.len() as i64,
                _ => {
                    all_present = false;
                    break;
                }
            }
        }
        if all_present {
            if let Ok(mut guard) = tasks.write() {
                if let Some(t) = guard.get_mut(task_id) {
                    t.completed_segments = total_segs;
                    t.failed_segments = 0;
                    t.downloaded_bytes = total_cached_bytes;
                }
            }
            let c = if container.is_empty() { "ts" } else { container.as_str() };
            transition_to_muxing(tasks, storage_path, task_id, c);
            return;
        }
    }

    let mut base_url = stream_url.to_string();
    let playlist_res = match prefetched_text {
        Some(txt) => txt,
        None => {
            let hdrs = build_scoped_headers(cred_source, &base_url, referer, user_agent, cookie);
            match fetch_text_checked(client, &base_url, &hdrs, cancel_flag).await {
                Ok((txt, final_url)) => {
                    base_url = final_url;
                    txt
                }
                Err(FetchOutcome::TokenRejected(status)) => {
                    trigger_relay_state(tasks, storage_path, task_id, format!("Playlist HTTP {status}"));
                    return;
                }
                Err(FetchOutcome::Other(msg)) => {
                    set_failed(tasks, storage_path, task_id, msg);
                    return;
                }
            }
        }
    };

    let mut parsed: ParsedPlaylist = match parse_m3u8_internal(&base_url, &playlist_res) {
        Ok(p) => p,
        Err(e) => {
            set_failed(tasks, storage_path, task_id, e.to_string());
            return;
        }
    };

    let mut depth = 0usize;
    while parsed.is_master {
        depth += 1;
        if depth > 5 {
            set_failed(tasks, storage_path, task_id, "播放列表嵌套过深".to_string());
            return;
        }
        let Some(best) = parsed
            .variants
            .iter()
            .max_by_key(|v| v.bandwidth_bps)
            .cloned()
        else {
            set_failed(tasks, storage_path, task_id, "Master playlist contains no variants".to_string());
            return;
        };
        let next_url = best.url.clone();
        let hdrs = build_scoped_headers(cred_source, &next_url, referer, user_agent, cookie);
        let (sub_text, final_sub_url) = match fetch_text_checked(client, &next_url, &hdrs, cancel_flag).await {
            Ok(pair) => pair,
            Err(FetchOutcome::TokenRejected(status)) => {
                trigger_relay_state(tasks, storage_path, task_id, format!("Variant playlist HTTP {status}"));
                return;
            }
            Err(FetchOutcome::Other(msg)) => {
                set_failed(tasks, storage_path, task_id, msg);
                return;
            }
        };
        base_url = final_sub_url;
        parsed = match parse_m3u8_internal(&base_url, &sub_text) {
            Ok(p) => p,
            Err(e) => {
                set_failed(tasks, storage_path, task_id, e.to_string());
                return;
            }
        };
    }

    if parsed.segments.is_empty() {
        set_failed(tasks, storage_path, task_id, "Playlist has zero media segments".to_string());
        return;
    }

    let seg_ext = if parsed.init_segment_url.is_some()
        || parsed
            .segments
            .first()
            .is_some_and(|s| detect_container_by_url(&s.url) == "fmp4")
    {
        "m4s"
    } else {
        "ts"
    };

    let mut key_cache: HashMap<String, Vec<u8>> = HashMap::new();
    for seg in &parsed.segments {
        if cancel_flag.load(Ordering::SeqCst) {
            return;
        }
        if let Some(key_uri) = &seg.key_uri {
            if !key_cache.contains_key(key_uri) {
                let hdrs = build_scoped_headers(cred_source, key_uri, referer, user_agent, cookie);
                match fetch_bytes_checked(client, key_uri, &hdrs, cancel_flag, None).await {
                    Ok((bytes, _)) => {
                        if bytes.len() != 16 {
                            set_failed(
                                tasks,
                                storage_path,
                                task_id,
                                "AES-128 密钥长度无效，请检查 Referer 或 Cookie".to_string(),
                            );
                            return;
                        }
                        key_cache.insert(key_uri.clone(), bytes);
                    }
                    Err(FetchOutcome::TokenRejected(status)) => {
                        trigger_relay_state(tasks, storage_path, task_id, format!("Key HTTP {status}"));
                        return;
                    }
                    Err(FetchOutcome::Other(msg)) => {
                        set_failed(tasks, storage_path, task_id, msg);
                        return;
                    }
                }
            }
        }
    }

    let mut all_segment_paths: Vec<String> = Vec::with_capacity(parsed.segments.len() + 1);
    let mut detected_container = if seg_ext == "m4s" { "fmp4" } else { "ts" };
    let mut init_bytes_size: i64 = 0;

    if let Some(ref init_url) = parsed.init_segment_url {
        let init_path = Path::new(cache_dir).join("init.mp4");
        if let Ok(meta) = tokio::fs::metadata(&init_path).await {
            if meta.len() > 0 {
                init_bytes_size = meta.len() as i64;
                all_segment_paths.push(init_path.to_string_lossy().to_string());
                detected_container = "fmp4";
            }
        }
        if init_bytes_size == 0 {
            let init_range = parsed.init_byte_range.as_deref().and_then(parse_byte_range);
            let hdrs = apply_range_header(
                &build_scoped_headers(cred_source, init_url, referer, user_agent, cookie),
                init_range,
            );
            match fetch_bytes_checked(client, init_url, &hdrs, cancel_flag, None).await {
                Ok((raw_bytes, status_code)) => {
                    let sliced = slice_if_needed(raw_bytes, init_range, status_code);
                    let magic = detect_container_by_header(&sliced);
                    let final_init = if magic == "fmp4" || magic == "ts" {
                        sliced
                    } else if let Some(key_uri) =
                        parsed.segments.first().and_then(|s| s.key_uri.as_ref())
                    {
                        if let Some(key) = key_cache.get(key_uri) {
                            let iv_hex = parsed.segments.first().and_then(|s| s.key_iv_hex.as_deref());
                            decrypt_aes128_cbc_internal(&sliced, key, iv_hex, parsed.media_sequence)
                                .unwrap_or(sliced)
                        } else {
                            sliced
                        }
                    } else {
                        sliced
                    };
                    if detect_container_by_header(&final_init) == "fmp4" {
                        detected_container = "fmp4";
                    }
                    let tmp_init = Path::new(cache_dir).join("init.mp4.part");
                    if tokio::fs::write(&tmp_init, &final_init).await.is_ok()
                        && tokio::fs::rename(&tmp_init, &init_path).await.is_ok()
                    {
                        init_bytes_size = final_init.len() as i64;
                        all_segment_paths.push(init_path.to_string_lossy().to_string());
                    }
                }
                Err(FetchOutcome::TokenRejected(status)) => {
                    trigger_relay_state(tasks, storage_path, task_id, format!("Init segment HTTP {status}"));
                    return;
                }
                Err(FetchOutcome::Other(msg)) => {
                    set_failed(tasks, storage_path, task_id, format!("初始化分片下载失败: {msg}"));
                    return;
                }
            }
        }
    }

    let media_seg_paths: Vec<String> = parsed
        .segments
        .iter()
        .map(|s| {
            Path::new(cache_dir)
                .join(format!("seg_{:06}.{seg_ext}", s.index))
                .to_string_lossy()
                .to_string()
        })
        .collect();
    all_segment_paths.extend(media_seg_paths.clone());

    let mut missing_indices: Vec<usize> = Vec::with_capacity(parsed.segments.len());
    let mut cached_count: i32 = 0;
    let mut cached_bytes: i64 = init_bytes_size;
    let mut seg_states: Vec<SegmentStateRecord> = Vec::with_capacity(parsed.segments.len());

    for (idx, path_str) in media_seg_paths.iter().enumerate() {
        let p = Path::new(path_str);
        if let Ok(meta) = tokio::fs::metadata(p).await {
            if meta.len() > 0 {
                if detected_container == "ts" && idx == 0 {
                    if let Ok(head) = read_file_prefix(p, 256) {
                        let m = detect_container_by_header(&head);
                        if m == "fmp4" {
                            detected_container = "fmp4";
                        }
                    }
                }
                cached_count += 1;
                cached_bytes += meta.len() as i64;
                seg_states.push(SegmentStateRecord {
                    index: idx as i32,
                    status: "done".to_string(),
                    size: meta.len(),
                    error: None,
                });
                continue;
            }
        }
        missing_indices.push(idx);
        seg_states.push(SegmentStateRecord {
            index: idx as i32,
            status: "pending".to_string(),
            size: 0,
            error: None,
        });
    }

    let total_segs = parsed.segments.len() as i32;
    {
        if let Ok(mut guard) = tasks.write() {
            if let Some(t) = guard.get_mut(task_id) {
                t.total_segments = total_segs;
                t.segment_paths = all_segment_paths.clone();
                t.completed_segments = cached_count;
                t.failed_segments = 0;
                t.downloaded_bytes = cached_bytes;
                t.container_type = detected_container.to_string();
                t.speed_bytes_per_sec = 0;
                t.eta_seconds = 0;
            }
        }
    }
    write_json_atomic_sync(&Path::new(cache_dir).join("segments.json"), &seg_states);
    let playback_manifest = build_hls_playback_manifest(&parsed, seg_ext, &key_cache);
    write_json_atomic_sync(&Path::new(cache_dir).join("playback.json"), &playback_manifest);

    if missing_indices.is_empty() {
        transition_to_muxing(tasks, storage_path, task_id, detected_container);
        return;
    }

    let segs_arc = Arc::new(parsed.segments);
    let key_cache = Arc::new(key_cache);
    let queue_arc = Arc::new(missing_indices);
    let cursor = Arc::new(AtomicUsize::new(0));
    let relay_triggered = Arc::new(AtomicBool::new(false));
    let network_bytes = Arc::new(AtomicU64::new(0));
    let live_downloaded_bytes = Arc::new(AtomicU64::new(cached_bytes.max(0) as u64));
    let session_done_count = Arc::new(AtomicUsize::new(0));
    let failed_count = Arc::new(AtomicUsize::new(0));
    let seg_states_arc = Arc::new(Mutex::new(seg_states));
    let speed_window = Arc::new(SpeedWindow::new());

    let ticker_stop = Arc::new(AtomicBool::new(false));
    let ticker_handle = {
        let stop = Arc::clone(&ticker_stop);
        let cancel_ref = Arc::clone(cancel_flag);
        let net_b = Arc::clone(&network_bytes);
        let live_dl = Arc::clone(&live_downloaded_bytes);
        let sw = Arc::clone(&speed_window);
        let tasks_ref = Arc::clone(tasks);
        let tid = task_id.to_string();
        let done_cnt = Arc::clone(&session_done_count);
        let segs_len = segs_arc.len();
        tokio::spawn(async move {
            let mut iv = tokio::time::interval(Duration::from_millis(350));
            iv.tick().await;
            let started = now_epoch_ms();
            loop {
                iv.tick().await;
                if stop.load(Ordering::Relaxed) || cancel_ref.load(Ordering::Relaxed) {
                    break;
                }
                let net_total = net_b.load(Ordering::Relaxed);
                let live_total = live_dl.load(Ordering::Relaxed) as i64;
                let speed = sw.compute_speed_bps(net_total);
                let completed_now = done_cnt.load(Ordering::Relaxed);
                if let Ok(mut guard) = tasks_ref.write() {
                    if let Some(t) = guard.get_mut(&tid) {
                        t.speed_bytes_per_sec = speed;
                        t.downloaded_bytes = live_total;
                        let rem_segs = segs_len.saturating_sub(t.completed_segments.max(0) as usize);
                        t.eta_seconds = if completed_now > 0 {
                            let elapsed_secs = ((now_epoch_ms() - started).max(1) as f64) / 1000.0;
                            ((elapsed_secs / completed_now as f64) * rem_segs as f64).ceil() as i64
                        } else {
                            0
                        };
                    }
                }
            }
        })
    };

    let worker_count = (concurrency.clamp(1, 24) as usize).min(queue_arc.len()).max(1);
    let mut workers = Vec::with_capacity(worker_count);
    let media_sequence = parsed.media_sequence;

    for _ in 0..worker_count {
        let client = client.clone();
        let tasks = Arc::clone(tasks);
        let storage_path = Arc::clone(storage_path);
        let task_id = task_id.to_string();
        let cred_source = cred_source.to_string();
        let referer = referer.to_string();
        let user_agent = user_agent.to_string();
        let cookie = cookie.to_string();
        let segs_arc = Arc::clone(&segs_arc);
        let media_paths = media_seg_paths.clone();
        let key_cache = Arc::clone(&key_cache);
        let queue_arc = Arc::clone(&queue_arc);
        let cursor = Arc::clone(&cursor);
        let relay_triggered = Arc::clone(&relay_triggered);
        let network_bytes = Arc::clone(&network_bytes);
        let live_downloaded_bytes = Arc::clone(&live_downloaded_bytes);
        let session_done_count = Arc::clone(&session_done_count);
        let failed_count = Arc::clone(&failed_count);
        let seg_states_arc = Arc::clone(&seg_states_arc);
        let cancel = Arc::clone(cancel_flag);

        workers.push(tokio::spawn(async move {
            loop {
                if cancel.load(Ordering::SeqCst) || relay_triggered.load(Ordering::SeqCst) {
                    return;
                }
                let q_pos = cursor.fetch_add(1, Ordering::Relaxed);
                let Some(&seg_idx) = queue_arc.get(q_pos) else {
                    return;
                };
                let seg = &segs_arc[seg_idx];
                let seg_path = PathBuf::from(&media_paths[seg_idx]);
                let byte_range = seg.byte_range.as_deref().and_then(parse_byte_range);
                let hdrs = apply_range_header(
                    &build_scoped_headers(&cred_source, &seg.url, &referer, &user_agent, &cookie),
                    byte_range,
                );

                match fetch_segment_with_backoff(
                    &client,
                    seg,
                    &hdrs,
                    &cancel,
                    Some((network_bytes.as_ref(), live_downloaded_bytes.as_ref())),
                )
                .await
                {
                    Ok((raw_bytes, status_code)) => {
                        let raw_len = raw_bytes.len() as u64;
                        let sliced = slice_if_needed(raw_bytes, byte_range, status_code);
                        let decrypted = if let Some(key_uri) = &seg.key_uri {
                            let Some(key) = key_cache.get(key_uri) else {
                                live_downloaded_bytes.fetch_sub(raw_len, Ordering::Relaxed);
                                record_segment_failure(&tasks, &seg_states_arc, &failed_count, &task_id, seg_idx, "AES 密钥缺失");
                                continue;
                            };
                            match decrypt_aes128_cbc_internal(
                                &sliced,
                                key,
                                seg.key_iv_hex.as_deref(),
                                media_sequence + seg.index as i64,
                            ) {
                                Ok(d) => d,
                                Err(e) => {
                                    live_downloaded_bytes.fetch_sub(raw_len, Ordering::Relaxed);
                                    record_segment_failure(&tasks, &seg_states_arc, &failed_count, &task_id, seg_idx, &e.to_string());
                                    continue;
                                }
                            }
                        } else {
                            sliced
                        };

                        if decrypted.is_empty() {
                            live_downloaded_bytes.fetch_sub(raw_len, Ordering::Relaxed);
                            record_segment_failure(&tasks, &seg_states_arc, &failed_count, &task_id, seg_idx, "分片内容为空");
                            continue;
                        }
                        let cleaned = strip_disguised_ts_prefix(decrypted);

                        let tmp_path = seg_path.with_extension(format!("{seg_ext}.part"));
                        if let Err(e) = tokio::fs::write(&tmp_path, &cleaned).await {
                            live_downloaded_bytes.fetch_sub(raw_len, Ordering::Relaxed);
                            record_segment_failure(&tasks, &seg_states_arc, &failed_count, &task_id, seg_idx, &e.to_string());
                            continue;
                        }
                        if cancel.load(Ordering::SeqCst) {
                            let _ = tokio::fs::remove_file(&tmp_path).await;
                            live_downloaded_bytes.fetch_sub(raw_len, Ordering::Relaxed);
                            return;
                        }
                        if let Err(e) = tokio::fs::rename(&tmp_path, &seg_path).await {
                            let _ = tokio::fs::remove_file(&tmp_path).await;
                            live_downloaded_bytes.fetch_sub(raw_len, Ordering::Relaxed);
                            record_segment_failure(&tasks, &seg_states_arc, &failed_count, &task_id, seg_idx, &e.to_string());
                            continue;
                        }

                        let bytes_len = cleaned.len() as u64;
                        if bytes_len >= raw_len {
                            live_downloaded_bytes.fetch_add(bytes_len - raw_len, Ordering::Relaxed);
                        } else {
                            live_downloaded_bytes.fetch_sub(raw_len - bytes_len, Ordering::Relaxed);
                        }
                        let magic = detect_container_by_header(&cleaned);
                        session_done_count.fetch_add(1, Ordering::Relaxed);
                        if let Ok(mut st) = seg_states_arc.lock() {
                            if let Some(rec) = st.get_mut(seg_idx) {
                                rec.status = "done".to_string();
                                rec.size = bytes_len;
                                rec.error = None;
                            }
                        }
                        if let Ok(mut guard) = tasks.write() {
                            if let Some(t) = guard.get_mut(&task_id) {
                                t.completed_segments += 1;
                                t.downloaded_bytes = live_downloaded_bytes.load(Ordering::Relaxed) as i64;
                                if magic == "fmp4" && t.container_type == "ts" {
                                    t.container_type = "fmp4".to_string();
                                }
                            }
                        }
                    }
                    Err(FetchOutcome::TokenRejected(status)) => {
                        relay_triggered.store(true, Ordering::SeqCst);
                        trigger_relay_state(&tasks, &storage_path, &task_id, format!("Segment HTTP {status}"));
                        return;
                    }
                    Err(FetchOutcome::Other(msg)) => {
                        if cancel.load(Ordering::SeqCst) {
                            return;
                        }
                        record_segment_failure(&tasks, &seg_states_arc, &failed_count, &task_id, seg_idx, &msg);
                    }
                }
            }
        }));
    }

    for w in workers {
        let _ = w.await;
    }
    ticker_stop.store(true, Ordering::SeqCst);
    let _ = ticker_handle.await;

    if let Ok(st) = seg_states_arc.lock() {
        write_json_atomic_sync(&Path::new(cache_dir).join("segments.json"), &*st);
    }

    if relay_triggered.load(Ordering::SeqCst) || cancel_flag.load(Ordering::SeqCst) {
        persist_tasks_atomic(storage_path, tasks);
        return;
    }

    let n_failed = failed_count.load(Ordering::SeqCst);
    if n_failed > 0 {
        set_failed(
            tasks,
            storage_path,
            task_id,
            format!("{n_failed} 个分片下载失败，可点击重试失败分片"),
        );
        return;
    }

    let final_container = tasks
        .read()
        .ok()
        .and_then(|g| g.get(task_id).map(|t| t.container_type.clone()))
        .unwrap_or_else(|| detected_container.to_string());
    transition_to_muxing(tasks, storage_path, task_id, &final_container);
}

#[allow(clippy::too_many_arguments)]
async fn download_direct_or_dash(
    client: &reqwest::Client,
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: &Arc<RwLock<Option<PathBuf>>>,
    task_id: &str,
    cred_source: &str,
    video_url: &str,
    audio_url: Option<&str>,
    cache_dir: &str,
    output_path: &str,
    referer: &str,
    user_agent: &str,
    cookie: &str,
    cancel_flag: &AtomicBool,
) -> Option<String> {
    let has_separate_audio = audio_url.is_some();
    let video_part = if has_separate_audio {
        Path::new(cache_dir).join("video.part").to_string_lossy().to_string()
    } else {
        Path::new(cache_dir).join("download.part").to_string_lossy().to_string()
    };
    let video_final = if has_separate_audio {
        Path::new(cache_dir).join("video.mp4").to_string_lossy().to_string()
    } else {
        output_path.to_string()
    };
    let video_state = Path::new(cache_dir).join("file_state.json");

    if let Some(parent) = Path::new(&video_final).parent() {
        let _ = tokio::fs::create_dir_all(parent).await;
    }

    if let Ok(mut guard) = tasks.write() {
        if let Some(t) = guard.get_mut(task_id) {
            t.total_segments = 100;
            t.completed_segments = 0;
            t.container_type = if has_separate_audio { "fmp4".to_string() } else { "mp4".to_string() };
        }
    }

    let video_hdrs = build_scoped_headers(cred_source, video_url, referer, user_agent, cookie);
    let video_bytes_written = match stream_url_to_file(
        client,
        tasks,
        task_id,
        video_url,
        &video_part,
        &video_state,
        &video_hdrs,
        cancel_flag,
        0,
        if has_separate_audio { 80 } else { 100 },
    )
    .await
    {
        Ok(n) => n,
        Err(DirectFetchError::PlaylistFallback(body)) => return Some(body),
        Err(DirectFetchError::TokenRejected(status)) => {
            trigger_relay_state(tasks, storage_path, task_id, format!("Video HTTP {status}"));
            return None;
        }
        Err(DirectFetchError::Other(msg)) => {
            set_failed(tasks, storage_path, task_id, msg);
            return None;
        }
    };

    if cancel_flag.load(Ordering::SeqCst) {
        return None;
    }

    if let Err(e) = publish_file_atomic(Path::new(&video_part), Path::new(&video_final)).await {
        set_failed(tasks, storage_path, task_id, format!("保存文件失败: {e}"));
        return None;
    }
    let _ = tokio::fs::remove_file(&video_state).await;

    if let Some(aud_url) = audio_url {
        let audio_part = Path::new(cache_dir).join("audio.part").to_string_lossy().to_string();
        let audio_dest = Path::new(cache_dir).join("audio.m4a").to_string_lossy().to_string();
        let audio_state = Path::new(cache_dir).join("audio_state.json");
        let audio_hdrs = build_scoped_headers(cred_source, aud_url, referer, user_agent, cookie);
        let audio_bytes_written = match stream_url_to_file(
            client,
            tasks,
            task_id,
            aud_url,
            &audio_part,
            &audio_state,
            &audio_hdrs,
            cancel_flag,
            80,
            100,
        )
        .await
        {
            Ok(n) => n,
            Err(DirectFetchError::TokenRejected(status)) => {
                trigger_relay_state(tasks, storage_path, task_id, format!("Audio HTTP {status}"));
                return None;
            }
            Err(DirectFetchError::PlaylistFallback(_)) => {
                set_failed(tasks, storage_path, task_id, "音频轨道意外返回了播放列表".to_string());
                return None;
            }
            Err(DirectFetchError::Other(msg)) => {
                set_failed(tasks, storage_path, task_id, msg);
                return None;
            }
        };
        if cancel_flag.load(Ordering::SeqCst) {
            return None;
        }
        if let Err(e) = publish_file_atomic(Path::new(&audio_part), Path::new(&audio_dest)).await {
            set_failed(tasks, storage_path, task_id, format!("保存音频失败: {e}"));
            return None;
        }
        let _ = tokio::fs::remove_file(&audio_state).await;

        if let Ok(mut guard) = tasks.write() {
            if let Some(t) = guard.get_mut(task_id) {
                t.completed_segments = 100;
                t.downloaded_bytes = video_bytes_written + audio_bytes_written;
                t.segment_paths = vec![video_final];
                t.audio_path = Some(audio_dest);
                t.state = DownloadTaskState::Muxing;
                t.speed_bytes_per_sec = 0;
                t.eta_seconds = 0;
            }
        }
        persist_tasks_atomic(storage_path, tasks);
        return None;
    }

    let mut completed_directly = false;
    if let Ok(mut guard) = tasks.write() {
        if let Some(t) = guard.get_mut(task_id) {
            t.completed_segments = 100;
            t.downloaded_bytes = video_bytes_written;
            t.speed_bytes_per_sec = 0;
            t.eta_seconds = 0;
            if t.subtitle_path.is_some() {
                t.state = DownloadTaskState::Muxing;
            } else {
                t.state = DownloadTaskState::Completed;
                completed_directly = true;
            }
        }
    }
    persist_tasks_atomic(storage_path, tasks);
    if completed_directly {
        let _ = tokio::fs::remove_dir_all(cache_dir).await;
    }
    None
}

fn parse_content_range(header: &str) -> Option<(u64, u64, u64)> {
    let rest = header.trim().strip_prefix("bytes ")?;
    let (range_part, total_part) = rest.split_once('/')?;
    let (start_s, end_s) = range_part.split_once('-')?;
    let start = start_s.trim().parse::<u64>().ok()?;
    let end = end_s.trim().parse::<u64>().ok()?;
    let total = total_part.trim().parse::<u64>().ok()?;
    Some((start, end, total))
}

#[allow(clippy::too_many_arguments)]
async fn stream_url_to_file(
    client: &reqwest::Client,
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    task_id: &str,
    url: &str,
    part_path: &str,
    state_path: &Path,
    base_headers: &HeaderMap,
    cancel_flag: &AtomicBool,
    pct_start: i32,
    pct_end: i32,
) -> Result<i64, DirectFetchError> {
    let mut saved_state: Option<DirectFileState> = tokio::fs::read_to_string(state_path)
        .await
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .filter(|st: &DirectFileState| st.url == url && (st.etag.is_some() || st.last_modified.is_some()));

    let mut offset: u64 = if saved_state.is_some() {
        tokio::fs::metadata(part_path).await.map(|m| m.len()).unwrap_or(0)
    } else {
        0
    };

    let mut error_retries = 0usize;
    let mut range_hops = 0usize;
    loop {
        if cancel_flag.load(Ordering::SeqCst) {
            return Err(DirectFetchError::Other("Cancelled".to_string()));
        }

        let attempt_res = run_direct_attempt(
            client,
            tasks,
            task_id,
            url,
            part_path,
            state_path,
            base_headers,
            cancel_flag,
            pct_start,
            pct_end,
            &mut saved_state,
            offset,
        )
        .await;

        match attempt_res {
            Ok(written) => return Ok(written),
            Err(DirectAttemptError::Continue(next_offset)) => {
                offset = next_offset;
                range_hops += 1;
                if range_hops >= 2048 {
                    return Err(DirectFetchError::Other("分片范围请求次数过多".to_string()));
                }
                continue;
            }
            Err(DirectAttemptError::Fatal(err)) => return Err(err),
            Err(DirectAttemptError::Restart(msg)) => {
                offset = 0;
                saved_state = None;
                let _ = tokio::fs::remove_file(state_path).await;
                let _ = tokio::fs::write(part_path, b"").await;
                if error_retries >= 3 {
                    return Err(DirectFetchError::Other(msg));
                }
                error_retries += 1;
            }
            Err(DirectAttemptError::Retryable(msg)) => {
                let can_resume = saved_state
                    .as_ref()
                    .is_some_and(|s| s.etag.is_some() || s.last_modified.is_some());
                offset = if can_resume {
                    tokio::fs::metadata(part_path).await.map(|m| m.len()).unwrap_or(0)
                } else {
                    0
                };
                if error_retries >= 3 {
                    return Err(DirectFetchError::Other(msg));
                }
                error_retries += 1;
            }
        }

        let backoff_ms = (500u64 << (error_retries.saturating_sub(1))).min(3000);
        tokio::time::sleep(Duration::from_millis(backoff_ms)).await;
    }
}

enum DirectAttemptError {
    Fatal(DirectFetchError),
    Continue(u64),
    Restart(String),
    Retryable(String),
}

#[allow(clippy::too_many_arguments)]
async fn run_direct_attempt(
    client: &reqwest::Client,
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    task_id: &str,
    url: &str,
    part_path: &str,
    state_path: &Path,
    base_headers: &HeaderMap,
    cancel_flag: &AtomicBool,
    pct_start: i32,
    pct_end: i32,
    saved_state: &mut Option<DirectFileState>,
    mut offset: u64,
) -> Result<i64, DirectAttemptError> {
    let mut req_headers = base_headers.clone();
    req_headers.remove(RANGE);
    req_headers.remove(IF_RANGE);
    if offset > 0 {
        if let Some(ref st) = saved_state {
            if let Some(validator) = st.etag.as_deref().or(st.last_modified.as_deref()) {
                if let Ok(r_val) = HeaderValue::from_str(&format!("bytes={offset}-")) {
                    req_headers.insert(RANGE, r_val);
                }
                if let Ok(if_val) = HeaderValue::from_str(validator) {
                    req_headers.insert(IF_RANGE, if_val);
                }
            }
        }
    }

    let (mut resp, _) = match send_with_safe_redirects(client, url, &req_headers, cancel_flag, true).await {
        Ok(pair) => pair,
        Err(FetchOutcome::TokenRejected(code)) => {
            return Err(DirectAttemptError::Fatal(DirectFetchError::TokenRejected(code)));
        }
        Err(FetchOutcome::Other(msg)) => {
            if cancel_flag.load(Ordering::SeqCst) {
                return Err(DirectAttemptError::Fatal(DirectFetchError::Other(msg)));
            }
            return Err(DirectAttemptError::Retryable(msg));
        }
    };

    let status = resp.status().as_u16();
    if status == 401 || status == 403 {
        return Err(DirectAttemptError::Fatal(DirectFetchError::TokenRejected(status)));
    }
    if status == 416 {
        return Err(DirectAttemptError::Restart("HTTP 416".to_string()));
    }
    if status == 429 || status >= 500 {
        return Err(DirectAttemptError::Retryable(format!("HTTP {status}")));
    }
    if status != 200 && status != 206 {
        return Err(DirectAttemptError::Fatal(DirectFetchError::Other(format!(
            "HTTP {status}"
        ))));
    }

    let content_type = resp
        .headers()
        .get("content-type")
        .and_then(|v| v.to_str().ok())
        .unwrap_or("")
        .to_ascii_lowercase();

    if content_type.contains("mpegurl") {
        let txt = resp
            .text()
            .await
            .map_err(|e| DirectAttemptError::Retryable(e.to_string()))?;
        return Err(DirectAttemptError::Fatal(DirectFetchError::PlaylistFallback(txt)));
    }

    if content_type.contains("dash+xml")
        || url
            .split(['?', '#'])
            .next()
            .unwrap_or(url)
            .to_ascii_lowercase()
            .ends_with(".mpd")
    {
        return Err(DirectAttemptError::Fatal(DirectFetchError::Other(
            "不支持将未解析的 DASH 清单 (.mpd) 直接保存为视频".to_string(),
        )));
    }

    if content_type.contains("text/html") || content_type.contains("application/json") {
        return Err(DirectAttemptError::Fatal(DirectFetchError::Other(
            "服务器返回了网页或错误响应，请检查链接或重试".to_string(),
        )));
    }

    if let Some(enc) = resp
        .headers()
        .get("content-encoding")
        .and_then(|v| v.to_str().ok())
    {
        if !enc.trim().eq_ignore_ascii_case("identity") {
            return Err(DirectAttemptError::Fatal(DirectFetchError::Other(
                "直链下载要求服务器返回未压缩内容".to_string(),
            )));
        }
    }

    let resp_etag = resp
        .headers()
        .get("etag")
        .and_then(|v| v.to_str().ok())
        .filter(|s| !s.starts_with("W/"))
        .map(str::to_string);
    let resp_modified = resp
        .headers()
        .get("last-modified")
        .and_then(|v| v.to_str().ok())
        .map(str::to_string);
    let content_len = resp.content_length();

    let total_expected: Option<u64> = if status == 206 {
        let Some((start, end, total)) = resp
            .headers()
            .get("content-range")
            .and_then(|v| v.to_str().ok())
            .and_then(parse_content_range)
        else {
            return Err(DirectAttemptError::Restart("Content-Range 无效".to_string()));
        };
        let Some(next_end) = end.checked_add(1) else {
            return Err(DirectAttemptError::Restart("Content-Range 溢出".to_string()));
        };
        let Some(range_span) = end.checked_sub(offset).and_then(|d| d.checked_add(1)) else {
            return Err(DirectAttemptError::Restart("Content-Range 范围无效".to_string()));
        };
        let prev_total = saved_state.as_ref().and_then(|s| s.total);
        let prev_etag = saved_state.as_ref().and_then(|s| s.etag.as_deref());
        let prev_mod = saved_state.as_ref().and_then(|s| s.last_modified.as_deref());
        let range_ok = start == offset
            && end >= offset
            && next_end <= total
            && content_len.is_none_or(|len| len == range_span)
            && (offset == 0 || prev_total.is_none_or(|pt| pt == total))
            && (offset == 0
                || prev_etag.is_none()
                || resp_etag.is_none()
                || prev_etag == resp_etag.as_deref())
            && (offset == 0
                || prev_etag.is_some()
                || prev_mod.is_none()
                || resp_modified.is_none()
                || prev_mod == resp_modified.as_deref());
        if !range_ok || total == 0 {
            return Err(DirectAttemptError::Restart("断点校验失效，重新下载".to_string()));
        }
        Some(total)
    } else {
        offset = 0;
        content_len
    };

    let new_state = DirectFileState {
        url: url.to_string(),
        etag: resp_etag,
        last_modified: resp_modified,
        total: total_expected,
    };
    write_json_atomic_sync(state_path, &new_state);
    *saved_state = Some(new_state);

    if let Some(tot) = total_expected {
        if let Ok(mut guard) = tasks.write() {
            if let Some(t) = guard.get_mut(task_id) {
                t.total_bytes_estimate = tot as i64;
            }
        }
    }

    let mut file = if offset > 0 {
        let mut f = tokio::fs::OpenOptions::new()
            .create(true)
            .truncate(false)
            .write(true)
            .open(part_path)
            .await
            .map_err(|e| DirectAttemptError::Fatal(DirectFetchError::Other(e.to_string())))?;
        f.seek(std::io::SeekFrom::Start(offset))
            .await
            .map_err(|e| DirectAttemptError::Fatal(DirectFetchError::Other(e.to_string())))?;
        f.set_len(offset)
            .await
            .map_err(|e| DirectAttemptError::Fatal(DirectFetchError::Other(e.to_string())))?;
        f
    } else {
        tokio::fs::File::create(part_path)
            .await
            .map_err(|e| DirectAttemptError::Fatal(DirectFetchError::Other(e.to_string())))?
    };

    let speed_win = SpeedWindow::new();
    let mut written_total: u64 = offset;
    let mut net_session: u64 = 0;
    let mut first_chunk_checked = offset > 0;
    let mut last_report_ms = now_epoch_ms();

    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| DirectAttemptError::Retryable(e.to_string()))?
    {
        if cancel_flag.load(Ordering::SeqCst) {
            return Err(DirectAttemptError::Fatal(DirectFetchError::Other(
                "Cancelled".to_string(),
            )));
        }
        if !first_chunk_checked {
            first_chunk_checked = true;
            if chunk.starts_with(b"#EXTM3U") {
                let mut playlist_buf = chunk.to_vec();
                while let Ok(Some(more)) = resp.chunk().await {
                    playlist_buf.extend_from_slice(&more);
                    if playlist_buf.len() > 2 * 1024 * 1024 {
                        break;
                    }
                }
                let text = String::from_utf8_lossy(&playlist_buf).to_string();
                return Err(DirectAttemptError::Fatal(DirectFetchError::PlaylistFallback(
                    text,
                )));
            }
        }

        let chunk_len = chunk.len() as u64;
        if let Some(tot) = total_expected {
            if written_total + chunk_len > tot {
                return Err(DirectAttemptError::Restart(
                    "下载内容超出服务器声明的长度".to_string(),
                ));
            }
        }
        file.write_all(&chunk)
            .await
            .map_err(|e| DirectAttemptError::Fatal(DirectFetchError::Other(e.to_string())))?;
        written_total += chunk_len;
        net_session += chunk_len;

        let now = now_epoch_ms();
        if now - last_report_ms >= 300 {
            last_report_ms = now;
            let speed = speed_win.compute_speed_bps(net_session);
            let pct = match total_expected {
                Some(tot) if tot > 0 => {
                    let ratio = (written_total as f64 / tot as f64).clamp(0.0, 1.0);
                    pct_start + ((pct_end - pct_start) as f64 * ratio) as i32
                }
                _ => pct_start,
            };
            let eta = match total_expected {
                Some(tot) if tot > written_total && speed > 0 => {
                    ((tot - written_total) as f64 / speed as f64).ceil() as i64
                }
                _ => 0,
            };
            if let Ok(mut guard) = tasks.write() {
                if let Some(t) = guard.get_mut(task_id) {
                    t.downloaded_bytes = written_total as i64;
                    t.speed_bytes_per_sec = speed;
                    t.completed_segments = pct;
                    t.eta_seconds = eta;
                }
            }
        }
    }

    file.flush()
        .await
        .map_err(|e| DirectAttemptError::Fatal(DirectFetchError::Other(e.to_string())))?;
    if written_total == 0 {
        return Err(DirectAttemptError::Retryable("服务器返回了空文件".to_string()));
    }
    if let Some(tot) = total_expected {
        if written_total < tot {
            if status == 206 && written_total > offset {
                return Err(DirectAttemptError::Continue(written_total));
            }
            return Err(DirectAttemptError::Retryable(
                "文件尚未下载完整，正在断点续传".to_string(),
            ));
        }
    }
    Ok(written_total as i64)
}

async fn publish_file_atomic(src_part: &Path, final_dest: &Path) -> Result<(), std::io::Error> {
    if tokio::fs::rename(src_part, final_dest).await.is_ok() {
        return Ok(());
    }
    let parent = final_dest.parent().unwrap_or_else(|| Path::new("."));
    tokio::fs::create_dir_all(parent).await?;
    let name = final_dest
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("video.mp4");
    let staging = parent.join(format!(".{name}.{}.part", now_epoch_ms()));
    if let Err(e) = tokio::fs::copy(src_part, &staging).await {
        let _ = tokio::fs::remove_file(&staging).await;
        return Err(e);
    }
    if let Err(e) = tokio::fs::rename(&staging, final_dest).await {
        let _ = tokio::fs::remove_file(&staging).await;
        return Err(e);
    }
    let _ = tokio::fs::remove_file(src_part).await;
    Ok(())
}

fn read_file_prefix(path: &Path, max_len: usize) -> Result<Vec<u8>, std::io::Error> {
    use std::io::Read;
    let mut f = std::fs::File::open(path)?;
    let mut buf = vec![0u8; max_len];
    let n = f.read(&mut buf)?;
    buf.truncate(n);
    Ok(buf)
}

enum FetchOutcome {
    TokenRejected(u16),
    Other(String),
}

enum DirectFetchError {
    PlaylistFallback(String),
    TokenRejected(u16),
    Other(String),
}

async fn send_with_safe_redirects(
    client: &reqwest::Client,
    url: &str,
    base_headers: &HeaderMap,
    cancel_flag: &AtomicBool,
    force_identity: bool,
) -> Result<(reqwest::Response, String), FetchOutcome> {
    let mut current_url = url.to_string();
    let mut current_headers = base_headers.clone();
    if force_identity {
        current_headers.insert(ACCEPT_ENCODING, HeaderValue::from_static("identity"));
    }

    for redirects in 0..=5 {
        if cancel_flag.load(Ordering::SeqCst) {
            return Err(FetchOutcome::Other("Cancelled".to_string()));
        }
        let parsed = Url::parse(&current_url)
            .map_err(|e| FetchOutcome::Other(format!("无效的链接: {e}")))?;
        let resp = client
            .get(&current_url)
            .headers(current_headers.clone())
            .send()
            .await
            .map_err(|e| {
                if e.is_timeout() {
                    FetchOutcome::Other("请求超过 30 秒未响应".to_string())
                } else {
                    FetchOutcome::Other(e.to_string())
                }
            })?;

        let code = resp.status().as_u16();
        let cf_challenge = resp
            .headers()
            .get("cf-mitigated")
            .and_then(|v| v.to_str().ok())
            .is_some_and(|v| v.eq_ignore_ascii_case("challenge"));
        if cf_challenge {
            return Err(FetchOutcome::TokenRejected(code));
        }

        if matches!(code, 301 | 302 | 303 | 307 | 308) {
            if let Some(loc) = resp.headers().get(LOCATION).and_then(|v| v.to_str().ok()) {
                if redirects >= 5 {
                    return Err(FetchOutcome::Other("重定向次数过多".to_string()));
                }
                let next_parsed = parsed
                    .join(loc)
                    .map_err(|_| FetchOutcome::Other("重定向地址无效".to_string()))?;
                if next_parsed.origin() != parsed.origin() {
                    current_headers.remove(COOKIE);
                    current_headers.remove(AUTHORIZATION);
                }
                current_url = next_parsed.to_string();
                continue;
            }
        }

        return Ok((resp, current_url));
    }

    Err(FetchOutcome::Other("重定向次数过多".to_string()))
}

async fn fetch_text_checked(
    client: &reqwest::Client,
    url: &str,
    headers: &HeaderMap,
    cancel_flag: &AtomicBool,
) -> Result<(String, String), FetchOutcome> {
    const MAX_PLAYLIST_TEXT_BYTES: usize = 4 * 1024 * 1024;
    let (mut resp, final_url) =
        send_with_safe_redirects(client, url, headers, cancel_flag, false).await?;
    let code = resp.status().as_u16();
    if code == 401 || code == 403 {
        return Err(FetchOutcome::TokenRejected(code));
    }
    if !resp.status().is_success() {
        return Err(FetchOutcome::Other(format!("HTTP {code}")));
    }
    let mut buf = Vec::new();
    while let Some(chunk) = resp
        .chunk()
        .await
        .map_err(|e| FetchOutcome::Other(e.to_string()))?
    {
        if cancel_flag.load(Ordering::SeqCst) {
            return Err(FetchOutcome::Other("Cancelled".to_string()));
        }
        if buf.len() + chunk.len() > MAX_PLAYLIST_TEXT_BYTES {
            return Err(FetchOutcome::Other("播放列表超过 4 MB 大小限制".to_string()));
        }
        buf.extend_from_slice(&chunk);
    }
    let text = String::from_utf8(buf)
        .unwrap_or_else(|e| String::from_utf8_lossy(e.as_bytes()).into_owned());
    Ok((text, final_url))
}

async fn fetch_bytes_checked(
    client: &reqwest::Client,
    url: &str,
    headers: &HeaderMap,
    cancel_flag: &AtomicBool,
    progress: Option<(&AtomicU64, &AtomicU64)>,
) -> Result<(Vec<u8>, u16), FetchOutcome> {
    const MAX_SEGMENT_BYTES: usize = 128 * 1024 * 1024;
    let (mut resp, _) =
        send_with_safe_redirects(client, url, headers, cancel_flag, true).await?;
    let code = resp.status().as_u16();
    if code == 401 || code == 403 {
        return Err(FetchOutcome::TokenRejected(code));
    }
    if !resp.status().is_success() {
        return Err(FetchOutcome::Other(format!("HTTP {code}")));
    }

    let mut buf = Vec::new();
    let mut reported_bytes: u64 = 0;
    loop {
        if cancel_flag.load(Ordering::SeqCst) {
            if let Some((_, live)) = progress {
                live.fetch_sub(reported_bytes, Ordering::Relaxed);
            }
            return Err(FetchOutcome::Other("Cancelled".to_string()));
        }
        match resp.chunk().await {
            Ok(Some(chunk)) => {
                if buf.len() + chunk.len() > MAX_SEGMENT_BYTES {
                    if let Some((_, live)) = progress {
                        live.fetch_sub(reported_bytes, Ordering::Relaxed);
                    }
                    return Err(FetchOutcome::Other("单个分片超过 128 MB 限制".to_string()));
                }
                buf.extend_from_slice(&chunk);
                let chunk_len = chunk.len() as u64;
                if let Some((net, live)) = progress {
                    net.fetch_add(chunk_len, Ordering::Relaxed);
                    live.fetch_add(chunk_len, Ordering::Relaxed);
                    reported_bytes += chunk_len;
                }
            }
            Ok(None) => break,
            Err(e) => {
                if let Some((_, live)) = progress {
                    live.fetch_sub(reported_bytes, Ordering::Relaxed);
                }
                return Err(FetchOutcome::Other(e.to_string()));
            }
        }
    }
    Ok((buf, code))
}

async fn fetch_segment_with_backoff(
    client: &reqwest::Client,
    seg: &MediaSegment,
    headers: &HeaderMap,
    cancel_flag: &AtomicBool,
    progress: Option<(&AtomicU64, &AtomicU64)>,
) -> Result<(Vec<u8>, u16), FetchOutcome> {
    const BACKOFF_MS: [u64; 3] = [600, 1500, 3000];
    let mut attempt = 0;
    loop {
        if cancel_flag.load(Ordering::SeqCst) {
            return Err(FetchOutcome::Other("Cancelled".to_string()));
        }
        match fetch_bytes_checked(client, &seg.url, headers, cancel_flag, progress).await {
            Ok(pair) => return Ok(pair),
            Err(FetchOutcome::TokenRejected(code)) => return Err(FetchOutcome::TokenRejected(code)),
            Err(FetchOutcome::Other(msg)) => {
                let retryable = msg.contains("HTTP 429")
                    || msg.contains("HTTP 5")
                    || !msg.starts_with("HTTP ");
                if !retryable || attempt >= BACKOFF_MS.len() {
                    return Err(FetchOutcome::Other(msg));
                }
                let delay = BACKOFF_MS[attempt];
                attempt += 1;
                tokio::time::sleep(Duration::from_millis(delay)).await;
            }
        }
    }
}

fn record_segment_failure(
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    seg_states: &Arc<Mutex<Vec<SegmentStateRecord>>>,
    failed_count: &Arc<AtomicUsize>,
    task_id: &str,
    seg_idx: usize,
    err_msg: &str,
) {
    failed_count.fetch_add(1, Ordering::Relaxed);
    if let Ok(mut st) = seg_states.lock() {
        if let Some(rec) = st.get_mut(seg_idx) {
            rec.status = "error".to_string();
            rec.error = Some(err_msg.to_string());
        }
    }
    if let Ok(mut guard) = tasks.write() {
        if let Some(t) = guard.get_mut(task_id) {
            t.failed_segments += 1;
        }
    }
}

fn transition_to_muxing(
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: &Arc<RwLock<Option<PathBuf>>>,
    task_id: &str,
    container: &str,
) {
    if let Ok(mut guard) = tasks.write() {
        if let Some(t) = guard.get_mut(task_id) {
            if t.state == DownloadTaskState::Downloading {
                t.state = DownloadTaskState::Muxing;
                t.speed_bytes_per_sec = 0;
                t.eta_seconds = 0;
                t.container_type = container.to_string();
            }
        }
    }
    persist_tasks_atomic(storage_path, tasks);
}

fn trigger_relay_state(
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: &Arc<RwLock<Option<PathBuf>>>,
    task_id: &str,
    reason: String,
) {
    if let Ok(mut guard) = tasks.write() {
        if let Some(t) = guard.get_mut(task_id) {
            if t.state == DownloadTaskState::Paused {
                return;
            }
            if t.relay_attempts >= MAX_RELAY_ATTEMPTS {
                t.state = DownloadTaskState::Failed;
                t.error_message = Some(format!("Relay limit exceeded ({MAX_RELAY_ATTEMPTS}): {reason}"));
                t.eta_seconds = 0;
            } else {
                t.state = DownloadTaskState::Relaying;
                t.next_relay_after_ms = 0;
                t.error_message = Some(reason);
                t.speed_bytes_per_sec = 0;
                t.eta_seconds = 0;
            }
        }
    }
    persist_tasks_atomic(storage_path, tasks);
}

fn set_failed(
    tasks: &Arc<RwLock<HashMap<String, TaskInternal>>>,
    storage_path: &Arc<RwLock<Option<PathBuf>>>,
    task_id: &str,
    msg: String,
) {
    if let Ok(mut guard) = tasks.write() {
        if let Some(t) = guard.get_mut(task_id) {
            if t.state != DownloadTaskState::Paused && t.state != DownloadTaskState::Relaying {
                t.state = DownloadTaskState::Failed;
                t.speed_bytes_per_sec = 0;
                t.eta_seconds = 0;
                t.error_message = Some(msg);
            }
        }
    }
    persist_tasks_atomic(storage_path, tasks);
}

#[cfg(test)]
mod downloader_security_tests {
    use super::*;

    #[test]
    fn relay_failure_increments_attempts_backs_off_and_stops_at_limit() {
        let engine = DownloadEngine::new().unwrap();
        let tmp = std::env::temp_dir().join("zbrowser_test_relay_backoff");
        let _ = std::fs::remove_dir_all(&tmp);
        engine
            .enqueue_media_task(EnqueueMediaRequest {
                task_id: "r1".to_string(),
                title: "Relay Backoff Test".to_string(),
                page_url: "https://example.com/v".to_string(),
                stream_url: "https://cdn.example.com/a.m3u8?tok=1".to_string(),
                audio_url: None,
                subtitle_url: None,
                playlist_group: "Test".to_string(),
                cache_dir: tmp.to_string_lossy().to_string(),
                output_path: tmp.join("out.mp4").to_string_lossy().to_string(),
                referer: "https://example.com/".to_string(),
                user_agent: "KinoTest/1.0".to_string(),
                cookie: String::new(),
                concurrency: 2,
                total_bytes_estimate: 512,
            })
            .unwrap();

        let first = engine
            .mark_relay_needed("r1".to_string(), "HTTP 403".to_string())
            .unwrap();
        assert_eq!(first.state, DownloadTaskState::Relaying);
        assert_eq!(first.relay_attempts, 0);
        assert_eq!(engine.tasks_needing_relay().len(), 1);

        let second = engine
            .mark_relay_needed("r1".to_string(), "Relay empty".to_string())
            .unwrap();
        assert_eq!(second.relay_attempts, 1);
        assert!(engine.tasks_needing_relay().is_empty());

        for _ in 1..(MAX_RELAY_ATTEMPTS - 1) {
            engine
                .mark_relay_needed("r1".to_string(), "Relay still failing".to_string())
                .unwrap();
        }
        let err = engine
            .mark_relay_needed("r1".to_string(), "Final failure".to_string())
            .unwrap_err();
        assert!(matches!(err, CoreError::RelayLimitExceeded { .. }));
        let listed = engine.list_tasks();
        let final_snap = listed.into_iter().find(|t| t.task_id == "r1").unwrap();
        assert_eq!(final_snap.state, DownloadTaskState::Failed);
        assert_eq!(final_snap.relay_attempts, MAX_RELAY_ATTEMPTS);

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn init_storage_backs_up_corrupt_tasks_json() {
        let engine = DownloadEngine::new().unwrap();
        let tmp = std::env::temp_dir().join("zbrowser_test_corrupt_json");
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        std::fs::write(tmp.join("tasks.json"), "{not-valid-json").unwrap();

        let loaded = engine
            .init_storage(tmp.to_string_lossy().to_string())
            .unwrap();
        assert!(loaded.is_empty());
        let has_backup = std::fs::read_dir(&tmp)
            .unwrap()
            .filter_map(|e| e.ok())
            .any(|e| {
                e.file_name()
                    .to_string_lossy()
                    .starts_with("tasks.json.corrupt.")
            });
        assert!(has_backup);

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn start_or_resume_deduplicates_already_running_task() {
        let engine = DownloadEngine::new().unwrap();
        let tmp = std::env::temp_dir().join("zbrowser_test_dedup_run");
        let _ = std::fs::remove_dir_all(&tmp);
        engine
            .enqueue_media_task(EnqueueMediaRequest {
                task_id: "d1".to_string(),
                title: "Dedup Run".to_string(),
                page_url: "https://example.com/v".to_string(),
                stream_url: "https://cdn.example.com/v.mp4".to_string(),
                audio_url: None,
                subtitle_url: None,
                playlist_group: "Test".to_string(),
                cache_dir: tmp.to_string_lossy().to_string(),
                output_path: tmp.join("v.mp4").to_string_lossy().to_string(),
                referer: String::new(),
                user_agent: String::new(),
                cookie: String::new(),
                concurrency: 2,
                total_bytes_estimate: 100,
            })
            .unwrap();

        {
            let mut guard = engine.tasks.write().unwrap();
            let t = guard.get_mut("d1").unwrap();
            t.is_running = true;
            t.active_generation = 7;
            t.cancel_flag.store(false, Ordering::SeqCst);
        }

        let snap = engine.start_or_resume_task("d1".to_string()).unwrap();
        assert_eq!(snap.task_id, "d1");
        let gen = engine.tasks.read().unwrap().get("d1").unwrap().active_generation;
        assert_eq!(gen, 7);

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn cookie_scope_respects_multi_label_public_suffixes() {
        assert!(!shares_cookie_scope("https://a.co.uk/v", "https://b.co.uk/v"));
        assert!(!shares_cookie_scope("https://app1.github.io/v", "https://app2.github.io/v"));
        assert!(shares_cookie_scope(
            "https://cdn.example.co.uk/v",
            "https://www.example.co.uk/p"
        ));
    }

    #[test]
    fn parse_content_range_handles_valid_and_malformed() {
        assert_eq!(
            parse_content_range("bytes 0-99/1000"),
            Some((0, 99, 1000))
        );
        assert_eq!(parse_content_range("bytes */1000"), None);
        assert_eq!(parse_content_range("invalid"), None);
    }

    #[test]
    fn relay_attempts_persist_across_restart_and_invalid_utf8_backed_up() {
        let tmp = std::env::temp_dir().join("zbrowser_test_relay_persist");
        let _ = std::fs::remove_dir_all(&tmp);
        std::fs::create_dir_all(&tmp).unwrap();
        let dir_str = tmp.to_string_lossy().to_string();

        let engine1 = DownloadEngine::new().unwrap();
        engine1.init_storage(dir_str.clone()).unwrap();
        engine1
            .enqueue_media_task(EnqueueMediaRequest {
                task_id: "rp1".to_string(),
                title: "Relay Persist".to_string(),
                page_url: "https://example.com/v".to_string(),
                stream_url: "https://cdn.example.com/v.m3u8".to_string(),
                audio_url: None,
                subtitle_url: None,
                playlist_group: "Test".to_string(),
                cache_dir: tmp.to_string_lossy().to_string(),
                output_path: tmp.join("v.mp4").to_string_lossy().to_string(),
                referer: String::new(),
                user_agent: String::new(),
                cookie: String::new(),
                concurrency: 2,
                total_bytes_estimate: 100,
            })
            .unwrap();
        engine1
            .mark_relay_needed("rp1".to_string(), "HTTP 403".to_string())
            .unwrap();
        let after_fail = engine1
            .mark_relay_needed("rp1".to_string(), "Relay empty".to_string())
            .unwrap();
        assert_eq!(after_fail.relay_attempts, 1);

        let engine2 = DownloadEngine::new().unwrap();
        let restored = engine2.init_storage(dir_str).unwrap();
        let rp1 = restored.into_iter().find(|t| t.task_id == "rp1").unwrap();
        assert_eq!(rp1.relay_attempts, 1);

        // Verify invalid UTF-8 tasks.json triggers backup instead of silent overwrite.
        let utf8_dir = std::env::temp_dir().join("zbrowser_test_invalid_utf8_json");
        let _ = std::fs::remove_dir_all(&utf8_dir);
        std::fs::create_dir_all(&utf8_dir).unwrap();
        std::fs::write(utf8_dir.join("tasks.json"), [0xffu8, 0xfeu8, 0x00u8]).unwrap();
        let engine3 = DownloadEngine::new().unwrap();
        let empty = engine3
            .init_storage(utf8_dir.to_string_lossy().to_string())
            .unwrap();
        assert!(empty.is_empty());
        let backed_up = std::fs::read_dir(&utf8_dir)
            .unwrap()
            .filter_map(|e| e.ok())
            .any(|e| {
                e.file_name()
                    .to_string_lossy()
                    .starts_with("tasks.json.corrupt.")
            });
        assert!(backed_up);

        let _ = std::fs::remove_dir_all(&tmp);
        let _ = std::fs::remove_dir_all(&utf8_dir);
    }

    #[test]
    fn build_hls_playback_manifest_serializes_expected_camel_case_schema() {
        let parsed = ParsedPlaylist {
            is_master: false,
            media_sequence: 42,
            target_duration_secs: 6.0,
            total_duration_secs: 10.5,
            is_live: false,
            init_segment_url: Some("https://cdn.example.com/init.mp4".to_string()),
            init_byte_range: Some("720@0".to_string()),
            variants: Vec::new(),
            segments: vec![
                MediaSegment {
                    index: 0,
                    url: "https://cdn.example.com/seg0.ts".to_string(),
                    duration_secs: 4.5,
                    key_uri: Some("https://cdn.example.com/enc.key".to_string()),
                    key_iv_hex: Some("0x0102".to_string()),
                    byte_range: None,
                },
                MediaSegment {
                    index: 1,
                    url: "https://cdn.example.com/seg1.ts".to_string(),
                    duration_secs: 6.0,
                    key_uri: None,
                    key_iv_hex: None,
                    byte_range: Some("1024@720".to_string()),
                },
            ],
            subtitles: Vec::new(),
        };
        let mut keys = HashMap::new();
        keys.insert(
            "https://cdn.example.com/enc.key".to_string(),
            vec![0x00, 0x11, 0xab, 0xff],
        );

        let manifest = build_hls_playback_manifest(&parsed, "ts", &keys);
        let json = serde_json::to_value(&manifest).unwrap();

        assert_eq!(json["version"], 1);
        assert_eq!(json["mediaSequence"], 42);
        assert_eq!(json["targetDurationSecs"], 6.0);
        assert_eq!(json["isLive"], false);
        assert_eq!(json["segExt"], "ts");
        assert_eq!(json["initSegmentFile"], "init.mp4");
        assert_eq!(json["initSegmentUrl"], "https://cdn.example.com/init.mp4");
        assert_eq!(json["initByteRange"], "720@0");
        assert_eq!(json["keysHex"]["https://cdn.example.com/enc.key"], "0011abff");
        assert_eq!(json["segments"][0]["index"], 0);
        assert_eq!(json["segments"][0]["file"], "seg_000000.ts");
        assert_eq!(json["segments"][0]["keyUri"], "https://cdn.example.com/enc.key");
        assert_eq!(json["segments"][0]["keyIvHex"], "0x0102");
        assert_eq!(json["segments"][1]["index"], 1);
        assert_eq!(json["segments"][1]["file"], "seg_000001.ts");
        assert_eq!(json["segments"][1]["byteRange"], "1024@720");
    }
}
