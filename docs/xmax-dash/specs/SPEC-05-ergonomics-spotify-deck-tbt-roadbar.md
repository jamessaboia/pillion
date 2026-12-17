# SPEC-05 — Glove-Friendly Handlebar Ergonomics, Full Spotify Deck, Screen-Off Maps TBT & Native `svc=3` Bottom Bar

- **Status:** Implemented (JVM tests + Android debug APK verified; ready for bike field test)
- **Date:** 2026-12-17
- **Target Bike:** Yamaha XMAX 300 (2026) — NaviLite RFCOMM (`006-B3952-03`, `480×234`, `MODEL_IXWW22`)
- **Modules:** `:composeApp`, `:androidApp` (`iosApp/` and `androidApp/.../sdl/` untouched)
- **Baseline:** SPEC-04 validated on bike (Coolwalk `480×234` layout, `50 px` left + `46 px` bottom physical safe gutters, live Spotify Now Playing + Play/Pause, phone battery %, screen-off RFCOMM stability)

---

## 1. Objective

Turn the validated SPEC-04 XMAX Dash cockpit into a genuinely highway-ready, glove-friendly riding dashboard by solving four field-validated gaps in one cohesive increment:

1. **Glove-Friendly Handlebar Confirmation (Zero Scroll Collisions):** Replace `DOUBLE_UP (▲▲)` (`650 ms`), which caused accidental confirmations when stepping up rapidly, with an alternating **Rock Confirm (`▲` then `▼` within `450 ms`)** gesture that has **zero collision** with rapid `▲▲▲` / `▼▼▼` scrolling, while preserving Yamaha native **Select (`svc=49`)** confirmation and adding inter-press cadence logging (`dtMs`) to probe whether holding `▲`/`▼` triggers CCU auto-repeat.
2. **Full Spotify Controls Deck (Screen-Off):** Confirming **Spotify** opens a dedicated 4-card vertical control deck (**Play/Pause**, **Next Track**, **Prev Track**, **Back**) driven over local Android `MediaSessionManager` so the rider can skip/rewind/pause tracks with gloves and the phone locked in a pocket.
3. **Google Maps Turn-by-Turn (TBT) with Screen Off:** Extend the already-granted `XmaxMediaNotificationListener` to parse active Google Maps ongoing navigation notifications (PT-BR & EN) into a glanceable high-contrast **TBT Hero Card** (vector maneuver arrow, large distance readout, street/instruction, ETA) while the phone stays locked in the pocket.
4. **Repurpose Native Bottom `"Estrada"` Bar (`CUR_ROAD_NAME_UPDATE svc=3`):** Stream dynamic UTF-8 text (≤ 64 bytes) over the existing single-writer `outboundControl` channel in `MirrorEngine`, prioritizing **Active Maps TBT** → **Spotify Now Playing** → **`"XMAX Dash"`**, eliminating the permanent `"Estrada"` placeholder at zero JPEG cost.

---

## 2. Specialist HMI Rationale (Handlebar Ergonomics on Highway with Gloves)

Physical XMAX 300 constraints verified in `docs/xmax-dash/XMAX_NOTES.md`:
- Only **Up (`svc=51`)** and **Down (`svc=52`)** reach the app without leaving the live TFT canvas.
- The CCU emits semantic requests rather than raw `KEY_DOWN`/`KEY_UP` events, so hold duration cannot be measured unless the CCU itself auto-repeats frames while held (untested; SPEC-05 logs `dtMs` to test this).
- **Select** opens Yamaha's native cluster menu (`svc=56`), returning `svc=49` (*"Parar navegação"*) or `53`/`54`/`48`/`50` only after confirming inside Yamaha's menu.

Why **Rock Confirm (`▲ → ▼` ≤ `450 ms`) + Native Select (`svc=49`)** is optimal for gloved highway riding:
- **Zero scroll false positives:** Pressing `▲` repeatedly (`▲, ▲, ▲`) or `▼` repeatedly (`▼, ▼, ▼`) *never* triggers confirmation regardless of speed or road bumps.
- **Natural index self-restoration:** Pressing `▲` moves focus up 1 slot; rocking `▼` within `450 ms` steps focus *right back onto the original item* and confirms it — zero visual jump confusion.
- **Glove-safe yet overshoot-safe window (`450 ms`):** Intentional pre-planned `▲→▼` thumb rocks execute in ~`150–380 ms` even with riding gloves, whereas reactive "oops I overshot" visual corrections take `> 550 ms` and simply step back down without confirming.
- **One-rock highway track skipping:** Inside the Spotify Deck, the rider can park focus on **Next Track** so skipping any track on the highway is a single blind `▲→▼` thumb rock.
- **Native Select preserved & testable:** `svc=49` remains wired as secondary confirmation so we can still verify real Select-menu behavior on the bike.

---

## 3. Scope

### In Scope
- **Handlebar state machine (`XmaxDashController`):**
  - Replace `DOUBLE_UP (51+51)` with **Rock Confirm (`51` followed by `52` within `450 ms`)** (`SOURCE_ROCK_CONFIRM`, badge `▲▼`).
  - Keep `svc=49` (`SOURCE_SELECT_49`, badge `SEL`) as secondary confirmation and `48/50/53/54` as diagnostic Hero flashes.
  - Add inter-press cadence logging (`xmax-dash: input svc=<51|52> dtMs=<ms>`) to measure real bike button timing and test whether holding `▲`/`▼` emits repeated frames.
  - Add two-mode deck navigation (`XmaxDeckMode.LAUNCHER` and `XmaxDeckMode.SPOTIFY_DECK`) with safe circular focus per deck.
- **Full Spotify controls (`XmaxMediaSessionBridge` + `AndroidXmaxActionExecutor`):**
  - Add `skipToNext()` and `skipToPrevious()` using `MediaController.transportControls` with `KEYCODE_MEDIA_NEXT` / `KEYCODE_MEDIA_PREVIOUS` `AudioManager` fallbacks.
  - Entering Spotify from Launcher switches to `SPOTIFY_DECK` (`Play/Pause`, `Next Track`, `Prev Track`, `Back`), defaulting focus to `Play/Pause` (`index = 0`).
  - Executing Play/Pause, Next, or Previous flashes a full-card confirmation Hero and keeps focus in `SPOTIFY_DECK`; executing `Back` returns to `LAUNCHER` with focus on `Spotify`.
- **Google Maps Turn-by-Turn (`XmaxNavParser` + `XmaxMediaNotificationListener`):**
  - Pure KMP `XmaxNavParser` parsing PT-BR and EN Maps notification strings into `XmaxNavGuidance(distance, instruction, roadName, eta, maneuver: XmaxManeuverIcon)` while filtering out non-navigation Maps notifications.
  - Extend `XmaxMediaNotificationListener` (`onListenerConnected`, `onNotificationPosted`, `onNotificationRemoved`) to observe `com.google.android.apps.maps`, extract `Notification.extras` (`EXTRA_TITLE`, `EXTRA_TEXT`, `EXTRA_SUB_TEXT`, `EXTRA_BIG_TEXT`, `EXTRA_INFO_TEXT`) plus a guarded `runCatching` `RemoteViews` text fallback, emit deduplicated `Logger.d("xmax-dash: nav-notif ...")` diagnostics, and expose `StateFlow<XmaxNavGuidance?>`.
  - Wire live `activeNavigation` into `CaptureService` (live bike stream) and `MainActivity` (WYSIWYG preview).
- **Dynamic native bottom bar (`CUR_ROAD_NAME_UPDATE svc=3`):**
  - Pure KMP `formatXmaxRoadBarText(state)` with priority: **Active Maps TBT** (`"<distance> · <road/instruction>"`) → **Spotify Playing** (`"<title> - <artist>"`) → **`"XMAX Dash"`**.
  - Pure KMP `DashControlResponder.roadNamePayload(text)`: strips control chars/newlines and non-BMP emojis, truncates safely on UTF-8 codepoint boundaries to `<= 64` bytes (no length prefix per `docs/PROTOCOL.md`).
  - Add optional `initialRoadName: String = ""` to `DashSetupProfile` (`UPSTREAM_DEFAULT` remains `""`; XMAX Dash uses `"XMAX Dash"`), include `ServiceType.ROAD` in `svc=55` content-start refresh when non-empty, and add optional `roadNameFlow: StateFlow<String>? = null` to `MirrorEngine` collected inside `streamLoop()` into the existing single-writer `outboundControl` channel.
- **Renderer & WYSIWYG Preview (`XmaxDashRenderer` + `XmaxPreviewScreen`):**
  - Render **TBT Hero Card** (bold geometric maneuver arrow, ≥ `22 px` distance, 2-line street/maneuver, ETA footer) in `LAUNCHER` mode when navigation is active; keep **Spotify Now Playing** visible in Hero when inside `SPOTIFY_DECK` so track changes are immediately legible.
  - Render 4-card compact `SPOTIFY_DECK` (`4 × 41 px + 3 × 5 px = 179 px`, `y = 6..185 <= 186 px`, primary labels `16 px` bold) strictly inside `x >= 52 px`, `y <= 186 px`, keeping `480×234` JPEG ≤ `5–6 KB/frame`.
  - Update `XmaxPreviewScreen` to display the live `svc=3` bottom bar text in the Yamaha native overlay guide, update handlebar instructions to `▲→▼ (≤450 ms)`, and add Google Maps TBT simulation chips (`Nav Off`, `Turn Right 350m`, `Roundabout 120m`).

### Out of Scope
- Waze Turn-by-Turn notification parsing (defer to a future spec after Google Maps TBT is field-validated on Android 16).
- Sending `NEXT_TURN_DIST_UPDATE (svc=4)` native Yamaha turn popups (requires isolated protocol validation so it doesn't obscure our `480×234` canvas unexpectedly).
- Embedded interactive map tile rendering / `DashServer` VirtualDisplay changes.
- Modifying `iosApp/`, `androidApp/.../sdl/`, or upstream `CastMode.MIRROR` / `CastMode.DASH` behavior.

---

## 4. Exact Files to Touch

### `:composeApp` (KMP shared core & preview UI)
1. **`composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt`** *(modify)*
   - Add `XmaxDeckMode` (`LAUNCHER`, `SPOTIFY_DECK`), `XmaxSpotifyAction` (`TOGGLE_PLAY_PAUSE`, `NEXT`, `PREVIOUS`, `BACK`), `XmaxManeuverIcon`, `XmaxNavGuidance`, and `XmaxDashState` fields (`deckMode`, `spotifySelectedIndex`, `navGuidance`, `pendingRockAnchor`, `pendingRockAtMs`).
   - Extend `XmaxActionExecutor` (or add default method/action sealed type) to support both launcher items and Spotify transport actions cleanly.
   - Add `formatXmaxRoadBarText(state: XmaxDashState): String` with priority TBT → Spotify Playing → `"XMAX Dash"`.
2. **`composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxNavParser.kt`** *(new)*
   - Pure KMP parser turning raw Maps notification strings (`title`, `text`, `subText`, `bigText`, `isOngoing`, `category`) into `XmaxNavGuidance?` (PT-BR & EN distance/maneuver/road/ETA extraction + non-nav filtering).
3. **`composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt`** *(modify)*
   - Replace `DOUBLE_UP` with **Rock Confirm (`▲` then `▼` ≤ `450 ms`)**, keep `svc=49` confirm and `48/50/53/54` diagnostic flashes, add `dtMs` cadence logging.
   - Manage `LAUNCHER` vs `SPOTIFY_DECK` navigation, `updateNavigation(guidance)`, `simulateNavigation(...)`, and expose `roadBarText: StateFlow<String>`.
4. **`composeApp/src/commonMain/kotlin/app/pillion/core/DashControlResponder.kt`** *(modify)*
   - Add `initialRoadName: String = ""` to `DashSetupProfile` (`UPSTREAM_DEFAULT` keeps `""`, `XMAX_PROBE` / XMAX Dash sets `"XMAX Dash"`).
   - Add `roadNamePayload(text: String): ByteArray` (UTF-8 safe truncation ≤ 64 bytes, strips control chars & non-BMP emojis).
   - Accept optional `roadNameProvider: () -> String = { profile.initialRoadName }` and include `ServiceType.ROAD` in `setupBurst` and `svc=55` refresh when non-empty.
5. **`composeApp/src/commonMain/kotlin/app/pillion/core/MirrorEngine.kt`** *(modify)*
   - Add optional constructor parameter `roadNameFlow: StateFlow<String>? = null` (default `null`).
   - Inside `streamLoop()`, when `roadNameFlow != null`, collect `distinctUntilChanged()` updates into the existing `outboundControl` channel as `ServiceType.ROAD` frames (cancelled in `finally`), and pass `{ roadNameFlow.value }` to `DashControlResponder`.
6. **`composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt`** *(modify)*
   - Thread `xmaxPreviewNavigation: StateFlow<XmaxNavGuidance?>` into `localPreviewController` and `XmaxPreviewScreen`.
7. **`composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt`** *(modify)*
   - Display live `formatXmaxRoadBarText(snapshot)` in the simulated 46 px bottom Yamaha bar.
   - Update simulator help text (`▲→▼ ≤450 ms` + `Select 49`) and add Google Maps TBT simulation chips (`Nav Off`, `Right 350m`, `Roundabout 120m`).

### `:androidApp` (Android runtime, notifications, renderer)
8. **`androidApp/src/main/kotlin/app/pillion/android/XmaxMediaNotificationListener.kt`** *(modify)*
   - Implement `onListenerConnected()`, `onNotificationPosted(sbn)`, `onNotificationRemoved(sbn)` for `com.google.android.apps.maps`, parsing via `XmaxNavParser` (with guarded `RemoteViews` fallback + deduplicated `nav-notif` diagnostic logging) and exposing `companion object { val activeNavigation: StateFlow<XmaxNavGuidance?> }`.
9. **`androidApp/src/main/kotlin/app/pillion/android/XmaxMediaSessionBridge.kt`** *(modify)*
   - Add `skipToNext(): XmaxActionOutcome` and `skipToPrevious(): XmaxActionOutcome` (via `transportControls` with `AudioManager` media key fallback), reusing permission & controller selection logic.
10. **`androidApp/src/main/kotlin/app/pillion/android/AndroidXmaxActionExecutor.kt`** *(modify)*
    - Route `XmaxSpotifyAction` (`TOGGLE_PLAY_PAUSE`, `NEXT`, `PREVIOUS`) to `XmaxMediaSessionBridge`; keep locked-safe Maps/Waze launch behavior.
11. **`androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt`** *(modify)*
    - Add **TBT Hero Card** renderer with crisp geometric vector maneuver arrows (`drawManeuverArrow`), large bold distance, 2-line street/instruction, and ETA footer.
    - Add 4-card **Spotify Controls Deck** (`4 × 41 px`, `y = 6..185`) with vector icons (`Play/Pause`, `Next`, `Prev`, `Back`).
    - Update hint glyphs from `▲▲` to `▲▼` and show `NAV` status on the Google Maps launcher tile when TBT is active.
12. **`androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt`** *(modify)*
    - Collect `XmaxMediaNotificationListener.activeNavigation` into `XmaxDashController.updateNavigation(...)` during `CastMode.XMAX_DASH`.
    - Pass `roadNameFlow = controller.roadBarText` and `setupProfile = DashSetupProfile.XMAX_PROBE.copy(initialRoadName = controller.roadBarText.value)` into `MirrorEngine` for `CastMode.XMAX_DASH` only.
13. **`androidApp/src/main/kotlin/app/pillion/MainActivity.kt`** *(modify)*
    - Pass `XmaxMediaNotificationListener.activeNavigation` into `App(...)` so `XmaxPreviewScreen` reflects real Google Maps notifications on the phone live.

### Tests & Documentation
14. **`composeApp/src/commonTest/kotlin/app/pillion/XmaxDashControllerTest.kt`** *(modify)*
    - Test Rock Confirm (`▲` then `▼` ≤ `450 ms`), no false confirmation on rapid `▲▲▲` or `▼▼▼`, no confirmation when `▼` arrives `> 450 ms` after `▲`, `svc=49` confirmation, `LAUNCHER` ↔ `SPOTIFY_DECK` transitions, Spotify `NEXT`/`PREVIOUS`/`TOGGLE_PLAY_PAUSE`/`BACK`, and `roadBarText` priority transitions.
15. **`composeApp/src/commonTest/kotlin/app/pillion/XmaxNavParserTest.kt`** *(new)*
    - Unit tests for PT-BR and EN Google Maps navigation notifications (distances, maneuver icons, street names, ETA, non-navigation alert filtering).
16. **`composeApp/src/commonTest/kotlin/app/pillion/DashControlResponderTest.kt`** *(modify)*
    - Test `roadNamePayload` (UTF-8 multi-byte safe truncation ≤ 64 bytes, control-char & emoji stripping), `setupBurst` with custom `initialRoadName`, and `svc=55` refresh emitting `ServiceType.ROAD` when non-empty while keeping `UPSTREAM_DEFAULT` unchanged.
17. **`composeApp/src/commonTest/kotlin/app/pillion/MirrorEngineTest.kt`** *(modify)*
    - Test dynamic `roadNameFlow` updates emitting serialized `ServiceType.ROAD (3)` frames during streaming without interleaving or breaking `IMAGE_ACK` stop-and-wait.
18. **`docs/xmax-dash/ARCHITECTURE.md`** *(modify)*
    - Sync new file (`XmaxNavParser.kt`) and updated seams (`MirrorEngine.roadNameFlow`, `XmaxMediaNotificationListener.activeNavigation`, `SPOTIFY_DECK`, Rock Confirm `▲▼`).

---

## 5. Observable Acceptance Criteria

### HMI Gate (`xmax-hmi-ux`)
- [ ] **Zero left-LCD duplication:** No speedometer, clock, ODO, or fuel rendered on the `480×234` canvas.
- [ ] **Safe zones strictly preserved:** All UI elements in both `LAUNCHER` and `SPOTIFY_DECK` (and TBT Hero Card) stay within `x = 52..472 px` and `y = 6..186 px`.
- [ ] **1:1 vertical mapping:** `▲ (51)` moves focus physically up and `▼ (52)` moves focus physically down in both `LAUNCHER` and `SPOTIFY_DECK`.
- [ ] **Glanceable feedback:** TBT Hero Card shows bold vector arrow + ≥ `22 px` distance + high-contrast street/maneuver; confirmations retain full-card green/amber Hero takeover.
- [ ] **JPEG budget:** `480×234` encoded frames stay ≤ `5–6 KB/frame` across Launcher, Spotify Deck, TBT Hero, and Confirmation states (verified in `XmaxPreviewScreen`).

### Functional Behavior
- [ ] **Zero accidental confirmations on rapid scroll:** Pressing `▲` 5× rapidly (even 100 ms apart) or `▼` 5× rapidly only scrolls focus and never confirms.
- [ ] **Reliable Rock Confirm:** Pressing `▲` followed by `▼` within `450 ms` restores focus to the pre-`▲` item and confirms it (`via=ROCK_CONFIRM`). Waiting `> 450 ms` before `▼` moves focus down without confirming.
- [ ] **Native Select preserved:** `svc=49` confirms the focused item (`via=SELECT_49`) in both `LAUNCHER` and `SPOTIFY_DECK`.
- [ ] **Full Spotify Deck (screen-off):** Confirming `Spotify` enters `SPOTIFY_DECK`; `Play/Pause`, `Next Track`, and `Prev Track` control Spotify with the phone screen off; `Back` returns to `LAUNCHER`.
- [ ] **Screen-off Google Maps TBT:** Starting navigation in Google Maps and locking the Samsung S23 updates the Hero Card with maneuver arrow, distance, street/instruction, and ETA; ending navigation clears the TBT card cleanly.
- [ ] **Dynamic native `svc=3` bottom bar:** On the XMAX 300 TFT, the bottom 46 px Yamaha native bar replaces `"Estrada"` with `"XMAX Dash"` (idle), `"<Title> - <Artist>"` (Spotify playing), or `"<Distance> · <Road>"` (Google Maps TBT active), surviving menu exits/re-entries (`svc=56 → 55`).
- [ ] **Upstream isolation:** `CastMode.MIRROR` and `CastMode.DASH` continue to compile and pass all existing protocol/engine tests with zero behavioral regressions.

---

## 6. Verification Steps

1. **Automated unit tests (JVM/KMP):**
   - `./gradlew :composeApp:testDebugUnitTest` — all existing + new SPEC-05 tests pass (`XmaxDashControllerTest`, `XmaxNavParserTest`, `DashControlResponderTest`, `MirrorEngineTest`).
2. **Android APK compilation:**
   - `./gradlew :androidApp:assembleDebug` — builds cleanly with zero errors.
3. **Pre-ride WYSIWYG verification on Samsung S23 (`XmaxPreviewScreen`):**
   - Toggle Yamaha overlay guides ON and verify safe zones + live `svc=3` bottom bar text across Idle (`"XMAX Dash"`), Spotify Playing (`"Title - Artist"`), and simulated TBT (`"350 m · Av. Paulista"`).
   - Verify JPEG size badge stays `≤ 6.0 KB` across Launcher, Spotify Deck, TBT Hero, and Confirmation takeover.
   - Test `▲▲▲` (scrolls only), `▲→▼` rapid (confirms & enters Spotify Deck), `Next`/`Prev`/`Play/Pause` controlling real Spotify, and real Google Maps navigation notification populating the TBT Hero Card live.
4. **Field verification on Yamaha XMAX 300 (2026):**
   - Connect in `XMAX Dash` mode, lock phone in pocket.
   - Verify bottom Yamaha bar shows `"XMAX Dash"` instead of `"Estrada"`.
   - Scroll up rapidly (`▲▲▲`) → zero accidental confirms; rock `▲→▼` on `Spotify` → enters Spotify Deck; test `Play/Pause`, `Next`, `Prev` and verify bottom bar updates with the playing track.
   - Start a test route in Google Maps, lock phone → verify TBT Hero Card + bottom `svc=3` bar update live.
   - Test holding `▲` for ~1.5 s and confirming Yamaha native `Select -> Parar navegação` (`svc=49`); export `Settings -> Share diagnostic logs` to verify `input svc=... dtMs=...`, `nav-notif`, `dash-out: svc=3(ROAD)`, and `svc=49` in `logcat.txt`.
   - *Android 16 tip:* If Google Maps "Live Updates" suppresses standard notification text on One UI / Android 16, check `xmax-dash: nav-notif` in exported logs and disable "Live Updates" in *Android Settings → Apps → Maps → Notifications*.
