# SPEC-02 — Handlebar Protocol Replies & Cluster State Probe

- **Status:** Completed (automated tests green; verified on Yamaha XMAX 300 2026 — results recorded in `docs/xmax-dash/XMAX_NOTES.md`)
- **Target bike:** Yamaha XMAX 300 2026 (`006-B3952-03`, `MODEL_IXWW22`, `480×234`, NaviLite over Bluetooth Classic RFCOMM)
- **Scope modules:** `:composeApp` only (no `:androidApp`, `iosApp/`, or SDL changes)

## 1. Objective

Unlock repeatable handlebar button commands on the Yamaha XMAX 300 2026 cluster by replying to inbound NaviLite dashboard requests with the protocol updates expected by Garmin/Yamaha firmware — without colliding with JPEG frames on the RFCOMM stream — and probe whether advertising active navigation/home/office state exposes additional Select-button commands (`49`, `50`, `53`, `54`) on the TFT.

### Background (from SPEC-01 field test on 2026-12-16)
- The XMAX 300 2026 has 4 physical handlebar buttons (**Up**, **Down**, **Select**, **Back/Home**).
- Inside the navigation view, the TFT draws left-side **Up (▲)** and **Down (▼)** arrow icons that turn gray when pressed, yet only a single `svc=52 (APP_MAP_ZOOM_OUT_REQUEST)` arrived across the whole session.
- `docs/PROTOCOL.md` specifies that `APP_MAP_ZOOM_IN_REQUEST (51)` and `APP_MAP_ZOOM_OUT_REQUEST (52)` expect a `MAP_ZOOM_LEVEL_UPDATE (14)` reply, and `APP_START_CONTENT_UPDATE_REQUEST (55)` (`contentType=1`) expects a refresh of `NAV_STATUS (2)`, `GPS (13)`, `APP_SETTING (12)`, and `ZOOM (14)`.
- Current `Handshake.SETUP_BURST` advertises `NAV_STATUS=00 00`, `HOME=00 00`, `OFFICE=00 00`, and static `ZOOM` with byte 0 = `0x07`.

## 2. In-Scope vs. Out-of-Scope

### In-Scope
1. **Pure control-frame state machine (`DashControlResponder` + `DashSetupProfile`):**
   - Introduce `DashSetupProfile` (with named presets `XMAX_PROBE` and `UPSTREAM_DEFAULT`) controlling initial/refresh state for `NAV_STATUS`, `HOME`, `OFFICE`, and `initialZoomLevel`.
   - Default to `DashSetupProfile.XMAX_PROBE` (`navActive = true`, `homeAvailable = true`, `officeAvailable = true`, `initialZoomLevel = 12`) for this probe build so the field test can evaluate both repeatable `51`/`52` presses and whether Select unlocks `49`/`50`/`53`/`54` in a single bike session (easy 1-line switch back to `UPSTREAM_DEFAULT` if undesired).
   - Maintain a virtual zoom level strictly inside the safe interior `[8..18]` (starting at `12` / `0x0C`, well inside the proven `0x19` max and above `0x06`/`0x07`), preserving bytes `1..9` byte-for-byte from the verified `SETUP_BURST` zoom frame (`0x19, 0x06, 0x00, "0.2 mi"`):
     - `APP_MAP_ZOOM_IN_REQUEST (51)`: step `level` upward (`if (level < 18) level + 1 else 12`) and emit `MAP_ZOOM_LEVEL_UPDATE (14)` (`PDT_POINTER`).
     - `APP_MAP_ZOOM_OUT_REQUEST (52)`: step `level` downward (`if (level > 8) level - 1 else 12`) and emit `MAP_ZOOM_LEVEL_UPDATE (14)` (`PDT_POINTER`).
     - Rationale: guarantees every press emits a distinct, strictly interior level so the cluster neither deduplicates unchanged updates nor clamps/disables the Up/Down arrow icons.
   - Handle `APP_START_CONTENT_UPDATE_REQUEST (55)` when `contentType == 1` (`NAVI_IMAGE`, payload `01 00` or empty fallback) by emitting the 4 documented refresh frames in order:
     1. `NAV_STATUS (2)` (`PDT_VALUE`, `01 00` or `00 00` per profile)
     2. `GPS (13)` (`PDT_VALUE`, `01 00`)
     3. `APP_SETTING (12)` (`PDT_VALUE`, `01 00`)
     4. `ZOOM (14)` (`PDT_POINTER`, current zoom payload)
   - Ignore non-`NAVI_IMAGE` content types (e.g., `02 00` TBT-only) safely without emitting incorrect state frames.
2. **Serialized outbound writes in `MirrorEngine` (single-writer pattern):**
   - In `streamLoop()`, create a fresh session-scoped `DashControlResponder` and a bounded `outboundControl` `Channel<OutboundControlFrame>` (capacity 64, `BufferOverflow.DROP_OLDEST`).
   - In the `receiver` coroutine: after logging `dash-in:` and before/independently of external `onInboundFrame`, ask `responder.onInboundFrame(frame)` for any reply frames and enqueue them via non-blocking `outboundControl.trySend(...)`. `receiver` **never** calls `channel.write(...)`, preventing both RFCOMM byte interleaving and bidirectional Bluetooth write/read deadlocks.
   - In the `streamLoop` sender loop (the sole writer on `channel`):
     - Drain all pending `outboundControl` frames at the top of each loop iteration (between `awaitImageAck` and the next `sendImage`, and before checking `screen.latestFrame() == null`).
     - When `screen.latestFrame()` returns `null`, wait up to 15 ms on `outboundControl.receive()` (via `withTimeoutOrNull(15)`) instead of blind `sleepMs(15)`, so replies are sent immediately (<1 ms) even on a silent screen while preserving the 15 ms frame-polling cadence.
     - Log every transmitted control reply with `Logger.d("dash-out: ...")` using the same `formatInboundFrame`-style format so `grep "dash-" logcat.txt` captures the full inbound/outbound dialogue with timestamps.
   - Reset `DashControlResponder` and `outboundControl` cleanly on every reconnect so stale replies from a dropped link never leak into a new session.
3. **Handshake integration (`Handshake.kt`):**
   - Parameterize `Handshake` with optional `setupProfile: DashSetupProfile = DashSetupProfile.XMAX_PROBE` (preserving trailing-lambda `onSkippedFrame` compatibility) so `SETUP_BURST` (still 11 frames / 14 total) uses the exact same `NAV_STATUS`, `HOME`, `OFFICE`, and `ZOOM` payload builders as runtime replies.
4. **Unit tests (`:composeApp`):**
   - Add focused tests in `composeApp/src/commonTest/kotlin/app/pillion/DashControlResponderTest.kt` verifying pure responder logic, `Handshake` profile bursts, serialized writes in `MirrorEngine` (both silent screen and active JPEG streaming), reconnect isolation, and fault isolation.

### Out-of-Scope
- Pausing JPEG streaming or sending `IMAGE_STOPPED_UPDATE (20)` on `APP_STOP_CONTENT_UPDATE_REQUEST (56)` — the 2026-12-16 test proved continuous streaming across `56 -> 55` works stably; defer pause optimization to avoid risking video stalls during the button probe.
- TBT-only content mode (`contentType = 2`), native turn-by-turn lists (`svc=4`, `5`, `6`, `97`), or dialogs (`svc=25`, `32`).
- Flipping `NAV_STATUS` to `00 00` when `APP_STOP_ROUTE_REQUEST (49)` arrives (keep active during SPEC-02 so the rider can test multiple Select menu options in one session).
- Mapping handlebar commands to actual Maps/Waze/Spotify UI actions (next spec after SPEC-02 confirms which commands reliably fire on the XMAX 300).
- Changes to `:androidApp`, `RfcommByteChannel`, `DashServer`, `iosApp/`, or `androidApp/.../sdl/`.

## 3. Exact Files to Touch

1. `composeApp/src/commonMain/kotlin/app/pillion/core/DashControlResponder.kt` *(new)*
   - `DashSetupProfile` (`UPSTREAM_DEFAULT`, `XMAX_PROBE`)
   - `OutboundControlFrame(serviceType, payloadDataType, payload)`
   - `DashControlResponder(profile)` handling `51`, `52`, and `55` (`contentType == 1`), plus pure payload builders (`zoomPayload`, `boolStatusPayload`, `setupBurst`) shared with `Handshake`.
2. `composeApp/src/commonMain/kotlin/app/pillion/core/Handshake.kt`
   - Accept optional `setupProfile: DashSetupProfile = DashSetupProfile.XMAX_PROBE` (before `onSkippedFrame` so existing trailing-lambda calls keep compiling) and build `SETUP_BURST` via `DashControlResponder.setupBurst(setupProfile)`.
3. `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`
   - Accept optional `setupProfile: DashSetupProfile = DashSetupProfile.XMAX_PROBE`.
   - Pass `setupProfile` to `Handshake`.
   - Wire `DashControlResponder` + `outboundControl` channel inside `streamLoop()`, draining control replies on the single writer coroutine (`sendControlFrame` + `Logger.d("dash-out: ...")`) both during active JPEG streaming and while `screen.latestFrame() == null`.
4. `composeApp/src/commonTest/kotlin/app/pillion/DashControlResponderTest.kt` *(new)*
   - Unit tests covering all acceptance criteria below.

## 4. Log Format Specification

Inbound frames remain unchanged (`dash-in:`), and outbound control replies add a matching `dash-out:` line under logcat tag `"Pillion"`:

```text
dash-in: svc=52(APP_MAP_ZOOM_OUT_REQUEST) ft=1 pdt=0 len=0 hex=
dash-out: svc=14(ZOOM) ft=6 pdt=1 len=10 hex=0b 19 06 00 30 2e 32 20 6d 69
dash-in: svc=55(APP_START_CONTENT_UPDATE_REQUEST) ft=1 pdt=0 len=2 hex=01 00
dash-out: svc=2(NAV_STATUS) ft=6 pdt=0 len=2 hex=01 00
dash-out: svc=13(GPS) ft=6 pdt=0 len=2 hex=01 00
dash-out: svc=12(APP_SETTING) ft=6 pdt=0 len=2 hex=01 00
dash-out: svc=14(ZOOM) ft=6 pdt=1 len=10 hex=0b 19 06 00 30 2e 32 20 6d 69
```

## 5. Observable Acceptance Criteria

1. **No regression to existing tests:** All existing `:composeApp` unit tests (`MirrorEngineTest`, `FrameReaderHandshakeTest`, `InboundDashEventTest`, `ProtocolTest`, etc.) pass unchanged.
2. **Zoom replies (`51` & `52`):**
   - Each `APP_MAP_ZOOM_IN_REQUEST (51)` emits one valid `MAP_ZOOM_LEVEL_UPDATE (14)` (`FRAME_TYPE_PHONE=6`, `PDT_POINTER=1`, 10-byte payload) with a changed `level` strictly within `[8..18]`.
   - Each `APP_MAP_ZOOM_OUT_REQUEST (52)` emits one valid `MAP_ZOOM_LEVEL_UPDATE (14)` with a changed `level` strictly within `[8..18]`.
   - Repeated clicks past the interior bounds (`8` or `18`) wrap cleanly back to `12` without ever repeating the same consecutive level or reaching `0`/`6`/`25`.
3. **Content-start refresh (`55`):**
   - `APP_START_CONTENT_UPDATE_REQUEST (55)` with payload `01 00` emits exactly 4 frames in order: `NAV_STATUS (2)`, `GPS (13)`, `APP_SETTING (12)`, `ZOOM (14)` matching the active `DashSetupProfile` and current zoom level.
   - `APP_START_CONTENT_UPDATE_REQUEST (55)` with non-image content type (e.g. `02 00`) emits 0 frames.
4. **Profiled handshake (`XMAX_PROBE` vs `UPSTREAM_DEFAULT`):**
   - `Handshake.perform()` still writes exactly 14 valid NaviLite frames (3 auth + 11 setup burst).
   - With `XMAX_PROBE`, `NAV_STATUS`, `HOME`, and `OFFICE` carry `01 00` and `ZOOM` starts at `0x0C` (`12`).
   - With `UPSTREAM_DEFAULT`, `NAV_STATUS`, `HOME`, and `OFFICE` carry `00 00` and `ZOOM` starts at `0x07` (`7`).
5. **Serialized, deadlock-free RFCOMM writes:**
   - Every `channel.write(...)` call during `streamLoop()` occurs strictly on the single writer path (no concurrent overlapping writes when `51`/`52`/`55` arrive mid-streaming).
   - Every written byte slice is a complete, valid `"nAl@"` frame with valid CRC-32/MPEG-2.
   - Control replies are sent promptly both while streaming JPEGs (without breaking `IMAGE_ACK` matching) and while `screen.latestFrame()` returns `null`.
6. **Fault isolation:** An exception thrown inside external `onInboundFrame` still does not prevent `DashControlResponder` replies from being sent or drop the session.

## 6. Verification Steps

### Automated Verification (Local)
```bash
./gradlew :composeApp:testAndroidHostTest
```

### Field Verification (On the Yamaha XMAX 300 2026)
1. Build and install the debug APK (`./gradlew :androidApp:installDebug`), connect to `YCCU_000603030127B7`, and enter the navigation view on the XMAX TFT.
2. **Test 1 — Repeatable Zoom (Up / Down):** Press **Up** 3 times (pausing ~1–2 s between presses), then **Down** 3 times. Observe whether the TFT arrow icons react consistently and check `logcat.txt` for paired `dash-in: svc=51/52` -> `dash-out: svc=14`.
3. **Test 2 — Select button menu probe (`NAV_STATUS=1`, `HOME=1`, `OFFICE=1`):** Press **Select (middle)** (short and long press) inside the navigation view. Observe whether new menu options appear on the TFT (e.g., Stop Route, Skip Waypoint, Go Home, Go Office) and activate any visible options to see if `svc=49`, `50`, `53`, or `54` appear in `logcat.txt`.
4. **Test 3 — Exit & Re-enter (`56 -> 55`):** Press **Back/Home** to leave navigation and **Select** to re-enter. Verify `dash-in: svc=55` is followed by the 4 `dash-out:` refresh frames (`2`, `13`, `12`, `14`) and that **Up/Down** still work immediately afterward.
5. Export diagnostic logs (**Settings -> Share diagnostic logs**), filter locally with `grep "dash-" logcat.txt`, and record the findings in `docs/xmax-dash/XMAX_NOTES.md`.
