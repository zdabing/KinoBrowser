# KinoBrowser (`com.zweb.browser`) Roadmap

KinoBrowser is an Android-first (and cross-platform-ready) privacy & media browser combining **Quetta-style one-handed web video interaction**, **Cốc Cốc-style player controls**, **cinema-grade Media3 HUD**, **Kino Compose Material 3 UI**, **Unified Chromium (`androidx.webkit` + bundled `cronet-embedded`)**, and a **dual-protection encrypted-token download engine** powered by **Rust Core + UniFFI**.

---

## Core Architecture Decisions
- **Unified Single-APK Chromium Engine**:
  - **Chromium WebKit (`androidx.webkit`)**: Kernel-level Multi-Profile incognito isolation (`ProfileStore`), `WebMessageListener` cross-frame bridge, `COOKIE_INTERCEPT`, Back-Forward Cache, Service Worker interception, and native media sniffing via `ZWebViewController` + `ChromiumBrowserEngine`.
  - **Bundled Chromium Networking (`org.chromium.net:cronet-embedded`)**: HTTP/2, HTTP/3 (QUIC), Brotli, and Chrome TLS fingerprints via `CronetHttpClient` for manifest probing and remote pushes (`StreamDock` / `FluxDown`).
- **Video Playback Engine**: Single native engine — **AndroidX Media3 (ExoPlayer)** only (HLS / DASH / MP4 / AES-128 / live subtitle styling / PiP / background audio / `PixelCopy` screenshot / SSDP DLNA cast). Zero `libmpv` bloat.
- **Cross-Platform Core**: Rust crate `core/zbrowser-core` compiled via `cargo-ndk` + `uniffi-bindgen` (`0.28.3`), plus portable `shared-scripts/*.js`.
- **Encrypted Token Download Strategy**:
  1. **Active Session Lease Renewal (Primary)**: Capture short-lived token TTL & refresh context, renewing before expiration and serving cleanly through `LocalMediaProxy`.
  2. **403 Auto-Relay Fallback**: Suspend on HTTP `401`/`403`, silently reload page context via `SilentTokenRelayManager`, patch URL auth parameters (`patch_token_url`) without losing completed `.part` segments, and resume.

---

## Milestones
- **Phase 0 — Foundation & Design System**: Kino Compose UI system, Rust Core + UniFFI bindings, unified `:app` Chromium + Cronet APK, GitHub Actions CI.
- **Phase 1 — Browser Shell, Privacy Shield & Sniffing**: One-handed collapsible bottom address bar, multi-tab management with Multi-Profile incognito isolation, `ZWebViewController` + `WebMessageListener` cross-frame sniffer, Privacy Shield Center (EasyList/EasyPrivacy + cosmetic hiding + fingerprint/WebRTC guards), Quetta-style Downloader bottom sheet.
- **Phase 2 — Cinema Player (Media3 ExoPlayer)**: Blurred poster loader with measured throughput, HUD auto-hide, lock button, horizontal quality pill switcher, live `SubtitleView` customizer, gesture HUD, `AnalyticsListener` real decoder telemetry, `PixelCopy` screenshot, SSDP/SOAP DLNA cast.
- **Phase 3 — Encrypted Token Downloader & Remuxing**: Multi-threaded HLS/DASH/MP4 download service, AES-128 decryption, lease renewal + headless 403 auto-relay, ADTS AAC normalization, `MediaDataSource` TS→MP4 & DASH A/V remuxing, sidecar subtitles, remote push (`StreamDock` / `FluxDown`), playlist grouping.
- **Phase 4 — Cross-Platform Expansion**: Port Rust Core + `shared-scripts` to iOS (SwiftUI + AVPlayer) and Desktop (Tauri).
