package com.example.feature.wake

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.integrations.HomeAssistantEntitySummary
import com.example.data.local.WakeConfigEntity
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.BadgeTone
import com.example.design.DaylightTheme
import com.example.design.DaylightTimePickerDialog
import com.example.design.PillChip
import com.example.design.StatusBadge
import com.example.design.TimeDisplay
import com.example.domain.ClockFormat
import com.example.domain.WakeStatusKey
import com.example.domain.WakeUiState
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private enum class WakeTimePickerTarget { BEDTIME, WINDOW_START, WINDOW_END, PHASE_ANCHOR }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WakeScreen(
    wake: WakeUiState,
    clockFormat: ClockFormat = ClockFormat.H24,
    boundLightEntity: HomeAssistantEntitySummary? = null,
    boundSleepEntity: HomeAssistantEntitySummary? = null,
    onSetPhaseAnchor: (hour24: Int, minute: Int) -> Unit,
    onClearPhaseAnchor: () -> Unit,
    onToggleRoomLight: () -> Unit,
    onSelectCandidate: (Long) -> Unit,
    onUpdateConfig: ((WakeConfigEntity) -> WakeConfigEntity) -> Unit,
    onApplyToAlarm: () -> Unit,
    onOpenConfig: () -> Unit,
    onOpenSleepHistory: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val c = DaylightTheme.colors
    val rec = wake.recommendation
    val activeCandidate = rec?.let { r ->
        r.allCandidatesChronological.firstOrNull { it.epochMs == wake.selectedCandidateEpochMs } ?: r.best
    }
    var showCaveats by remember { mutableStateOf(false) }
    var activePickerTarget by remember { mutableStateOf<WakeTimePickerTarget?>(null) }

    activePickerTarget?.let { target ->
        val anchorDefaultMin = wake.phaseOriginAtEpochMs?.let { ms ->
            val cal = Calendar.getInstance(TimeZone.getTimeZone(wake.timezone)).apply { timeInMillis = ms }
            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        } ?: 22 * 60
        val (titleRes, initMin) = when (target) {
            WakeTimePickerTarget.BEDTIME -> R.string.wake_bedtime_label to wake.bedMinutesOfDay
            WakeTimePickerTarget.WINDOW_START -> R.string.wake_window_start_label to wake.windowStartMinutesOfDay
            WakeTimePickerTarget.WINDOW_END -> R.string.wake_window_end_label to wake.windowEndMinutesOfDay
            WakeTimePickerTarget.PHASE_ANCHOR -> R.string.wake_process_c_title to anchorDefaultMin
        }
        val norm = ((initMin % 1440) + 1440) % 1440
        DaylightTimePickerDialog(
            title = stringResource(titleRes),
            initialHour24 = norm / 60,
            initialMinute = norm % 60,
            is24Hour = clockFormat == ClockFormat.H24,
            onDismiss = { activePickerTarget = null },
            onConfirm = { h, m ->
                val minutes = h * 60 + m
                if (target == WakeTimePickerTarget.PHASE_ANCHOR) {
                    onSetPhaseAnchor(h, m)
                } else {
                    onUpdateConfig { cfg ->
                        when (target) {
                            WakeTimePickerTarget.BEDTIME -> cfg.copy(bedMinutesOfDay = minutes)
                            WakeTimePickerTarget.WINDOW_START -> cfg.copy(windowStartMinutesOfDay = minutes)
                            WakeTimePickerTarget.WINDOW_END -> cfg.copy(windowEndMinutesOfDay = minutes)
                            WakeTimePickerTarget.PHASE_ANCHOR -> cfg
                        }
                    }
                }
                activePickerTarget = null
            }
        )
    }

    val targetSleepMax = wake.targetSleepHours.coerceAtLeast(4.5).toFloat()
    val minSleepSliderSteps = (((targetSleepMax - 4.0f) / 0.5f).toInt() - 1).coerceAtLeast(0)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        WakeFocusCard(
            wake = wake,
            activeScoreMean = activeCandidate?.scoreMean,
            activeScoreQ05 = activeCandidate?.scoreQ05,
            activeScoreQ95 = activeCandidate?.scoreQ95,
            activeFraction = if (rec != null && activeCandidate != null && rec.allCandidatesChronological.size > 1) {
                val idx = rec.allCandidatesChronological.indexOfFirst { it.epochMs == activeCandidate.epochMs }.coerceAtLeast(0)
                idx.toFloat() / (rec.allCandidatesChronological.size - 1)
            } else 0.5f,
            onPickPhaseAnchor = { activePickerTarget = WakeTimePickerTarget.PHASE_ANCHOR },
            onOpenConfig = onOpenConfig,
            onOpenSleepHistory = onOpenSleepHistory,
            onApplyToAlarm = onApplyToAlarm,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
        )

        val errText = wake.errorUiText?.asString() ?: wake.errorMessage
        errText?.let { msg ->
            Surface(
                shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                color = c.warning.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, c.warning.copy(alpha = 0.5f)),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.text,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (rec != null && activeCandidate != null) {
            WakeScoreChart(
                candidates = rec.allCandidatesChronological,
                activeCandidate = activeCandidate,
                onSelectCandidate = onSelectCandidate,
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
            )
            val firstFeasible = rec.allCandidatesChronological.firstOrNull()?.localTimeText
            if (firstFeasible != null && firstFeasible != wake.windowStart) {
                Text(
                    text = stringResource(R.string.wake_filtered_start_note, wake.windowStart, firstFeasible),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted,
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 4.dp)
                )
            }
            if (rec.meta.personalSignals.count == 0 && rec.meta.topCandidateAtWindowEdge) {
                Text(
                    text = stringResource(R.string.wake_unpersonalized_edge_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted,
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 4.dp)
                )
            }
        }

        // Quick direct bedtime & window controls (no minus/plus steppers — clean time pickers + slider)
        Surface(
            shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
            color = c.surface,
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickTimePickerRow(
                    label = stringResource(R.string.wake_bedtime_label),
                    value = formatMinOfDay(wake.bedMinutesOfDay),
                    onClick = { activePickerTarget = WakeTimePickerTarget.BEDTIME },
                    testTag = "wake_pick_bedtime"
                )
                QuickTimePickerRow(
                    label = stringResource(R.string.wake_window_start_label),
                    value = wake.windowStart,
                    onClick = { activePickerTarget = WakeTimePickerTarget.WINDOW_START },
                    testTag = "wake_pick_window_start"
                )
                QuickTimePickerRow(
                    label = stringResource(R.string.wake_window_end_label),
                    value = wake.windowEnd,
                    onClick = { activePickerTarget = WakeTimePickerTarget.WINDOW_END },
                    testTag = "wake_pick_window_end"
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.wake_min_sleep_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.text
                        )
                        Text(
                            text = stringResource(R.string.wake_hours_value, wake.minSleepHours),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = c.accent
                        )
                    }
                    Slider(
                        value = wake.minSleepHours.toFloat().coerceIn(4.0f, targetSleepMax),
                        onValueChange = { v ->
                            val snapped = (kotlin.math.round(v * 2f) / 2.0).coerceIn(4.0, targetSleepMax.toDouble())
                            onUpdateConfig { it.copy(minSleepHours = snapped) }
                        },
                        valueRange = 4.0f..targetSleepMax,
                        steps = minSleepSliderSteps,
                        colors = SliderDefaults.colors(
                            thumbColor = c.accent,
                            activeTrackColor = c.accent,
                            inactiveTrackColor = c.surface3
                        ),
                        modifier = Modifier.testTag("wake_min_sleep_slider")
                    )
                }
            }
        }

        // Alternatives strip
        if (rec != null && rec.alternatives.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                color = c.surface,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.wake_alternatives_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rec.alternatives.forEach { alt ->
                            PillChip(
                                label = String.format(Locale.ROOT, "%s · %.2f", alt.localTimeText, alt.scoreMean),
                                selected = wake.selectedCandidateEpochMs == alt.epochMs,
                                onClick = { onSelectCandidate(alt.epochMs) }
                            )
                        }
                    }
                }
            }
        }

        // Model components & personal signal coverage (includes live bound HA readings when available)
        WakeInputStatus(
            wake = wake,
            boundLightEntity = boundLightEntity,
            boundSleepEntity = boundSleepEntity,
            onToggleRoomLight = onToggleRoomLight,
            onPickPhaseAnchor = { activePickerTarget = WakeTimePickerTarget.PHASE_ANCHOR },
            onClearPhaseAnchor = onClearPhaseAnchor,
            modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth()
        )

        // Expandable scientific confidence flags
        val flags = rec?.meta?.confidenceFlags.orEmpty()
        if (flags.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                color = c.surface,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .clickable { showCaveats = !showCaveats }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.wake_caveats_title, flags.size),
                            style = MaterialTheme.typography.titleSmall,
                            color = c.text
                        )
                        Icon(
                            imageVector = if (showCaveats) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = c.muted
                        )
                    }
                    AnimatedVisibility(visible = showCaveats) {
                        Column(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            flags.forEach { flag ->
                                Text(
                                    text = "• ${localizeConfidenceFlag(flag)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = c.muted
                                )
                            }
                        }
                    }
                }
            }
        }

        Text(
            text = stringResource(R.string.wake_placeholder_note),
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WakeFocusCard(
    wake: WakeUiState,
    activeScoreMean: Double?,
    activeScoreQ05: Double?,
    activeScoreQ95: Double?,
    activeFraction: Float,
    onPickPhaseAnchor: () -> Unit,
    onOpenConfig: () -> Unit,
    onOpenSleepHistory: () -> Unit,
    onApplyToAlarm: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val statusText = when (wake.statusKey) {
        WakeStatusKey.PROVISIONAL_NOT_PERSONALIZED -> stringResource(R.string.wake_status_provisional)
        WakeStatusKey.PARTIALLY_PERSONALIZED -> stringResource(R.string.wake_status_partial)
        WakeStatusKey.HIGH_PERSONALIZATION_REQUIRES_EXTERNAL_VALIDATION -> stringResource(R.string.wake_status_high)
    }
    val personalCount = wake.recommendation?.meta?.personalSignals?.count ?: 0
    val personalTotal = wake.recommendation?.meta?.personalSignals?.total ?: 5

    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier.clip(RoundedCornerShape(DaylightTheme.shapes.cardRadius))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.radialGradient(
                        colors = listOf(c.accent.copy(alpha = 0.22f), Color.Transparent),
                        center = androidx.compose.ui.geometry.Offset(800f, 80f),
                        radius = 520f
                    )
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusBadge(
                    text = statusText,
                    tone = if (wake.statusKey == WakeStatusKey.PROVISIONAL_NOT_PERSONALIZED) BadgeTone.WARNING else BadgeTone.TEAL
                )
                StatusBadge(
                    text = stringResource(R.string.wake_demo_badge),
                    tone = BadgeTone.ACCENT
                )
                StatusBadge(
                    text = stringResource(R.string.wake_coverage_label, personalCount, personalTotal),
                    tone = BadgeTone.NEUTRAL
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (wake.isComputing && wake.recommendation == null) {
                    CircularProgressIndicator(
                        color = c.accent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(40.dp).padding(8.dp)
                    )
                }
                TimeDisplay(
                    text = wake.targetTime,
                    fontSize = 96.sp,
                    color = c.text,
                    horizontalScale = 0.85f,
                    letterSpacing = (-2.5).sp,
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                )
                if (activeScoreMean != null && activeScoreQ05 != null && activeScoreQ95 != null) {
                    Text(
                        text = stringResource(
                            R.string.wake_model_index,
                            activeScoreMean,
                            activeScoreQ05,
                            activeScoreQ95
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = c.secondary
                    )
                }
                WakeWindow(
                    start = wake.windowStart,
                    end = wake.windowEnd,
                    markerFraction = activeFraction,
                    modifier = Modifier.fillMaxWidth(0.9f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                ActionButton(
                    text = stringResource(R.string.wake_apply_alarm),
                    variant = ActionVariant.PRIMARY,
                    icon = Icons.Outlined.Alarm,
                    onClick = onApplyToAlarm,
                    testTag = "wake_apply_alarm_button"
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = onOpenConfig,
                        modifier = Modifier.testTag("wake_config_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = stringResource(R.string.wake_config_cd),
                            tint = c.secondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(
                        onClick = onOpenSleepHistory,
                        modifier = Modifier.testTag("wake_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = stringResource(R.string.wake_history_cd),
                            tint = c.secondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    IconButton(
                        onClick = onPickPhaseAnchor,
                        modifier = Modifier.testTag("wake_phase_anchor_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WbSunny,
                            contentDescription = stringResource(R.string.wake_process_c_title),
                            tint = if (wake.hasPhaseAnchor) c.accent else c.muted,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun WakeWindow(
    start: String,
    end: String,
    markerFraction: Float = 0.5f,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TimeDisplay(
            text = start,
            fontSize = 22.sp,
            color = c.muted,
            horizontalScale = 0.9f,
            letterSpacing = 0.sp
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(c.secondary, c.accent)))
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                val frac = markerFraction.coerceIn(0.02f, 0.98f)
                Spacer(modifier = Modifier.weight(frac))
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(c.accent)
                )
                Spacer(modifier = Modifier.weight(1f - frac))
            }
        }
        TimeDisplay(
            text = end,
            fontSize = 22.sp,
            color = c.muted,
            horizontalScale = 0.9f,
            letterSpacing = 0.sp,
            transformOrigin = TransformOrigin(1f, 0.5f)
        )
    }
}

@Composable
private fun QuickTimePickerRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    testTag: String
) {
    val c = DaylightTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = c.text)
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = c.surface2,
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier
                .defaultMinSize(minWidth = 84.dp, minHeight = 48.dp)
                .testTag(testTag)
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = c.accent
                )
            }
        }
    }
}

@Composable
fun WakeInputStatus(
    wake: WakeUiState,
    boundLightEntity: HomeAssistantEntitySummary? = null,
    boundSleepEntity: HomeAssistantEntitySummary? = null,
    onToggleRoomLight: () -> Unit,
    onPickPhaseAnchor: () -> Unit,
    onClearPhaseAnchor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val rec = wake.recommendation
    val active = rec?.let { r ->
        r.allCandidatesChronological.firstOrNull { it.epochMs == wake.selectedCandidateEpochMs } ?: r.best
    }
    val anchorTimeText = wake.phaseOriginAtEpochMs?.let { ms ->
        val cal = Calendar.getInstance(TimeZone.getTimeZone(wake.timezone)).apply { timeInMillis = ms }
        String.format(Locale.ROOT, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }
    val ediSubtitle = buildString {
        if (wake.useModelledRoomLight && active?.prewakeMelanopicExposureLuxHours != null) {
            append(stringResource(R.string.wake_edi_modelled_note, active.prewakeMelanopicExposureLuxHours))
        } else {
            append(stringResource(R.string.wake_edi_off_note))
        }
        if (boundLightEntity != null) {
            append("\n")
            append(stringResource(R.string.ha_wake_light_reading, boundLightEntity.friendlyName, boundLightEntity.formattedState))
        }
    }
    val sleepSubtitle = if (boundSleepEntity != null) {
        stringResource(R.string.ha_wake_sleep_reading, boundSleepEntity.friendlyName, boundSleepEntity.formattedState)
    } else {
        stringResource(R.string.wake_psg_off)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PrereqCard(
            icon = Icons.Outlined.Bedtime,
            title = stringResource(R.string.wake_process_s_title),
            subtitle = if (rec != null && active != null) {
                stringResource(
                    R.string.wake_process_s_value,
                    rec.meta.processSAtBed,
                    active.processSMean,
                    active.processSQ05,
                    active.processSQ95
                )
            } else stringResource(R.string.wake_waiting_calc),
            ready = rec != null
        )
        PrereqCard(
            icon = Icons.Outlined.WbSunny,
            title = stringResource(R.string.wake_process_c_title),
            subtitle = if (wake.hasPhaseAnchor && anchorTimeText != null) {
                stringResource(R.string.wake_process_c_anchor_time, anchorTimeText)
            } else {
                stringResource(R.string.wake_process_c_off)
            },
            ready = wake.hasPhaseAnchor,
            onClick = if (wake.hasPhaseAnchor) onClearPhaseAnchor else onPickPhaseAnchor
        )
        PrereqCard(
            icon = Icons.Outlined.LightMode,
            title = stringResource(R.string.wake_edi_title),
            subtitle = ediSubtitle,
            ready = wake.useModelledRoomLight && wake.ediCoveragePercent >= 80,
            onClick = onToggleRoomLight
        )
        PrereqCard(
            icon = Icons.Outlined.Info,
            title = stringResource(R.string.wake_cycle_title),
            subtitle = stringResource(
                if (rec?.meta?.cycleAlignmentActive == true) R.string.wake_cycle_active else R.string.wake_cycle_inactive
            ),
            ready = rec?.meta?.cycleAlignmentActive == true
        )
        PrereqCard(
            icon = Icons.Outlined.Alarm,
            title = stringResource(R.string.wake_psg_title),
            subtitle = sleepSubtitle,
            ready = wake.psgConnected
        )
    }
}

@Composable
private fun PrereqCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ready: Boolean,
    onClick: (() -> Unit)? = null
) {
    val c = DaylightTheme.colors
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(c.surface3),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = c.secondary, modifier = Modifier.size(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = c.text)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (ready) c.teal else c.warning)
            )
        }
    }
}

private fun formatMinOfDay(minutes: Int): String {
    val m = ((minutes % 1440) + 1440) % 1440
    return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
}

@Composable
private fun localizeConfidenceFlag(flag: String): String = when (flag) {
    "sleep_onset_is_inferred_from_immobility" -> stringResource(R.string.wake_flag_inferred_onset)
    "personal_sleep_onset_latency_not_calibrated_from_PSG" -> stringResource(R.string.wake_flag_latency_uncalibrated)
    "cycle_duration_uses_population_prior" -> stringResource(R.string.wake_flag_cycle_prior)
    "no_PSG_first_N2_cycle_origin" -> stringResource(R.string.wake_flag_no_psg_n2)
    "adult_population_prior_alignment_disabled" -> stringResource(R.string.wake_flag_prior_disabled)
    "circadian_phase_not_anchored" -> stringResource(R.string.wake_flag_circadian_unanchored)
    "no_PSG_stage_profile" -> stringResource(R.string.wake_flag_no_psg_stage)
    "sleep_history_shorter_than_recommended_warmup" -> stringResource(R.string.wake_flag_short_history)
    "no_measured_melanopic_EDI_series" -> stringResource(R.string.wake_flag_no_edi)
    "melanopic_EDI_insufficient_coverage" -> stringResource(R.string.wake_flag_edi_low_cov)
    "light_score_is_exposure_heuristic" -> stringResource(R.string.wake_flag_light_heuristic)
    "top_candidate_at_alarm_window_edge" -> stringResource(R.string.wake_flag_window_edge)
    "score_is_relative_model_ranking" -> stringResource(R.string.wake_flag_relative_ranking)
    else -> flag
}
