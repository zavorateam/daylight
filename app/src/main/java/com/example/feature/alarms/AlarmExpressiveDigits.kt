package com.example.feature.alarms

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.design.DaylightTheme
import com.example.design.TimeDisplayFontFamily

/**
 * Renders the ultra-tall, condensed, rounded Expressive clock numerals matching the reference layout:
 * - No colon separator between hours and minutes.
 * - Leading zeros on hours (e.g., "10" "30", "07" "20", "08" "30", "07" "00").
 * - In 12h mode, minutes are slightly shorter and top-aligned so AM/PM sits tucked directly beneath them.
 * - Variable stroke weight animates smoothly between thin hairline (inactive) and bold sculptural (active).
 */
@Composable
fun AlarmExpressiveTimeDisplay(
    hourText: String,
    minuteText: String,
    period: String,
    enabled: Boolean,
    numeralColor: Color,
    periodColor: Color,
    accessibilityText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val weightFraction by animateFloatAsState(
        targetValue = if (enabled) 0.21f else 0.082f,
        animationSpec = tween(
            durationMillis = if (reduceMotion) 0 else 420,
            easing = FastOutSlowInEasing
        ),
        label = "alarm_digit_weight"
    )
    val periodWeight = if (weightFraction > 0.145f) FontWeight.Bold else FontWeight.Light

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = accessibilityText }
            .testTag("alarm_time_display")
    ) {
        val totalW = maxWidth
        val totalH = maxHeight
        val is12h = period.isNotEmpty()

        // Proportions tuned to the 4-digit staggered reference:
        // Total horizontal units: 4 digits (1.0 each) + 2 inner gaps (0.19) + 1 center gap (0.44) = 4.82 units
        val totalUnits = 4.82f
        val digitW = (totalW / totalUnits)
        val innerGap = digitW * 0.19f
        val centerGap = digitW * 0.44f
        val hourH = totalH
        val minH = if (is12h) totalH * 0.72f else totalH
        val periodSizeSp = (digitW.value * 0.78f).coerceIn(13f, 23f).sp

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.Top
        ) {
            // Left pair: full-height hours ("10", "07", "08")
            ExpressiveDigitPair(
                digits = hourText,
                color = numeralColor,
                strokeFraction = weightFraction,
                innerGapFraction = 0.19f,
                modifier = Modifier
                    .width(digitW * 2f + innerGap)
                    .height(hourH)
            )

            Spacer(modifier = Modifier.width(centerGap))

            // Right column: staggered minutes ("30", "20", "00") + AM/PM directly underneath
            Column(
                modifier = Modifier
                    .width(digitW * 2f + innerGap)
                    .height(hourH),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ExpressiveDigitPair(
                    digits = minuteText,
                    color = numeralColor,
                    strokeFraction = weightFraction,
                    innerGapFraction = 0.19f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(minH)
                )
                if (is12h) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Text(
                            text = period,
                            maxLines = 1,
                            softWrap = false,
                            textAlign = TextAlign.Center,
                            style = TextStyle(
                                fontFamily = TimeDisplayFontFamily,
                                fontWeight = periodWeight,
                                fontSize = periodSizeSp,
                                lineHeight = periodSizeSp,
                                letterSpacing = 0.6.sp,
                                color = periodColor,
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                lineHeightStyle = LineHeightStyle(
                                    alignment = LineHeightStyle.Alignment.Center,
                                    trim = LineHeightStyle.Trim.Both
                                )
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveDigitPair(
    digits: String,
    color: Color,
    strokeFraction: Float,
    innerGapFraction: Float,
    modifier: Modifier = Modifier
) {
    val safeDigits = digits.padStart(2, '0').takeLast(2)
    Canvas(modifier = modifier) {
        val gap = size.width * (innerGapFraction / (2f + innerGapFraction))
        val singleW = (size.width - gap) / 2f
        val strokePx = (singleW * strokeFraction).coerceAtLeast(1.8f)

        drawExpressiveDigit(
            digit = safeDigits[0],
            originX = 0f,
            originY = 0f,
            width = singleW,
            height = size.height,
            color = color,
            strokeWidth = strokePx
        )
        drawExpressiveDigit(
            digit = safeDigits[1],
            originX = singleW + gap,
            originY = 0f,
            width = singleW,
            height = size.height,
            color = color,
            strokeWidth = strokePx
        )
    }
}

/**
 * Draws one ultra-condensed stadium-rounded numeral inside [originX..originX+width, originY..originY+height].
 * Insets coordinates by half stroke width so every glyph aligns flush with the top, bottom, left, and right edges.
 */
private fun DrawScope.drawExpressiveDigit(
    digit: Char,
    originX: Float,
    originY: Float,
    width: Float,
    height: Float,
    color: Color,
    strokeWidth: Float
) {
    val half = strokeWidth / 2f
    val l = originX + half
    val r = originX + width - half
    val t = originY + half
    val b = originY + height - half
    val w = (r - l).coerceAtLeast(1f)
    val h = (b - t).coerceAtLeast(1f)
    val rad = w / 2f
    val midY = t + h * 0.48f
    val stroke = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (digit) {
        '0' -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(l, t),
                size = Size(w, h),
                cornerRadius = CornerRadius(rad, rad),
                style = stroke
            )
        }

        '1' -> {
            val stemX = l + w * 0.68f
            val path = Path().apply {
                moveTo(l + w * 0.14f, t + h * 0.08f)
                quadraticTo(l + w * 0.46f, t + h * 0.06f, stemX, t)
                lineTo(stemX, b)
            }
            drawPath(path, color = color, style = stroke)
        }

        '2' -> {
            val archH = (rad * 2.15f).coerceAtMost(h * 0.34f)
            val path = Path().apply {
                moveTo(l, t + archH * 0.60f)
                arcTo(
                    rect = Rect(l, t, r, t + archH),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false
                )
                cubicTo(
                    r, t + h * 0.34f,
                    l + w * 0.04f, t + h * 0.50f,
                    l, b - h * 0.04f
                )
                lineTo(l, b)
                lineTo(r, b)
            }
            drawPath(path, color = color, style = stroke)
        }

        '3' -> {
            val topArchH = (rad * 2.05f).coerceAtMost(h * 0.34f)
            val botArchH = (rad * 2.20f).coerceAtMost(h * 0.36f)
            val waistLeft = l + w * 0.16f
            val waistH = (topArchH * 0.72f).coerceAtMost(h * 0.22f)
            val path = Path().apply {
                moveTo(l, t + topArchH * 0.56f)
                arcTo(
                    rect = Rect(l, t, r, t + topArchH),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false
                )
                lineTo(r, midY - waistH * 0.5f)
                arcTo(
                    rect = Rect(waistLeft, midY - waistH, r, midY),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false
                )
                arcTo(
                    rect = Rect(waistLeft, midY, r, midY + waistH),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false
                )
                lineTo(r, b - botArchH * 0.5f)
                arcTo(
                    rect = Rect(l, b - botArchH, r, b),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false
                )
            }
            drawPath(path, color = color, style = stroke)
        }

        '4' -> {
            val crossY = t + h * 0.66f
            val stemX = l + w * 0.78f
            val path = Path().apply {
                moveTo(l + w * 0.60f, t)
                lineTo(l, crossY)
                lineTo(r, crossY)
                moveTo(stemX, t)
                lineTo(stemX, b)
            }
            drawPath(path, color = color, style = stroke)
        }

        '5' -> {
            val bowlTop = t + h * 0.43f
            val archH = (rad * 2.0f).coerceAtMost(h * 0.30f)
            val path = Path().apply {
                moveTo(r, t)
                lineTo(l, t)
                lineTo(l, bowlTop + h * 0.04f)
                cubicTo(
                    l + w * 0.20f, bowlTop - h * 0.03f,
                    r, bowlTop - h * 0.02f,
                    r, bowlTop + archH * 0.60f
                )
                lineTo(r, b - archH * 0.5f)
                arcTo(
                    rect = Rect(l, b - archH, r, b),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false
                )
            }
            drawPath(path, color = color, style = stroke)
        }

        '6' -> {
            val bowlTop = t + h * 0.46f
            val topArchH = (rad * 2.0f).coerceAtMost(h * 0.30f)
            val path = Path().apply {
                moveTo(r, t + topArchH * 0.52f)
                arcTo(
                    rect = Rect(l, t, r, t + topArchH),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = -180f,
                    forceMoveTo = false
                )
                lineTo(l, b - rad)
            }
            drawPath(path, color = color, style = stroke)
            drawRoundRect(
                color = color,
                topLeft = Offset(l, bowlTop),
                size = Size(w, b - bowlTop),
                cornerRadius = CornerRadius(rad, rad),
                style = stroke
            )
        }

        '7' -> {
            val path = Path().apply {
                moveTo(l, t)
                lineTo(r, t)
                lineTo(r, t + h * 0.07f)
                cubicTo(
                    r - w * 0.08f, t + h * 0.28f,
                    l + w * 0.34f, t + h * 0.58f,
                    l + w * 0.28f, b
                )
            }
            drawPath(path, color = color, style = stroke)
        }

        '8' -> {
            val upperH = midY - t
            val upperInset = w * 0.05f
            val upperRad = (w - upperInset * 2f) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(l + upperInset, t),
                size = Size(w - upperInset * 2f, upperH + strokeWidth * 0.25f),
                cornerRadius = CornerRadius(upperRad, upperRad),
                style = stroke
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(l, midY - strokeWidth * 0.25f),
                size = Size(w, b - midY + strokeWidth * 0.25f),
                cornerRadius = CornerRadius(rad, rad),
                style = stroke
            )
        }

        '9' -> {
            val bowlBottom = t + h * 0.54f
            val botArchH = (rad * 2.0f).coerceAtMost(h * 0.30f)
            drawRoundRect(
                color = color,
                topLeft = Offset(l, t),
                size = Size(w, bowlBottom - t),
                cornerRadius = CornerRadius(rad, rad),
                style = stroke
            )
            val path = Path().apply {
                moveTo(r, t + rad)
                lineTo(r, b - botArchH * 0.5f)
                arcTo(
                    rect = Rect(l, b - botArchH, r, b),
                    startAngleDegrees = 0f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false
                )
            }
            drawPath(path, color = color, style = stroke)
        }
    }
}
