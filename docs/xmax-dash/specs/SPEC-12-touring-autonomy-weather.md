# SPEC-12 — Touring Battery Autonomy, Smart Auto-Stop & Rain-Ahead Weather Radar

## Objective
Make **XMAX Ride** safe to "start and forget" during real commuting and highway touring while giving the rider **proactive rain-ahead awareness** (something neither Google Maps nor Waze provides on the motorcycle), with **strictly $0 recurring cost** and **zero clutter** on the Yamaha XMAX 300 `480×234` TFT.

## Product / Rider Impact
1. **No more dead phone battery after parking (Smart Auto-Stop + Backoff):** Today, turning off the XMAX ignition leaves `CaptureService` holding a 12-hour `WakeLock` and retrying Bluetooth every `1.5 s` until manually stopped. With SPEC-12:
   - Quick stops (0–3 min: fuel, key bounce, traffic light restart) still reconnect at full speed (`1.5 s`).
   - Longer stops step down to gentle `5 s` (3–10 min) and `10 s` (> 10 min) polling.
   - After **15 minutes** without reconnecting to the XMAX (configurable in Settings: `10 min`, `15 min`, `20 min`, or `Off`), the Cockpit stops itself automatically and posts a clean notification explaining why.
2. **1-Tap Prompt When Turning On the Bike (`BT ACL_CONNECTED`):** When the phone connects over Bluetooth to the bonded Yamaha XMAX 300 (`YCCU*` / `*CCU*`) while the Cockpit is idle, XMAX Ride shows a subtle, optional 1-tap notification (*"XMAX 300 conectada — Iniciar Cockpit"*) so the rider can launch faster before putting on gloves.
3. **Proactive Rain-Ahead Radar on `svc=3` + Launcher Weather Pill ($0 Open-Meteo):**
   - Queries **Open-Meteo** (`https://api.open-meteo.com/v1/forecast`, 100% free for personal non-commercial use, no API key, CC-BY 4.0) every ~12 minutes using the phone's location + a **15 km projected point ahead** along the current travel heading (when moving ≥ `30 km/h`).
   - **Dry weather = zero distraction:** the native Yamaha bottom bar (`svc=3`) remains 100% clean (Google Maps street name / Spotify track).
   - **Rain ahead = early warning to gear up:** if rain is detected locally or 15 km ahead (`probability >= 50%` or `precipitation >= 0.3 mm/h` within the next 60 min), flashes a crisp one-shot `5 s` ASCII-safe warning on `svc=3` (e.g. `! Chuva 15km · 75%` / `! Rain 15km · 75%`) with a `20 min` cooldown so it never nags.
   - **Launcher Hero Card:** shows a subtle ambient weather badge (`24°C · Limpo` or amber `! 21°C · Chuva 75%`) only when the Hero Card is in its idle app-summary state (never replacing TBT, Now Playing, or confirmation takeovers, and never duplicating the left LCD).

## Zero-Cost & Compliance Verification
- **API cost:** **$0** — Open-Meteo free non-commercial tier requires no API key, no account, and allows up to 10,000 requests/day (a 4-hour tour makes ~20 calls).
- **Attribution:** Add Open-Meteo (`CC BY 4.0`) attribution inside `SettingsScreen.kt` → *About / Licenses*.
- **Zero new Gradle dependencies:** Uses Android's built-in `HttpURLConnection` + `org.json.JSONObject` + `LocationManager` (manifest already declares `INTERNET`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `POST_NOTIFICATIONS`, `BLUETOOTH_CONNECT`).

## In Scope
1. **Stepped Reconnect Backoff & Auto-Stop Idle Watchdog:**
   - Extend `MirrorEngine` with an injectable `reconnectDelayMs: (disconnectedMs: Long) -> Long` policy (defaulting to constant `1500 ms` so existing modes/tests keep identical behavior; `CastMode.XMAX_DASH` uses `0..3 min -> 1500 ms`, `3..10 min -> 5000 ms`, `> 10 min -> 10_000 ms`).
   - Pure KMP `XmaxAutoStopPolicy` helper (unit-tested with fake clock) computing backoff steps and whether the disconnected window exceeded the user's configured timeout (`10 / 15 / 20 min / Off`, default `15 min`).
   - `CaptureService` tracks disconnected duration while in `CastMode.XMAX_DASH` (resetting whenever `MirrorState.Streaming` is active), stops cleanly when timeout expires, and posts a localized auto-stop notification.
   - Persist `autoStopMinutes` (`0`, `10`, `15`, `20`; default `15`) and `btPromptEnabled` (default `true`) and `weatherAlertsEnabled` (default `true`) in `SettingsStore` / `AndroidSettingsStore`, exposed cleanly in `SettingsScreen.kt`.
2. **1-Tap Yamaha Bluetooth Connect Prompt (`ACL_CONNECTED`):**
   - Add `XmaxBluetoothPromptReceiver` registered in `AndroidManifest.xml` for `BluetoothDevice.ACTION_ACL_CONNECTED`.
   - Fires **only** when: `btPromptEnabled == true`, `CaptureService.mode == CastMode.NONE`, `BLUETOOTH_CONNECT` & `POST_NOTIFICATIONS` are granted, and the connected device matches the Yamaha CCU pattern (`YCCU*` / `*CCU*`).
   - Posts a cancellable low-noise notification whose tap opens `MainActivity` with an extra (`EXTRA_AUTO_START_COCKPIT = true`) that starts the XMAX Cockpit (or brings the app to Home if permissions are missing), auto-dismissing when `CaptureService` starts.
3. **Rain-Ahead Weather Radar (`Open-Meteo`):**
   - Pure KMP domain model & logic in `composeApp/.../core/xmax/XmaxWeatherModel.kt`:
     - `XmaxWeatherSnapshot` (current temp °C, WMO weather code bucket, local rain prob/mm, ahead 15 km rain prob/mm, `aheadDistanceKm`, `fetchedAtMs`).
     - Pure geodetic `projectPointAhead(lat, lon, bearingDeg, distanceKm)` (spherical destination formula, unit-tested).
     - Pure `evaluateRainAlert(...)` & `formatXmaxRainBarText(...)` (ASCII-safe for Yamaha `svc=3`, ≤ 64 UTF-8 bytes, PT-BR & EN).
     - Pure `parseOpenMeteoJson(...)` or testable parser helper.
   - `XmaxDashController`:
     - Stores `weather: XmaxWeatherSnapshot?` in `XmaxDashState` (version bumped only on meaningful display change to preserve `1500 ms` static-frame deduplication!).
     - `updateWeather(snapshot)` evaluates one-shot rain alert with `20 min` cooldown (and immediate re-arm if rain clears and later returns), flashing `svc=3` for `5 s` without interrupting `LIVE_MAP`.
   - `androidApp/.../XmaxWeatherMonitor.kt`:
     - Lightweight coroutine monitor owned by `CaptureService` in `CastMode.XMAX_DASH` (only runs when `weatherAlertsEnabled == true`).
     - Reads device location safely via `LocationManager` (requires runtime `ACCESS_COARSE_LOCATION` or `ACCESS_FINE_LOCATION`; degrades silently if denied or offline — never crashes, never blocks BT).
     - Tracks GPS bearing & speed (also accepting `svc=65` speed hints); when moving `>= 30 km/h` with valid bearing, queries **2 points in a single Open-Meteo GET** (`latitude=curLat,aheadLat&longitude=curLon,aheadLon`); when stationary/slow, queries current location only.
     - Refresh throttle: every `12 min` (or `>= 5 min` AND `>= 5 km` moved).
   - `XmaxDashRenderer.kt`:
     - Renders a compact weather pill at the bottom of the idle `drawFocusedAppHero(...)` card (inside `x = 52..236`, `y <= 186`), showing e.g. `24°C · Limpo` or amber `! 21°C · Chuva 75%`.
     - Zero change to TBT Hero, Now Playing Hero, Feedback Takeover, or Live Map; keeps JPEG budget `≤ 5–6 KB`.
   - `XmaxPreviewScreen.kt`:
     - Optional simulator toggle to preview dry vs. rain-ahead weather on the WYSIWYG `480×234` canvas and verify JPEG size + `svc=3` text before riding.
4. **Full PT-BR & EN Localization (`AppStrings.kt`):**
   - Every new string (Settings toggles/labels, Auto-Stop notification, BT 1-tap prompt, `svc=3` rain alert, TFT weather conditions, Open-Meteo CC-BY 4.0 license credit) added to `Strings`, `StringsPtBr`, and `StringsEn`.

## Out of Scope
- `Select` shortcuts (`svc=53` Home / `svc=54` Work) — tracked for **SPEC-13**.
- Google Maps remaining km / ETA, Sunset alert, Break reminder — tracked for **SPEC-14**.
- Fuel range tracker & Overpass gas stations — tracked for **SPEC-15**.
- Any change to `DashServer.kt`, `iosApp/`, `androidApp/.../sdl/`, or NaviLite wire framing.

## Exact Files to Touch
- **New files:**
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxWeatherModel.kt`
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxAutoStopPolicy.kt`
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxWeatherMonitor.kt`
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxBluetoothPromptReceiver.kt`
  - `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxWeatherAndAutoStopTest.kt`
- **Modified files:**
  - `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` (PT-BR & EN strings)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/SettingsStore.kt`
  - `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt` (injectable reconnect backoff provider)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt` (`weather` field on `XmaxDashState`)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` (`updateWeather` + `svc=3` one-shot rain alert with cooldown)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/SettingsScreen.kt` (Auto-Stop selector, BT prompt toggle, Weather radar toggle, Open-Meteo CC-BY 4.0 credit)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt` (wire new settings + preview weather toggle)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt` (dry/rain weather simulator toggle)
  - `androidApp/src/main/AndroidManifest.xml` (register `XmaxBluetoothPromptReceiver`)
  - `androidApp/src/main/kotlin/app/pillion/android/AndroidSettingsStore.kt`
  - `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` (auto-stop watchdog, backoff policy, `XmaxWeatherMonitor` lifecycle, dismiss BT prompt notification on start)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt` (compact idle Hero weather pill inside safe zones)
  - `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` (handle `EXTRA_AUTO_START_COCKPIT` + optional runtime location permission request when enabling weather radar)
  - `docs/xmax-dash/ARCHITECTURE.md` (sync new classes/seams after implementation)

## HMI Review Gate (`xmax-hmi-ux`)
1. Zero left-LCD gauge duplication (no speed, clock, ODO, or fuel).
2. Weather pill lives strictly inside `x = 52..236`, `y <= 186` (clear of `50 px` left arrows and `46 px` bottom `svc=3` bar).
3. Vertical ▲/▼ navigation unchanged.
4. Rain alert on `svc=3` is ASCII-safe, `≤ 64 B`, unmistakable (`! Chuva 15km · 75%`), and silent in dry weather.
5. Encoded `480×234` Launcher JPEG stays within the `≤ 5–6 KB` target (verified in `XmaxPreviewScreen`).

## Observable Acceptance Criteria
1. **Backoff & Auto-Stop:** Unit tests verify `0..3 min -> 1500 ms`, `3..10 min -> 5000 ms`, `> 10 min -> 10_000 ms`, auto-stop fires at configured timeout (`10/15/20 min`) and never fires when set to `Off` (`0`), and reconnecting resets the idle clock cleanly.
2. **BT 1-Tap Prompt:** Connecting `YCCU_*` while Cockpit is idle posts a localized 1-tap notification; connecting unrelated BT devices (e.g. helmet intercom, Garmin watch) or connecting while Cockpit is already active posts nothing.
3. **Rain-Ahead Weather Radar:**
   - Geodetic projection test verifies 15 km ahead calculation accuracy along cardinal & diagonal bearings.
   - Dry weather updates `XmaxDashState.weather` for the Launcher pill **without** interrupting `svc=3`.
   - Rain detected (`>= 50%` or `>= 0.3 mm/h`) flashes `svc=3` for `5 s` once, respects `20 min` cooldown, and falls back gracefully with zero exceptions when offline or without location permission.
   - Both PT-BR and EN strings exist for all new UI/TFT/notification copy.
4. **Tests & Build:** `./gradlew :composeApp:testAndroidHostTest :androidApp:assembleDebug` passes cleanly.

## Verification Steps
1. Run `./gradlew :composeApp:testAndroidHostTest` (covering `XmaxWeatherAndAutoStopTest`, `XmaxDashControllerTest`, `MirrorEngineTest`, and `AppStringsTest`).
2. Run `./gradlew :androidApp:assembleDebug` to verify Android compilation & manifest merge.
3. Visually inspect the Launcher with Dry & Rain simulated weather in `XmaxPreviewScreen` (confirm safe zones and JPEG byte badge).
4. **Bike field validation (after user installs APK):**
   - Turn on XMAX ignition → verify 1-tap BT prompt notification appears and launches Cockpit.
   - Ride with Maps/Waze → confirm dry weather does not pollute `svc=3` and Launcher displays current temp/condition cleanly.
   - Turn off XMAX ignition and leave Cockpit running → confirm logs show stepped backoff and clean Auto-Stop at 15 min (or temporarily set to 10 min for a faster test) with auto-stop notification.
