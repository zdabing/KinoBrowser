# KinoBrowser

An Android privacy and media browser built with **Kotlin + Jetpack Compose (Material 3)**, **Chromium (`androidx.webkit` Multi-Profile + bundled Cronet)**, **AndroidX Media3 (ExoPlayer)**, **FFmpegKit**, and a **Rust Core (`zbrowser-core` + UniFFI)** backend.

---

## Key Features

### 1. Unified Chromium Engine & Core Browser UX
- **Single-APK Chromium WebKit (`androidx.webkit`)**: Kernel-level Multi-Profile incognito isolation (`ProfileStore`), frame-safe `WebMessageListener` bridge across cross-origin iframes, `COOKIE_INTERCEPT`, Back-Forward Cache, Service Worker filtering, and hardware H.264/HEVC/Widevine playback.
- **Bundled Cronet Networking (`org.chromium.net:cronet-embedded`)**: HTTP/2, HTTP/3 (QUIC), Brotli, and Chrome TLS fingerprints for media manifest probing, redirect token resolution, and remote downloader pushes.
- **Everyday Mainline Browser Features**:
  - **Address Bar & Navigation**: Switchable top (default) or bottom omnibox, 4-slot bottom navigation bar (`Browse` / `Media` / `Tabs` / `Settings`), 2-column visual Tab Switcher with live miniature Start Page & incognito cards, and Netscape HTML bookmark import/export with URL normalization.
  - **Web Dark Mode**: Adaptive `ALGORITHMIC_DARKENING` / `FORCE_DARK` synced with app Light/Dark themes and persisted per user preference.
  - **Find in Page**: Live match counter (`active/total`) with previous/next jump controls.
  - **Web Text Zoom**: Configurable `85%–150%` text scaling with quick access from Settings and Quick Menu.
  - **Managed JS Dialogs**: Custom Compose handling for `alert` / `confirm` / `prompt` with loop-suppression protection (`不再允许此页弹窗`).
  - **Per-Site Desktop Mode**: Remembers Desktop UA per registrable domain across tab switches and reloads.
- **Material 3 Craft UI**: Light, Dark, and Android 12+ Monet Dynamic palettes, unified **Material Icons Rounded** iconography, minimal orbital adaptive app icon with Android 13+ monochrome support, and matching light/dark cold-start window backgrounds.

### 2. Privacy Shield & Ad-Blocking
- **Rust AdBlock Engine (`adblock-rust`)**: Dynamic EasyList, EasyPrivacy, AdGuard, and uBlock filter subscriptions with automatic background refresh and SHA-256 `.dat` binary snapshot caching.
- **Cosmetic & URL Hygiene**: CSS element hiding (`ad_cosmetic_collapse.js`), `clearurls.rs` tracking parameter stripping & redirect unwrapping, popup/external-scheme blocking, WebRTC IP guard, third-party cookie blocking, and deterministic browser fingerprint randomization.

### 3. Cinema Player, 3-Layer MSE Recorder & Multi-Threaded Downloader
- **Media3 Cinema Player**: Always-dark OLED theater stage with axis-locked brightness/volume/seek gestures, long-press playback speed boost, external subtitle loading & styling, PiP, background audio playback, `PixelCopy` screenshots, and SSDP/SOAP DLNA casting.
- **3-Layer MSE Stream Recorder (`MseStreamRecorder`)**: Per-`(track, bufferId)` ABR generation splitting, ISO-BMFF `moof/traf/tfdt` decode-timestamp ordering & deduplication, persistent HTTP/1.1 Keep-Alive local proxy (`/mse/chunk`), and adaptive remuxing to `.mp4` or WebM `.mkv`.
- **Rust Media Downloader (`downloader.rs`)**: Concurrent segmented HLS/DASH/MP4 downloads with AES-128 decryption, disguised-TS/fMP4 repair (`TsToMp4Remuxer`), 3-tier HTTP 401/403 auto-relay (**L1 Active Tab → L2 Cronet Manifest Re-fetch → L3 Offscreen WebView**), playlist grouping, and remote push (`StreamDock` / `FluxDown`).

---

## Repository Layout

```text
├── android/
│   ├── app/src/main/java/com/zweb/browser/
│   │   ├── bridge/           # Kotlin facade over UniFFI bindings
│   │   ├── browser/          # WebView controller, AdBlock, sniffers, 403 token relay
│   │   ├── engine/           # BrowserEngineAdapter & ChromiumBrowserEngine
│   │   ├── network/          # Bundled Cronet HTTP/redirect/stream client
│   │   ├── player/           # Media3 controller, subtitle loader, DLNA cast, capture
│   │   ├── proxy/            # LocalMediaProxy (Keep-Alive) & MseStreamRecorder
│   │   ├── service/          # MediaDownloadService, TsToMp4Remuxer, MediaPlaybackService
│   │   └── ui/               # Compose M3 screens, TabsSheet, KinoTheme, KinoIcons
│   └── app/src/test/         # JVM unit tests (SecurityGuards, AdBlockFilter, KinoIcons)
├── core/zbrowser-core/
│   └── src/
│       ├── lib.rs            # UniFFI exports & Rust unit tests
│       ├── adblock.rs        # adblock-rust engine, subscriptions & .dat cache
│       ├── clearurls.rs      # Tracking parameter cleaner & redirect unwrapper
│       ├── downloader.rs     # Multi-threaded segment download engine & relay queue
│       ├── hls.rs / dash.rs  # M3U8 & MPD manifest parsers
│       ├── crypto.rs / token.rs / bookmarks_html.rs / error.rs
├── shared-scripts/           # Canonical injected JS (synced to android assets)
├── .github/workflows/        # CI: Rust test/clippy + JVM tests + Release APK
├── DESIGN.md                 # UI design system notes
└── PLAN.md                   # Project roadmap
```

---

## Building & Testing from Source

### Prerequisites
- **Rust**: stable toolchain + `cargo-ndk` + target `aarch64-linux-android` (`clippy` component for linting)
- **Java & Gradle**: JDK 17 & Gradle `9.3.1`
- **Android SDK**: `platforms;android-37.0`, `platforms;android-35`, `build-tools;35.0.0`, `ndk;27.2.12479018`

### 1. Run Rust Tests & Clippy Lints
```bash
cargo test --manifest-path core/zbrowser-core/Cargo.toml
cargo clippy --manifest-path core/zbrowser-core/Cargo.toml --all-targets -- -D warnings
```

### 2. Sync JS Assets & Build Rust Native Libraries / UniFFI Bindings
```bash
mkdir -p android/app/src/main/assets/scripts
cp shared-scripts/*.js android/app/src/main/assets/scripts/

(cd core/zbrowser-core && cargo ndk -t arm64-v8a -o ../../android/app/src/main/jniLibs build --release --lib)
# Generate Kotlin bindings from an unstripped host build (Linux .so / macOS .dylib):
(cd core/zbrowser-core && cargo build --lib && cargo run --features bindgen --bin uniffi-bindgen -- \
  generate --library target/debug/libzbrowser_core.so \
  --language kotlin --out-dir ../../android/app/build/generated/source/uniffi)
```

### 3. Run Android Unit Tests & Assemble Release APK
```bash
gradle -p android :app:testDebugUnitTest --no-daemon

# Uses release keystore env/properties if configured, or debug signing flag for local/PR verification:
gradle -p android :app:assembleRelease --no-daemon -PallowDebugReleaseSigning=true
```

### 4. GitHub Releases & Signing
- Pushing a `v*` tag (e.g. `v0.2.0`) or manually triggering the **Android CI** workflow (`workflow_dispatch` with `publish_release=true`) publishes a GitHub Release with the built `arm64-v8a` APK attached.
- Branch pushes and PRs run all checks and upload the APK as a workflow Artifact without creating a Release.
- Configure repository secrets `KINO_RELEASE_KEYSTORE_BASE64`, `KINO_RELEASE_STORE_PASSWORD`, `KINO_RELEASE_KEY_ALIAS`, and `KINO_RELEASE_KEY_PASSWORD` for production keystore signing (falls back to debug signing when unset).

---

## Acknowledgements
- Chromium (`androidx.webkit` & Cronet)
- AndroidX Media3 (ExoPlayer)
- Brave `adblock-rust`
- FFmpegKit
- Mozilla UniFFI
- Material Icons Rounded
