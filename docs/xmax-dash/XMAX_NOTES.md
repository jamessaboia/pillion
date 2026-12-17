# Field Notes — Yamaha XMAX 300

Record only real observations gathered from testing with the bike and phone.

## Test Environment
- **Bike:** Yamaha XMAX 300 (2026) — BT device `YCCU_000603030127B7` (`38:F9:F5:E8:24:6E`), CCU `SEC_DATA` part `006-B3952-03` (`MODEL_IXWW22`)
- **Negotiated Dash Resolution:** `480x234` (virtual display initialized at `480x240`, resized to `480x234` after handshake)
- **Phone / OS:** Samsung Galaxy S23 (`SM-S911B`) / Android 16 (API 36)
- **Tested build:** Fork debug build (`0.3.0-alpha` + SPEC-01 inbound logging)
- **Physical handlebar controls:** 4 buttons only — **Up**, **Down**, **Select (middle)**, **Back/Home** (no Left/Right)

## Handlebar Button Mapping

### SPEC-01 Baseline (2026-12-16 — static `SETUP_BURST`, no replies)
- `NAV_STATUS=0`, `HOME=0`, `OFFICE=0`, static `ZOOM` (`0x07`), no runtime control replies.
- Observed non-`IMAGE_ACK` inbound frames: `82 (AUTH_ACK)`, `65 (MCU_VEHICLE_SPEED_UPDATE ~0.95 Hz)`, `55 (START_CONTENT_UPDATE 4x)`, `56 (STOP_CONTENT_UPDATE 3x)`, and only **1x** `52 (APP_MAP_ZOOM_OUT_REQUEST)`.
- **Key finding:** The XMAX 300 CCU does **not** forward raw handlebar keycodes over NaviLite; it processes buttons locally in the cluster UI and emits high-level NaviLite semantic requests.
- Pressing Up/Down turned the left-side TFT arrow icons gray locally after the single `svc=52`, because the CCU gated further zoom requests waiting for `MAP_ZOOM_LEVEL_UPDATE (14)`.

### SPEC-02 Verification (2026-12-17 — `DashControlResponder` + `XMAX_PROBE`)
- Build: SPEC-02 (`DashSetupProfile.XMAX_PROBE`: `NAV_STATUS=1`, `HOME=1`, `OFFICE=1`, `initialZoomLevel=12`, auto-reply `svc=14` on `51`/`52` and 4-frame refresh on `55`).
- **Repeatable Up (`51`) & Down (`52`) — CONFIRMED 100% UNLOCKED:**
  - Across 3 rounds of 3× Up + 3× Down (18/18 presses), every single press emitted `dash-in: svc=51(APP_MAP_ZOOM_IN_REQUEST)` or `dash-in: svc=52(APP_MAP_ZOOM_OUT_REQUEST)` (`ft=1 pdt=0 len=0`), followed by our serialized `dash-out: svc=14(ZOOM)` reply in **1–132 ms** (`0c -> 0d -> 0e -> 0f -> 0e -> 0d -> 0c`).
  - **Visual TFT feedback:** Left-side Up (▲) and Down (▼) arrow icons on the XMAX TFT now highlight **blue** on every press (instead of locking/graying out).
  - Zero `IMAGE_ACK_TIMEOUT`s, zero RFCOMM errors, zero frame corruption across 4 sessions (~7 min total).
- **Content-start refresh (`55`) — CONFIRMED:**
  - Observed 9x `dash-in: svc=55(APP_START_CONTENT_UPDATE_REQUEST) hex=01 00`, each answered within **1–133 ms** by `NAV_STATUS (2)`, `GPS (13)`, `APP_SETTING (12)`, and `ZOOM (14)`.
- **Select button (`XMAX_PROBE`: `NAV_STATUS=1`, `HOME=1`, `OFFICE=1`) — CLUSTER MENU UNLOCKED:**
  - Pressing **Select (middle)** inside the map screen opened the **Yamaha native cluster menu** displaying active options including **Stop navigation ("Parar navegação")**, **Go Home ("Ir para casa")**, **Go to Work ("Ir para o trabalho")**, **plus additional scrollable items further down the list** (exact remaining labels to be noted on a future test; likely candidates from `docs/PROTOCOL.md`: Skip Waypoint `50`, Favorites / Gas Stations `48`, or TBT list).
  - Opening the cluster menu or pressing **Back/Home** (to exit to cluster gauges like avg speed / avg fuel) emitted `svc=56 (APP_STOP_CONTENT_UPDATE_REQUEST)`, and returning emitted `svc=55`.
  - *Follow-up note:* Confirming one of those Select-menu items was not yet captured in `logcat.txt`; confirming them is expected to emit `svc=49`, `50`, `53`, `54`, or `48` depending on the chosen option.
- **Note on media:** The XMAX 300 TFT has a native Music option outside navigation (untested with Spotify so far).

## Performance, Visuals, and Stability
- **Dash legibility:** [to be filled from rider observation]
- **FPS and latency:**
  - Clean/simple frames (~3–4 KB JPEG): **13–16 fps**, average ACK **31–70 ms** (max ~80–224 ms).
  - Black/dimmed screen frames (~1 KB JPEG right before lock): **14–15 fps**, average ACK **21–40 ms**.
  - Detailed/complex screen frames (~12 KB JPEG, Google Maps): **7–10 fps**, average ACK **90–140 ms** (max spikes ~200–382 ms).
  - Takeaway: a minimalist, dark high-contrast dedicated dashboard keeping JPEGs around 3–5 KB will run ~2x smoother than mirroring a dense phone screen.
- **Lock screen and background (CONFIRMED 2026-12-17 in Mirror Mode):**
  - In `CastMode.MIRROR` (`MediaProjection`), when the Samsung S23 (Android 16) screen times out and locks, frames drop to `1 KB` (black), then Android revokes `MediaProjection` (`screen: projection stopped` -> `capture released (projection_stopped)`), causing `CaptureService` to stop `MirrorEngine` and drop Bluetooth (`ACL_DISCONNECTED`).
  - The XMAX TFT displays **"Erro de conexão"** with Bluetooth, Maps, and a **locked-phone icon**.
  - **Architectural takeaway:** Custom dashboard rendering (`ScreenSource` without `MediaProjection`) or `DashServer` (`CastMode.DASH`) is essential for screen-off pocket riding; in Mirror mode, screen wake-lock is required if the phone screen is left unattended.
- **Battery and thermal behavior:** [not yet tested in ride]
- **Bluetooth conflicts:** Handshake, JPEG streaming, and serialized `dash-out:` control replies remained completely stable across 4 sessions (even with a Garmin Forerunner 55 connecting/disconnecting on BT concurrently at `10:18:24` / `10:20:18`).

## Test Log
- **2026-12-16 (SPEC-01):** First real test on Yamaha XMAX 300 2026 (`006-B3952-03`, `480x234`). Handshake succeeded cleanly. Confirmed steady ~1 Hz `MCU_VEHICLE_SPEED_UPDATE (65)`, `APP_START/STOP_CONTENT_UPDATE_REQUEST (55/56)` on entering/leaving nav view, and one `APP_MAP_ZOOM_OUT_REQUEST (52)`. No raw Up/Down/Select/Back keycodes exist on NaviLite; cluster firmware mediates commands via its own menu/state.
- **2026-12-17 (SPEC-02):** Verified `DashControlResponder` + `XMAX_PROBE` on Yamaha XMAX 300 2026. **18/18** consecutive Up (`51`) and Down (`52`) clicks reliably arrived and received `svc=14` replies in 1–132 ms (TFT arrows turned blue on every press). `svc=55` refreshed state 9/9 times with zero RFCOMM errors. `XMAX_PROBE` (`NAV_STATUS=1`, `HOME=1`, `OFFICE=1`) unlocked the cluster Select menu ("Parar navegação", "Ir para casa", "Ir para o trabalho"). Also confirmed Android 16 revokes `MediaProjection` when the phone screen locks in Mirror mode, dropping BT and showing the locked-phone connection error on the TFT.