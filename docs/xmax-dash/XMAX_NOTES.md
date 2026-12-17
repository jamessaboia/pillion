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
- **Dash legibility & HMI ergonomics (SPEC-03 field test 2026-12-17):**
  - High-contrast dark theme (`480×234`), launcher cards (Google Maps / Waze / Spotify), and installed-status badges (`READY` vs `NO APP`) were clearly legible and well-received on the bike TFT.
  - **Dual-screen redundancy (XMAX 300):** The XMAX 300 already displays Speedometer, ODO, Fuel, and Clock permanently on its **left LCD**. Showing Speed and Clock again on the right TFT is redundant; the TFT should reserve that area for phone-exclusive data (phone battery %, Now Playing / Spotify, active confirmation/route state).
  - **Confirmation visibility:** The `22 px` bottom toast strip was actually obscured by the XMAX CCU's native bottom `"Estrada"` overlay bar (`CUR_ROAD_NAME_UPDATE svc=3`, ~`46 px` tall at the bottom of `480×234`). Confirmation feedback must live inside the usable upper canvas (`y <= 186 px`) as a prominent Hero panel takeover.
  - **Physical XMAX 300 native overlays (verified 2026-12-17 in SPEC-04):**
    - **Bottom (`46 px`, `y = 188..234`):** The Yamaha CCU renders a permanent black horizontal bar displaying `"Estrada"` (empty `CUR_ROAD_NAME_UPDATE svc=3`) over the bottom of `480×234`. Confirmed 100% cleared with `SAFE_BOTTOM_MARGIN_PX = 46f` (`y <= 186 px`); future SPEC-05 can repurpose `svc=3` to show useful native text inside that bar.
    - **Left (`50 px`, `x = 0..50`):** The Yamaha native ▲ / ▼ zoom arrows overlapped the far-left card edge when using `30 px` margin (without obscuring text); expanded to `SAFE_LEFT_MARGIN_PX = 50f` (`x >= 52 px`), matching upstream `DashMargins(50, 46)` for zero border overlap.
- **FPS and latency:**
  - Clean/simple frames (~3–4 KB JPEG): **13–16 fps**, average ACK **31–70 ms** (max ~80–224 ms).
  - Black/dimmed screen frames (~1 KB JPEG right before lock): **14–15 fps**, average ACK **21–40 ms**.
  - SPEC-03 `XmaxDashRenderer` (JPEG quality `55`, `9.3–10 KB/frame`): **9–11 fps**, average ACK **95–125 ms** (brief dip to 5–7 fps during screen-off transition, recovering immediately to 9–10 fps). Simplifying borders and tuning JPEG quality to ~40–45 should recover ~13–15 fps.
  - Detailed/complex screen frames (~12 KB JPEG, Google Maps): **7–10 fps**, average ACK **90–140 ms** (max spikes ~200–382 ms).
- **Lock screen and background:**
  - **Mirror Mode (`CastMode.MIRROR`, 2026-12-17):** Android 16 revokes `MediaProjection` when the Samsung S23 screen locks, dropping BT and showing **"Erro de conexão"** with a locked-phone icon.
  - **XMAX Dash Mode (`CastMode.XMAX_DASH`, CONFIRMED 2026-12-17):** Ran continuously for **>2 minutes** (`11:20:24`–`11:22:28`) **with the phone screen completely turned off/locked** — zero disconnects, zero `IMAGE_ACK_TIMEOUT`s, zero RFCOMM errors. Confirms `FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE` + `PARTIAL_WAKE_LOCK` + in-process `ScreenSource` solves pocket-riding battery saving on Android 16.
- **Battery and thermal behavior:** [not yet tested in ride]
- **Bluetooth conflicts:** Handshake, JPEG streaming, and serialized `dash-out:` control replies remained completely stable across 4 sessions (even with a Garmin Forerunner 55 connecting/disconnecting on BT concurrently at `10:18:24` / `10:20:18`).

## Test Log
- **2026-12-16 (SPEC-01):** First real test on Yamaha XMAX 300 2026 (`006-B3952-03`, `480x234`). Handshake succeeded cleanly. Confirmed steady ~1 Hz `MCU_VEHICLE_SPEED_UPDATE (65)`, `APP_START/STOP_CONTENT_UPDATE_REQUEST (55/56)` on entering/leaving nav view, and one `APP_MAP_ZOOM_OUT_REQUEST (52)`. No raw Up/Down/Select/Back keycodes exist on NaviLite; cluster firmware mediates commands via its own menu/state.
- **2026-12-17 (SPEC-02):** Verified `DashControlResponder` + `XMAX_PROBE` on Yamaha XMAX 300 2026. **18/18** consecutive Up (`51`) and Down (`52`) clicks reliably arrived and received `svc=14` replies in 1–132 ms (TFT arrows turned blue on every press). `svc=55` refreshed state 9/9 times with zero RFCOMM errors. `XMAX_PROBE` (`NAV_STATUS=1`, `HOME=1`, `OFFICE=1`) unlocked the cluster Select menu ("Parar navegação", "Ir para casa", "Ir para o trabalho"). Also confirmed Android 16 revokes `MediaProjection` when the phone screen locks in Mirror mode, dropping BT and showing the locked-phone connection error on the TFT.
- **2026-12-17 (SPEC-03):** Verified `CastMode.XMAX_DASH` on Yamaha XMAX 300 2026 (`11:20:24`–`11:22:28`, >2 min continuous). **Screen-off pocket streaming 100% confirmed** (zero drops/timeouts after Samsung S23 screen locked). `svc=65` raw payload confirmed (`ft=3 pdt=1 len=3 hex=00 00 00`, parsed `0 km/h`). Installed-app detection accurately marked Google Maps & Spotify `READY` and Waze `NO APP`. Handlebar Up (`51`) / Down (`52`) navigation worked smoothly; **`DOUBLE_UP (51+51)` fired 4/4 times** (`137–240 ms` gap — 3× `GOOGLE_MAPS`, 1× `WAZE`), though the `22 px` bottom confirmation bar was too subtle visually. Native Select menu was opened/closed 6× (`56 -> 55`), without confirming "Parar navegação" (`49` still pending). Frames averaged `9–10 KB` (`9–11 fps`, `95–125 ms` ACK). UX review noted Speed + Clock on the right TFT duplicate the XMAX left LCD and should be replaced by phone-exclusive info (battery %, Now Playing / big confirmation panel).
- **2026-12-17 (SPEC-04):** Visual & physical fit verified on Yamaha XMAX 300 2026. Coolwalk layout (BT + phone battery %, Dynamic Hero Card with live Spotify Now Playing & full-card confirmation takeover, no duplicated speed/clock) approved visually. Discovered permanent native bottom black `"Estrada"` bar (`CUR_ROAD_NAME_UPDATE svc=3`, `46 px` tall) — fixed and confirmed 100% clear with `SAFE_BOTTOM_MARGIN_PX = 46f`. Left ▲/▼ native arrows still clipped the outer edge of left cards at `30 px`, so left gutter was expanded to `SAFE_LEFT_MARGIN_PX = 50f` (matching upstream `DashMargins(50, 46)`). **Handlebar UX note for SPEC-05:** rapid consecutive ▲ presses to move up quickly triggered unintended `DOUBLE_UP` confirmations under the current `650 ms` window (intentional double-taps in SPEC-03 were `137–240 ms`); explore tighter window (~`320–350 ms`) vs. alternative confirm gestures (long-press ▲ probe, rapid ▲+▼, or native Select `svc=49`) in SPEC-05.
- **2026-12-17 (SPEC-05):** Real bike test on Yamaha XMAX 300 2026 (`15:23:18`–`15:29:12`, ~6 min, zero RFCOMM drops, `7–9 KB/frame`, `9–12 fps`). Key findings:
  - **Select button physical split confirmed:** Short-press Select opens Yamaha's global cluster menu (*Música*, *Proteção contra vento*, *ODO/Trip*); **long-press Select** opens the Garmin nav submenu (*Parar navegação*, *Ir para casa*, *Ir para o trabalho*). Confirming *"Parar navegação"* **emitted `svc=49 (APP_STOP_ROUTE_REQUEST)` 4/4 times** (`15:27:18`, `15:27:21`, `15:27:24`, `15:27:33`).
  - **Rock Confirm (`▲→▼`) ergonomics:** Fired reliably in code (`151–436 ms`), **but rejected by rider** as awkward and counter-intuitive on the physical handlebar pod — must be replaced in SPEC-06.
  - **Notification Access missing during test:** Spotify Deck entered cleanly (`SPOTIFY_DECK`), but all Play/Next/Prev presses logged `notification access not granted` (`WARNING(MEDIA ACCESS)`), which also prevented `XmaxMediaNotificationListener` from binding for Maps TBT.
  - **Android 16 Background Activity Launch (BAL):** Calling `startActivity()` for Google Maps from `CaptureService` logged success with no exception, yet Android 16 silently blocked launching Maps on the phone even while unlocked.
  - **`svc=3 (ROAD)` outbound & visual CONFIRMED:** `dash-out: svc=3(ROAD) hex=58 4d 41 58 20 44 61 73 68` (`"XMAX Dash"`) sent cleanly on every `svc=55` refresh and **visually replaced `"Estrada"` with `"XMAX Dash"`** in the Yamaha native bottom bar on the XMAX 300 TFT!
  - **Product North Star clarified:** Rider wants the **actual live Google Maps / Waze map UI** projected onto the XMAX 300 TFT (CarPlay-style, showing the map and route visually, screen-off in pocket) — achievable by integrating Pillion's existing `DashServer` `VirtualDisplay` (`CastMode.DASH`) directly inside `XMAX Dash`.