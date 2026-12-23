package app.pillion.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.pillion.core.i18n.AppStrings
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxFuelAlert
import app.pillion.core.xmax.XmaxManeuverIcon
import app.pillion.core.xmax.XmaxNavGuidance
import app.pillion.core.xmax.XmaxNowPlaying
import app.pillion.core.xmax.XmaxPhoneBattery
import app.pillion.core.xmax.XmaxSunsetInfo
import app.pillion.core.xmax.XmaxWeatherCondition
import app.pillion.core.xmax.XmaxWeatherSnapshot
import app.pillion.core.xmax.evaluateRainAlert
import app.pillion.protocol.ServiceType
import kotlinx.coroutines.delay

/** Rendered WYSIWYG preview of the exact JPEG bytes sent to the XMAX TFT. */
data class XmaxPreviewFrame(
    val image: ImageBitmap,
    val jpegBytes: Int,
)

private const val JPEG_BUDGET_BYTES = 14 * 1024

@Composable
internal fun XmaxPreviewScreen(
    controller: XmaxDashController,
    isLiveSession: Boolean,
    mediaAccessGranted: Boolean,
    onOpenMediaAccessSettings: (() -> Unit)?,
    onOpenAppInfoSettings: (() -> Unit)? = null,
    realBattery: XmaxPhoneBattery?,
    realNowPlaying: XmaxNowPlaying?,
    realNavigation: XmaxNavGuidance?,
    renderPreview: (XmaxDashState) -> XmaxPreviewFrame,
    onBack: () -> Unit,
) {
    val strings = AppStrings.current()
    val rawState by controller.state.collectAsState()
    val liveRoadBar by controller.roadBarText.collectAsState()
    var tick by remember { mutableLongStateOf(0L) }
    var showSafeZoneOverlay by remember { mutableStateOf(true) }
    var showRestrictedDialog by remember { mutableStateOf(false) }

    LaunchedEffect(rawState.activeFeedback != null) {
        while (rawState.activeFeedback != null) {
            delay(250L)
            tick++
        }
    }

    val snapshot = remember(rawState, tick) {
        controller.snapshot()
    }
    val frame = remember(snapshot) { renderPreview(snapshot) }
    val kbText = remember(frame.jpegBytes) {
        val tenths = (frame.jpegBytes * 10) / 1024
        "${tenths / 10}.${tenths % 10} KB"
    }
    val withinBudget = frame.jpegBytes <= JPEG_BUDGET_BYTES
    val budgetColor = if (withinBudget) Color(0xFF16A34A) else Color(0xFFD97706)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.previewBackCd)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (isLiveSession) strings.previewTitleLive else strings.previewTitleLocal,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "480×234 JPEG · $kbText/frame · ${if (withinBudget) "≤ 14 KB OK" else "> 14 KB"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = budgetColor,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // WYSIWYG 480x234 Obsidian Bezel
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF05070A),
            border = BorderStroke(2.dp, Color(0xFF273244)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .aspectRatio(480f / 234f),
            ) {
                Image(
                    bitmap = frame.image,
                    contentDescription = "XMAX 300 TFT Preview",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
                if (showSafeZoneOverlay) {
                    // Simulates the Yamaha left-edge Up/Down overlay column (~50 / 480 width).
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(50f / 480f)
                            .background(Color(0x662997FF))
                            .border(1.dp, Color(0xAA38BDF8)),
                        verticalArrangement = Arrangement.SpaceEvenly,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("▲", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("▼", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    // Simulates the Yamaha native bottom bar (CUR_ROAD_NAME_UPDATE svc=3, ~46 / 234 height).
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(46f / 234f)
                            .background(Color(0xE6000000))
                            .border(1.dp, Color(0xAAF59E0B)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            liveRoadBar,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                strings.previewSafeZoneToggle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = showSafeZoneOverlay,
                onCheckedChange = { showSafeZoneOverlay = it },
            )
        }

        // Spotify + Maps TBT Notification Access row
        if (onOpenMediaAccessSettings != null) {
            Spacer(Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            strings.xmaxNotifTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (mediaAccessGranted) strings.xmaxNotifGrantedSub
                            else strings.xmaxNotifMissingSub,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!mediaAccessGranted) {
                        FilledTonalButton(onClick = { showRestrictedDialog = true }) {
                            Text(strings.xmaxActionEnable)
                        }
                    } else {
                        Text(
                            strings.xmaxBadgeOk,
                            color = Color(0xFF16A34A),
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Handlebar button simulator
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    strings.previewHandlebarTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    strings.previewHandlebarHelp,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { controller.onUpPressed() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(strings.previewBtnUp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { controller.onDownPressed() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(strings.previewBtnDown, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { controller.confirmSelected(XmaxDashController.SOURCE_SELECT_49) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(strings.previewBtnSelect, maxLines = 1, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { controller.simulateNativeMenuCommand(ServiceType.APP_GO_HOME_REQUEST) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(strings.previewBtnMenu53, maxLines = 1, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { controller.simulateNativeMenuCommand(ServiceType.APP_GO_OFFICE_REQUEST) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(strings.previewBtnMenu54, maxLines = 1, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Coolwalk Hero & Telemetry Simulator
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    strings.previewHeroSimTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    strings.previewSpotifyStateLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = snapshot.nowPlaying == null,
                        onClick = { controller.updateNowPlaying(null) },
                        label = { Text(strings.previewChipIdle) },
                    )
                    FilterChip(
                        selected = snapshot.nowPlaying?.isPlaying == true,
                        onClick = {
                            controller.updateNowPlaying(
                                realNowPlaying?.copy(isPlaying = true) ?: XmaxNowPlaying(
                                    title = "Blinding Lights",
                                    artist = "The Weeknd",
                                    isPlaying = true,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipPlaying) },
                    )
                    FilterChip(
                        selected = snapshot.nowPlaying?.isPlaying == false,
                        onClick = {
                            controller.updateNowPlaying(
                                realNowPlaying?.copy(isPlaying = false) ?: XmaxNowPlaying(
                                    title = "Blinding Lights",
                                    artist = "The Weeknd",
                                    isPlaying = false,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipPaused) },
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    strings.previewTbtLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = snapshot.navGuidance == null,
                        onClick = { controller.updateNavigation(null) },
                        label = { Text(strings.previewChipNavOff) },
                    )
                    FilterChip(
                        selected = snapshot.navGuidance?.maneuver == XmaxManeuverIcon.TURN_RIGHT,
                        onClick = {
                            controller.updateNavigation(
                                realNavigation ?: XmaxNavGuidance(
                                    distance = "350 m",
                                    instruction = "Vire à direita na Av. Paulista",
                                    roadName = "Av. Paulista",
                                    eta = "2 h 15 min (168 km) · 18:55",
                                    maneuver = XmaxManeuverIcon.TURN_RIGHT,
                                    remainingDistanceText = "168 km",
                                    remainingDistanceKm = 168.0,
                                    arrivalTimeText = "18:55",
                                    arrivalMinutesOfDay = 18 * 60 + 55,
                                    remainingDurationMinutes = 135,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipRight350) },
                    )
                    FilterChip(
                        selected = snapshot.navGuidance?.maneuver == XmaxManeuverIcon.ROUNDABOUT,
                        onClick = {
                            controller.updateNavigation(
                                XmaxNavGuidance(
                                    distance = "120 m",
                                    instruction = "Rotatória · 2ª saída",
                                    roadName = "Rod. dos Bandeirantes",
                                    eta = "18 min (14 km) · 15:25",
                                    maneuver = XmaxManeuverIcon.ROUNDABOUT,
                                    remainingDistanceText = "14 km",
                                    remainingDistanceKm = 14.0,
                                    arrivalTimeText = "15:25",
                                    arrivalMinutesOfDay = 15 * 60 + 25,
                                    remainingDurationMinutes = 18,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipRoundabout) },
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    strings.previewBatterySpeedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = snapshot.battery == realBattery && realBattery != null,
                        onClick = { controller.updateBattery(realBattery ?: XmaxPhoneBattery(84, false)) },
                        label = { Text(strings.previewChipReal) },
                    )
                    FilterChip(
                        selected = snapshot.battery == XmaxPhoneBattery(18, false),
                        onClick = { controller.updateBattery(XmaxPhoneBattery(18, false)) },
                        label = { Text("18%") },
                    )
                    FilterChip(
                        selected = snapshot.liveMapReady,
                        onClick = { controller.setLiveMapReady(!snapshot.liveMapReady) },
                        label = { Text(strings.previewChipLiveMapReady) },
                    )
                    FilterChip(
                        selected = snapshot.speed?.value == 72,
                        onClick = {
                            if (snapshot.speed == null) controller.simulateSpeed(72)
                            else controller.clearSpeed()
                        },
                        label = { Text("svc65") },
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    strings.previewWeatherLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val hasRainAlert = snapshot.weather?.let(::evaluateRainAlert) != null
                    FilterChip(
                        selected = snapshot.weather == null,
                        onClick = { controller.updateWeather(null) },
                        label = { Text(strings.previewChipWeatherOff) },
                    )
                    FilterChip(
                        selected = snapshot.weather != null && !hasRainAlert,
                        onClick = {
                            controller.updateWeather(
                                XmaxWeatherSnapshot(
                                    temperatureC = 24,
                                    condition = XmaxWeatherCondition.CLEAR,
                                    localRainProbPct = 10,
                                    localRainMmPerH = 0.0,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipWeatherDry) },
                    )
                    FilterChip(
                        selected = hasRainAlert,
                        onClick = {
                            controller.updateWeather(
                                XmaxWeatherSnapshot(
                                    temperatureC = 21,
                                    condition = XmaxWeatherCondition.CLOUDY,
                                    localRainProbPct = 20,
                                    localRainMmPerH = 0.0,
                                    aheadRainProbPct = 75,
                                    aheadRainMmPerH = 2.4,
                                    aheadDistanceKm = 15,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipWeatherRain) },
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    strings.previewCopilotLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = snapshot.etaAfterSunset,
                        onClick = {
                            if (snapshot.etaAfterSunset) {
                                controller.simulateSunsetComparison(null)
                            } else {
                                if (snapshot.navGuidance == null) {
                                    controller.updateNavigation(
                                        XmaxNavGuidance(
                                            distance = "350 m",
                                            instruction = "Vire à direita na Av. Paulista",
                                            roadName = "Av. Paulista",
                                            eta = "2 h 15 min (168 km) · 18:55",
                                            maneuver = XmaxManeuverIcon.TURN_RIGHT,
                                            remainingDistanceText = "168 km",
                                            remainingDistanceKm = 168.0,
                                            arrivalTimeText = "18:55",
                                            arrivalMinutesOfDay = 18 * 60 + 55,
                                            remainingDurationMinutes = 135,
                                        ),
                                    )
                                }
                                controller.simulateSunsetComparison(
                                    sunset = XmaxSunsetInfo(
                                        minutesOfDay = 18 * 60 + 10,
                                        timeText = "18:10",
                                        dayKey = 2026356,
                                    ),
                                    simulatedNowMinutesOfDay = 16 * 60 + 40,
                                )
                            }
                        },
                        label = { Text(strings.previewChipAfterSunset) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = { controller.simulatePreSunsetAlert(45) },
                        label = { Text(strings.previewChipSunset45) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = { controller.simulateBreakReminder(90) },
                        label = { Text(strings.previewChipBreak90) },
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    strings.previewFuelLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = false,
                        onClick = {
                            controller.simulateFuelAlert(
                                XmaxFuelAlert.LowRange(estimatedRemainingKm = 55, critical = false),
                            )
                        },
                        label = { Text(strings.previewChipFuelLow) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            controller.simulateFuelAlert(
                                XmaxFuelAlert.RouteExceedsRange(
                                    estimatedRemainingKm = 110,
                                    remainingRouteKm = 168,
                                ),
                            )
                        },
                        label = { Text(strings.previewChipFuelRoute) },
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            controller.simulateFuelAlert(
                                XmaxFuelAlert.LowRange(estimatedRemainingKm = 55, critical = false),
                                nearestStationKm = 4.0,
                            )
                        },
                        label = { Text(strings.previewChipFuelStation) },
                    )
                }

                Spacer(Modifier.height(6.dp))
                val silentSpeed = snapshot.speed?.let { "${it.value} ${it.unit.label}" } ?: "--"
                Text(
                    "${strings.previewSilentSpeedPrefix}$silentSpeed${strings.previewSilentSpeedSuffix}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showRestrictedDialog && onOpenMediaAccessSettings != null) {
        NotificationAccessGuideDialog(
            strings = strings,
            onOpenNotificationAccess = {
                showRestrictedDialog = false
                onOpenMediaAccessSettings()
            },
            onOpenAppInfo = onOpenAppInfoSettings?.let { openAppInfo ->
                {
                    showRestrictedDialog = false
                    openAppInfo()
                }
            },
            onDismiss = { showRestrictedDialog = false },
        )
    }
}
