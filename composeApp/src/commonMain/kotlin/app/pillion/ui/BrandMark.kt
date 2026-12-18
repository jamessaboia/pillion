package app.pillion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Pure vector "Horizon Crest" emblem for **XMAX Ride**:
 * - Obsidian asphalt badge (`#090C10`) with subtle metallic rim (`#1E3A5F`).
 * - Yamaha Touring Blue (`#2997FF`) -> Cyan (`#38BDF8`) forward navigation chevron.
 * - Twin angled side blades inspired by the Yamaha XMAX 300 "X" LED headlight signature.
 */
@Composable
internal fun XmaxRideLogo(
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val r = w * 0.24f

        // Obsidian badge fill with subtle deep-blue radial depth
        drawRoundRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF122640), Color(0xFF090C10)),
                center = Offset(w * 0.5f, h * 0.36f),
                radius = w * 0.68f,
            ),
            cornerRadius = CornerRadius(r, r),
        )

        // Subtle metallic rim
        drawRoundRect(
            color = Color(0xFF23395B),
            cornerRadius = CornerRadius(r, r),
            style = Stroke(width = w * 0.032f),
        )

        // XMAX-inspired angled side blades (subtle cyan-slate wings)
        val wingStroke = Stroke(width = w * 0.055f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val leftWing = Path().apply {
            moveTo(w * 0.19f, h * 0.32f)
            lineTo(w * 0.29f, h * 0.50f)
            lineTo(w * 0.19f, h * 0.68f)
        }
        val rightWing = Path().apply {
            moveTo(w * 0.81f, h * 0.32f)
            lineTo(w * 0.71f, h * 0.50f)
            lineTo(w * 0.81f, h * 0.68f)
        }
        drawPath(leftWing, color = Color(0xFF38BDF8).copy(alpha = 0.72f), style = wingStroke)
        drawPath(rightWing, color = Color(0xFF38BDF8).copy(alpha = 0.72f), style = wingStroke)

        // Forward touring navigation chevron in Yamaha Touring Blue -> Cyan
        val chevron = Path().apply {
            moveTo(w * 0.50f, h * 0.20f)
            lineTo(w * 0.70f, h * 0.74f)
            lineTo(w * 0.50f, h * 0.62f)
            lineTo(w * 0.30f, h * 0.74f)
            close()
        }
        drawPath(
            path = chevron,
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF56C2FF), Color(0xFF2997FF), Color(0xFF1464D6)),
                startY = h * 0.20f,
                endY = h * 0.76f,
            ),
        )

        // Crisp center speed/horizon highlight line
        drawLine(
            color = Color(0xFFE0F2FE).copy(alpha = 0.9f),
            start = Offset(w * 0.50f, h * 0.30f),
            end = Offset(w * 0.50f, h * 0.56f),
            strokeWidth = w * 0.036f,
            cap = StrokeCap.Round,
        )
    }
}
