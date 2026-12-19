package app.pillion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pillion.core.DashDeviceBrand
import app.pillion.core.DashSetup
import app.pillion.core.DashStage
import app.pillion.core.DashState
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import app.pillion.resources.Res
import app.pillion.resources.dash_step_toggle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/**
 * Adaptive guided setup for XMAX Ride Live Map:
 * - Post-reboot (`quickReconnectMode = true`): 10-second zero-code auto-reconnect over mDNS
 *   (`_adb-tls-connect._tcp`) with 1-tap fallback to 6-digit pairing.
 * - First-time setup: Wi-Fi pre-check → auto-skip or brand-specific Developer Options guide →
 *   highlighted Wireless debugging toggle → Heads-Up banner 6-digit entry (manual/Split Screen
 *   fallback hidden behind a single tap) → Ready.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashOnboarding(
    dash: DashSetup,
    initialStep: Int = 0,
    quickReconnectMode: Boolean = false,
    onPairingStarted: () -> Unit = {},
    onPairingCancelled: () -> Unit = {},
    onOptOut: () -> Unit,
    onFinish: () -> Unit,
    onClose: () -> Unit,
) {
    val strings = AppStrings.current()
    val state by dash.state.collectAsState()
    var inQuickReconnect by rememberSaveable { mutableStateOf(quickReconnectMode && state.stage != DashStage.Connected) }
    // Steps when not in Quick Reconnect:
    // 0 = Welcome, 1 = Brand Dev Options (auto-skipped if already ON),
    // 2 = Open Wireless debugging, 3 = Pair with 6-digit code, 4 = Ready
    var step by rememberSaveable {
        mutableStateOf(
            when {
                state.stage == DashStage.Connected && initialStep == 0 -> STEP_READY
                else -> initialStep.coerceIn(STEP_WELCOME, STEP_READY)
            },
        )
    }
    var code by rememberSaveable { mutableStateOf("") }
    var showManualInput by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        dash.refreshEnvironment()
        if (step < STEP_READY || inQuickReconnect) {
            dash.ensureNotificationPermission()
        }
        if (inQuickReconnect && state.stage != DashStage.Connected) {
            dash.startQuickReconnect()
        } else if (step == STEP_PAIR && state.stage == DashStage.Idle) {
            // Returning after One UI process kill: restart NSD port discovery immediately.
            dash.startPairingAssistant()
        }
    }

    // Auto-advance the brand Developer Options step the moment the user returns with it enabled.
    LaunchedEffect(step, state.developerOptionsEnabled, inQuickReconnect) {
        if (!inQuickReconnect && step == STEP_DEV_OPTIONS && state.developerOptionsEnabled) {
            step = STEP_WIRELESS_TOGGLE
        }
    }

    // Auto-advance to Ready as soon as Quick Reconnect or 6-digit pairing succeeds.
    LaunchedEffect(state.stage) {
        if (state.stage == DashStage.Connected && (inQuickReconnect || step == STEP_PAIR)) {
            onPairingCancelled()
            inQuickReconnect = false
            step = STEP_READY
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            if (inQuickReconnect) {
                val isBusy = state.stage == DashStage.Connecting || state.stage == DashStage.Pairing
                Page(
                    hero = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            IconHero(Icons.Filled.Refresh, compact = true)
                            QuickReconnectStatusCard(state, strings)
                        }
                    },
                    title = strings.dashOnboardQuickTitle,
                    subtitle = strings.dashOnboardQuickSub,
                    step = 0,
                    totalSteps = 2,
                    primary = when {
                        state.stage == DashStage.Connected -> strings.dashOnboardNext
                        isBusy -> strings.dashOnboardPairing
                        else -> strings.dashOnboardQuickOpenBtn
                    } to {
                        if (state.stage == DashStage.Connected) {
                            onPairingCancelled()
                            inQuickReconnect = false
                            step = STEP_READY
                        } else {
                            dash.startQuickReconnect()
                            dash.openWirelessDebuggingSettings()
                        }
                    },
                    primaryLoading = isBusy,
                    secondary = strings.dashOnboardQuickFallbackLink to {
                        inQuickReconnect = false
                        step = if (state.developerOptionsEnabled) STEP_WIRELESS_TOGGLE else STEP_DEV_OPTIONS
                        dash.stopAssistants()
                    },
                ) {
                    if (!state.wifiConnected) {
                        Spacer(Modifier.height(14.dp))
                        WifiPreCheckBanner(strings)
                    }
                    if (state.stage == DashStage.Error) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "⚠ ${strings.dashOnboardQuickAuthFailedHint}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                when (step) {
                    STEP_WELCOME -> Page(
                        hero = { IconHero(Icons.Filled.TwoWheeler) },
                        title = strings.dashOnboardStep0Title,
                        subtitle = strings.dashOnboardStep0Sub,
                        step = 0,
                        totalSteps = 4,
                        primary = strings.dashOnboardGetStarted to {
                            dash.refreshEnvironment()
                            step = if (state.developerOptionsEnabled) STEP_WIRELESS_TOGGLE else STEP_DEV_OPTIONS
                        },
                        secondary = strings.dashOnboardMaybeLater to {
                            dash.stopAssistants()
                            onPairingCancelled()
                            onOptOut()
                        },
                    ) {
                        if (!state.wifiConnected) {
                            Spacer(Modifier.height(16.dp))
                            WifiPreCheckBanner(strings)
                        }
                    }

                    STEP_DEV_OPTIONS -> Page(
                        hero = { IconHero(Icons.Filled.Build, compact = true) },
                        title = strings.dashOnboardDevStepTitle,
                        subtitle = strings.dashOnboardDevStepSub,
                        step = 1,
                        totalSteps = 4,
                        primary = strings.dashOnboardDevOpenAboutBtn to {
                            dash.openAboutPhoneSettings()
                        },
                        secondary = strings.dashOnboardDevAlreadyOnBtn to {
                            dash.refreshEnvironment()
                            step = STEP_WIRELESS_TOGGLE
                        },
                    ) {
                        Spacer(Modifier.height(16.dp))
                        BrandDevGuideCard(state.deviceBrand, strings)
                    }

                    STEP_WIRELESS_TOGGLE -> Page(
                        hero = { ScreenshotHero(Res.drawable.dash_step_toggle) },
                        title = strings.dashOnboardStep1Title,
                        subtitle = strings.dashOnboardStep1Sub,
                        step = 1,
                        totalSteps = 4,
                        primary = strings.dashOnboardOpenSettings to {
                            onPairingStarted()
                            dash.startPairingAssistant()
                            dash.openWirelessDebuggingSettings()
                            step = STEP_PAIR
                        },
                        secondary = strings.dashOnboardBack to {
                            dash.stopAssistants()
                            onPairingCancelled()
                            step = STEP_WELCOME
                        },
                    ) {
                        if (!state.wifiConnected) {
                            Spacer(Modifier.height(14.dp))
                            WifiPreCheckBanner(strings)
                        }
                    }

                    STEP_PAIR -> {
                        val focusManager = LocalFocusManager.current
                        val keyboardController = LocalSoftwareKeyboardController.current
                        val isBusy = state.stage == DashStage.Pairing || state.stage == DashStage.Connecting
                        val submitPairing: () -> Unit = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            if (state.stage == DashStage.Connected) {
                                onPairingCancelled()
                                step = STEP_READY
                            } else if (!isBusy && code.isNotBlank()) {
                                dash.pair(code.trim())
                            }
                        }
                        val reopenSettings: () -> Unit = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                            onPairingStarted()
                            dash.startPairingAssistant()
                            dash.openWirelessDebuggingSettings()
                        }
                        val useManualPrimary = showManualInput && code.isNotBlank() && state.stage != DashStage.Connected
                        Page(
                            hero = { PairingLiveStatusCard(state, strings) },
                            title = strings.dashOnboardStep2Title,
                            subtitle = strings.dashOnboardStep2Sub,
                            step = 2,
                            totalSteps = 4,
                            primary = when {
                                state.stage == DashStage.Connected -> strings.dashOnboardNext to {
                                    onPairingCancelled()
                                    step = STEP_READY
                                }
                                isBusy -> strings.dashOnboardPairing to {}
                                useManualPrimary -> strings.dashOnboardPair to submitPairing
                                else -> strings.dashOnboardOpenSettingsAgain to reopenSettings
                            },
                            primaryEnabled = !isBusy,
                            primaryLoading = isBusy,
                            secondary = (if (showManualInput) strings.dashOnboardStep2HideManualBtn else strings.dashOnboardStep2ShowManualBtn) to {
                                showManualInput = !showManualInput
                            },
                        ) {
                            if (!state.wifiConnected) {
                                Spacer(Modifier.height(12.dp))
                                WifiPreCheckBanner(strings)
                            }
                            Spacer(Modifier.height(12.dp))
                            PairingMethodTipCard(strings)
                            if (showManualInput) {
                                Spacer(Modifier.height(14.dp))
                                OutlinedTextField(
                                    value = code,
                                    onValueChange = { code = it },
                                    label = { Text(strings.dashOnboardCodeLabel) },
                                    singleLine = true,
                                    enabled = !isBusy,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Number,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { submitPairing() }),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            PairProgress(state.stage, state.message, strings)
                        }
                    }

                    else -> Page(
                        hero = { IconHero(Icons.Filled.CheckCircle) },
                        title = strings.dashOnboardStep3Title,
                        subtitle = strings.dashOnboardStep3Sub,
                        step = 3,
                        totalSteps = 4,
                        primary = strings.dashOnboardDone to {
                            onPairingCancelled()
                            onFinish()
                        },
                    )
                }
            }
            IconButton(
                onClick = {
                    dash.stopAssistants()
                    onPairingCancelled()
                    onClose()
                },
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(4.dp),
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = strings.dashOnboardCloseCd,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private const val STEP_WELCOME = 0
private const val STEP_DEV_OPTIONS = 1
private const val STEP_WIRELESS_TOGGLE = 2
private const val STEP_PAIR = 3
private const val STEP_READY = 4

// ---- one-screen scaffold ----

@Composable
private fun Page(
    hero: @Composable () -> Unit,
    title: String,
    subtitle: String,
    step: Int,
    totalSteps: Int = 4,
    primary: Pair<String, () -> Unit>,
    primaryEnabled: Boolean = true,
    primaryLoading: Boolean = false,
    secondary: Pair<String, () -> Unit>? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 28.dp, vertical = 20.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            hero()
            Spacer(Modifier.height(22.dp))
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            content()
        }
        Spacer(Modifier.height(14.dp))
        PageDots(step, total = totalSteps)
        Spacer(Modifier.height(14.dp))
        Button(
            onClick = primary.second,
            enabled = primaryEnabled,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
        ) {
            if (primaryLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(10.dp))
            }
            Text(primary.first, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        if (secondary != null) {
            TextButton(onClick = secondary.second, modifier = Modifier.fillMaxWidth()) { Text(secondary.first) }
        }
    }
}

@Composable
private fun WifiPreCheckBanner(strings: Strings) {
    val accent = Color(0xFFF59E0B)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.WifiOff, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    strings.dashOnboardWifiBannerTitle,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    strings.dashOnboardWifiBannerBody,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun BrandDevGuideCard(brand: DashDeviceBrand, strings: Strings) {
    val guideText = when (brand) {
        DashDeviceBrand.SAMSUNG -> strings.dashOnboardDevGuideSamsung
        DashDeviceBrand.XIAOMI -> strings.dashOnboardDevGuideXiaomi
        DashDeviceBrand.MOTOROLA -> strings.dashOnboardDevGuideMotorola
        DashDeviceBrand.GENERIC -> strings.dashOnboardDevGuideGeneric
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            guideText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(14.dp),
        )
    }
}

@Composable
private fun QuickReconnectStatusCard(state: DashState, strings: Strings) {
    val isBusy = state.stage == DashStage.Connecting || state.stage == DashStage.Pairing
    val accent = when {
        state.stage == DashStage.Connected -> Color(0xFF4ADE80)
        state.stage == DashStage.Error -> MaterialTheme.colorScheme.error
        isBusy -> MaterialTheme.colorScheme.primary
        else -> Color(0xFFF59E0B)
    }
    val heading = when {
        state.stage == DashStage.Connected -> strings.dashOnboardConnected
        state.stage == DashStage.Error -> strings.dashOnboardPairFailed
        isBusy -> strings.dashOnboardPairing
        else -> strings.dashOnboardQuickWaitingTitle
    }
    val detail = state.message?.takeIf { it.isNotBlank() && it != heading }
        ?: strings.dashOnboardQuickWaitingBody
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = accent,
                )
            } else {
                Icon(
                    imageVector = when (state.stage) {
                        DashStage.Connected -> Icons.Filled.CheckCircle
                        DashStage.Error -> Icons.Filled.Warning
                        else -> Icons.Filled.Wifi
                    },
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    heading,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun PairingLiveStatusCard(state: DashState, strings: Strings) {
    val isBusy = state.stage == DashStage.Pairing || state.stage == DashStage.Connecting
    val accent = when {
        state.stage == DashStage.Connected -> Color(0xFF4ADE80)
        state.stage == DashStage.Error -> MaterialTheme.colorScheme.error
        isBusy -> MaterialTheme.colorScheme.primary
        state.portReady -> Color(0xFF4ADE80)
        else -> Color(0xFFF59E0B)
    }
    val heading = when {
        state.stage == DashStage.Connected -> strings.dashOnboardConnected
        state.stage == DashStage.Error -> strings.dashOnboardPairFailed
        isBusy -> strings.dashOnboardPairing
        state.portReady -> strings.dashOnboardPortReadyTitle
        else -> strings.dashOnboardPortWaitingTitle
    }
    val icon = when {
        state.stage == DashStage.Connected -> Icons.Filled.CheckCircle
        state.stage == DashStage.Error -> Icons.Filled.Warning
        state.portReady -> Icons.Filled.Wifi
        else -> Icons.Filled.Notifications
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = accent,
                )
            } else {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    heading,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                )
                val detail = state.message?.takeIf { it.isNotBlank() && it != heading }
                if (detail != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun PairingMethodTipCard(strings: Strings) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                strings.dashOnboardStep2TipTitle,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                strings.dashOnboardStep2TipBody,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun IconHero(icon: ImageVector, compact: Boolean = false) {
    val containerSize = if (compact) 112.dp else 164.dp
    val iconSize = if (compact) 56.dp else 82.dp
    Box(
        Modifier.size(containerSize).clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun ScreenshotHero(image: DrawableResource) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Image(
            painter = painterResource(image),
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(12.dp)),
        )
    }
}

@Composable
private fun PageDots(current: Int, total: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(total) { i ->
            val active = i == current
            Box(
                Modifier.height(8.dp).width(if (active) 24.dp else 8.dp).clip(CircleShape)
                    .background(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
            )
        }
    }
}

@Composable
private fun PairProgress(stage: DashStage, message: String?, strings: Strings) {
    if (stage != DashStage.Error) return
    Spacer(Modifier.height(10.dp))
    Text(
        "⚠ ${message ?: strings.dashOnboardPairFailed}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
    )
}
