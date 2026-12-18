# SPEC-07 — XMAX Touring Rebrand, Spotify Album Art, TFT Flicker Fix & Waze Readiness

## Objective
Elevate the Yamaha XMAX 300 (2026) dashboard from a Pillion fork prototype into an **exclusive, touring-focused XMAX 300 cockpit app** with its own visual identity, CarPlay-style **Spotify Album Art** on the TFT Hero Card, a two-layer **NaviLite frame-streaming stability fix** to eliminate brief black flickers on the XMAX 300 TFT, and **Waze Free-Drive (route-free)** readiness.

> **Approved Brand Name:** **`XMAX Ride`** (`Touring Cockpit · XMAX 300` / `Cockpit de Viagem · XMAX 300`). All user-facing brand strings are centralized in `AppStrings.kt` + `AndroidManifest.xml`.

---

## In Scope

### 1. CarPlay-Style Spotify Album Art on the 480×234 TFT
- **Local `MediaMetadata` extraction (`XmaxMediaSessionBridge.kt`):**
  - Read album artwork locally from active `MediaController.metadata` (`METADATA_KEY_ALBUM_ART` → fallback `METADATA_KEY_ART` → `METADATA_KEY_DISPLAY_ICON`), requiring zero network calls or Spotify OAuth.
  - Center-crop and downscale the artwork once per track change to a `64×64 px` thumbnail encoded as compact JPEG/PNG bytes (`albumArtBytes: ByteArray?`), immediately recycling temporary Android bitmaps to prevent memory leaks during long rides.
  - Expose optional `albumArtBytes: ByteArray? = null` on KMP-safe `XmaxNowPlaying` (with content-aware `equals`/`hashCode` so `emitIfChanged` and `XmaxDashScreenSource` dirty-checking stay exact).
- **Hero Card CarPlay layout (`XmaxDashRenderer.kt`, inside verified `x = 52..236`, `y = 36..186`):**
  - Top row (`y = 45..97`): **`52×52 px`** rounded-8 (`radius = 8f`) album cover on the left (`x = 63..115`) with a subtle `1 px` `#2A3648` border; graceful fallback to a dark rounded square containing the green Spotify vector emblem when artwork is unavailable.
  - Top-right (`x = 123..226`): high-contrast status pill (`● TOCANDO` / `● PLAYING` in emerald or `PAUSADO` / `PAUSED` in Yamaha blue) + compact Spotify brand tag.
  - Full-width metadata block (`x = 63..226`, `163 px` wide): bold **`17.5 px`** Track Title (single ellipsized line) + **`13 px`** Artist line below it, keeping full legibility at arm's length.
  - Bottom divider (`y = 156`) + existing contextual handlebar hint (`▲ Próxima · ▼ Play`, etc.) at `y = 175`, clear of the `46 px` bottom native bar (`y <= 186`).
  - Cache decoded `Bitmap` inside `XmaxDashRenderer` keyed by `albumArtBytes` identity/hash so static re-renders avoid repeated decoding.
  - Add synthetic sample cover artwork in `XmaxPreviewScreen.kt` when simulating Spotify so the WYSIWYG preview and exact JPEG KB/frame badge can be inspected on the phone before field testing.
  - **Intentional JPEG budget note:** At crisp quality `45`, a `52×52 px` cover (2.4% of canvas area) adds ~`0.5–1.2 KB` (target ~`5–7.5 KB/frame`), which pairs cleanly with change-driven transmission below (sent once per track/state change instead of 10×/sec).

### 2. Exclusive XMAX 300 Touring Rebrand, Clean Home & PolyForm Compliance
- **Unified Yamaha Touring Design System (`Theme.kt`, `res/`, Compose brand mark):**
  - Shift phone Compose theme from Pillion's teal (`#34D8C8`) to the unified XMAX Touring palette: Obsidian Asphalt (`#090C10` / `#0F141D`), Yamaha Touring Blue (`#2997FF`) primary accent, Emerald (`#22C55E`) readiness/active state, and Road Amber (`#F59E0B`) attention-only accent (dark mode default, matching the bike TFT seamlessly).
  - Replace launcher icon (`ic_launcher_foreground.xml`, `ic_launcher_background.xml`, adaptive XMLs) and in-app logo with a crisp pure-vector **"Horizon Crest"** emblem (forward navigation chevron framed by XMAX-inspired angled side arcs in Yamaha Blue → Cyan on `#090C10`).
  - Update Android launcher label in `AndroidManifest.xml` (`android:label`) and notification listener label while **keeping `applicationId = "app.pillion"` untouched** so existing Wireless Debugging ADB pairing and Android 16 Restricted Settings permissions remain intact on upgrade.
- **XMAX-Exclusive Navigation & Clean Touring Home (`App.kt`, `HomeScreen.kt`, `SettingsScreen.kt`):**
  - Lock the app to the XMAX 300 NaviLite Bluetooth profile automatically on startup (skip the multi-bike MT-07 / Tracer `OnboardingScreen` picker entirely).
  - Remove legacy **Mirror Screen (`CastMode.MIRROR`)** and standalone **Virtual Display (`CastMode.DASH`)** launch buttons and upstream `ExperimentalDialog` / GitHub `UpdateDialog` from the Home flow.
  - Redesign `HomeScreen.kt` around touring clarity:
    1. Brand header with new vector emblem, app name, compact `"Yamaha XMAX 300 · Bluetooth"` badge, and Settings button.
    2. Compact 2-item **Pre-Ride Readiness Card** (*Mídia & Navegação* + *Mapa Real na Tela*) with semantic emerald/amber pills.
    3. Concise 3-step touring quick-start guide.
    4. Single full-width Yamaha-Blue primary CTA (**"Iniciar Cockpit"** / **"Parar Cockpit"**) + sleek **"Simulador TFT"** secondary action.
    5. Clean live-session telemetry panel while connecting/streaming (BT status, live/static-idle frame indicator, KB/frame).
  - Streamline & localize `SettingsScreen.kt` (PT-BR & EN via `AppStrings.kt`):
    - Remove `Motorcycle / Change head unit`, `Wi-Fi link`, upstream `Updates`, and raw `Mirroring` settings.
    - Keep: **Appearance** (Dark/Light/System), **Live Map Setup** (Wireless Debugging pairing wizard + status), **Diagnostics** (Share diagnostic logs `.zip`), and **About & Licenses**.
  - **Mandatory PolyForm Noncommercial 1.0.0 Compliance:**
    - Add an in-app **About & Licenses** section/dialog displaying:
      - `PolyForm Noncommercial License 1.0.0` (`https://polyformproject.org/licenses/noncommercial/1.0.0`)
      - Verbatim required attribution: `Required Notice: Copyright 2026 the Pillion authors`
      - Third-party dependency notices summary (`THIRD-PARTY-NOTICES.md` reference).
    - Keep repo-root `LICENSE.md` and `THIRD-PARTY-NOTICES.md` intact.
- **Brand & Road-Bar Copy (`AppStrings.kt`, `XmaxDashModel.kt`):**
  - Replace all user-facing `"Pillion"` copy in `AppStrings.kt` (`tftEnableInApp`, `tftLiveMapOffSubtitle`, `dashOnboardStep1Sub`, `dashOnboardStep2Sub`, etc.) and `DEFAULT_XMAX_ROAD_BAR_TEXT` with the chosen XMAX touring brand name, adding all new Settings/About/Home strings in both **PT-BR** and **EN**.

### 3. Eliminate Brief Black Flickers on the XMAX 300 TFT (`MirrorEngine.kt`, `CaptureService.kt`)
- **Root-cause hypothesis from SPEC-06 field evidence:** Static Menu/Spotify screens had 0 disconnects, 0 `IMAGE_ACK_TIMEOUT`s, and 0 black frames from our renderer, yet flickered briefly even at 10 fps and JPEG quality 34/45. `MirrorEngine.streamLoop()` currently re-transmits the exact same JPEG 10×/sec nonstop and never pauses on `svc=56`, forcing unnecessary Yamaha CCU JPEG decodes and framebuffer swaps.
- **Layer A — Change-driven frame delivery (`deduplicateStaticFrames`):**
  - Add opt-in `deduplicateStaticFrames: Boolean = false` and `staticFrameKeepaliveMs: Long = 0L` parameters to `MirrorEngine` (default `false` preserves upstream/existing test semantics; `CaptureService` enables `deduplicateStaticFrames = true` for `CastMode.XMAX_DASH`).
  - Before calling `sendImage(jpeg)`, compare against `lastSentFrame` (`jpeg === lastSentFrame || (jpeg.size == lastSentFrame.size && jpeg.contentEquals(lastSentFrame))`). When unchanged and no keepalive/forced refresh is due, skip `sendImage`, drain/await `outboundControl` cleanly, and poll lightly (`SILENT_SCREEN_POLL_MS`).
  - Transition `_state.value` to `MirrorState.Streaming(...)` immediately upon the **first** acknowledged frame (instead of waiting for a 1000 ms multi-frame window), and continue refreshing periodic diagnostic telemetry even during static silence (`session: sent=X skippedStatic=Y paused=Z lastKb=K ...`).
- **Layer B — Protocol `svc=55` / `svc=56` content-stream gating:**
  - Track `contentStreamingAllowed` in `MirrorEngine.streamLoop()` when `deduplicateStaticFrames` (or content gating) is active:
    - On inbound `svc=56 (APP_STOP_CONTENT_UPDATE_REQUEST)` with `contentType == 1` (`NAVI_IMAGE`): pause `sendImage` writes while keeping `outboundControl` and inbound dispatch active.
    - On inbound `svc=55 (APP_START_CONTENT_UPDATE_REQUEST)` with `contentType == 1`: resume `sendImage` and set `forceResendFrame = true` so the current screen is immediately re-painted onto the TFT after the `DashControlResponder` refresh burst.
  - Also ensure `XmaxDashScreenSource` invalidates its cached frame when `nowPlaying?.albumArtBytes` changes (already tracked via `controller` state `version` increments on `updateNowPlaying`).

### 4. Waze Free-Drive (Route-Free) Readiness
- **Startup grace for Waze GL initialization (`XmaxHybridScreenSource.kt`):**
  - Increase `STARTUP_GRACE_MS` from `3000L` to `5000L` so Waze's heavier cold-start OpenGL map initialization never triggers a premature empty-black auto-return (`≤ 1.8 KB` for `1.5 s` still auto-returns cleanly once running).
- **Waze ongoing navigation notifications (`XmaxMediaNotificationListener.kt`):**
  - Extend package filter from `PKG_GOOGLE_MAPS` alone to `setOf(PKG_GOOGLE_MAPS, PKG_WAZE)` so Waze route notifications (when routing) can also feed the TBT Hero Card and `svc=3` native bottom bar seamlessly alongside Google Maps.
- **Waze launcher & live-map parity:** Verify Waze resolves cleanly via `XmaxInstalledAppsResolver` and promotes onto `Scale22` (`1056×528 @ 160 dpi`, `DashMargins(50, 46)`) just like Google Maps, enabling CarPlay-style Free Drive (map + alerts without an active route).

---

## Out of Scope
- Modifying `iosApp/` or SDL USB code (`androidApp/.../sdl/`).
- Changing `applicationId = "app.pillion"` or package namespaces (`app.pillion.*`).
- Removing underlying `MirrorEngine` / `DashModeScreenSource` / `MediaProjectionScreenSource` backend classes (keep upstream transport/core intact; only remove legacy modes from the XMAX user-facing UI flow).
- New multi-screen touring features (e.g., trip summary, custom POI shortcuts, embedded offline vector map) — reserved for SPEC-08.
- Modifying `LICENSE.md` or removing any upstream copyright/license notices.

---

## Exact Files to Touch
- **Shared Core & Protocol (`:composeApp`):**
  - `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt` (deduplicate static frames, immediate `Streaming` state on first ACK, `svc=55`/`56` content gating + forced resend, diagnostic telemetry)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt` (`XmaxNowPlaying.albumArtBytes` with custom `equals`/`hashCode`, updated `DEFAULT_XMAX_ROAD_BAR_TEXT`)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` (new brand name, full PT-BR & EN localization for Home, Settings, About/Licenses, Onboarding/ADB instructions, TFT strings)
- **Phone UI & Visual Identity (`:composeApp`):**
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/Theme.kt` (Yamaha Touring Blue `#2997FF` on `#090C10`/`#0F141D` dark palette)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/BrandMark.kt` *(new)* (reusable pure Compose vector "Horizon Crest" XMAX Touring emblem)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt` (auto-bind XMAX NaviLite profile, skip bike-picker onboarding, remove Mirror/standalone Dash/upstream update UI wiring)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt` (clean XMAX Touring Home with brand header, Readiness Card, 3-step guide, single Cockpit CTA + TFT Preview)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/SettingsScreen.kt` (XMAX-only localized Settings + About & PolyForm Noncommercial 1.0.0 / `Required Notice: Copyright 2026 the Pillion authors` dialog)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt` (sample album art in Spotify simulator + updated copy)
- **Android Host, Renderer & Resources (`:androidApp`):**
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaSessionBridge.kt` (local `METADATA_KEY_ALBUM_ART` / `ART` / `DISPLAY_ICON` extraction, center-crop 64×64 compression & bitmap cleanup)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt` (CarPlay Spotify Hero Card with `52×52 px` rounded album art, cached bitmap decode, graceful Spotify-icon fallback)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxHybridScreenSource.kt` (`STARTUP_GRACE_MS = 5000L` for Waze cold-start)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt` (accept both `PKG_GOOGLE_MAPS` and `PKG_WAZE`)
  - `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` (enable `deduplicateStaticFrames = true` for `CastMode.XMAX_DASH` + localized foreground notification title)
  - `androidApp/src/main/AndroidManifest.xml` (update `android:label` to chosen brand name; keep `applicationId` unchanged)
  - `androidApp/src/main/res/values/ic_launcher_background.xml`, `androidApp/src/main/res/drawable/ic_launcher_foreground.xml` *(new vector)*, `androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml` (adaptive vector launcher icon)
- **Unit Tests (`:composeApp` & `:androidApp`):**
  - `composeApp/src/commonTest/kotlin/app/pillion/core/MirrorEngineTest.kt` (static frame deduplication, immediate `Streaming` state on first ACK, `svc=56` pause, `svc=55` resume + immediate frame resend)
  - `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxDashControllerTest.kt` (`XmaxNowPlaying` album art equality/change propagation)
  - `composeApp/src/commonTest/kotlin/app/pillion/core/i18n/AppStringsTest.kt` (verify zero leftover `"Pillion"` user-facing brand strings in PT-BR/EN except explicit PolyForm license notice)
- **Docs:**
  - `docs/xmax-dash/ARCHITECTURE.md` (sync updated seams & files after implementation)

---

## Observable Acceptance Criteria
1. **Spotify Album Art on TFT & Preview:**
   - Playing a track on Spotify populates the `52×52 px` rounded album cover inside the Hero Card (`x = 52..236`, `y = 36..186`), keeping track title, artist, and footer hint crisp and unclipped; tracks without artwork fall back cleanly to the Spotify vector badge.
   - `XmaxPreviewScreen` displays the album cover in WYSIWYG simulation and reports exact JPEG KB/frame.
   - All 5 HMI Review Gate rules in `.agents/skills/xmax-hmi-ux/SKILL.md` pass (zero left-LCD duplication, `x >= 52 px`, `y <= 186 px`, 1:1 vertical ▲/▼ mapping, high-contrast feedback).
2. **Exclusive XMAX Touring Identity & License Compliance:**
   - App opens directly into the XMAX 300 Touring Home (zero MT-07 / Tracer / bike-picker screens, zero Mirror / standalone Dash buttons).
   - Launcher icon, Home header, and Settings use the new vector logo, chosen brand name, and Yamaha Touring Blue dark theme.
   - Settings → About / Licenses displays `PolyForm Noncommercial License 1.0.0`, the URL, and verbatim `Required Notice: Copyright 2026 the Pillion authors`, in both PT-BR and EN.
   - Upgrading over the existing debug APK preserves Wireless Debugging ADB pairing and Android 16 Notification Access (`applicationId` unchanged).
3. **TFT Flicker Mitigation (`MirrorEngine`):**
   - Unit tests confirm unchanged static frames are sent **once** (not 10×/sec), `MirrorState.Streaming` enters immediately after the first ACK, `svc=56` pauses image transmission, and `svc=55` resumes and immediately resends the latest frame.
   - Real bike verification: Menu and Spotify screens remain rock-solid without brief black flickers and zero RFCOMM drops/timeouts.
4. **Waze Free-Drive Readiness:**
   - Selecting Waze (when installed) promotes Waze cleanly onto the `Scale22` virtual display without premature black-frame bounce during cold start, exits via `▼▼`, and auto-returns to Menu if closed on the phone.

---

## Verification Steps
1. **Automated Unit Tests:**
   - `./gradlew :composeApp:testAndroidHostTest`
   - `./gradlew :androidApp:testDebugUnitTest` (or `:androidApp:assembleDebug` to verify Android vector resources, `XmaxDashRenderer`, and `XmaxMediaSessionBridge` compile cleanly).
2. **Phone WYSIWYG Verification (`XmaxPreviewScreen`):**
   - Inspect Spotify Hero Card with simulated and real Spotify album art in both PT-BR and EN; verify safe zones (`x >= 52`, `y <= 186`) and JPEG byte count.
   - Confirm clean Home screen, Settings (no MT-07/Mirror), and PolyForm notice dialog.
3. **Yamaha XMAX 300 Field Test (record results in `docs/xmax-dash/XMAX_NOTES.md`):**
   - Sit on static Menu and Spotify Deck for 2+ minutes: verify **0 black flickers**, crisp album art updating on track skip (`▲`), and clean resume after opening/closing Yamaha's native menu (`svc=56` → `svc=55`).
   - Launch Waze in Free Drive (no active route) and Google Maps with route: confirm crisp display, `▼▼` back to Menu, and export `logcat.txt` via Settings → Share diagnostic logs to confirm `sent` vs `skippedStatic` counters.
