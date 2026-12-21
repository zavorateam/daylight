package com.example.feature.stopwatch

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTheme
import com.example.design.TimeDisplay
import com.example.domain.StopwatchLap
import com.example.domain.StopwatchState
import com.example.domain.TimeFormatting
import com.example.domain.WindowWidthClass

@Composable
fun StopwatchScreen(
    windowClass: WindowWidthClass,
    stopwatch: StopwatchState,
    displayMs: Long,
    onToggle: () -> Unit,
    onLap: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasLaps = stopwatch.laps.isNotEmpty()

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val availW = maxWidth
        val availH = maxHeight
        val useTwoPane = hasLaps && (windowClass >= WindowWidthClass.MEDIUM || availW >= 620.dp)
        val targetMainFont = when {
            !hasLaps -> (availW.value * 0.22f).coerceIn(78f, 138f)
            useTwoPane -> (availW.value * 0.11f).coerceIn(72f, 118f)
            else -> (availW.value * 0.20f).coerceIn(68f, 108f)
        }
        val animMainFont by animateFloatAsState(
            targetValue = targetMainFont,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            label = "sw_main_font"
        )
        val mainFontSp = animMainFont.sp
        val centiFontSp = (animMainFont * 0.44f).sp

        if (useTwoPane) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1400.dp)
                    .fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                StopwatchMainCard(
                    running = stopwatch.running,
                    displayMs = displayMs,
                    mainFontSize = mainFontSp,
                    centiFontSize = centiFontSp,
                    onToggle = onToggle,
                    onLap = onLap,
                    onReset = onReset,
                    modifier = Modifier.weight(1.1f).fillMaxHeight()
                )
                Column(
                    modifier = Modifier
                        .weight(0.9f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AnimatedVisibility(
                        visible = stopwatch.laps.size >= 2,
                        enter = slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 2 } +
                            expandVertically(tween(280, easing = FastOutSlowInEasing), expandFrom = Alignment.Bottom) +
                            fadeIn(tween(240)),
                        exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
                    ) {
                        LapMetrics(laps = stopwatch.laps)
                    }
                    LapList(laps = stopwatch.laps)
                }
            }
        } else {
            val compactCardH = 248.dp.coerceAtMost(availH * 0.54f)
            val mainCardHeight by animateDpAsState(
                targetValue = if (hasLaps) compactCardH else availH,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                label = "sw_card_height"
            )
            val scrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .widthIn(max = 1200.dp)
                    .fillMaxSize()
                    .verticalScroll(scrollState, enabled = hasLaps),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StopwatchMainCard(
                    running = stopwatch.running,
                    displayMs = displayMs,
                    mainFontSize = mainFontSp,
                    centiFontSize = centiFontSp,
                    onToggle = onToggle,
                    onLap = onLap,
                    onReset = onReset,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(mainCardHeight)
                )
                AnimatedVisibility(
                    visible = hasLaps,
                    enter = slideInVertically(
                        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
                        initialOffsetY = { (it * 0.45f).toInt().coerceAtLeast(120) }
                    ) + fadeIn(tween(durationMillis = 300)),
                    exit = slideOutVertically(
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                        targetOffsetY = { (it * 0.45f).toInt().coerceAtLeast(120) }
                    ) + fadeOut(tween(durationMillis = 200))
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AnimatedVisibility(
                            visible = stopwatch.laps.size >= 2,
                            enter = slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 2 } +
                                expandVertically(tween(280, easing = FastOutSlowInEasing), expandFrom = Alignment.Bottom) +
                                fadeIn(tween(240)),
                            exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
                        ) {
                            LapMetrics(laps = stopwatch.laps)
                        }
                        LapList(laps = stopwatch.laps)
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }
    }
}

internal enum class StopwatchCardVisualState { IDLE_ZERO, PAUSED_NONZERO, RUNNING }
internal val StopwatchCardVisualStateKey =
    SemanticsPropertyKey<StopwatchCardVisualState>("StopwatchCardVisualState")

@Composable
private fun StopwatchMainCard(
    running: Boolean,
    displayMs: Long,
    mainFontSize: TextUnit,
    centiFontSize: TextUnit,
    onToggle: () -> Unit,
    onLap: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val animMs = if (DaylightTheme.scale.reduceMotion) 0 else 220
    val isZeroStopped = !running && displayMs <= 0L
    val visualState = when {
        running -> StopwatchCardVisualState.RUNNING
        isZeroStopped -> StopwatchCardVisualState.IDLE_ZERO
        else -> StopwatchCardVisualState.PAUSED_NONZERO
    }
    val bgColor by animateColorAsState(
        targetValue = if (isZeroStopped) Color.Transparent else c.surface,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "sw_main_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (running) c.accent.copy(alpha = 0.70f) else Color.Transparent,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "sw_main_border"
    )
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = bgColor,
        border = if (borderColor.alpha > 0.005f) BorderStroke(1.2.dp, borderColor) else null,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp)
            .semantics { this[StopwatchCardVisualStateKey] = visualState }
            .testTag("stopwatch_main_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            StopwatchReadout(
                displayMs = displayMs,
                mainFontSize = mainFontSize,
                centiFontSize = centiFontSize
            )
            Spacer(modifier = Modifier.height(22.dp))
            StopwatchControls(
                running = running,
                hasElapsed = displayMs > 0L,
                onToggle = onToggle,
                onLap = onLap,
                onReset = onReset
            )
        }
    }
}

@Composable
fun StopwatchReadout(
    displayMs: Long,
    mainFontSize: TextUnit = 84.sp,
    centiFontSize: TextUnit = 38.sp,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val parts = remember(displayMs / 10L) { TimeFormatting.formatStopwatch(displayMs) }
    Row(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                contentDescription = "${parts.main}${parts.centiseconds}"
            }
            .testTag("stopwatch_readout"),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.Center
    ) {
        TimeDisplay(
            text = parts.main,
            fontSize = mainFontSize,
            color = c.text,
            horizontalScale = 0.86f,
            letterSpacing = (-mainFontSize.value * 0.025f).sp,
            transformOrigin = TransformOrigin(0.5f, 0.5f)
        )
        TimeDisplay(
            text = parts.centiseconds,
            fontSize = centiFontSize,
            color = c.muted,
            horizontalScale = 0.88f,
            letterSpacing = (-1).sp,
            transformOrigin = TransformOrigin(0f, 0.8f),
            modifier = Modifier.padding(bottom = (mainFontSize.value * 0.09f).dp)
        )
    }
}

@Composable
fun StopwatchControls(
    running: Boolean,
    hasElapsed: Boolean,
    onToggle: () -> Unit,
    onLap: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ActionButton(
            text = stringResource(if (running) R.string.action_pause else R.string.action_start),
            variant = ActionVariant.PRIMARY,
            onClick = onToggle,
            testTag = "sw_toggle_button"
        )
        ActionButton(
            text = stringResource(R.string.action_lap),
            variant = ActionVariant.SECONDARY,
            enabled = running,
            onClick = onLap,
            testTag = "sw_lap_button"
        )
        ActionButton(
            text = stringResource(R.string.action_reset),
            variant = ActionVariant.GHOST,
            enabled = hasElapsed,
            onClick = onReset,
            testTag = "sw_reset_button"
        )
    }
}

@Composable
fun LapMetrics(
    laps: List<StopwatchLap>,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val bestMs = laps.minOfOrNull { it.splitMs } ?: 0L
    val worstMs = laps.maxOfOrNull { it.splitMs } ?: 0L
    val avgMs = if (laps.isNotEmpty()) laps.sumOf { it.splitMs } / laps.size else 0L

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MetricMiniCard(
            label = stringResource(R.string.sw_best),
            value = TimeFormatting.formatStopwatch(bestMs).let { it.main + it.centiseconds },
            valueColor = c.teal,
            modifier = Modifier.weight(1f)
        )
        MetricMiniCard(
            label = stringResource(R.string.sw_avg),
            value = TimeFormatting.formatStopwatch(avgMs).let { it.main + it.centiseconds },
            valueColor = c.text,
            modifier = Modifier.weight(1f)
        )
        MetricMiniCard(
            label = stringResource(R.string.sw_worst),
            value = TimeFormatting.formatStopwatch(worstMs).let { it.main + it.centiseconds },
            valueColor = c.danger,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MetricMiniCard(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            TimeDisplay(
                text = value,
                fontSize = 20.sp,
                color = valueColor,
                horizontalScale = 0.90f,
                letterSpacing = (-0.5).sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = c.muted)
        }
    }
}

@Composable
fun LapList(
    laps: List<StopwatchLap>,
    modifier: Modifier = Modifier
) {
    if (laps.isEmpty()) return
    val c = DaylightTheme.colors
    val minSplit = if (laps.size > 1) laps.minOf { it.splitMs } else -1L
    val maxSplit = if (laps.size > 1) laps.maxOf { it.splitMs } else -1L

    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(tween(durationMillis = 240, easing = FastOutSlowInEasing))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.sw_laps_title, laps.size),
                style = MaterialTheme.typography.titleSmall,
                color = c.text
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(stringResource(R.string.sw_col_index), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.muted)
                Text(stringResource(R.string.sw_col_split), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.muted)
                Text(stringResource(R.string.sw_col_total), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.muted)
            }
            laps.asReversed().forEach { lap ->
                key(lap.index) {
                    LapRow(
                        lap = lap,
                        isBest = lap.splitMs == minSplit,
                        isWorst = lap.splitMs == maxSplit
                    )
                }
            }
        }
    }
}

@Composable
fun LapRow(
    lap: StopwatchLap,
    isBest: Boolean,
    isWorst: Boolean,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val rowColor = when {
        isBest -> c.teal
        isWorst -> c.danger
        else -> c.text
    }
    val split = TimeFormatting.formatStopwatch(lap.splitMs)
    val total = TimeFormatting.formatStopwatch(lap.totalMs)

    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "#${lap.index}",
                fontSize = 12.sp,
                fontWeight = if (isBest || isWorst) FontWeight.Bold else FontWeight.Normal,
                color = rowColor
            )
            Text(
                text = split.main + split.centiseconds,
                fontSize = 13.sp,
                fontWeight = if (isBest || isWorst) FontWeight.Bold else FontWeight.Normal,
                color = rowColor
            )
            Text(
                text = total.main + total.centiseconds,
                fontSize = 12.sp,
                color = c.muted
            )
        }
    }
}
