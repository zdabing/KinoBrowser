# Design System: KinoBrowser Native Craft

**Stitch Project ID:** `6073784108202981238` (`projects/6073784108202981238`)  
**Design System Asset:** `assets/5472556447853247734`  
**Target Platform:** Android Native (Kotlin + Jetpack Compose + Material 3 + `KinoUI`) — Cross-Platform Ready (iOS SwiftUI)

---

## 1. Visual Theme & Atmosphere

KinoBrowser adopts a **Minimal Native Craft** aesthetic that blends the tactile clarity of Apple iOS with ergonomic squircle softness, implemented directly on **Jetpack Compose + Material 3** (`KinoTheme` + `KinoComponents`) with zero third-party UI library lock-in.

* **Everyday Browsing (Light-First, Adaptive Dark):** An airy, calm **Soft Alabaster** canvas that recedes quietly behind content, elevating **Pure Crisp White** squircle cards through tonal contrast and whisper-thin hairline borders rather than heavy drop shadows. Controls are anchored in the lower one-third of the viewport so every primary browser action stays within natural single-handed thumb reach.
* **Cinema Playback (Always-Dark Immersive):** Transitioning into the native Media3 player smoothly switches the stage to **Pure OLED Pitch**, stripping away chrome in favor of smoked translucent HUD pills, luminous Cobalt Sapphire scrub tracks, and theater-grade typography.
* **Density & Rhythm:** Generous vertical breathing room on entry/empty states paired with compact, scannable grouped lists (`52dp`–`56dp` row height) in Settings, Extensions, and Downloads.

---

## 2. Color Palette & Semantic Tokens

Every token below maps directly to Stitch `namedColors` and Jetpack Compose / Material 3 (`KinoTheme.colors`) roles, providing full **Light**, **Dark**, **Android 12+ Monet Dynamic**, and **Cinema OLED** coverage.

### 2.1 Light Mode (Primary Daytime Theme)

| Semantic Role | Descriptive Name | Hex | Usage |
| :--- | :--- | :--- | :--- |
| `background` / `surface` | Soft Alabaster | `#F8F9FB` (`#F5F6F8`) | Root screen canvas and grouped list backdrop |
| `surfaceContainerLowest` | Pure Crisp White | `#FFFFFF` | Elevated squircle cards, modal sheets, floating omnibox |
| `surfaceContainerLow` | Cloud Mist | `#F3F4F6` | Secondary containers, input fills, inactive chips |
| `surfaceContainer` | Cool Fog | `#EDEEF0` | Segmented control tracks, subtle badges |
| `surfaceContainerHigh` | Silver Veil | `#E7E8EA` | Pressed/selected subtle container states |
| `primary` | Deep Cobalt | `#0052D6` | High-contrast text links and active icons |
| `primaryContainer` | Cobalt Sapphire | `#246BFD` | Primary pill CTAs, active tabs, progress tracks, active switch fill |
| `primaryFixed` | Ice Periwinkle | `#DBE1FF` | Soft icon badge tints and selected card washes |
| `secondary` | Emerald Guard | `#006D43` (`#16A369`) | Privacy Shield active state, HTTPS lock, ad-block badges |
| `secondaryContainer` | Mint Aura | `#7DF7B5` | Soft privacy hero pill background |
| `tertiary` | Cinema Indigo | `#4949D4` (`#5B5CE6`) | 4K HDR / HLS video sniffer badges and media capture highlights |
| `tertiaryFixed` | Lavender Mist | `#E1DFFF` | Media sniffer icon container tint |
| `onSurface` | Obsidian Ink | `#191C1E` | Primary titles, body headlines, high-emphasis copy |
| `onSurfaceVariant` | Slate Ink | `#424655` | Subtitles, domain URLs, secondary metadata |
| `outline` | Cool Pewter | `#626576` | Muted placeholders, disabled controls, timestamps (≥4.5:1 on light canvas) |
| `outlineVariant` | Hairline Mist | `#C2C6D8` (20%–35% alpha) | `0.6dp`–`1dp` card borders and grouped list dividers |
| `warning` | Amber Guard | `#C26D00` | Speed / concurrency / relay cooldown status accents |
| `error` | Crimson Alert | `#BA1A1A` | Destructive actions, failed downloads, security warnings |

### 2.2 Dark Mode (Adaptive System / Night Theme)

| Semantic Role | Descriptive Name | Hex | Usage |
| :--- | :--- | :--- | :--- |
| `background` / `surface` | Deep Charcoal | `#0E1116` | Root dark screen canvas |
| `surfaceContainerLowest` | Elevated Slate | `#171B22` | Squircle cards and grouped containers |
| `surfaceContainerLow` | Carbon Layer | `#1E242E` | Inputs, segmented tracks, inactive chips |
| `surfaceContainerHigh` | Steel Tint | `#272F3B` | Pressed states and elevated modal sheets |
| `primaryContainer` | Luminous Sapphire | `#3B82FF` | Primary pill CTAs, active nav, progress tracks |
| `secondary` | Neon Mint | `#34C77B` | Privacy Shield active indicators and verified badges |
| `tertiary` | Electric Indigo | `#7C7EFF` | Media sniffer pills and 4K HDR tags |
| `onSurface` | Frost White | `#F1F3F6` | Primary text and active icons |
| `onSurfaceVariant` | Cool Silver | `#9AA3B2` | Secondary copy, domains, helper labels |
| `outline` | Muted Slate | `#8B95A5` | Muted metadata and secondary captions (≥4.5:1 on dark card) |
| `outlineVariant` | Graphite Hairline | `#2D3542` | Subtle `0.6dp`–`1dp` dark card separators |

### 2.3 Cinema Player Canvas (Always-On OLED Dark)

| Semantic Role | Descriptive Name | Hex / Value | Usage |
| :--- | :--- | :--- | :--- |
| `cinemaCanvas` | Pure OLED Pitch | `#090A0D` | Zero-distraction full-bleed player background |
| `cinemaHudGlass` | Smoked Frosted Glass | `rgba(255, 255, 255, 0.12)` + `20dp` blur | Top HUD icons, gesture feedback pill, control chips |
| `cinemaHudBorder` | Crystal Hairline | `rgba(255, 255, 255, 0.10)` | `1dp` crisp edge around frosted HUD surfaces |
| `cinemaScrubActive` | Cobalt Beam | `#246BFD` | Played timeline segment + soft glow thumb |
| `cinemaScrubBuffer` | Translucent Vapor | `rgba(255, 255, 255, 0.35)` | Buffered HLS/DASH stream track |
| `cinemaSubtitleText` | Pure Cinema White | `#FFFFFF` + soft black drop shadow | Crisp live bilingual subtitle rendering |

---

## 3. Typography Rules & Scale

* **Primary Typeface:** System sans-serif (`FontFamily.SansSerif`, Roboto / MiSans / Noto Sans CJK SC; `KinoTypography` maps all Material 3 roles).
* **Technical / Telemetry Typeface:** `FontFamily.Monospace` with `fontFeatureSettings = "tnum"` strictly for video timestamps (`08:42 / 24:15`), download speeds (`12.4 MB/s`), bitrates (`HEVC · 60 FPS`), and URL domains. Minimum legible font size across UI badges and captions is `11sp` (`10sp` allowed only inside dense player HUD micro-labels).
* **Weight Philosophy:** Rely on **Bold (700)** for top-level headers and key stats, **SemiBold (600)** for card titles and pill CTAs, **Medium (500)** for controls and chips, and **Regular (400)** for explanatory body copy. Tight negative letter-spacing (`-0.02em`) on large titles keeps headings crisp and native.

| Token Level | Size / Line Height | Weight | Tracking | Usage |
| :--- | :--- | :--- | :--- | :--- |
| `display-brand` | `28sp` / `34sp` | Bold (700) | `-0.03em` | Onboarding hero headline, Start-page `Kino` wordmark |
| `title-large` | `22sp` / `28sp` | Bold (700) | `-0.02em` | Collapsible TopAppBar titles (`扩展与隐私`, `媒体与下载`) |
| `title-medium` | `17sp` / `23sp` | SemiBold (600) | `-0.01em` | Bottom sheet headers, grouped section headers, card headlines |
| `body-primary` | `15sp` / `21sp` | Medium (500) | `0em` | Setting rows, extension names, omnibox input text |
| `body-secondary` | `13sp` / `19sp` | Regular (400) | `0em` | Feature descriptions, helper copy, empty-state guidance |
| `label-pill` | `12sp` / `16sp` | SemiBold (600) | `+0.01em` | Status pills (`4K HDR`, `HLS 加密流`, `强劲`), filter chips |
| `mono-telemetry` | `12sp` / `16sp` | Medium (500) | `0em` (`tnum`) | Playback timecodes, download progress metrics, domains |
| `caption-nav` | `10sp` / `14sp` | Medium (500) | `0em` | Bottom navigation bar labels and Cinema secondary tool labels |

---

## 4. Geometry, Radius & Elevation

KinoBrowser replaces sharp boxes with smooth **continuous squircle curvature** and clear elevation hierarchy:

* **Full Pill Capsules (`999dp`):** Primary CTA buttons, floating Omnibox address bar, segmented switchers, filter chips, privacy status pill, and floating Cinema HUD chips.
* **Modal Bottom Sheets (`28dp`–`32dp` top corners):** Top-rounded native `KinoModalBottomSheet` (Material 3 `ModalBottomSheet`) containers with a centered `40dp × 4dp` grab handle pill.
* **Primary Squircle Cards (`20dp`–`24dp`):** Grouped settings cards, speed-dial grid card, onboarding value cards, hero privacy summary card, and empty-state container.
* **Nested Sub-Cards & Thumbnails (`12dp`–`16dp`):** Individual speed-dial favicon tiles (`14dp`), video thumbnails (`12dp`), quality selector options (`14dp`), and 2-column tab preview cards (`18dp`).

### Depth & Elevation Strategy (`KinoElevation` & `KinoRadius`)
1. **Level 0 — Resting Canvas & Cards (`0dp` shadow):** Flat Soft Alabaster (`#F8F9FB`), `KinoTopBar` (`56dp`), `KinoAppBottomNavBar` (`56dp`), unified browser bottom bar (`56dp`), and resting `KinoCard` surfaces (`20dp` radius, `0.6dp` hairline border, `shadowElevation = 0dp` by default).
2. **Level 1 — Floating Overlays (`2dp`–`4dp` shadow):** `KinoCard(elevated = true)` reserved for floating video sniffer bar (`2dp`), active redirect/MSE popovers (`4dp`), and omnibox/tabs overlays (`0dp` flat dock with `0.6dp` top hairline).
3. **Level 2 — Modal Sheets & Motion (`KinoMotion`):** Soft scrim (`rgba(9, 10, 13, 0.55)`) behind native `KinoModalBottomSheet` (which always plays `sheetState.hide()` before dismissing), animated route `Crossfade` (`180ms` `FastOutSlowInEasing`), and `0.98` scale press feedback on CTAs and clickable cards. Standardized radii (`KinoRadius`): `16dp` list rows, `20dp` cards, `28dp` overlays/sheets.

---

## 5. Component Specifications

* **Primary Pill CTA Button:** Full-width or centered pill (`52dp` height, `999dp` radius), Cobalt Sapphire (`#246BFD`) fill, pure white `15sp` SemiBold label, subtle scale-down (`0.98`) press feedback.
* **Secondary Pill CTA Button:** Soft Cloud Mist (`#EDEEF0`) fill with Cobalt (`#0052D6`) label, `44dp`–`48dp` height, used for empty-state recovery actions (`前往浏览发现视频`).
* **Unified Single-Row Bottom Browser Bar:** Single compact `56dp` edge-to-edge bar + `navigationBarsPadding()` (`0dp` resting shadow, top `0.6dp` hairline separator, zero outer floating card chrome) with a `2dp` top linear progress track during page load. Layout on web pages stays fixed at 4 outer buttons so the URL capsule keeps comfortable width: `48dp` Back `←` · `48dp` Home `⌂` (hidden on the Start Page; returns to the Start Page) · flexible center `40dp` capsule Omnibox (`[🔍] domain.com [↻/×]`; incognito pages show a compact Incognito glyph before the domain) · `48dp` Tab Counter `[N]` · `48dp` Quick Menu `···` (with subtle Cobalt active dot when downloads/media are active). Forward `→` (when forward history exists) and the site privacy-shield shortcut live inside the Quick Menu `···`; the secondary-screen bottom navigation's `浏览` destination returns to the active browser tab without clearing the current webpage. Top-level tabs (`浏览器`, `护盾`, `媒体`, `设置`) omit redundant TopBar back buttons when the bottom nav bar is visible.
* **Grouped Squircle Settings Card:** Pure white `20dp` squircle (`KinoCard`, `0dp` shadow by default) wrapping `>=56dp` rows (`KinoSettingRow`) separated by `0.6dp` inset hairline dividers (`16dp` horizontal inset). Switch rows use whole-row `Modifier.toggleable(role = Role.Switch)` with `KinoSwitch` (`48dp × 28dp` visual pill inside a `48dp`-tall touch region, `#246BFD` ON / `#EDEEF0` OFF).
* **Floating Video Sniffer Pill:** Compact icon-only brand capsule (`46dp` height, Cobalt Sapphire gradient `#246BFD` → `#0052D6`, pure white `22dp`–`24dp` icons inside `42dp` hit areas, zero text labels) anchored cleanly **below** the active web `<video>` bottom-right edge (`rectBottom + 8dp`) so it never occludes webpage player controls: Download `↓` · Picture-in-Picture `▣` · Cinema Fullscreen `⛶`.
* **Video Downloader Bottom Sheet (v3 — `12-downloader-sheet-v3.png`):** Unified resource checklist modal sheet: stream probe header with refresh icon + URL badge, detected video/audio & external subtitle selection cards (`HLS` / `MP4` / `DASH` badges, audio-only/subtitles metadata), playlist folder tag field + presets, subtle raw-stream toggle (`保留原始分片流 (TS/HLS)`), and primary download CTA + remote NAS/LAN push section.
* **Segmented Control:** `42dp` full-pill track (`#EDEEF0`) with `4dp` inner padding and sliding pure-white active thumb (`shadow-sm`), used for `常规标签 / 无痕浏览` and `书签 / 历史`.

---

## 6. Mobile Native Layout & Ergonomics

* **Safe-Area Enforcement (Mandatory):**
  * Top bars apply `statusBarsPadding()` and `displayCutoutPadding()` (landscape Cinema Player respects punch-hole/notch cutouts on both sides).
  * Bottom docks, modal bottom sheets, and Cinema control decks apply `navigationBarsPadding()` and `imePadding()` (when Omnibox keyboard is open) so controls never collide with the Android gesture navigation pill.
* **One-Handed Thumb Zone Architecture:**
  * Primary interactive controls (Omnibox address bar, Back/Forward/Media/Tabs/Menu bar, New Tab `+` FAB, Downloader primary CTA, Cinema timeline + pills) reside in the **bottom 35% of the viewport**.
  * The upper viewport stays focused on passive reading, brand calm, and visual previews (top privacy pill, speed-dial cards, 2-column tab thumbnails).
* **Touch Targets & Grid:**
  * Outer screen horizontal margin: `16dp`.
  * Vertical card spacing: `12dp`–`16dp`; internal card padding: `16dp`.
  * Minimum interactive hit target: `48dp × 48dp` across all icon buttons, switch rows, and chips.

### 6.1 Dual-Orientation Cinema Player Ergonomics
* **Landscape Full-Screen (`05a-cinema-landscape.png` — Primary Cinema Mode):**
  * 100% edge-to-edge full-bleed widescreen video frame; controls live strictly inside auto-hiding (`3s`) translucent top/bottom gradient scrims so >75% of the film frame remains unobstructed.
  * Strict horizontal safe-area clearance (`displayCutoutPadding()` + `24dp` inset) on both left and right edges to clear camera punch-holes and curved displays.
  * Left-middle floating Lock icon (`44dp` frosted circle) prevents accidental palm/finger touches.
  * Bottom HUD stays strictly **single-row** beneath the slim Cobalt scrub bar (`Play/Next/Volume` left · `4K HDR / 1.0x / 中英双语 / 比例 / 后台听音 / Exit` right). Low-frequency controls (subtitle styling, decoder telemetry, audio tracks, sleep timer) open on demand inside a **right-edge translucent slide-in drawer**.
* **Portrait Single-Handed (`05b-cinema-portrait.png` — Seamless Browsing Transition):**
  * Top `statusBarsPadding()` clears the notch/status bar above an edge-to-edge `16:9` player frame featuring minimal HUD and a prominent bottom-right `全屏` rotate trigger.
  * Below the `16:9` stage, zero dead black void: title + single-line hardware telemetry pills (`MB/s`, `HLS`, `1080P · 60fps`, `HDR10+`) + 5-slot thumb action bar (`离线下载 / 投屏 / 画中画 / 后台听音 / 字幕`) + segmented `播放列表 / 同页嗅探源` queue.
* **9:16 Vertical Video Auto-Fit:** Automatically detects portrait aspect-ratio streams (`height > width`) and expands edge-to-edge vertically with a minimal bottom scrub overlay.

---

## 7. Redesigned Information Architecture & Complete State Matrix

### 7.1 Streamlined Navigation Hierarchy (Replacing Legacy Scattered Menus)

```text
KinoBrowser App
├── [First Launch] Onboarding Flow (Privacy Shield opt-in + Bookmark import)
├── Main Browser Shell (Single-Handed Bottom Dock)
│   ├── Start Page (Privacy Pill · Resume Card w/ Loading Bar · 4x2 Speed Dial · Sniffer Ready Banner)
│   ├── Active Web Canvas (GeckoView / WebView + Top Slim Progress + Floating Video Sniffer Pill)
│   ├── Omnibox & Tab Switcher (Regular / Incognito Segmented Switch · 2-Col Previews · Clipboard Chip · Bottom Focused Omnibox)
│   ├── Quick Action Sheet (Bookmarks · History · Find in Page · Desktop UA · Site Shield)
│   └── Downloader Bottom Sheet (v3 Checklist · Stream Quality · Subtitles · Playlist Folder · Remote Push)
├── Cinema Player — Dual-Orientation Native Stage (Media3 ExoPlayer · OLED Dark)
│   ├── 05A Landscape Full-Screen (Primary): 100% full-bleed widescreen · auto-hide top/bottom translucent gradient HUD · left/right displayCutoutPadding · left-edge Lock button · single-row pill strip · right slide-in drawer for Subtitle Style / Decoder / Sleep Timer
│   ├── 05B Portrait Single-Handed (Transition): Edge-to-edge 16:9 video stage + rotate-fullscreen button · title & stream telemetry pills · 5-icon quick action bar · Playlist & Sniffed Video Sources queue (zero dead void)
│   └── 9:16 Vertical Stream Auto-Fit: Full-bleed vertical video with slim bottom scrub bar
├── Media & Downloads Hub (Filter Pills · Storage Bar · Active HLS/DASH Tasks · Offline Library)
├── Privacy Shield Center (`护盾` Tab: Shield Metrics Hero · 4 Core Toggles + Expandable Advanced Protection · Rules Sheet)
└── System Settings (Appearance & Monet Swatches · Search Engine & Address Bar Segmented Control · Cinema Gestures & Threads · Storage & Engine Info)
```

### 7.2 Mandatory UI States Coverage

| State Type | Trigger / Scenario | Native Visual Specification |
| :--- | :--- | :--- |
| **Onboarding** | First app launch | 3 value cards + opt-in Privacy Shield switch + skip & bookmark import (`01-onboarding.png`) |
| **Loading State** | Web page load / Resume tab / Media buffering | `2dp` Cobalt-to-Emerald animated progress bar on Omnibox / Resume Card (`02-browser-home.png`); blurred poster + measured throughput (`MB/s`) in Cinema Player |
| **Empty State** | No offline videos / No bookmarks / No extensions / No tabs | Serene centered white squircle card with minimalist line illustration, clear 1-line title, 2-line guidance copy, and secondary pill recovery CTA (`07-media-library-empty.png`) |
| **Active Task State** | Concurrent HLS/DASH/AES-128 download | Dedicated top task card with `HLS` badge, live percentage, `MB/s` speed, decryption/relay status, and circular Pause/Cancel controls (`07-media-library-empty.png`) |
| **Error / 403 Relay State** | Expired stream token / Offline network | Inline amber/crimson status pill inside task card ("令牌已过期 · 正在静默刷新" or "网络中断 · 点击断点续传") without discarding `.part` segments |

---

## 8. Stitch Generated Screen Assets

All high-fidelity previews and source HTML exports are stored in `.stitch/designs/`:

1. `01-onboarding.png` — `KinoBrowser 新用户引导` (`dfcb5ad5faab401ea408da6971a4697d`)
2. `02-browser-home.png` — `KinoBrowser 极简主页` (`5232716772db42568be907bc7998af13`)
3. `03-tabs-omnibox.png` — `KinoBrowser 多标签管理与搜索控制台` (`01292920616443f8ac9369e239c3fb91`)
4. `04-downloader-sheet.png` — `KinoBrowser 视频嗅探与下载底栏面板` (`0bae54e82d944895bfda016b65f646db`)
5. `05a-cinema-landscape.png` — `KinoBrowser 全屏横屏电影级原生播放器` (`48ab20d490d14f63a8195794fe6cef26`)
6. `05b-cinema-portrait.png` — `KinoBrowser 竖屏原生电影级播放器` (`1983ad53f07e45ea8e38fbca2c84875a`)
7. `06-extensions-privacy.png` — `KinoBrowser 扩展与隐私控制中心` (`992af0630ef34ca28af846503be4507f`)
8. `07-media-library-empty.png` — `KinoBrowser 媒体与下载` (`035c471b013c4e0fbeaaa4f485367833`)
9. `08-settings.png` — `KinoBrowser 系统设置` (`269b52e579324179833e39250cc7382a`)
10. `09-app-icon-concepts.png` — `KinoBrowser 图标设计方案展板` (`b57881734e6c4748a482e0606fcb31a4`)
11. `10-active-web-single-bar.png` — `KinoBrowser 视频网页与悬浮嗅探胶囊` (`859886138dc54e5f893db2f5b7c9b7a1`)
12. `11-downloader-sheet-v2.png` — `KinoBrowser 视频下载浮层面板` (`572f38fdf3504d6e9bdbbc9cd682061a`)

---

## 9. Brand Mark & Android Adaptive Icon Specification

KinoBrowser's official icon (**Concept A — Cobalt Prism K**) replaces the legacy `Z` monogram with a sculpted geometric **`|▶` K-Play Prism** combining the vertical stem of **Kino** and a forward-pointing **Cinema Play** wedge:

* **Canvas & Adaptive Safe Zone:** `108dp × 108dp` vector viewport; all foreground geometry sits strictly inside the central `66%` (`72dp`) safe circle (`x: 34..76`, `y: 33..75`) so Squircle, Circle, Teardrop, and Rounded-Square launcher masks never clip the emblem.
* **Background Layer (`ic_launcher_background.xml`):** Diagonal Cobalt Sapphire gradient (`#347CFF` → `#246BFD` → `#0044C7`) with a soft `14%` white top-left optical sheen and a `22%` Cinema Indigo (`#5B5CE6`) bottom-right ambient glow.
* **Foreground Layer (`ic_launcher_foreground.xml`):** Rounded vertical stem (`10.5dp × 42dp`, full capsule ends) paired across a `4.5dp` optical gap with a sculpted forward-pointing Play prism in Pure White → Ice Periwinkle (`#FFFFFF` → `#DCE8FF`), grounded by an `18%` Deep Cobalt (`#00174A`) contact shadow.
* **Monochrome Layer (`ic_launcher_monochrome.xml`):** Solid pure-white `#FFFFFF` K-Play silhouette without gradients or shadows for crisp Android 13+ Material You / Monet themed icon tinting.
* **In-App Brand Parity (`KinoBrandIcon`):** Onboarding hero emblem and Start Page `Kino` wordmark render directly from `R.drawable.ic_launcher_monochrome` over the Cobalt Sapphire gradient squircle.
