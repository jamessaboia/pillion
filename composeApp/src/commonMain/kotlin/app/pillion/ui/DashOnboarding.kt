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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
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
 * Guided setup for "dedicated dash display" mode — one idea per screen, value first, with an
 * opt-out on the welcome step ([onOptOut]). Depends only on the [DashSetup] abstraction; it drives
 * pairing/connecting and reflects progress from its state.
 *
 * Screens: welcome (+ opt-out) → enable Wireless debugging → pair → ready.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashOnboarding(
    dash: DashSetup,
    initialStep: Int = 0,
    onPairingStarted: () -> Unit = {},
    onPairingCancelled: () -> Unit = {},
    onOptOut: () -> Unit,
    onFinish: () -> Unit,
    onClose: () -> Unit,
) {
    val strings = AppStrings.current()
    val state by dash.state.collectAsState()
    var step by rememberSaveable {
        mutableStateOf(
            when {
                state.stage == DashStage.Connected && initialStep == 0 -> 3
                else -> initialStep.coerceIn(0, 3)
            },
        )
    }
    var code by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) {
        if (step < 3) {
            dash.ensureNotificationPermission()
        }
        if (step == 2 && state.stage == DashStage.Idle) {
            // Returning after One UI process kill: restart NSD port discovery immediately.
            dash.startPairingAssistant()
        }
    }

    LaunchedEffect(state.stage) {
        if (state.stage == DashStage.Connected && step == 2) {
            onPairingCancelled()
            step = 3
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      Box(Modifier.fillMaxSize()) {
        when (step) {
            0 -> Page(
                hero = { IconHero(Icons.Filled.TwoWheeler) },
                title = strings.dashOnboardStep0Title,
                subtitle = strings.dashOnboardStep0Sub,
                step = 0,
                primary = strings.dashOnboardGetStarted to { step = 1 },
                secondary = strings.dashOnboardMaybeLater to {
                    onPairingCancelled()
                    onOptOut()
                },
            )
            1 -> Page(
                hero = { ScreenshotHero(Res.drawable.dash_step_toggle) },
                title = strings.dashOnboardStep1Title,
                subtitle = strings.dashOnboardStep1Sub,
                step = 1,
                primary = strings.dashOnboardOpenSettings to {
                    onPairingStarted()
                    dash.startPairingAssistant()
                    dash.openWirelessDebuggingSettings()
                    step = 2
                },
                secondary = strings.dashOnboardBack to {
                    onPairingCancelled()
                    step = 0
                },
            )
            2 -> {
                val focusManager = LocalFocusManager.current
                val keyboardController = LocalSoftwareKeyboardController.current
                val isBusy = state.stage == DashStage.Pairing || state.stage == DashStage.Connecting
                val submitPairing: () -> Unit = {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                    if (state.stage == DashStage.Connected) {
                        onPairingCancelled()
                        step = 3
                    } else if (!isBusy && code.isNotBlank()) {
                        dash.pair(code.trim())
                    }
                }
                Page(
                    hero = { PairingLiveStatusCard(state, strings) },
                    title = strings.dashOnboardStep2Title,
                    subtitle = strings.dashOnboardStep2Sub,
                    step = 2,
                    primary = when {
                        state.stage == DashStage.Connected -> strings.dashOnboardNext
                        isBusy -> strings.dashOnboardPairing
                        else -> strings.dashOnboardPair
                    } to submitPairing,
                    primaryEnabled = state.stage == DashStage.Connected || (!isBusy && code.isNotBlank()),
                    primaryLoading = isBusy,
                    secondary = strings.dashOnboardOpenSettingsAgain to {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        onPairingStarted()
                        dash.startPairingAssistant()
                        dash.openWirelessDebuggingSettings()
                    },
                ) {
                    Spacer(Modifier.height(14.dp))
                    PairingMethodTipCard(strings)
                    Spacer(Modifier.height(16.dp))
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
                    PairProgress(state.stage, state.message, strings)
                }
            }
            else -> Page(
                hero = { IconHero(Icons.Filled.CheckCircle) },
                title = strings.dashOnboardStep3Title,
                subtitle = strings.dashOnboardStep3Sub,
                step = 3,
                primary = strings.dashOnboardDone to {
                    onPairingCancelled()
                    onFinish()
                },
            )
        }
        IconButton(
            onClick = {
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

// ---- one-screen scaffold ----

@Composable
private fun Page(
    hero: @Composable () -> Unit,
    title: String,
    subtitle: String,
    step: Int,
    primary: Pair<String, () -> Unit>,
    primaryEnabled: Boolean = true,
    primaryLoading: Boolean = false,
    secondary: Pair<String, () -> Unit>? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 28.dp, vertical = 20.dp),
    ) {
        // Content fills the available height and scrolls if needed; the actions stay pinned above the IME.
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            hero()
            Spacer(Modifier.height(24.dp))
            Text(
                title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            content()
        }
        Spacer(Modifier.height(14.dp))
        PageDots(step, total = 4)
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
private fun IconHero(icon: ImageVector) {
    Box(
        Modifier.size(180.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(88.dp))
    }
}

@Composable
private fun ScreenshotHero(image: DrawableResource) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
    // Live status is already rendered prominently inside PairingLiveStatusCard; show only explicit
    // error details right beneath the input field so the user never misses a rejection after IME hide.
    if (stage != DashStage.Error) return
    Spacer(Modifier.height(10.dp))
    Text(
        "⚠ ${message ?: strings.dashOnboardPairFailed}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
    )
}
