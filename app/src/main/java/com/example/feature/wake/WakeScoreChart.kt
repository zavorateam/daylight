package com.example.feature.wake

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.DaylightTheme
import com.example.domain.wake.WakeCandidateResult
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Interactive readiness curve plotting every feasible 1-minute alarm candidate:
 * - Shaded [scoreQ05, scoreQ95] uncertainty ribbon
 * - Solid `scoreMean` line
 * - Dashed/soft Process S readiness line (1 - Process S)
 * - Highlighted optimal/selected marker with tap/drag scrubbing
 */
@Composable
fun WakeScoreChart(
    candidates: List<WakeCandidateResult>,
    activeCandidate: WakeCandidateResult,
    onSelectCandidate: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    if (candidates.size < 2) return

    val minVal = candidates.minOf { minOf(it.scoreQ05, 1.0 - it.processSQ95) }.coerceAtLeast(0.0)
    val maxVal = candidates.maxOf { maxOf(it.scoreQ95, 1.0 - it.processSQ05) }.coerceAtMost(1.0)
    val span = (maxVal - minVal).coerceAtLeast(0.08)
    val yMin = (minVal - span * 0.08).coerceAtLeast(0.0)
    val yMax = (maxVal + span * 0.08).coerceAtMost(1.0)
    val activeIndex = candidates.indexOfFirst { it.epochMs == activeCandidate.epochMs }.coerceIn(0, candidates.lastIndex)
    val chartDescription = stringResource(R.string.wake_curve_title)

    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.wake_curve_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = c.text
                )
                Text(
                    text = String.format(
                        Locale.ROOT,
                        "%s · %.3f",
                        activeCandidate.localTimeText,
                        activeCandidate.scoreMean
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = c.accent
                )
            }
            Spacer(modifier = Modifier.height(10.dp))

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .semantics {
                        contentDescription = chartDescription
                        stateDescription = activeCandidate.localTimeText
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            activeIndex.toFloat(),
                            0f..candidates.lastIndex.toFloat(),
                            (candidates.size - 2).coerceAtLeast(0)
                        )
                        setProgress { requested ->
                            val index = requested.roundToInt().coerceIn(0, candidates.lastIndex)
                            onSelectCandidate(candidates[index].epochMs)
                            true
                        }
                    }
                    .pointerInput(candidates) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val idx = (frac * (candidates.size - 1)).roundToInt().coerceIn(0, candidates.lastIndex)
                            onSelectCandidate(candidates[idx].epochMs)
                        }
                    }
                    .pointerInput(candidates) {
                        detectHorizontalDragGestures { change, _ ->
                            val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val idx = (frac * (candidates.size - 1)).roundToInt().coerceIn(0, candidates.lastIndex)
                            onSelectCandidate(candidates[idx].epochMs)
                        }
                    }
            ) {
                val w = size.width
                val h = size.height
                val padV = 10.dp.toPx()
                val usableH = (h - padV * 2f).coerceAtLeast(1f)
                val ySpan = (yMax - yMin).coerceAtLeast(0.01)

                fun xFor(i: Int): Float = if (candidates.size == 1) w / 2f else (i.toFloat() / (candidates.size - 1)) * w
                fun yFor(v: Double): Float = padV + (1f - ((v - yMin) / ySpan).toFloat().coerceIn(0f, 1f)) * usableH

                // Subtle horizontal guide lines
                listOf(0f, 0.5f, 1f).forEach { frac ->
                    val y = padV + frac * usableH
                    drawLine(
                        color = c.border.copy(alpha = 0.5f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                // Shaded q05..q95 uncertainty band
                val bandPath = Path().apply {
                    candidates.forEachIndexed { idx, cand ->
                        val x = xFor(idx)
                        val y = yFor(cand.scoreQ95)
                        if (idx == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    for (idx in candidates.lastIndex downTo 0) {
                        lineTo(xFor(idx), yFor(candidates[idx].scoreQ05))
                    }
                    close()
                }
                drawPath(path = bandPath, color = c.accent.copy(alpha = 0.16f))

                // Homeostatic readiness line (1 - Process S)
                val sPath = Path().apply {
                    candidates.forEachIndexed { idx, cand ->
                        val x = xFor(idx)
                        val y = yFor(1.0 - cand.processSMean)
                        if (idx == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                drawPath(
                    path = sPath,
                    color = c.secondary.copy(alpha = 0.72f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Mean total score curve
                val scorePath = Path().apply {
                    candidates.forEachIndexed { idx, cand ->
                        val x = xFor(idx)
                        val y = yFor(cand.scoreMean)
                        if (idx == 0) moveTo(x, y) else lineTo(x, y)
                    }
                }
                drawPath(
                    path = scorePath,
                    color = c.accent,
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Active/selected marker
                val activeIdx = candidates.indexOfFirst { it.epochMs == activeCandidate.epochMs }.coerceAtLeast(0)
                val ax = xFor(activeIdx)
                val ay = yFor(activeCandidate.scoreMean)
                drawLine(
                    color = c.accent.copy(alpha = 0.55f),
                    start = Offset(ax, padV),
                    end = Offset(ax, h - padV),
                    strokeWidth = 1.2.dp.toPx()
                )
                drawCircle(color = c.surface, radius = 6.dp.toPx(), center = Offset(ax, ay))
                drawCircle(color = c.accent, radius = 4.dp.toPx(), center = Offset(ax, ay))
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(candidates.first().localTimeText, fontSize = 11.sp, color = c.muted)
                Text(
                    stringResource(R.string.wake_curve_hint),
                    fontSize = 10.sp,
                    color = c.muted
                )
                Text(candidates.last().localTimeText, fontSize = 11.sp, color = c.muted)
            }
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.wake_chart_legend_score), fontSize = 10.sp, color = c.accent)
                Text("● Process S (1 − S)", fontSize = 10.sp, color = c.secondary)
            }
        }
    }
}
