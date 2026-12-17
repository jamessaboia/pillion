package app.pillion.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import app.pillion.core.xmax.XmaxAppId
import app.pillion.core.xmax.XmaxDashState
import app.pillion.core.xmax.XmaxFeedbackKind
import app.pillion.core.xmax.XmaxMenuItem
import java.io.ByteArrayOutputStream

/**
 * High-contrast dark Canvas renderer for the Yamaha XMAX 300 TFT (`480x234`).
 *
 * Designed for sunlight legibility and compact JPEG payloads (~3-5 KB/frame at quality 55)
 * so Bluetooth Classic RFCOMM stays near 14-16 FPS. Reserves a 30 px dark left gutter so
 * the XMAX cluster's native Up/Down arrow overlay never obscures telemetry text.
 */
object XmaxDashRenderer {
    const val DEFAULT_WIDTH = 480
    const val DEFAULT_HEIGHT = 234
    const val SAFE_LEFT_MARGIN_PX = 30f
    const val DEFAULT_JPEG_QUALITY = 55

    private const val BASE_W = 480f
    private const val BASE_H = 234f

    private val COLOR_BG = Color.parseColor("#090C10")
    private val COLOR_CARD = Color.parseColor("#0F141D")
    private val COLOR_CARD_BORDER = Color.parseColor("#1E293B")
    private val COLOR_CARD_FOCUSED = Color.parseColor("#13233A")
    private val COLOR_YAMAHA_BLUE = Color.parseColor("#2997FF")
    private val COLOR_CYAN = Color.parseColor("#38BDF8")
    private val COLOR_GREEN = Color.parseColor("#22C55E")
    private val COLOR_GREEN_TEXT = Color.parseColor("#4ADE80")
    private val COLOR_AMBER = Color.parseColor("#F59E0B")
    private val COLOR_TEXT_PRIMARY = Color.WHITE
    private val COLOR_TEXT_SECONDARY = Color.parseColor("#CBD5E1")
    private val COLOR_TEXT_MUTED = Color.parseColor("#94A3B8")
    private val COLOR_TEXT_DIM = Color.parseColor("#64748B")
    private val COLOR_SUBTITLE_FOCUSED = Color.parseColor("#93C5FD")

    fun renderJpeg(
        state: XmaxDashState,
        width: Int = DEFAULT_WIDTH,
        height: Int = DEFAULT_HEIGHT,
        jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    ): ByteArray {
        val safeW = width.coerceAtLeast(160)
        val safeH = height.coerceAtLeast(100)
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            draw(canvas, state, safeW, safeH)
            val out = ByteArrayOutputStream(6144)
            bitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(30, 85), out)
            return out.toByteArray()
        } finally {
            bitmap.recycle()
        }
    }

    fun draw(canvas: Canvas, state: XmaxDashState, width: Int, height: Int) {
        canvas.drawColor(COLOR_BG)
        canvas.save()
        canvas.scale(width / BASE_W, height / BASE_H)
        try {
            drawTelemetryColumn(canvas, state)
            drawLauncherDeck(canvas, state)
            drawBottomStrip(canvas, state)
        } finally {
            canvas.restore()
        }
    }

    private fun drawTelemetryColumn(canvas: Canvas, state: XmaxDashState) {
        val left = SAFE_LEFT_MARGIN_PX + 2f // 32f
        val top = 12f
        val right = 176f
        val bottom = 196f
        val cx = (left + right) / 2f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        val cardRect = RectF(left, top, right, bottom)
        canvas.drawRoundRect(cardRect, 12f, 12f, fillPaint)
        canvas.drawRoundRect(cardRect, 12f, 12f, strokePaint)

        // Header: status dot + XMAX + state pill
        val statusColor = when {
            state.linkConnected -> COLOR_GREEN
            state.isPreview -> COLOR_CYAN
            else -> COLOR_AMBER
        }
        val statusLabel = when {
            state.linkConnected -> "LIVE"
            state.isPreview -> "SIM"
            else -> "WAIT"
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = statusColor }
        canvas.drawCircle(left + 13f, top + 16f, 4f, dotPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 10.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText("XMAX DASH", left + 22f, top + 20f, headerPaint)

        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = statusColor
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }
        canvas.drawText(statusLabel, right - 10f, top + 20f, statusPaint)

        // Speedometer value
        val speedText = state.speed?.value?.toString() ?: "--"
        val speedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_PRIMARY
            textSize = if (speedText.length >= 3) 48f else 54f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(speedText, cx, top + 104f, speedPaint)

        // Speed unit
        val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_MUTED
            textSize = 13f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(state.speed?.unit?.label ?: "km/h", cx, top + 124f, unitPaint)

        // Divider
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CARD_BORDER
            strokeWidth = 1f
        }
        canvas.drawLine(left + 16f, top + 140f, right - 16f, top + 140f, dividerPaint)

        // Clock
        val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_TEXT_SECONDARY
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText(state.clockText, cx, top + 168f, clockPaint)
    }

    private fun drawLauncherDeck(canvas: Canvas, state: XmaxDashState) {
        val left = 186f
        val right = 468f
        val cardHeight = 56f
        val gap = 8f
        val startTop = 12f

        state.items.take(3).forEachIndexed { index, item ->
            val top = startTop + index * (cardHeight + gap)
            val bottom = top + cardHeight
            drawAppCard(
                canvas = canvas,
                item = item,
                rect = RectF(left, top, right, bottom),
                focused = index == state.selectedIndex,
            )
        }
    }

    private fun drawAppCard(
        canvas: Canvas,
        item: XmaxMenuItem,
        rect: RectF,
        focused: Boolean,
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_CARD_FOCUSED else COLOR_CARD
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_YAMAHA_BLUE else COLOR_CARD_BORDER
            style = Paint.Style.STROKE
            strokeWidth = if (focused) 2.5f else 1.2f
        }
        canvas.drawRoundRect(rect, 11f, 11f, bgPaint)
        canvas.drawRoundRect(rect, 11f, 11f, borderPaint)

        if (focused) {
            val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CYAN }
            canvas.drawRoundRect(
                RectF(rect.left + 5f, rect.top + 10f, rect.left + 9f, rect.bottom - 10f),
                2f,
                2f,
                indicatorPaint,
            )
        }

        // Geometric icon badge
        val iconRect = RectF(rect.left + 16f, rect.top + 10f, rect.left + 52f, rect.top + 46f)
        drawAppIcon(canvas, item.id, iconRect, focused)

        // Title & subtitle
        val textLeft = rect.left + 64f
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_TEXT_PRIMARY else COLOR_TEXT_SECONDARY
            textSize = 17f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(item.label, textLeft, rect.top + 25f, titlePaint)

        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (focused) COLOR_SUBTITLE_FOCUSED else COLOR_TEXT_DIM
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textAlign = Paint.Align.LEFT
        }
        canvas.drawText(item.subtitle, textLeft, rect.top + 42f, subtitlePaint)

        // Right-aligned install status badge
        val badgeText = if (item.installed) "READY" else "NO APP"
        val badgeBgColor = if (item.installed) Color.parseColor("#0D2B1D") else Color.parseColor("#1B2230")
        val badgeTextColor = if (item.installed) COLOR_GREEN_TEXT else COLOR_TEXT_MUTED
        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = badgeTextColor
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val pillWidth = 50f
        val pillHeight = 20f
        val pillRight = rect.right - 10f
        val pillLeft = pillRight - pillWidth
        val pillTop = rect.centerY() - pillHeight / 2f
        val pillRect = RectF(pillLeft, pillTop, pillRight, pillTop + pillHeight)

        val pillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = badgeBgColor }
        canvas.drawRoundRect(pillRect, 6f, 6f, pillFill)
        val baseline = pillRect.centerY() - (badgePaint.ascent() + badgePaint.descent()) / 2f
        canvas.drawText(badgeText, pillRect.centerX(), baseline, badgePaint)
    }

    private fun drawAppIcon(canvas: Canvas, id: XmaxAppId, rect: RectF, focused: Boolean) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        when (id) {
            XmaxAppId.GOOGLE_MAPS -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (focused) Color.parseColor("#113527") else Color.parseColor("#0E261D")
                }
                canvas.drawRoundRect(rect, 9f, 9f, bg)
                val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#34D399") }
                canvas.drawCircle(cx, cy - 3f, 8f, pinPaint)
                val tip = Path().apply {
                    moveTo(cx - 6.8f, cy + 1f)
                    lineTo(cx, cy + 12f)
                    lineTo(cx + 6.8f, cy + 1f)
                    close()
                }
                canvas.drawPath(tip, pinPaint)
                val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_BG }
                canvas.drawCircle(cx, cy - 3f, 3.2f, holePaint)
            }
            XmaxAppId.WAZE -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (focused) Color.parseColor("#0F3244") else Color.parseColor("#0D2533")
                }
                canvas.drawRoundRect(rect, 9f, 9f, bg)
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CYAN }
                canvas.drawOval(RectF(cx - 10f, cy - 8f, cx + 10f, cy + 8f), bodyPaint)
                val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0EA5E9") }
                canvas.drawCircle(cx - 5f, cy + 9f, 2.5f, wheelPaint)
                canvas.drawCircle(cx + 5f, cy + 9f, 2.5f, wheelPaint)
                val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_BG }
                canvas.drawCircle(cx - 3.5f, cy - 1.5f, 1.7f, eyePaint)
                canvas.drawCircle(cx + 3.5f, cy - 1.5f, 1.7f, eyePaint)
            }
            XmaxAppId.SPOTIFY -> {
                val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#1DB954")
                }
                canvas.drawCircle(cx, cy, rect.width() / 2f, bg)
                val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = COLOR_BG
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                }
                wavePaint.strokeWidth = 2.6f
                canvas.drawArc(RectF(cx - 11f, cy - 6f, cx + 11f, cy + 10f), 215f, 110f, false, wavePaint)
                wavePaint.strokeWidth = 2.2f
                canvas.drawArc(RectF(cx - 9f, cy - 1f, cx + 9f, cy + 13f), 218f, 104f, false, wavePaint)
                wavePaint.strokeWidth = 1.9f
                canvas.drawArc(RectF(cx - 7f, cy + 4f, cx + 7f, cy + 16f), 222f, 96f, false, wavePaint)
            }
        }
    }

    private fun drawBottomStrip(canvas: Canvas, state: XmaxDashState) {
        val rect = RectF(SAFE_LEFT_MARGIN_PX + 2f, 204f, 468f, 226f)
        val feedback = state.activeFeedback

        if (feedback == null) {
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COLOR_CARD }
            canvas.drawRoundRect(rect, 6f, 6f, barPaint)

            val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_TEXT_MUTED
                textSize = 11f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                textAlign = Paint.Align.CENTER
            }
            val baseline = rect.centerY() - (hintPaint.ascent() + hintPaint.descent()) / 2f
            canvas.drawText("▲▼ Move   •   ▲▲ or Select: Open", rect.centerX(), baseline, hintPaint)
            return
        }

        val (fillColor, borderColor, textColor) = when (feedback.kind) {
            XmaxFeedbackKind.CONFIRMED -> Triple(
                Color.parseColor("#123B26"),
                COLOR_GREEN,
                Color.parseColor("#DCFCE7"),
            )
            XmaxFeedbackKind.NOT_INSTALLED -> Triple(
                Color.parseColor("#3B280D"),
                COLOR_AMBER,
                Color.parseColor("#FEF3C7"),
            )
            XmaxFeedbackKind.DIAGNOSTIC -> Triple(
                Color.parseColor("#0F2D42"),
                COLOR_CYAN,
                Color.parseColor("#E0F2FE"),
            )
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = 1.4f
        }
        canvas.drawRoundRect(rect, 6f, 6f, fillPaint)
        canvas.drawRoundRect(rect, 6f, 6f, borderPaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val text = ellipsize(feedback.message, textPaint, rect.width() - 16f)
        val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(text, rect.centerX(), baseline, textPaint)
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 3 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }
}
