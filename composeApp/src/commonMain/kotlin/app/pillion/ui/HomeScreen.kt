package app.pillion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pillion.core.CastMode
import app.pillion.core.MirrorState
import app.pillion.core.UpdateInfo
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import app.pillion.resources.Res
import app.pillion.resources.app_icon
import org.jetbrains.compose.resources.painterResource

@Composable
internal fun HomeScreen(
    state: MirrorState,
    bikeName: String,
    update: UpdateInfo?,
    onOpenSettings: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    castMode: CastMode = CastMode.NONE,
    showXmaxDash: Boolean = false,
    onStartXmaxDash: () -> Unit = {},
    onStopXmaxDash: () -> Unit = {},
    onOpenXmaxPreview: (() -> Unit)? = null,
    xmaxMediaAccessGranted: Boolean = true,
    onOpenMediaAccessSettings: (() -> Unit)? = null,
    onOpenAppInfoSettings: (() -> Unit)? = null,
    onOpenDashSetup: (() -> Unit)? = null,
    showDash: Boolean = false,
    dashReady: Boolean = false,
    onStartDash: () -> Unit = {},
    onStopDash: () -> Unit = {},
) {
    val strings = AppStrings.current()
    var showRestrictedAccessDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (update != null) {
            UpdateReminder(strings.homeUpdateAvailablePrefix + update.version, onClick = onOpenSettings)
            Spacer(Modifier.height(12.dp))
        }
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.align(Alignment.TopCenter)) { Wordmark(bikeName, strings.homeTagline) }
            IconButton(onClick = onOpenSettings, modifier = Modifier.align(Alignment.TopEnd)) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = strings.homeSettingsCd,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state is MirrorState.Idle) {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (showXmaxDash) {
                        XmaxReadinessCard(
                            strings = strings,
                            mediaAccessGranted = xmaxMediaAccessGranted,
                            liveMapReady = dashReady,
                            onSetupMediaAccess = if (onOpenMediaAccessSettings != null) {
                                { showRestrictedAccessDialog = true }
                            } else {
                                null
                            },
                            onSetupLiveMap = onOpenDashSetup,
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    ConnectGuide(strings)
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    StatusDisplay(state, strings)
                }
            }
        }
        if (showXmaxDash) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryButton(
                    state = state,
                    onStart = onStartXmaxDash,
                    onStop = onStopXmaxDash,
                    castMode = castMode,
                    buttonMode = CastMode.XMAX_DASH,
                    label = "XMAX Dash",
                    strings = strings,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenXmaxPreview != null) {
                    FilledTonalButton(
                        onClick = onOpenXmaxPreview,
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(strings.homePreviewButton, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        PrimaryButton(
            state = state,
            onStart = onStart,
            onStop = onStop,
            castMode = castMode,
            buttonMode = CastMode.MIRROR,
            label = strings.homeMirrorScreenLabel,
            strings = strings,
            standalone = !showDash && !showXmaxDash,
        )
        if (showDash) {
            Spacer(Modifier.height(10.dp))
            Text(
                if (dashReady) strings.homeVirtualDisplayLabel else strings.homeSetupVdInSettings,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(6.dp))
            PrimaryButton(
                state = state,
                onStart = onStartDash,
                onStop = onStopDash,
                castMode = castMode,
                buttonMode = CastMode.DASH,
                label = strings.homeVirtualDisplayLabel,
                strings = strings,
                available = dashReady,
            )
        }
    }

    if (showRestrictedAccessDialog && onOpenMediaAccessSettings != null) {
        NotificationAccessGuideDialog(
            strings = strings,
            onOpenNotificationAccess = {
                showRestrictedAccessDialog = false
                onOpenMediaAccessSettings()
            },
            onOpenAppInfo = onOpenAppInfoSettings?.let { openAppInfo ->
                {
                    showRestrictedAccessDialog = false
                    openAppInfo()
                }
            },
            onDismiss = { showRestrictedAccessDialog = false },
        )
    }
}

@Composable
internal fun NotificationAccessGuideDialog(
    strings: Strings,
    onOpenNotificationAccess: () -> Unit,
    onOpenAppInfo: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                strings.restrictedDialogTitle,
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    strings.restrictedDialogBody,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x26F59E0B),
                    border = BorderStroke(1.dp, Color(0x88F59E0B)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            strings.restrictedDialogTipTitle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF59E0B),
                        )
                        Text(
                            strings.restrictedDialogTipBody,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                Button(
                    onClick = onOpenNotificationAccess,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text(strings.restrictedDialogOpenNotifBtn, fontWeight = FontWeight.SemiBold)
                }
                if (onOpenAppInfo != null) {
                    OutlinedButton(
                        onClick = onOpenAppInfo,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(strings.restrictedDialogOpenAppInfoBtn)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.restrictedDialogCloseBtn)
            }
        },
    )
}

@Composable
private fun XmaxReadinessCard(
    strings: Strings,
    mediaAccessGranted: Boolean,
    liveMapReady: Boolean,
    onSetupMediaAccess: (() -> Unit)?,
    onSetupLiveMap: (() -> Unit)?,
) {
    val needsAttention = !mediaAccessGranted || !liveMapReady
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (needsAttention) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(
            width = if (needsAttention) 1.5.dp else 1.dp,
            color = if (needsAttention) Color(0xAAF59E0B) else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                strings.xmaxChecklistTitle,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(8.dp))
            ReadinessRow(
                title = strings.xmaxNotifTitle,
                subtitle = if (mediaAccessGranted) strings.xmaxNotifGrantedSub else strings.xmaxNotifMissingSub,
                ready = mediaAccessGranted,
                okLabel = strings.xmaxBadgeOk,
                actionLabel = strings.xmaxActionEnable,
                onAction = onSetupMediaAccess,
            )
            if (onSetupLiveMap != null) {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(8.dp))
                ReadinessRow(
                    title = strings.xmaxLiveMapTitle,
                    subtitle = if (liveMapReady) strings.xmaxLiveMapReadySub else strings.xmaxLiveMapMissingSub,
                    ready = liveMapReady,
                    okLabel = strings.xmaxBadgeOk,
                    actionLabel = strings.xmaxActionSetup,
                    onAction = onSetupLiveMap,
                )
            }
        }
    }
}

@Composable
private fun ReadinessRow(
    title: String,
    subtitle: String,
    ready: Boolean,
    okLabel: String,
    actionLabel: String,
    onAction: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { mod -> if (onAction != null) mod.clickable(onClick = onAction) else mod },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(10.dp))
        if (ready) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0x2216A34A),
            ) {
                Text(
                    okLabel,
                    color = Color(0xFF16A34A),
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        } else if (onAction != null) {
            FilledTonalButton(
                onClick = onAction,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(actionLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun UpdateReminder(text: String, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun Wordmark(bikeName: String, tagline: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            painter = painterResource(Res.drawable.app_icon),
            contentDescription = "Pillion",
            modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "Pillion",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )
        Text(
            tagline,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Shown so a screenshot/video tells which head-unit path (Bluetooth vs USB) is active.
        Text(
            bikeName,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun StatusDisplay(state: MirrorState, strings: Strings) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        when (state) {
            MirrorState.Idle -> Unit
            MirrorState.Connecting -> {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(strings.homeConnecting, style = MaterialTheme.typography.titleMedium)
            }
            is MirrorState.Streaming -> {
                Text(
                    formatFps(state.fps),
                    fontSize = 72.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    "fps",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "${strings.homeMirroringKbPrefix}${state.kbPerFrame}${strings.homeMirroringKbSuffix}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MirrorState.Broadcasting -> {
                StatusDot(MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(14.dp))
                Text(strings.homeBroadcasting, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Text(
                    strings.homeBroadcastingHint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            is MirrorState.Error -> {
                StatusDot(MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(14.dp))
                Text(strings.homeDisconnected, style = MaterialTheme.typography.titleMedium)
                Text(
                    state.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(color))
}

@Composable
private fun ConnectGuide(strings: Strings) {
    val steps = listOf(
        strings.homeGuideStep1,
        strings.homeGuideStep2,
        strings.homeGuideStep3,
        strings.homeGuideStep4,
        strings.homeGuideStep5,
    )
    Column(Modifier.fillMaxWidth()) {
        Text(
            strings.homeBeforeYouRide,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        steps.forEachIndexed { index, step -> StepRow(index + 1, step) }
    }
}

@Composable
private fun StepRow(number: Int, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Spacer(Modifier.size(12.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PrimaryButton(
    state: MirrorState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    castMode: CastMode,
    buttonMode: CastMode,
    label: String,
    strings: Strings,
    available: Boolean = true,
    standalone: Boolean = false,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    val active = if (standalone) state is MirrorState.Connecting || state is MirrorState.Streaming || state is MirrorState.Broadcasting else castMode == buttonMode
    Button(
        onClick = if (active) onStop else onStart,
        enabled = active || (available && castMode == CastMode.NONE),
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (active) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        Text(
            if (active) "${strings.homeStopPrefix}$label" else "${strings.homeStartPrefix}$label",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun formatFps(fps: Double): String {
    val rounded = (fps * 10).toInt()
    return "${rounded / 10}.${rounded % 10}"
}
