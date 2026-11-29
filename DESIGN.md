# KinoBrowser Design Document

KinoBrowser uses **Miuix (`compose-miuix-ui/miuix`)**, a Xiaomi HyperOS-styled Jetpack Compose / KMP design library (`top.yukonga.miuix.kmp`). All surface tokens, squircle containers, top app bars, bottom sheets, dialogs, switches, and dynamic Monet color schemes come directly from `MiuixTheme` and `ThemeController`.

---

## Information Architecture (IA)
1. **Browser Home & Engine Canvas (`GeckoView` / `System WebView`)**
   - Full-bleed browser surface with top Cốc Cốc-style address bar, Miuix squircle start-page speed-dial `Card` grid, pull-to-refresh indicator, and bottom 5-slot navigation bar.
   - Full-screen Omnibox featuring a rounded capsule `BasicTextField`, Current Page Action Card (Site Favicon, Title, Host, Share/Copy/Edit with cursor-at-end long-URL editing), clipboard card, 4-column favicon shortcuts, and live suggestion card.
2. **Floating Video Toolbar**
   - Anchored cleanly below the active `<video>` rect (or bottom-right fallback) with Download, PiP, and Cinema Fullscreen Takeover actions.
3. **Extensions Manager & Interactive Popup Modal (`gecko` primary flavor)**
   - Miuix `Scaffold` + `TopAppBar` + grouped squircle `Card`s showing engine status, Chrome Web Store URL/ID & Firefox `.xpi` installer, local `.crx`/`.xpi`/`.zip` picker, `SuperSwitch` toggles, options shortcut, and Miuix `SuperDialog` popup modal for extension UIs.
4. **Downloader & Tabs Bottom Sheets (`SuperBottomSheet`)**
   - Native Miuix `SuperBottomSheet` containers backed by the root `MiuixPopupHost`: video thumbnail + duration badge, editable title (`TextField`), `TabRowWithContour` format selector, quality selection `Card`s, playlist group chips, and primary CTA.
5. **Cinema Player Screen (Media3 ExoPlayer)**
   - Immersive dark cinema canvas with blurred poster loader, auto-hiding HUD, lock toggle, live `SubtitleView` customizer, gesture HUD, `AnalyticsListener` telemetry, `PixelCopy` screenshot, and Miuix `SuperDialog` DLNA cast picker.
6. **Settings, Bookmarks, History & Privacy Center**
   - Built with Miuix `Scaffold`, collapsible `TopAppBar`, `SmallTitle`, grouped `Card`s, `SuperSwitch`, `SuperDropdown`, `SuperCheckbox`, `SuperArrow`, and `ThemeController` supporting System/Light/Dark + HyperOS Default / Monet Dynamic / custom seed palettes.
