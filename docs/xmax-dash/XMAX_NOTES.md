# Field Notes — Yamaha XMAX 300

Record only real observations gathered from testing with the bike and phone.

## Test Environment
- **Bike:** Yamaha XMAX 300 (2026) — BT device `YCCU_000603030127B7` (`38:F9:F5:E8:24:6E`), CCU `SEC_DATA` part `006-B3952-03` (`MODEL_IXWW22`)
- **Negotiated Dash Resolution:** `480x234` (virtual display initialized at `480x240`, resized to `480x234` after handshake)
- **Phone / OS:** Samsung Galaxy S23 (`SM-S911B`) / Android 16 (API 36)
- **Tested build:** Fork debug build (`0.3.0-alpha` + SPEC-01 inbound logging)
- **Physical handlebar controls:** 4 buttons only — **Up**, **Down**, **Select (middle)**, **Back/Home** (no Left/Right)

## Handlebar Button Mapping
Observed inbound NaviLite frames (`dash-in:`) during the 2026-12-16 stationary test (default Pillion `SETUP_BURST`: `NAV_STATUS=0`, `HOME=0`, `OFFICE=0`, static `ZOOM` with no dynamic zoom-update replies):

- **All non-`IMAGE_ACK` inbound frames observed:**
  - `svc=82 (AUTH_ACK)` `ft=3 pdt=0 len=2 hex=01 00` — during and immediately after handshake.
  - `svc=65 (MCU_VEHICLE_SPEED_UPDATE)` `ft=3 pdt=1 len=3 hex=00 00 00` — steady ~0.95 Hz (every ~1.05 s) while stationary.
  - `svc=55 (APP_START_CONTENT_UPDATE_REQUEST)` `ft=1 pdt=0 len=2 hex=01 00` — observed 4x (entering/returning to the dash navigation view).
  - `svc=56 (APP_STOP_CONTENT_UPDATE_REQUEST)` `ft=1 pdt=0 len=2 hex=01 00` — observed 3x (exiting the dash navigation view via Back/Home or cluster menu).
  - `svc=52 (APP_MAP_ZOOM_OUT_REQUEST)` `ft=1 pdt=0 len=0 hex=` — observed 1x (`18:20:34.729`).
- **Key finding:** The XMAX 300 CCU does **not** forward raw handlebar keycodes over NaviLite; it processes buttons locally in the cluster UI and emits high-level NaviLite semantic requests (`52`, `55`, `56`, etc.).
- **Visual TFT observations (rider report, 2026-12-16):**
  - Inside the navigation view, the XMAX TFT draws **Up (▲) and Down (▼) arrow icons on the left side** of the screen.
  - Pressing handlebar **Up** or **Down** turns the corresponding arrow icon gray (visual press feedback on the cluster), even when no subsequent NaviLite frames arrived after the single `svc=52` at `18:20:34.729`.
  - **Strong hypothesis:** After sending `svc=52 (APP_MAP_ZOOM_OUT_REQUEST)`, the CCU waits for a `MAP_ZOOM_LEVEL_UPDATE (svc=14)` reply (as documented in `docs/PROTOCOL.md`) before emitting further `51`/`52` zoom requests. Also, because `SETUP_BURST` advertises `NAV_STATUS=0`, `HOME=0`, `OFFICE=0`, route/menu actions (`49`, `50`, `53`, `54`) may remain disabled on the cluster.
  - Pressing **Back/Home** exited the navigation screen (correlating with `svc=56 APP_STOP_CONTENT_UPDATE_REQUEST`); **Select (middle)** likely re-entered navigation from the cluster menu (`svc=55 APP_START_CONTENT_UPDATE_REQUEST`).
  - Note on media: the XMAX 300 TFT has a native Music option outside navigation (untested with Spotify so far).
- **Next probe (SPEC-02):**
  - Reply to `svc=51 (ZOOM_IN)` and `svc=52 (ZOOM_OUT)` with `MAP_ZOOM_LEVEL_UPDATE (svc=14)` and refresh state on `svc=55 (START_CONTENT_UPDATE)`.
  - Test advertising `NAV_STATUS=1`, `HOME=1`, `OFFICE=1` (as a probe) to see if repeatable `51`/`52` clicks and any Select-menu commands (`49`, `50`, `53`, `54`) unlock on the XMAX TFT.

## Performance, Visuals, and Stability
- **Dash legibility:** [to be filled from rider observation]
- **FPS and latency:**
  - Clean/simple frames (~3–4 KB JPEG): **13–16 fps**, average ACK **35–70 ms** (max ~80–211 ms).
  - Detailed/complex screen frames (~12 KB JPEG): **8–9 fps**, average ACK **100–130 ms** (max spikes ~200–312 ms).
  - Takeaway: a minimalist, dark high-contrast dedicated dashboard keeping JPEGs around 3–5 KB will run ~2x smoother than mirroring a dense phone screen.
- **Lock screen and background:** [not yet tested in pocket/ride]
- **Battery and thermal behavior:** [not yet tested in ride]
- **Bluetooth conflicts:** Handshake and streaming stayed stable for the full ~2-minute stationary session; Pillion continued streaming/receiving ACKs even between `svc=56` (STOP) and `svc=55` (START).

## Test Log
- **2026-12-16:** First real test on Yamaha XMAX 300 2026 (`006-B3952-03`, `480x234`) with SPEC-01 logging. Handshake succeeded cleanly. Confirmed steady ~1 Hz `MCU_VEHICLE_SPEED_UPDATE (65)`, `APP_START/STOP_CONTENT_UPDATE_REQUEST (55/56)` on entering/leaving nav view, and one `APP_MAP_ZOOM_OUT_REQUEST (52)`. No raw Up/Down/Select/Back keycodes exist on NaviLite; cluster firmware mediates commands via its own menu/state.