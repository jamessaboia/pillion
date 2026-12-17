# SPEC-01 — Handlebar & Inbound Dash Event Logging

- **Status:** Completed (automated tests green; verified on Yamaha XMAX 300 2026 — results recorded in `docs/xmax-dash/XMAX_NOTES.md`)
- **Target bike:** Yamaha XMAX 300 (NaviLite over Bluetooth Classic RFCOMM)
- **Scope modules:** `:composeApp` only (no `:androidApp`, `iosApp/`, or SDL changes)

## 1. Objective

Capture and log every inbound NaviLite frame sent by the Yamaha XMAX 300 dashboard (except routine `IMAGE_ACK` frames) so we can identify the exact `serviceType`, header metadata, and raw payload bytes produced by each handlebar button during a real test on the bike, without needing a USB cable.

## 2. In-Scope vs. Out-of-Scope

### In-Scope
- Expose `frameType` and `payloadDataType` (with backward-compatible defaults) in `NaviLiteCodec` and `NaviFrameView`.
- Add documented dash-to-phone service IDs from `docs/PROTOCOL.md` (`48`–`56`, `65`, `69`, `70`) and a pure `ServiceType.nameOf(serviceType)` helper in `ServiceType.kt`.
- Add a small pure formatter for inbound frames (including hex payload formatting capped at 64 bytes to keep logs bounded).
- Intercept all non-`IMAGE_ACK` inbound frames directly in `MirrorEngine.streamLoop()`'s `receiver` coroutine (so events are logged immediately even when `screen.latestFrame()` returns `null`) and emit them to:
  1. `Logger.d("dash-in: ...")` (automatically captured by Android's `DiagnosticLogs` `.zip` export), and
  2. an optional `onInboundFrame: (NaviFrameView) -> Unit = {}` callback on `MirrorEngine` (preparing the seam for the future Handlebar Input Controller).
- Log unexpected/interleaved frames skipped during `Handshake.awaitService()` using the same `dash-in:` format and optional callback.
- Wrap callback invocation in `runCatching` so an observer error can never drop the Bluetooth session.
- Add unit tests in `:composeApp` covering codec metadata, formatting, handshake skipped frames, and `MirrorEngine` streaming/silent-screen inbound event delivery without regressing `IMAGE_ACK` handling.

### Out-of-Scope
- Mapping button events to app actions (zoom, Spotify, navigation focus) — deferred until real XMAX payloads are recorded in `docs/xmax-dash/XMAX_NOTES.md`.
- UI changes in `:composeApp` or `:androidApp` (existing **Settings -> Share diagnostic logs** already captures `Logger.d` under tag `"Pillion"`).
- CRC validation on inbound frames or changes to `RfcommByteChannel`, `DashServer`, `iosApp/`, or `androidApp/.../sdl/`.

## 3. Exact Files to Touch

1. `composeApp/src/commonMain/kotlin/app/pillion/protocol/NaviLiteCodec.kt`
   - Add `frameTypeAt(data, off)` (byte `off + 5`) and `payloadDataTypeAt(data, off)` (byte `off + 11`).
2. `composeApp/src/commonMain/kotlin/app/pillion/protocol/ServiceType.kt`
   - Add dash-to-phone constants (`48`–`56`, `65`, `69`, `70`) and `nameOf(serviceType: Int): String`.
3. `composeApp/src/commonMain/kotlin/app/pillion/core/FrameReader.kt`
   - Extend `NaviFrameView` with `frameType: Int = 0` and `payloadDataType: Int = 0` (preserving existing constructor callers) and populate them in `FrameReader.next()`.
   - Add a pure helper `formatInboundFrame(frame: NaviFrameView, maxPayloadBytes: Int = 64): String`.
4. `composeApp/src/commonMain/kotlin/app/pillion/core/Handshake.kt`
   - Add optional `onSkippedFrame: (NaviFrameView) -> Unit = {}` parameter; log skipped frames with `"dash-in(handshake): ..."` and invoke callback safely via `runCatching`.
5. `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`
   - Add optional `onInboundFrame: (NaviFrameView) -> Unit = {}` constructor parameter.
   - Pass the same logging/callback handler into `Handshake`.
   - In `streamLoop()`'s `receiver` coroutine: route `ServiceType.IMAGE_ACK` to `incomingFrames`; for any other `serviceType`, log `"dash-in: ${formatInboundFrame(frame)}"` via `Logger.d` and invoke `onInboundFrame(frame)` inside `runCatching`.
6. `composeApp/src/commonTest/kotlin/app/pillion/InboundDashEventTest.kt` (new test file)
   - Focused unit tests for all acceptance criteria below.

## 4. Log Format Specification

Single-line, grep-friendly format under Android logcat tag `"Pillion"`:

```text
dash-in: svc=51(APP_MAP_ZOOM_IN_REQUEST) ft=6 pdt=0 len=0 hex=
dash-in: svc=65(MCU_VEHICLE_SPEED_UPDATE) ft=6 pdt=0 len=3 hex=01 2c 00
dash-in: svc=99(UNKNOWN) ft=6 pdt=1 len=70 hex=00 01 ... (+6 bytes)
```

During handshake (before streaming begins):

```text
dash-in(handshake): svc=69(MCU_SYSINFO_UPDATE) ft=6 pdt=1 len=12 hex=...
```

## 5. Observable Acceptance Criteria

1. **No regression to video streaming:** All existing unit tests in `:composeApp` continue to pass unchanged (`MirrorEngineTest`, `FrameReaderHandshakeTest`, `ProtocolTest`, etc.).
2. **Real-time delivery during silence:** When `screen.latestFrame()` returns `null` (no outgoing JPEG frames), inbound non-`IMAGE_ACK` frames (e.g., `51`, `52`, or an unknown ID like `120`) are still read, logged, and delivered to `onInboundFrame` immediately without stalling.
3. **Interleaved with `IMAGE_ACK`:** When inbound command frames arrive between `sendImage()` and its matching `IMAGE_ACK`, the command frames are logged/delivered and `IMAGE_ACK` matching succeeds normally without timeout.
4. **Handshake visibility:** Unexpected frames arriving during `Handshake.perform()` (before `ESN_UPDATE` or `SEC_DATA`) are logged and delivered to `onInboundFrame` without breaking authentication.
5. **Fault isolation:** An exception thrown inside `onInboundFrame` is caught and logged via `Logger.e`, and does **not** terminate or reconnect the active Bluetooth session.
6. **Bounded hex formatting:** `formatInboundFrame` prints exact uppercase/lowercase two-digit hex bytes separated by spaces (standard lowercase `%02x` style), includes `ServiceType.nameOf(...)`, and truncates payloads longer than 64 bytes with `... (+N bytes)`.

## 6. Verification Steps

### Automated Verification (Local)
Run targeted KMP/Android unit tests:
```bash
./gradlew :composeApp:testAndroidHostTest
```
(Or `./gradlew :composeApp:check` / exact Gradle test task available in `:composeApp`.)

### Field Verification (On the Yamaha XMAX 300)
1. Install the debug APK on the phone and connect to the XMAX 300 (`YCCU*`) as usual.
2. With the bike powered on (stationary), press each handlebar button one at a time in a known sequence (e.g., Up, Down, Left, Right, Confirm/Home/Back — pausing ~2 seconds between presses and noting the order/timestamps).
3. In the app, open **Settings -> Share diagnostic logs** and export the `.zip`.
4. Filter `logcat.txt` inside the `.zip` for `dash-in` and record the real observed `serviceType` + `hex` payloads for each button in `docs/xmax-dash/XMAX_NOTES.md`.
