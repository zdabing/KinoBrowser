# KinoBrowser (`com.zweb.browser`) Roadmap

KinoBrowser is an Android-first (and cross-platform-ready) privacy, extension, & media browser combining **Quetta-style one-handed web video interaction**, **Cốc Cốc-style player controls**, **cinema-grade Media3 HUD**, **Miuix (HyperOS Compose UI)**, **Mozilla GeckoView full WebExtensions + Chrome CRX conversion**, and a **dual-protection encrypted-token download engine** powered by **Rust Core + UniFFI**.

---

## Core Architecture Decisions
- **Dual-Flavor Browser Kernels**:
  - **`gecko` (Primary Full-Extension Flavor)**: Mozilla GeckoView `138` (`arm64-v8a`) with native WebExtensions (`uBlock Origin`, `Tampermonkey`, `Immersive Translate`, etc.), Chrome `.crx`/`.zip` auto-conversion via Rust (`crx.rs`), interactive extension popups, and a built-in privileged sniffer WebExtension (`webRequest` + `all_frames` + `nativeMessaging`).
  - **`lite` (Lightweight Flavor)**: Android System WebView (`arm64-v8a` + `armeabi-v7a`) sharing the exact same UI, Media3 player, and Rust download engine.
- **Video Playback Engine**: Single native engine — **AndroidX Media3 (ExoPlayer)** only (HLS / DASH / MP4 / AES-128 / live subtitle styling / PiP / background audio / `PixelCopy` screenshot / SSDP DLNA cast). Zero `libmpv` bloat.
- **Cross-Platform Core**: Rust crate `core/zbrowser-core` compiled via `cargo-ndk` + `uniffi-bindgen` (`0.28.3`), plus portable `shared-scripts/*.js` & built-in WebExtension scripts.
- **Encrypted Token Download Strategy**:
  1. **Active Session Lease Renewal (Primary)**: Capture short-lived token TTL & refresh context, renewing before expiration and serving cleanly through `LocalMediaProxy`.
  2. **403 Auto-Relay Fallback**: Suspend on HTTP `401`/`403`, silently reload page context via `SilentTokenRelayManager`, patch URL auth parameters (`patch_token_url`) without losing completed `.part` segments, and resume.

---

## Milestones
- **Phase 0 — Foundation & Design System**: Miuix (`compose-miuix-ui/miuix`) UI system, Rust Core + UniFFI bindings, `:app` (`gecko` & `lite` flavors), GitHub Actions CI assembling both `gecko` and `lite` APKs.
- **Phase 1 — Browser Shell, Extensions & Sniffing**: One-handed collapsible bottom address bar, multi-tab management, built-in privileged `webRequest` sniffer WebExtension (`gecko`) & `ZWebViewController` (`lite`), CRX2/CRX3→Gecko converter, Extensions Manager + interactive Popup modal, Quetta-style Downloader bottom sheet.
- **Phase 2 — Cinema Player (Media3 ExoPlayer)**: Blurred poster loader with measured throughput, HUD auto-hide, lock button, horizontal quality pill switcher, live `SubtitleView` customizer, gesture HUD, `AnalyticsListener` real decoder telemetry, `PixelCopy` screenshot, SSDP/SOAP DLNA cast.
- **Phase 3 — Encrypted Token Downloader & Remuxing**: Multi-threaded HLS/DASH/MP4 download service, AES-128 decryption, lease renewal + headless 403 auto-relay, ADTS AAC normalization, `MediaDataSource` TS→MP4 & DASH A/V remuxing, sidecar subtitles, playlist grouping.
- **Phase 4 — Cross-Platform Expansion**: Port Rust Core + `shared-scripts` to iOS (SwiftUI + AVPlayer) and Desktop (Tauri).
