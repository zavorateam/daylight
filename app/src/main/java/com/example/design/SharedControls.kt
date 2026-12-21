package com.example.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R

enum class BadgeTone { NEUTRAL, ACCENT, TEAL, WARNING, DANGER }

@Composable
fun StatusBadge(
    text: String,
    tone: BadgeTone = BadgeTone.NEUTRAL,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val (bg, fg, border) = when (tone) {
        BadgeTone.NEUTRAL -> Triple(c.surface2, c.muted, c.border)
        BadgeTone.ACCENT -> Triple(c.accent.copy(alpha = 0.16f), c.accent, c.accent.copy(alpha = 0.34f))
        BadgeTone.TEAL -> Triple(c.teal.copy(alpha = 0.14f), c.teal, c.teal.copy(alpha = 0.32f))
        BadgeTone.WARNING -> Triple(c.warning.copy(alpha = 0.15f), c.warning, c.warning.copy(alpha = 0.35f))
        BadgeTone.DANGER -> Triple(c.danger.copy(alpha = 0.16f), c.danger, c.danger.copy(alpha = 0.35f))
    }
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

enum class ActionVariant { PRIMARY, SECONDARY, GHOST, DANGER }

@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ActionVariant = ActionVariant.PRIMARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val haptics = LocalHapticFeedback.current
    val hapticsOn = DaylightTheme.scale.hapticsEnabled
    val wrappedClick = {
        if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    val tagModifier = if (testTag != null) modifier.testTag(testTag) else modifier

    val content: @Composable () -> Unit = {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }

    when (variant) {
        ActionVariant.PRIMARY -> Button(
            onClick = wrappedClick,
            enabled = enabled,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = c.accent,
                contentColor = c.accentText,
                disabledContainerColor = c.accent.copy(alpha = 0.35f),
                disabledContentColor = c.accentText.copy(alpha = 0.6f)
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            modifier = tagModifier.defaultMinSize(minHeight = 48.dp)
        ) { content() }

        ActionVariant.SECONDARY -> OutlinedButton(
            onClick = wrappedClick,
            enabled = enabled,
            shape = CircleShape,
            border = BorderStroke(1.dp, c.border),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = c.surface3,
                contentColor = c.text
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            modifier = tagModifier.defaultMinSize(minHeight = 48.dp)
        ) { content() }

        ActionVariant.GHOST -> OutlinedButton(
            onClick = wrappedClick,
            enabled = enabled,
            shape = CircleShape,
            border = BorderStroke(1.dp, c.border),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = c.muted
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            modifier = tagModifier.defaultMinSize(minHeight = 48.dp)
        ) { content() }

        ActionVariant.DANGER -> OutlinedButton(
            onClick = wrappedClick,
            enabled = enabled,
            shape = CircleShape,
            border = BorderStroke(1.dp, c.danger.copy(alpha = 0.35f)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = c.danger.copy(alpha = 0.16f),
                contentColor = c.danger
            ),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            modifier = tagModifier.defaultMinSize(minHeight = 48.dp)
        ) { content() }
    }
}

@Composable
fun SwitchControl(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
    invertedOnAccent: Boolean = false,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val haptics = LocalHapticFeedback.current
    val hapticsOn = DaylightTheme.scale.hapticsEnabled

    val trackColor by animateColorAsState(
        targetValue = when {
            invertedOnAccent && checked -> c.accentText.copy(alpha = 0.36f)
            checked -> c.accent
            else -> c.surface3
        },
        animationSpec = if (reduceMotion) tween(0) else tween(180),
        label = "switch_track"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            invertedOnAccent && checked -> c.accentText.copy(alpha = 0.44f)
            checked -> c.accent
            else -> c.border
        },
        animationSpec = if (reduceMotion) tween(0) else tween(180),
        label = "switch_border"
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            invertedOnAccent && checked -> c.accent
            checked -> c.accentText
            else -> c.muted
        },
        animationSpec = if (reduceMotion) tween(0) else tween(180),
        label = "switch_thumb"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 23.dp else 0.dp,
        animationSpec = if (reduceMotion) tween(0) else spring(stiffness = 500f),
        label = "switch_offset"
    )

    val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier

    val stateDesc = stringResource(if (checked) R.string.alarm_enabled else R.string.alarm_disabled)

    Box(
        modifier = tagMod
            .minimumInteractiveComponentSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onClick = {
                    if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(!checked)
                }
            )
            .semantics {
                contentDescription = contentDescriptionText
                stateDescription = stateDesc
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(54.dp)
                .height(31.dp)
                .clip(CircleShape)
                .background(trackColor)
                .border(1.dp, borderColor, CircleShape)
                .padding(4.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(21.dp)
                    .clip(CircleShape)
                    .background(thumbColor)
            )
        }
    }
}

@Immutable
data class SegmentedOption<T>(
    val value: T,
    val label: String? = null,
    val icon: ImageVector? = null,
    val contentDescription: String? = label,
    val testTagSuffix: String = value.toString().lowercase()
)

@Composable
fun <T> SegmentedControl(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    groupContentDescription: String? = null,
    testTagPrefix: String? = null
) {
    SegmentedControl(
        items = options.map { (value, label) -> SegmentedOption(value = value, label = label) },
        selected = selected,
        onSelect = onSelect,
        modifier = modifier,
        scrollable = scrollable,
        groupContentDescription = groupContentDescription,
        testTagPrefix = testTagPrefix
    )
}

@JvmName("SegmentedControlWithOptions")
@Composable
fun <T> SegmentedControl(
    items: List<SegmentedOption<T>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    groupContentDescription: String? = null,
    testTagPrefix: String? = null
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val colorSpec = tween<Color>(durationMillis = if (reduceMotion) 0 else 180)
    val containerMod = if (groupContentDescription != null) {
        modifier.semantics { contentDescription = groupContentDescription }
    } else {
        modifier
    }

    val scrollState = rememberScrollState()
    var viewportWidth by remember { mutableIntStateOf(0) }
    val itemBounds = remember { mutableStateMapOf<T, Pair<Int, Int>>() }

    LaunchedEffect(selected, viewportWidth, itemBounds[selected]) {
        if (scrollable && viewportWidth > 0) {
            val bounds = itemBounds[selected] ?: return@LaunchedEffect
            val target = (bounds.first + bounds.second / 2 - viewportWidth / 2).coerceAtLeast(0)
            if (reduceMotion) scrollState.scrollTo(target) else scrollState.animateScrollTo(target)
        }
    }

    Surface(
        shape = CircleShape,
        color = c.surface2,
        border = BorderStroke(1.dp, c.border.copy(alpha = 0.55f)),
        modifier = containerMod.onSizeChanged { viewportWidth = it.width }
    ) {
        val rowMod = Modifier
            .clip(CircleShape)
            .let { if (scrollable) it.horizontalScroll(scrollState) else it }
            .padding(4.dp)

        Row(
            modifier = rowMod,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { option ->
                val isSelected = option.value == selected
                val activeBg by animateColorAsState(
                    targetValue = if (isSelected) {
                        c.accent.copy(alpha = if (c.isDark) 0.22f else 0.16f)
                    } else {
                        Color.Transparent
                    },
                    animationSpec = colorSpec,
                    label = "segmented_bg"
                )
                val fgColor by animateColorAsState(
                    targetValue = if (isSelected) c.accent else c.muted,
                    animationSpec = colorSpec,
                    label = "segmented_fg"
                )
                val isIconOnly = option.icon != null && option.label == null
                val itemTagMod = if (testTagPrefix != null) {
                    Modifier.testTag("${testTagPrefix}_${option.testTagSuffix}")
                } else {
                    Modifier
                }

                Box(
                    modifier = Modifier
                        .onPlaced { coords ->
                            itemBounds[option.value] = coords.positionInParent().x.toInt() to coords.size.width
                        }
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .clickable(role = Role.Tab) { onSelect(option.value) }
                        .semantics {
                            this.selected = isSelected
                            option.contentDescription?.let { this.contentDescription = it }
                        }
                        .then(itemTagMod),
                    contentAlignment = Alignment.Center
                ) {
                    val pillModifier = Modifier
                        .clip(CircleShape)
                        .background(activeBg)

                    if (isIconOnly) {
                        Box(
                            modifier = pillModifier.size(38.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = option.icon!!,
                                contentDescription = null,
                                tint = fgColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else {
                        Row(
                            modifier = pillModifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (option.icon != null) {
                                Icon(
                                    imageVector = option.icon,
                                    contentDescription = null,
                                    tint = fgColor,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                            if (option.label != null) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = fgColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SectionDivider(modifier: Modifier = Modifier) {
    val c = DaylightTheme.colors
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(c.border.copy(alpha = 0.7f))
    )
}

@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    stacked: Boolean = false,
    showDivider: Boolean = true,
    control: @Composable () -> Unit
) {
    val c = DaylightTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        if (stacked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text
                    )
                    if (subtitle != null) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted
                        )
                    }
                }
                Box(modifier = Modifier.fillMaxWidth()) {
                    control()
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text
                    )
                    if (subtitle != null) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted
                        )
                    }
                }
                Box(contentAlignment = Alignment.CenterEnd) {
                    control()
                }
            }
        }
        if (showDivider) {
            SectionDivider()
        }
    }
}

@Composable
fun DaylightTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true
) {
    val c = DaylightTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label?.let { text -> { Text(text) } },
        placeholder = placeholder?.let { text -> { Text(text) } },
        singleLine = singleLine,
        isError = isError,
        supportingText = supportingText?.let { text -> { Text(text) } },
        keyboardOptions = keyboardOptions,
        visualTransformation = visualTransformation,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = c.accent,
            unfocusedBorderColor = c.border,
            focusedTextColor = c.text,
            unfocusedTextColor = c.text,
            focusedContainerColor = c.surface2,
            unfocusedContainerColor = c.surface2
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun SelectionCheckIcon(
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    if (selected) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = DaylightTheme.colors.accent,
            modifier = modifier.size(18.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> OptionChipGroup(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    testTagPrefix: String? = null
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            PillChip(
                label = label,
                selected = value == selected,
                onClick = { onSelect(value) },
                testTag = testTagPrefix?.let { "${it}_${value.toString().lowercase()}" }
            )
        }
    }
}

@Composable
fun PillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) c.accent.copy(alpha = 0.18f) else c.surface2,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) c.accent.copy(alpha = 0.6f) else c.border
        ),
        modifier = tagMod
            .minimumInteractiveComponentSize()
            .semantics { this.selected = selected }
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) c.accent else c.muted,
                maxLines = 1
            )
        }
    }
}

@Composable
fun SheetOptionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selected: Boolean = false,
    titleColor: Color? = null,
    trailing: (@Composable () -> Unit)? = null,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val shape = RoundedCornerShape(DaylightTheme.shapes.innerRadius.coerceAtLeast(12.dp))
    val tagMod = if (testTag != null) modifier.testTag(testTag) else modifier
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (selected) c.accent.copy(alpha = 0.11f) else c.surface2,
        border = BorderStroke(1.dp, if (selected) c.accent else c.border),
        modifier = tagMod
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .semantics { this.selected = selected }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = titleColor ?: c.text
                )
                if (subtitle != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.muted
                    )
                }
            }
            if (trailing != null) trailing()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaylightTimePickerDialog(
    title: String,
    initialHour24: Int,
    initialMinute: Int,
    is24Hour: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (hour24: Int, minute: Int) -> Unit
) {
    val c = DaylightTheme.colors
    val pickerState = rememberTimePickerState(
        initialHour = initialHour24.coerceIn(0, 23),
        initialMinute = initialMinute.coerceIn(0, 59),
        is24Hour = is24Hour
    )
    var useKeyboardInput by remember { mutableStateOf(false) }

    val pickerColors = TimePickerDefaults.colors(
        clockDialColor = c.surface2,
        clockDialSelectedContentColor = c.accentText,
        clockDialUnselectedContentColor = c.text,
        selectorColor = c.accent,
        containerColor = c.surface,
        periodSelectorBorderColor = c.border,
        periodSelectorSelectedContainerColor = c.accent.copy(alpha = 0.22f),
        periodSelectorUnselectedContainerColor = c.surface2,
        periodSelectorSelectedContentColor = c.accent,
        periodSelectorUnselectedContentColor = c.muted,
        timeSelectorSelectedContainerColor = c.accent.copy(alpha = 0.22f),
        timeSelectorUnselectedContainerColor = c.surface2,
        timeSelectorSelectedContentColor = c.accent,
        timeSelectorUnselectedContentColor = c.text
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
            color = c.surface,
            border = BorderStroke(1.dp, c.border),
            tonalElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .testTag("m3_time_picker_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text,
                    modifier = Modifier.fillMaxWidth()
                )

                val pickerTypography = MaterialTheme.typography.copy(
                    displayLarge = androidx.compose.ui.text.TextStyle(
                        fontFamily = UiBodyFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 57.sp,
                        lineHeight = 64.sp,
                        letterSpacing = (-0.25).sp,
                        fontFeatureSettings = "tnum, lnum"
                    )
                )
                MaterialTheme(
                    colorScheme = MaterialTheme.colorScheme,
                    typography = pickerTypography,
                    shapes = MaterialTheme.shapes
                ) {
                    if (useKeyboardInput) {
                        TimeInput(state = pickerState, colors = pickerColors)
                    } else {
                        TimePicker(state = pickerState, colors = pickerColors)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { useKeyboardInput = !useKeyboardInput },
                        modifier = Modifier.testTag("time_picker_mode_toggle")
                    ) {
                        Icon(
                            imageVector = if (useKeyboardInput) Icons.Outlined.Schedule else Icons.Outlined.Keyboard,
                            contentDescription = stringResource(
                                if (useKeyboardInput) R.string.cd_switch_to_clock_dial
                                else R.string.cd_switch_to_keyboard_input
                            ),
                            tint = c.secondary
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionButton(
                            text = stringResource(R.string.action_cancel),
                            variant = ActionVariant.GHOST,
                            onClick = onDismiss,
                            testTag = "time_picker_cancel_button"
                        )
                        ActionButton(
                            text = stringResource(R.string.action_done),
                            variant = ActionVariant.PRIMARY,
                            onClick = { onConfirm(pickerState.hour, pickerState.minute) },
                            testTag = "time_picker_confirm_button"
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AddActionCard(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.Add,
    compact: Boolean = false,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    val haptics = LocalHapticFeedback.current
    val hapticsOn = DaylightTheme.scale.hapticsEnabled
    val cardModifier = (if (testTag != null) modifier.testTag(testTag) else modifier)
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)

    Surface(
        onClick = {
            if (hapticsOn) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.accent.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
        modifier = cardModifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(if (compact) 24.dp else 30.dp)
            )
            Spacer(modifier = Modifier.height(if (compact) 4.dp else 8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = c.accent,
                textAlign = TextAlign.Center,
                maxLines = if (compact) 1 else 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


