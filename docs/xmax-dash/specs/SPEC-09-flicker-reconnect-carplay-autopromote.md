# SPEC-09 — Live Map Flicker Mitigation, Auto-Reconnect on Bike Off, Instant `▼▼` Exit & CarPlay Auto-Promote

## Objective
Eliminate the four highest-impact daily-riding friction points identified in the 2026-12-19 Yamaha XMAX 300 (2026) field test (`logcat.txt` forensic analysis) — **without sacrificing image quality or sharpness**:
1. **Eliminate / drastically reduce TFT dark micro-blinks in active Live Map** (Google Maps & Waze with active route) while keeping `Scale22 (1056×528 @ 160 dpi)` and JPEG quality `45` (Menu) / `48` (Live Map) untouched.
2. **Fix stuck "Connected" state after turning off the bike** (`svc=56` followed by `ACL_DISCONNECTED`) so `XMAX Ride` transitions cleanly to `Connecting` and auto-reconnects when the rider returns to the bike.
3. **Make `▼▼` (exit Live Map to Menu) work reliably on the 1st attempt** by dispatching `svc=14(ZOOM)` control replies immediately (`~1–5 ms`) instead of blocking `87–280 ms` behind an in-flight `IMAGE_ACK`.
4. **Add CarPlay-style Auto-Promote on pocket lock (`ACTION_SCREEN_OFF`)** so tracing a route in Google Maps or Waze on the phone and locking the phone automatically opens `LIVE_MAP` on the XMAX 300 TFT — without yanking the app off an unlocked phone screen or overriding a manual `▼▼` exit.
5. **Add Smart Busy-Channel Hint on RFCOMM Contention (`Connecting` state)** so when another app (e.g., Garmin StreetCross in background) holds the Yamaha CCU's single SPP slot (`channel=1`, rejecting connections in `< 800 ms`), the phone UI surfaces a clear, honest, reassuring PT-BR/EN hint with a 1-tap shortcut to *App Info* (reassuring the rider that *Force Stop* only frees the link now and does not disable or uninstall the other app for future use).

---

## Verified Field Evidence (2026-12-19 Ride & Comparative Test)
- **Garmin StreetCross comparison:** Official Garmin StreetCross showed **zero** TFT dark blinks on the same Yamaha XMAX 300 (2026) — confirming the blinks are software-fixable.
- **Blinks correlate 1:1 with CCU decoder saturation (`0 ms` inter-frame gap):**
  - Menu (`2–3 fps`, `9 KB/frame`, `skippedStatic=46–77/s`): **no blinks**.
  - Google Maps **without** route (`2–3 fps`, `10 KB/frame`, `skippedStatic=42–77/s`): **no blinks**.
  - Waze **with** route (`8–10 fps`, `12 KB/frame`, `skippedStatic=0`, **zero** `svc=3` frames): **blinks** (ruling out `svc=3` as cause).
  - Google Maps **with** route (`7–9 fps`, `14 KB/frame`, `skippedStatic=0`): **blinks**.
  - Because `XMAX_MAX_FPS = 10` (`minIntervalMs = 100 ms`) is shorter than the `120–280 ms` ACK cycle of a `12–14 KB` JPEG, `MirrorEngine` slammed the next frame onto RFCOMM `0 ms` after `IMAGE_ACK`.
- **Stuck "Connected" after parking (observed 2×: `11:30:46→11:30:51` and `11:50:52→11:50:57`):**
  - Turning off ignition emits `svc=56 (APP_STOP_CONTENT_UPDATE_REQUEST)` (`contentStreamingAllowed = false`), then `ACL_DISCONNECTED` 5 s later.
  - The `receiver` coroutine closes `incomingFrames`/`outboundControl`/`controlSignal` and exits, but the sender loop stays trapped forever in `if (!contentStreamingAllowed) continue` and never triggers reconnect.
- **Two attempts needed for `▼▼` in `LIVE_MAP` (observed 3/3 times: `14:05:59`, `14:08:02`, `14:11:36`):**
  - The 1st `▼` waited `87–119 ms` for `svc=14(ZOOM)` behind `awaitImageAck()`, so the Yamaha CCU gated and swallowed the 2nd fast `▼` press.
- **Note on SPEC-08 hotfix:** The tested APK on S23 was pre-hotfix (`title=Waze text=Ativo. Toque para abrir.` still parsed and `svc=14` dropped twice). Rebuilding after SPEC-09 delivers both the SPEC-08 hotfix and all SPEC-09 fixes together.

---

## In Scope

### 1. Live Map Micro-Blink Mitigation (Zero Quality Loss)
1. **Post-ACK CCU Breathing Room & Smooth Map Pacing (`MirrorEngine.kt`, `CaptureService.kt`):**
   - Add an optional `minInterFrameGapMs: Long = 0L` constructor parameter to `MirrorEngine` (default `0L`, preserving upstream `CastMode.MIRROR` / `CastMode.DASH` behavior and all existing tests).
   - Track `lastAckAt = nowMs()` upon every received `IMAGE_ACK`. Before sending the next non-forced frame, enforce **both** `minIntervalMs` (from `lastSend`) **and** `minInterFrameGapMs` (from `lastAckAt`), so even when an `IMAGE_ACK` takes `150–280 ms`, the Yamaha `006-B3952-03` CCU always receives guaranteed idle decode/VSYNC breathing room before the next `12–14 KB` JPEG arrives.
   - In `CaptureService.startXmaxDashSession()`:
     - Keep JPEG quality and geometry **strictly unchanged** (`XmaxDashRenderer.DEFAULT_JPEG_QUALITY = 45`, `XMAX_LIVE_MAP_QUALITY = 48`, `DashResolution.Scale22` `1056×528 @ 160 dpi`).
     - Set `XMAX_MAX_FPS = 5` (down from `10`) and `XMAX_POST_ACK_GAP_MS = 65L` (~4–5 smooth FPS on active routes with guaranteed `≥ 65 ms` post-ACK rest, `0 ms` wait on Menu `▲`/`▼` interactions because static hold already waited `> 65 ms`).
   - Extend `MirrorEngine`'s 1-second session log line to track `frameKbMin` and `frameKbMax` across all sent frames in the window (printing `(min=X max=Y)` whenever `frameKbMin != frameKbMax`) so any single transient small/dark frame is immediately exposed in field diagnostics.
2. **Transient OpenGL Dark-Frame Shield (`DashServer.kt`):**
   - Inside `DashServer.onImage()`, once a non-empty frame (`> TRANSIENT_EMPTY_FRAME_MAX_BYTES`, `1800 B`) has been encoded in the current promotion:
     - If an isolated `≤ 1800 B` frame arrives from `ImageReader` (e.g., an OpenGL ES buffer swap during active 3D Waze/Maps navigation), suppress the first `2` consecutive empty captures (retaining the previous valid `latestJpeg` without advancing `latestSeq`) and log once when suppressed.
     - Only publish `≤ 1800 B` frames once `≥ 3` consecutive captures are empty, preserving `XmaxHybridScreenSource`'s `≥ 1.5 s` empty-black auto-return when an app is force-closed.
     - Reset `hadNonEmptyFrame` and `consecutiveEmptyFrames` on `promoteApp()` and `demoteApp()`.

### 2. Automatic Reconnect After Bike Ignition Off (`svc=56` + `ACL_DISCONNECTED`)
- In `MirrorEngine.streamLoop()`:
  - Track `@Volatile var receiverFailure: Throwable? = null` and `@Volatile var receiverEnded = false`.
  - In `receiver`'s `catch (t: Throwable)`, store `receiverFailure = t` (if `running`); in `finally`, set `receiverEnded = true` and close `incomingFrames` and `outboundControl`.
  - Add a clean check `if (receiverEnded && running) throw (receiverFailure ?: IllegalStateException("RFCOMM receiver closed"))` at the top of the sender loop and inside all wait branches (`!contentStreamingAllowed` `svc=56` pause, `screen.latestFrame() == null`, and static-frame hold).
  - Guarantees that whenever the Yamaha CCU disconnects Bluetooth (`ACL_DISCONNECTED`) while paused by `svc=56` or idle, `streamLoop` exits within `≤ 15 ms`, transitions `_state` to `MirrorState.Connecting`, closes the dead socket, and auto-reconnects cleanly when the rider turns the bike back on.

### 3. Instant `svc=14(ZOOM)` Control Dispatch (1st-Attempt `▼▼` Exit in `LIVE_MAP`)
- In `MirrorEngine.kt`:
  - Introduce a KMP-safe `writeMutex = Mutex()` (`kotlinx.coroutines.sync.Mutex`) guarding all `channel.write(...)` calls so complete NaviLite frames (`"nAl@"` header + CRC + payload) are written atomically and can never interleave bytes on RFCOMM.
  - Replace the sender-bound `outboundControl` polling/draining with a dedicated `controlWriter` coroutine inside `streamLoop()` (running on `ioDispatcher`) consuming a bounded `Channel<OutboundCommand>` (`SendControl(frame)` and `FlushAndForceImage`).
  - `receiver` stays non-blocking on reads (enqueueing `SendControl` replies and `FlushAndForceImage` for `svc=55` via `trySend` — preserving the exact `svc=55` invariant that `NAV_STATUS`/`GPS`/`APP_SETTING`/`ZOOM`/`ROAD` flush onto RFCOMM *before* `forceResendFrame = true`).
  - Because `sendImage()` releases `writeMutex` immediately after `channel.write()` (`< 2 ms`) and does **not** hold it during `awaitImageAck()` (`120–280 ms`), `controlWriter` flushes `svc=14(ZOOM)` in **`~1–5 ms`** even during active `LIVE_MAP` streaming — unlocking the Yamaha CCU button gate fast enough for gloved `▼▼` to succeed on the **first attempt** while mathematically preventing any `withTimeoutOrNull` control drops.
  - If `controlWriter` encounters a write `Throwable`, store it (e.g. `writerFailure`), close `channel` to unblock `receiver`, and propagate cleanly to the reconnect loop.

### 4. CarPlay-Style Auto-Promote on Pocket Lock (`ACTION_SCREEN_OFF`)
1. **Track Active Navigation App Package (`XmaxMediaNotificationListener.kt`):**
   - Alongside `activeNavigation: StateFlow<XmaxNavGuidance?>` (which continues filtering out Waze's idle notification so `svc=3` and the Hero card stay clean for Spotify!), expose `activeNavAppPackage: StateFlow<String?>`:
     - Records `PKG_GOOGLE_MAPS` when Google Maps has a valid parsed `XmaxNavGuidance` notification.
     - Records `PKG_WAZE` when Waze has an active ongoing notification (`isOngoing == true`, even when its text is `"Ativo. Toque para abrir."`).
     - Preserves most-recently-posted order (so if Google Maps is actively navigating, it takes precedence; when a nav notification is removed, falls back to any remaining active nav package or `null`).
2. **Respect Rider Manual Exit (`XmaxDashController.kt`):**
   - Add `autoEnterLiveMap(appId: XmaxAppId): Boolean` to `XmaxDashController`:
     - Only succeeds when `deckMode == XmaxDeckMode.LAUNCHER` and `liveMapReady == true` and the corresponding `XmaxMenuItem` is installed.
     - Focuses that `appId` in `LAUNCHER`, transitions `deckMode` to `XmaxDeckMode.LIVE_MAP`, sets `activeLiveMapApp = appId`, and sets the existing localized opening feedback (`tftLiveMapOpeningSubtitle` — zero new raw UI strings).
   - Expose a clean callback or read-only counter/flag (`lastManualLiveMapExitAtMs` / `onManualLiveMapExit`) so `CaptureService` knows when the rider explicitly pressed `▼▼` or `svc=49` to leave `LIVE_MAP`.
3. **Auto-Promote Trigger on Lock (`CaptureService.kt`):**
   - Maintain a session-scoped `suppressAutoPromote: Boolean = false` flag in `CaptureService`:
     - Set `suppressAutoPromote = true` when the rider manually exits `LIVE_MAP` (`▼▼` / `svc=49`).
     - Reset `suppressAutoPromote = false` on `ACTION_USER_PRESENT` (rider unlocked phone — e.g. to check/change route), when `activeNavAppPackage` transitions to a new non-null package, or on session start.
   - Inside `registerXmaxScreenReceiver` on `Intent.ACTION_SCREEN_OFF`:
     - Existing behavior preserved: if `hybrid.currentPromotedComponent() != null`, re-promote for pocket blank-panel or demote on power press as before.
     - **New CarPlay behavior:** if `hybrid.currentPromotedComponent() == null` AND `dashHelperActive` AND `!suppressAutoPromote` AND `controller.state.value.deckMode == XmaxDeckMode.LAUNCHER`:
       - Read `activePkg = XmaxMediaNotificationListener.activeNavAppPackage.value`.
       - Map `PKG_GOOGLE_MAPS → XmaxAppId.GOOGLE_MAPS`, `PKG_WAZE → XmaxAppId.WAZE`, resolve launch component via `PackageManager`.
       - If valid and `controller.autoEnterLiveMap(appId)` returns `true`, promote via `hybrid.promoteLiveMap(component, keepPanel = false)` with `xmaxPanelBlanked = true`, `dashPromotedAtMs = now`, and keyguard settle check — seamlessly projecting the active route onto the XMAX 300 TFT the moment the phone locks into the rider's pocket.
       - Never fires while the phone is unlocked (never yanks Maps/Waze off the rider's hand), and never hijacks `SPOTIFY_DECK`.

### 5. Smart Busy-Channel Detection & Reassuring 1-Tap Shortcut
1. **Fast-Rejection Detection (`MirrorEngine.kt`, `MirrorState.kt`):**
   - Measure `openMs = nowMs() - connectStartedAt` when `channel.open()` throws during `retryInitialConnection` (or reconnect).
   - Count consecutive fast failures (`openMs < FAST_REJECT_THRESHOLD_MS = 800L`), resetting to `0` on any slow timeout (`>= 800 ms`, typical ~5 s bike-off page timeout) or successful connect.
   - Expose `val channelBusyHint: StateFlow<Boolean>` on `MirrorEngine` (and mirror it on `CaptureService.channelBusyHint`), setting it to `true` once `consecutiveFastRejects >= 3` and resetting to `false` on connect or `stop()`. Keeping `MirrorState.Connecting` as `data object` avoids breaking any existing `when (state)` exhaustiveness across Android & iOS!
2. **Localized, Honest & Reassuring UI Card (`AppStrings.kt`, `HomeScreen.kt`, `App.kt`, `MainActivity.kt`):**
   - Add mandatory PT-BR & EN strings to `Strings` (`StringsPtBr` & `StringsEn`):
     - Honest wording: *"Canal da XMAX ocupado? Outro app (como o Garmin StreetCross) pode estar conectado em segundo plano. Toque em **Forçar parada** para liberar o painel agora — você pode voltar a usar esse app normalmente quando quiser."* (and EN equivalent).
   - Detect via `PackageManager.getLaunchIntentForPackage("com.garmin.android.apps.streetcross") != null` (already covered by existing `<queries>` launcher intent in `AndroidManifest.xml`):
     - If installed: button opens `Settings.ACTION_APPLICATION_DETAILS_SETTINGS` for `package:com.garmin.android.apps.streetcross` directly.
     - Otherwise: button opens `Settings.ACTION_APPLICATION_SETTINGS`.
   - `MirrorEngine` keeps retrying in the background so returning after *Force Stop* connects automatically.

### 6. Localization Compliance & Docs Sync
- **Mandatory PT-BR & EN Localization:** All new busy-channel UI strings are added to `AppStrings.kt` (`Strings`, `StringsPtBr`, `StringsEn`); zero hardcoded raw strings.
- Record the verified 2026-12-19 field test findings in `docs/xmax-dash/XMAX_NOTES.md` and sync updated seams in `docs/xmax-dash/ARCHITECTURE.md`.

---

## Out of Scope
- Modifying `iosApp/` or SDL USB code (`androidApp/.../sdl/`).
- Lowering JPEG quality (`45` Menu / `48` Live Map) or shrinking `Scale22 (1056×528 @ 160 dpi)`.
- Changing the TFT visual layout (`XmaxDashRenderer.kt`) or adding new screens/settings toggles.
- Auto-promoting a map app while the phone screen is still unlocked (intentionally avoided so the phone stays usable while typing a destination).
- Parsing Waze's non-existent Android TBT maneuvers (verified from 16 min of real driving that Waze does not publish street/turn text in Android notifications).

---

## Exact Files to Touch
- **Shared Core & UI (`:composeApp`):**
  - `composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt` (`minInterFrameGapMs` post-ACK pacing, `minKb/maxKb` telemetry, `receiverEnded`/`receiverFailure` disconnect propagation during `svc=56`/static hold, `writeMutex` + `controlWriter` coroutine for instant `svc=14(ZOOM)` & ordered `svc=55` flush, `channelBusyHint: StateFlow<Boolean>` after ≥ 3 fast `< 800 ms` RFCOMM rejections)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` (`autoEnterLiveMap(appId)` + manual `LIVE_MAP` exit hook `onManualLiveMapExit`)
  - `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` (PT-BR & EN strings for busy-channel hint card and 1-tap button)
  - `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt` & `App.kt` (render contextual amber busy-channel hint card under `MirrorState.Connecting` when `channelBusyHint == true`)
- **Android Host & `DashServer` (`:androidApp`):**
  - `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` (detect StreetCross install status + wire `channelBusyHint` and 1-tap `openBusyChannelAppSettings` callback)
  - `androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt` (`activeNavAppPackage: StateFlow<String?>` tracking Google Maps parsed nav + Waze ongoing nav without polluting `activeNavigation`)
  - `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` (`XMAX_MAX_FPS = 5`, `XMAX_POST_ACK_GAP_MS = 65L`, wire `minInterFrameGapMs`, expose `channelBusyHint`, `suppressAutoPromote` lifecycle, CarPlay auto-promote on `ACTION_SCREEN_OFF`)
  - `androidApp/src/main/kotlin/app/pillion/server/DashServer.kt` (transient `≤ 1800 B` dark-frame suppression for up to 2 consecutive captures once active frames have flowed)
- **Unit Tests:**
  - `composeApp/src/commonTest/kotlin/app/pillion/DashControlResponderTest.kt` (new tests: `svc=56` pause + RFCOMM disconnect exits `streamLoop` to reconnect; `svc=14(ZOOM)` flushes immediately while `awaitImageAck()` is blocked; `minInterFrameGapMs` enforces post-ACK breathing room; `svc=55` replies still flush before forced JPEG repaint; `channelBusyHint` triggers after 3 fast rejections and clears on connect)
  - `composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt` (new tests: `autoEnterLiveMap` transitions `LAUNCHER → LIVE_MAP`, respects `SPOTIFY_DECK` & `!liveMapReady`, triggers `onManualLiveMapExit` on `▼▼`/`svc=49`)
- **Documentation:**
  - `docs/xmax-dash/XMAX_NOTES.md` (record 2026-12-19 forensic findings & SPEC-09 experiment hypotheses)
  - `docs/xmax-dash/ARCHITECTURE.md` (sync updated seams/parameters)

---

## Observable Acceptance Criteria
1. **Flicker mitigation & sharpness preserved:**
   - Menu JPEG quality stays `45` and Live Map stays `Scale22 (1056×528 @ 160 dpi)` quality `48`.
   - During active route streaming, `MirrorEngine` enforces `≥ 65 ms` post-ACK breathing room (`~4–5 fps`), `DashServer` suppresses isolated 1–2 frame `≤ 1800 B` OpenGL dark swaps without breaking `≥ 1.5 s` force-close auto-return, and `session:` logs report `min/max` KB when frame size varies.
2. **Automatic reconnect after bike off:**
   - Unit test proves that receiving `svc=56` followed by channel read failure causes `MirrorEngine` to exit `streamLoop`, emit `MirrorState.Connecting`, and reconnect automatically when the transport accepts again.
   - On the XMAX 300: turning the ignition off and back on reconnects automatically without touching Stop/Start Cockpit.
3. **1st-attempt `▼▼` exit in `LIVE_MAP`:**
   - Unit test proves `dash-out: svc=14(ZOOM)` is written to `ByteChannel` *before* an in-flight `IMAGE_ACK` returns (while `awaitImageAck` is suspended), with zero frame byte interleaving.
   - On the XMAX 300: `svc=14(ZOOM)` latency during active Live Map drops from `87–119 ms` to `< 15 ms`, enabling 1st-attempt `▼▼` exit to `LAUNCHER`.
4. **CarPlay auto-promote on pocket lock:**
   - Tracing a route in Google Maps or opening Waze while `XMAX Ride` is in `LAUNCHER` does **not** hijack the unlocked phone screen; locking the phone (`ACTION_SCREEN_OFF`) automatically enters `LIVE_MAP` and projects the active map onto the TFT.
   - If the rider manually exits `LIVE_MAP` with `▼▼` (or is in `SPOTIFY_DECK`), auto-promote stays suppressed until the rider next unlocks the phone or starts a different nav app.
5. **All unit tests pass** (`./gradlew :composeApp:testAndroidHostTest :androidApp:compileDebugKotlin`).

---

## Verification Steps
1. Run `./gradlew :composeApp:testAndroidHostTest` — confirm all existing + new `MirrorEngineControlTest` and `XmaxDashControllerTest` cases pass.
2. Run `./gradlew :androidApp:compileDebugKotlin` (or `:androidApp:assembleDebug`) — confirm clean Android build with zero warnings/errors.
3. Field verification on Yamaha XMAX 300 (2026) + Samsung Galaxy S23 (install fresh debug APK!):
   - Verify SPEC-08 hotfix is active (Waze idle notification no longer overwrites Spotify track on `svc=3`; zero dropped `svc=14`).
   - Run Google Maps (with active route) and Waze (with active route) for 2+ min each and observe whether dark micro-blinks are eliminated or reduced, checking `min/max KB` in exported logs.
   - Test `▼▼` exit from both Waze and Google Maps on the **first** try.
   - Turn bike ignition OFF for 15 s (confirm app switches to `Aguardando XMAX...`), turn ignition ON, and confirm automatic reconnection without touching the phone.
   - Trace a route in Google Maps on unlocked S23 while TFT is on Menu → press Power to lock phone → confirm XMAX TFT automatically opens Google Maps live route.
