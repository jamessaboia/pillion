# Touring Product Backlog — XMAX Ride (Zero-Cost Roadmap)

Independent motorcycle touring & HMI product research for **XMAX Ride** (Yamaha XMAX 300 2026 — `480×234` NaviLite TFT), benchmarked against flagship touring hardware/apps (**Garmin zūmo XT2**, **Chigee AIO-5**, **Calimoto**, **Kurviger**) and constrained strictly to **$0 / zero-cost** personal operation.

---

## 1. Zero-Cost Policy & Verified Free Data Sources

Every feature in this backlog must run at **$0 recurring cost** (no credit card, no paid SaaS, no paid API tiers, no bike wiring modifications):

| Need | Free Source / Mechanism | Cost & Terms | Notes |
|---|---|---|---|
| **Weather, Rain Ahead & Sunset** | [Open-Meteo Forecast API](https://open-meteo.com/) (`api.open-meteo.com/v1/forecast`) | **$0** — Free for non-commercial personal use, **no API key**, 10,000 req/day, CC-BY 4.0 attribution | Worldwide coverage incl. Brazil; supports multi-coordinate single GET (`current`, `hourly`, `minutely_15`, `daily=sunset`). |
| **Remaining km & ETA to Destination** | Android `NotificationListenerService` (`XmaxNavParser` reading Google Maps ongoing notification) | **$0** — 100% local, offline | Google Maps notifications already include remaining distance and ETA (e.g. `2 h 15 min (168 km) · 16:40`). Waze does not publish these in notifications. |
| **Nearby Gas Stations / POIs** | [OpenStreetMap Overpass API](https://overpass-api.de/) (`amenity=fuel`) | **$0** — Free open data (ODbL), **no API key** | Rate-limited fairly; suitable for low-frequency personal queries (e.g. only when estimated range is low or on manual request). |
| **Sunset / Sunrise (Offline Fallback)** | Local astronomical calculation (NOAA solar equation) or Open-Meteo `daily=sunset` | **$0** — Pure math / bundled in weather call | Zero network calls required for pure math fallback. |
| **Vehicle Speed & Riding Time** | Yamaha XMAX 300 CCU `svc=65 (MCU_VEHICLE_SPEED_UPDATE)` + phone GPS | **$0** — Built-in | Already decoded silently at ~0.95 Hz in `XmaxDashController`. |
| **Maps & Turn-by-Turn** | Google Maps (highway/touring) + Waze (city/alerts) via `DashServer` | **$0** — Free consumer apps | Decided baseline through SPEC-11. |

---

## 2. Yamaha XMAX 300 Hardware Reality (What the Bike Sends vs. Does Not Send)

Verified via [PROTOCOL.md](../PROTOCOL.md) and real logs in [XMAX_NOTES.md](XMAX_NOTES.md):

- **What the XMAX 300 CCU (`006-B3952-03`) DOES send over NaviLite BT (`0x7220`):**
  - `svc=65 (MCU_VEHICLE_SPEED_UPDATE)` at ~0.95 Hz (`km/h`).
  - Handlebar semantic requests: `svc=51` (▲), `svc=52` (▼), `svc=49` (Hold Select → Stop Route), `svc=53` (Go Home), `svc=54` (Go Work), `svc=55/56` (Nav screen enter/exit).
- **What the XMAX 300 CCU does NOT expose over NaviLite BT:**
  - **No fuel tank level**, **no odometer**, **no ECU fuel consumption**, **no RPM**, **no tire pressure (TPMS)**.
  - Reading real ECU fuel/consumo would require buying an external **Euro5/OBD-II Bluetooth adapter** plugged into the bike's diagnostic port (conflicts with $0 + no-bike-modification constraints unless opted into later).
- **How flagship motorcycle GPS units solve Fuel Range without ECU integration:**
  - Even the **$600 Garmin zūmo XT2** does **not** read the motorcycle's fuel sensor over Bluetooth — it provides a **manual 1-tap "Full Tank" reset** combined with a configurable range per tank (for the XMAX 300's `13.2 L` tank, typically `~320–360 km` real touring range), subtracting ridden distance via GPS/`svc=65`, warning when estimated range drops below a reserve threshold, and comparing against the remaining km to the destination!

---

## 3. Touring Pain Points Benchmarked (Competitors & Rider Research)

Research across **Garmin zūmo XT2**, **Chigee AIO-5**, **Calimoto**, **Kurviger**, and long-distance rider pain-point studies identifies 6 core challenges on a motorcycle:

1. **Phone battery & thermal survival in pocket/glovebox** (forgotten active session after parking, overheating in sun/glovebox).
2. **Sudden rain ("Gear-Up Dilemma")** — deciding whether to stop and put on rain gear *before* riding into a storm wall. Neither Google Maps nor Waze warns proactively about rain 15–20 km ahead.
3. **Glove-first / hands-on-bars control** — launching routine destinations (Home / Work) or stopping routes without unlocking the phone.
4. **Fuel stop anxiety** — smaller motorcycle tanks + rural/highway stretches where missing a gas station creates high stress.
5. **The "Race Against Sunset" (Twilight Panic)** — low-angle glare, tinted visors in the dark, and rural wildlife at dusk; Garmin zūmo XT2 explicitly offers customizable pre-sunset warnings.
6. **Cumulative rider fatigue** — continuous wind/vibration/posture fatigue on highways; Garmin zūmo XT2 offers **Break Planning** rest reminders after continuous riding duration/distance.

---

## 4. Prioritized Zero-Cost Backlog (SPEC-12 → SPEC-16+)

### SPEC-12 (Implemented — Pending Field Test) — *Touring Battery Autonomy & Rain-Ahead Radar*
- **Smart Auto-Stop + Stepped Reconnect Backoff:** fast reconnect (`1.5 s`) for the first 3 min (quick stop / key bounce), stepped backoff (`5 s` → `10 s`), automatic clean shutdown after configurable idle timeout (default **15 min**, configurable `10 / 15 / 20 min / Off`) with localized notification.
- **1-Tap BT Connect Prompt (`ACL_CONNECTED`):** optional gentle notification when the bonded Yamaha XMAX 300 connects while Cockpit is idle (*"XMAX 300 conectada — Iniciar Cockpit"*).
- **Rain-Ahead Weather Radar (`Open-Meteo`, $0):** fetches current weather + projected point **15 km ahead** along travel heading every ~12 min; stays silent on `svc=3` in dry weather, triggers a one-shot `5 s` ASCII-safe warning on `svc=3` (`! Chuva 15km · 75%` / `! Rain 15km · 75%`) with 20-min cooldown when rain is detected, plus a compact ambient weather pill inside the idle Launcher Hero Card.

### SPEC-13 (Priority #1 Next) — *OEM Visual Harmony, Zero-Redundancy & Plain-Language UX Polish*
*Goal: Elevate visual cohesion with the Yamaha XMAX 300 and make every screen effortless for non-technical riders — **keep the Horizon Crest logo and the "Cockpit" label 100% untouched**.*
- **SPEC-12 field polish:**
  - `XmaxBluetoothPromptReceiver`: add `30 s` connect-burst debounce + `.setOnlyAlertOnce(true)` + quiet `xmax_bt_prompt_v2` channel so Yamaha's multi-profile BT handshake never causes repeated vibrations.
  - `HomeScreen` `Connecting` state: add clear subtitle beneath `"Conectando à XMAX 300…"` (*"Aguardando a moto ligar · encerra sozinho em até X min se ficar parada"*).
- **Plain-language / zero-jargon copy audit (PT-BR & EN across all screens):**
  - Keep **"Cockpit"** as approved; replace technical terms (`WakeLock`, `TFT`, `TBT`, `Open-Meteo` / "100% gratuito, sem chave") with clear, rider-friendly explanations of what each option actually does on the bike (keep `Open-Meteo CC BY 4.0` strictly inside *About / Licenses*).
  - Rewrite the *"Aviso 1-toque ao ligar a moto"* description so any rider immediately understands the practical benefit (launching with 1 tap right when turning the key, without hunting for the app before putting on gloves).
- **Seamless Yamaha XMAX 300 OEM blend on TFT (`XmaxDashRenderer`):** switch TFT base/gutter background from `#090C10` to pure `#000000` so the canvas merges invisibly into Yamaha's stock `#000000` bottom `"Estrada"` (`svc=3`) bar, left ▲/▼ column, and left negative LCD (also trimming ~0.4–0.8 KB per JPEG frame); keep the useful top-left status + `%` phone battery strip (replacing `"BT"` with a clean Bluetooth icon or clearer label like `ATIVO`/`ONLINE`), refine card corner geometry, Yamaha-blue active left accent bar, and reduce badge clutter (`PRONTO` vs `▲ ABRIR`).
- **Phone App ↔ TFT cohesion (`HomeScreen` / `SettingsScreen` / `Theme`):** default new installs to Dark Obsidian theme (matching the bike cockpit out-of-the-box, keeping System/Light toggle in Settings), collapse the 5-step beginner guide once Pre-Ride Readiness is 100% OK for a cleaner flagship feel, and unify typography/pill accents across phone and TFT.

### SPEC-14 (Candidate) — *Hands-Free `Select` Shortcuts (Home / Work / Stop Route)*
- Wire Yamaha's already-unlocked *long-press Select* commands (`svc=53` Go Home, `svc=54` Go Work, `svc=49` Stop Route).
- Rider configures Home & Work addresses + preferred navigation app per destination (Waze vs. Google Maps) in Settings.
- `DashServer` (running as ADB shell UID) launches the navigation deep link directly onto the `VirtualDisplay` while the phone stays locked in the pocket.

### SPEC-15 (Candidate) — *Touring Co-Pilot: Remaining Distance/ETA, Sunset Alert & Break Reminder*
- **Google Maps Remaining km & ETA:** parse remaining distance & arrival time from Google Maps notifications (`XmaxNavParser`) — display cleanly in the Launcher Hero Card and compare ETA against **today's Sunset time** (already available free from Open-Meteo `daily=sunset` or offline solar math!).
- **Pre-Sunset Warning (`svc=3`):** Garmin zūmo XT2-style one-shot alert (`! Por do sol em 45min` / `! Chegada apos por do sol`) when riding into dusk or when Google Maps ETA exceeds sunset.
- **Break Planning / Fatigue Reminder (`svc=3`):** silent continuous-riding timer driven by `svc=65` (speed > 0); gentle one-shot reminder after configurable `90` or `120 min` of non-stop riding (`Pausa recomendada · 1h30`), auto-resetting after a ≥ 10 min stop.

### SPEC-16 (Candidate) — *Smart Fuel Range Assistant, Native Gas Stations & Favorites (Software-Only, $0)*
- Inspired by **Garmin zūmo XT2 Fuel Tracker** (manual fill-up reset, zero hardware):
  - Configurable XMAX 300 tank range (default `330 km`) + **1-tap "Tanque cheio / Filled up"** button on the phone Home screen.
  - Accumulates ridden distance locally via GPS / `svc=65` speed integration.
  - Compares **estimated remaining range** against **Google Maps remaining km to destination**: if `remainingRouteKm > estimatedRangeKm - 40 km`, warns on `svc=3` (`! Abastecer antes · ~110km rest.`).
  - Optional free **OpenStreetMap Overpass API** lookup when range is low (or 1-tap from phone Home) to show distance to the nearest highway gas station ahead (`Posto a 14km`).
- **Native Yamaha `Select` Submenu Integration (Pending NaviLite List Payload Research):**
  - **Nearby Gas Stations (*"Postos de combustível próximos"*):** feed real nearby Overpass API stations into Yamaha's native station list (`svc=8 GAS_POI_LIST_UPDATE` + `svc=55 contentType=4` + `svc=99 GAS_POI_LIST_DATA_UPDATE`) so selecting a station on the handlebar emits `svc=48 (APP_START_ROUTE_REQUEST)` and launches the route directly in Google Maps / Waze on the TFT.
  - **Favorites (*"Favoritos"*):** allow saving favorite rider destinations in phone Settings and feeding Yamaha's native favorites list (`svc=7 FAV_POI_LIST_UPDATE` + `svc=55 contentType=3` + `svc=98 FAV_POI_LIST_DATA_UPDATE` → `svc=48`) to launch routes hands-free from the handlebar.
  - *Prerequisite:* decode/verify the binary wire layouts of `svc=7/98` and `svc=8/99` (currently marked `unknown` in `docs/PROTOCOL.md`).

### SPEC-17 (Candidate) — *Post-Ride Touring Summary & Scenic Route Companion*
- **Local Post-Ride Summary Card (Phone Home only — zero TFT clutter):** on session end (manual or auto-stop), save a compact local summary of the last ride: active riding duration, estimated distance, max glovebox phone temperature (°C), and phone battery consumed (%).
- **Kurviger / GPX Waypoint Companion:** share a free Kurviger web scenic route link or GPX into XMAX Ride to open multi-stop waypoints cleanly in Google Maps for weekend touring.

---

## 5. Primary Sources Consulted
- Open-Meteo Documentation & Non-Commercial Terms: `https://open-meteo.com/en/docs` & `https://open-meteo.com/en/terms` (CC-BY 4.0, no API key, 10,000 req/day free tier).
- Garmin zūmo XT2 Official Product & Owner Manual Features (Adventurous Routing, Fuel Range Tracker with manual reset, Sunset/Sunrise alerts, Break Planning, Live Weather Radar via Tread).
- Chigee AIO-5 / Calimoto / Kurviger feature positioning for motorcycle touring.
- XMAX Ride protocol & field evidence: [PROTOCOL.md](../PROTOCOL.md), [XMAX_NOTES.md](XMAX_NOTES.md), [xmax-hmi-ux](../../.agents/skills/xmax-hmi-ux/SKILL.md).
