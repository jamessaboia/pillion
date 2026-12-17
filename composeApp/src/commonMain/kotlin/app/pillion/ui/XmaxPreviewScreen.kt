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
import app.pillion.core.xmax.XmaxDashController
import app.pillion.core.xmax.XmaxDashState
import app.pillion.protocol.ServiceType
import kotlinx.coroutines.delay

/** Rendered WYSIWYG preview of the exact JPEG bytes sent to the XMAX TFT. */
data class XmaxPreviewFrame(
    val image: ImageBitmap,
    val jpegBytes: Int,
)

@Composable
internal fun XmaxPreviewScreen(
    controller: XmaxDashController,
    isLiveSession: Boolean,
    renderPreview: (XmaxDashState) -> XmaxPreviewFrame,
    clockProvider: () -> String,
    onBack: () -> Unit,
) {
    val rawState by controller.state.collectAsState()
    var tick by remember { mutableLongStateOf(0L) }
    var showSafeZoneOverlay by remember { mutableStateOf(false) }

    LaunchedEffect(rawState.activeFeedback != null) {
        while (true) {
            delay(if (rawState.activeFeedback != null) 250L else 15_000L)
            tick++
        }
    }

    val clockText = remember(tick) { clockProvider() }
    val snapshot = remember(rawState, clockText, tick) {
        controller.snapshot(clockText)
    }
    val frame = remember(snapshot) { renderPreview(snapshot) }
    val kbText = remember(frame.jpegBytes) {
        val tenths = (frame.jpegBytes * 10) / 1024
        "${tenths / 10}.${tenths % 10} KB"
    }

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
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(Modifier.weight(1f)) {
                Text(
                    if (isLiveSession) "XMAX Dash Live" else "XMAX Dash Preview",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "480×234 JPEG · $kbText/frame",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // WYSIWYG 480x234 TFT Bezel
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
                    // Simulates the Yamaha left-edge Up/Down overlay column (~30 / 480 width).
                    Column(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(30f / 480f)
                            .background(Color(0x662997FF))
                            .border(1.dp, Color(0xAA38BDF8)),
                        verticalArrangement = Arrangement.SpaceEvenly,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("▲", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text("▼", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                "Show Yamaha ▲/▼ left overlay guide",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Switch(
                checked = showSafeZoneOverlay,
                onCheckedChange = { showSafeZoneOverlay = it },
            )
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
                    "Handlebar Simulator",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "Tap ▲ twice quickly (≤650 ms) or press Select (49) to confirm the focused app.",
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
                        Text("▲ Up (51)", fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { controller.onDownPressed() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("▼ Down (52)", fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = { controller.confirmSelected(XmaxDashController.SOURCE_SELECT_49) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Select (49)")
                    }
                    OutlinedButton(
                        onClick = { controller.simulateNativeMenuCommand(ServiceType.APP_GO_HOME_REQUEST) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text("Menu (53)")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Speed telemetry (svc=65) simulator
        Surface(
            shape = RoundedCornerShape(14.dp),
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    "Speed Telemetry Simulator (svc=65)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val currentSpeed = snapshot.speed?.value
                    FilterChip(
                        selected = currentSpeed == null,
                        onClick = { controller.clearSpeed() },
                        label = { Text("--") },
                    )
                    listOf(0, 42, 88, 115).forEach { kmh ->
                        FilterChip(
                            selected = currentSpeed == kmh,
                            onClick = { controller.simulateSpeed(kmh) },
                            label = { Text("$kmh") },
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (isLiveSession) "Connected to live XMAX Dash session."
                    else "Offline preview — detects Google Maps, Waze, and Spotify installed on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
