# Architecture — XMAX Dash

## Upstream Baseline
Personal fork of `alexandrevega/pillion` (Kotlin Multiplatform / Android) targeting the **Yamaha XMAX 300** (NaviLite over Bluetooth Classic RFCOMM, CCU `006-B3952*`, `480×234` negotiated display).

There is **no separate `:navilite` Gradle module**. The repository has two Gradle modules (`settings.gradle.kts`):
- **`:composeApp`** (`composeApp/`) — KMP shared core (`app.pillion.shared`): NaviLite wire codec, protocol engine, head-unit registry, and shared Compose UI.
- **`:androidApp`** (`androidApp/`) — Android host (`app.pillion`): `ForegroundService`, Bluetooth RFCOMM transport, screen capture / `DashServer`, diagnostics, and SDL Path B (Tracer/USB, not used by XMAX).
- **`iosApp/`** — iOS host & ReplayKit extension (out of scope for XMAX Dash).
- **`docs/`** — Upstream references: `docs/PROTOCOL.md` (NaviLite wire format & service IDs) and `docs/ARCHITECTURE_HEADUNITS.md` (multi-bike profile design).

## Verified Codebase Map

Consult these exact paths instead of re-scanning the repo.

### 1. Outbound Frame Pipeline (App -> XMAX TFT)
1. **UI & Service Lifecycle:**
   - Entry & permissions: `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` (`startMirroring`, `startDash`, `startXmaxDash`, `openBusyChannelAppSettings` 1-tap StreetCross App Info shortcut, `dashRuntimeReady` post-reboot offline loopback probe, `dashSetupRef.refreshEnvironment()` on `onResume()`)
   - Foreground service & session runner: `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` (`onStartCommand`, `startDashSession`, `startXmaxDashSession`, `runEngine`, `xmaxController`, `channelBusyHint`, CarPlay `ACTION_SCREEN_OFF` auto-promote with `suppressAutoPromote` manual-exit guard, `12 h` touring `PARTIAL_WAKE_LOCK` budget, `1500 ms` static keepalive)
   - Controller bridge to Compose UI: `androidApp/src/main/kotlin/app/pillion/android/AndroidMirrorController.kt`
   - Shared phone UI & XMAX preview: `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt` (persisted 15-min `pendingPairingUntilMs` resume directly to pairing step across One UI process death, post-reboot `quickReconnectMode` routing), `Theme.kt` (Yamaha Touring Blue `#2997FF` on Obsidian `#090C10`), `BrandMark.kt` (pure vector "Horizon Crest" XMAX Ride emblem), `HomeScreen.kt` (XMAX-exclusive Touring Home with Pre-Ride Readiness Checklist + real post-reboot amber Quick Reconnect CTA + Android 16 Restricted Settings guide + contextual RFCOMM busy-channel hint card + single Cockpit CTA + static-hold status), `SettingsScreen.kt` (localized XMAX-only settings + PolyForm Noncommercial 1.0.0 / `Required Notice: Copyright 2026 the Pillion authors` dialog), `XmaxPreviewScreen.kt`, `DashOnboarding.kt` (adaptive zero-friction wizard: Wi-Fi pre-check, brand-specific auto-advancing Developer Options guide, 10s post-reboot zero-code Quick Reconnect mode, Heads-Up-first pairing step with collapsible manual fallback, all localized via `AppStrings`)
2. **Frame Sources (`ScreenSource` interface):**
   - Contract (`latestFrame(): ByteArray?`, `resizeOutput(w, h)`): `composeApp/src/commonMain/kotlin/app/pillion/core/ScreenSource.kt`
   - Phone mirror (`CastMode.MIRROR`): `androidApp/src/main/kotlin/app/pillion/android/MediaProjectionScreenSource.kt` (`ImageReader` -> `Bitmap` -> JPEG quality 40)
   - Dedicated XMAX Ride (`CastMode.XMAX_DASH` — SPEC-03..11, Hybrid Coolwalk Cockpit + hardened `DashServer` Live Visual Map, CarPlay pocket-lock auto-promote, screen-off resilient):
     - `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppLanguage.kt` + `AppLanguage.android.kt` / `AppLanguage.ios.kt` + `AppStrings.kt` (auto PT-BR / EN localization following phone system locale; compiler-enforced `interface Strings` + `StringsPtBr` / `StringsEn` singletons avoiding JVM 255-arg constructor limit, shared by Compose UI, controller, notifications, and TFT Canvas renderer)
     - `composeApp/src/commonMain/kotlin/app/pillion/core/DashSetup.kt` (`DashSetup` abstraction, `DashDeviceBrand` + `classifyDeviceBrand(...)`, live Wi-Fi / Developer Options / Quick Reconnect state)
     - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt` (launcher + Spotify 1-click deck + `LIVE_MAP` state, `XmaxDeckMode`, `XmaxSpotifyAction`, `XmaxMenuItem`, `XmaxPhoneBattery` with optional `temperatureTenthsC`, `XmaxNowPlaying` with content-aware `albumArtBytes: ByteArray?`, `XmaxNavGuidance`, `XmaxManeuverIcon`, `formatXmaxRoadBarText` with paused-track fallback `|| Pausado · <title>` for Waze/idle and `"XMAX Ride"` default, `formatXmaxTrackFlashText`, `XmaxActionExecutor` seam, silent `parseVehicleSpeed` for `svc=65`)
     - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxNavParser.kt` (pure KMP PT-BR/EN parser converting raw Google Maps / Waze ongoing notification fields into `XmaxNavGuidance`, filtering Waze's idle notification)
     - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` (thread-safe state machine consuming `MirrorEngine.onInboundFrame`: `LAUNCHER` `52` Down cycles circularly / `51` Up confirms in 1 click; `SPOTIFY_DECK` `51` Next / `52` single-click Play-Pause after `450 ms` debounce / `52+52` (`▼▼`) instant Back to Menu without Select; `LIVE_MAP` `51` Next Track & `52` single-click Play/Pause-Resume when `nowPlaying != null` with `2.0 s` ASCII-safe `|| Pausado · Baixo=Play` pause flash, `3.0 s` new-track title reveal on track change over Maps TBT & Waze, one-shot `4.0 s` `20%`/`10%` discharging phone-battery alert and `43°C`/`46°C` glovebox/pocket thermal alert with cooling hysteresis on `svc=3`, `52+52` (`▼▼` ≤ `450 ms`) cancel+return to `LAUNCHER` invoking `onManualLiveMapExit`, `49` 1-way return, `autoEnterLiveMap(appId)` for CarPlay pocket-lock auto-promote, plus `onLiveMapClosed()` & `onLiveMapStartTimeout()` guards; `48`/`50`/`53`/`54` diagnostics; silent `65` speed; cadence streak logging; live `roadBarText: StateFlow<String>`)
     - `androidApp/src/main/kotlin/app/pillion/android/XmaxInstalledAppsResolver.kt` (detects Google Maps, Waze, Spotify via `PackageManager`)
     - `androidApp/src/main/kotlin/app/pillion/android/XmaxBatteryMonitor.kt` (sticky + live `ACTION_BATTERY_CHANGED` phone battery % + `EXTRA_TEMPERATURE` monitor)
     - `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt` + `XmaxMediaSessionBridge.kt` (`NotificationListenerService` parsing live Google Maps TBT into `activeNavigation: StateFlow<XmaxNavGuidance?>` and tracking active Maps/Waze nav package via `activeNavAppPackage: StateFlow<String?>`, `MediaSessionManager` bridge for live Spotify metadata + local `64×64` center-cropped `METADATA_KEY_ALBUM_ART` extraction and screen-off Play/Pause/Next/Previous, plus `openAppInfoSettings` helper for Android 16 Restricted Settings)
     - `androidApp/src/main/kotlin/app/pillion/android/AndroidXmaxActionExecutor.kt` (executes Spotify transport via `XmaxMediaSessionBridge` and promotes Google Maps / Waze onto `DashServer` `VirtualDisplay` via `XmaxHybridScreenSource` with graceful fallback when Wireless Debugging is unconfigured)
     - `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt` (`480×234` localized Coolwalk high-contrast dark Canvas renderer & crisp JPEG encoder at quality `45`, verified `50 px` left + `46 px` bottom safe gutters, zero left-LCD duplication, mini vector **Horizon Crest** emblem in BT+Battery status strip, harmonized `XMAX Ride` palette & focus bars, Dynamic Hero Card with CarPlay `52×52 px` rounded Spotify album art + cached bitmap decode + Spotify fallback badge, TBT vector maneuver arrows / Live Map opening transition / Confirmation takeover, 3-card Launcher with solid `▲ OPEN` / `▲ LIVE` pills, dedicated `LIVE_MAP` controls-legend transition deck, & 3-tile Spotify Controls Deck `▲` / `▼` / `▼▼`)
     - `androidApp/src/main/kotlin/app/pillion/android/XmaxDashScreenSource.kt` (dirty-check cached `ScreenSource` keyed by `(version, hasFeedback, width, height)`)
     - `androidApp/src/main/kotlin/app/pillion/android/XmaxHybridScreenSource.kt` (hybrid `ScreenSource` switching between `XmaxDashScreenSource` and `DashStreamScreenSource` configured at `Scale22` `1056×528 @ 160 dpi` (`~410 dp` logical height) and `quality = 48` inside XMAX `DashMargins(50, 46)`, paced at `5 fps` + `65 ms` post-ACK CCU breathing gap, always re-sending `PROMOTE` on selection / `ACTION_SCREEN_OFF`, `5 s` startup grace for Waze GL cold-start, `6 s` startup timeout abort (`onLiveMapStartTimeout()`), `APP_DETACHED_MARKER` auto-return when user pulls map back to phone Display 0, and auto-return on persistent `≤ 1.8 KB` empty black frame `≥ 1.5 s`)
   - Dedicated screen-off dash (`CastMode.DASH`, upstream ADB virtual display):
     - `androidApp/src/main/kotlin/app/pillion/android/DashModeScreenSource.kt` (switches between status card and virtual display stream)
     - `androidApp/src/main/kotlin/app/pillion/android/StatusScreenSource.kt` (Canvas-rendered `"Please lock the phone"` JPEG — useful reference for custom `ScreenSource` rendering)
     - `androidApp/src/main/kotlin/app/pillion/android/DashStreamScreenSource.kt` (reads `[4B BE len][JPEG]`, `SIZE_READY_MARKER (-1)`, and `APP_DETACHED_MARKER (-2)` from `127.0.0.1:28115`, gated by `composeApp/src/commonMain/kotlin/app/pillion/core/DashFrameGate.kt`)
     - `androidApp/src/main/kotlin/app/pillion/android/PillionAdb.kt` + `DashHelper.kt` + `AdbPairingCoordinator.kt` + `AndroidDashSetup.kt` (in-app SPAKE2 ADB client presenting `"XMAX Ride"` / `CN=XMAX Ride`, preserving existing keys and lazily upgrading legacy `CN=Pillion` certificates only on explicit re-pairing; `DashHelper.isOfflineCapableReady` probes `:28115` / `127.0.0.1:5555` for real post-reboot readiness; `AdbPairingCoordinator` drives fresh Heads-Up `RemoteInput` banners on `_adb-tls-pairing._tcp` resolution and zero-code post-reboot `_adb-tls-connect._tcp` auto-reconnect; `AndroidDashSetup` probes Wi-Fi + `DEVELOPMENT_SETTINGS_ENABLED` + device brand and opens Wireless Debugging with `:settings:fragment_args_key = "toggle_adb_wireless"`)
     - `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt` (ADB shell-UID `app_process` hosting trusted `VirtualDisplay`, relocating external apps like Maps/Waze with single-app VD invariant, pre-move Android 16/One UI PiP (`windowingMode=2`) fullscreen expansion + post-move `resizeTask`/override-bounds reset, deferred awake rebuild on `SIZE` while sleeping + fresh `ImageReader` per `recreateDisplay()` + buffer-derived `image.width`/`image.height` in `toJpeg`, static same-app re-promote `latestSeq++` bump, transient `≤ 1.8 KB` OpenGL dark-frame shield for up to 2 frames, and `keepAlive` detached-task detection emitting `APP_DETACHED_MARKER`; supports `PROMOTE <component> [KEEP_PANEL]`, `PANEL_OFF`, `DEMOTE`, `SIZE ... [virtualWidth] [quality]`, `QUIT`)
3. **Protocol Framing, Handshake & Streaming Loop:**
   - Wire codec (`"nAl@"` header + CRC-32/MPEG-2): `composeApp/src/commonMain/kotlin/app/pillion/protocol/NaviLiteCodec.kt`, `Crc32Mpeg2.kt`, `Auth.kt`, `ServiceType.kt`
   - Display negotiation (`006-B3952*` -> `480×234`, default `480×240`): `composeApp/src/commonMain/kotlin/app/pillion/core/NaviLiteDisplay.kt`
   - Handshake & profiled 11-frame `SETUP_BURST` (`DashSetupProfile.XMAX_PROBE` / `UPSTREAM_DEFAULT`): `composeApp/src/commonMain/kotlin/app/pillion/core/Handshake.kt`
   - Control-frame responder & payload builders (`MAP_ZOOM_LEVEL_UPDATE`, `CUR_ROAD_NAME_UPDATE` UTF-8 ≤ 64 B encoder, `APP_START_CONTENT_UPDATE_REQUEST` state + road-bar refresh, `setupBurst`): `composeApp/src/commonMain/kotlin/app/pillion/core/DashControlResponder.kt`
   - Stop-and-wait streaming loop & mutex-guarded priority control writer (`sendImage` -> `awaitImageAck`, dedicated `controlWriter` coroutine + `writeMutex` flushing `svc=14(ZOOM)` in `~1–5 ms` during in-flight `IMAGE_ACK` & ordered `svc=55` repaint, optional `roadNameFlow` collector for live `svc=3` updates, opt-in `deduplicateStaticFrames` + `minInterFrameGapMs` post-ACK CCU breathing gap + `min/max KB` telemetry + `svc=56`/`55` pause/resume with `receiverEnded` disconnect propagation, `channelBusyHint: StateFlow<Boolean>` on ≥ 3 fast `< 800 ms` RFCOMM rejections, immediate `MirrorState.Streaming` on first ACK, 2000ms timeout, 1500ms reconnect): `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`
4. **Bluetooth RFCOMM Transport:**
   - Transport contract: `composeApp/src/commonMain/kotlin/app/pillion/core/ByteChannel.kt`
   - Android BT Classic SPP (`00007220-0000-1000-8000-00805F9B34FB`, matches bonded `YCCU*` / `*CCU*`): `androidApp/src/main/kotlin/app/pillion/android/RfcommByteChannel.kt` (`open`, `write`, `read`)

### 2. Inbound Events & Handlebar Buttons Pipeline (XMAX TFT -> App)
1. **Raw Read & Frame Parsing:**
   - Socket read: `RfcommByteChannel.read(buffer)` (`androidApp/src/main/kotlin/app/pillion/android/RfcommByteChannel.kt`)
   - Resync & framing: `FrameReader.next()` (`composeApp/src/commonMain/kotlin/app/pillion/core/FrameReader.kt`) -> emits `NaviFrameView(serviceType, payload, frameType, payloadDataType)` using `NaviLiteCodec.frameTypeAt` / `serviceTypeAt` / `payloadDataTypeAt` / `payloadAt`.
   - *Parser note:* `FrameReader` currently ignores `version` (byte 4) and incoming CRC (bytes 12..15).
2. **Inbound Dispatch & Diagnostic Logging (Implemented in SPEC-01):**
   - **Protocol constants:** `ServiceType.kt` defines dash->phone IDs (`48`–`56`, `65`, `69`, `70`) plus `ServiceType.nameOf(serviceType)`.
   - **Formatter:** `formatInboundFrame(frame, maxPayloadBytes = 64)` (`FrameReader.kt`) formats single-line `svc=<id>(<name>) ft=<ft> pdt=<pdt> len=<n> hex=<...>` entries.
   - **Handshake logging:** `Handshake.awaitService()` (`composeApp/src/commonMain/kotlin/app/pillion/core/Handshake.kt`) logs skipped frames with `Logger.d("dash-in(handshake): ...")` and invokes optional `onSkippedFrame` safely via `runCatching`.
   - **Streaming dispatch & protocol replies (SPEC-01 + SPEC-02):** `MirrorEngine.streamLoop()` (`composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`) routes `ServiceType.IMAGE_ACK` (`80`) to `incomingFrames` inside the `receiver` coroutine; every other `serviceType` is logged via `Logger.d("dash-in: ...")`, evaluated by session-scoped `DashControlResponder` (enqueueing `MAP_ZOOM_LEVEL_UPDATE (14)` on `51`/`52` and `NAV_STATUS`/`GPS`/`APP_SETTING`/`ZOOM` refresh on `55` `contentType=1` into bounded `outboundControl`), and forwarded to optional `MirrorEngine(onInboundFrame = ...)` inside `runCatching`. The sole writer coroutine in `streamLoop()` drains `outboundControl` (logging `Logger.d("dash-out: ...")`) between image cycles and immediately during screen silence (`screen.latestFrame() == null`) so RFCOMM writes never interleave or deadlock.
   - **Upward propagation:** In `CastMode.XMAX_DASH`, `CaptureService.startXmaxDashSession()` wires `MirrorEngine(onInboundFrame = controller::onInboundFrame)` into `XmaxDashController` and exposes `CaptureService.xmaxController` alongside `MirrorEngine.state` to `App.kt` / `XmaxPreviewScreen.kt`.
3. **SDL Reference Only (Not XMAX):**
   - `androidApp/src/main/kotlin/app/pillion/android/sdl/SdlService.kt` and `BikeInputBridge.kt` handle handlebar inputs for Motorize/USB bikes (Tracer), not NaviLite/XMAX.

### 3. Diagnostics & Logging Infrastructure
- Multiplatform logger (`Logger.d` / `Logger.e`, Android logcat tag `"Pillion"`): `composeApp/src/commonMain/kotlin/app/pillion/core/Logger.kt` & `composeApp/src/androidMain/kotlin/app/pillion/core/Logger.android.kt`.
- Persistent field capture & export: `androidApp/src/main/kotlin/app/pillion/android/DiagnosticLogs.kt` (started in `PillionApp.onCreate()`). Continuously writes rotating `logcat` files (`<filesDir>/diag/logcat.txt`, 4×1 MB) and exports a `.zip` via **Settings -> Share diagnostic logs** (`SettingsScreen.kt`). Anything logged via `Logger.d(...)` is captured automatically on the bike without a USB cable.

## Architectural Guideline
Decouple the **frame/UI source** and **handlebar input handling** from the **Bluetooth transport layer**, reusing `ScreenSource`, `MirrorEngine`, and `RfcommByteChannel` without breaking upstream communication or depending exclusively on full-screen phone mirroring.

## Planned Components & Integration Seams
1. **Bluetooth Transport & Protocol Layer (`:composeApp` protocol/core + `RfcommByteChannel`):**
   - Keeps the RFCOMM connection, handshake, and stop-and-wait JPEG streaming intact.
   - **Seam:** Add an inbound frame observer/dispatcher in `MirrorEngine` (and optionally `Handshake`) so non-`IMAGE_ACK` frames are logged and emitted cleanly even when no video frame is being sent.
2. **Frame Source and Dashboard (Jetpack Compose / Canvas `ScreenSource`):**
   - **Seam:** Implement a dedicated `ScreenSource` producing `480×234` high-contrast JPEGs for the custom dashboard UI (map, zoom, Maps/Waze selector, media), coexisting with `MediaProjectionScreenSource` and `DashModeScreenSource`.
3. **Background Service (`CaptureService`):**
   - Keeps Bluetooth link, navigation/media state, and frame generation alive when locked, enforcing FPS pacing and JPEG compression limits.
4. **Handlebar Input Controller:**
   - Consumes parsed inbound NaviLite frames (`51`, `52`, and any XMAX-specific IDs discovered in Spec 01) and maps them to dashboard actions (zoom, focus/menu, playback).
5. **Media Integration (Spotify):**
   - Reads active Spotify `MediaSession` metadata and dispatches playback commands (`play/pause`, `next/previous`).

## Open Decisions
- Final strategy for rendering the map in Maps vs. Waze mode with controllable zoom (isolated `DashServer` `VirtualDisplay`, embedded map SDK in custom `ScreenSource`, or hybrid).
- Exact focus/state machine for switching between map zoom control and media control via XMAX handlebar buttons (pending real button payload capture in Spec 01).
