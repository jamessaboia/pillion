package app.pillion.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.text.style.TextOverflow
import app.pillion.core.i18n.AppLanguage
import app.pillion.core.i18n.detectSystemLanguage
import app.pillion.core.xmax.XmaxFuelSnapshot
import app.pillion.core.xmax.XmaxGasStation
import app.pillion.core.xmax.XmaxGasStationLookup
import app.pillion.core.xmax.XmaxGasStationLookupResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.LaunchedEffect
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
import app.pillion.core.i18n.AppStrings
import app.pillion.core.i18n.Strings
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxAutoStopPolicy
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxDeckMode

@Composable
internal fun HomeScreen(
    state: MirrorState,
    liveDashState: XmaxDashState? = null,
    onOpenSettings: () -> Unit,
    castMode: CastMode = CastMode.NONE,
    onStartXmaxDash: () -> Unit = {},
    onStopXmaxDash: () -> Unit = {},
    onOpenXmaxPreview: (() -> Unit)? = null,
    xmaxMediaAccessGranted: Boolean = true,
    onOpenMediaAccessSettings: (() -> Unit)? = null,
    onOpenAppInfoSettings: (() -> Unit)? = null,
    onOpenDashSetup: (() -> Unit)? = null,
    dashReady: Boolean = false,
    dashRuntimeReady: Boolean = true,
    autoStopMinutes: Int = XmaxAutoStopPolicy.DEFAULT_TIMEOUT_MINUTES,
    channelBusyHint: Boolean = false,
    streetCrossInstalled: Boolean = false,
    onOpenBusyChannelSettings: (() -> Unit)? = null,
    fuelSnapshot: XmaxFuelSnapshot? = null,
    onResetFullTank: (() -> Unit)? = null,
    onFindNearbyGasStation: (suspend () -> XmaxGasStationLookupResult)? = null,
    onOpenGasStation: ((XmaxGasStation) -> Unit)? = null,
    onRequestLocationPermission: (() -> Unit)? = null,
) {
    val strings = AppStrings.current()
    var showRestrictedAccessDialog by remember { mutableStateOf(false) }
    val allChecklistReady = xmaxMediaAccessGranted &&
        (onOpenDashSetup == null || (dashReady && dashRuntimeReady))
    val cockpitActive = castMode == CastMode.XMAX_DASH ||
        state is MirrorState.Connecting ||
        state is MirrorState.Streaming

    Column(
        modifier = Modifier.fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 22.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.align(Alignment.TopCenter)) {
                Wordmark(strings)
            }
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
                    XmaxReadinessCard(
                        strings = strings,
                        mediaAccessGranted = xmaxMediaAccessGranted,
                        liveMapReady = dashReady,
                        liveMapRuntimeReady = dashRuntimeReady,
                        onSetupMediaAccess = if (onOpenMediaAccessSettings != null) {
                            { showRestrictedAccessDialog = true }
                        } else {
                            null
                        },
                        onSetupLiveMap = onOpenDashSetup,
                    )
                    if (fuelSnapshot != null && fuelSnapshot.enabled && onResetFullTank != null) {
                        Spacer(Modifier.height(14.dp))
                        XmaxFuelRangeCard(
                            strings = strings,
                            snapshot = fuelSnapshot,
                            onResetFullTank = onResetFullTank,
                            onFindNearbyGasStation = onFindNearbyGasStation,
                            onOpenGasStation = onOpenGasStation,
                            onRequestLocationPermission = onRequestLocationPermission,
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    ConnectGuide(strings = strings, collapseByDefault = allChecklistReady)
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    StatusDisplay(
                        state = state,
                        liveDashState = liveDashState,
                        strings = strings,
                        autoStopMinutes = autoStopMinutes,
                        channelBusyHint = channelBusyHint,
                        streetCrossInstalled = streetCrossInstalled,
                        onOpenBusyChannelSettings = onOpenBusyChannelSettings,
                    )
                    if (fuelSnapshot != null && fuelSnapshot.enabled && onResetFullTank != null) {
                        Spacer(Modifier.height(14.dp))
                        XmaxFuelRangeCard(
                            strings = strings,
                            snapshot = fuelSnapshot,
                            onResetFullTank = onResetFullTank,
                            onFindNearbyGasStation = onFindNearbyGasStation,
                            onOpenGasStation = onOpenGasStation,
                            onRequestLocationPermission = onRequestLocationPermission,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Single hero CTA for the exclusive Yamaha XMAX 300 touring cockpit
        Button(
            onClick = if (cockpitActive) onStopXmaxDash else onStartXmaxDash,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (cockpitActive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        ) {
            Text(
                if (cockpitActive) "${strings.homeStopPrefix}${strings.homeCockpitLabel}"
                else "${strings.homeStartPrefix}${strings.homeCockpitLabel}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }

        if (onOpenXmaxPreview != null) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onOpenXmaxPreview,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            ) {
                Text(
                    if (cockpitActive) strings.homeLiveViewButton else strings.homePreviewButton,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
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
    liveMapRuntimeReady: Boolean,
    onSetupMediaAccess: (() -> Unit)?,
    onSetupLiveMap: (() -> Unit)?,
) {
    val liveMapOperational = liveMapReady && liveMapRuntimeReady
    val liveMapNeedsRebootRepair = liveMapReady && !liveMapRuntimeReady
    val needsAttention = !mediaAccessGranted || !liveMapOperational
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (needsAttention) 1.5.dp else 1.dp,
            color = if (needsAttention) Color(0xAAF59E0B) else Color(0x5522C55E),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(15.dp)) {
            Text(
                strings.xmaxChecklistTitle,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (needsAttention) Color(0xFFF59E0B) else Color(0xFF4ADE80),
            )
            Spacer(Modifier.height(10.dp))
            ReadinessRow(
                title = strings.xmaxNotifTitle,
                subtitle = if (mediaAccessGranted) strings.xmaxNotifGrantedSub else strings.xmaxNotifMissingSub,
                ready = mediaAccessGranted,
                okLabel = strings.xmaxBadgeOk,
                actionLabel = strings.xmaxActionEnable,
                onAction = onSetupMediaAccess,
            )
            if (onSetupLiveMap != null) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                Spacer(Modifier.height(10.dp))
                ReadinessRow(
                    title = strings.xmaxLiveMapTitle,
                    subtitle = when {
                        liveMapOperational -> strings.xmaxLiveMapReadySub
                        liveMapNeedsRebootRepair -> strings.xmaxLiveMapRebootSub
                        else -> strings.xmaxLiveMapMissingSub
                    },
                    ready = liveMapOperational,
                    okLabel = strings.xmaxBadgeOk,
                    actionLabel = if (liveMapNeedsRebootRepair) strings.xmaxActionRepair else strings.xmaxActionSetup,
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
                color = Color(0x2222C55E),
            ) {
                Text(
                    okLabel,
                    color = Color(0xFF4ADE80),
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
private fun Wordmark(strings: Strings) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        XmaxRideLogo(size = 56.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            strings.brandName,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.4.sp,
        )
        Text(
            strings.homeTagline,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        ) {
            Text(
                strings.brandBadge,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun StatusDisplay(
    state: MirrorState,
    liveDashState: XmaxDashState?,
    strings: Strings,
    autoStopMinutes: Int,
    channelBusyHint: Boolean,
    streetCrossInstalled: Boolean,
    onOpenBusyChannelSettings: (() -> Unit)?,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (state) {
            MirrorState.Idle -> Unit
            MirrorState.Connecting -> {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(36.dp),
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    strings.homeConnecting,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                val autoStopHint = if (autoStopMinutes > 0) {
                    "${strings.homeConnectingAutoStopPrefix}$autoStopMinutes${strings.homeConnectingAutoStopSuffix}"
                } else {
                    strings.homeConnectingAutoStopOff
                }
                Text(
                    autoStopHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
                if (channelBusyHint) {
                    Spacer(Modifier.height(18.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0x22F59E0B),
                        border = BorderStroke(1.dp, Color(0x88F59E0B)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(15.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                strings.homeChannelBusyTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFF59E0B),
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                strings.homeChannelBusyBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                            )
                            if (onOpenBusyChannelSettings != null) {
                                Spacer(Modifier.height(12.dp))
                                FilledTonalButton(
                                    onClick = onOpenBusyChannelSettings,
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        if (streetCrossInstalled) {
                                            strings.homeChannelBusyOpenStreetCross
                                        } else {
                                            strings.homeChannelBusyOpenAppSettings
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            is MirrorState.Streaming -> {
                val activeModeText = when (liveDashState?.deckMode) {
                    XmaxDeckMode.SPOTIFY_DECK -> strings.homeConnectedModeSpotify
                    XmaxDeckMode.LIVE_MAP -> {
                        val mapName = when (liveDashState.activeLiveMapApp) {
                            XmaxAppId.WAZE -> "Waze"
                            else -> "Google Maps"
                        }
                        "${strings.homeConnectedModeLiveMap} · $mapName"
                    }
                    else -> strings.homeConnectedModeMenu
                }
                val liveSummary = liveDashState?.navGuidance?.let { nav ->
                    listOf(nav.distance, nav.roadName.ifBlank { nav.instruction })
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                } ?: liveDashState?.nowPlaying?.let { np ->
                    listOf(np.title, np.artist)
                        .filter { it.isNotBlank() }
                        .joinToString(" — ")
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.5.dp, Color(0x7722C55E)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0x2222C55E),
                            border = BorderStroke(1.dp, Color(0x6622C55E)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF22C55E)))
                                Text(
                                    strings.homeConnectedBadge,
                                    color = Color(0xFF4ADE80),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp,
                                )
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            strings.homeConnectedPocketTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            strings.homeConnectedPocketSub,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                strings.homeConnectedScreenLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                activeModeText,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (!liveSummary.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                liveSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                strings.homeConnectedControlsHint,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.secondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        val telemetryText = if (state.fps >= 0.5) {
                            "Bluetooth · ${state.kbPerFrame} KB · ${formatFps(state.fps)} fps"
                        } else {
                            "Bluetooth · ${state.kbPerFrame} KB · ${strings.homeStaticHoldLabel}"
                        }
                        Text(
                            telemetryText,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            MirrorState.Broadcasting -> {
                StatusDot(Color(0xFF22C55E))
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
private fun ConnectGuide(strings: Strings, collapseByDefault: Boolean) {
    val steps = listOf(
        strings.homeGuideStep1,
        strings.homeGuideStep2,
        strings.homeGuideStep3,
        strings.homeGuideStep4,
    )
    var expanded by remember { mutableStateOf(!collapseByDefault) }
    LaunchedEffect(collapseByDefault) {
        expanded = !collapseByDefault
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 15.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        strings.homeBeforeYouRide,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!expanded) {
                        Text(
                            strings.homeGuideExpandHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(start = 15.dp, end = 15.dp, bottom = 14.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    Spacer(Modifier.height(8.dp))
                    steps.forEachIndexed { index, step -> StepRow(index + 1, step) }
                }
            }
        }
    }
}

@Composable
private fun StepRow(number: Int, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
        Spacer(Modifier.size(10.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatFps(fps: Double): String {
    val rounded = (fps * 10).toInt()
    return "${rounded / 10}.${rounded % 10}"
}

@Composable
private fun XmaxFuelRangeCard(
    strings: Strings,
    snapshot: XmaxFuelSnapshot,
    onResetFullTank: () -> Unit,
    onFindNearbyGasStation: (suspend () -> XmaxGasStationLookupResult)?,
    onOpenGasStation: ((XmaxGasStation) -> Unit)?,
    onRequestLocationPermission: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    var searchingStation by remember { mutableStateOf(false) }
    var lookupResult by remember { mutableStateOf<XmaxGasStationLookupResult?>(null) }
    var justReset by remember { mutableStateOf(false) }

    LaunchedEffect(justReset) {
        if (justReset) {
            delay(2_200L)
            justReset = false
        }
    }

    val accentColor = when {
        !snapshot.calibrated -> MaterialTheme.colorScheme.primary
        snapshot.criticalRange -> Color(0xFFEF4444)
        snapshot.lowRange -> Color(0xFFF59E0B)
        else -> MaterialTheme.colorScheme.primary
    }
    val borderColor = when {
        snapshot.criticalRange -> Color(0xAAEF4444)
        snapshot.lowRange -> Color(0xAAF59E0B)
        else -> MaterialTheme.colorScheme.outline
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(width = if (snapshot.lowRange) 1.5.dp else 1.dp, color = borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(15.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.LocalGasStation,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        strings.homeFuelCardTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (snapshot.calibrated) {
                    Text(
                        "${strings.homeFuelRemainingPrefix}${snapshot.remainingKmRounded}${strings.homeFuelRemainingSuffix}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            if (snapshot.calibrated) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(snapshot.fractionRemaining.coerceIn(0.02f, 1f))
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(accentColor),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    if (justReset) {
                        strings.homeFuelResetDoneHint
                    } else {
                        "${strings.homeFuelRiddenPrefix}${snapshot.riddenKmRounded} km${strings.homeFuelOfTankPrefix}${snapshot.tankRangeKm} km"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (justReset) Color(0xFF4ADE80) else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (justReset) FontWeight.SemiBold else FontWeight.Normal,
                )
            } else {
                Text(
                    strings.homeFuelUncalibratedHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        onResetFullTank()
                        justReset = true
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(strings.homeFuelFullTankBtn, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
                if (onFindNearbyGasStation != null) {
                    OutlinedButton(
                        onClick = {
                            if (!searchingStation) {
                                searchingStation = true
                                lookupResult = null
                                scope.launch {
                                    val result = runCatching { onFindNearbyGasStation() }
                                        .getOrDefault(XmaxGasStationLookupResult.NetworkError)
                                    lookupResult = result
                                    searchingStation = false
                                }
                            }
                        },
                        enabled = !searchingStation,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text(strings.homeFuelNearbyGasBtn, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }

            if (searchingStation) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                    Text(
                        strings.homeFuelSearchingGas,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val res = lookupResult
                if (res != null) {
                    Spacer(Modifier.height(10.dp))
                    when (res) {
                        is XmaxGasStationLookupResult.Found -> {
                            val station = res.station
                            val useComma = detectSystemLanguage() == AppLanguage.PT_BR
                            val distLabel = XmaxGasStationLookup.formatDistance(station.distanceKm, useCommaDecimal = useComma)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Filled.Place,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                station.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                distLabel,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                    if (onOpenGasStation != null) {
                                        Spacer(Modifier.width(8.dp))
                                        TextButton(onClick = { onOpenGasStation(station) }) {
                                            Text(strings.homeFuelOpenRouteBtn, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                        XmaxGasStationLookupResult.NoLocationPermission -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let { m -> if (onRequestLocationPermission != null) m.clickable(onClick = onRequestLocationPermission) else m },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    strings.homeFuelNeedLocation,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFF59E0B),
                                    modifier = Modifier.weight(1f),
                                )
                                if (onRequestLocationPermission != null) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        strings.xmaxActionEnable,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                        XmaxGasStationLookupResult.NoLocationFix,
                        XmaxGasStationLookupResult.NotFound,
                        XmaxGasStationLookupResult.NetworkError,
                        -> {
                            Text(
                                strings.homeFuelNoGasFound,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
