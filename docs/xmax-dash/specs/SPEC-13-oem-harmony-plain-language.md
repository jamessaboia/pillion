# SPEC-13 — OEM Visual Harmony, Field Polish & Plain-Language UX

## Objective
Polish **XMAX Ride** so the Yamaha XMAX 300 `480×234` cockpit and the Android phone app feel like a cohesive, factory-grade Yamaha OEM experience — eliminating the SPEC-12 BT vibration burst catch, clarifying the waiting/auto-stop screen, auditing all rider-facing PT-BR & EN copy to remove developer jargon (while keeping **"Cockpit"** and preserving `Open-Meteo CC BY 4.0` attribution inside *About & Licenses*), blending the bike screen seamlessly into Yamaha's `#000000` cluster bezels, and keeping the **Horizon Crest** logo 100% untouched.

## Product / Rider Impact
1. **Jacket-friendly haptic & cockpit-ready chime on 1-tap ignition prompt (Heads-Up):** Turning the XMAX 300 key triggers multiple rapid Bluetooth profile connections on Android, previously causing repeated vibration bursts. A `30 s` debounce + `.setOnlyAlertOnce(true)` + dedicated **Heads-Up** channel (`xmax_bt_prompt_v5`, `IMPORTANCE_HIGH`, `VISIBILITY_PUBLIC`) paired with direct full-amplitude (`255`) `VibratorManager` waveform (`320 ms` + `160 ms` pause + `450 ms`, easily felt through a riding jacket) and synchronized `MediaPlayer` playback of the original `0.95 s` ascending **cockpit-ready chime** (`res/raw/xmax_ready_chime.wav` @ `44.1 kHz`, honoring silent/vibrate/DND modes) makes the 1-tap *"Iniciar Cockpit"* banner unmistakable without repeated bursts. `MainActivity` also requests `POST_NOTIFICATIONS` + `BLUETOOTH_CONNECT` on first app open, and Settings includes a 1-tap **"Test alert now"** button for instant validation at home.
2. **Clear auto-stop reassurance while waiting for the bike:** While the app displays `"Conectando à XMAX 300…"` with the spinner, a clear subtitle now explains that it is waiting for the bike to turn on and will stop itself automatically after `X min` (or that auto-stop is off), removing any doubt about leaving the app running.
3. **Human, zero-jargon language (PT-BR & EN):** Non-technical riders no longer run into developer terms like `WakeLock`, `TFT`, `TBT`, or `Open-Meteo` / *"gratuito, sem chave"* in Settings or Home. Every setting explains the real riding benefit in plain words — especially the 1-tap ignition prompt. **"Cockpit"** stays everywhere, and legal credits (`Open-Meteo CC BY 4.0`, `PolyForm Noncommercial 1.0.0`, `Required Notice: Copyright 2026 the Pillion authors`) remain properly housed in *About & Licenses*.
4. **Seamless Yamaha XMAX 300 OEM blend (Phone ↔ Bike):**
   - On the bike display (`XmaxDashRenderer`), switching the base canvas and safe gutters (`x = 0..50 px` left, `y = 188..234 px` bottom) from `#090C10` to pure `#000000` makes the borders disappear seamlessly into Yamaha's black native `"Estrada"` (`svc=3`) bar, ▲/▼ arrow column, and negative left LCD — while keeping JPEG frames `≤ 5–6 KB`.
   - The useful top-left status + `%` phone battery strip stays, replacing technical `"BT ATIVO"` / `"BT LIVE"` text with a crisp vector **Bluetooth icon** + plain status label (`ATIVO` / `ONLINE`, `AGUARD.` / `WAITING`).
   - Inactive Launcher cards drop redundant `"PRONTO"` / `"READY"` text clutter so the focused card's Yamaha-blue left bar + `"▲ ABRIR"` / `"▲ OPEN"` pill stands out effortlessly at riding glance.
   - On the phone app, new installs default to **Dark** theme (matching the bike cockpit out-of-the-box, while keeping System / Light / Dark choice in Settings), and the Quick Start guide on `HomeScreen` automatically collapses into a clean 1-line expandable card once the Pre-Ride Readiness Checklist is 100% OK.

## In Scope

### 1. SPEC-12 Field Polish
- **BT 1-Tap Prompt anti-burst (`XmaxBluetoothPromptReceiver.kt` + pure debounce helper in `XmaxAutoStopPolicy.kt`):**
  - Add pure, deterministic `shouldSuppressBtPrompt(nowMs: Long, lastPromptAtMs: Long, windowMs: Long = 30_000L): Boolean` in `composeApp/.../core/xmax/XmaxAutoStopPolicy.kt` (unit-tested in `:composeApp:testAndroidHostTest`).
  - Persist `lastBtPromptAtMs` in `SharedPreferences` (key `bt_prompt_last_shown_ms`) inside `XmaxBluetoothPromptReceiver` so the `30 s` debounce holds even if Android recreates the receiver process between rapid `ACTION_ACL_CONNECTED` broadcasts.
  - Switch notification channel to **`xmax_bt_prompt_v5`** (`IMPORTANCE_HIGH`, `VISIBILITY_PUBLIC`, channel sound/vibration off) and trigger the firm jacket-friendly double pulse (`320/160/450 ms`, amplitude `255`) via `VibratorManager` (`VIBRATE` permission) + synchronized `MediaPlayer` playback of `res/raw/xmax_ready_chime.wav` (bypassing Samsung One UI's silent drop of raw WAV channel audio and softened channel haptics while strictly respecting silent/vibrate/DND modes). Delete legacy channels `xmax_bt_prompt` / `v2` / `v3` / `v4`.
  - Request `BLUETOOTH_CONNECT` & `POST_NOTIFICATIONS` on first app launch in `MainActivity.onCreate()` and add a **"Test alert now"** button in `SettingsScreen` (`XmaxBluetoothPromptReceiver.showTestPrompt`).
- **Field hotfix (DashServer & Live Map cold-start + zero screen blanking):**
  - Remove `sleepDashGroup("idle at start")` from `DashServer.main()` and guard `DashServer.shutdown()` so `demoteApp()` runs only when an app was actually promoted (`capturing || lastComponent != null`), preventing Android 16 / One UI from briefly blanking phone Display 0 when tapping **Start Cockpit** or **Stop Cockpit**.
  - Harden `DashServer.relocateApp()` cold-start when Google Maps or Waze were not opened on the phone beforehand (poll up to `1.2 s`, fallback package launcher intent if needed, `am display move-stack` if Android 16 placed the task on Display 0, and enforce fullscreen) and raise `XmaxHybridScreenSource.STARTUP_TIMEOUT_MS` from `6 s` to `11 s` (`STARTUP_GRACE_MS = 6 s`).
  - Redesign `XmaxDashRenderer.drawLiveMapStartingDeck()` into a clean navigation-focused loading card (`ABRINDO MAPA` / `STARTING MAP` + progress bar + `▼▼ Voltar ao Menu` pill) so it never looks like the Spotify controls deck while Maps/Waze load.
- **Auto-Stop subtitle on `Connecting` state (`HomeScreen.kt`, `App.kt`, `AppStrings.kt`):**
  - Pass `autoStopMinutes: Int` from `App.kt` into `HomeScreen(...)` → `StatusDisplay(...)`.
  - Render a clear centered subtitle under `strings.homeConnecting`:
    - If `autoStopMinutes > 0`: PT-BR `"Aguardando a moto ligar · encerra sozinho em até ${autoStopMinutes} min se ficar parada."` / EN `"Waiting for the bike to turn on · stops automatically after ${autoStopMinutes} min if parked."`
    - If `autoStopMinutes == 0`: PT-BR `"Aguardando a moto ligar · desligamento automático desativado."` / EN `"Waiting for the bike to turn on · auto-stop is off."`

### 2. Plain-Language Copy Audit (PT-BR & EN in `AppStrings.kt`)
- **Explicitly preserved:**
  - `"Cockpit"` across Home, Settings, and notifications.
  - `Open-Meteo.com (CC BY 4.0)` strictly inside `licenseDialogThirdPartyBody` (*About & Licenses*).
  - `PolyForm Noncommercial License 1.0.0` and `Required Notice: Copyright 2026 the Pillion authors`.
- **Jargon replacements (both `StringsPtBr` and `StringsEn`):**
  - `WakeLock` → remove from `settingsAutoStopSub` (*"Encerra o Cockpit automaticamente se a XMAX 300 ficar desligada, economizando a bateria do celular."* / *"Stops the Cockpit automatically if the XMAX 300 stays off, saving phone battery."*).
  - `TFT` → replace in rider-facing Home, Settings, Onboarding, and Simulator strings (`homeGuideStep1`, `homePreviewButton`, `homeLiveViewButton`, `homeConnectedScreenLabel`, `xmaxLiveMapTitle`, `xmaxLiveMapMissingSub`, `dashOnboardStep0Sub`, `settingsLiveMapSub`, `previewSilentSpeedSuffix`) with *"painel"* / *"dash"*.
  - `TBT` → replace in rider-facing strings (`tftMapsTbt` → `"ROTA MAPS"` / `"MAPS ROUTE"`, `xmaxNotifTitle` → `"Mídia e Navegação (Spotify e Rotas)"` / `"Media & Navigation (Spotify & Routes)"`, `xmaxNotifGrantedSub`, `xmaxNotifMissingSub`, `previewTbtLabel`).
  - `Open-Meteo` / *"100% gratuito, sem chave"* in Settings → replace in `settingsWeatherTitle` (*"Aviso de chuva no caminho"* / *"Rain-ahead alerts"*), `settingsWeatherSub` (*"Verifica a previsão 15 km à frente no seu trajeto e mostra um aviso rápido na barra inferior do painel só quando houver chance de chuva."* / *"Checks the forecast 15 km ahead along your route and flashes a brief alert on the dash bottom bar only when rain is expected."*), and `previewWeatherLabel`.
  - **1-tap prompt explanation (`settingsBtPromptSub`):** rewrite to communicate the real glove-friendly benefit:
    - PT-BR: *"Ao girar a chave da XMAX 300, aparece um atalho discreto na tela do celular para iniciar o Cockpit com 1 toque — sem precisar procurar o app antes de vestir as luvas."*
    - EN: *"When you turn on the XMAX 300, a quick shortcut appears on your phone so you can start the Cockpit in 1 tap — no hunting for the app before putting on gloves."*
  - **Diagnostics subtitle (`settingsShareLogsSub`):** replace raw `logcat` wording with *"Exporta o registro técnico (.zip) para suporte e diagnóstico"* / *"Exports technical log bundle (.zip) for troubleshooting"*.
  - **Guide steps cleanup (`homeGuideStep1..4`):** fix duplicate `homeGuideStep3`/`homeGuideStep4` and include the handlebar control summary (`▼` / `▲` / `▼▼`) cleanly in the guide list.

### 3. OEM Visual Harmony (App ↔ Bike Display ↔ Yamaha XMAX 300)
- **Horizon Crest logo untouched:** zero visual edits to `BrandMark.kt` or `drawHorizonCrestLogo(...)` in `XmaxDashRenderer.kt`.
- **High-sharpness Obsidian `#090C10` canvas & safe gutters (`XmaxDashRenderer.kt`):**
  - Field testing on the XMAX 300 transmissive `480×234` TFT LCD showed pure `#000000` amplified JPEG 4:2:0 border halos compared to Obsidian `#090C10`. Keep `#090C10` base/gutters + subtle `#1E293B` (`1 px`) borders (matching the phone app's `#090C10` palette) and raise `XmaxDashRenderer.DEFAULT_JPEG_QUALITY` to **`80`** (static UI deduplicates to 1 frame / `1.5 s`, delivering sharper typography/icons than SPEC-12 at `~11–13 KB`, `~90 ms` ACK).
- **Intuitive Top-Left Status Strip (`XmaxDashRenderer.kt` + `AppStrings.kt`):**
  - Keep the top-left strip (`x = 52..236`, `y = 6..30`) with mini **Horizon Crest** + crisp solid status dot (`●`, avoiding diagonal aliasing on `480×234` TFT) + plain status label (`tftBtLive = "ATIVO"` / `"ONLINE"`, `tftBtWait = "AGUARD."` / `"WAITING"`, `tftSim = "SIM"`) + **phone battery % & vector gauge**.
- **Reduce Launcher card badge clutter (`XmaxDashRenderer.kt`):**
  - Keep the prominent solid pill (`▲ ABRIR` / `▲ OPEN` or `▲ AO VIVO` / `▲ LIVE`) on the focused installed card.
  - On unfocused cards, show right-side status text only for meaningful states (`SEM APP` / `NO APP`, `AO VIVO` / `LIVE`, `ROTA` / `NAV`, `PLAY`), omitting repetitive `"PRONTO"` / `"READY"` badges on idle unfocused items.
- **Phone App Default Dark Theme (`AndroidSettingsStore.kt`):**
  - Change default fallback in `AndroidSettingsStore.themeMode()` from `ThemeMode.SYSTEM` to `ThemeMode.DARK` (matching `App.kt` and the bike cockpit on clean installs, while honoring any user-selected `SYSTEM` / `LIGHT` / `DARK` preference in Settings).
- **Collapsible Quick Start Guide on `HomeScreen.kt`:**
  - When Pre-Ride Readiness is 100% OK (`xmaxMediaAccessGranted && (onOpenDashSetup == null || (dashReady && dashRuntimeReady))`), render `ConnectGuide` **collapsed by default** as a compact expandable card (`"Guia rápido de viagem"` + expand/collapse chevron + `AnimatedVisibility`), keeping the Home screen clean and focused on the Checklist + `"Iniciar Cockpit"` CTA.
  - When any readiness item still needs attention, keep `ConnectGuide` expanded by default.
- **WYSIWYG Simulator alignment (`XmaxPreviewScreen.kt`):**
  - Align the simulator bezel background to pure `#000000` so the preview accurately demonstrates the OEM merge with Yamaha's bottom bar and left arrow gutter.
- **Docs sync:**
  - Update `docs/xmax-dash/ARCHITECTURE.md` and `.agents/skills/xmax-hmi-ux/SKILL.md` (reflecting pure `#000000` canvas/gutter OEM blend and SPEC-13 updates).

## Out of Scope
- `Select` shortcuts (`svc=53` Home / `svc=54` Work / `svc=49` Stop Route) — tracked for **SPEC-14**.
- Google Maps remaining km / ETA, Sunset alert, Break reminder — tracked for **SPEC-15**.
- Fuel range assistant & Overpass gas stations — tracked for **SPEC-16**.
- Any change to `BrandMark.kt` logo geometry, `DashServer.kt`, `MirrorEngine.kt`, `iosApp/`, `androidApp/.../sdl/`, or NaviLite wire framing.

## Exact Files to Touch
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxAutoStopPolicy.kt` (add pure `BT_PROMPT_DEBOUNCE_MS = 30_000L` + `shouldSuppressBtPrompt(...)`)
- `androidApp/src/main/res/raw/xmax_ready_chime.wav` (original `0.85 s` ascending D-major cockpit-ready chime, ~37 KB)
- `androidApp/src/main/kotlin/app/pillion/android/XmaxBluetoothPromptReceiver.kt` (30 s persisted debounce, `.setOnlyAlertOnce(true)`, `xmax_bt_prompt_v3` channel with double-tap haptic signature + `xmax_ready_chime.wav`, legacy channel cleanup)
- `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` (connecting auto-stop subtitle strings, plain-language PT-BR & EN audit, `tftBtLive`/`tftBtWait` intuitive labels, collapsible guide labels)
- `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt` (pass `autoStopMinutes` to `HomeScreen`)
- `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt` (connecting auto-stop subtitle, collapsible `ConnectGuide` when readiness is 100% OK, fix duplicate step list)
- `composeApp/src/commonMain/kotlin/app/pillion/ui/XmaxPreviewScreen.kt` (pure `#000000` bezel alignment)
- `androidApp/src/main/kotlin/app/pillion/android/AndroidSettingsStore.kt` (default `ThemeMode.DARK` for fresh installs)
- `androidApp/src/main/kotlin/app/pillion/android/XmaxDashRenderer.kt` (`#000000` OEM background/gutters, vector Bluetooth icon + intuitive status label in top-left strip, cleaner unfocused Launcher card badges; `drawHorizonCrestLogo` untouched)
- `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxWeatherAndAutoStopTest.kt` (unit tests for `shouldSuppressBtPrompt` 30 s debounce edge cases)
- `composeApp/src/commonTest/kotlin/app/pillion/AppStringsTest.kt` (plain-language assertions ensuring zero `WakeLock`/`TFT`/`TBT`/`Open-Meteo` jargon outside About/Licenses while preserving `"Cockpit"` and `Open-Meteo CC BY 4.0` in Licenses)
- `docs/xmax-dash/ARCHITECTURE.md` & `.agents/skills/xmax-hmi-ux/SKILL.md` (sync OEM `#000000` gutter rule and SPEC-13 details)

## HMI Review Gate (`xmax-hmi-ux`)
1. Zero duplicated left-LCD gauges (no speed, clock, ODO, or fuel).
2. All readable content and card borders stay within `x >= 52 px` and `y <= 186 px`, now surrounded by pure `#000000` gutters matching Yamaha's native bars seamlessly.
3. Vertical ▲/▼ navigation unchanged.
4. Top-left status strip displays Horizon Crest + vector Bluetooth glyph + plain label + phone battery % with zero overlap.
5. Encoded `480×234` JPEG remains within `≤ 5–6 KB` (pure `#000000` gutters reduce entropy further).

## Observable Acceptance Criteria
1. **BT Prompt Anti-Burst:** Unit tests verify `shouldSuppressBtPrompt` suppresses broadcasts within `< 30_000 ms` and allows again at `>= 30_000 ms` (or when `lastPromptAtMs <= 0L`). `XmaxBluetoothPromptReceiver` uses channel `xmax_bt_prompt_v3` (`IMPORTANCE_DEFAULT`, `xmax_ready_chime.wav` chime + double-tap `180/110/260 ms` haptic signature) and `.setOnlyAlertOnce(true)`.
2. **Connecting Auto-Stop Subtitle:** `HomeScreen` `Connecting` state displays the localized subtitle reflecting the user's configured `autoStopMinutes` (or the "auto-stop off" variant when `0`).
3. **Plain-Language Audit:** Automated tests in `AppStringsTest` verify that both `StringsPtBr` and `StringsEn`:
   - Keep `"Cockpit"` and keep `"Open-Meteo.com (CC BY 4.0)"` inside `licenseDialogThirdPartyBody`.
   - Contain **zero** occurrences of `WakeLock`, `TFT`, `TBT`, or `Open-Meteo` across user-facing Home, Settings, Onboarding, and TFT strings (outside Licenses).
4. **OEM Visual Harmony:**
   - `BrandMark.kt` and `XmaxDashRenderer.drawHorizonCrestLogo` have zero visual diff.
   - `XmaxDashRenderer` uses `Color.BLACK` (`#000000`) base/gutters, vector Bluetooth icon + `ATIVO`/`ONLINE` in top-left strip, and omits idle `PRONTO`/`READY` noise on unfocused cards.
   - `AndroidSettingsStore.themeMode()` returns `ThemeMode.DARK` when no preference is stored yet.
   - `HomeScreen` collapses `ConnectGuide` by default when Pre-Ride Readiness is 100% OK, expanding on tap.
5. **Build & Tests:** `./gradlew :composeApp:testAndroidHostTest :androidApp:assembleDebug` passes cleanly.

## Verification Steps
1. Run `./gradlew :composeApp:testAndroidHostTest` (covering `XmaxWeatherAndAutoStopTest`, `AppStringsTest`, `XmaxDashControllerTest`, and `MirrorEngineTest`).
2. Run `./gradlew :androidApp:assembleDebug` to verify Android compilation.
3. Inspect the Launcher & Spotify Deck in `XmaxPreviewScreen` to confirm pure `#000000` merge, crisp vector Bluetooth icon + `%` battery alignment, zero badge clutter, and JPEG byte budget `≤ 5–6 KB`.
4. **Bike field validation (after user installs APK):**
   - Turn XMAX ignition ON → confirm one distinctive double-tap vibration + cockpit-ready chime (when phone sound is on) with zero repeated vibration bursts.
   - Open XMAX Ride while bike is OFF and tap *Iniciar Cockpit* → confirm `"Conectando à XMAX 300…"` displays the clear auto-stop time subtitle.
   - Confirm `#000000` background blends seamlessly into Yamaha's bottom `"Estrada"` bar and left ▲/▼ column on the XMAX 300 TFT.
