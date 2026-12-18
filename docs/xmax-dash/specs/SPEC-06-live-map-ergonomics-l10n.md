# SPEC-06: Live Visual Map (`DashServer` Hybrid), Glove-Friendly Ergonomics, Permission Onboarding & Auto PT-BR/EN Localization

- **Status:** Implemented + Field-Stabilized (rev 3: `▼▼` exit in both Spotify & Live Map, CarPlay auto-return on closed map app, crisp `45/48` JPEG & `1056×528 @ 160 dpi` geometry, `10 fps` pacing, high-contrast `▼ Next | ▲ Open` Menu legend)
- **Target Modules:** `:composeApp` (`commonMain`, `androidMain`, `iosMain`, `commonTest`), `:androidApp` (`main`, `test`)
- **Upstream Transport Impact:** None (`MirrorEngine`, `RfcommByteChannel`, `DashModeScreenSource`, and `CastMode.DASH` remain backward-compatible and untouched in behavior).

---

## 1. Objective

Transform `XMAX Dash` into a true **CarPlay-style visual navigation & media cockpit** on the Yamaha XMAX 300 (`480×234` TFT) while eliminating every friction point observed in the SPEC-05 bike test:

1. **Live Visual Map inside `XMAX Dash` (Hybrid `DashServer` / `VirtualDisplay`):**
   - Integrate Pillion's existing Wireless Debugging `DashServer` (`VirtualDisplay` over `127.0.0.1:28115`) directly behind `CastMode.XMAX_DASH` via a new `XmaxHybridScreenSource`.
   - Selecting **Google Maps** or **Waze** from the XMAX Dash menu projects the **actual live map UI** onto the XMAX 300 TFT (framed automatically inside the bike's `50 px` left and `46 px` bottom safe zones) — working both **unlocked** (phone screen stays on for easy testing/route entry) and **locked in the pocket** (phone display turns off while the live map keeps streaming).
   - If Wireless Debugging / `DashServer` is not configured or unavailable, `XMAX Dash` never crashes or disconnects — it gracefully keeps running in pure in-process mode (TBT + Spotify + clear warning feedback).
2. **Glove-Friendly 1-Click Handlebar Ergonomics (Replacing Rock Confirm `▲→▼`) + Hold-▲ Probe:**
   - Remove the awkward alternating Rock Confirm (`▲→▼`) gesture completely, and avoid timing-sensitive double-clicks (proven error-prone with gloves in SPEC-04).
   - Adopt **Zero-Timing 1-Click Ergonomics** optimized for a 3-item motorcycle launcher:
     - **`LAUNCHER` (3-item Menu):** `▼` (`52`) = **Next item** (cycles circularly `Maps → Waze → Spotify → Maps` in at most 2 clicks); `▲` (`51`) = **1-Click Open / Confirm** focused card immediately without leaving the canvas (also clearly labeled `▲ OPEN` / `▲ ABRIR` on the focused card); **Hold Select (`49`)** also confirms focused item as natural redundancy.
     - **`SPOTIFY_DECK` (1-Click Direct Media Controls):** `▲` (`51`) = **Next Track**, `▼` (`52`) = **Play / Pause**, **Hold Select (`49`)** = **Back to Menu**. Zero menu-scrolling required while riding with gloves.
     - **`LIVE_MAP` (Real Google Maps / Waze):** **Hold Select (`49`)** toggles back to **`LAUNCHER`** (instant `<50 ms` `ScreenSource` switch — keeps the map warm on the `VirtualDisplay` and does **not** wake the phone in the pocket!). `▲` / `▼` remain safe (no accidental exit; continue replying `svc=14` and logging cadence).
   - Add structured **same-button burst / cadence telemetry** (`streak`, `dtMs`, `burstMs`) in `XmaxDashController` so a 2-second **Hold ▲** and **Hold ▼** test in `LIVE_MAP` (or during navigation) reveals the Yamaha XMAX 300 CCU's exact hold signature for `XMAX_NOTES.md`.
3. **Unmistakable Onboarding for Notification Access (Android 16 Restricted Settings) & Live Map:**
   - Replace the easy-to-miss single-line banner on `HomeScreen` with a prominent **XMAX Dash Readiness Checklist** showing live status of:
     1. **Notification Access (Spotify + Google Maps TBT)** — tapping opens a guided dialog explaining Android 13–16's **"Restricted setting / Configuração restrita"** unlock flow (*App Info → ⋮ → Allow restricted settings*) with two 1-tap buttons: **Open Notification Access** and **Open App Info**.
     2. **Live Visual Map (Wireless Debugging)** — shows whether Wireless Debugging is configured and opens `DashOnboarding` directly from `HomeScreen`.
4. **Automatic System Language (PT-BR / EN) + Permanent Rule in `GEMINI.md`:**
   - Introduce a compiler-enforced KMP localization layer (`AppLanguage` + `AppStrings`) selecting **Portuguese (Brazil)** whenever the phone's system language is Portuguese (`pt*`) and **English** for all other languages.
   - Localize all XMAX Dash surfaces: TFT Canvas (`XmaxDashRenderer`), controller/executor outcomes (`XmaxDashModel`, `XmaxDashController`, `AndroidXmaxActionExecutor`, `XmaxMediaSessionBridge`), `HomeScreen`, `XmaxPreviewScreen`, and `DashOnboarding`.
   - Upon completion of SPEC-06, record a permanent rule in `GEMINI.md` requiring every new user-facing string to be added to `AppStrings` with both PT-BR and EN translations.

---

## 2. In-Scope / Out-of-Scope

### In-Scope
- Minimal, backward-compatible `DashServer` command extensions (`PROMOTE <component> [KEEP_PANEL]` and `PANEL_OFF`) so `XMAX Dash` can display live Maps/Waze while unlocked without blanking the S23 screen, and cleanly blank display 0 only when the phone locks.
- `XmaxHybridScreenSource` combining `XmaxDashScreenSource` (Canvas cockpit) and `DashStreamScreenSource` (live `VirtualDisplay` map with `DashMargins(50, 46)`, `DashMarginColor.Black`).
- `XmaxLiveMapBridge` (seam in `CaptureService`) managing background `DashHelper.ensureRunning(..., preferExisting = true)` startup, `PROMOTE`/`PANEL_OFF`/`DEMOTE` on screen lock/unlock, and safe fallback when Wireless Debugging is not paired.
- Removal of Rock Confirm (`▲→▼`); implementation of `XmaxDeckMode.LIVE_MAP`, `svc=49` confirm/toggle, 1-click `SPOTIFY_DECK` (`▲` Next, `▼` Play/Pause, `49` Back), and Hold-▲/▼ cadence streak logging.
- Updated `XmaxDashRenderer` for the 3-tile 1-click Spotify Deck (`▲ Next Track`, `▼ Play/Pause`, `SEL Back`), `"LIVE" / "AO VIVO"` badge on the active map launcher card, and `"STARTING MAP" / "ABRINDO MAPA"` Hero transition card.
- `HomeScreen` XMAX Dash Readiness Checklist + Android 16 Restricted Settings guided modal (Notification Access + App Info deep links) + direct entry to `DashOnboarding`.
- Compiler-enforced KMP `AppLanguage` / `AppStrings` (PT-BR & EN) across TFT, `HomeScreen`, `XmaxPreviewScreen`, and `DashOnboarding`.
- Unit tests in `:composeApp:testDebugUnitTest` covering the new state machine, 1-click Spotify Deck, `LIVE_MAP` transitions, Hold-▲ streak logging, and PT-BR/EN localization completeness.
- Sync `docs/xmax-dash/ARCHITECTURE.md` and add the permanent localization rule to `GEMINI.md` upon completion.

### Out-of-Scope
- Pinch/zoom touch injection into Google Maps or Waze inside `DashServer` (planned for a future spec once live map switching is verified on the bike).
- Enabling Hold-▲ as an active confirm gesture before capturing real Yamaha CCU hold telemetry in `logcat.txt`.
- Translating upstream-only screens (`SettingsScreen`, `OnboardingScreen`, `StatusScreenSource`) or diagnostic logcat strings.
- Any changes to `iosApp/` or `androidApp/.../sdl/`.

---

## 3. Technical Design & Exact Files to Touch

### 3.1 Localization Layer (`:composeApp`)
- **NEW** `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppLanguage.kt`
  - `enum class AppLanguage { PT_BR, EN }`
  - `expect fun detectSystemLanguage(): AppLanguage`
- **NEW** `composeApp/src/androidMain/kotlin/app/pillion/core/i18n/AppLanguage.android.kt`
  - `Locale.getDefault().language.lowercase() == "pt"` → `PT_BR`, else `EN`.
- **NEW** `composeApp/src/iosMain/kotlin/app/pillion/core/i18n/AppLanguage.ios.kt`
  - Inspects `NSLocale.preferredLanguages` (keeps KMP targets compiling cleanly).
- **NEW** `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt`
  - Typed `Strings` data class + `StringsEn` and `StringsPtBr` instances + `AppStrings.current(lang)` helper.
  - Because `Strings` is a single data class without default values on fields, the Kotlin compiler guarantees both PT-BR and EN exist for every string.

### 3.2 State Machine & Ergonomics (`:composeApp`)
- **EDIT** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt`
  - Add `XmaxDeckMode.LIVE_MAP` alongside `LAUNCHER` and `SPOTIFY_DECK`.
  - Add `activeLiveMapApp: XmaxAppId? = null` and `liveMapReady: Boolean = false` to `XmaxDashState`.
  - Remove `pendingRockAnchor` and `pendingRockAtMs` from `XmaxDashState`.
  - Simplify `XmaxSpotifyAction` / `SPOTIFY_DECK_ACTIONS` for the 1-click deck (`NEXT`, `TOGGLE_PLAY_PAUSE`, `BACK` with localized lookup via `AppStrings`).
  - Add `XmaxLiveMapCallback` (or extend `XmaxActionExecutor` with `openLiveMap(item: XmaxMenuItem): XmaxActionOutcome` and `onLiveMapVisibilityChanged(active: Boolean)`) cleanly isolating Android `DashServer` calls from pure KMP logic.
  - Localize `defaultXmaxMenuItems()` and `defaultSpotifyActionOutcome()` via `AppStrings`.
- **EDIT** `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt`
  - Remove all Rock Confirm (`▲→▼`) logic (`rockConfirmWindowMs`, `SOURCE_ROCK_CONFIRM`).
  - Handlebar routing by `deckMode`:
    - `LAUNCHER`:
      - `onDownPressed()` (`52`): circular focus Down (`0 → 1 → 2 → 0`).
      - `onUpPressed()` (`51`): immediately confirm focused item (`SOURCE_UP_CONFIRM`, badge `▲`).
      - `confirmSelected(SOURCE_SELECT_49)` (`49`): also confirms focused item (`SOURCE_SELECT_49`, badge `SEL`):
        - If `SPOTIFY` (installed): enter `SPOTIFY_DECK`.
        - If `GOOGLE_MAPS` or `WAZE` (installed): if `liveMapReady`, invoke `actionExecutor.execute(item, state)` and on `Success` set `deckMode = LIVE_MAP` + `activeLiveMapApp = item.id`; if `!liveMapReady` (or `Warning`), stay in `LAUNCHER` and display the localized amber Hero warning (`MAPA REAL OFF` / `LIVE MAP OFF`).
    - `SPOTIFY_DECK`:
      - `onUpPressed()` (`51`): immediately execute `XmaxSpotifyAction.NEXT` (`via = "▲"`).
      - `onDownPressed()` (`52`): immediately execute `XmaxSpotifyAction.TOGGLE_PLAY_PAUSE` (`via = "▼"`).
      - `confirmSelected(SOURCE_SELECT_49)` (`49`): exit back to `LAUNCHER` (focusing Spotify card).
    - `LIVE_MAP`:
      - `confirmSelected(SOURCE_SELECT_49)` (`49`): immediately return to `LAUNCHER` (preserving `activeLiveMapApp` so the card shows `LIVE` / `AO VIVO` and switching back is instant).
      - `onUpPressed()` (`51`) / `onDownPressed()` (`52`): no-op on mode (logs cadence for Hold-▲/▼ telemetry, prevents accidental exit).
  - Add `setLiveMapReady(ready: Boolean)` and `onLiveMapDemoted()` (returns to `LAUNCHER` and clears `activeLiveMapApp` when phone unlocks and reclaims the map).
  - Enhance `logButtonCadence()` to track `lastNavServiceType`, `sameButtonStreak`, and `burstStartMs`, logging `xmax-dash: input svc=51 dtMs=... streak=... burstMs=... deck=...` for physical Hold-▲/▼ measurement.

### 3.3 Live Visual Map Integration (`:androidApp`)
- **EDIT** `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt`
  - Extend `readCommands()` minimally (100% backward-compatible with upstream `CastMode.DASH`):
    - `PROMOTE <component>` → `promoteApp(component, blankMainPanel = true)` (unchanged upstream behavior).
    - `PROMOTE <component> KEEP_PANEL` → `promoteApp(component, blankMainPanel = false)` (promotes app + starts VD capture & heartbeat, leaves physical phone display ON while unlocked).
    - `PANEL_OFF` → if `capturing`, calls `setMainDisplayPower(false)` + `startPanelOffRetries()` (blanks physical display 0 when the user later locks the phone in the pocket).
- **EDIT** `androidApp/src/main/kotlin/app/pillion/android/DashStreamScreenSource.kt`
  - Add `promote(component: String, keepPanel: Boolean = false)` (sends `PROMOTE <component> KEEP_PANEL\n` when `keepPanel = true`, preserving `desiredKeepPanel` across reconnects).
  - Add `blankMainPanel()` (sends `PANEL_OFF\n` and clears `desiredKeepPanel = false` so reconnects while locked keep panel blanked).
  - Expose `isConnected(): Boolean` (non-null `socket`) for readiness telemetry.
- **NEW** `androidApp/src/main/kotlin/app/pillion/android/XmaxHybridScreenSource.kt`
  - Implements `ScreenSource`, wrapping `XmaxDashScreenSource` (Cockpit UI) and `DashStreamScreenSource` (Live Map).
  - Tracks `showLiveMap` + `promoteStartSeq` (same proven frame-sequence gate as `DashModeScreenSource`):
    - When `deckMode != LIVE_MAP`: returns `dashUi.latestFrame()`.
    - When `deckMode == LIVE_MAP`: returns `liveMap.latestFrame()` once a fresh size-validated JPEG is available (`liveMap.receivedFrameSequence() > promoteStartSeq` or already promoted for the same component), otherwise falls back seamlessly to `dashUi.latestFrame()` (which renders the `"OPENING MAP…"` Hero takeover card so the TFT never goes black!).
  - Forwards `start()`, `resizeOutput(w, h)`, and `stop()` to both child sources.
- **EDIT** `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt`
  - In `startXmaxDashSession(...)`:
    - Accept `quality`, `fps`, `dashResolution`, `dashDpi`, and `dashConfigured` extras from `MainActivity`.
    - Wire `DashStreamScreenSource(this, dpi, DashMargins(50, 46), DashMarginColor.Black)` + `XmaxHybridScreenSource(xmaxUiSource, dashStreamSource)`.
    - Launch background `DashHelper.ensureRunning(..., preferExisting = true)`:
      - On success: start `DashHelper.startWatchdog(...)` and call `controller.setLiveMapReady(true)` (never failing `XMAX Dash` on error — logs reason and leaves `liveMapReady = false`).
    - Register an XMAX-specific screen lock/unlock `BroadcastReceiver`:
      - `ACTION_SCREEN_OFF` while a live map is promoted with `keepPanel = true`: calls `dashSource.blankMainPanel()` so the S23 screen turns off in the pocket while Maps/Waze keeps streaming.
      - `ACTION_USER_PRESENT` (user explicitly unlocks phone while a live map was promoted): calls `dashSource.demote()` + `controller.onLiveMapDemoted()` so Google Maps/Waze returns cleanly to the phone screen for route entry while the TFT switches cleanly to the XMAX Dash cockpit.
      - Note: Switching from `LIVE_MAP` → `LAUNCHER` via handlebar `svc=49` while locked does **not** call `demote()` — it only flips `XmaxHybridScreenSource` back to `XmaxDashScreenSource`, keeping the S23 screen off and the map warm for instant return!
    - Clean up `dashSource?.quit()`, `DashHelper.stopWatchdog()`, and `screenReceiver` in `onDestroy()`.
- **EDIT** `androidApp/src/main/kotlin/app/pillion/android/AndroidXmaxActionExecutor.kt`
  - Inject optional `onPromoteLiveMap: ((component: String) -> Boolean)?` callback (null in Preview mode).
  - For `GOOGLE_MAPS` / `WAZE`: resolve launch component via `PackageManager.getLaunchIntentForPackage(pkg)?.component?.flattenToString()`, invoke `onPromoteLiveMap(component)` if available (returning localized `Success`), otherwise fall back cleanly with localized `Warning` (`MAPA REAL OFF` / `LIVE MAP OFF` → `Ative no Pillion` / `Set up in Pillion`).
  - Localize all action feedback titles/subtitles via `AppStrings`.
- **EDIT** `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaSessionBridge.kt`
  - Localize all outcome strings (`PAUSADO`/`PAUSED`, `TOCANDO`/`PLAYING`, `PRÓXIMA`/`NEXT TRACK`, `ACESSO MÍDIA`/`MEDIA ACCESS`, etc.) via `AppStrings`.
  - Add `openAppInfoSettings(context: Context)` launching `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` for `package:<packageName>` (for the Android 16 Restricted Settings unlock step).
- **EDIT** `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt`
  - Use `AppStrings.current()` for all rendered text on the `480×234` TFT canvas.
  - Render the redesigned **3-tile 1-click Spotify Deck** (top card `▲ Próxima faixa / Next Track`, middle card `▼ Play / Pausar / Play / Pause`, bottom pill `SEL Voltar / Back`) with unmistakable physical-button badges and zero focus-scrolling needed.
  - Show a high-contrast **`AO VIVO` / `LIVE`** badge on the Launcher card whose map is currently warm on the `VirtualDisplay`.
  - Render a clean **`ABRINDO MAPA…` / `OPENING MAP…`** Hero panel while `LIVE_MAP` awaits the first validated JPEG frame.

### 3.4 Phone UI, Permission Onboarding & Entry Wiring (`:composeApp` + `:androidApp`)
- **EDIT** `androidApp/src/main/kotlin/app/pillion/MainActivity.kt`
  - Pass `onOpenAppInfoSettings = { XmaxMediaSessionBridge.openAppInfoSettings(this) }` to `App(...)`.
  - Forward `EXTRA_DASH_WIDTH`, `EXTRA_DASH_HEIGHT`, `EXTRA_DASH_DPI`, and `EXTRA_DASH_CONFIGURED` in `launchXmaxDashService(settings)` so `CaptureService` knows the user's Dash settings when starting `XMAX Dash`.
- **EDIT** `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt`
  - Pass `onOpenAppInfoSettings`, `onOpenDashSetup = { showDashOnboarding = true }`, and `dashReady = dashEnabled` into `HomeScreen` and `XmaxPreviewScreen`.
  - Ensure `onStartXmaxDash` forwards `MirrorSettings(quality, maxFps, dashResolution, dashDpi, ...)` cleanly.
- **EDIT** `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt`
  - Localize all visible copy via `AppStrings.current()`.
  - Add the prominent **XMAX Dash Readiness Checklist Card** showing status of:
    1. **Notification Access (Spotify + TBT)** — green `OK` vs amber `Ativar / Enable` button opening a guided **Restricted Settings dialog** (explaining *Info do App → ⋮ → Permitir configurações restritas* + direct buttons for **Abrir Acesso a Notificações** and **Abrir Info do App**).
    2. **Live Visual Map (Google Maps / Waze)** — green `Pronto / Ready` vs `Configurar / Set up` button opening `DashOnboarding` directly.
- **EDIT** `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt`
  - Localize all labels/simulator descriptions via `AppStrings.current()`.
  - Update Handlebar Simulator copy and buttons for the new Hybrid Glove Ergonomics (`▲ Up (51)`, `▼ Down (52)`, `Hold Select (49)`), plus a toggle chip for simulating `Live Map Ready` on/off and a 2-button Android 16 Restricted Settings helper when Notification Access is missing.
- **EDIT** `composeApp/src/commonMain/kotlin/app/pillion/ui/DashOnboarding.kt`
  - Localize all 4 Wireless Debugging onboarding pages and `PairProgress` messages via `AppStrings.current()`.

### 3.5 Tests & Documentation
- **EDIT** `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxDashControllerTest.kt`
  - Replace Rock Confirm tests with Hybrid Glove Ergonomics tests (`LAUNCHER` scroll + `svc=49` confirm, `SPOTIFY_DECK` 1-click `▲` Next / `▼` Play-Pause / `49` Back, `LIVE_MAP` enter/exit/fallback/demote, and Hold-▲ streak tracking).
- **NEW** `composeApp/src/commonTest/kotlin/app/pillion/core/i18n/AppStringsTest.kt`
  - Verify PT-BR and EN tables have non-blank entries across all key strings and distinct translations for localized phrases.
- **EDIT** `docs/xmax-dash/ARCHITECTURE.md` (sync new files/seams after implementation).
- **EDIT** `GEMINI.md` (add permanent PT-BR/EN localization rule after implementation).

---

## 4. HMI Review Gate (`xmax-hmi-ux`)

1. **Zero duplicated left-LCD gauges:** Speed, Clock, ODO, and Fuel remain absent from the TFT (`svc=65` remains silent in background state).
2. **Safe zones (`x >= 52 px`, `y <= 186 px`):**
   - `XmaxDashRenderer` maintains `SAFE_LEFT_MARGIN_PX = 50f` and `SAFE_BOTTOM_MARGIN_PX = 46f`.
   - `DashStreamScreenSource` inside `XMAX Dash` enforces `DashMargins(left = 50, bottom = 46)` and `DashMarginColor.Black`, keeping the live Google Maps / Waze canvas strictly clear of both the Yamaha ▲/▼ arrows and the native `svc=3` bottom bar.
3. **1:1 Natural mapping & clear affordances:**
   - In `LAUNCHER`, `▼` advances focus physically downward through the 3 cards (max 2 clicks to reach any item), while the highlighted card displays an unmistakable **`▲ ABRIR` / `▲ OPEN`** pill so `▲` as 1-click confirm is self-evident in ≤ 0.5 s without any timing window.
   - In `SPOTIFY_DECK`, the top tile maps to `▲` (Next Track), the middle tile maps to `▼` (Play/Pause), and the bottom tile maps to `SEL` (Back to Menu).
4. **Unmistakable feedback at riding distance:**
   - Live Map launch displays a full-Hero high-contrast card until the first validated map JPEG arrives; Spotify 1-click actions flash full-Hero green confirmation; missing permissions/Live Map flash full-Hero amber warnings.
5. **Bluetooth RFCOMM JPEG Budget:**
   - `XmaxDashRenderer` (Canvas UI) stays at quality `42` targeting `≤ 5–6 KB/frame` (verified via `XmaxPreviewScreen` badge; reducing Spotify Deck from 4 cards to 3 trims JPEG size further).
   - Live Map frames (`DashServer`) use quality `40` (~8–12 KB/frame, ~8–10 FPS) — intentional, field-verified tradeoff for full real-time vector map tiles (`XMAX_NOTES.md`).

---

## 5. Observable Acceptance Criteria

1. **Live Visual Map (Unlocked & Locked):** With Wireless Debugging paired (`DashOnboarding` completed), starting `XMAX Dash` and confirming **Google Maps** or **Waze** via `svc=49` displays the live map UI on the XMAX 300 TFT framed cleanly inside the `50 px` left and `46 px` bottom gutters. Locking the S23 turns off the phone screen while the live map continues streaming on the TFT without dropping Bluetooth.
2. **Instant Pocket-Safe Mode Toggle (`LIVE_MAP` ↔ `LAUNCHER`):** Pressing Hold Select → *"Parar navegação"* (`svc=49`) while in `LIVE_MAP` returns instantly to the XMAX Dash menu without waking a locked phone screen; confirming the map card again returns immediately to the live map. Unlocking the phone cleanly returns Maps/Waze to display 0.
3. **Graceful Live Map Fallback:** Starting `XMAX Dash` without Wireless Debugging paired does **not** error out; Spotify Deck, TBT Hero, and `svc=3` road bar work normally, and confirming Maps/Waze shows a clear amber warning (`MAPA REAL OFF` / `LIVE MAP OFF`).
4. **Glove-Friendly 1-Click Ergonomics (Zero Rock Confirm, Zero Timing Windows):** In `LAUNCHER`, `▼` cycles focus downward cleanly (`Maps → Waze → Spotify → Maps`) and `▲` (or `svc=49`) immediately confirms the focused card without opening Yamaha's native menu. In `SPOTIFY_DECK`, `▲` immediately skips to Next Track, `▼` immediately toggles Play/Pause, and `svc=49` returns to `LAUNCHER`.
5. **Notification Access & Android 16 Onboarding:** On `HomeScreen`, missing Notification Access is highlighted prominently; tapping it opens the guided dialog with the Android 16 Restricted Settings instructions and working buttons to both **Notification Access** and **App Info** settings. Once enabled, Spotify controls work on first try.
6. **Auto PT-BR / EN Localization:** Setting the phone language to Portuguese (Brazil) displays all XMAX Dash TFT cards, feedback banners, `HomeScreen`, `XmaxPreviewScreen`, and `DashOnboarding` in PT-BR; setting the phone to English (or any non-Portuguese language) displays them in EN.
7. **Hold-▲ Field Probe Logging:** Pressing/holding `▲` or `▼` logs structured `xmax-dash: input svc=... dtMs=... streak=... burstMs=... deck=...` lines in `logcat.txt`.
8. **Unit Tests & Build Pass:** `./gradlew :composeApp:testDebugUnitTest :androidApp:assembleDebug` succeeds with zero failures.

---

## 6. Verification Steps

1. **Automated Tests & Build:**
   - Run `./gradlew :composeApp:testDebugUnitTest` (new state machine + localization unit tests).
   - Run `./gradlew :androidApp:assembleDebug` to verify full Android compilation (including `DashServer`, `XmaxHybridScreenSource`, `XmaxDashRenderer`, and Compose UI).
2. **Local WYSIWYG Verification (Phone only):**
   - Verify `HomeScreen` checklist in PT-BR (S23 default) and switch phone to EN briefly to verify automatic English switch.
   - Use the new Android 16 Restricted Settings dialog on S23 to unlock **App Info → ⋮ → Permitir configurações restritas** and enable **XMAX Dash Media** under Notification Access; verify the checklist flips to green `OK`.
   - Open `XmaxPreviewScreen`, verify JPEG size badge (`≤ 5–6 KB` target on Launcher & Spotify Deck), safe-zone overlay, 1-click Spotify Deck (`▲` Next / `▼` Play-Pause / `Select 49` Back), and real Spotify metadata/controls.
   - Complete `DashOnboarding` (Wireless Debugging pairing) once via the `HomeScreen` checklist.
3. **Real Bike Verification on Yamaha XMAX 300 (2026):**
   - Start a route in Google Maps on S23, start `XMAX Dash`, confirm Google Maps via **Hold Select → "Parar navegação" (`svc=49`)** → verify live map appears inside safe zones with `svc=3` bar showing next maneuver/road.
   - Lock S23 screen and put in pocket → verify live map keeps streaming smoothly with screen off.
   - Hold Select (`svc=49`) → switch to Menu → enter Spotify → test 1-click `▲` (Next Track) and `▼` (Play/Pause) with screen off → Hold Select (`svc=49`) back to Menu → return to Live Map.
   - **Hold-▲ / Hold-▼ Probe:** While in Menu, press and **hold `▲` for ~2 seconds** once, then **hold `▼` for ~2 seconds** once; export `Settings → Share diagnostic logs` so we can record the exact Yamaha CCU hold signature in `docs/xmax-dash/XMAX_NOTES.md`.
