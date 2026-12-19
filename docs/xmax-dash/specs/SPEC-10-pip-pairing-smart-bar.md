# SPEC-10 — Google Maps Anti-PiP Fullscreen, In-App Pairing Resume, Smart `svc=3` Bar & Pre-Ride Readiness

## 1. Objective
Eliminate the last real-world field bug from SPEC-09 (Google Maps cropping into a Picture-in-Picture corner after unlocking the phone with an active route) while polishing daily touring ergonomics across phone onboarding, Yamaha's native `svc=3` bottom bar, pocket battery safety, and post-reboot readiness detection on the **Yamaha XMAX 300 (2026)** (`480×234`, `MODEL_IXWW22`) + Samsung Galaxy S23 (Android 16 / One UI).

## 2. Product / Rider Impact
- **Full-screen Google Maps every time:** Unlocking the phone mid-route (when Android 16 minimizes Maps into a floating PiP mini-window) and re-opening Maps on the XMAX TFT now reliably exits PiP and restores 100% full-screen map projection instead of showing a tiny cropped box in the bottom-right corner.
- **Frictionless in-app Wireless Debugging pairing:** Returning from Developer Options on Samsung One UI (even when One UI kills/recreates the background process) resumes directly on the **6-digit pairing code screen** inside XMAX Ride instead of dropping back to Home / Step 0.
- **Smarter, clearer `svc=3` native bottom bar:**
  - Pausing music in `LIVE_MAP` flashes **`|| Pausado · Baixo=Play`** (PT-BR) / **`|| Paused · Down=Play`** (EN) for `2.0 s` using 100% Yamaha CCU-safe ASCII characters.
  - Whenever a new song starts playing (via `▲` Next Track or natural playlist transition), the bottom bar reveals **`> <Title> - <Artist>`** for `3.0 s` across both Google Maps and Waze before seamlessly returning to Google Maps street/distance TBT.
  - When no TBT road is active (Waze, Maps idle, Menu) and Spotify is paused with a loaded track, the bar stays informative with **`|| Pausado · <Title>`** / **`|| Paused · <Title>`** instead of falling back to `"XMAX Ride"`.
- **Pocket low-battery safety alert:** Crossing `≤ 20%` or `≤ 10%` phone battery while discharging during `LIVE_MAP` (when the Menu's battery header is hidden) triggers a single non-intrusive `4.0 s` `svc=3` warning (`! Bateria celular 20%` / `! Phone battery 20%`) once per threshold.
- **No false-green "Live Map OK" after phone reboot:** The Home Readiness Checklist checks whether the local offline loopback channel (`DashServer` or `127.0.0.1:5555` `adbd`) is actually alive, flagging post-reboot state in amber with a 1-tap re-pair action before the rider heads out.

## 3. Scope

### In Scope
1. **Google Maps Anti-PiP Fullscreen Exit (`DashServer.kt`):**
   - Extend `DashServer.taskInfoForPackage(pkg)` (replacing simple `Pair<Int, Int>`) to inspect `taskId`, `displayId`, `windowingMode` (`configuration.windowConfiguration.getWindowingMode()`), and `bounds` via `ActivityTaskManager.getAllRootTaskInfos()`.
   - Recognize non-fullscreen windowing modes (`WINDOWING_MODE_PINNED = 2` PiP and `WINDOWING_MODE_FREEFORM = 5`) and sub-display cropped bounds.
   - **Pre-move PiP exit:** When promoting to the `VirtualDisplay` (`target > Display.DEFAULT_DISPLAY`) and the task is currently in PiP (`windowingMode == 2`) on Display 0:
     1. Expand the task out of PiP **before** moving displays (so Android 16's Shell PiP TaskOrganizer releases pinned state cleanly) using `am start --windowingMode 1 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n <component>` (or `REORDER_TO_FRONT` + `IActivityTaskManager.moveTaskToFront` fallback) and poll briefly (up to `~450 ms`, `50 ms` steps) until `windowingMode != 2`.
     2. Move the now-unpinned task onto `target` via `am display move-stack <taskId> <target>`.
   - **Post-move fullscreen & bounds enforcement (for both move and already-on-VD re-promote):**
     1. Apply `am task set-windowing-mode <taskId> 1`.
     2. Reset task bounds to fullscreen (`am task resize <taskId> 0 0 <virtualWidth> <virtualHeight>` and `IActivityTaskManager.resizeTask(taskId, null, 0)` fallback when bounds do not match the VD dimensions).
     3. Bring the activity to front on `target` with `--windowingMode 1` (`am start --display <target> --windowingMode 1 -f 0x10020000 -n <component>`).
     4. Log exact `before` and `after` `(displayId, windowingMode, bounds)` under `PillionDash` for unambiguous field verification.
   - Do **not** alter the user's global `appops PICTURE_IN_PICTURE` setting on the phone.

2. **In-App Wireless Debugging Pairing Resume (`SettingsStore.kt`, `AndroidSettingsStore.kt`, `App.kt`, `DashOnboarding.kt`, `AndroidDashSetup.kt`, `AdbPairingCoordinator.kt`):**
   - Add persisted pending-pairing timestamp (`pendingPairingUntilMs(): Long` / `setPendingPairingUntilMs(untilMs: Long)`) to `SettingsStore` / `AndroidSettingsStore` with a `15 min` TTL (`900_000 ms`).
   - Mark pending pairing active when the user taps **"Open settings"** (Step 1) or **"Open settings again"** (Step 2) in `DashOnboarding`.
   - Clear pending pairing automatically when:
     - Pairing reaches `DashStage.Connected` (in both `AdbPairingCoordinator` and `App.kt` / `DashOnboarding`),
     - User taps Close (`X`), Back to Step 0, or "Maybe later" (`onOptOut`).
   - On `App` launch/recreation (including after One UI background process kill): if `pendingPairingUntilMs > now && !dashEnabled`, automatically open `showDashOnboarding = true` directly at **`initialStep = 2`** (code entry screen) and restart `AdbPairingCoordinator` NSD discovery (`dash.startPairingAssistant()`) if not already connected/pairing so the port is auto-discovered immediately.
   - Display detected NSD port status clearly inside Step 2 (reusing `state.message` / `state.stage`) so entering just the 6-digit code in-app is effortless.

3. **Smart `svc=3` Bottom Bar Refinement (`XmaxDashModel.kt`, `XmaxDashController.kt`, `AppStrings.kt`):**
   - **Pause flash (`2.0 s`, Yamaha CCU ASCII-safe):**
     - PT-BR: `|| Pausado · Baixo=Play`
     - EN: `|| Paused · Down=Play`
     - On resume (`▼` while paused): flash `> <Title>` (or fallback `> Tocando` / `> Playing`) for `1.8 s`.
   - **New track title reveal (`3.0 s`) across Google Maps & Waze:**
     - When `updateNowPlaying()` observes a transition to a different non-blank track title while `isPlaying == true` (whether triggered by handlebar `▲` Next Track or natural playlist advance), flash `> <Title> - <Artist>` (or `> <Title>` if artist is blank) for `3000 ms` (`ROAD_BAR_TRACK_CHANGE_FLASH_DURATION_MS`) so the rider always sees the new track even during active Google Maps TBT, then automatically restore normal road-bar text (Maps street/distance or Waze track).
     - Pressing `▲` Next Track in `LIVE_MAP` still flashes `>> Próxima faixa` / `>> Next track` immediately until Spotify reports the new title, at which point the `3.0 s` new-track reveal supersedes it cleanly.
   - **Persistent paused track display when no TBT road is active (Waze / Maps idle / Menu):**
     - Update `formatXmaxRoadBarText(state, strings)` priority:
       1. Active TBT (`navGuidance` non-blank) → `"<distance> · <road/instruction>"`
       2. Spotify playing (`nowPlaying != null && isPlaying`) → `"<title> - <artist>"` (or `"<title>"`)
       3. Spotify paused (`nowPlaying != null && !isPlaying`) → `"|| Pausado · <title>"` (PT-BR) / `"|| Paused · <title>"` (EN)
       4. Idle fallback (no nav, no loaded track) → `"XMAX Ride"`

4. **One-Shot Low Phone Battery Alert on `svc=3` (`XmaxDashController.kt`, `AppStrings.kt`):**
   - Track crossed battery thresholds (`20%` and `10%`) inside `XmaxDashController.updateBattery(battery)`.
   - When `deckMode == XmaxDeckMode.LIVE_MAP`, `battery != null`, `!battery.isCharging`, and `battery.percent` crosses down to `<= 20` (not yet warned for 20) or `<= 10` (not yet warned for 10):
     - Trigger a single `4000 ms` (`ROAD_BAR_BATTERY_FLASH_DURATION_MS`) `svc=3` flash:
       - PT-BR: `! Bateria celular 20%` (using actual `%`)
       - EN: `! Phone battery 20%` (using actual `%`)
     - Reset threshold latches when phone is plugged in (`isCharging == true`) or climbs above `25%` / `15%` hysteresis respectively so there is never repeated spam.

5. **Real Post-Reboot Live Map Readiness Detection (`DashHelper.kt`, `MainActivity.kt`, `App.kt`, `HomeScreen.kt`, `AppStrings.kt`):**
   - Add `DashHelper.isOfflineCapableReady(context)`: fast (`<= 250 ms` socket timeout, off-main-thread) check returning `true` if `DashHelper.isRunning(context)` **or** loopback `adbd` (`127.0.0.1:5555`) accepts a TCP connection.
   - Expose `dashRuntimeReady: StateFlow<Boolean>` from `MainActivity` (re-checked on `onCreate` and `onResume` on `Dispatchers.IO`, and immediately set `true` when `DashStage.Connected` is reached).
   - In `HomeScreen` Readiness Checklist:
     - `dashEnabled && dashRuntimeReady` → Green **`OK`** (*"Pronto — Depuração sem fio pareada"* / *"Ready — Wireless Debugging paired"*).
     - `dashEnabled && !dashRuntimeReady` → Amber **`Parear`** / **`Re-pair`** with clear subtitle (*"Celular reiniciou — pareie novamente no Wi-Fi"* / *"Phone restarted — re-pair on Wi-Fi"*), tapping opens `DashOnboarding` directly.
     - `!dashEnabled` → Existing Amber **`Configurar`** / **`Set up`**.
   - Keep `SettingsStore.dashEnabled()` preserved so if the phone already has `adbd` on Wi-Fi/loopback or recovers on connect, nothing is destructively wiped; `CaptureService` still attempts `DashHelper.ensureRunning()` as before.

### Out of Scope
- Changes to Bluetooth RFCOMM transport (`RfcommByteChannel`), `MirrorEngine` frame pacing (`5 fps`, `65 ms` post-ACK gap, `500 ms` static keepalive), or NaviLite wire framing (`NaviLiteCodec`).
- Changes to `XmaxDashRenderer` layout/margins (`50 px` left, `46 px` bottom) or JPEG quality (`45` UI / `48` Live Map).
- Modifying `iosApp/` or SDL (`androidApp/.../sdl/`).
- Changing Android global appops for Google Maps PiP.

## 4. Exact Files to Touch
- `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt` — `TaskWindowInfo` inspection, pre-move PiP expansion, post-move fullscreen/bounds reset, and `windowingMode`/`bounds` diagnostic logs.
- `composeApp/src/commonMain/kotlin/app/pillion/core/SettingsStore.kt` — `pendingPairingUntilMs()` / `setPendingPairingUntilMs(untilMs: Long)` defaults.
- `androidApp/src/main/kotlin/app/pillion/android/AndroidSettingsStore.kt` — SharedPreferences persistence for `pending_pairing_until_ms`.
- `composeApp/src/commonMain/kotlin/app/pillion/ui/DashOnboarding.kt` — `initialStep: Int` parameter, pending-pairing mark/clear callbacks, clearer in-app Step 2 status.
- `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt` — auto-resume `DashOnboarding` at Step 2 when pending pairing TTL is valid; wire `dashRuntimeReady` into `HomeScreen`.
- `androidApp/src/main/kotlin/app/pillion/android/AdbPairingCoordinator.kt` — clear `pendingPairingUntilMs` immediately on successful background pairing.
- `androidApp/src/main/kotlin/app/pillion/android/DashHelper.kt` — `isOfflineCapableReady(context)` & `isLoopbackAdbListening()` fast probes.
- `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` — `dashRuntimeReady: MutableStateFlow<Boolean>` refreshed on `onCreate` and `onResume` (`Dispatchers.IO`).
- `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt` — render distinct post-reboot amber state in `XmaxReadinessCard` when `dashConfigured && !dashRuntimeReady`.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt` — `formatXmaxRoadBarText(state, strings)` paused-track fallback when `navGuidance == null`.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` — `2.0 s` pause flash (`|| Pausado · Baixo=Play`), `3.0 s` new-track reveal flash on track change while playing, `4.0 s` one-shot `20%` / `10%` low-battery `svc=3` alert in `LIVE_MAP` with hysteresis reset.
- `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` — all new/updated user-facing strings in both `StringsPtBr` and `StringsEn`.
- `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxDashControllerTest.kt` — unit tests covering pause flash copy, 3 s new-track reveal over Maps TBT, Waze paused fallback, and 20%/10% battery one-shot + hysteresis.
- `docs/xmax-dash/ARCHITECTURE.md` — sync architecture pointers once implemented.

## 5. HMI Review Gate (`xmax-hmi-ux`)
- **Zero left-LCD duplication:** Phone battery warning in `svc=3` is strictly phone-exclusive (the XMAX left LCD only shows bike gauges/fuel, never pocket phone battery).
- **Safe zones preserved:** Zero changes to `480×234` safe gutters (`x >= 52 px`, `y <= 186 px`).
- **Yamaha CCU font safety:** All `svc=3` strings use strictly verified ASCII/PT-BR characters (`||`, `>`, `>>`, `!`, `·`, `=`, `-`), zero emojis or unsupported Unicode arrows (`▼`/`▶`), and fit comfortably within the 64-byte UTF-8 protocol cap (`≤ 32` chars for glanceability).
- **Glanceability (`≤ 0.5 s`):** `|| Pausado · Baixo=Play` (23 chars) and `! Bateria celular 20%` (21 chars) communicate state + action at a single glance.
- **JPEG budget unchanged:** Zero impact on `XmaxDashRenderer` frame size or `5 fps` + `65 ms` RFCOMM pacing.

## 6. Observable Acceptance Criteria
1. **Anti-PiP Fullscreen (`DashServer`):** With an active Google Maps route minimized into PiP on Display 0 after unlocking S23, re-promoting Google Maps (via handlebar `▲` or lock-screen auto-promote) exits `windowingMode=2` and renders full-screen across the entire usable `480×234` XMAX TFT area (zero bottom-right miniature crop), confirmed in `PillionDash` logs (`windowingMode=1`, full VD bounds).
2. **In-App Pairing Resume:** Tapping *"Abrir configurações"* in Step 1 of `DashOnboarding`, switching to Developer Options (even if One UI kills the background process), and returning to XMAX Ride lands directly on **Step 2 (code input screen)** with NSD discovery running; completing pairing or closing the wizard clears the pending state so subsequent launches open Home normally.
3. **Smart `svc=3` Bar:**
   - Pressing `▼` to pause Spotify in `LIVE_MAP` flashes `|| Pausado · Baixo=Play` (PT-BR) / `|| Paused · Down=Play` (EN) for `2.0 s`.
   - Changing tracks (via `▲` or automatic playlist advance) while playing shows `> <Title> - <Artist>` for `3.0 s` before returning to Google Maps TBT road text (or steady track text in Waze).
   - In Waze (or Maps without active route), when Spotify is paused with a loaded track, `svc=3` displays `|| Pausado · <Title>` / `|| Paused · <Title>` instead of `XMAX Ride`.
4. **Low Phone Battery Alert:** In `LIVE_MAP`, dropping from `21% → 20%` (discharging) emits `! Bateria celular 20%` / `! Phone battery 20%` once for `4.0 s`; subsequent `19%`, `18%` updates do not re-trigger until `≤ 10%`; plugging in resets latches cleanly.
5. **Post-Reboot Readiness Check:** When `dashEnabled == true` and neither `DashServer` (`28115`) nor loopback `adbd` (`5555`) responds (simulated reboot), `HomeScreen` Readiness Card shows amber post-reboot warning + 1-tap `Parear` / `Re-pair` button instead of green `OK`.
6. **Localization & Tests:** Both PT-BR and EN strings compile cleanly via `AppStrings.kt` and all unit tests pass.

## 7. Verification Steps
1. **Automated Unit Tests:**
   - `./gradlew :composeApp:testAndroidHostTest`
   - `./gradlew :androidApp:compileDebugKotlin` (verify Android host + `DashServer` compile cleanly).
2. **Phone Desk Verification (S23 / One UI, no bike required):**
   - Start `DashOnboarding` → Step 1 → *"Abrir configurações"* → kill app process or switch apps → reopen XMAX Ride → confirm it resumes directly on Step 2 with NSD active.
   - Reboot S23 (or toggle Wireless Debugging off before tcpip) → open XMAX Ride → confirm Home Checklist shows amber *"Celular reiniciou"* instead of green `OK`.
3. **Field Verification on Yamaha XMAX 300 (2026):**
   - Start active Google Maps route → lock phone (CarPlay auto-promote) → unlock phone so Maps shrinks into floating PiP → re-open Maps on TFT (or lock again) → verify 100% fullscreen map with zero bottom-right crop; export logs to confirm `windowingMode=1` in `PillionDash`.
   - In Google Maps active route + Spotify: press `▼` (verify `|| Pausado · Baixo=Play`), press `▼` again (verify resume), press `▲` (verify `>> Próxima faixa` → `3 s` new track name → returns to street name).
   - In Waze + Spotify: press `▼` to pause → verify `|| Pausado · Baixo=Play` (`2 s`) → settles on `|| Pausado · <Música>` (never `XMAX Ride`).
