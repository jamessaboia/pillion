# SPEC-04 — Coolwalk HMI Redesign, Live Spotify Now Playing & Play/Pause, Phone Battery, App Launch & JPEG Budget

- **Status:** Implemented (automated unit tests `:composeApp:testAndroidHostTest` & debug APK `:androidApp:assembleDebug` green; ready for sofa preview & Yamaha XMAX 300 field test)
- **Target bike:** Yamaha XMAX 300 2026 (`006-B3952-03`, `MODEL_IXWW22`, `480×234`, NaviLite over Bluetooth Classic RFCOMM)
- **Scope modules:** `:composeApp` (pure dashboard model/controller/action seam, Compose phone preview & media-access prompt, unit tests) and `:androidApp` (optimized Coolwalk `XmaxDashRenderer`, `XmaxBatteryMonitor`, `XmaxMediaNotificationListener` + `XmaxMediaSessionBridge`, `AndroidXmaxActionExecutor`, `CaptureService` & `MainActivity` wiring). No `iosApp/` or `androidApp/.../sdl/` changes.

## 1. Objective

Transform the proven SPEC-03 screen-off `CastMode.XMAX_DASH` launcher into a true **Yamaha XMAX 300 Coolwalk-style cockpit** that follows every rule in `.agents/skills/xmax-hmi-ux/SKILL.md`, eliminates left-LCD gauge redundancy, brings JPEG size down to **≤ 5–6 KB/frame (~13–15 FPS)**, and wires real phone telemetry, live Spotify Now Playing + Play/Pause, and safe app launching.

Specifically, SPEC-04 delivers:
1. **Zero-redundancy Coolwalk HMI (`480×234`):**
   - Removes the duplicated **Speedometer** and **Clock** from the right TFT (both already live permanently on the XMAX 300 left LCD) while **keeping `svc=65` (`MCU_VEHICLE_SPEED_UPDATE`) silently parsed and stored** in `XmaxDashController` for future background logic.
   - Replaces the left column with a **top Phone Status Strip** (`BT LIVE/WAIT/SIM` + live **Phone Battery %** with charging indicator) and a tall **Dynamic Hero Card** (`192×184 px`) that:
     - **State 1 (Highest priority — Action Feedback):** Turns the entire Hero Card into an unmistakable, high-contrast full-card confirmation/warning panel (green for success, amber for warning/not-installed/locked/permission needed, cyan for native menu diagnostics) for `2500 ms` — completely replacing the subtle `22 px` bottom strip from SPEC-03.
     - **State 2 (Music Active):** Automatically displays **live Spotify Now Playing** (bold track title, artist, playing status, and `▲▲ Pause` hint) whenever Spotify (or active media) is playing.
     - **State 3 (Idle / Paused):** Displays a rich **Focused App Summary** for the currently selected right-column card (e.g., `Google Maps · READY · ▲▲ Open`, `Waze · NO APP`, or `Spotify · PAUSED · <track> · ▲▲ Play` / `Enable Media Access` hint when permission is missing).
   - Expands the right vertical 3-card launcher deck (**Google Maps**, **Waze**, **Spotify**) across the usable upper canvas (`y = 6..186 px`, `56 px` cards aligned top-to-bottom with the left column), preserving 1:1 physical ▲ (`51`) / ▼ (`52`) vertical mapping, the **`50 px` pure dark left safe gutter (`x = 0..50 px`)** clear of Yamaha's native ▲/▼ overlay, and the **`46 px` bottom safe zone (`y = 188..234 px`)** clear of Yamaha's native `"Estrada"` (`CUR_ROAD_NAME_UPDATE svc=3`) overlay bar.
2. **RFCOMM JPEG Budget (`≤ 5–6 KB/frame` for ~13–15 FPS):**
   - Drops `XmaxDashRenderer.DEFAULT_JPEG_QUALITY` from `55` to **`42`** (within the `40–45` HMI rule target).
   - Simplifies visual geometry (removes the bottom strip and extra micro-pill boxes, uses flat dark surfaces, clean single borders, bold legible typography) to cut encoded `480×234` frame size from `~9–10 KB` (~10 FPS) down to **≤ 5–6 KB** (~13–15 FPS), verifiable directly in `XmaxPreviewScreen`.
3. **Real Phone Integrations (Screen-Off Resilient):**
   - **Phone Battery (`XmaxBatteryMonitor`):** Live `%` + charging state via sticky `ACTION_BATTERY_CHANGED` (zero runtime permissions).
   - **Spotify Now Playing + Play/Pause (`XmaxMediaNotificationListener` + `XmaxMediaSessionBridge`):** Uses standard Android `NotificationListenerService` + `MediaSessionManager` (one-time Android Notification Access permission, no Spotify login/OAuth/SDK needed). Reads track title, artist, and playing/paused state live and executes direct **Play/Pause** (`transportControls.play()` / `pause()`) when confirming the **Spotify** card (`▲▲` or `Select 49`) — works 100% with the phone screen off/locked in the pocket.
   - **Google Maps / Waze App Launch (`AndroidXmaxActionExecutor`):** When confirming **Google Maps** or **Waze** (`▲▲` or `Select 49`), opens the app via `PackageManager.getLaunchIntentForPackage(...)` (`FLAG_ACTIVITY_NEW_TASK`) if the phone is unlocked/interactive; if the phone is locked/screen-off (where Android 16 blocks background activity launches), displays a clear amber Hero Card warning (`Unlock phone to open`) without disrupting the Bluetooth stream.

### HMI Review Gate Compliance (`.agents/skills/xmax-hmi-ux/SKILL.md`)
1. **Zero duplicated left-LCD gauges:** Speedometer and Clock are completely removed from rendered output (`svc=65` remains background-only).
2. **Safe left gutter (`x >= 32 px`):** Pure `#090C10` dark margin from `x = 0..30 px`; all left-column elements start at `x = 32 px`.
3. **1:1 vertical natural mapping:** Right-side 3-card stack moves physically Up on `svc=51` and Down on `svc=52`.
4. **Unmistakable confirmations:** Full `192×184 px` high-contrast Hero Card takeover (green/amber/cyan fill + bold ≥ 20 px headline) replaces the 22 px bottom bar.
5. **RFCOMM JPEG budget:** `DEFAULT_JPEG_QUALITY = 42` + clean flat surfaces targeting `≤ 5–6 KB/frame` at `480×234` (live byte-size indicator in `XmaxPreviewScreen`).

## 2. In-Scope vs. Out-of-Scope

### In-Scope
1. **Pure KMP Model, Action Seam & Controller (`:composeApp`):**
   - `XmaxDashModel.kt`:
     - Add `XmaxPhoneBattery(percent: Int, isCharging: Boolean)` and `XmaxNowPlaying(title: String, artist: String, isPlaying: Boolean, packageName: String = PKG_SPOTIFY)`.
     - Update `XmaxFeedbackKind` (`CONFIRMED`, `WARNING`, `DIAGNOSTIC`) and `XmaxActionFeedback(title: String, subtitle: String, kind: XmaxFeedbackKind, expiresAtMs: Long)` for high-impact Hero Card rendering.
     - Add `XmaxActionOutcome` (`Success(title, subtitle)` / `Warning(title, subtitle)`) and `fun interface XmaxActionExecutor { fun execute(item: XmaxMenuItem, state: XmaxDashState): XmaxActionOutcome }`.
     - Update `XmaxDashState`: remove `clockText`; keep `speed: XmaxSpeedReading?` (silent `svc=65` storage); add `battery: XmaxPhoneBattery?`, `nowPlaying: XmaxNowPlaying?`, `mediaAccessGranted: Boolean`.
   - `XmaxDashController.kt`:
     - Accept injectable `actionExecutor: XmaxActionExecutor` (defaulting to a safe preview/no-op executor so existing call patterns and unit tests stay simple).
     - On confirm (`DOUBLE_UP` or `SELECT_49`):
       - If `!item.installed`, produce `XmaxFeedbackKind.WARNING` (`title = item.label`, `subtitle = "Not installed ($viaTag)"`).
       - If `item.installed`, execute `actionExecutor.execute(item, current)` inside `runCatching` (never crashing `MirrorEngine`), map outcome to `CONFIRMED` or `WARNING` Hero feedback (2500 ms), and log `xmax-dash: confirm item=... outcome=... via=...`.
     - Add state update helpers: `updateBattery(battery: XmaxPhoneBattery?)`, `updateNowPlaying(nowPlaying: XmaxNowPlaying?)`, `setMediaAccessGranted(granted: Boolean)`.
     - Update `snapshot(now: Long = nowMs()): XmaxDashState` (no `clockText` parameter needed).
     - Keep `svc=65` (`MCU_VEHICLE_SPEED_UPDATE`) silently parsed and stored in `state.speed` + logged under `xmax-dash: speed=...`.
2. **Coolwalk Renderer & Dirty-Cached `ScreenSource` (`:androidApp`):**
   - `XmaxDashRenderer.kt`:
     - Set `DEFAULT_JPEG_QUALITY = 42`.
     - Layout on `480×234` virtual canvas (`x = 0..30 px` pure `#090C10` safe gutter):
       - **Left Status Strip (`x = 32..224`, `y = 8..34`):** Connection indicator (`BT LIVE` green / `BT WAIT` amber / `SIM` cyan) on the left; flat battery icon + bold `%` (and `+`/`⚡` charging accent, amber when `≤ 20%`) on the right.
       - **Left Dynamic Hero Card (`x = 32..224`, `y = 40..224`):**
         - Priority 1 (`activeFeedback != null`): Full-card high-contrast fill (`#14532D` green / `#452708` amber / `#0C3554` cyan) + bright 2 px border + large bold glyph + ≥ 20 px uppercase headline + crisp 13 px subtitle.
         - Priority 2 (`nowPlaying != null && nowPlaying.isPlaying`): Spotify green accent dot + `NOW PLAYING`, bold 19 px track title (up to 2 wrapped lines with ellipsis), 13.5 px artist line, and subtle `▲▲ Pause` hint when Spotify is focused (or `Spotify` footer).
         - Priority 3 (Idle / Paused): Larger geometric icon of `selectedItem`, bold 20 px app name, clear status line (`READY · ▲▲ Open`, `PAUSED · <track>`, `MEDIA ACCESS · Enable in App`, or `NO APP` in amber).
       - **Right Launcher Deck (`x = 234..470`, `y = 8..224`):** 3 equal `66 px` cards (9 px gap) for Google Maps, Waze, Spotify — flat dark fills, focused card with `#13233A` fill + `2.5 px` `#2997FF` border + left cyan bar, `18 px` bold app title, `12 px` contextual subtitle (Spotify dynamically shows `Playing` / `Paused` / `Music`), and clean right-aligned status text (`READY` / `PLAY` / `NO APP`, no extra bordered pill rect to save JPEG bytes).
       - **No bottom strip.**
   - `XmaxDashScreenSource.kt`:
     - Simplify `CacheKey` to `(version, hasFeedback, width, height)` (removes clock polling/string allocation).
3. **Android Live Bridges & Action Executor (`:androidApp`):**
   - `XmaxBatteryMonitor.kt` *(new)*: Reads sticky `ACTION_BATTERY_CHANGED` immediately and listens for updates while active; pushes `XmaxPhoneBattery(percent, isCharging)` to a callback/flow; safe `start()` / `stop()`.
   - `XmaxMediaNotificationListener.kt` *(new)*: Minimal `NotificationListenerService` subclass registered in `AndroidManifest.xml` solely to satisfy Android's `MediaSessionManager.getActiveSessions(ComponentName)` requirement.
   - `XmaxMediaSessionBridge.kt` *(new)*:
     - Checks `isNotificationAccessGranted(context)` and exposes `openNotificationAccessSettings(context)` (`Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`).
     - Subscribes to `MediaSessionManager.getActiveSessions(listenerComponent)` + `OnActiveSessionsChangedListener` + active `MediaController.Callback` (`onMetadataChanged`, `onPlaybackStateChanged`), prioritizing `com.spotify.music` (and falling back to any active playing media session if Spotify is not present).
     - Maps metadata (`METADATA_KEY_TITLE`, `METADATA_KEY_ARTIST`, `PlaybackState.STATE_PLAYING`) into `XmaxNowPlaying?`.
     - Provides `togglePlayPause(): XmaxActionOutcome`: uses active `MediaController.transportControls.pause()` / `play()` (works with screen off/locked); if Notification Access is missing returns `Warning("MEDIA ACCESS", "Enable in Pillion")`; if no active media session exists, dispatches `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY_PAUSE)` as best-effort and reports `Success("SPOTIFY", "Play/Pause sent")` (or launches Spotify if unlocked).
   - `AndroidXmaxActionExecutor.kt` *(new)*:
     - Implements `XmaxActionExecutor`:
       - `SPOTIFY`: delegates to `XmaxMediaSessionBridge.togglePlayPause()`.
       - `GOOGLE_MAPS` / `WAZE`: checks `KeyguardManager.isKeyguardLocked || PowerManager.isInteractive == false`; if locked, logs and returns `Warning(item.label, "Unlock phone to open")`; if unlocked, launches `packageManager.getLaunchIntentForPackage(item.packageName)` with `FLAG_ACTIVITY_NEW_TASK` inside `runCatching` and returns `Success(item.label, "Opening on phone")`.
   - `AndroidManifest.xml`: Register `XmaxMediaNotificationListener` service with `BIND_NOTIFICATION_LISTENER_SERVICE` permission and `android.service.notification.NotificationListenerService` intent-filter.
   - `CaptureService.kt`: Wire `XmaxBatteryMonitor`, `XmaxMediaSessionBridge`, and `AndroidXmaxActionExecutor` into `startXmaxDashSession(...)`, tearing them down cleanly in `onDestroy()`.
4. **Phone UI & Interactive Preview (`:composeApp` & `MainActivity.kt`):**
   - `MainActivity.kt`:
     - Remove `clockProvider` plumbing; pass `xmaxMediaAccessGranted` (refreshed on `onResume()`), `onOpenMediaAccessSettings`, and live phone `battery` / `nowPlaying` seed (or preview bridge) into `App(...)`.
   - `HomeScreen.kt` & `App.kt`:
     - Show a compact, non-intrusive 1-tap **"Enable Spotify Media Access"** hint under the XMAX Dash controls only when `!xmaxMediaAccessGranted` on Bluetooth profiles.
   - `XmaxPreviewScreen.kt`:
     - Show `480×234 JPEG · X.X KB/frame` badge colored green when `≤ 6.0 KB` and amber when `> 6.0 KB`.
     - Add a compact **Spotify Media Access** row (`Granted` vs 1-tap `Enable` button).
     - Update offline simulator controls:
       - Handlebar buttons (`▲ Up (51)`, `▼ Down (52)`, `Select (49)`, `Menu (53)`) with simulated action executor (toggling simulated Spotify Play/Pause and simulating Maps/Waze open confirmation).
       - **Spotify Simulator** chips (`Idle`, `Playing`, `Paused`) so the Hero Card states and JPEG size can be verified on the sofa in every visual state.
       - **Battery & Hidden Speed (`svc=65`)** chips (`Real`/`85%`, `18%`, `⚡ 62%`, plus `svc=65: 72 km/h` showing silent telemetry receipt in the phone UI while confirming zero speedometer appears on the TFT).
5. **Unit Tests (`:composeApp`):**
   - Update and expand `composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt` to cover:
     - Action executor invocation on `DOUBLE_UP` and `SELECT_49` (both `Success` -> `CONFIRMED` and `Warning` -> `WARNING`), plus exception safety (`runCatching`) and uninstalled-app short-circuit.
     - Battery updates (`updateBattery`), Spotify Now Playing updates (`updateNowPlaying`), and `mediaAccessGranted` state transitions + `version` increments.
     - Silent `svc=65` vehicle speed parsing and storage (verifying state retains parsed speed without affecting feedback/focus).
     - Existing navigation wrap-around, double-Up anchor restore, triple-tap guard, feedback expiry, and `MirrorEngine.onInboundFrame` integration.

### Out-of-Scope
- Spotify Next/Previous track controls or a dedicated sub-screen Player mode (planned for **SPEC-05**).
- Turn-by-turn navigation instructions or live embedded map rendering inside the XMAX TFT (planned for **SPEC-05+**).
- Album art bitmap streaming over Bluetooth (intentionally excluded to stay within the `≤ 5–6 KB` JPEG budget).
- Changes to `DashControlResponder`, `Handshake.SETUP_BURST`, `RfcommByteChannel`, `DashServer`, `iosApp/`, or `androidApp/.../sdl/`.

## 3. Exact Files to Touch

### `:composeApp`
1. `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt`
   - Add `XmaxPhoneBattery`, `XmaxNowPlaying`, `XmaxActionOutcome`, `XmaxActionExecutor`; update `XmaxFeedbackKind`, `XmaxActionFeedback` (`title`, `subtitle`), and `XmaxDashState` (remove `clockText`, add `battery`, `nowPlaying`, `mediaAccessGranted`).
2. `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt`
   - Inject `actionExecutor`, wire confirmation outcomes & `runCatching`, add `updateBattery`, `updateNowPlaying`, `setMediaAccessGranted`, remove `clockText` from `snapshot(...)`, preserve silent `svc=65` handling.
3. `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt`
   - Redesign preview controls for SPEC-04 (JPEG ≤ 6 KB budget indicator, Notification Access status/button, Spotify Idle/Playing/Paused simulator, Battery & silent `svc=65` telemetry readout).
4. `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt`
   - Wire `xmaxMediaAccessGranted`, `onOpenMediaAccessSettings`, live phone battery/media preview hooks, and remove `clockProvider` from `XmaxPreviewScreen`.
5. `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt`
   - Show a compact one-tap **"Enable Spotify Media Access"** action under XMAX Dash only when permission is not yet granted.
6. `composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt`
   - Update tests for new `XmaxActionFeedback`/`snapshot` API and add coverage for `XmaxActionExecutor`, battery, Now Playing, media-access flag, and silent `svc=65`.

### `:androidApp`
7. `androidApp/src/main/AndroidManifest.xml`
   - Declare `XmaxMediaNotificationListener` (`NotificationListenerService`).
8. `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt`
   - Full Coolwalk HMI redesign (no speed/clock, no 22 px bottom strip, top `BT + Battery %` bar, dynamic Hero Card with full-card confirmation takeover / Spotify Now Playing / focused app summary, 3 taller 66 px launcher cards) + `DEFAULT_JPEG_QUALITY = 42`.
9. `androidApp/src/main/kotlin/app/pillion/android/XmaxDashScreenSource.kt`
   - Remove `clockProvider` and update `CacheKey` to `(version, hasFeedback, width, height)`.
10. `androidApp/src/main/kotlin/app/pillion/android/XmaxBatteryMonitor.kt` *(new)*
    - Sticky + live `ACTION_BATTERY_CHANGED` monitor.
11. `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt` *(new)*
    - Minimal `NotificationListenerService` entry point for `MediaSessionManager`.
12. `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaSessionBridge.kt` *(new)*
    - Live Spotify/media metadata + playback state observer and Play/Pause command dispatcher (screen-off safe).
13. `androidApp/src/main/kotlin/app/pillion/android/AndroidXmaxActionExecutor.kt` *(new)*
    - Executes Spotify Play/Pause via `XmaxMediaSessionBridge` and launches Maps/Waze when unlocked (or returns locked-phone warning).
14. `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt`
    - Start/stop `XmaxBatteryMonitor` and `XmaxMediaSessionBridge`, inject `AndroidXmaxActionExecutor` into `XmaxDashController` during `startXmaxDashSession(...)`.
15. `androidApp/src/main/kotlin/app/pillion/MainActivity.kt`
    - Track Notification Access permission state on `onCreate`/`onResume`, pass `onOpenMediaAccessSettings`, seed preview battery/media state, remove `clockProvider`.

### Docs (post-implementation sync)
16. `docs/xmax-dash/ARCHITECTURE.md`
    - Update the `CastMode.XMAX_DASH` map with the new battery/media/action classes and updated renderer/controller responsibilities.

## 4. Observable Acceptance Criteria

1. **Zero Left-LCD Redundancy:** Rendered `480×234` XMAX Dash frames display **no speedometer and no clock**; injecting `svc=65` frames still updates `XmaxDashState.speed` and logs `xmax-dash: speed=...` silently in background.
2. **Coolwalk Left Column & Safe Gutter:**
   - `x = 0..30 px` remains pure `#090C10` (clear of Yamaha's native ▲/▼ overlay).
   - Top status strip shows live Bluetooth status (`LIVE` / `WAIT` / `SIM`) and real Phone Battery `%` (plus charging indicator).
   - Dynamic Hero Card displays:
     - Full-card high-contrast confirmation/warning takeover on any `DOUBLE_UP` (`51+51`), `SELECT_49`, or native menu command (`48`/`50`/`53`/`54`), automatically reverting after `2500 ms`.
     - Live Spotify **Now Playing** (track title + artist) automatically whenever Spotify is playing.
     - **Focused App Summary** when Spotify is idle/paused (including paused track hint when focused on Spotify, or `Enable Media Access` hint when permission is not granted).
3. **JPEG Size & RFCOMM FPS Budget:** Encoded `480×234` JPEG frames across all 3 Hero states (Idle, Spotify Now Playing, Confirmation Takeover) measure **≤ 6.0 KB** in `XmaxPreviewScreen` (target `4.0–5.8 KB`, supporting `~13–15 FPS` on the XMAX 300).
4. **Live Spotify Play/Pause (Screen-Off Safe):** With Notification Access enabled and Spotify running on the phone, confirming the Spotify card (`▲▲` or `Select 49`) toggles Play/Pause immediately — even with the phone screen locked/off — and updates the Hero Card with unmistakable confirmation feedback followed by the updated playback state.
5. **Safe Maps/Waze Launch:** Confirming installed Google Maps or Waze opens the app when the phone is unlocked and shows a green Hero confirmation; when the phone is locked/screen-off, displays an amber `Unlock phone to open` Hero card and keeps the Bluetooth stream running with zero errors.
6. **Clean Build & Tests:** `./gradlew :composeApp:testAndroidHostTest` and `./gradlew :androidApp:assembleDebug` pass with zero errors and no regressions to upstream `CastMode.MIRROR`, `CastMode.DASH`, or `DashControlResponder`.

## 5. Verification Steps

1. **Automated Unit Tests:**
   ```bash
   ./gradlew :composeApp:testAndroidHostTest
   ```
   Verify all `XmaxDashControllerTest` and existing protocol/engine tests pass.
2. **Debug APK Build:**
   ```bash
   ./gradlew :androidApp:assembleDebug
   ```
3. **Sofa Verification (`XmaxPreviewScreen` on Samsung S23):**
   - Open **Preview** and check the `480×234 JPEG · X.X KB/frame` badge across Idle, Spotify Playing, and Confirmation Takeover states — confirm **≤ 6.0 KB**.
   - Toggle the Yamaha ▲/▼ overlay guide and verify zero text/border enters `x = 0..30 px`.
   - Tap **Enable** for Spotify Media Access, grant Pillion Notification Access in Android Settings, start a song in Spotify, and verify real track/artist + Play/Pause toggle work directly.
4. **Bike Field Test (Yamaha XMAX 300 2026 — after APK install):**
   - Start **XMAX Dash**, lock Samsung S23 screen in pocket with Spotify playing.
   - Verify Hero Card shows live track/artist + phone battery % + `BT LIVE`, and frame rate reaches **~13–15 FPS** (`≤ 6 KB/frame` in `logcat.txt`).
   - Navigate with ▲ (`51`) / ▼ (`52`), confirm Spotify with `▲▲` (`51+51`) to pause/resume music with screen off, and confirm Google Maps to verify unmistakable full-card Hero feedback.
   - Export diagnostic logs (`Settings -> Share diagnostic logs`) and record real observations in `docs/xmax-dash/XMAX_NOTES.md`.
