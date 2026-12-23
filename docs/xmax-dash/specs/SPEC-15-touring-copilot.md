# SPEC-15 — Touring Co-Pilot (Remaining Distance/ETA, Pre-Sunset Alert & Break Reminder)

## Objective
Add three **$0 / zero-cost** touring co-pilot features benchmarked against flagship motorcycle GPS hardware (Garmin zūmo XT2) to **XMAX Ride** (Yamaha XMAX 300 2026 — `480×234` NaviLite TFT):
1. **Google Maps Remaining Distance & ETA + Sunset Comparison:** extract remaining km and arrival time from Google Maps ongoing notifications (`XmaxNavParser`), display them cleanly in the Launcher Hero Card footer without cluttering the panel, and compare arrival time against today's local sunset (from Open-Meteo `daily=sunset` with a zero-network offline solar math fallback).
2. **Pre-Sunset Alert (`svc=3`):** fire a discreet, 1-shot Garmin zūmo XT2-style warning on Yamaha's native bottom bar (`! Por do sol em 45min` / `! Chegada apos por do sol`) when riding close to dusk or when the active Google Maps ETA passes today's sunset.
3. **Break Reminder / Fatigue Timer (`svc=3`):** run a silent continuous-riding timer driven strictly by real XMAX wheel speed (`svc=65 > 0`), configurable in Settings (`60 / 90 / 120 min / Off`), firing a single gentle bottom-bar reminder (`Pausa recomendada · 1h30`) and automatically resetting after a ≥ 10 min stop.

## Product / Rider Impact
1. **Cleaner trip progress at a glance on the Menu Hero Card:** When riding with an active Google Maps route and returning to the Menu, the Hero Card footer cleanly displays the remaining distance and predicted arrival time (e.g. `168 km · 16:40`). If your estimated arrival is **after sunset**, the footer subtly shifts to warm amber with a crisp setting-sun icon so you know immediately before dark catches you on the highway.
2. **No more "race against sunset" surprises:**
   - If you are riding in daylight and your Google Maps route predicts arriving after sunset, the bottom bar gently warns once (`! Chegada apos por do sol`).
   - When sunset is ≤ 45 minutes away, the bottom bar gives a single heads-up (`! Por do sol em 45min`) so you can adjust visor/lighting or plan your last stretch safely.
   - Works even in rural areas without cell service thanks to an automatic offline solar calculation fallback.
3. **Gentle fatigue reminder on long highway stretches:**
   - Silently counts real riding time using the XMAX's own speed sensor (stops at red lights or parked engine-idling do not count as riding).
   - After your chosen continuous stretch (default **1h30**, configurable to **1h / 1h30 / 2h / Desligado** in Settings), shows one calm reminder on the bottom bar (`Pausa recomendada · 1h30`) and resets automatically once you stop for 10+ minutes (whether the bike stays on or ignition is turned off at a fuel/coffee stop).
4. **What does NOT change:**
   - Zero duplication with the XMAX 300 left LCD (no clock, no speedometer, no ODO, no fuel gauge on the right TFT).
   - All existing handlebar controls (`▲`, `▼`, `▲▲`, `▼▼`, long-press `Select` `49`/`53`/`54`), CarPlay pocket-lock auto-promote, rain-ahead alerts, 1-tap BT prompt, and **SPEC-11 automatic loopback (`127.0.0.1:5555`) detection** remain 100% untouched.

## In Scope

### 1. Remaining Distance & ETA Extraction (`XmaxNavParser.kt` & `XmaxDashModel.kt`)
- **Extend `XmaxNavGuidance` (`XmaxDashModel.kt`)** with backward-compatible optional fields (all default `null`):
  - `val remainingDistanceText: String? = null` (e.g. `"168 km"`, `"14,2 km"`, `"800 m"`)
  - `val remainingDistanceKm: Double? = null` (numeric km for touring comparisons and future SPEC-16 fuel range)
  - `val arrivalTimeText: String? = null` (normalized 24h `"HH:mm"`, e.g. `"16:40"`, `"18:45"`)
  - `val arrivalMinutesOfDay: Int? = null` (`0..1439`, minutes since local midnight)
  - `val remainingDurationMinutes: Int? = null` (total minutes remaining, e.g. `135` from `"2 h 15 min"`, used to detect post-midnight arrival rollover cleanly)
- **Enhance `XmaxNavParser.parse(...)` (`XmaxNavParser.kt`)** to parse PT-BR & EN Google Maps ETA strings (e.g. `"2 h 15 min (168 km) · 16:40"`, `"25 min (14,2 km) · 17:35"`, `"1 hr 20 min (85 mi) · 6:40 PM"`, `"12 min · 15:10"`):
  - Extract remaining total distance (`km`, `m`, `mi` → converted cleanly to `remainingDistanceKm` while preserving readable `remainingDistanceText`).
  - Extract remaining duration (`X h Y min`, `X hr Y min`, `Y min`).
  - Extract predicted arrival time in both 24h (`16:40`) and 12h AM/PM (`6:40 PM` → `18:40`, `arrivalMinutesOfDay = 1120`).
  - Never confuse the next-turn distance (`distance`, e.g. `"350 m"`) with total trip remaining distance (`remainingDistanceText`, e.g. `"168 km"`).

### 2. Touring Co-Pilot Pure KMP Engine (`XmaxTouringCopilot.kt`)
Create a pure, 100% JVM-testable KMP module `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxTouringCopilot.kt`:
- **Sunset model & offline fallback (`XmaxSunsetInfo` & `computeOfflineSunsetMinutesOfDay`):**
  - `data class XmaxSunsetInfo(val minutesOfDay: Int, val timeText: String, val dayKey: Int, val isOfflineEstimate: Boolean = false)`
  - Pure KMP NOAA solar equation computing local civil sunset (`zenith = 90.833°`) from `(latitudeDeg, longitudeDeg, dayOfYear, utcOffsetMinutes)` accurate to `±2 min` worldwide (returning `null` for invalid coords or polar day/night).
  - Pure ISO-8601 local timestamp parser (`parseIsoLocalTimeMinutes("2026-12-22T18:47") -> 1127`) for Open-Meteo `daily.sunset[0]`.
  - Pure `isArrivalAfterSunset(nav: XmaxNavGuidance, sunset: XmaxSunsetInfo, nowMinutesOfDay: Int): Boolean`:
    - Handles both same-day (`arrivalMinutesOfDay > sunset.minutesOfDay`) and post-midnight rollover (e.g. `nowMinutesOfDay = 1020 (17:00)` + `remainingDurationMinutes = 480 (8 h)` → arrival `01:00` next day is properly after today's sunset).
- **Pre-Sunset Alert Policy (`XmaxSunsetAlertTracker`):**
  - Default lead window: **`45 min`** (`PRE_SUNSET_LEAD_MINUTES = 45`).
  - **Alert A — ETA after sunset:** fires **1-shot** when `sunsetAlertEnabled == true`, active Google Maps route has `isArrivalAfterSunset(...) == true`, and `nowMinutesOfDay < sunset.minutesOfDay` (currently riding in daylight). Re-arms only when navigation ends (`nav == null`) or on a new calendar day (`dayKey` changes) — never repeats on minor 1-minute ETA jitter.
  - **Alert B — Approaching sunset:** fires **1-shot per calendar day** when `sunsetAlertEnabled == true` and `(sunset.minutesOfDay - nowMinutesOfDay) in 1..45`, formatting exact minutes remaining (e.g. `! Por do sol em 45min` / `! Sunset in 45min`). Stays silent once past sunset.
- **Continuous-Riding Break Reminder (`XmaxBreakReminderTracker`):**
  - Valid intervals: **`60`, `90` (default), `120`, `0` (Off)** (`VALID_BREAK_INTERVAL_OPTIONS_MINUTES = listOf(60, 90, 120, 0)`).
  - Driven strictly by real `svc=65` speed readings (`speed.value > 0` = moving; `speed.value == 0` = stationary):
    - Accumulates only moving deltas, clamping each sample gap to `MAX_SPEED_SAMPLE_GAP_MS = 10_000L` so disconnects or clock jumps never inflate riding time.
    - Tracks `lastMovingAtMs`: whenever the rider has been stationary or disconnected for **≥ 10 min** (`BREAK_RESET_STOP_MS = 10L * 60L * 1000L`), automatically resets accumulated riding time to `0` and re-arms the reminder.
    - Fires **1-shot** when `intervalMinutes > 0` and `accumulatedRidingMs >= intervalMinutes * 60_000L`, formatting concise human durations (`1h`, `1h30`, `2h`) into `Pausa recomendada · 1h30` / `Break recommended · 1h30`.
- **Formatters (ASCII/Latin-1 safe for `svc=3` ≤ 64 UTF-8 B & Hero footer):**
  - `formatBreakDurationShort(minutes: Int): String` (`60 -> "1h"`, `90 -> "1h30"`, `120 -> "2h"`).
  - `formatXmaxSunsetBarText(...)` (`"! Por do sol em 45min"`, `"! Chegada apos por do sol"`, EN equivalents).
  - `formatXmaxBreakBarText(...)` (`"Pausa recomendada · 1h30"`, `"Break recommended · 1h30"`).
  - `formatHeroTripSummary(nav: XmaxNavGuidance, fallback: String): String` (`"168 km · 16:40"`, `"16:40"`, or raw `nav.eta` / fallback).

### 3. Open-Meteo `daily=sunset` Integration & Offline Sunset Fallback (`XmaxWeatherModel.kt`, `XmaxWeatherMonitor.kt`, `CaptureService.kt`)
- **Open-Meteo URL & Snapshot (`XmaxWeatherModel.kt` + `XmaxWeatherMonitor.kt`):**
  - Append `&daily=sunset&forecast_days=1` to `buildOpenMeteoUrl(...)` (same single $0 HTTP GET, zero extra requests).
  - Add optional `sunsetMinutesOfDay: Int? = null` and `sunsetTimeText: String? = null` to `XmaxWeatherSnapshot`, parsed from `daily.sunset[0]`.
  - Keep `hasMeaningfulWeatherDisplayChange(...)` focused on actionable rain state so dry weather / sunset updates never break static-frame deduplication.
- **Offline Fallback & Independent Sunset Refresh (`XmaxWeatherMonitor.kt` + `CaptureService.kt`):**
  - In `XmaxWeatherMonitor` (or lightweight helper called at session start & hourly in `CaptureService`):
    - Whenever Open-Meteo returns `daily.sunset[0]`, publish `XmaxSunsetInfo(..., isOfflineEstimate = false)`.
    - Whenever Open-Meteo is offline, fails, or `weatherAlertsEnabled == false` while `sunsetAlertsEnabled == true`, fall back to `computeOfflineSunsetMinutesOfDay(...)` using last-known device location + local calendar day + `TimeZone.getDefault().getOffset(nowMs)` so sunset alerts work reliably even with zero mobile signal.
  - Run a lightweight periodic tick (`60 s`) in `CaptureService` while streaming so pre-sunset proximity is evaluated smoothly without waiting for a GPS/weather refresh.

### 4. Controller & TFT Hero Card Integration (`XmaxDashController.kt`, `XmaxDashRenderer.kt`, `XmaxDashModel.kt`)
- **State (`XmaxDashState`):**
  - Add `val sunset: XmaxSunsetInfo? = null` and `val etaAfterSunset: Boolean = false` (defaulting to `null` / `false`).
- **Controller (`XmaxDashController.kt`):**
  - Accept injectable providers (with production defaults) for `localClockMinutesProvider: () -> Pair<Int, Int>` (`dayKey to minutesOfDay`), `sunsetAlertsEnabledProvider: () -> Boolean`, and `breakReminderMinutesProvider: () -> Int` — keeping every touring rule 100% deterministic in JVM unit tests.
  - Expose:
    - `updateSunset(sunset: XmaxSunsetInfo?)`: stores today's sunset, recomputes `etaAfterSunset` (bumping `version` only if `etaAfterSunset` visually changed!), and evaluates sunset alerts.
    - `evaluateTouringAlerts()`: called on `updateNavigation(...)`, `updateSunset(...)`, and `CaptureService`'s `60 s` check to fire 1-shot `5.0 s` `svc=3` pre-sunset / ETA-after-sunset flashes (`ROAD_BAR_TOURING_ALERT_DURATION_MS = 5000L`).
  - Hook `XmaxBreakReminderTracker` directly inside `onVehicleSpeedFrame(payload)`: feeds every `svc=65` reading silently and fires the 1-shot `5.0 s` `svc=3` break reminder when the continuous riding threshold is reached (never duplicating speed on the TFT).
  - Add simulator helper methods (`simulatePreSunsetAlert()`, `simulateBreakReminder()`) for `XmaxPreviewScreen`.
- **TFT Renderer (`XmaxDashRenderer.kt`):**
  - Update `drawNavTbtHero(...)` footer **only** (same exact `rect.bottom - 28f..rect.bottom` slot, zero extra rows or clutter):
    - Display `formatHeroTripSummary(nav, strings.tftNavigatingPocket)` (e.g. `168 km · 16:40`).
    - When `state.etaAfterSunset` is `true`, tint the footer text warm amber (`#FCD34D`) and draw a crisp `12×10` vector setting-sun horizon icon directly to its left; when arriving in daylight, keep crisp green (`#4ADE80`).
  - Zero changes to `drawFocusedAppHero`, `drawLeftStatusStrip`, safe gutters (`50 px` left / `46 px` bottom), or JPEG quality (`80`).

### 5. Settings Persistence, UI & Simulator (`SettingsStore.kt`, `AndroidSettingsStore.kt`, `App.kt`, `SettingsScreen.kt`, `XmaxPreviewScreen.kt`)
- **Preferences (`SettingsStore.kt` + `AndroidSettingsStore.kt`):**
  - `sunsetAlertsEnabled(): Boolean = true` / `setSunsetAlertsEnabled(Boolean)`
  - `breakReminderMinutes(): Int = 90` / `setBreakReminderMinutes(Int)` (sanitized to `60 / 90 / 120 / 0`)
- **Settings UI (`SettingsScreen.kt` + `App.kt`):**
  - Inside **Viagem e autonomia / Touring & autonomy**:
    - Toggle row: **Alerta de pôr do sol** / **Sunset alert** with plain-language subtitle (explaining the 45-min and post-sunset arrival warning on the bottom bar; mentions offline fallback cleanly without technical jargon).
    - Segmented selector: **Lembrete de pausa** / **Break reminder** (`1h` | `1h30` | `2h` | `Deslig.` / `Off`) with plain-language subtitle (explaining it counts continuous riding and resets automatically after a 10-min stop).
- **Simulator (`XmaxPreviewScreen.kt`):**
  - Enhance the TBT chip (`350 m →`) to include realistic remaining km & ETA (e.g. `2 h 15 min (168 km) · 18:55`) and add a compact **Touring Co-Pilot** row with chips to preview:
    - **ETA pós pôr do sol / After sunset** (toggles `sunset = 18:10`, turning Hero Card footer amber with setting-sun icon + firing `svc=3` alert)
    - **Pôr do sol 45m / Sunset 45m** (fires `svc=3` `! Por do sol em 45min`)
    - **Pausa 1h30 / Break 1h30** (fires `svc=3` `Pausa recomendada · 1h30`)

### 6. Mandatory PT-BR & EN Localization (`AppStrings.kt` + `AppStringsTest.kt`)
- Add every new Settings, `svc=3` alert (ASCII/Latin-1 safe, zero surrogate-pair emojis), and Simulator string to `interface Strings`, `StringsPtBr`, and `StringsEn`.
- Zero developer jargon in any rider-facing string; extend `AppStringsTest.kt` to guard all new strings.

### 7. Approved 2-Point SPEC-14 Field Hotfix (Reliability)
1. **`CaptureService.onDestroy()` teardown deadlock guard (`CaptureService.kt`):**
   - Immediately reset `_xmaxController.value = null`, `_channelBusyHint.value = false`, `_state.value = MirrorState.Idle`, and `_mode.value = CastMode.NONE` on teardown (so a blocked `DashHelper.ensureRunning(...)` call can never freeze the app on `"Conectado"`, block `"Parar Cockpit"`, or suppress `XmaxBluetoothPromptReceiver` 1-tap notifications).
   - Bound `scope.coroutineContext[Job]?.join()` inside `"pillion-session-cleanup"` with `withTimeoutOrNull(3_000L)` (without touching `DashHelper.kt`, `PillionAdb.kt`, or SPEC-11 loopback detection).
2. **Resilient Address Autocomplete (`XmaxAddressLookup.kt`):**
   - Log non-2xx HTTP status codes from Photon (`photon.komoot.io`), increase HTTP connect/read timeouts slightly (`5 s`), and fall back automatically to Android's built-in `Geocoder.getFromLocationName(...)` (biased to a local bounding box near last-known GPS when available) whenever Photon returns empty, errors, or times out — preserving exact `lat,lon` coordinates for Home/Work routing.

## Out of Scope
- **SPEC-11 automatic loopback (`127.0.0.1:5555`) detection** (`DashHelper.kt`, `AdbPairingCoordinator.kt`, `PillionAdb.kt`, `AndroidDashSetup.kt`, `MainActivity.refreshDashRuntimeReady()`).
- Fuel Range Assistant, Overpass gas stations, and native Yamaha POI lists (**SPEC-16**).
- Post-ride summary card & Kurviger/GPX waypoints (**SPEC-17**).
- Bluetooth RFCOMM framing, `MirrorEngine.kt`, `Handshake.kt`, `DashControlResponder.kt`, `DashServer.kt`, `BrandMark.kt`, `iosApp/`, or `androidApp/.../sdl/`.

## Exact Files to Touch
- **New:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxTouringCopilot.kt`
- **New:** `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxTouringCopilotTest.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxNavParser.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxWeatherModel.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/SettingsStore.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/ui/SettingsScreen.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/AndroidSettingsStore.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/XmaxWeatherMonitor.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt`
- **Edit:** `composeApp/src/commonTest/kotlin/app/pillion/XmaxNavParserTest.kt`
- **Edit:** `composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt`
- **Edit:** `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxWeatherAndAutoStopTest.kt`
- **Edit:** `composeApp/src/commonTest/kotlin/app/pillion/AppStringsTest.kt`
- **Edit (post-implementation):** `docs/xmax-dash/ARCHITECTURE.md`

## HMI Review Gate (`xmax-hmi-ux`)
1. **Zero duplicated left-LCD gauges:** No clock, speedometer, ODO, or fuel gauge on the right TFT; `svc=65` speed remains 100% silent inside the Break Reminder tracker.
2. **Safe zones untouched:** Hero Card remains `x = 52..236`, `y = 36..186` (clear of `50 px` left ▲/▼ gutter and `46 px` bottom `svc=3` bar).
3. **Glanceable (< 0.5 s) & uncluttered:** Remaining km + ETA occupies the existing single-line Hero footer (`168 km · 16:40`); amber tint + crisp vector setting-sun icon appears only when ETA exceeds sunset.
4. **Non-intrusive, 1-shot alerts:** Sunset and Break reminders appear once on Yamaha's native `svc=3` bottom bar (`5 s`, ASCII-safe, ≤ 64 UTF-8 B) without hijacking the live map.
5. **JPEG budget preserved:** Rendered `480×234` JPEG remains sharp and `≤ 14 KB` (verified in `XmaxPreviewScreen`).

## Observable Acceptance Criteria
1. **Google Maps remaining km & ETA parsing (`XmaxNavParserTest`):**
   - PT-BR (`"2 h 15 min (168 km) · 16:40"`, `"25 min (14,2 km) · 17:35"`, `"8 min (850 m) · 15:08"`) and EN (`"1 hr 20 min (85 mi) · 6:40 PM"`, `"12 min · 15:10"`) notifications accurately populate `remainingDistanceText`, `remainingDistanceKm`, `arrivalTimeText`, `arrivalMinutesOfDay`, and `remainingDurationMinutes` without corrupting next-turn `distance` or `roadName`.
2. **Sunset calculation & Open-Meteo parsing (`XmaxTouringCopilotTest` & `XmaxWeatherAndAutoStopTest`):**
   - `buildOpenMeteoUrl` includes `daily=sunset&forecast_days=1`; `parseIsoLocalTimeMinutes("2026-12-22T18:47")` returns `1127` (`"18:47"`).
   - Offline NOAA fallback `computeOfflineSunsetMinutesOfDay` computes accurate local civil sunset within `±5 min` for representative Brazil (e.g. São Paulo `-23.55, -46.63`, Manaus `-3.12, -60.02`) and northern hemisphere coordinates, returning `null` for invalid inputs.
   - `isArrivalAfterSunset` accurately flags both same-day post-sunset arrivals and post-midnight rollover arrivals.
3. **Pre-Sunset & ETA-after-sunset `svc=3` alerts (`XmaxDashControllerTest` & `XmaxTouringCopilotTest`):**
   - Riding in daylight with an active route whose ETA passes sunset sets `state.etaAfterSunset = true` and fires 1-shot `! Chegada apos por do sol` / `! Arrival after sunset` on `svc=3` (does not re-fire on minor ETA jitter during the same route; re-arms when route ends and a new route starts).
   - Entering the `≤ 45 min` pre-sunset window fires 1-shot `! Por do sol em <N>min` / `! Sunset in <N>min` once per calendar day; stays silent after sunset or when the Settings toggle is OFF.
4. **Break Reminder (`XmaxTouringCopilotTest` & `XmaxDashControllerTest`):**
   - Accumulates only when `svc=65 > 0` (clamping sample gaps to `10 s`); stays at `0` while parked (`svc=65 == 0`).
   - Short stops (`< 10 min`) pause accumulation without resetting; stops or disconnects `≥ 10 min` reset accumulated riding time and re-arm the reminder.
   - Reaching the configured threshold (`60 / 90 / 120 min`) fires 1-shot `Pausa recomendada · 1h` / `1h30` / `2h` (EN: `Break recommended · ...`) on `svc=3`; `0` (`Off`) never fires.
5. **Localization & SPEC-11 integrity (`AppStringsTest`):**
   - Every new string exists in both `StringsPtBr` and `StringsEn` with zero banned jargon and zero surrogate-pair emojis in `roadBar*` strings.
   - Zero edits to `DashHelper.kt`, `AdbPairingCoordinator.kt`, `PillionAdb.kt`, `AndroidDashSetup.kt`, or `MainActivity.refreshDashRuntimeReady()`.

## Verification Steps
1. Run `./gradlew :composeApp:testAndroidHostTest` — all unit tests pass (including `XmaxTouringCopilotTest`, `XmaxNavParserTest`, `XmaxDashControllerTest`, `XmaxWeatherAndAutoStopTest`, and `AppStringsTest`).
2. Run `./gradlew :androidApp:assembleDebug` — Android debug APK compiles cleanly.
3. Local phone verification via **XMAX Simulator**: test the TBT Hero Card remaining km + ETA display, amber post-sunset footer + setting-sun vector icon, `svc=3` pre-sunset and break-reminder flashes, Settings toggles (`60/90/120m/Off` and Sunset Alert), PT-BR & EN copy, and `≤ 14 KB` JPEG budget.
4. Bike field verification on Yamaha XMAX 300: trace a real Google Maps route approaching dusk, verify Hero Card `km · HH:mm` & sunset warning, and confirm silent `svc=65` break timer behavior; record results in `docs/xmax-dash/XMAX_NOTES.md`.
