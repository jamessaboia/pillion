# SPEC-14 — Hands-Free `Select` Shortcuts (Home / Work / Stop Route) & `▲▲` Peek-Ahead Zoom Out

## Objective
1. Wire the Yamaha XMAX 300's already-unlocked **long-press `Select`** navigation submenu commands — **`svc=53` (Go Home)**, **`svc=54` (Go Work)**, and **`svc=49` (Stop Route)** — so the rider can start a route home, start a route to work, or cancel an active route completely hands-free from the handlebar while the phone stays locked in their pocket.
2. Add a conflict-free **`▲▲` (double-click Up ≤ `450 ms`)** **temporary Zoom Out ("Peek Ahead")** gesture inside `LIVE_MAP` so the rider can quickly check traffic/curves/turns ahead on Google Maps or Waze while keeping **every existing control unchanged** (`▼` Play/Pause, `▲` Next Track, `▼▼` Back to Menu), letting Maps/Waze automatically recenter to default navigation zoom seconds later.

## Product / Rider Impact
1. **Home & Work routes in one handlebar command (phone stays in pocket):** In **Settings**, the rider saves their **Home** address, **Work** address, and preferred navigation app (**Google Maps** or **Waze**). On the bike, holding the middle **Select** button and choosing **Ir para casa** (`svc=53`) or **Ir para o trabalho** (`svc=54`) immediately launches turn-by-turn navigation straight onto the XMAX 300 dash — even when the phone is locked inside a jacket or glovebox.
2. **Real Stop Route from the handlebar (`svc=49`):** Holding **Select** and choosing **Parar navegação** (`svc=49`) genuinely cancels the active route (first via Google Maps' clean *"Exit navigation"* action when available, falling back to stopping the active navigation app cleanly for Waze or when needed) and returns the dash to the main Menu with clear confirmation (`ROTA ENCERRADA` / `ROUTE STOPPED`) — rather than leaving navigation talking in the background.
3. **Temporary Zoom Out / "Espiar à frente" (`▲▲` inside Live Map):** While Google Maps or Waze is open on the dash, a rapid **double-click `▲▲`** zooms the map out smoothly (~2–3 zoom steps) so the rider can see upcoming turns or traffic ahead without touching the phone; seconds later, Google Maps and Waze automatically recenter back to the normal navigation zoom.
   - Works **with or without Spotify playing**.
   - **Never skips the song** on `▲▲` (single `▲` inside Live Map uses the same `450 ms` debounce window already proven for `▼`/`▼▼`, firing Next Track cleanly on single click).
   - **Zero impact** on `LAUNCHER` (`▲` remains instant 1-click Open) or `SPOTIFY_DECK` (`▲` remains instant 1-click Next Track).
4. **Clear, zero-jargon guidance when something isn't set up:** If the rider triggers **Go Home** or **Go Work** before saving an address (or if Live Map isn't enabled / the chosen app isn't installed), the dash displays an unmistakable, plain-language warning without disrupting an already-running map or freezing the controls.
5. **What does NOT change:**
   - All existing controls (`▼` Play/Pause, `▼▼` Back to Menu, `▲` Open/Next Track, Spotify deck), CarPlay pocket-lock auto-promote, rain-ahead alerts, 1-tap BT prompt, and **SPEC-11 automatic loopback (`127.0.0.1:5555`) detection** remain 100% untouched.
   - Yamaha handshake profile (`DashSetupProfile.XMAX_PROBE`) already advertises `HOME=1`, `OFFICE=1`, `NAV_STATUS=1`, so zero Bluetooth protocol/handshake changes are required.

## In Scope

### 1. Shortcut Configuration & Persistence (`:composeApp` + `:androidApp`)
- **Pure KMP shortcut model & safe URI builder (`composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxShortcuts.kt`):**
  - `enum class XmaxShortcutDestination { HOME, WORK }`
  - `enum class XmaxShortcutNavApp { GOOGLE_MAPS, WAZE }` (mapped to `XmaxAppId` & package names `com.google.android.apps.maps` / `com.waze`).
  - `data class XmaxShortcutConfig(val homeAddress: String = "", val workAddress: String = "", val preferredNavApp: XmaxShortcutNavApp = XmaxShortcutNavApp.GOOGLE_MAPS)`
  - `object XmaxShortcutNavUri`:
    - Pure KMP UTF-8 RFC 3986 percent-encoder (handles PT-BR accents, spaces, punctuation; strips/collapses control characters & newlines).
    - Auto-detects `lat, lon` coordinate pairs (`-90..90, -180..180`):
      - **Google Maps:** `google.navigation:q=<lat>,<lon>&mode=d` (or `google.navigation:q=<encodedAddress>&mode=d`).
      - **Waze:** `https://waze.com/ul?ll=<lat>,<lon>&navigate=yes` (or `https://waze.com/ul?q=<encodedAddress>&navigate=yes`).
    - `isSafeNavigationUri(uri: String): Boolean` allowlist validator (no whitespace/control chars; only `google.navigation:q=` or `https://waze.com/ul?` prefixes) shared with `DashServer`.
- **Preferences (`SettingsStore.kt` + `AndroidSettingsStore.kt`):**
  - Add `homeAddress()` / `setHomeAddress(String)`, `workAddress()` / `setWorkAddress(String)`, and `shortcutNavApp()` / `setShortcutNavApp(XmaxShortcutNavApp)` with safe interface defaults.
  - Backed by `SharedPreferences` (`"pillion.settings"`), read dynamically on each shortcut execution so edits in Settings apply immediately without restarting the Cockpit.

### 2. Settings UI (Plain-Language PT-BR & EN)
- **`SettingsScreen.kt` + `App.kt`:**
  - Add a **"Atalhos do guidão"** / **"Handlebar shortcuts"** section in Settings with:
    - Brief plain-language explanation of holding the handlebar **Select** button (*Ir para casa*, *Ir para o trabalho*, *Parar navegação*) plus the **`▲▲`** peek-ahead tip, with zero technical jargon (no `svc=53`, `ADB`, `deep link`, `VirtualDisplay`, `TFT`).
    - Single-choice segmented selector for **Preferred navigation app**: **Google Maps** | **Waze**.
    - **Home address** (`OutlinedTextField` with clear button) and **Work address** (`OutlinedTextField` with clear button), accepting street addresses, postal codes, or `lat, lon` coordinates.

### 3. Handlebar `Select` Shortcuts (`svc=53`, `svc=54`, `svc=49`) & `▲▲` Peek-Ahead (`XmaxDashController.kt`)
- **Action executor seam (`XmaxDashModel.kt` + `XmaxDashController.kt`):**
  - Extend `XmaxActionExecutor` with backward-compatible default methods:
    - `navigateToShortcut(destination: XmaxShortcutDestination, state: XmaxDashState): XmaxShortcutOutcome`
    - `stopActiveRoute(state: XmaxDashState): XmaxStopRouteOutcome`
    - `zoomOutLiveMap(state: XmaxDashState): XmaxActionOutcome`
  - **`svc=53` (Home) & `svc=54` (Work):**
    - Cancel any pending `LIVE_MAP` / `SPOTIFY_DECK` double-tap debounce (`▲` and `▼`).
    - If `!liveMapReady`: keep controls safe and show localized warning (Hero Card on `LAUNCHER`/`SPOTIFY_DECK` + `svc=3` flash).
    - Call `actionExecutor.navigateToShortcut(destination, snapshot)`:
      - On `Started(appId, title, subtitle, roadBarFlash)`: enter `XmaxDeckMode.LIVE_MAP`, set `activeLiveMapApp = appId`, focus that app's card, display `CONFIRMED` Hero transition (`INDO PARA CASA` / `GOING HOME` or `INDO AO TRABALHO` / `GOING TO WORK`), and flash `svc=3` (`> Indo para Casa` / `> Going Home`).
      - On `Warning(title, subtitle, roadBarFlash)` (missing address, app not installed, or launch error): flash `svc=3` warning; when on `LAUNCHER` or `SPOTIFY_DECK` also display a full-card `WARNING` Hero takeover (when already on `LIVE_MAP`, keep the active map undisturbed and notify via `svc=3`).
  - **`svc=49` (Stop Route):**
    - Cancel any pending `▲` / `▼` double-tap debounce.
    - When a route/map is active (`deckMode == LIVE_MAP`, `activeLiveMapApp != null`, `navGuidance != null`, or `actionExecutor.stopActiveRoute(...)` returns `Stopped`):
      - Stop the active route cleanly, return to `XmaxDeckMode.LAUNCHER` (clearing `activeLiveMapApp`), show unmistakable `CONFIRMED` Hero feedback (`ROTA ENCERRADA` / `ROUTE STOPPED`) + `svc=3` flash (`Rota encerrada` / `Route stopped`), and invoke `onManualLiveMapExit()` (preventing unwanted CarPlay re-promote).
    - When in `SPOTIFY_DECK` with no active route: return cleanly to `LAUNCHER` (preserving existing behavior).
    - When in `LAUNCHER` with no active route: remain safely in `LAUNCHER` as an idempotent no-op (preserving SPEC-06 protection against repeated `svc=49` presses when Yamaha's native submenu stays open).
  - **`▲` / `▲▲` in `LIVE_MAP` (Peek-Ahead Zoom Out without breaking Spotify):**
    - Add a `450 ms` debounce window (`spotifyBackDoubleTapWindowMs`, symmetric with `▼`/`▼▼`) **strictly inside `XmaxDeckMode.LIVE_MAP`** (`LAUNCHER` and `SPOTIFY_DECK` remain instant `0 ms` on `▲`):
      - **Single `▲` (`svc=51`, no 2nd `▲` within `450 ms`):** executes Spotify **Next Track** when `nowPlaying != null` (identical outcome & `svc=3` flash as before); safe no-op when `nowPlaying == null`.
      - **Double `▲▲` (`svc=51` + `svc=51` ≤ `450 ms`):** cancels the pending single-`▲` Next Track immediately, invokes `actionExecutor.zoomOutLiveMap(stateSnapshot)`, and flashes ASCII-safe confirmation on `svc=3` (`"-- Espiando rota"` / `"-- Route overview"`) for `1.8 s` while remaining on `LIVE_MAP`. Works whether or not Spotify is playing; repeatable for extra zoom-out steps, while Maps/Waze recenter automatically seconds later.
    - Pressing `▼` cancels any pending single-`▲` and vice-versa so mixed taps never collide.

### 4. Android Screen-Off Route Launch, Stop & Pinch-Out Pipeline
- **Clean Google Maps notification exit (`XmaxMediaNotificationListener.kt`):**
  - While reading ongoing Google Maps / Waze notifications, cache any exit/stop `Notification.Action` (`PendingIntent`) whose label matches PT-BR/EN exit keywords (`sair`, `encerrar`, `parar`, `desligar`, `exit`, `stop`, `end`, `switch off`, `turn off`).
  - Expose `XmaxMediaNotificationListener.triggerStopNavigationAction(packageName: String? = null): Boolean` to cancel Google Maps turn-by-turn routes cleanly without killing the app process.
- **Privileged shell commands (`DashServer.kt`, `DashStreamScreenSource.kt`, `XmaxHybridScreenSource.kt`):**
  - **`NAVIGATE <component> <uri> [KEEP_PANEL]`:**
    - Validates `uri` via `XmaxShortcutNavUri.isSafeNavigationUri(uri)` (no shell interpolation — uses `exec(vararg)` argv directly).
    - Ensures the `VirtualDisplay` is awake (`ensureDashDisplayOn("navigate")`), enforces the single-app VD invariant, exits PiP if the target task is pinned on Display 0, launches `am start --display <displayId> --windowingMode 1 -a android.intent.action.VIEW -d <uri> -p <pkg> -f 0x10000000`, polls/relocates onto `displayId` if Android 16 landed it on Display 0, and enforces fullscreen windowing/bounds **without** firing a second launcher intent that could cancel the route deep link.
    - Blanks Display 0 (`setMainDisplayPower(false)`) when `keepPanel = false` (locked in pocket), identical to `PROMOTE`.
    - In `DashStreamScreenSource.navigate(...)`, queues a one-shot `pendingNavigateUri` if the loopback socket is reconnecting, while subsequent socket reconnects replay `PROMOTE <component>` so transient reconnects never restart the route.
  - **`STOP_NAV <pkg>`:**
    - Strictly allowlisted to `com.google.android.apps.maps` and `com.waze`.
    - Releases capture/heartbeat/wakeLock on the VD if that package was promoted and runs `am force-stop <pkg>` as a reliable fallback when no notification exit action exists (e.g. Waze).
  - **`ZOOM_OUT`:**
    - Runs only when `capturing && displayId >= 0` (guarded by a serialization lock + `400 ms` anti-overlap cooldown so concurrent gestures never interleave).
    - Injects a smooth 2-finger pinch-in `MotionEvent` sequence (`SOURCE_TOUCHSCREEN`, `setDisplayId(displayId)` targeting exclusively the `VirtualDisplay`, never Display 0) via `IInputManager.injectInputEvent` across the unobstructed central map area (`centerX = 0.50 * virtualWidth`, `centerY = 0.52 * virtualHeight`, diagonal span `±24%W / ±14%H` → `±6%W / ±3.5%H` over 12 interpolated steps + `30 ms` anti-fling settle).
    - One-shot TCP command (never replayed on socket reconnect).
- **Wiring (`CaptureService.kt`, `AndroidXmaxActionExecutor.kt`, `MainActivity.kt`, `XmaxPreviewScreen.kt`):**
  - Wire `onNavigateLiveMap`, `onStopActiveRoute`, and `onZoomOutLiveMap` from `CaptureService` into `AndroidXmaxActionExecutor` (reading fresh addresses/preferred app from `AndroidSettingsStore`).
  - Update `XmaxPreviewScreen` simulator handlebar buttons to include **Stop (49)**, **Home (53)**, and **Work (54)** so all shortcuts plus `▲▲` can be verified WYSIWYG on the phone before riding.

### 5. Mandatory PT-BR & EN Localization (`AppStrings.kt`)
- Add every new Settings, TFT Hero feedback, `svc=3` bottom-bar flash (ASCII/Latin-1 safe, zero surrogate-pair emojis), and Simulator string to `interface Strings`, `StringsPtBr`, and `StringsEn`.
- Zero developer jargon in any rider-facing string; extend `AppStringsTest.kt` to guard all new strings.

## Out of Scope
- Any change to **SPEC-11** loopback auto-detection (`DashHelper.kt`, `AdbPairingCoordinator.kt`, `PillionAdb.kt`, `AndroidDashSetup.kt`, `MainActivity.refreshDashRuntimeReady()`).
- Any change to Bluetooth RFCOMM framing, `MirrorEngine.kt`, `Handshake.kt`, `DashControlResponder.kt`, `BrandMark.kt`, `iosApp/`, or `androidApp/.../sdl/`.
- Dedicated Zoom In gesture or hold-to-zoom (deferred; Maps/Waze auto-recenter natively after `▲▲` zoom-out).
- Per-destination separate app selectors (single preferred navigation app Google Maps / Waze applies to both Home and Work).
- Remaining km / ETA / Sunset / Break reminders (**SPEC-15**) and Fuel Range / Overpass gas stations (**SPEC-16**).

## Exact Files to Touch
- **New:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxShortcuts.kt`
- **New:** `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxShortcutsTest.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/SettingsStore.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/AndroidSettingsStore.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/ui/SettingsScreen.kt`
- **Edit:** `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/DashStreamScreenSource.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/XmaxHybridScreenSource.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/AndroidXmaxActionExecutor.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt`
- **Edit:** `androidApp/src/main/kotlin/app/pillion/MainActivity.kt`
- **Edit:** `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxDashControllerTest.kt`
- **Edit:** `composeApp/src/commonTest/kotlin/app/pillion/AppStringsTest.kt`
- **Edit (post-implementation):** `docs/xmax-dash/ARCHITECTURE.md`

## HMI Review Gate (`xmax-hmi-ux`)
1. Zero duplicated left-LCD gauges (no speed, clock, ODO, or fuel).
2. All TFT feedback reuses the verified Hero Card (`x >= 52 px`, `y <= 186 px`) and native `svc=3` bottom bar (`y = 188..234 px`) inside Obsidian `#090C10` safe gutters.
3. Physical ▲/▼ vertical navigation remains unchanged.
4. Shortcut confirmations (`INDO PARA CASA` / `INDO AO TRABALHO` / `ROTA ENCERRADA`), missing-address warnings (`CASA NÃO SALVA`), and `▲▲` peek-ahead flash (`-- Espiando rota`) are unmistakable at riding glance.
5. Encoded `480×234` JPEG remains crisp within `≤ 14 KB` (no added canvas clutter).

## Observable Acceptance Criteria
1. **URI builder & safety (`XmaxShortcutsTest`):**
   - Street addresses with PT-BR accents/spaces/punctuation encode cleanly to `google.navigation:q=...&mode=d` (Google Maps) and `https://waze.com/ul?q=...&navigate=yes` (Waze).
   - Coordinate inputs (`-23.5614, -46.6559`) produce `google.navigation:q=-23.5614,-46.6559&mode=d` and `https://waze.com/ul?ll=-23.5614,-46.6559&navigate=yes`.
   - Blank inputs return `null`; `isSafeNavigationUri` rejects arbitrary schemes, whitespace, and newlines.
2. **Controller state machine (`XmaxDashControllerTest`):**
   - `svc=53` (Home) and `svc=54` (Work) with `liveMapReady=true` and executor `Started` enter `LIVE_MAP`, set `activeLiveMapApp`, focus the chosen app, show Hero confirmation, and flash `svc=3`.
   - `svc=53`/`54` when address is missing or app is uninstalled show Hero warning + `svc=3` flash from `LAUNCHER`/`SPOTIFY_DECK`, and flash `svc=3` without kicking the rider off an active `LIVE_MAP`.
   - `svc=53`/`54` when `liveMapReady=false` show the Live Map disabled warning and stay in `LAUNCHER`.
   - `svc=49` stops an active route (from `LIVE_MAP` or `LAUNCHER` when navigating), returns to `LAUNCHER`, clears `activeLiveMapApp`, fires `onManualLiveMapExit`, shows Hero `ROTA ENCERRADA` / `ROUTE STOPPED` + `svc=3` flash, and remains an idempotent no-op if pressed again in `LAUNCHER` with no active route.
   - `▲` single click in `LIVE_MAP` (after `450 ms`) fires Spotify Next Track (when `nowPlaying != null`) and flashes `>> Próxima faixa` / `>> Next track`; `▲` remains instant (`0 ms`) in `LAUNCHER` and `SPOTIFY_DECK`.
   - `▲▲` double click (`≤ 450 ms`) in `LIVE_MAP` cancels any pending Next Track (zero music skips!), invokes `zoomOutLiveMap`, stays in `LIVE_MAP`, and flashes `-- Espiando rota` / `-- Route overview` on `svc=3` — working both with and without Spotify playing.
3. **Settings & localization (`AppStringsTest`):**
   - Settings persists Home address, Work address, and Preferred Navigation App (`Google Maps` / `Waze`).
   - All new strings exist in both `StringsPtBr` and `StringsEn`, contain zero banned jargon (`WakeLock`, `TFT`, `TBT`, `Open-Meteo`, `logcat`, `ADB`, `deep link`, `svc=`), and all new `roadBar*` flash strings contain zero surrogate-pair emojis.
4. **Zero regression on SPEC-11:** `DashHelper.kt`, `AdbPairingCoordinator.kt`, `PillionAdb.kt`, `AndroidDashSetup.kt`, and loopback `127.0.0.1:5555` auto-detection remain untouched.

## Verification Steps
1. Run `./gradlew :composeApp:testAndroidHostTest` — all unit tests pass (including new `XmaxShortcutsTest`, expanded `XmaxDashControllerTest`, and `AppStringsTest`).
2. Run `./gradlew :androidApp:assembleDebug` — Android debug APK compiles cleanly with zero errors.
3. Local verification on phone via **XMAX Simulator**: save Home & Work addresses + toggle Google Maps / Waze in Settings, test `Stop 49`, `Home 53`, `Work 54`, and `▲▲` in Live Map, verify PT-BR & EN copy and `≤ 14 KB` JPEG budget.
4. Bike field verification on Yamaha XMAX 300: with phone locked in pocket, test **Hold Select** → **Ir para casa** (`53`), **Ir para o trabalho** (`54`), **Parar navegação** (`49`), and rapid **`▲▲`** inside Google Maps & Waze active routes; record results in `docs/xmax-dash/XMAX_NOTES.md`.
