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
   - Entry & permissions: `androidApp/src/main/kotlin/app/pillion/MainActivity.kt`
   - Foreground service & session runner: `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` (`onStartCommand`, `startDashSession`, `runEngine`)
   - Controller bridge to Compose UI: `androidApp/src/main/kotlin/app/pillion/android/AndroidMirrorController.kt`
2. **Frame Sources (`ScreenSource` interface):**
   - Contract (`latestFrame(): ByteArray?`, `resizeOutput(w, h)`): `composeApp/src/commonMain/kotlin/app/pillion/core/ScreenSource.kt`
   - Phone mirror (`CastMode.MIRROR`): `androidApp/src/main/kotlin/app/pillion/android/MediaProjectionScreenSource.kt` (`ImageReader` -> `Bitmap` -> JPEG quality 40)
   - Dedicated screen-off dash (`CastMode.DASH`):
     - `androidApp/src/main/kotlin/app/pillion/android/DashModeScreenSource.kt` (switches between status card and virtual display stream)
     - `androidApp/src/main/kotlin/app/pillion/android/StatusScreenSource.kt` (Canvas-rendered `"Please lock the phone"` JPEG — useful reference for custom `ScreenSource` rendering)
     - `androidApp/src/main/kotlin/app/pillion/android/DashStreamScreenSource.kt` (reads `[4B BE len][JPEG]` from `127.0.0.1:28115`, gated by `composeApp/src/commonMain/kotlin/app/pillion/core/DashFrameGate.kt`)
     - `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt` (ADB shell-UID `app_process` hosting trusted `VirtualDisplay`, relocating external apps like Maps/Waze)
3. **Protocol Framing, Handshake & Streaming Loop:**
   - Wire codec (`"nAl@"` header + CRC-32/MPEG-2): `composeApp/src/commonMain/kotlin/app/pillion/protocol/NaviLiteCodec.kt`, `Crc32Mpeg2.kt`, `Auth.kt`, `ServiceType.kt`
   - Display negotiation (`006-B3952*` -> `480×234`, default `480×240`): `composeApp/src/commonMain/kotlin/app/pillion/core/NaviLiteDisplay.kt`
   - Handshake & static 11-frame `SETUP_BURST`: `composeApp/src/commonMain/kotlin/app/pillion/core/Handshake.kt`
   - Stop-and-wait streaming loop (`sendImage` -> `awaitImageAck`, 2000ms timeout, 1500ms reconnect): `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`
4. **Bluetooth RFCOMM Transport:**
   - Transport contract: `composeApp/src/commonMain/kotlin/app/pillion/core/ByteChannel.kt`
   - Android BT Classic SPP (`00007220-0000-1000-8000-00805F9B34FB`, matches bonded `YCCU*` / `*CCU*`): `androidApp/src/main/kotlin/app/pillion/android/RfcommByteChannel.kt` (`open`, `write`, `read`)

### 2. Inbound Events & Handlebar Buttons Pipeline (XMAX TFT -> App)
1. **Raw Read & Frame Parsing:**
   - Socket read: `RfcommByteChannel.read(buffer)` (`androidApp/src/main/kotlin/app/pillion/android/RfcommByteChannel.kt`)
   - Resync & framing: `FrameReader.next()` (`composeApp/src/commonMain/kotlin/app/pillion/core/FrameReader.kt`) -> emits `NaviFrameView(serviceType, payload)`.
   - *Parser note:* `FrameReader` currently ignores `version` (byte 4), `frameType` (byte 5), `payloadDataType` (byte 11), and incoming CRC (bytes 12..15).
2. **Current Dispatch & Drop Points (Target Seam for Spec 01):**
   - **Handshake drop:** `Handshake.awaitService()` (`composeApp/src/commonMain/kotlin/app/pillion/core/Handshake.kt`) silently skips any frame whose `serviceType` differs from the awaited handshake ID.
   - **Streaming drop:** `MirrorEngine.streamLoop()` (`composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`) spawns a `receiver` coroutine pushing `reader.next()` into `incomingFrames: Channel<NaviFrameView>`. Its only consumer is `awaitImageAck()`, which handles `ServiceType.IMAGE_ACK` (`80`) and **silently drops all other `serviceType` frames without logging**.
   - **Drain caveat:** `incomingFrames` is only drained inside `awaitImageAck()` after a frame is sent; if `screen.latestFrame()` returns `null`, inbound packets sit unread in the buffered channel until the next frame is sent.
   - **Missing protocol constants:** `docs/PROTOCOL.md` documents dash->phone commands (`48`–`56`, including `51` `APP_MAP_ZOOM_IN_REQUEST`, `52` `APP_MAP_ZOOM_OUT_REQUEST`, `55`/`56` start/stop content update, plus `65` vehicle speed, `69` sysinfo, `70` dialog select), none of which are defined in `ServiceType.kt` yet.
   - **No upward event propagation:** only `MirrorEngine.state: StateFlow<MirrorState>` propagates to `CaptureService` -> `AndroidMirrorController` -> `App.kt`.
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
