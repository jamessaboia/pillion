# SPEC-16 — Smart Fuel Range Assistant & Nearby Gas Station Lookup ($0)

## 1. Objective
Add a **Garmin zūmo XT2–style, software-only, $0 Fuel Range Assistant** and **free OpenStreetMap Overpass nearby gas station lookup** to **XMAX Ride** (Yamaha XMAX 300 2026) — zero extra hardware, zero paid APIs, zero duplication with the bike's left LCD, and zero impact on SPEC-11 (`127.0.0.1:5555`) loopback detection.

## 2. In-Scope
1. **Pure KMP Fuel Range Assistant (`composeApp/.../core/xmax/XmaxFuelAssistant.kt`):**
   - Configurable XMAX 300 full-tank range (`280`, `300`, `330` [default], `360 km`) + enable/disable toggle (`fuelAssistantEnabled`, default `true`).
   - Explicit 1-tap **"Full tank" (`Tanque cheio`)** calibration reset (`fuelLastResetAtMs > 0L` arms alerts so fresh installs never emit false low-fuel warnings).
   - Local ridden-distance accumulation:
     - **Primary:** integrates `svc=65 (MCU_VEHICLE_SPEED_UPDATE)` wheel speed (~0.95 Hz, works in tunnels/garages, zero extra battery), capping sample gaps at `10 s` (`MAX_SPEED_SAMPLE_GAP_MS`) and converting `MPH → km/h` if needed.
     - **Secondary fallback:** passive GPS delta (`0.05..5.0 km`, implied speed `≤ 220 km/h`) used *only* when `svc=65` has been absent for `> 15 s` during an active session (zero double-counting).
   - Persists `fuelRiddenMeters` and `fuelLastResetAtMs` in `SettingsStore` (`SharedPreferences`), throttling writes to every `≥ 250 m` delta (plus immediate flush on reset or session teardown).
   - Discreet 1-shot `5 s` alerts on Yamaha's native bottom bar (`CUR_ROAD_NAME_UPDATE svc=3`, ASCII-safe, `≤ 64 B`):
     - **Priority 1 — Route exceeds estimated range:** active Google Maps `remainingDistanceKm > 0` and `estimatedRemainingKm <= remainingDistanceKm + 40 km` → 1-shot per route (re-arms when route clears or tank resets):
       - PT-BR: `! Abastecer antes · ~110km rest.` (or `! Abastecer (~110km) · Posto 4km` when Overpass returns a station within `25 km`)
       - EN: `! Refuel ahead · ~110km left` (or `! Refuel (~110km) · Gas 4km`)
     - **Priority 2 — Low estimated tank range:** while moving (`svc=65 > 0`), triggers once at `≤ 60 km` and once more at critical `≤ 30 km` (re-arms on "Full tank"):
       - PT-BR: `! Autonomia baixa · ~55km` / `! Autonomia ~55km · Posto 4km`
       - EN: `! Low range · ~55km` / `! Low range ~55km · Gas 4km`
2. **Free Nearby Gas Station Lookup via OpenStreetMap Overpass API ($0, No API Key):**
   - Pure KMP query builder & response parser (`composeApp/.../core/xmax/XmaxGasStationLookup.kt`): builds lightweight `amenity=fuel` (`node` + `way`, `out center tags 20`) query, parses JSON elements safely, filters invalid coords, computes Haversine distances, and sorts nearest-first (deduplicating unnamed/duplicate entries cleanly).
   - Android HTTP client (`androidApp/.../android/XmaxOverpassClient.kt`): queries `https://overpass-api.de/api/interpreter` with automatic fallback mirror (`https://overpass.kumi.systems/api/interpreter`), strict `8 s` timeouts, `60 s / 500 m` cache for manual taps, and `10 min / 3 km` cooldown for automatic low-fuel alert enrichment (zero continuous background polling).
   - Expand radius automatically from `5 km` → `20 km` only if `5 km` returns zero stations (covers highways/rural touring).
3. **Phone Home Fuel Card & 1-Tap Actions (`HomeScreen.kt`, `App.kt`, `MainActivity.kt`):**
   - Compact **Fuel Range Card** on Home (shown when `fuelAssistantEnabled == true`):
     - Shows remaining estimated km (`~285 km restantes` / `~285 km left`), progress bar (Blue healthy / Amber `≤ 60 km` / Red `≤ 30 km`), ridden km since fill-up, and 1-tap **"Tanque cheio" / "Full tank"** button.
     - Before first fill-up reset, displays a calm 1-line onboarding prompt (*"Toque em Tanque cheio ao abastecer para acompanhar sua autonomia"*).
     - Includes 1-tap **"Posto próximo" / "Nearby gas"** button fetching the closest station on demand, showing station name + distance (`Posto Atem · 1,8 km`) and a 1-tap **"Ir no mapa" / "Open route"** action launching Google Maps or Waze (respecting the rider's `shortcutNavApp` preference!).
4. **Settings & Attribution (`SettingsScreen.kt`, `AppStrings.kt`):**
   - Under **Viagem & Autonomia / Touring & Autonomy**:
     - Toggle: **Assistente de combustível / Fuel range assistant** (plain-language subtitle, zero jargon).
     - Segmented selector: **Alcance do tanque / Tank range** (`280`, `300`, `330`, `360 km`).
   - Add **OpenStreetMap (ODbL)** attribution strictly inside *Sobre → Licenças* (`LicensesDialog`), keeping zero technical jargon (`Overpass`, `API`, `svc=65`, `svc=3`) out of rider-facing screens.
   - 100% PT-BR and EN translations in `AppStrings.kt` (`Strings`, `StringsPtBr`, `StringsEn`).
5. **Google Maps Android 16 Remaining Distance Parsing Improvement (`XmaxNavParser.kt`, `XmaxMediaNotificationListener.kt`):**
   - When Google Maps populates `subText = "Chegada: 21:36"` without remaining km, also inspect `remoteTexts` / `infoText` / `bigText` so `remainingDistanceKm` is reliably extracted for route-vs-fuel comparisons without confusing next-turn distance (`350 m`) with total remaining trip distance (`168 km`).
6. **TFT Simulator Controls (`XmaxPreviewScreen.kt`):**
   - Add simulator preview buttons for low-range alert (`svc=3`), route-exceeds-range alert (`svc=3`), and alert with nearby station distance (`Posto 4km`).

## 3. Out-of-Scope (Explicitly Deferred)
- **Native Yamaha `Select` Submenu Lists (`svc=7/98` Favorites & `svc=8/99` Nearby Gas Stations → `svc=48`):** Deferred to **SPEC-16B / SPEC-17** pending Bluetooth HCI snoop capture on the XMAX 300 (see Section 4 below).
- **Google Maps `Select → Ir para Casa` locked-screen (`keepPanel=false`) route-start fix:** Tracked separately in `docs/xmax-dash/XMAX_NOTES.md` for a dedicated USB diagnostic & hotfix so SPEC-16 stays strictly scoped.
- **No persistent fuel gauge or odometer on the `480×234` right TFT (`XmaxDashRenderer.kt`):** The XMAX 300 left LCD permanently displays Fuel + ODO/Trip; the right TFT only surfaces actionable `svc=3` range/route alerts.
- **Zero changes to SPEC-11 ADB / loopback `127.0.0.1:5555` detection, `DashServer`, `MirrorEngine`, `RfcommByteChannel`, `iosApp/`, or `sdl/`.**

## 4. Technical Assessment — Yamaha Native `Select` Lists (`svc=7/98`, `svc=8/99`, `svc=48`, `svc=55`)
Based on `docs/PROTOCOL.md` and real XMAX 300 field evidence (`docs/xmax-dash/XMAX_NOTES.md`):

| Item | Known Today | Missing / Risk on XMAX 300 (`006-B3952-03`) |
|---|---|---|
| `svc=55 / 56` (`START/STOP_CONTENT_UPDATE`) | `contentType=1` (`NAVI_IMAGE`) confirmed on XMAX (`01 00`). `docs/PROTOCOL.md` lists `3=FAVORITE_LIST` and `4=STATIONS_LIST`. | Unconfirmed whether XMAX 300 emits `svc=55` with `03 00` / `04 00` when opening submenu rows, or hides/grays them until `svc=7`/`svc=8` are advertised in `SETUP_BURST`. |
| `svc=7` (`FAV_POI_LIST_UPDATE`) & `svc=8` (`GAS_POI_LIST_UPDATE`) | Listed as list metadata (`phone -> dash`), analogous to `svc=5 (TBT_LIST_UPDATE)`. | **`PayloadDataType = unknown`, `Payload = unknown`** in `docs/PROTOCOL.md`. |
| `svc=98` (`FAV_POI_LIST_DATA_UPDATE`) & `svc=99` (`GAS_POI_LIST_DATA_UPDATE`) | Listed as `POINTER` page data (`phone -> dash`), analogous to `svc=97`. | **`Payload = unknown`** (exact field order, distance/bearing types, null-terminated vs length-prefixed UTF-8 strings, max items per page all unknown). |
| `svc=48` (`APP_START_ROUTE_REQUEST`) | `dash -> phone`; selects item from list with `routeOption` (`1=NEW_ROUTE`, `2=NEXT_STOP`, `3=LAST_STOP`). | `docs/PROTOCOL.md` has conflicting notes on `PayloadDataType` (`inferred value` vs `pointer`) and field order (`listIndex, itemIndex` vs `itemIndex, listIndex`). |

**Recommendation:** Close **SPEC-16** cleanly on the **Fuel Range Assistant + Overpass Nearby Gas Lookup** (100% deterministic, zero protocol-crash risk, immediately useful on the bike) and split native Yamaha list integration into **SPEC-16B / SPEC-17** *after* capturing a single 30-second Android Bluetooth HCI Snoop (`btsnoop_hci.log`) while opening *Postos próximos* and *Favoritos* once in Garmin StreetCross on the XMAX 300. All `XmaxGasStation` / `XmaxOverpassClient` infrastructure built in SPEC-16 will be reused directly by SPEC-16B/17 with zero rework.

## 5. Exact Files to Touch
### New Files
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxFuelAssistant.kt` — Pure KMP tank config, `svc=65` + fallback GPS distance accumulator, low-range & route-exceeds-range alert tracker, and `svc=3` / UI formatters.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxGasStationLookup.kt` — Pure KMP Overpass QL query builder, JSON response parser, Haversine distance & sorting, and navigation deep-link helper.
- `androidApp/src/main/kotlin/app/pillion/android/XmaxOverpassClient.kt` — Zero-cost Overpass HTTP client (primary + mirror fallback, rate-limit cache, last-known GPS resolver, external Maps/Waze launcher).
- `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxFuelAssistantTest.kt` — Unit tests for speed integration, gap clamping, MPH conversion, GPS fallback without double-counting, persistence thresholds, route-vs-fuel & reserve alerts, and reset re-arming.
- `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxGasStationLookupTest.kt` — Unit tests for Overpass query construction, node+way center JSON parsing, distance sorting, unnamed station fallback, and malformed JSON resilience.

### Modified Files
- `composeApp/src/commonMain/kotlin/app/pillion/core/SettingsStore.kt` & `androidApp/src/main/kotlin/app/pillion/android/AndroidSettingsStore.kt` — Add `fuelAssistantEnabled`, `fuelTankRangeKm`, `fuelRiddenMeters`, `fuelLastResetAtMs`.
- `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` — Add all PT-BR & EN strings for Fuel Card, Settings, Overpass lookup feedback, `svc=3` alerts, Simulator controls, and OSM ODbL license note.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxNavParser.kt` & `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt` — Also inspect `remoteTexts` / secondary ETA lines when `remainingDistanceKm` is absent from `subText`.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` — Feed `svc=65` speed samples & `navGuidance` updates into `XmaxFuelAssistant`, emit 1-shot `5 s` `svc=3` alerts, trigger optional 1-shot Overpass station enrichment when alert fires, and expose simulator helpers.
- `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` — Wire `XmaxFuelAssistant` persistence (`SettingsStore`), passive GPS fallback during `svc=65` silence, and 1-shot Overpass enrichment callback into `startXmaxDashSession()`.
- `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt`, `SettingsScreen.kt`, `XmaxPreviewScreen.kt`, `App.kt`, and `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` — Render compact Home Fuel Card ("Tanque cheio" + "Posto próximo" + "Ir no mapa"), Settings controls + ODbL credit, and TFT simulator fuel alert buttons.
- `docs/xmax-dash/ARCHITECTURE.md` — Sync newly added modules and seams upon completion.

## 6. HMI Review Gate (`xmax-hmi-ux`)
1. **Zero left-LCD duplication:** No permanent fuel gauge or odometer added to the `480×234` right TFT; only actionable route-vs-range / reserve alerts on `svc=3`.
2. **Safe zones untouched:** `XmaxDashRenderer.kt` layout (`x >= 52 px`, `y <= 186 px`) remains unchanged.
3. **Vertical ▲/▼ mapping untouched:** Handlebar navigation behavior remains unchanged.
4. **Unmistakable feedback:** `5 s` ASCII-safe `svc=3` alerts (`! Abastecer antes · ~110km rest.` / `! Autonomia ~55km · Posto 4km`) stay within 64 UTF-8 bytes and never nag repeatedly.
5. **JPEG budget untouched:** Static UI remains crisp and `≤ 14 KB/frame`.

## 7. Observable Acceptance Criteria
1. Setting tank range in Settings (`280 / 300 / 330 / 360 km`) persists across app restarts; default is `330 km`.
2. Tapping **"Tanque cheio"** on Home resets ridden distance to `0 km`, updates remaining range to full tank immediately, persists `fuelLastResetAtMs`, and re-arms all alerts.
3. Receiving `svc=65` frames accumulates distance accurately (clamping `> 10 s` gaps, ignoring `0 km/h`, persisting every `≥ 250 m`) without breaking `XmaxBreakReminderTracker`.
4. When `remainingRouteKm + 40 km >= estimatedRemainingKm` (or `estimatedRemainingKm <= 60 km` / `<= 30 km`), a 1-shot ASCII-safe `5 s` alert flashes on `svc=3` (including nearest Overpass station distance when available).
5. Tapping **"Posto próximo"** on Home queries OpenStreetMap Overpass API ($0, no API key), displays the nearest station name + distance (or clear plain-language offline/location message), and **"Ir no mapa"** opens Google Maps or Waze with the station coordinates.
6. Every new string exists in both `StringsPtBr` and `StringsEn` with zero technical jargon; `127.0.0.1:5555` loopback detection (SPEC-11) has zero diffs.

## 8. Verification Steps
1. `./gradlew :composeApp:testAndroidHostTest` — All unit tests pass (including `XmaxFuelAssistantTest`, `XmaxGasStationLookupTest`, `XmaxNavParserTest`, `XmaxDashControllerTest`, `AppStringsTest`).
2. `./gradlew :androidApp:assembleDebug` — Clean APK build with zero compilation/resource errors.
3. Verify `git diff` confirms zero modifications to `PillionAdb.kt`, `DashHelper.kt`, `AdbPairingCoordinator.kt`, `AndroidDashSetup.kt`, `DashServer.kt`, `MirrorEngine.kt`, `RfcommByteChannel.kt`.
4. Manual phone verification: check Home Fuel Card in PT-BR & EN, tap "Tanque cheio", tap "Posto próximo" + "Ir no mapa", and test Fuel Alert buttons in `XmaxPreviewScreen` simulator.
