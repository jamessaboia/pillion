# SPEC-03 — Dedicated XMAX Dash Launcher, Handlebar Navigation & Local Preview

- **Status:** Completed (automated unit tests & debug APK green; field-verified on Yamaha XMAX 300 2026 — results recorded in `docs/xmax-dash/XMAX_NOTES.md`)
- **Target bike:** Yamaha XMAX 300 2026 (`006-B3952-03`, `MODEL_IXWW22`, `480×234`, NaviLite over Bluetooth Classic RFCOMM)
- **Scope modules:** `:composeApp` (pure dashboard state machine, input controller, telemetry parser, Compose phone UI & preview screen) and `:androidApp` (Android Canvas `ScreenSource`, installed-app resolver, `CaptureService` dedicated mode, `MainActivity` wiring). No `iosApp/` or `androidApp/.../sdl/` changes.

## 1. Objective

Deliver the first end-to-end version of the dedicated **XMAX Dash** CarPlay/Android Auto-style interface running via its own `ScreenSource` (`480×234`, high-contrast dark theme targeting ~3–5 KB/frame for ~14–16 FPS) **without `MediaProjection` and without ADB**, so the Bluetooth session survives when the phone screen locks in the rider's pocket.

Specifically, SPEC-03 delivers:
1. A dedicated **Launcher + Telemetry** dashboard (`XmaxDashScreenSource`) displaying installed target apps (**Google Maps**, **Waze**, **Spotify**), digital clock (`HH:mm`), and live bike speed parsed from `MCU_VEHICLE_SPEED_UPDATE (svc=65)`.
2. **Handlebar button navigation & confirm** connected to `MirrorEngine.onInboundFrame`:
   - Single **Up (`51`)** / **Down (`52`)** moves focus across the launcher cards immediately.
   - Quick **double-tap Up (`51`+`51` within 650 ms)** confirms the currently focused item without leaving the XMAX Dash screen, displaying a high-contrast confirmation banner (actual app launching / navigation / Spotify control is deferred to SPEC-04).
   - **Select menu `svc=49` (`APP_STOP_ROUTE_REQUEST`, 1st item "Parar navegação")** also triggers item confirmation so both gestures can be compared side-by-side on the bike; other native Select-menu frames (`48`, `50`, `53`, `54`) continue to be logged and display a brief diagnostic toast on the TFT to assist field mapping.
3. A dedicated **"XMAX Dash"** start/stop mode on the phone home screen (coexisting with upstream *Mirror screen* and *Virtual Display*) plus a **WYSIWYG local preview screen** on the phone with simulated handlebar/speed controls for sofa testing before riding.

### Background (from SPEC-02 field verification on 2026-12-17)
- Up (`51`) and Down (`52`) are 100% unlocked and repeatable (`18/18` clicks answered in 1–132 ms via `DashControlResponder`).
- Clean dark frames (~3–4 KB JPEG) sustain **13–16 fps** (`31–70 ms` avg ACK), vs. 7–10 fps for dense phone mirroring (~12 KB).
- On Samsung S23 / Android 16, `CastMode.MIRROR` (`MediaProjection`) is revoked when the phone screen locks, dropping Bluetooth and showing the locked-phone connection error on the TFT. Running `CaptureService` with `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` + `PARTIAL_WAKE_LOCK` and an in-process Canvas `ScreenSource` avoids `MediaProjection` entirely.
- The XMAX 300 TFT overlays native ▲/▼ arrows along the far-left edge of the navigation area, so the dashboard layout reserves a safe left margin (`30 px`).

## 2. In-Scope vs. Out-of-Scope

### In-Scope
1. **Pure KMP Dashboard Model, Telemetry Parser & Input State Machine (`:composeApp`):**
   - `XmaxDashModel.kt`:
     - `XmaxAppId` (`GOOGLE_MAPS`, `WAZE`, `SPOTIFY`), `XmaxMenuItem(id, label, subtitle, packageName, installed)`, `SpeedUnit` (`KMH`, `MPH`), `XmaxSpeedReading(value, unit)`, `XmaxFeedbackKind` (`CONFIRMED`, `NOT_INSTALLED`, `DIAGNOSTIC`), `XmaxActionFeedback(message, kind, expiresAtMs)`, and immutable `XmaxDashState`.
     - Pure defensive speed parser `parseVehicleSpeed(payload: ByteArray): XmaxSpeedReading?` matching `docs/PROTOCOL.md` (`speedUnit UInt8` at byte 0 where `1 = mph` else `km/h`, `speedValue UInt16 LE` at bytes `1..2`, sanity clamped `0..350`, returning `null` for short/invalid payloads).
   - `XmaxDashController.kt`:
     - Lock-free, thread-safe (`MutableStateFlow` atomic `.update`) controller with injectable `nowMs: () -> Long` for deterministic unit tests.
     - Consumes `NaviFrameView` from `MirrorEngine.onInboundFrame`:
       - `svc=51 (APP_MAP_ZOOM_IN_REQUEST)`: moves focus circularly Up immediately (`(idx - 1 + size) % size`) and records `pendingUp(anchorIndex = idx, atMs = now)`. If a second `51` arrives within `DOUBLE_TAP_WINDOW_MS = 650L`, restores `selectedIndex = anchorIndex`, clears `pendingUp`, and confirms that item (emitting a 2500 ms `XmaxActionFeedback` banner and logging `xmax-dash: confirm ...`).
       - `svc=52 (APP_MAP_ZOOM_OUT_REQUEST)`: clears `pendingUp` and moves focus circularly Down (`(idx + 1) % size`).
       - `svc=65 (MCU_VEHICLE_SPEED_UPDATE)`: parses and updates live speed; logs changes under `xmax-dash: speed=...`.
       - `svc=49 (APP_STOP_ROUTE_REQUEST)`: clears `pendingUp`, confirms the currently focused item (`source = "SELECT_49"`), logs `xmax-dash: confirm ...`, and displays the 2500 ms confirmation banner.
       - `svc=48, 50, 53, 54` (other Yamaha native Select-menu commands): logs `xmax-dash: native-select svc=<id>(<name>)` and shows a non-destructive 2500 ms diagnostic banner (`Menu cmd: svc=<id>`) so field tests reveal which cluster menu option sends which ID.
     - Direct programmatic helpers (`onUpPressed()`, `onDownPressed()`, `confirmSelected()`, `updateSpeed(...)`, `setLinkConnected(...)`, `snapshot(clockText, now)`) for the local simulator and tests.
     - Feedback auto-expiration evaluated via `nowMs()` inside `snapshot(...)` (no background timer coroutine required).
2. **Android High-Contrast `480×234` Canvas Renderer & `ScreenSource` (`:androidApp`):**
   - `XmaxInstalledAppsResolver.kt`: checks `PackageManager.getLaunchIntentForPackage(...)` (already permitted by existing `<queries>` in `AndroidManifest.xml`) for `com.google.android.apps.maps`, `com.waze`, and `com.spotify.music` to populate `installed: Boolean`.
   - `XmaxDashRenderer.kt`: pure Android `Canvas` renderer targeting `480×234` (scales cleanly to any negotiated `width × height` via `resizeOutput`), dark background (`#090C10`), `30 px` safe left margin (clear of the XMAX TFT native ▲/▼ overlay), split CarPlay-style layout:
     - **Left Telemetry Column:** `XMAX DASH` badge + connection dot (`LIVE` / `WAIT` / `SIM`), large bold speed readout (`--` or numeric + `km/h`/`mph`), digital clock (`HH:mm`).
     - **Right Launcher Deck:** 3 stacked dark rounded cards (**Google Maps**, **Waze**, **Spotify**) with custom geometric vector icons, subtitle, `READY` / `NOT INST.` pill, and high-contrast Yamaha-blue (`#2997FF`) active border + left indicator bar on the selected item.
     - **Bottom Strip:** control legend (`▲▼ Move  •  ▲▲ Open`), dynamically switching to a high-contrast confirmation/diagnostic pill banner when `activeFeedback != null`.
     - Encodes JPEG (default quality `55`, tuned to stay around ~3–5 KB/frame while keeping crisp typography).
   - `XmaxDashScreenSource.kt`: implements `ScreenSource` (`start`, `latestFrame`, `stop`, `resizeOutput`), caches the last encoded JPEG and re-renders only when `(stateVersion, activeFeedbackVisible, clockMinute, linkConnected, width, height)` changes.
3. **Screen-Off Safe Service Mode (`CastMode.XMAX_DASH`):**
   - Add `CastMode.XMAX_DASH` to `MirrorState.kt`.
   - Update `CaptureService.kt`:
     - Add `EXTRA_XMAX_DASH_ENABLED` and `startXmaxDashSession(quality, fps)` using `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` (no `MediaProjection`, no ADB `DashServer`), holding `PARTIAL_WAKE_LOCK`.
     - Wire `XmaxDashScreenSource` and `onInboundFrame = { frame -> controller.onInboundFrame(frame) }` into `runEngine(..., retryInitialConnection = true)`.
     - Update `controller.setLinkConnected(state is MirrorState.Streaming)` as `MirrorEngine.state` transitions.
     - Expose the active session's `XmaxDashController` (if running) so the phone preview can inspect live state or run standalone offline.
   - Update `MainActivity.kt`:
     - Add `startXmaxDash(settings)` requesting only `BLUETOOTH_CONNECT` + `POST_NOTIFICATIONS` (no screen-capture dialog).
     - Provide the WYSIWYG `renderXmaxPreview` lambda (calling `XmaxDashRenderer.renderJpeg` -> `BitmapFactory.decodeByteArray().asImageBitmap()`) and installed-apps seed list into `App(...)`.
4. **Phone Home Button & Interactive Local Preview (`:composeApp`):**
   - `HomeScreen.kt` & `App.kt`:
     - On Bluetooth profiles (`!profile.requiresUsb`), add a dedicated **"Start XMAX Dash" / "Stop XMAX Dash"** primary button (`CastMode.XMAX_DASH`) and a secondary **"Preview XMAX Dash"** button.
     - Preserve existing *Mirror screen* and *Virtual Display* buttons untouched.
   - `XmaxPreviewScreen.kt`:
     - Renders the exact `480×234` compressed JPEG output (`XmaxPreviewFrame(image, jpegBytes)`) with live byte-size badge (e.g., `480×234 • 4.1 KB JPEG`) and an optional toggle to overlay the simulated Yamaha left-edge ▲/▼ safe-zone guide.
     - Interactive buttons: **▲ Up (`51`)** (supports single tap + rapid double-tap to test confirm), **▼ Down (`52`)**, **Select (`49`)**, **Menu (`53`)**, and **Speed presets (`--`, `0`, `42`, `88 km/h`)** injecting real binary `svc=65` frames into `XmaxDashController.onInboundFrame(...)`.
     - When `CastMode.XMAX_DASH` is already active, binds to the live session controller; when idle, runs an isolated local controller seeded with real installed-app detection from the phone.
5. **Unit Tests (`:composeApp`):**
   - `composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt` covering navigation wrap-around, double-Up confirm (including anchor restoration and triple-tap guard), slow double-Up normal navigation, Up-then-Down cancellation, feedback expiration, `svc=65` speed parsing (`km/h`, `mph`, malformed/out-of-range), native Select-menu logging/toast (`48`/`49`/`50`/`53`/`54`), and end-to-end wiring through `MirrorEngine.onInboundFrame`.

### Out-of-Scope
- Actually launching Google Maps, Waze, or Spotify via Android `Intent`, reading Spotify `MediaSession` metadata/playback controls, or rendering live turn-by-turn maps inside the TFT (planned for **SPEC-04**).
- Changing `DashControlResponder` zoom/refresh protocol behavior or `Handshake.SETUP_BURST` (`XMAX_PROBE` remains unchanged).
- Changes to `RfcommByteChannel`, `DashServer`, `iosApp/`, `composeApp/src/iosMain/`, or `androidApp/.../sdl/`.

## 3. Exact Files to Touch

### `:composeApp`
1. `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorState.kt`
   - Add `XMAX_DASH` to `enum class CastMode`.
2. `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt` *(new)*
   - Immutable state types (`XmaxAppId`, `XmaxMenuItem`, `SpeedUnit`, `XmaxSpeedReading`, `XmaxFeedbackKind`, `XmaxActionFeedback`, `XmaxDashState`) and pure `parseVehicleSpeed(payload)` / `buildVehicleSpeedPayload(speed, unit)`.
3. `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` *(new)*
   - Pure, thread-safe controller handling `onInboundFrame(NaviFrameView)` (`51`, `52`, `65`, `48`/`49`/`50`/`53`/`54`), double-Up confirm state machine, feedback expiration, and preview simulation helpers.
4. `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt` *(new)*
   - `XmaxPreviewFrame(image: ImageBitmap, jpegBytes: Int)` and interactive Compose preview screen displaying the real compressed `480×234` JPEG + simulated handlebar/speed controls + safe-margin guide toggle.
5. `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt`
   - Add **"Start/Stop XMAX Dash"** button (`CastMode.XMAX_DASH`) and **"Preview XMAX Dash"** action on Bluetooth profiles.
6. `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt`
   - Wire optional `onStartXmaxDash`, `onStopXmaxDash`, `xmaxInstalledItems`, `xmaxLiveController`, and `renderXmaxPreview` parameters (all default `null` to preserve iOS/existing callers) plus `showXmaxPreview` route & `BackHandler`.
7. `composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt` *(new)*
   - Comprehensive unit tests for state machine, double-Up timing, speed binary parsing, native menu diagnostics, and `MirrorEngine` inbound integration.

### `:androidApp`
8. `androidApp/src/main/kotlin/app/pillion/android/XmaxInstalledAppsResolver.kt` *(new)*
   - Detects installed status of Google Maps, Waze, and Spotify via `PackageManager`.
9. `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt` *(new)*
   - High-contrast dark `480×234` Android `Canvas` renderer & JPEG compressor (~3–5 KB/frame).
10. `androidApp/src/main/kotlin/app/pillion/android/XmaxDashScreenSource.kt` *(new)*
    - `ScreenSource` implementation with dirty-check JPEG caching, clock minute tracking, and `resizeOutput` support.
11. `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt`
    - Add `EXTRA_XMAX_DASH_ENABLED`, `startXmaxDashSession(quality, fps)` (`FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE`), optional `onInboundFrame` parameter on `runEngine(...)`, and active `xmaxController` state exposure.
12. `androidApp/src/main/kotlin/app/pillion/MainActivity.kt`
    - Add `startXmaxDash(settings)` (BT + notification permissions only, no `MediaProjection`), and pass `onStartXmaxDash`, `onStopXmaxDash`, `xmaxInstalledItems`, `xmaxLiveController`, and `renderXmaxPreview` to `App(...)`.

### Docs (on completion)
13. `docs/xmax-dash/ARCHITECTURE.md`
    - Document the new `XmaxDashController`, `XmaxDashRenderer`, `XmaxDashScreenSource`, `CastMode.XMAX_DASH`, and `XmaxPreviewScreen` seams.

## 4. Observable Acceptance Criteria

1. **No regression:** All existing `:composeApp` unit tests pass unchanged, and `:androidApp:assembleDebug` compiles cleanly.
2. **Pure state machine & speed parsing:**
   - Single `svc=51` moves focus Up circularly (`0 -> 2 -> 1 -> 0`); single `svc=52` moves focus Down circularly (`0 -> 1 -> 2 -> 0`).
   - Two `svc=51` frames within `650 ms` restore the pre-first-click focused item and emit an `XmaxActionFeedback` (`CONFIRMED` if installed, `NOT_INSTALLED` if absent) that expires after `2500 ms`.
   - Two `svc=51` frames spaced `> 650 ms` behave as two normal Up navigations; `51` followed by `52` cancels pending double-Up; triple `51` confirms once and starts a fresh navigation step.
   - `parseVehicleSpeed` decodes valid `UInt8 unit + UInt16 LE speed` payloads for both `km/h` (`0`) and `mph` (`1`), and ignores payloads `< 3` bytes or `> 350` safely.
   - `svc=49 (APP_STOP_ROUTE_REQUEST)` confirms the currently focused item cleanly (clearing any pending double-Up) and logs `xmax-dash: confirm ... via=SELECT_49`; other native Select-menu frames (`48`, `50`, `53`, `54`) log `xmax-dash: native-select ...` and show a diagnostic toast without crashing or corrupting focus.
3. **Zero-`MediaProjection`, screen-off resilient streaming:**
   - Starting **XMAX Dash** does **not** prompt for screen capture (`MediaProjection`) and does **not** require ADB wireless debugging.
   - Locking/turning off the phone screen while `CastMode.XMAX_DASH` is active does **not** stop `CaptureService` or drop the Bluetooth frame stream.
4. **Visual legibility & JPEG budget:**
   - Rendered `480×234` frames keep a clean `>= 30 px` left margin clear of the XMAX native ▲/▼ overlay.
   - Typical encoded JPEG frame size is **~3–5 KB** (visible live in the phone preview badge and `MirrorEngine` streaming logs).
5. **Interactive local preview:**
   - Opening **Preview XMAX Dash** on the phone displays the exact compressed `480×234` JPEG, detects which of Google Maps / Waze / Spotify are installed on the device, and lets the user test Up, Down, double-Up confirm, native menu toast, and live `svc=65` speed changes without connecting to the bike.

## 5. Verification Steps

### Automated Verification (Local)
```bash
./gradlew :composeApp:testAndroidHostTest
./gradlew :androidApp:assembleDebug
```

### Bench Verification (Phone Only — Before Going to the Bike)
1. Install debug APK (`./gradlew :androidApp:installDebug`) on Samsung S23.
2. Open **Preview XMAX Dash** from the home screen:
   - Verify Google Maps, Waze, and Spotify show the real `READY` / `NOT INST.` status matching apps installed on the S23.
   - Verify JPEG size badge sits around **3–5 KB**.
   - Tap **▲ Up** and **▼ Down** to confirm crisp focus movement; double-tap **▲ Up** quickly to confirm the highlighted app displays the confirmation banner and auto-clears after ~2.5 s.
   - Tap speed presets (`0`, `42`, `88 km/h`) and verify speedometer updates cleanly.

### Field Verification (On the Yamaha XMAX 300 2026)
1. Tap **Start XMAX Dash** on the phone (confirm **no** screen-capture dialog appears), enter Navigation mode on the XMAX TFT, and wait for the dedicated dark dashboard to appear.
2. **Screen-off test:** Press the phone power button to lock the screen and wait >60 seconds. Confirm the XMAX Dash stays live on the TFT (no *"Erro de conexão"* / locked-phone icon) and check `logcat.txt` for FPS (~13–16 fps) and frame size (~3–5 KB).
3. **Handlebar navigation test:** Press **Up** and **Down** on the left handlebar to cycle across Google Maps, Waze, and Spotify. Perform a quick **double-press Up** to confirm the highlighted item and verify the confirmation banner appears on the TFT.
4. **Speed & Native Select probe:** Observe `km/h` updating from `svc=65` (and optionally open the native Select menu to see if confirming an option flashes `Menu cmd: svc=XX` on the TFT and records it in `logcat.txt`).
5. Export diagnostic logs (**Settings -> Share diagnostic logs**) and record observations in `docs/xmax-dash/XMAX_NOTES.md`.
