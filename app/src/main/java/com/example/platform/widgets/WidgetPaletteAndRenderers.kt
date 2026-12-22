package com.example.platform.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.R
import com.example.domain.SolarEvents
import com.example.domain.SolarEventsCalculator
import com.example.domain.SolarState
import com.example.domain.TimeFormatting
import com.example.domain.WidgetPaletteId
import com.example.feature.worldclock.GlobeGeometry
import com.example.feature.worldclock.GlobeTextureData
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class WidgetPaletteColors(
    val id: WidgetPaletteId,
    val bgStart: Int,
    val bgEnd: Int,
    val surface: Int,
    val border: Int,
    val accent: Int,
    val accentSoft: Int,
    val secondary: Int,
    val text: Int,
    val muted: Int,
    val backgroundRes: Int
)

object WidgetPalettes {
    val MIDNIGHT_PLUM = WidgetPaletteColors(
        id = WidgetPaletteId.MIDNIGHT_PLUM,
        bgStart = Color.parseColor("#FF24142B"),
        bgEnd = Color.parseColor("#FF100A14"),
        surface = Color.parseColor("#FF2C1933"),
        border = Color.parseColor("#33FFFFFF"),
        accent = Color.parseColor("#FFFF8296"),
        accentSoft = Color.parseColor("#44FF8296"),
        secondary = Color.parseColor("#FFB9A5DF"),
        text = Color.parseColor("#FFF8F2FC"),
        muted = Color.parseColor("#FFC4B3D1"),
        backgroundRes = R.drawable.widget_bg_plum
    )

    val CORAL = WidgetPaletteColors(
        id = WidgetPaletteId.CORAL,
        bgStart = Color.parseColor("#FFFF9BA9"),
        bgEnd = Color.parseColor("#FFFF7789"),
        surface = Color.parseColor("#33FFFFFF"),
        border = Color.parseColor("#403B111C"),
        accent = Color.parseColor("#FF4A1220"),
        accentSoft = Color.parseColor("#2A4A1220"),
        secondary = Color.parseColor("#FF6E2434"),
        text = Color.parseColor("#FF2A0C14"),
        muted = Color.parseColor("#CC4A1924"),
        backgroundRes = R.drawable.widget_bg_coral
    )

    val OCEAN = WidgetPaletteColors(
        id = WidgetPaletteId.OCEAN,
        bgStart = Color.parseColor("#FF1D415A"),
        bgEnd = Color.parseColor("#FF0B1C28"),
        surface = Color.parseColor("#FF153247"),
        border = Color.parseColor("#33CBEFFF"),
        accent = Color.parseColor("#FF6AD6F6"),
        accentSoft = Color.parseColor("#386AD6F6"),
        secondary = Color.parseColor("#FFA6D4FF"),
        text = Color.parseColor("#FFF0FAFF"),
        muted = Color.parseColor("#FFA9C7DA"),
        backgroundRes = R.drawable.widget_bg_ocean
    )

    val GRAPHITE = WidgetPaletteColors(
        id = WidgetPaletteId.GRAPHITE,
        bgStart = Color.parseColor("#FF24262C"),
        bgEnd = Color.parseColor("#FF111216"),
        surface = Color.parseColor("#FF1C1E24"),
        border = Color.parseColor("#2FFFFFFF"),
        accent = Color.parseColor("#FFE4E8F0"),
        accentSoft = Color.parseColor("#2CE4E8F0"),
        secondary = Color.parseColor("#FF9EA8BC"),
        text = Color.parseColor("#FFF4F6FA"),
        muted = Color.parseColor("#FFA8B0BE"),
        backgroundRes = R.drawable.widget_bg_graphite
    )

    fun resolve(id: WidgetPaletteId): WidgetPaletteColors = when (id) {
        WidgetPaletteId.MIDNIGHT_PLUM -> MIDNIGHT_PLUM
        WidgetPaletteId.CORAL -> CORAL
        WidgetPaletteId.OCEAN -> OCEAN
        WidgetPaletteId.GRAPHITE -> GRAPHITE
    }
}

/**
 * Pure offscreen Earth day/night terminator bitmap renderer for the Earth widget (DL-080).
 * Reuses [TimeFormatting.computeSunDirection] and [GlobeTextureData.renderGlobePixels]
 * (zero OpenGL, zero network images, bounded memory). Falls back cleanly to the vector
 * [GlobeGeometry] terminator when bundled raw textures are unavailable (e.g., JVM unit tests).
 */
object EarthWidgetBitmapRenderer {
    const val DEFAULT_SIZE_PX = 256
    const val MAX_SIZE_PX = 320

    internal fun observerCameraRotation(observerLatDeg: Double, observerLonDeg: Double): Pair<Float, Float> =
        Math.toRadians(observerLatDeg.coerceIn(-90.0, 90.0)).toFloat() to
            -Math.toRadians(observerLonDeg.coerceIn(-180.0, 180.0)).toFloat()

    fun render(
        context: Context?,
        instantMillis: Long,
        observerLatDeg: Double? = null,
        observerLonDeg: Double? = null,
        palette: WidgetPaletteColors = WidgetPalettes.OCEAN,
        sizePx: Int = DEFAULT_SIZE_PX,
        textureOverride: GlobeTextureData? = null
    ): Bitmap {
        val clampedSize = sizePx.coerceIn(96, MAX_SIZE_PX)
        val sun = TimeFormatting.computeSunDirection(instantMillis)

        // Orient camera toward the confirmed observer if provided, otherwise toward the subsolar hemisphere
        val hasValidObserver = observerLatDeg != null && observerLonDeg != null &&
            !observerLatDeg.isNaN() && !observerLonDeg.isNaN() &&
            observerLatDeg in -90.0..90.0 && observerLonDeg in -180.0..180.0
        val (rotX, rotY) = if (hasValidObserver) {
            observerCameraRotation(observerLatDeg!!, observerLonDeg!!)
        } else {
            0.35f to (-kotlin.math.atan2(sun.x, sun.z) + 0.55).toFloat()
        }

        val texture = textureOverride ?: context?.let { runCatching { GlobeTextureData.load(it) }.getOrNull() }
        val bmp = Bitmap.createBitmap(clampedSize, clampedSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        if (texture != null) {
            val pixels = IntArray(clampedSize * clampedSize)
            texture.renderGlobePixels(
                outPixels = pixels,
                renderSize = clampedSize,
                rotX = rotX,
                rotY = rotY,
                zoom = 1.0f,
                sunX = sun.x,
                sunY = sun.y,
                sunZ = sun.z,
                isDarkTheme = palette.id != WidgetPaletteId.CORAL,
                fastMode = false
            )
            val sphereBmp = Bitmap.createBitmap(clampedSize, clampedSize, Bitmap.Config.ARGB_8888)
            sphereBmp.setPixels(pixels, 0, clampedSize, 0, 0, clampedSize, clampedSize)
            canvas.drawBitmap(sphereBmp, 0f, 0f, null)
            sphereBmp.recycle()
        } else {
            drawVectorFallbackGlobe(canvas, clampedSize, rotX, rotY, sun.x, sun.y, sun.z, palette)
        }

        // Subtle atmospheric limb ring around the Earth disc
        val cx = clampedSize * 0.5f
        val cy = clampedSize * 0.5f
        val r = clampedSize * 0.46f
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (clampedSize * 0.012f).coerceAtLeast(1.5f)
            color = Color.argb(120, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent))
        }
        canvas.drawCircle(cx, cy, r, rimPaint)

        // Subtle observer pin if confirmed
        if (hasValidObserver) {
            val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.accent
                style = Paint.Style.FILL
            }
            val pinRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeWidth = (clampedSize * 0.014f).coerceAtLeast(2f)
            }
            val pinR = (clampedSize * 0.022f).coerceAtLeast(3.5f)
            canvas.drawCircle(cx, cy, pinR, pinPaint)
            canvas.drawCircle(cx, cy, pinR, pinRing)
        }

        return bmp
    }

    private fun drawVectorFallbackGlobe(
        canvas: Canvas,
        size: Int,
        rotX: Float,
        rotY: Float,
        sunX: Double,
        sunY: Double,
        sunZ: Double,
        palette: WidgetPaletteColors
    ) {
        val cx = size * 0.5f
        val cy = size * 0.5f
        val r = size * 0.46f

        val oceanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - r * 0.35f,
                cy - r * 0.3f,
                r * 1.4f,
                intArrayOf(Color.parseColor("#FF2A6D9B"), Color.parseColor("#FF0F2D4A"), Color.parseColor("#FF071626")),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, oceanPaint)

        // Draw crisp clip path for terminator shadow using shared GlobeGeometry math
        val clipPath = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)

        val nightShadow = GlobeGeometry.buildShadowCap(
            sunX = sunX,
            sunY = sunY,
            sunZ = sunZ,
            rotX = rotX,
            rotY = rotY
        )
        if (nightShadow.size >= 3) {
            val shadowPath = Path().apply {
                moveTo(cx + nightShadow[0].x * r, cy + nightShadow[0].y * r)
                for (i in 1 until nightShadow.size) {
                    lineTo(cx + nightShadow[i].x * r, cy + nightShadow[i].y * r)
                }
                close()
            }
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, 8, 12, 26)
                style = Paint.Style.FILL
            }
            canvas.drawPath(shadowPath, shadowPaint)
        }

        // Subtle graticule lines for unmistakable Earth geometry in fallback mode
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(46, 210, 238, 255)
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawOval(RectF(cx - r * 0.52f, cy - r, cx + r * 0.52f, cy + r), gridPaint)
        canvas.drawLine(cx - r, cy, cx + r, cy, gridPaint)
        canvas.drawLine(cx, cy - r, cx, cy + r, gridPaint)

        canvas.restore()

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(80, Color.red(palette.secondary), Color.green(palette.secondary), Color.blue(palette.secondary))
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        canvas.drawCircle(cx, cy, r, borderPaint)
    }
}

data class DayTimelineInput(
    val instantMillis: Long,
    val zoneId: String,
    val use24Hour: Boolean,
    val solarEvents: SolarEvents,
    val bedMinutesOfDay: Int? = null,
    val wakeMinutesOfDay: Int? = null,
    val palette: WidgetPaletteColors = WidgetPalettes.MIDNIGHT_PLUM,
    val sunriseLabel: String = "Sunrise",
    val sunsetLabel: String = "Sunset",
    val bedLabel: String = "Bed",
    val wakeLabel: String = "Wake",
    val unavailableLabel: String = "Set location for sun times",
    val polarDayLabel: String = "Polar day",
    val polarNightLabel: String = "Polar night"
)

data class TimelineMarkerPosition(
    val key: String,
    val minutesOfDay: Int,
    val fraction: Float,
    val label: String
)

/**
 * Pure offscreen bitmap renderer for the Day Timeline widget (DL-080).
 * Draws a crisp 24 h axis shaded by day/night/twilight with 4 distinct labeled markers:
 * Bedtime, Wake-up, Sunrise, Sunset, plus a current-time indicator.
 */
object DayTimelineWidgetBitmapRenderer {
    const val DEFAULT_WIDTH_PX = 640
    const val DEFAULT_HEIGHT_PX = 160

    fun computeMarkerPositions(input: DayTimelineInput): List<TimelineMarkerPosition> {
        val out = mutableListOf<TimelineMarkerPosition>()
        input.bedMinutesOfDay?.takeIf { it in 0..1439 }?.let { min ->
            out += TimelineMarkerPosition("bed", min, min / 1440f, input.bedLabel)
        }
        input.wakeMinutesOfDay?.takeIf { it in 0..1439 }?.let { min ->
            out += TimelineMarkerPosition("wake", min, min / 1440f, input.wakeLabel)
        }
        input.solarEvents.sunriseMinutesOfDay?.takeIf { it in 0..1439 }?.let { min ->
            out += TimelineMarkerPosition("sunrise", min, min / 1440f, input.sunriseLabel)
        }
        input.solarEvents.sunsetMinutesOfDay?.takeIf { it in 0..1439 }?.let { min ->
            out += TimelineMarkerPosition("sunset", min, min / 1440f, input.sunsetLabel)
        }
        return out
    }

    fun render(
        input: DayTimelineInput,
        widthPx: Int = DEFAULT_WIDTH_PX,
        heightPx: Int = DEFAULT_HEIGHT_PX
    ): Bitmap {
        val w = widthPx.coerceIn(220, 900)
        val h = heightPx.coerceIn(96, 260)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val padX = w * 0.055f
        val barLeft = padX
        val barRight = w - padX
        val barW = (barRight - barLeft).coerceAtLeast(10f)
        val barTop = h * 0.44f
        val barH = (h * 0.16f).coerceIn(14f, 28f)
        val barRect = RectF(barLeft, barTop, barRight, barTop + barH)
        val barRadius = barH * 0.5f

        val p = input.palette
        val solar = input.solarEvents

        // Base night/day/twilight track gradient
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val nightCol = if (p.id == WidgetPaletteId.CORAL) Color.parseColor("#664A1220") else Color.parseColor("#FF19182E")
        val dayCol = when (p.id) {
            WidgetPaletteId.CORAL -> Color.parseColor("#FFFFE5B8")
            WidgetPaletteId.OCEAN -> Color.parseColor("#FF68C9EC")
            WidgetPaletteId.GRAPHITE -> Color.parseColor("#FFCBD4E4")
            WidgetPaletteId.MIDNIGHT_PLUM -> Color.parseColor("#FFF4B88E")
        }
        val dawnCol = if (p.id == WidgetPaletteId.CORAL) Color.parseColor("#FFFF9BA0") else Color.parseColor("#FFC86D7C")

        val shader = when (solar.state) {
            SolarState.DAY, SolarState.NIGHT -> {
                val sr = ((solar.sunriseMinutesOfDay ?: 360) / 1440f).coerceIn(0.02f, 0.90f)
                val ss = ((solar.sunsetMinutesOfDay ?: 1080) / 1440f).coerceIn(sr + 0.05f, 0.98f)
                val tw = 0.045f
                val stops = floatArrayOf(
                    0f,
                    (sr - tw).coerceAtLeast(0.001f),
                    sr,
                    ((sr + ss) * 0.5f).coerceIn(sr + 0.01f, ss - 0.01f),
                    ss,
                    (ss + tw).coerceAtMost(0.999f),
                    1f
                )
                LinearGradient(
                    barLeft, barTop, barRight, barTop,
                    intArrayOf(nightCol, nightCol, dawnCol, dayCol, dawnCol, nightCol, nightCol),
                    stops,
                    Shader.TileMode.CLAMP
                )
            }
            SolarState.POLAR_DAY -> LinearGradient(
                barLeft, barTop, barRight, barTop,
                intArrayOf(dayCol, dayCol), null, Shader.TileMode.CLAMP
            )
            SolarState.POLAR_NIGHT, SolarState.UNAVAILABLE -> LinearGradient(
                barLeft, barTop, barRight, barTop,
                intArrayOf(nightCol, nightCol), null, Shader.TileMode.CLAMP
            )
        }
        trackPaint.shader = shader
        canvas.drawRoundRect(barRect, barRadius, barRadius, trackPaint)

        // Subtle track outline
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
            color = Color.argb(65, Color.red(p.text), Color.green(p.text), Color.blue(p.text))
        }
        canvas.drawRoundRect(barRect, barRadius, barRadius, outlinePaint)

        // Scheduled sleep span highlight when both bed and wake are present
        val bedMin = input.bedMinutesOfDay?.takeIf { it in 0..1439 }
        val wakeMin = input.wakeMinutesOfDay?.takeIf { it in 0..1439 }
        if (bedMin != null && wakeMin != null) {
            val sleepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(95, Color.red(p.secondary), Color.green(p.secondary), Color.blue(p.secondary))
            }
            val bx = barLeft + (bedMin / 1440f) * barW
            val wx = barLeft + (wakeMin / 1440f) * barW
            if (bedMin <= wakeMin) {
                canvas.drawRoundRect(RectF(bx, barTop + 3f, wx, barTop + barH - 3f), barRadius, barRadius, sleepPaint)
            } else {
                canvas.drawRoundRect(RectF(bx, barTop + 3f, barRight, barTop + barH - 3f), barRadius, barRadius, sleepPaint)
                canvas.drawRoundRect(RectF(barLeft, barTop + 3f, wx, barTop + barH - 3f), barRadius, barRadius, sleepPaint)
            }
        }

        // Hour ticks (00, 06, 12, 18, 24)
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, Color.red(p.muted), Color.green(p.muted), Color.blue(p.muted))
            textSize = (h * 0.105f).coerceIn(11f, 17f)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val hourMarks = listOf(0 to "00", 6 to "06", 12 to "12", 18 to "18", 24 to "24")
        hourMarks.forEach { (hr, lbl) ->
            val x = barLeft + (hr / 24f) * barW
            canvas.drawText(lbl, x, barTop + barH + tickPaint.textSize * 1.45f, tickPaint)
        }

        // Draw 4 distinguishable markers above/below axis with collision offset
        val markers = computeMarkerPositions(input).sortedBy { it.fraction }
        val markerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = (h * 0.115f).coerceIn(12f, 18f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val markerSubPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = (h * 0.095f).coerceIn(10f, 15f)
            color = p.muted
            textAlign = Paint.Align.CENTER
        }

        var lastUpperX = -1000f
        var useUpperLane = true
        val minSpacing = w * 0.16f
        markers.forEachIndexed { idx, mk ->
            val x = (barLeft + mk.fraction * barW).coerceIn(barLeft + 10f, barRight - 10f)
            val color = when (mk.key) {
                "sunrise" -> Color.parseColor("#FFFFB86C")
                "sunset" -> Color.parseColor("#FFFF7E79")
                "wake" -> p.accent
                else -> p.secondary
            }
            val dotY = barTop + barH * 0.5f
            val dotR = (barH * 0.34f).coerceIn(5f, 9f)
            val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            }
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = if (p.id == WidgetPaletteId.CORAL) Color.WHITE else Color.parseColor("#FF0F0C16")
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            // Distinguishable shapes per marker type:
            // Sunrise/Sunset = diamond, Bed = rounded square, Wake = circle
            when (mk.key) {
                "sunrise", "sunset" -> {
                    val path = Path().apply {
                        moveTo(x, dotY - dotR * 1.15f)
                        lineTo(x + dotR * 1.15f, dotY)
                        lineTo(x, dotY + dotR * 1.15f)
                        lineTo(x - dotR * 1.15f, dotY)
                        close()
                    }
                    canvas.drawPath(path, dotPaint)
                    canvas.drawPath(path, ringPaint)
                }
                "bed" -> {
                    val r = RectF(x - dotR * 0.9f, dotY - dotR * 0.9f, x + dotR * 0.9f, dotY + dotR * 0.9f)
                    canvas.drawRoundRect(r, 3f, 3f, dotPaint)
                    canvas.drawRoundRect(r, 3f, 3f, ringPaint)
                }
                else -> {
                    canvas.drawCircle(x, dotY, dotR * 1.05f, dotPaint)
                    canvas.drawCircle(x, dotY, dotR * 1.05f, ringPaint)
                }
            }

            if (x - lastUpperX < minSpacing && idx > 0) {
                useUpperLane = !useUpperLane
            } else {
                useUpperLane = true
            }
            if (useUpperLane) lastUpperX = x

            val labelX = x.coerceIn(padX + 28f, w - padX - 28f)
            val labelY = if (useUpperLane) barTop - barH * 0.72f else barTop - barH * 1.48f
            val clampedY = labelY.coerceAtLeast(markerTextPaint.textSize + 2f)
            val timeStr = SolarEventsCalculator.formatMinutes(mk.minutesOfDay, input.use24Hour)

            markerTextPaint.color = p.text
            canvas.drawText(timeStr, labelX, clampedY, markerTextPaint)
            canvas.drawText(mk.label, labelX, clampedY + markerSubPaint.textSize * 0.95f, markerSubPaint)
        }

        // Current time cursor
        SolarEventsCalculator.currentMinutesOfDay(input.instantMillis, input.zoneId)?.let { nowMin ->
            val nowX = barLeft + (nowMin / 1440f) * barW
            val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.text
                strokeWidth = 3f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(nowX, barTop - 6f, nowX, barTop + barH + 6f, cursorPaint)
            val cursorDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.text
                style = Paint.Style.FILL
            }
            canvas.drawCircle(nowX, barTop - 6f, 4f, cursorDot)
        }

        // Honest message when solar events are unavailable / polar
        val statusMsg = when (solar.state) {
            SolarState.UNAVAILABLE -> input.unavailableLabel
            SolarState.POLAR_DAY -> input.polarDayLabel
            SolarState.POLAR_NIGHT -> input.polarNightLabel
            else -> null
        }
        if (statusMsg != null) {
            val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = p.muted
                textSize = (h * 0.115f).coerceIn(12f, 17f)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            canvas.drawText(statusMsg, w * 0.5f, barTop - barH * 0.85f, statusPaint)
        }

        return bmp
    }
}
