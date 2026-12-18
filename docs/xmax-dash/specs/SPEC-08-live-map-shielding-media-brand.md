# SPEC-08 — Live Map Shielding, In-Map Spotify Controls, ADB Brand & TFT Visual Unification

## Objective
Harden the **Live Map (`LIVE_MAP` / `DashServer` / `XmaxHybridScreenSource`)** pipeline on the Yamaha XMAX 300 (2026) + Samsung Galaxy S23 (Android 16) to eliminate frozen menus, bottom-right cropped/PiP Google Maps frames, stale pre-route captures, and multi-app VirtualDisplay crashes; add **gloved Spotify playback controls directly over `LIVE_MAP`** (`▲` Next, `▼` Play/Pause, `▼▼` Back to Menu); polish **Wireless Debugging onboarding** (`POST_NOTIFICATIONS` upfront + `"XMAX Ride"` ADB device identity); and visually unify the **`480×234` TFT renderer** with the `XMAX Ride` Horizon Crest design language.

---

## In Scope

### 1. Live Map Shielding & Anti-Freeze / Anti-Crash Hardening
1. **Single-App VirtualDisplay Invariant (`DashServer.kt` — prevents Maps+Waze stacking / `system_server` crash):**
   - Track `lastComponent` package cleanly in `promoteApp(component, blankMainPanel)`.
   - Before promoting a **different** navigation package (`prevPkg != nextPkg`, e.g., Google Maps → Waze or Waze → Google Maps), relocate the previous package's root task back to Display `0` (`relocateApp(prevComponent, 0)`), wait a brief settle (`150 ms`), and clear `latestJpeg = null` so stale frames from the previous app never bleed through and two active navigation tasks never stack inside the privileged `VirtualDisplay`.
2. **Fullscreen / Anti-PiP Promotion & Static Re-Promote Fix (`DashServer.kt`):**
   - When promoting onto `displayId > 0`:
     - If `fromDisplay == target` (the app is **already** sitting on the `VirtualDisplay`, e.g., after exiting with `▼▼` and re-opening Maps): avoid redundant `move-stack`, keep it foregrounded, and if `latestJpeg != null` increment `latestSeq++` so `serveClient()` immediately re-delivers the frame to satisfy `XmaxHybridScreenSource`'s fresh-frame gate (fixing the frozen-menu hang on static maps!).
     - If `fromDisplay != target` (moving an active app from Display `0` → `VirtualDisplay`, e.g., Google Maps mid-navigation): run `am display move-stack <taskId> <target>`, then apply a best-effort **fullscreen windowing mode** reset (`am task set-windowing-mode <taskId> 1`, wrapped in `runCatching` and logged) followed by bringing the activity to front on `target` (`am start --display <target> -f 0x10200000 -n <component>`), preventing Android 16 / Samsung One UI from anchoring Google Maps inside a bottom-right Picture-in-Picture (PiP) quadrant.
3. **Detached-to-Phone Detection (`DashServer.kt`, `DashFrameGate.kt`, `DashStreamScreenSource.kt`, `XmaxHybridScreenSource.kt`, `XmaxDashController.kt`):**
   - Inside `DashServer`'s existing `keepAlive` loop (every `3 s` while `capturing == true` and `lastComponent != null`), verify `taskAndDisplayForPackage(pkg)`.
   - If the promoted task moved back to Display `0` (user opened Google Maps/Waze on the unlocked phone to trace a route) or vanished (`null`, app closed): set `capturing = false`, `latestJpeg = null`, and emit a `DashFrameGate.APP_DETACHED_MARKER` (`-2`) control int over the loopback TCP stream.
   - `DashStreamScreenSource` handles `APP_DETACHED_MARKER` by clearing `latest = null` and notifying `onAppDetached`.
   - `XmaxHybridScreenSource` clears promotion state and notifies `controller.onLiveMapClosed()`, returning cleanly to `LAUNCHER` (focused on that map app, showing live TBT on the Hero card while the rider types the destination on the phone — zero frozen pre-route screen; 1 click `▲` re-promotes the live route cleanly).
4. **6-Second Startup Timeout Guard (`XmaxHybridScreenSource.kt`, `XmaxDashController.kt`, `AppStrings.kt`):**
   - If `deckMode == XmaxDeckMode.LIVE_MAP` and no fresh frame arrives (`!hasDeliveredFreshFrame`) within `STARTUP_TIMEOUT_MS = 6_000L`, automatically abort `LIVE_MAP` via `controller.onLiveMapStartTimeout()` → returns to `LAUNCHER` with an unmistakable amber warning takeover (`tftLiveMapTimeoutTitle` / `tftLiveMapTimeoutSubtitle`).
   - Guarantees the state machine can **never** remain silently stuck in `LIVE_MAP` ignoring `▼`.
5. **Glove-Friendly `▼▼` Double-Tap Window (`XmaxDashController.kt`):**
   - Widen `DEFAULT_SPOTIFY_BACK_DOUBLE_TAP_WINDOW_MS` from `380L` → `450L` so gloved double-clicks reliably exit `LIVE_MAP` and `SPOTIFY_DECK` even during 10–12 KB RFCOMM streaming bursts.

### 2. Direct Spotify Playback Controls Over `LIVE_MAP`
- Extend `XmaxDashController.kt` while `deckMode == XmaxDeckMode.LIVE_MAP`:
  - **`▲` (`svc=51`):** Cancels any pending single-`▼` debounce. When `state.nowPlaying != null` (playing **or** paused with a loaded track), immediately executes `XmaxSpotifyAction.NEXT` via `actionExecutor` and publishes a brief localized transient confirmation on `roadBarText` (`svc=3`) for `1.8 s` (superseded immediately when Spotify emits the next track's metadata). No-op when `nowPlaying == null`.
  - **`▼` (`svc=52`, 1 click with `450 ms` debounce):** When `state.nowPlaying != null`, schedules `XmaxSpotifyAction.TOGGLE_PLAY_PAUSE` after `450 ms` (resuming playback if paused, pausing if playing!) using the same race-free sequence/lock cancellation model as `SPOTIFY_DECK`, and flashes a brief localized confirmation on `svc=3` for `1.8 s` — keeping the live map **100% visible without interruption**. When `nowPlaying == null`, single click is a safe no-op while still detecting `▼▼`.
  - **`▼▼` (`svc=52` + `svc=52` within `450 ms`):** Immediately cancels any pending single-`▼` Play/Pause (never accidentally toggling music) and exits cleanly back to `XmaxDeckMode.LAUNCHER`.
  - **`Hold Select → Parar navegação` (`svc=49`):** Cancels any pending single-`▼` debounce and exits cleanly back to `LAUNCHER`.
- **Yamaha CCU `svc=3` Font Safety (`AppStrings.kt`, `XmaxDashController.kt`):**
  - Use crisp Latin/ASCII prefixes (`>> Próxima faixa`, `> Tocando`, `|| Pausado` in PT-BR; `>> Next track`, `> Playing`, `|| Paused` in EN) rather than Unicode emojis so Yamaha's embedded bitmap font renders cleanly with zero missing-glyph boxes (`□`).

### 3. Onboarding Notifications Prompt, ADB `"XMAX Ride"` Identity & TFT Visual Unification
1. **Upfront `POST_NOTIFICATIONS` Permission (`DashSetup.kt`, `DashOnboarding.kt`, `AndroidDashSetup.kt`, `MainActivity.kt`):**
   - Add `fun ensureNotificationPermission() {}` to `DashSetup`.
   - Trigger `LaunchedEffect(Unit) { if (step < 3) dash.ensureNotificationPermission() }` when entering `DashOnboarding` so Android prompts for Notifications inside `XMAX Ride` **before** opening Developer Settings (fixing the race where Developer Settings opened over the system permission dialog).
   - Update `MainActivity.requestNotificationPermission(startPairingAssistantOnGrant: Boolean)` so Step 0 asks permission without prematurely starting NSD/pairing notification until Step 1's `startPairingAssistant()`.
2. **ADB Identity `"XMAX Ride"` without Breaking Current Pairing (`PillionAdb.kt`):**
   - Change `override fun getDeviceName(): String = "XMAX Ride"` and new certificate subject `X500Name("CN=XMAX Ride")`.
   - **Option A (Zero-Disruption Migration):** Keep existing `adb_key.pk8` / `adb_cert.der` untouched during normal startup/connect so the already-paired S23 continues working immediately without re-pairing. When the user explicitly initiates a **new pairing** (`pairDevice(...)`) and the loaded certificate still carries legacy `CN=Pillion`, transparently rotate/regenerate the RSA keypair + `CN=XMAX Ride` certificate on disk before SPAKE2 pairing so Android's *Wireless Debugging → Paired devices* registers **`XMAX Ride`** without requiring clearing app data.
3. **TFT Visual Unification (`XmaxDashRenderer.kt`, `AppStrings.kt` — `xmax-hmi-ux` Compliant):**
   - **Mini "Horizon Crest" Brand Mark:** Add `drawHorizonCrestLogo(canvas, rect)` mirroring `BrandMark.kt` (Obsidian `#090C10`/`#122640` rounded badge, `#23395B` rim, twin `#38BDF8` XMAX angled side wings, `#2997FF` navigation chevron + light center highlight) rendered at `16×16 px` inside the top-left status strip (`x = 52..236, y = 6..30`) alongside BT status and phone battery %.
   - **Palette, Border & Card Harmony with Phone UI (`Theme.kt`):**
     - Align all TFT surfaces/borders to the exact `XMAX Ride` dark palette (`#090C10` canvas, `#0F141D` card fill, `#162032` elevated badge/pill surface, `#1E293B` card outline, `#102A47` focused fill + `#2997FF` focus border + `3 px` Yamaha Blue left accent bar on focused cards).
     - Refine action pills (`▲ ABRIR` / `▲ MAPA` / `▲ PRÓX` / `▼ PLAY` / `▼▼ MENU`) for crisp sunlight legibility.
   - **Dedicated `LIVE_MAP` Transition Deck (`drawLiveMapStartingDeck`):**
     - When `state.deckMode == XmaxDeckMode.LIVE_MAP` (shown during the 1–3 s map startup before frames arrive), replace the misleading `drawLauncherDeck()` on the right column with 3 clean control-legend tiles showing the active Live Map handlebar controls (`▲ Próxima`, `▼ Play / Pausar`, `▼▼ Voltar ao Menu`). Eliminates the visual illusion of a frozen Launcher menu and teaches the rider the new in-map media shortcuts at a glance.
   - **Mandatory HMI Review Gate (`xmax-hmi-ux`):**
     1. Zero duplicated left-LCD gauges (no speed, clock, ODO, fuel).
     2. All readable content and borders stay strictly inside `x >= 52 px` and `y <= 186 px`.
     3. Vertical 1:1 natural mapping with ▲/▼ arrows preserved.
     4. Unmistakable state transitions (dedicated `LIVE_MAP` transition deck, amber timeout takeover, `svc=3` media flash).
     5. Encoded `480×234` JPEG at quality `45` stays within **`≤ 6–7 KB/frame`** (verified via unit test & `XmaxPreviewScreen` badge).

---

## Out of Scope
- Modifying `iosApp/` or SDL USB code (`androidApp/.../sdl/`).
- Changing `applicationId = "app.pillion"` or Kotlin package namespaces (`app.pillion.*`).
- Force-deleting existing ADB keys on app launch (existing pairing stays intact).
- Adding new navigation apps beyond Google Maps & Waze, or building an embedded offline vector map engine.
- Modifying upstream Bluetooth RFCOMM framing or `MirrorEngine` stop-and-wait handshake.

---

## Exact Files to Touch
- **Shared Core & Localization (`:composeApp`):**
  - `composeApp/src/commonMain/kotlin/app/pillion/core/DashFrameGate.kt` (add `APP_DETACHED_MARKER = -2`)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/DashSetup.kt` (add default `ensureNotificationPermission()`)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` (PT-BR & EN strings for `LIVE_MAP` timeout warning, `svc=3` media flashes, and `LIVE_MAP` transition deck labels)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` (`450 ms` `▼▼` window, `LIVE_MAP` Spotify `▲` Next / `▼` Play-Pause debounce / `▼▼` cancel+exit, transient `roadBarText` media flash, `onLiveMapStartTimeout()`)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/DashOnboarding.kt` (invoke `dash.ensureNotificationPermission()` upon entering setup before Step 3)
- **Android Host, `DashServer` & Renderer (`:androidApp`):**
  - `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` (split upfront vs assistant `POST_NOTIFICATIONS` request)
  - `androidApp/src/main/kotlin/app/pillion/android/AndroidDashSetup.kt` (implement `ensureNotificationPermission()`)
  - `androidApp/src/main/kotlin/app/pillion/android/PillionAdb.kt` (`"XMAX Ride"` device name & `CN=XMAX Ride`, zero-disruption lazy rotation on explicit `pairDevice`)
  - `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt` (demote previous package before switching apps, fullscreen/anti-PiP windowing + bring-to-front on `relocateApp`, re-publish `latestSeq++` on same-app static re-promote, detect task detached to Display 0 / closed in `keepAlive` and emit `APP_DETACHED_MARKER`)
  - `androidApp/src/main/kotlin/app/pillion/android/DashStreamScreenSource.kt` (handle `APP_DETACHED_MARKER` -> clear `latest` & invoke `onAppDetached`)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxHybridScreenSource.kt` (wire `onAppDetached` -> `controller.onLiveMapClosed()`, add `6 s` `STARTUP_TIMEOUT_MS` -> `controller.onLiveMapStartTimeout()`)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt` (mini Horizon Crest logo in status strip, harmonized `XMAX Ride` palette/borders/left focus accent bar, dedicated `drawLiveMapStartingDeck` for `XmaxDeckMode.LIVE_MAP`)
- **Tests & Docs:**
  - `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxDashControllerTest.kt` (unit tests for `LIVE_MAP` Spotify `▲`/`▼`/`▼▼` debounce+cancel, paused-track resume, `svc=3` transient flash, `onLiveMapStartTimeout()`, and `450 ms` double-tap window)
  - `androidApp/src/test/kotlin/app/pillion/android/XmaxDashRendererTest.kt` (or existing renderer test — verify `LIVE_MAP` transition deck, safe zones, and `480×234` JPEG byte budget)
  - `docs/xmax-dash/ARCHITECTURE.md` (sync updated seams & behaviors)

---

## Observable Acceptance Criteria
1. **Zero frozen menu after Maps open/exit:** Re-opening Google Maps when static immediately displays the live frame (via `latestSeq++`), and if a live frame ever fails to arrive within `6 s`, the cockpit automatically exits `LIVE_MAP` back to `LAUNCHER` with an amber warning instead of freezing `▼`.
2. **No misleading menu during `LIVE_MAP` startup:** While Maps/Waze is initializing (`deckMode == LIVE_MAP`), the TFT right column displays the 3-tile Live Map controls legend (`▲ Próxima` / `▼ Play-Pausar` / `▼▼ Menu`), never the interactive Launcher list.
3. **Single-app VirtualDisplay & anti-PiP promotion:** Switching Google Maps ↔ Waze cleanly returns the previous app to Display `0` first (never stacking two nav tasks on the VirtualDisplay), and promoting an actively navigating Google Maps forces fullscreen layout instead of a bottom-right PiP crop.
4. **Detached-to-phone auto-return:** Opening Google Maps on the unlocked phone while it was projected on the bike triggers `APP_DETACHED_MARKER` within `≤ 3 s` and cleanly returns the TFT to `LAUNCHER` (with live TBT), so pressing `▲` once brings the new route back onto the TFT cleanly.
5. **In-map Spotify controls:** While viewing Google Maps or Waze in `LIVE_MAP` with Spotify playing **or** paused (`nowPlaying != null`):
   - `▲` skips to Next Track immediately and flashes `">> Próxima faixa"` / `">> Next track"` on `svc=3`.
   - Single `▼` (after `450 ms`) toggles Play/Pause (resuming if paused!) and flashes `"> Tocando"` / `"|| Pausado"` (`"> Playing"` / `"|| Paused"`) on `svc=3`, without hiding the map.
   - Rapid `▼▼` (`≤ 450 ms`) cancels pending Play/Pause and returns immediately to `LAUNCHER`.
6. **Upfront notifications & ADB `"XMAX Ride"`:** Entering *Configurar Mapa Real* immediately prompts for `POST_NOTIFICATIONS` before Developer Settings opens; existing S23 ADB pairing keeps working without re-pairing, while any new pairing registers as **`XMAX Ride`** in Android Wireless Debugging.
7. **TFT Visual Unification & JPEG Budget:** `XmaxDashRenderer` renders the mini Horizon Crest emblem and harmonized `XMAX Ride` surfaces strictly inside `x >= 52 px` and `y <= 186 px`, with `480×234` JPEG output verified `≤ 7 KB/frame` and all unit tests green.

---

## Verification Steps
1. Run `:composeApp` unit tests: `./gradlew :composeApp:testAndroidHostTest` (covering `XmaxDashControllerTest`, `DashFrameGateTest`, `AppStrings`, etc.).
2. Run `:androidApp` unit tests & debug compile: `./gradlew :androidApp:testDebugUnitTest :androidApp:assembleDebug`.
3. Visual WYSIWYG verification on phone via **Simulador TFT**: inspect Launcher, Spotify Deck, and `LIVE_MAP` transition deck, checking Horizon Crest clarity, safe-zone clearance, and JPEG KB/frame badge (`≤ 7 KB`).
4. Real bike verification on Yamaha XMAX 300 (2026) + Samsung S23:
   - Open Google Maps → exit `▼▼` → immediately navigate menu with `▼` → re-open Maps (verify zero freeze).
   - Trace a route on Maps while unlocked → verify TFT returns to Menu cleanly → press `▲` on Maps → verify fullscreen live route (zero bottom-right offset).
   - Switch Google Maps → Waze → verify clean single-app handoff with zero crash/reboot.
   - Play/pause & skip Spotify (`▲` / `▼` / `▼▼`) directly over live Waze/Maps and verify `svc=3` bottom bar feedback.
   - Record real observations in `docs/xmax-dash/XMAX_NOTES.md`.
