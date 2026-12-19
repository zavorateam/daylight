package com.example.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.AnalogDial
import com.example.domain.ClockStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared text style for the Daylight Clock time display typeface.
 * Removes extra Android font ascent/descent padding so numerals align cleanly with AM/PM and cards.
 */
fun timeDisplayTextStyle(
    fontSize: TextUnit,
    color: Color,
    letterSpacing: TextUnit = (-0.4).sp,
    lineHeightMultiplier: Float = 0.94f
): TextStyle = TextStyle(
    fontFamily = TimeDisplayFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = fontSize,
    lineHeight = fontSize * lineHeightMultiplier,
    letterSpacing = letterSpacing,
    color = color,
    fontFeatureSettings = "tnum, lnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both
    )
)

/**
 * Scales a composable horizontally during BOTH layout measurement and drawing,
 * preventing unscaled Text bounds from overflowing or clipping inside tight cards.
 */
fun Modifier.horizontalOpticalScale(
    scaleX: Float,
    pivotFractionX: Float = 0f
): Modifier = this.layout { measurable, constraints ->
    val safeScale = scaleX.coerceIn(0.65f, 1.0f)
    val childConstraints = constraints.copy(
        minWidth = 0,
        maxWidth = Constraints.Infinity
    )
    val placeable = measurable.measure(childConstraints)
    val scaledWidth = (placeable.width * safeScale).roundToInt().coerceAtLeast(0)
    val xOffset = -((placeable.width - scaledWidth) * pivotFractionX).roundToInt()
    layout(scaledWidth, placeable.height) {
        placeable.placeWithLayer(x = xOffset, y = 0) {
            this.scaleX = safeScale
            this.transformOrigin = TransformOrigin(pivotFractionX, 0.5f)
        }
    }
}

private data class TimeDisplayToken(
    val text: String,
    val isDigit: Boolean
)

/**
 * Isolated time display using the bundled Abel condensed typeface with fixed-cell tabular digits.
 * Because Abel's OpenType glyphs have proportional digit widths, rendering each ASCII digit in
 * an invariant max-digit-width cell eliminates width jitter on ticking seconds & stopwatch readouts.
 */
@Composable
fun TimeDisplay(
    text: String,
    fontSize: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    accessibilityLabel: String = text,
    horizontalScale: Float = 0.94f,
    letterSpacing: TextUnit = (-0.4).sp,
    transformOrigin: TransformOrigin = TransformOrigin(0f, 0.5f)
) {
    val style = timeDisplayTextStyle(
        fontSize = fontSize,
        color = color,
        letterSpacing = letterSpacing
    )
    val digitStyle = remember(style) { style.copy(letterSpacing = 0.sp) }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val digitWidthDp = remember(digitStyle, density) {
        val maxPx = ('0'..'9').maxOf { ch ->
            textMeasurer.measure(ch.toString(), digitStyle).size.width
        }
        with(density) { maxPx.toDp() }
    }
    val tokens = remember(text) {
        buildList {
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                if (ch in '0'..'9') {
                    add(TimeDisplayToken(ch.toString(), isDigit = true))
                    i++
                } else {
                    val start = i
                    while (i < text.length && text[i] !in '0'..'9') i++
                    add(TimeDisplayToken(text.substring(start, i), isDigit = false))
                }
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .horizontalOpticalScale(
                    scaleX = horizontalScale,
                    pivotFractionX = transformOrigin.pivotFractionX
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = accessibilityLabel
                }
        ) {
            tokens.forEach { token ->
                if (token.isDigit) {
                    Box(
                        modifier = Modifier.width(digitWidthDp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = token.text,
                            maxLines = 1,
                            softWrap = false,
                            style = digitStyle,
                            modifier = Modifier.clearAndSetSemantics { }
                        )
                    }
                } else {
                    Text(
                        text = token.text,
                        maxLines = 1,
                        softWrap = false,
                        style = style,
                        modifier = Modifier.clearAndSetSemantics { }
                    )
                }
            }
        }
    }
}

@Composable
fun AlarmPeriod(
    period: String,
    color: Color,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 16.sp
) {
    if (period.isEmpty()) return
    Text(
        text = period,
        maxLines = 1,
        softWrap = false,
        style = TextStyle(
            fontFamily = TimeDisplayFontFamily,
            fontWeight = FontWeight.ExtraLight,
            fontSize = fontSize,
            lineHeight = fontSize,
            letterSpacing = 0.6.sp,
            color = color,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.Both
            )
        ),
        modifier = modifier
    )
}

@Composable
fun AnalogClockFace(
    hour: Int,
    minute: Int,
    second: Int,
    size: Dp,
    modifier: Modifier = Modifier,
    dial: AnalogDial = AnalogDial.CLASSIC,
    showSeconds: Boolean = true,
    millisecondFraction: Float = 0f
) {
    val c = DaylightTheme.colors
    Canvas(
        modifier = modifier
            .size(size)
            .semantics {
                contentDescription = String.format(Locale.US, "%02d:%02d", hour % 24, minute % 60)
            }
    ) {
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val radius = this.size.minDimension / 2f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(c.surface3, c.surface2),
                center = Offset(center.x * 0.9f, center.y * 0.76f),
                radius = radius * 1.2f
            ),
            radius = radius,
            center = center
        )
        drawCircle(
            color = c.border,
            radius = radius - 1.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )

        drawClockTicks(center = center, radius = radius, dial = dial, majorColor = c.text, minorColor = c.muted)
        drawClockHands(
            center = center,
            radius = radius,
            hour = hour,
            minute = minute,
            second = second,
            msFraction = millisecondFraction,
            showSeconds = showSeconds,
            hourColor = c.text,
            minuteColor = c.accent,
            secondColor = c.teal,
            pivotBg = c.surface
        )
    }
}

private fun DrawScope.drawClockTicks(
    center: Offset,
    radius: Float,
    dial: AnalogDial,
    majorColor: Color,
    minorColor: Color
) {
    val count = if (dial == AnalogDial.MINIMAL) 12 else 60
    val stepDeg = 360f / count
    for (i in 0 until count) {
        val isMajor = dial == AnalogDial.MINIMAL || i % 5 == 0
        val angleRad = (i * stepDeg - 90f) * PI / 180.0
        val outer = radius * 0.89f
        val inner = if (isMajor) radius * 0.74f else radius * 0.82f
        val start = Offset(
            center.x + (cos(angleRad) * inner).toFloat(),
            center.y + (sin(angleRad) * inner).toFloat()
        )
        val end = Offset(
            center.x + (cos(angleRad) * outer).toFloat(),
            center.y + (sin(angleRad) * outer).toFloat()
        )
        drawLine(
            color = if (isMajor) majorColor else minorColor.copy(alpha = 0.7f),
            start = start,
            end = end,
            strokeWidth = if (isMajor) (radius * 0.042f).coerceAtLeast(1.5f) else (radius * 0.02f).coerceAtLeast(1f),
            cap = StrokeCap.Round
        )
    }
}

private fun DrawScope.drawClockHands(
    center: Offset,
    radius: Float,
    hour: Int,
    minute: Int,
    second: Int,
    msFraction: Float,
    showSeconds: Boolean,
    hourColor: Color,
    minuteColor: Color,
    secondColor: Color,
    pivotBg: Color
) {
    val smoothSecond = second + msFraction
    val hourAngle = (((hour % 12) + minute / 60f) * 30f - 90f) * PI / 180.0
    val minuteAngle = ((minute + smoothSecond / 60f) * 6f - 90f) * PI / 180.0
    val secondAngle = (smoothSecond * 6f - 90f) * PI / 180.0

    drawLine(
        color = hourColor,
        start = center,
        end = Offset(
            center.x + (cos(hourAngle) * radius * 0.48f).toFloat(),
            center.y + (sin(hourAngle) * radius * 0.48f).toFloat()
        ),
        strokeWidth = (radius * 0.065f).coerceAtLeast(2.2f),
        cap = StrokeCap.Round
    )
    drawLine(
        color = minuteColor,
        start = center,
        end = Offset(
            center.x + (cos(minuteAngle) * radius * 0.70f).toFloat(),
            center.y + (sin(minuteAngle) * radius * 0.70f).toFloat()
        ),
        strokeWidth = (radius * 0.048f).coerceAtLeast(1.8f),
        cap = StrokeCap.Round
    )
    if (showSeconds) {
        drawLine(
            color = secondColor,
            start = center,
            end = Offset(
                center.x + (cos(secondAngle) * radius * 0.76f).toFloat(),
                center.y + (sin(secondAngle) * radius * 0.76f).toFloat()
            ),
            strokeWidth = (radius * 0.025f).coerceAtLeast(1.1f),
            cap = StrokeCap.Round
        )
    }
    drawCircle(color = minuteColor, radius = (radius * 0.075f).coerceAtLeast(3f), center = center)
    drawCircle(color = pivotBg, radius = (radius * 0.032f).coerceAtLeast(1.3f), center = center)
}

@Composable
fun HybridClock(
    timeText: String,
    dateText: String?,
    hour: Int,
    minute: Int,
    second: Int,
    style: ClockStyle,
    modifier: Modifier = Modifier,
    analogSize: Dp = 52.dp,
    digitalFontSize: TextUnit = 24.sp,
    dial: AnalogDial = AnalogDial.CLASSIC,
    showSeconds: Boolean = false
) {
    val c = DaylightTheme.colors
    when (style) {
        ClockStyle.ANALOG -> {
            AnalogClockFace(
                hour = hour,
                minute = minute,
                second = second,
                size = analogSize,
                dial = dial,
                showSeconds = showSeconds,
                modifier = modifier
            )
        }
        ClockStyle.DIGITAL -> {
            Column(modifier = modifier, horizontalAlignment = Alignment.End) {
                TimeDisplay(
                    text = timeText,
                    fontSize = digitalFontSize,
                    color = c.text,
                    horizontalScale = 0.94f,
                    letterSpacing = (-0.3).sp,
                    transformOrigin = TransformOrigin(1f, 0.5f)
                )
                if (dateText != null) {
                    Text(
                        text = dateText,
                        fontSize = 10.sp,
                        color = c.muted,
                        maxLines = 1
                    )
                }
            }
        }
        ClockStyle.HYBRID -> {
            Row(
                modifier = modifier,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AnalogClockFace(
                    hour = hour,
                    minute = minute,
                    second = second,
                    size = analogSize,
                    dial = dial,
                    showSeconds = showSeconds
                )
                Column(horizontalAlignment = Alignment.End) {
                    TimeDisplay(
                        text = timeText,
                        fontSize = digitalFontSize * 0.84f,
                        color = c.text,
                        horizontalScale = 0.94f,
                        letterSpacing = (-0.3).sp,
                        transformOrigin = TransformOrigin(1f, 0.5f)
                    )
                    if (dateText != null) {
                        Text(
                            text = dateText,
                            fontSize = 10.sp,
                            color = c.muted,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
