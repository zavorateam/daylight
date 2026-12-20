package com.example.feature.alarms

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AppReferenceData
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.BadgeTone
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.DaylightTimePickerDialog
import com.example.design.SelectionCheckIcon
import com.example.design.SettingRow
import com.example.design.SheetOptionRow
import com.example.design.StatusBadge
import com.example.design.SwitchControl
import com.example.design.TimeDisplay
import com.example.domain.AlarmDraft
import com.example.domain.AlarmItem
import com.example.domain.ClockFormat
import com.example.domain.TimeFormatting

@Composable
fun AlarmScreen(
    alarms: List<AlarmItem>,
    clockFormat: ClockFormat,
    showLabel: Boolean = true,
    showRepeatDays: Boolean = true,
    onToggleAlarm: (Long, Boolean) -> Unit,
    onOpenEditor: (Long) -> Unit,
    onOpenContextMenu: (Long) -> Unit,
    onNewAlarm: () -> Unit,
    onOpenWake: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(modifier = Modifier.widthIn(max = 1400.dp).fillMaxWidth()) {
            AlarmGrid(
                alarms = alarms,
                clockFormat = clockFormat,
                showLabel = showLabel,
                showRepeatDays = showRepeatDays,
                onToggleAlarm = onToggleAlarm,
                onEditAlarm = onOpenEditor,
                onOpenMenu = onOpenContextMenu
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Primary alarm actions below the grid.
        Row(
            modifier = Modifier
                .widthIn(max = 1400.dp)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onOpenWake,
                shape = CircleShape,
                color = c.surface2,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("alarm_open_wake_button")
            ) {
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Outlined.WbSunny,
                        contentDescription = stringResource(R.string.nav_wake),
                        tint = c.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Surface(
                onClick = onNewAlarm,
                shape = CircleShape,
                color = c.accent,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .defaultMinSize(minWidth = 54.dp, minHeight = 54.dp)
                    .testTag("alarm_add_button")
            ) {
                Box(modifier = Modifier.size(54.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.alarm_add_cd),
                        tint = c.accentText,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
fun AlarmGrid(
    alarms: List<AlarmItem>,
    clockFormat: ClockFormat,
    showLabel: Boolean = true,
    showRepeatDays: Boolean = true,
    onToggleAlarm: (Long, Boolean) -> Unit,
    onEditAlarm: (Long) -> Unit,
    onOpenMenu: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    if (alarms.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(220.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.alarm_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted
            )
        }
        return
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = if (maxWidth < 460.dp) 10.dp else 12.dp
        val twoColWidth = (maxWidth - gap) / 2f
        val columns = when {
            maxWidth >= 900.dp -> 4
            maxWidth >= 620.dp -> 3
            twoColWidth >= 138.dp -> 2
            else -> 1
        }
        val cardWidth = (maxWidth - gap * (columns - 1)) / columns.toFloat()
        val cardHeight = (cardWidth * 1.44f * DaylightTheme.scale.cardScale)
            .coerceIn(232.dp, 360.dp)

        Column(
            verticalArrangement = Arrangement.spacedBy(gap),
            modifier = Modifier.fillMaxWidth()
        ) {
            alarms.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    rowItems.forEach { alarm ->
                        AlarmCard(
                            alarm = alarm,
                            clockFormat = clockFormat,
                            cardHeight = cardHeight,
                            showLabel = showLabel,
                            showRepeatDays = showRepeatDays,
                            onToggle = { onToggleAlarm(alarm.id, it) },
                            onEdit = { onEditAlarm(alarm.id) },
                            onOpenMenu = { onOpenMenu(alarm.id) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowItems.size < columns) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun formatRepeatDaysLabel(repeatDays: Set<Int>): String {
    return when {
        repeatDays.isEmpty() -> stringResource(R.string.alarm_repeat_once)
        repeatDays.size == 7 -> stringResource(R.string.alarm_repeat_daily)
        repeatDays == setOf(1, 2, 3, 4, 5) -> stringResource(R.string.alarm_repeat_weekdays)
        repeatDays == setOf(6, 7) -> stringResource(R.string.alarm_repeat_weekends)
        else -> {
            AppReferenceData.weekdayResIds
                .filter { (dayNum, _) -> dayNum in repeatDays }
                .map { (_, resId) -> stringResource(resId) }
                .joinToString(", ")
        }
    }
}

@Composable
fun AlarmCard(
    alarm: AlarmItem,
    clockFormat: ClockFormat,
    cardHeight: Dp,
    showLabel: Boolean = true,
    showRepeatDays: Boolean = true,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val colorSpec = tween<Color>(
        durationMillis = if (reduceMotion) 0 else 420,
        easing = FastOutSlowInEasing
    )
    val cardBg by animateColorAsState(
        targetValue = if (alarm.enabled) c.accent else c.surface2,
        animationSpec = colorSpec,
        label = "alarm_card_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (alarm.enabled) Color.Transparent else c.border.copy(alpha = 0.48f),
        animationSpec = colorSpec,
        label = "alarm_card_border"
    )
    val numeralColor by animateColorAsState(
        targetValue = if (alarm.enabled) c.accentText else c.muted.copy(alpha = 0.78f),
        animationSpec = colorSpec,
        label = "alarm_numeral_color"
    )
    val periodColor by animateColorAsState(
        targetValue = if (alarm.enabled) c.accentText else c.muted.copy(alpha = 0.76f),
        animationSpec = colorSpec,
        label = "alarm_period_color"
    )
    val labelColor by animateColorAsState(
        targetValue = if (alarm.enabled) c.accentText.copy(alpha = 0.88f) else c.text.copy(alpha = 0.86f),
        animationSpec = colorSpec,
        label = "alarm_label_color"
    )
    val daysColor by animateColorAsState(
        targetValue = if (alarm.enabled) c.accentText.copy(alpha = 0.72f) else c.muted.copy(alpha = 0.85f),
        animationSpec = colorSpec,
        label = "alarm_days_color"
    )
    val menuIconTint by animateColorAsState(
        targetValue = if (alarm.enabled) c.accentText.copy(alpha = 0.82f) else c.muted.copy(alpha = 0.85f),
        animationSpec = colorSpec,
        label = "alarm_menu_tint"
    )
    val parts = remember(alarm.hour24, alarm.minute, clockFormat) {
        TimeFormatting.formatAlarmDisplay(alarm.hour24, alarm.minute, clockFormat)
    }
    // Always display leading zero on hours (e.g., 10 30, 07 20, 08 30, 07 00) matching the reference
    val hourPair = remember(alarm.hour24, clockFormat) {
        val h = when (clockFormat) {
            ClockFormat.H24 -> alarm.hour24
            ClockFormat.H12 -> when {
                alarm.hour24 == 0 -> 12
                alarm.hour24 > 12 -> alarm.hour24 - 12
                else -> alarm.hour24
            }
        }
        String.format("%02d", h)
    }
    val minutePair = remember(alarm.minute) { String.format("%02d", alarm.minute) }
    val stateWord = stringResource(if (alarm.enabled) R.string.alarm_enabled else R.string.alarm_disabled)
    val cardRadius = DaylightTheme.shapes.cardRadius
    val repeatSummary = formatRepeatDaysLabel(alarm.repeatDays)
    val showLabelLine = showLabel && alarm.label.isNotBlank()
    val showMeta = showLabelLine || showRepeatDays
    val smartWakeLabel = if (alarm.smartWake) stringResource(R.string.alarm_field_smart) else null
    val cardAccessibilityDescription = buildList {
        add(parts.accessibilityText)
        if (showLabelLine) add(alarm.label)
        if (showRepeatDays) add(repeatSummary)
        add(stateWord)
        if (showMeta) smartWakeLabel?.let { add(it) }
    }.joinToString(", ")

    Surface(
        shape = RoundedCornerShape(cardRadius),
        color = cardBg,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .height(cardHeight)
            .semantics(mergeDescendants = true) {
                contentDescription = cardAccessibilityDescription
            }
            .testTag("alarm_card_${alarm.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = 14.dp,
                    end = 14.dp,
                    top = if (showMeta) 14.dp else 20.dp,
                    bottom = 10.dp
                ),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (showMeta) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (showLabelLine || alarm.smartWake) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (alarm.smartWake) {
                                Icon(
                                    imageVector = Icons.Outlined.WbSunny,
                                    contentDescription = null,
                                    tint = labelColor,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            if (showLabelLine) {
                                Text(
                                    text = alarm.label,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = labelColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("alarm_label_${alarm.id}")
                                )
                            }
                        }
                    }
                    if (showRepeatDays) {
                        Text(
                            text = repeatSummary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = daysColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("alarm_days_${alarm.id}")
                        )
                    }
                }
            }

            AlarmExpressiveTimeDisplay(
                hourText = hourPair,
                minuteText = minutePair,
                period = parts.period,
                enabled = alarm.enabled,
                numeralColor = numeralColor,
                periodColor = periodColor,
                accessibilityText = parts.accessibilityText,
                onClick = onEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Pill toggle switch paired with comfortable enlarged context menu button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlarmSwitch(
                    checked = alarm.enabled,
                    onCheckedChange = onToggle,
                    contentDescription = stringResource(R.string.alarm_switch_cd, parts.accessibilityText),
                    testTag = "alarm_switch_${alarm.id}"
                )
                AlarmCardMenu(
                    tint = menuIconTint,
                    contentDescription = stringResource(R.string.alarm_menu_cd, parts.accessibilityText),
                    onClick = onOpenMenu,
                    testTag = "alarm_menu_${alarm.id}"
                )
            }
        }
    }
}

@Composable
fun AlarmCardMenu(
    tint: Color,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier
    IconButton(
        onClick = onClick,
        modifier = tagMod.size(48.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.MoreVert,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

/**
 * Reference-matched pill switch inside AlarmCard:
 * - Active (on coral card): dark maroon filled track + bright coral circular thumb on the right.
 * - Inactive (on plum card): subtle plum track with muted hairline border + muted thumb on the left.
 */
@Composable
fun AlarmSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val haptics = LocalHapticFeedback.current
    val hapticsOn = DaylightTheme.scale.hapticsEnabled

    val switchColorSpec = tween<Color>(
        durationMillis = if (reduceMotion) 0 else 320,
        easing = FastOutSlowInEasing
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) c.accentText else c.surface.copy(alpha = 0.35f),
        animationSpec = switchColorSpec,
        label = "alarm_switch_track"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) c.accentText else c.muted.copy(alpha = 0.42f),
        animationSpec = switchColorSpec,
        label = "alarm_switch_border"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) c.accent else Color.Transparent,
        animationSpec = switchColorSpec,
        label = "alarm_switch_thumb"
    )
    val thumbBorderColor by animateColorAsState(
        targetValue = if (checked) Color.Transparent else c.muted.copy(alpha = 0.55f),
        animationSpec = switchColorSpec,
        label = "alarm_switch_thumb_border"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 0.dp,
        animationSpec = if (reduceMotion) tween(0) else spring(dampingRatio = 0.82f, stiffness = 340f),
        label = "alarm_switch_offset"
    )

    val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier
    val stateDesc = stringResource(if (checked) R.string.alarm_enabled else R.string.alarm_disabled)
    Box(
        modifier = tagMod
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = 56.dp, minHeight = 48.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = { next ->
                    if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(next)
                }
            )
            .semantics {
                this.contentDescription = contentDescription
                stateDescription = stateDesc
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(32.dp)
                .clip(CircleShape)
                .background(trackColor)
                .border(1.5.dp, borderColor, CircleShape)
                .padding(4.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(thumbColor)
                    .border(1.5.dp, thumbBorderColor, CircleShape)
            )
        }
    }
}

// ===== DownMenu sheet contents for Alarms =====

@Composable
fun AlarmEditorSheet(
    draft: AlarmDraft,
    clockFormat: ClockFormat = ClockFormat.H24,
    onUpdateDraft: ((AlarmDraft) -> AlarmDraft) -> Unit,
    onOpenSoundPicker: () -> Unit,
    onOpenSnoozePicker: () -> Unit,
    onOpenAutoStopPicker: () -> Unit,
    onOpenWake: (() -> Unit)? = null
) {
    val c = DaylightTheme.colors
    var showTimePicker by remember { mutableStateOf(false) }
    val displayParts = remember(draft.hour24, draft.minute, clockFormat) {
        TimeFormatting.formatAlarmDisplay(draft.hour24, draft.minute, clockFormat)
    }
    val formattedTime = remember(displayParts) {
        if (displayParts.period.isNotBlank()) "${displayParts.numerals} ${displayParts.period}" else displayParts.numerals
    }

    if (showTimePicker) {
        DaylightTimePickerDialog(
            title = stringResource(R.string.alarm_field_time),
            initialHour24 = draft.hour24,
            initialMinute = draft.minute,
            is24Hour = clockFormat == ClockFormat.H24,
            onDismiss = { showTimePicker = false },
            onConfirm = { h, m ->
                onUpdateDraft { it.copy(hour24 = h, minute = m) }
                showTimePicker = false
            }
        )
    }

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SheetOptionRow(
            title = stringResource(R.string.alarm_field_time),
            subtitle = null,
            onClick = { showTimePicker = true },
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = c.accent
                    )
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = c.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            },
            testTag = "alarm_editor_time_input"
        )

        DaylightTextField(
            value = draft.label,
            onValueChange = { v -> onUpdateDraft { it.copy(label = v) } },
            label = stringResource(R.string.alarm_field_label),
            modifier = Modifier.testTag("alarm_editor_label_input")
        )

        Text(
            text = stringResource(R.string.alarm_field_days),
            style = MaterialTheme.typography.labelMedium,
            color = c.muted
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AppReferenceData.weekdayResIds.forEach { (dayNum, dayLabelRes) ->
                val isSelected = dayNum in draft.repeatDays
                Surface(
                    shape = CircleShape,
                    color = if (isSelected) c.accent.copy(alpha = 0.18f) else c.surface2,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) c.accent.copy(alpha = 0.6f) else c.border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .toggleable(
                            value = isSelected,
                            role = Role.Checkbox,
                            onValueChange = {
                                onUpdateDraft { cur ->
                                    val next = if (dayNum in cur.repeatDays) cur.repeatDays - dayNum else cur.repeatDays + dayNum
                                    cur.copy(repeatDays = next)
                                }
                            }
                        )
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("alarm_day_chip_$dayNum")
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(dayLabelRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) c.accent else c.muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }

        SheetOptionRow(
            title = stringResource(R.string.alarm_field_sound),
            subtitle = stringResource(R.string.alarm_sound_system_default),
            onClick = onOpenSoundPicker,
            trailing = {
                Text(
                    text = stringResource(R.string.action_select),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.muted
                )
            },
            testTag = "alarm_editor_sound_row"
        )

        SheetOptionRow(
            title = stringResource(R.string.alarm_field_snooze),
            subtitle = stringResource(R.string.minutes_short, draft.snoozeMinutes),
            onClick = onOpenSnoozePicker,
            trailing = {
                Text(
                    text = stringResource(R.string.action_change),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.muted
                )
            },
            testTag = "alarm_editor_snooze_row"
        )

        SheetOptionRow(
            title = stringResource(R.string.alarm_field_auto_stop),
            subtitle = stringResource(R.string.minutes_short, draft.autoStopMinutes),
            onClick = onOpenAutoStopPicker,
            trailing = {
                Text(
                    text = stringResource(R.string.action_change),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.muted
                )
            },
            testTag = "alarm_editor_autostop_row"
        )

        SettingRow(
            title = "${stringResource(R.string.alarm_field_volume)} (${draft.volume}%)"
        ) {
            val volumeLabel = stringResource(R.string.alarm_field_volume)
            Slider(
                value = draft.volume.toFloat(),
                onValueChange = { v -> onUpdateDraft { it.copy(volume = v.toInt()) } },
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent),
                modifier = Modifier.width(160.dp).semantics { contentDescription = volumeLabel }
            )
        }

        SettingRow(title = stringResource(R.string.alarm_field_fade)) {
            SwitchControl(
                checked = draft.fadeIn,
                onCheckedChange = { on -> onUpdateDraft { it.copy(fadeIn = on) } },
                contentDescriptionText = stringResource(R.string.alarm_field_fade)
            )
        }

        SettingRow(title = stringResource(R.string.alarm_field_vibration)) {
            SwitchControl(
                checked = draft.vibration,
                onCheckedChange = { on -> onUpdateDraft { it.copy(vibration = on) } },
                contentDescriptionText = stringResource(R.string.alarm_field_vibration)
            )
        }

        SettingRow(
            title = stringResource(R.string.alarm_field_smart),
            showDivider = draft.smartWake && onOpenWake != null
        ) {
            SwitchControl(
                checked = draft.smartWake,
                onCheckedChange = { on -> onUpdateDraft { it.copy(smartWake = on) } },
                contentDescriptionText = stringResource(R.string.alarm_field_smart)
            )
        }

        if (draft.smartWake && onOpenWake != null) {
            SheetOptionRow(
                title = stringResource(R.string.nav_wake),
                subtitle = stringResource(R.string.alarm_open_wake_hint),
                onClick = onOpenWake,
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = c.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                },
                testTag = "alarm_editor_open_wake_row"
            )
        }
    }
}

@Composable
fun AlarmContextSheet(
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val c = DaylightTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetOptionRow(
            title = stringResource(R.string.action_edit),
            subtitle = stringResource(R.string.alarm_edit_hint),
            onClick = onEdit,
            testTag = "alarm_ctx_edit"
        )
        SheetOptionRow(
            title = stringResource(R.string.action_duplicate),
            onClick = onDuplicate,
            testTag = "alarm_ctx_duplicate"
        )
        SheetOptionRow(
            title = stringResource(R.string.action_delete),
            titleColor = c.danger,
            onClick = onRequestDelete,
            trailing = {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = null,
                    tint = c.danger,
                    modifier = Modifier.size(18.dp)
                )
            },
            testTag = "alarm_ctx_delete"
        )
    }
}

@Composable
fun AlarmDeleteConfirmSheet(
    timeLabel: String,
    onCancel: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val c = DaylightTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = stringResource(R.string.alarm_delete_confirm_desc, timeLabel),
            style = MaterialTheme.typography.bodyMedium,
            color = c.muted
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)
        ) {
            ActionButton(
                text = stringResource(R.string.action_cancel),
                variant = ActionVariant.GHOST,
                onClick = onCancel
            )
            ActionButton(
                text = stringResource(R.string.action_delete),
                variant = ActionVariant.DANGER,
                onClick = onConfirmDelete,
                testTag = "alarm_confirm_delete_button"
            )
        }
    }
}

@Composable
fun AlarmSoundPickerSheet(
    selectedSound: String,
    onSelect: (String) -> Unit
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        AppReferenceData.soundOptions.forEach { sound ->
            val isSelected = sound == selectedSound || selectedSound !in AppReferenceData.soundOptions
            SheetOptionRow(
                title = stringResource(R.string.alarm_sound_system_default),
                selected = isSelected,
                onClick = { onSelect("system_default") },
                trailing = { SelectionCheckIcon(isSelected) },
                testTag = "sound_option_$sound"
            )
        }
    }
}

@Composable
fun AlarmIntervalPickerSheet(
    options: List<Int>,
    selectedMinutes: Int,
    onSelect: (Int) -> Unit
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { mins ->
            val isSelected = mins == selectedMinutes
            SheetOptionRow(
                title = stringResource(R.string.minutes_full, mins),
                selected = isSelected,
                onClick = { onSelect(mins) },
                trailing = { SelectionCheckIcon(isSelected) },
                testTag = "interval_option_$mins"
            )
        }
    }
}

@Composable
fun AlarmRingingOverlay(
    alarm: AlarmItem,
    clockFormat: ClockFormat,
    onSnooze: () -> Unit,
    onStop: () -> Unit
) {
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val pulseScale = if (reduceMotion) 1f else {
        val transition = rememberInfiniteTransition(label = "ring_glow")
        transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(1800),
                repeatMode = RepeatMode.Reverse
            ),
            label = "ring_glow_scale"
        ).value
    }
    val parts = remember(alarm, clockFormat) {
        TimeFormatting.formatAlarmDisplay(alarm.hour24, alarm.minute, clockFormat)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF4B2D50), Color(0xFF211527), Color(0xFF0F0C16)),
                    radius = 1200f
                )
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(340.dp)
                .graphicsLayer { scaleX = pulseScale; scaleY = pulseScale }
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0x3DFF8296), Color.Transparent)
                    )
                )
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            StatusBadge(
                text = stringResource(R.string.notif_alarm_ringing_now),
                tone = BadgeTone.ACCENT
            )
            Spacer(modifier = Modifier.height(18.dp))
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val ringingSp = (maxWidth.value * 0.28f).coerceIn(68f, 128f).sp
                TimeDisplay(
                    text = parts.numerals,
                    fontSize = ringingSp,
                    color = Color(0xFFFFF3FA),
                    accessibilityLabel = parts.accessibilityText,
                    horizontalScale = 0.84f,
                    letterSpacing = (-ringingSp.value * 0.035f).sp,
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = alarm.label,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFFF3FA),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(40.dp))
            Row(
                modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedButton(
                    onClick = onSnooze,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, Color(0x38FFFFFF)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0x24FFFFFF),
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(62.dp)
                        .testTag("ringing_snooze_button")
                ) {
                    Text(
                        text = stringResource(R.string.alarm_snooze_button, alarm.snoozeMinutes),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                Button(
                    onClick = onStop,
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFF8296),
                        contentColor = Color(0xFF451020)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(62.dp)
                        .testTag("ringing_stop_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_stop),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}
