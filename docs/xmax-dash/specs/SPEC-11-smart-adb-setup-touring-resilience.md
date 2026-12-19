# SPEC-11 — Smart Zero-Friction Setup, Post-Reboot Auto-Reconnect & Touring Thermal/Power Resilience

## Objective

Eliminate the biggest usability friction discovered in SPEC-10 — activating and re-activating Wireless Debugging for Google Maps / Waze Live Map on **any Android phone** — while adding high-impact **touring road-trip safeguards** (phone thermal alerts in the glovebox/pocket, full-day 12 h wake-lock budget, and lighter static-screen keepalive) without changing the proven NaviLite RFCOMM transport or `DashServer` Live Map architecture.

## In Scope

### A. Smart Zero-Friction Onboarding & Post-Reboot Auto-Reconnect (Phone UI + ADB Bootstrap)
1. **Live Environment & Brand Detection (`DashSetup` / `AndroidDashSetup`):**
   - Pure KMP device brand classifier `classifyDeviceBrand(manufacturer, brand)` returning `SAMSUNG`, `XIAOMI`, `MOTOROLA`, or `GENERIC` (unit-tested in `:composeApp`).
   - Live environment snapshot exposed via `DashState`:
     - `wifiConnected: Boolean` (via `ConnectivityManager` `NET_CAPABILITY_WIFI` — no new permissions).
     - `developerOptionsEnabled: Boolean` (via `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED == 1` — no permissions).
     - `deviceBrand: DashDeviceBrand`.
   - Refreshed automatically on `DashOnboarding` open and `MainActivity.onResume()`.
2. **Post-Reboot Quick Reconnect — ZERO 6-Digit Code (`AdbPairingCoordinator` + `AndroidDashSetup` + `DashOnboarding` + `HomeScreen`):**
   - When the phone was previously paired (`dashEnabled == true`) and rebooted (`!dashRuntimeReady`), the Home readiness checklist offers a direct **"Reconnect (10s)" / "Reativar (10s)"** path opening a dedicated **Quick Reconnect** mode inside `DashOnboarding` (no 6-digit code entry required).
   - `AdbPairingCoordinator.startReconnectAssistant(context)` listens via `NsdManager` for `_adb-tls-connect._tcp`, automatically authenticates using the already-persisted `PillionAdb` RSA key (`autoConnectDevice`), upgrades to offline loopback (`DashHelper.ensureRunning`), persists readiness, and fires a fresh **Heads-Up completion notification** (*"Connected! You can turn off Wi-Fi and ride"*).
   - Provides a clean 1-tap fallback link (*"Need to pair with a 6-digit code?"*) if the user revoked `XMAX Ride` in Android's Paired Devices list.
3. **Guided Developer Options + Highlighted Wireless Debugging Shortcut:**
   - First-time setup **automatically skips** the Developer Options step when `developerOptionsEnabled == true`.
   - When `developerOptionsEnabled == false`, displays concise **brand-specific tap instructions** (Samsung One UI, Xiaomi/Redmi/POCO HyperOS/MIUI, Motorola, or Generic Android) with a 1-tap **"Open About Phone"** (`Settings.ACTION_DEVICE_INFO_SETTINGS`) button, and **auto-advances with ✅** as soon as the user returns with Developer Options enabled.
   - Displays a clear live **Wi-Fi pre-check banner** whenever Wi-Fi is disconnected (explaining Wi-Fi is only needed for ~30 s and riding works 100% offline afterward).
   - `openWirelessDebuggingSettings()` passes `:settings:fragment_args_key = "toggle_adb_wireless"` (both directly and inside `:settings:show_fragment_args`) so Android Settings scrolls to and highlights **Wireless debugging** automatically where supported (Samsung One UI, Pixel, AOSP).
4. **Fresh Heads-Up Notification When Pairing Dialog Opens (`AdbPairingCoordinator`):**
   - Keeps the initial waiting notification low-intrusion (`setOnlyAlertOnce(true)`), and the **exact moment** `onServiceResolved` detects the ephemeral `_adb-tls-pairing._tcp` port (when the user opens *"Pair device with pairing code"*), cancels and re-posts a fresh **Heads-Up banner** (`IMPORTANCE_HIGH` channel) with the 1-tap `RemoteInput` **"Enter code" / "Digitar código"** action so the rider enters the 6 digits right over Settings without leaving the dialog or needing split screen.
   - Replaces technical jargon (`ADB`, `NSD`, `port`) in primary onboarding copy with plain, reassuring rider-friendly PT-BR & EN strings (`AppStrings.kt`), keeping manual code entry + split-screen tip as a secondary fallback.

### B. Touring Thermal & Long-Ride Power Resilience (XMAX 300 TFT + Service)
1. **Phone Battery Temperature Telemetry (`XmaxBatteryMonitor` + `XmaxDashModel`):**
   - Extend `XmaxPhoneBattery` with `temperatureTenthsC: Int? = null` (backward-compatible default) populated from `BatteryManager.EXTRA_TEMPERATURE` in `XmaxBatteryMonitor.parseBatteryIntent`.
2. **One-Shot Glovebox/Pocket Thermal Alert on `svc=3` (`XmaxDashController`):**
   - Mirrors the SPEC-10 one-shot low-battery alert with hysteresis (ASCII-safe `svc=3` strings):
     - **Warm (`≥ 43.0°C`, `430` tenths):** 1-shot `4.0 s` flash (`"Celular quente 43C"` / `"Phone warm 43C"`), resets below `40.0°C` (`400`).
     - **Critical Hot (`≥ 46.0°C`, `460` tenths):** 1-shot `4.0 s` flash (`"ALERTA CALOR 46C"` / `"HEAT ALERT 46C"`), resets below `43.0°C` (`430`).
   - Fires in any active deck mode (`LAUNCHER`, `SPOTIFY_DECK`, or `LIVE_MAP`), since temperature is not permanently drawn on the TFT.
3. **Full-Day Touring WakeLock & Lighter Static Keepalive (`CaptureService`):**
   - Increase `MAX_SESSION_MS` for `PARTIAL_WAKE_LOCK` from `3 h` to **`12 h`** so full-day road trips never drop wake lock mid-highway.
   - Relax `XMAX_STATIC_KEEPALIVE_MS` from `500 ms` (`2 fps`) to **`1500 ms`** (`~0.67 fps`) — cutting static-screen RFCOMM/JPEG wakeups by 3× while staying safely well below the Yamaha CCU's observed ~5 s blue-spinner watchdog (with `0 ms` delay on button/UI changes).

## Out of Scope
- Removing ADB / Wireless Debugging or adding an embedded offline vector map (MapLibre) — deferred to medium/long term.
- Reading the 6-digit pairing code automatically via `AccessibilityService` or `SYSTEM_ALERT_WINDOW` overlays (blocked/restricted by Android 16 security model and worse UX).
- Changes to NaviLite RFCOMM wire framing, `DashServer` PiP/render pipeline, `5 fps + 65 ms` Live Map pacing, or TFT `480×234` visual layout.
- Weather API integration or fuel-station POI overlays (queued for future touring specs).

## Exact Files to Touch
- `composeApp/src/commonMain/kotlin/app/pillion/core/DashSetup.kt` — add `DashDeviceBrand`, `classifyDeviceBrand(...)`, environment fields on `DashState`, and `DashSetup` methods (`refreshEnvironment`, `openAboutPhoneSettings`, `startQuickReconnect`, `stopAssistants`).
- `composeApp/src/commonMain/kotlin/app/pillion/core/i18n/AppStrings.kt` — add all PT-BR (`StringsPtBr`) and EN (`StringsEn`) strings for brand-specific Dev Mode guides, Wi-Fi pre-check, Quick Reconnect, Heads-Up prompts, and `svc=3` thermal alerts.
- `composeApp/src/commonMain/kotlin/app/pillion/ui/DashOnboarding.kt` — adaptive setup flow (Quick Reconnect mode, Wi-Fi pre-check card, auto-skip/brand-specific Dev Mode step, simplified Heads-Up-first pairing step with collapsible manual fallback).
- `composeApp/src/commonMain/kotlin/app/pillion/ui/HomeScreen.kt` & `composeApp/src/commonMain/kotlin/app/pillion/ui/App.kt` — route post-reboot checklist CTA directly into Quick Reconnect mode and expose live environment refresh cleanly.
- `androidApp/src/main/kotlin/app/pillion/android/AdbPairingCoordinator.kt` — add `_adb-tls-connect._tcp` Quick Reconnect discovery + auto-connect/loopback upgrade, plus fresh Heads-Up channel/re-post when `_adb-tls-pairing._tcp` resolves or reconnect completes.
- `androidApp/src/main/kotlin/app/pillion/android/AndroidDashSetup.kt` — implement environment probes (Wi-Fi, `DEVELOPMENT_SETTINGS_ENABLED`, `Build.MANUFACTURER`/`BRAND`), `ACTION_DEVICE_INFO_SETTINGS`, `:settings:fragment_args_key = "toggle_adb_wireless"` highlight intent, and Quick Reconnect wiring.
- `androidApp/src/main/kotlin/app/pillion/MainActivity.kt` — trigger `dashSetup.refreshEnvironment()` on `onResume()` so returning from Settings auto-advances Developer Options / Wi-Fi state immediately.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashModel.kt` — add optional `temperatureTenthsC: Int? = null` to `XmaxPhoneBattery`.
- `composeApp/src/commonMain/kotlin/app/pillion/core/xmax/XmaxDashController.kt` — add one-shot `43°C` / `46°C` thermal alert logic with hysteresis (`40°C` / `43°C`) flashing ASCII-safe PT-BR/EN text on `svc=3`.
- `androidApp/src/main/kotlin/app/pillion/android/XmaxBatteryMonitor.kt` — parse `BatteryManager.EXTRA_TEMPERATURE` into `temperatureTenthsC`.
- `androidApp/src/main/kotlin/app/pillion/android/CaptureService.kt` — raise `MAX_SESSION_MS` to `12 h` and tune `XMAX_STATIC_KEEPALIVE_MS` to `1500L`.
- Unit tests:
  - `composeApp/src/commonTest/kotlin/app/pillion/core/DashSetupBrandTest.kt` (new)
  - `composeApp/src/commonTest/kotlin/app/pillion/core/xmax/XmaxDashControllerTest.kt` (extend with thermal alert & hysteresis tests)
- Docs sync: `docs/xmax-dash/ARCHITECTURE.md` (updated after implementation).

## Observable Acceptance Criteria
1. **Brand & Environment Detection:** `classifyDeviceBrand` accurately maps Samsung, Xiaomi/Redmi/POCO, Motorola, and generic brands; on a phone with Developer Options disabled, `DashOnboarding` displays the brand-tailored step + **"Open About Phone"** CTA and advances automatically when returning with Developer Options enabled; when already enabled, the step is skipped automatically.
2. **Wi-Fi Pre-Check & Wireless Debugging Highlight:** When Wi-Fi is off, `DashOnboarding` shows the non-jargon Wi-Fi reminder; tapping **"Open Wireless Debugging"** launches Developer Options with the `toggle_adb_wireless` highlight extra.
3. **Heads-Up Pairing Banner:** When the user opens *"Pair device with pairing code"* in Settings and NSD resolves the port, Android drops a fresh visible Heads-Up banner with the 1-tap `RemoteInput` code entry action (no app switching or split screen required).
4. **Post-Reboot Quick Reconnect (Zero 6-Digit Code):** After rebooting an already-paired phone, tapping the Home amber checklist item opens **Quick Reconnect**; toggling *Wireless debugging* ON automatically discovers `_adb-tls-connect._tcp`, authenticates with the saved key, upgrades to offline loopback (`127.0.0.1:5555`), starts `DashServer`, and transitions to **Ready** without asking for a 6-digit code. If revoked/unpaired, a 1-tap fallback switches to 6-digit pairing.
5. **Glovebox Thermal Alert (`svc=3`):** Crossing `43.0°C` (`430`) flashes a one-shot `4.0 s` ASCII-safe warning on `svc=3` (no spam on subsequent updates until cooling `< 40.0°C`); crossing `46.0°C` (`460`) flashes the critical heat warning (resetting `< 43.0°C`). Both PT-BR and EN strings are verified.
6. **Long-Ride WakeLock & Static Keepalive:** `CaptureService` acquires a `12 h` wake lock and paces static frames at `1500 ms` without triggering the Yamaha CCU blue loading spinner or delaying `▲`/`▼` UI updates.
7. **Localization & Build Quality:** Zero hardcoded UI strings (100% PT-BR & EN in `AppStrings.kt`); `./gradlew :composeApp:testAndroidHostTest :androidApp:assembleDebug` passes cleanly.

## Verification Steps
1. **Automated Unit Tests & Debug APK Build:**
   - Run `./gradlew :composeApp:testAndroidHostTest :androidApp:assembleDebug`.
   - Verify unit tests cover: `classifyDeviceBrand` (Samsung/Xiaomi/Redmi/POCO/Motorola/Pixel/generic), thermal `43°C`/`46°C` one-shot firing, non-repeat spam guard, cooling hysteresis reset (`< 40°C` / `< 43°C`), and PT-BR/EN localization.
2. **Phone-Only UX Verification (Samsung Galaxy S23, Android 16):**
   - **Post-reboot test:** Reboot S23 → open XMAX Ride → confirm Home shows **"Reativar (10s)"** → tap → confirm it opens Quick Reconnect (zero 6-digit code) → open Wireless Debugging (verify scroll/highlight) → toggle switch ON → confirm automatic reconnect + Heads-Up *"Pronto"* banner + Home turns green ✅ even after turning Wi-Fi OFF.
   - **First-time pairing test:** Temporarily revoke `XMAX Ride` in *Paired devices* (or test fallback link) → tap *Pair device with pairing code* → verify fresh Heads-Up banner drops at the top of Settings → enter 6 digits directly in the banner → verify automatic completion.
   - **Wi-Fi-off check:** Turn Wi-Fi off before entering setup → verify clear friendly banner appears and clears automatically when Wi-Fi turns back on.
3. **Bike Field Verification (Yamaha XMAX 300 2026):**
   - Connect cockpit and sit idle on `LAUNCHER` for ≥ 30 s to verify `1500 ms` static keepalive produces **zero** Yamaha blue loading spinner and instant `▲`/`▼` response.
   - Verify normal Maps/Waze riding continues flicker-free with zero regressions.
