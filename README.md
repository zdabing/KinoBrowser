# KinoBrowser

An Android privacy, extension, and media browser built with **Kotlin + Jetpack Compose ([Miuix](https://github.com/compose-miuix-ui/miuix))**, **Mozilla GeckoView / System WebView**, **AndroidX Media3 (ExoPlayer)**, and a **Rust Core + UniFFI** backend.

---

## Features

- **Dual-Flavor Browser Engines**
  - **`gecko` (Primary)**: Mozilla GeckoView `138` (`arm64-v8a`) with native Firefox `.xpi` WebExtensions, Chrome `.crx` / `.zip` automatic conversion in Rust (`crx.rs`), interactive extension popups, and a privileged media-sniffer WebExtension.
  - **`lite` (Lightweight)**: Android System WebView (`arm64-v8a` + `armeabi-v7a`) sharing the exact same UI, Media3 player, and Rust download engine.
- **Miuix HyperOS UI & Cốc Cốc-Inspired Navigation**
  - Powered by [`compose-miuix-ui/miuix`](https://github.com/compose-miuix-ui/miuix) (`MiuixTheme`, `ThemeController`, `Scaffold`, `TopAppBar`, `Card`, `SuperBottomSheet`, `SuperDialog`, `SuperSwitch`, `SuperDropdown`) with System / Light / Dark and Monet dynamic palettes.
  - Full-screen Omnibox with top capsule search pill, Current Page Action Card (site favicon, title, domain, share/copy/cursor-at-end long-URL editing), 4-column favicon speed dials, pull-to-refresh, and tabbed browsing.
- **Ad-Blocking & Privacy Protection**
  - Dynamic EasyList / EasyPrivacy rule engine in Rust (`adblock.rs`) with automatic 24-hour background subscription updates, per-site shield toggles, custom rules, popup/redirect blocking, WebRTC guard, and deterministic fingerprint protections.
- **Cinema Player & Multi-Threaded Media Downloader**
  - Single-engine **Media3 (ExoPlayer)** cinema player with axis-locked brightness/volume/seek gestures, long-press speed boost, live subtitle styling, PiP, background audio, `PixelCopy` screenshots, and SSDP/SOAP DLNA casting.
  - Concurrent Rust HLS/DASH/MP4 downloader (`downloader.rs`) with AES-128 decryption, disguised-TS/fMP4 handling (`TsToMp4Remuxer`), session lease renewal, 403 auto-relay fallback, and playlist grouping.

---

## Repository Layout

```text
├── android/                  # Android app (:app with gecko & lite flavors)
├── core/zbrowser-core/       # Rust core crate (downloader, adblock, crx, crypto, UniFFI)
├── shared-scripts/           # Portable injected JS (privacy shield, video/subtitle bridge)
├── .github/workflows/        # GitHub Actions CI (Rust test/clippy + Gecko/Lite APK build)
├── DESIGN.md                 # UI architecture notes
└── PLAN.md                   # Project roadmap
```

---

## Building from Source

### Prerequisites
- Rust toolchain (`cargo`, `cargo-ndk`) with targets `aarch64-linux-android` and `armv7-linux-androideabi`
- Android SDK (`platforms;android-35`, `build-tools;35.0.0`, `ndk;27.2.12479018`)
- JDK 17 & Gradle `8.10.2`

### 1. Run Rust Tests & Lints
```bash
cargo test --manifest-path core/zbrowser-core/Cargo.toml
cargo clippy --manifest-path core/zbrowser-core/Cargo.toml --all-targets -- -D warnings
```

### 2. Build Rust Native Libraries & UniFFI Bindings
```bash
mkdir -p android/app/src/main/assets/scripts
cp shared-scripts/*.js android/app/src/main/assets/scripts/

(cd core/zbrowser-core && cargo ndk -t arm64-v8a -t armeabi-v7a -o ../../android/app/src/main/jniLibs build --release --lib)
(cd core/zbrowser-core && cargo run --features bindgen --bin uniffi-bindgen -- \
  generate --library ../../android/app/src/main/jniLibs/arm64-v8a/libzbrowser_core.so \
  --language kotlin --out-dir ../../android/app/build/generated/source/uniffi)
```

### 3. Assemble Android APKs
```bash
gradle -p android :app:assembleGeckoDebug :app:assembleLiteDebug --no-daemon
```

---

## Acknowledgements
- [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix)
- Mozilla GeckoView
- AndroidX Media3 (ExoPlayer)
- Mozilla UniFFI
