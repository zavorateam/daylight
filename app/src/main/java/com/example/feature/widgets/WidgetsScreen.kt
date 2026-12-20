package com.example.feature.widgets

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.AnalogClockFace
import com.example.design.BadgeTone
import com.example.design.DaylightTheme
import com.example.design.SegmentedControl
import com.example.design.SettingRow
import com.example.design.StatusBadge
import com.example.design.SwitchControl
import com.example.design.TimeDisplay
import com.example.domain.ClockStyle
import com.example.domain.SettingsSection
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize
import com.example.domain.WindowWidthClass
import com.example.feature.settings.SettingsSectionList
import kotlin.math.roundToInt

@Composable
fun WidgetsScreen(
    windowClass: WindowWidthClass,
    widgets: List<WidgetInstanceConfig>,
    showSettingsNav: Boolean,
    onSelectSettingsSection: (SettingsSection) -> Unit,
    onSizeChange: (String, WidgetSize) -> Unit,
    onOpenConfigurator: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val useSplit = showSettingsNav && windowClass >= WindowWidthClass.MEDIUM

    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
        if (useSplit) {
            Row(
                modifier = Modifier
                    .widthIn(max = 1080.dp)
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top
            ) {
                SettingsSectionList(
                    selectedSection = SettingsSection.WIDGETS,
                    horizontal = false,
                    onSelectSection = onSelectSettingsSection,
                    modifier = Modifier.width(232.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    WidgetGallery(
                        widgets = widgets,
                        onSizeChange = onSizeChange,
                        onOpenConfigurator = onOpenConfigurator,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = stringResource(R.string.widget_stale_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = DaylightTheme.colors.muted
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .widthIn(max = 1040.dp)
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (showSettingsNav) {
                    SettingsSectionList(
                        selectedSection = SettingsSection.WIDGETS,
                        horizontal = true,
                        onSelectSection = onSelectSettingsSection
                    )
                }
                WidgetGallery(
                    widgets = widgets,
                    onSizeChange = onSizeChange,
                    onOpenConfigurator = onOpenConfigurator,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = stringResource(R.string.widget_stale_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = DaylightTheme.colors.muted
                )
            }
        }
    }
}

@Composable
fun WidgetGallery(
    widgets: List<WidgetInstanceConfig>,
    onSizeChange: (String, WidgetSize) -> Unit,
    onOpenConfigurator: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = when {
            maxWidth >= 900.dp -> 3
            maxWidth >= 560.dp -> 2
            else -> 1
        }
        val gap = 12.dp
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            widgets.chunked(cols).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    rowItems.forEach { w ->
                        WidgetInstance(
                            config = w,
                            onSizeChange = { onSizeChange(w.id, it) },
                            onConfigure = { onOpenConfigurator(w.id) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowItems.size < cols) {
                        repeat(cols - rowItems.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
fun WidgetInstance(
    config: WidgetInstanceConfig,
    onSizeChange: (WidgetSize) -> Unit,
    onConfigure: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier.testTag("widget_card_${config.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(config.title, style = MaterialTheme.typography.titleSmall, color = c.text)
                StatusBadge(text = stringResource(R.string.widget_preview_badge), tone = BadgeTone.NEUTRAL)
            }

            WidgetPreview(config = config)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                WidgetSize.entries.forEach { sz ->
                    val isSelected = config.size == sz
                    val label = when (sz) {
                        WidgetSize.SMALL -> stringResource(R.string.widget_size_small)
                        WidgetSize.MEDIUM -> stringResource(R.string.widget_size_medium)
                        WidgetSize.LARGE -> stringResource(R.string.widget_size_large)
                    }
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = if (isSelected) c.accent.copy(alpha = 0.14f) else c.surface2,
                        border = BorderStroke(1.dp, if (isSelected) c.accent else c.border),
                        modifier = Modifier
                            .weight(1f)
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSizeChange(sz) }
                            )
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("widget_size_${config.id}_${sz.name.lowercase()}")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) c.accent else c.muted
                            )
                        }
                    }
                }
            }

            ActionButton(
                text = stringResource(R.string.widget_configure),
                variant = ActionVariant.GHOST,
                onClick = onConfigure,
                modifier = Modifier.fillMaxWidth(),
                testTag = "widget_configure_${config.id}"
            )
        }
    }
}

@Composable
fun WidgetPreview(
    config: WidgetInstanceConfig,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val alpha = (config.opacityPercent / 100f).coerceIn(0.45f, 1f)
    // This is a style preview, not a live widget instance. Never fabricate a clock,
    // alarm, timer, stopwatch or wake recommendation value in the preview.
    val previewText = "—"
    val textColor = when (config.family) {
        WidgetFamily.ALARM -> c.accentText
        WidgetFamily.WORLD -> Color(0xFFEAF7FF)
        else -> c.text
    }
    val boxHeight = when (config.size) {
        WidgetSize.SMALL -> 112.dp
        WidgetSize.MEDIUM -> 132.dp
        WidgetSize.LARGE -> 158.dp
    }
    val styleLabel = when (config.style) {
        ClockStyle.DIGITAL -> stringResource(R.string.style_digital)
        ClockStyle.ANALOG -> stringResource(R.string.style_analog)
        ClockStyle.HYBRID -> stringResource(R.string.style_hybrid)
    }
    val sizeLabel = when (config.size) {
        WidgetSize.SMALL -> stringResource(R.string.widget_size_small)
        WidgetSize.MEDIUM -> stringResource(R.string.widget_size_medium)
        WidgetSize.LARGE -> stringResource(R.string.widget_size_large)
    }

    val bgModifier = when (config.family) {
        WidgetFamily.ALARM -> Modifier.background(c.accent.copy(alpha = alpha))
        WidgetFamily.WORLD -> Modifier.background(
            Brush.radialGradient(
                colors = listOf(Color(0xFF274A66).copy(alpha = alpha), Color(0xFF101F2D).copy(alpha = alpha)),
                radius = 400f
            )
        )
        else -> Modifier
            .background(c.surface2.copy(alpha = alpha))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(boxHeight)
            .clip(RoundedCornerShape(18.dp))
            .then(bgModifier)
            .semantics(mergeDescendants = true) {
                contentDescription = "$styleLabel, $sizeLabel"
            }
            .padding(14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "$styleLabel · $sizeLabel",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = textColor.copy(alpha = 0.78f)
            )
            when (config.style) {
                ClockStyle.ANALOG -> TimeDisplay(text = previewText, fontSize = 38.sp, color = textColor)
                ClockStyle.HYBRID -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TimeDisplay(text = previewText, fontSize = 28.sp, color = textColor)
                    Text(text = "—", fontSize = 18.sp, color = textColor.copy(alpha = 0.7f))
                }
                ClockStyle.DIGITAL -> TimeDisplay(
                    text = previewText,
                    fontSize = 38.sp,
                    color = textColor
                )
            }
            if (config.showSecondaryField) {
                Text(
                    text = stringResource(R.string.widget_home_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = textColor.copy(alpha = 0.78f)
                )
            } else {
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}

@Composable
fun WidgetConfiguratorSheet(
    config: WidgetInstanceConfig,
    onUpdate: ((WidgetInstanceConfig) -> WidgetInstanceConfig) -> Unit
) {
    val c = DaylightTheme.colors
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        WidgetPreview(config = config)
        SettingRow(
            title = stringResource(R.string.setting_global_clock_style),
            stacked = true
        ) {
            SegmentedControl(
                options = listOf(
                    ClockStyle.DIGITAL to stringResource(R.string.style_digital),
                    ClockStyle.ANALOG to stringResource(R.string.style_analog),
                    ClockStyle.HYBRID to stringResource(R.string.style_hybrid)
                ),
                selected = config.style,
                onSelect = { st -> onUpdate { it.copy(style = st) } }
            )
        }
        SettingRow(title = stringResource(R.string.widget_opacity_label, config.opacityPercent)) {
            Slider(
                value = config.opacityPercent.toFloat(),
                onValueChange = { v -> onUpdate { it.copy(opacityPercent = v.roundToInt()) } },
                valueRange = 45f..100f,
                colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent),
                modifier = Modifier.width(150.dp)
            )
        }
        SettingRow(
            title = stringResource(R.string.widget_show_secondary),
            showDivider = false
        ) {
            SwitchControl(
                checked = config.showSecondaryField,
                onCheckedChange = { on -> onUpdate { it.copy(showSecondaryField = on) } },
                contentDescriptionText = stringResource(R.string.widget_show_secondary)
            )
        }
    }
}
