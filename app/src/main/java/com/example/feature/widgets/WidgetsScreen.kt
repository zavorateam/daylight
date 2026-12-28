package com.example.feature.widgets

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.BadgeTone
import com.example.design.DaylightTheme
import com.example.design.SegmentedControl
import com.example.design.SettingRow
import com.example.design.StatusBadge
import com.example.design.SwitchControl
import com.example.design.TimeDisplay
import com.example.domain.ClockStyle
import com.example.domain.SettingsSection
import com.example.domain.SolarEventsCalculator
import com.example.domain.SolarState
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetPaletteId
import com.example.domain.WindowWidthClass
import com.example.feature.settings.SettingsSectionList
import com.example.platform.widgets.DayTimelineInput
import com.example.platform.widgets.DayTimelineWidgetBitmapRenderer
import com.example.platform.widgets.EarthWidgetBitmapRenderer
import com.example.platform.widgets.InstalledWidgetInstance
import com.example.platform.widgets.WidgetPalettes
import com.example.platform.widgets.WidgetPerInstanceConfig
import com.example.platform.widgets.WidgetRichContext
import com.example.platform.widgets.WidgetSnapshot
import com.example.platform.widgets.WidgetStateStore
import com.example.platform.widgets.WidgetUpdateCoordinator
import com.example.platform.widgets.resolveWidgetObserverZone

/** Formats a launcher appWidgetId route key for DownMenuRoute.WidgetConfigurator. */
fun encodeInstalledWidgetKey(family: WidgetFamily, appWidgetId: Int): String =
    "inst:${family.name}:$appWidgetId"

fun parseInstalledWidgetKey(key: String): InstalledWidgetInstance? {
    if (!key.startsWith("inst:")) return null
    val parts = key.split(':')
    if (parts.size != 3) return null
    val family = runCatching { WidgetFamily.valueOf(parts[1]) }.getOrNull() ?: return null
    val id = parts[2].toIntOrNull() ?: return null
    return InstalledWidgetInstance(id, family)
}

@Composable
fun WidgetsScreen(
    windowClass: WindowWidthClass,
    widgets: List<WidgetInstanceConfig>,
    showSettingsNav: Boolean,
    onSelectSettingsSection: (SettingsSection) -> Unit,
    onOpenConfigurator: (String) -> Unit,
    onBack: () -> Unit,
    onRefreshAll: () -> Unit = {},
    onRequestPin: (WidgetFamily) -> Boolean = { false },
    modifier: Modifier = Modifier,
    installedInstancesOverrideForTest: List<InstalledWidgetInstance>? = null,
    canPinOverrideForTest: Boolean? = null
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val store = remember(context) { WidgetStateStore(context) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val installed = remember(context, refreshTick, installedInstancesOverrideForTest) {
        installedInstancesOverrideForTest ?: WidgetUpdateCoordinator.listInstalledInstances(context)
    }
    val canPin = remember(context, canPinOverrideForTest) {
        canPinOverrideForTest ?: WidgetUpdateCoordinator.canRequestPin(context)
    }
    val snapshot = remember(context, refreshTick) { store.loadSnapshot() }
    val rich = remember(context, refreshTick) { store.loadRichContext() }
    val useSplit = showSettingsNav && windowClass >= WindowWidthClass.MEDIUM

    val contentBlock: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Section 1: Installed launcher widget instances
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.widget_installed_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = DaylightTheme.colors.text
                )
                ActionButton(
                    text = stringResource(R.string.action_refresh),
                    variant = ActionVariant.GHOST,
                    onClick = {
                        onRefreshAll()
                        WidgetUpdateCoordinator.refreshAll(context)
                        refreshTick++
                    },
                    testTag = "widgets_refresh_all_button"
                )
            }

            if (installed.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                    color = DaylightTheme.colors.surface,
                    border = BorderStroke(1.dp, DaylightTheme.colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("widgets_installed_empty")
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.widget_installed_empty_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = DaylightTheme.colors.text
                        )
                        Text(
                            text = stringResource(R.string.widget_installed_empty_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = DaylightTheme.colors.muted
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    installed.forEach { inst ->
                        val instCfg = remember(inst.appWidgetId, inst.family, refreshTick) {
                            store.loadInstanceConfig(inst.appWidgetId, inst.family)
                        }
                        InstalledWidgetRow(
                            instance = inst,
                            config = instCfg,
                            snapshot = snapshot,
                            rich = rich,
                            onConfigure = {
                                onOpenConfigurator(encodeInstalledWidgetKey(inst.family, inst.appWidgetId))
                            },
                            onRefresh = {
                                WidgetUpdateCoordinator.refreshInstance(context, inst.family, inst.appWidgetId)
                                refreshTick++
                            }
                        )
                    }
                }
            }

            // Section 2: Add to home screen catalog
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.widget_catalog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = DaylightTheme.colors.text
                )
                if (!canPin) {
                    StatusBadge(
                        text = stringResource(R.string.widget_pin_manual_badge),
                        tone = BadgeTone.NEUTRAL
                    )
                }
            }

            WidgetGallery(
                widgets = widgets,
                snapshot = snapshot,
                rich = rich,
                canPin = canPin,
                onPin = { family ->
                    onRequestPin(family)
                    refreshTick++
                },
                onOpenConfigurator = onOpenConfigurator,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = if (canPin) {
                    stringResource(R.string.widget_stale_note)
                } else {
                    stringResource(R.string.widget_pin_unavailable_note)
                },
                style = MaterialTheme.typography.bodySmall,
                color = DaylightTheme.colors.muted
            )
        }
    }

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
                Box(modifier = Modifier.weight(1f)) {
                    contentBlock()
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
                contentBlock()
            }
        }
    }
}

@Composable
private fun InstalledWidgetRow(
    instance: InstalledWidgetInstance,
    config: WidgetPerInstanceConfig,
    snapshot: WidgetSnapshot,
    rich: WidgetRichContext,
    onConfigure: () -> Unit,
    onRefresh: () -> Unit
) {
    val c = DaylightTheme.colors
    val pal = WidgetPalettes.resolve(config.paletteId)
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("installed_widget_${instance.appWidgetId}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = widgetFamilyTitle(instance.family),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = c.text
                    )
                    Text(
                        text = stringResource(R.string.widget_instance_id_label, instance.appWidgetId),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.muted
                    )
                }
                StatusBadge(
                    text = widgetPaletteLabel(config.paletteId),
                    tone = BadgeTone.ACCENT
                )
            }

            WidgetPreview(
                family = instance.family,
                style = config.style,
                paletteId = config.paletteId,
                showSecondary = config.showSecondary,
                snapshot = snapshot,
                rich = rich
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ActionButton(
                    text = stringResource(R.string.widget_configure),
                    variant = ActionVariant.PRIMARY,
                    onClick = onConfigure,
                    modifier = Modifier.weight(1f),
                    testTag = "installed_widget_configure_${instance.appWidgetId}"
                )
                ActionButton(
                    text = stringResource(R.string.action_refresh),
                    variant = ActionVariant.GHOST,
                    onClick = onRefresh,
                    testTag = "installed_widget_refresh_${instance.appWidgetId}"
                )
            }
        }
    }
}

@Composable
fun WidgetGallery(
    widgets: List<WidgetInstanceConfig>,
    snapshot: WidgetSnapshot,
    rich: WidgetRichContext,
    canPin: Boolean,
    onPin: (WidgetFamily) -> Unit,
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
                        WidgetCatalogCard(
                            config = w,
                            snapshot = snapshot,
                            rich = rich,
                            canPin = canPin,
                            onPin = { onPin(w.family) },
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
fun WidgetCatalogCard(
    config: WidgetInstanceConfig,
    snapshot: WidgetSnapshot,
    rich: WidgetRichContext,
    canPin: Boolean,
    onPin: () -> Unit,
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
                Text(
                    text = widgetFamilyTitle(config.family),
                    style = MaterialTheme.typography.titleSmall,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                StatusBadge(
                    text = widgetPaletteLabel(config.paletteId),
                    tone = BadgeTone.NEUTRAL
                )
            }

            WidgetPreview(
                family = config.family,
                style = config.style,
                paletteId = config.paletteId,
                showSecondary = config.showSecondaryField,
                snapshot = snapshot,
                rich = rich
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (canPin) {
                    ActionButton(
                        text = stringResource(R.string.widget_add_to_home),
                        variant = ActionVariant.PRIMARY,
                        onClick = onPin,
                        modifier = Modifier.weight(1f),
                        testTag = "widget_pin_${config.id}"
                    )
                }
                ActionButton(
                    text = stringResource(R.string.widget_configure),
                    variant = ActionVariant.GHOST,
                    onClick = onConfigure,
                    modifier = Modifier.weight(1f),
                    testTag = "widget_configure_${config.id}"
                )
            }
        }
    }
}

@Composable
fun WidgetPreview(
    family: WidgetFamily,
    style: ClockStyle,
    paletteId: WidgetPaletteId,
    showSecondary: Boolean,
    snapshot: WidgetSnapshot,
    rich: WidgetRichContext,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val pal = WidgetPalettes.resolve(paletteId)
    val bgBrush = Brush.linearGradient(
        colors = listOf(Color(pal.bgStart), Color(pal.bgEnd))
    )
    val textColor = Color(pal.text)
    val mutedColor = Color(pal.muted)
    val accentColor = Color(pal.accent)
    val now = remember { System.currentTimeMillis() }
    val observerZoneId = resolveWidgetObserverZone(snapshot, rich)

    val solar = remember(now, rich.observerLat, rich.observerLon, observerZoneId, rich.observerLocationConfirmed) {
        SolarEventsCalculator.compute(
            instantMillis = now,
            latitudeDeg = rich.observerLat,
            longitudeDeg = rich.observerLon,
            zoneId = observerZoneId,
            locationConfirmed = rich.observerLocationConfirmed
        )
    }

    val boxHeight = when (family) {
        WidgetFamily.EARTH -> 128.dp
        WidgetFamily.DAY_TIMELINE -> 124.dp
        else -> 112.dp
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(boxHeight)
            .clip(RoundedCornerShape(20.dp))
            .background(bgBrush)
            .semantics(mergeDescendants = true) {
                contentDescription = "${family.name}, ${paletteId.name}"
            }
            .padding(12.dp)
    ) {
        when (family) {
            WidgetFamily.EARTH -> {
                val bmp = remember(paletteId, rich.observerLat, rich.observerLon, rich.observerLocationConfirmed) {
                    EarthWidgetBitmapRenderer.render(
                        context = context,
                        instantMillis = now,
                        observerLatDeg = if (rich.observerLocationConfirmed) rich.observerLat else null,
                        observerLonDeg = if (rich.observerLocationConfirmed) rich.observerLon else null,
                        palette = pal,
                        sizePx = 192
                    )
                }
                DisposableEffect(bmp) { onDispose { if (!bmp.isRecycled) bmp.recycle() } }
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.widget_earth_title),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(92.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = when (solar.state) {
                                SolarState.DAWN -> stringResource(R.string.widget_solar_dawn)
                                SolarState.DAY -> stringResource(R.string.widget_solar_day)
                                SolarState.DUSK -> stringResource(R.string.widget_solar_dusk)
                                SolarState.NIGHT -> stringResource(R.string.widget_solar_night)
                                SolarState.POLAR_DAY -> stringResource(R.string.widget_solar_day)
                                SolarState.POLAR_NIGHT -> stringResource(R.string.widget_solar_night)
                                SolarState.UNAVAILABLE -> stringResource(R.string.widget_earth_title)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accentColor
                        )
                        TimeDisplay(
                            text = SolarEventsCalculator.currentMinutesOfDay(
                                now,
                                observerZoneId
                            )?.let { SolarEventsCalculator.formatMinutes(it, rich.use24Hour).substringBefore(' ') } ?: "—",
                            fontSize = 30.sp,
                            color = textColor
                        )
                        if (showSecondary) {
                            Text(
                                text = if (!rich.observerLocationConfirmed && snapshot.homeZoneUsesSystemDefault) {
                                    observerZoneId
                                } else {
                                    rich.locationLabel.ifBlank { snapshot.homeCityName.ifBlank { observerZoneId } }
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = mutedColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            WidgetFamily.DAY_TIMELINE -> {
                val sunriseLabel = stringResource(R.string.widget_marker_sunrise)
                val sunsetLabel = stringResource(R.string.widget_marker_sunset)
                val bedLabel = stringResource(R.string.widget_marker_bed)
                val wakeLabel = stringResource(R.string.widget_marker_wake)
                val needLoc = stringResource(R.string.widget_timeline_need_location)
                val polarDay = stringResource(R.string.widget_solar_polar_day)
                val polarNight = stringResource(R.string.widget_solar_polar_night)

                val bmp = remember(paletteId, solar, rich.scheduledBedMinutes, rich.scheduledWakeMinutes, rich.hasConfirmedSchedule, rich.use24Hour) {
                    DayTimelineWidgetBitmapRenderer.render(
                        input = DayTimelineInput(
                            instantMillis = now,
                            zoneId = observerZoneId,
                            use24Hour = rich.use24Hour,
                            solarEvents = solar,
                            bedMinutesOfDay = if (rich.hasConfirmedSchedule) rich.scheduledBedMinutes else null,
                            wakeMinutesOfDay = if (rich.hasConfirmedSchedule) rich.scheduledWakeMinutes else null,
                            palette = pal,
                            sunriseLabel = sunriseLabel,
                            sunsetLabel = sunsetLabel,
                            bedLabel = bedLabel,
                            wakeLabel = wakeLabel,
                            unavailableLabel = needLoc,
                            polarDayLabel = polarDay,
                            polarNightLabel = polarNight
                        ),
                        widthPx = 560,
                        heightPx = 148
                    )
                }
                DisposableEffect(bmp) { onDispose { if (!bmp.isRecycled) bmp.recycle() } }
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.widget_timeline_title),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        )
                        Text(
                            text = if (rich.observerLocationConfirmed) rich.locationLabel.ifBlank { snapshot.homeCityName } else stringResource(R.string.widget_timeline_location_unconfirmed),
                            style = MaterialTheme.typography.labelSmall,
                            color = accentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stringResource(R.string.widget_timeline_title),
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                }
            }

            else -> {
                val mainValue = when (family) {
                    WidgetFamily.ALARM -> if (snapshot.nextAlarmEnabled && !snapshot.nextAlarmTime.isNullOrBlank()) {
                        snapshot.nextAlarmTime
                    } else stringResource(R.string.widget_no_alarm_short)
                    WidgetFamily.TIMER -> com.example.platform.widgets.WidgetTimeMath.formatDurationSeconds(snapshot.timerRemainingSec)
                    WidgetFamily.STOPWATCH -> "00:00"
                    WidgetFamily.WAKE -> snapshot.wakeRecommendedTime.ifBlank { "—" }
                    else -> SolarEventsCalculator.currentMinutesOfDay(now, snapshot.homeZoneId)
                        ?.let { SolarEventsCalculator.formatMinutes(it, rich.use24Hour).substringBefore(' ') } ?: "—"
                }
                val secondaryText = when (family) {
                    WidgetFamily.ALARM -> snapshot.nextAlarmLabel ?: stringResource(R.string.alarm_empty)
                    WidgetFamily.TIMER -> if (snapshot.timerRunning) stringResource(R.string.widget_state_running) else stringResource(R.string.widget_state_paused)
                    WidgetFamily.STOPWATCH -> stringResource(R.string.sw_laps_title, snapshot.stopwatchLapCount)
                    WidgetFamily.WAKE -> snapshot.wakeWindowLabel.ifBlank { stringResource(R.string.nav_wake) }
                    else -> snapshot.homeCityName.ifBlank { snapshot.homeZoneId }
                }
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = widgetFamilyTitle(family),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = mutedColor
                    )
                    TimeDisplay(
                        text = mainValue,
                        fontSize = 34.sp,
                        color = textColor
                    )
                    if (showSecondary) {
                        Text(
                            text = secondaryText,
                            style = MaterialTheme.typography.labelSmall,
                            color = mutedColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun WidgetConfiguratorSheet(
    family: WidgetFamily,
    style: ClockStyle,
    paletteId: WidgetPaletteId,
    showSecondary: Boolean,
    appWidgetId: Int? = null,
    onChangeStyle: (ClockStyle) -> Unit,
    onChangePalette: (WidgetPaletteId) -> Unit,
    onChangeSecondary: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val store = remember(context) { WidgetStateStore(context) }
    val snapshot = remember(context) { store.loadSnapshot() }
    val rich = remember(context) { store.loadRichContext() }
    val c = DaylightTheme.colors

    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (appWidgetId != null) {
            Text(
                text = stringResource(R.string.widget_instance_id_label, appWidgetId),
                style = MaterialTheme.typography.labelMedium,
                color = c.muted
            )
        }
        WidgetPreview(
            family = family,
            style = style,
            paletteId = paletteId,
            showSecondary = showSecondary,
            snapshot = snapshot,
            rich = rich
        )

        SettingRow(
            title = stringResource(R.string.widget_palette_label),
            stacked = true
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                WidgetPaletteId.entries.forEach { pid ->
                    val pal = WidgetPalettes.resolve(pid)
                    val selected = pid == paletteId
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) c.accent.copy(alpha = 0.16f) else c.surface2,
                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.accent else c.border),
                        modifier = Modifier
                            .weight(1f)
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = { onChangePalette(pid) }
                            )
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("widget_palette_${pid.name.lowercase()}")
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(listOf(Color(pal.bgStart), Color(pal.accent)))
                                    )
                            )
                            Text(
                                text = widgetPaletteLabel(pid),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) c.accent else c.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        if (family == WidgetFamily.WORLD) {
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
                    selected = style,
                    onSelect = onChangeStyle
                )
            }
        }

        SettingRow(
            title = stringResource(R.string.widget_show_secondary),
            showDivider = false
        ) {
            SwitchControl(
                checked = showSecondary,
                onCheckedChange = onChangeSecondary,
                contentDescriptionText = stringResource(R.string.widget_show_secondary)
            )
        }
    }
}

@Composable
private fun widgetFamilyTitle(family: WidgetFamily): String = when (family) {
    WidgetFamily.EARTH -> stringResource(R.string.widget_earth_title)
    WidgetFamily.DAY_TIMELINE -> stringResource(R.string.widget_timeline_title)
    WidgetFamily.WORLD -> stringResource(R.string.nav_world)
    WidgetFamily.ALARM -> stringResource(R.string.nav_alarms)
    WidgetFamily.TIMER -> stringResource(R.string.nav_timers)
    WidgetFamily.STOPWATCH -> stringResource(R.string.nav_stopwatch)
    WidgetFamily.WAKE -> stringResource(R.string.nav_wake)
}

@Composable
private fun widgetPaletteLabel(paletteId: WidgetPaletteId): String = when (paletteId) {
    WidgetPaletteId.MIDNIGHT_PLUM -> stringResource(R.string.widget_palette_plum)
    WidgetPaletteId.CORAL -> stringResource(R.string.widget_palette_coral)
    WidgetPaletteId.OCEAN -> stringResource(R.string.widget_palette_ocean)
    WidgetPaletteId.GRAPHITE -> stringResource(R.string.widget_palette_graphite)
}
