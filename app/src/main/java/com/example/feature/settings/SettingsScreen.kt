package com.example.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import android.app.Activity
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.data.AppReferenceData
import com.example.data.integrations.IntegrationState
import com.example.domain.wake.WAKE_MODEL_VERSION
import com.example.platform.AppLocaleManager
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.BadgeTone
import com.example.design.DaylightPalettes
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.DeliveryStatusCard
import com.example.design.OptionChipGroup
import com.example.design.PillChip
import com.example.design.SectionDivider
import com.example.design.SegmentedControl
import com.example.design.SegmentedOption
import com.example.design.SettingRow
import com.example.design.SheetOptionRow
import com.example.design.StatusBadge
import com.example.design.SwitchControl
import com.example.data.integrations.HaSleepSignalKind
import com.example.domain.AnalogDial
import com.example.domain.AppPreferences
import com.example.domain.ClockFormat
import com.example.domain.ClockStyle
import com.example.domain.PlatformDeliveryStatus
import com.example.domain.PrimaryTab
import com.example.domain.SettingsSection
import com.example.domain.ThemeMode
import com.example.domain.ThemePaletteId
import com.example.domain.WindowWidthClass
import com.example.domain.WorldMode
import com.example.feature.update.UpdateBackgroundChecks
import com.example.feature.update.UpdateCheckResult
import com.example.feature.update.UpdateDistributionChannel
import com.example.feature.update.UpdateNotifier
import com.example.feature.update.UpdateRepository
import com.example.feature.update.UpdateInstallationStateStore
import com.example.feature.update.UpdateUiEvent
import com.example.feature.update.UpdateUiState
import com.example.feature.update.UpdateUiStateMachine
import com.example.ui.shell.primaryTabLabel
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SettingsSectionMeta(
    val section: SettingsSection,
    val labelRes: Int
)

private val SETTINGS_SECTIONS = listOf(
    SettingsSectionMeta(SettingsSection.APPEARANCE, R.string.settings_appearance),
    SettingsSectionMeta(SettingsSection.CLOCK, R.string.settings_clock),
    SettingsSectionMeta(SettingsSection.NAVIGATION, R.string.settings_navigation),
    SettingsSectionMeta(SettingsSection.ALARMS, R.string.settings_alarms),
    SettingsSectionMeta(SettingsSection.TIMERS_SW, R.string.settings_timers_sw),
    SettingsSectionMeta(SettingsSection.CONNECTIVITY, R.string.settings_connectivity),
    SettingsSectionMeta(SettingsSection.WIDGETS, R.string.settings_widgets),
    SettingsSectionMeta(SettingsSection.PRIVACY, R.string.settings_privacy),
    SettingsSectionMeta(SettingsSection.ABOUT, R.string.settings_about)
)

@Composable
fun SettingsScreen(
    windowClass: WindowWidthClass,
    selectedSection: SettingsSection,
    preferences: AppPreferences,
    deliveryStatus: PlatformDeliveryStatus,
    integrations: com.example.data.integrations.IntegrationsUiState = com.example.data.integrations.IntegrationsUiState(),
    onRequestNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onRefreshCalendar: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRefreshLocation: () -> Unit,
    onSetManualLocation: (Double, Double) -> Unit,
    onRefreshWeather: () -> Unit,
    onSaveHomeAssistantToken: (String) -> Boolean,
    onClearHomeAssistantToken: () -> Boolean,
    onTestHomeAssistant: () -> Unit,
    onOpenHaSleepSignalPicker: (HaSleepSignalKind) -> Unit,
    onSelectSection: (SettingsSection) -> Unit,
    onUpdatePreferences: ((AppPreferences) -> AppPreferences) -> Unit,
    onToggleTabVisibility: (PrimaryTab) -> Unit,
    onExportData: () -> Unit,
    onClearHistory: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    val useSplit = windowClass >= WindowWidthClass.MEDIUM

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
                    selectedSection = selectedSection,
                    horizontal = false,
                    onSelectSection = onSelectSection,
                    modifier = Modifier.width(232.dp)
                )
                SettingsDetail(
                    section = selectedSection,
                    preferences = preferences,
                    deliveryStatus = deliveryStatus,
                    integrations = integrations,
                    onRequestNotifications = onRequestNotifications,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                    onRequestCalendarPermission = onRequestCalendarPermission,
                    onRefreshCalendar = onRefreshCalendar,
                    onRequestLocationPermission = onRequestLocationPermission,
                    onRefreshLocation = onRefreshLocation,
                    onSetManualLocation = onSetManualLocation,
                    onRefreshWeather = onRefreshWeather,
                    onSaveHomeAssistantToken = onSaveHomeAssistantToken,
                    onClearHomeAssistantToken = onClearHomeAssistantToken,
                    onTestHomeAssistant = onTestHomeAssistant,
                    onOpenHaSleepSignalPicker = onOpenHaSleepSignalPicker,
                    onUpdatePreferences = onUpdatePreferences,
                    onToggleTabVisibility = onToggleTabVisibility,
                    onExportData = onExportData,
                    onClearHistory = onClearHistory,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsSectionList(
                    selectedSection = selectedSection,
                    horizontal = true,
                    onSelectSection = onSelectSection
                )
                SettingsDetail(
                    section = selectedSection,
                    preferences = preferences,
                    deliveryStatus = deliveryStatus,
                    integrations = integrations,
                    onRequestNotifications = onRequestNotifications,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                    onRequestCalendarPermission = onRequestCalendarPermission,
                    onRefreshCalendar = onRefreshCalendar,
                    onRequestLocationPermission = onRequestLocationPermission,
                    onRefreshLocation = onRefreshLocation,
                    onSetManualLocation = onSetManualLocation,
                    onRefreshWeather = onRefreshWeather,
                    onSaveHomeAssistantToken = onSaveHomeAssistantToken,
                    onClearHomeAssistantToken = onClearHomeAssistantToken,
                    onTestHomeAssistant = onTestHomeAssistant,
                    onOpenHaSleepSignalPicker = onOpenHaSleepSignalPicker,
                    onUpdatePreferences = onUpdatePreferences,
                    onToggleTabVisibility = onToggleTabVisibility,
                    onExportData = onExportData,
                    onClearHistory = onClearHistory
                )
            }
        }
    }
}

@Composable
fun SettingsSectionList(
    selectedSection: SettingsSection,
    horizontal: Boolean,
    onSelectSection: (SettingsSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    if (horizontal) {
        SegmentedControl(
            items = SETTINGS_SECTIONS.map { meta ->
                SegmentedOption(
                    value = meta.section,
                    label = stringResource(meta.labelRes)
                )
            },
            selected = selectedSection,
            onSelect = onSelectSection,
            scrollable = true,
            testTagPrefix = "settings_sec",
            modifier = modifier.fillMaxWidth()
        )
    } else {
        Surface(
            shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
            color = c.surface,
            border = BorderStroke(1.dp, c.border),
            modifier = modifier
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SETTINGS_SECTIONS.forEach { meta ->
                    val isSelected = meta.section == selectedSection
                    val label = stringResource(meta.labelRes)
                    val fg = if (isSelected) c.accent else c.muted
                    val activeBg = c.accent.copy(alpha = if (c.isDark) 0.22f else 0.16f)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) activeBg else Color.Transparent)
                            .clickable(role = Role.Tab) { onSelectSection(meta.section) }
                            .semantics { selected = isSelected }
                            .testTag("settings_sec_${meta.section.name.lowercase()}")
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                            color = fg,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsDetail(
    section: SettingsSection,
    preferences: AppPreferences,
    deliveryStatus: PlatformDeliveryStatus,
    integrations: com.example.data.integrations.IntegrationsUiState = com.example.data.integrations.IntegrationsUiState(),
    onRequestNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onRequestCalendarPermission: () -> Unit,
    onRefreshCalendar: () -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRefreshLocation: () -> Unit,
    onSetManualLocation: (Double, Double) -> Unit,
    onRefreshWeather: () -> Unit,
    onSaveHomeAssistantToken: (String) -> Boolean,
    onClearHomeAssistantToken: () -> Boolean,
    onTestHomeAssistant: () -> Unit,
    onOpenHaSleepSignalPicker: (HaSleepSignalKind) -> Unit,
    onUpdatePreferences: ((AppPreferences) -> AppPreferences) -> Unit,
    onToggleTabVisibility: (PrimaryTab) -> Unit,
    onExportData: () -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showClearHistoryConfirmation by remember { mutableStateOf(false) }
    var githubReleaseState by remember {
        mutableStateOf<GitHubReleaseUiState>(GitHubReleaseUiState.NotChecked)
    }
    val githubReleaseScope = rememberCoroutineScope()
    val context = LocalContext.current
    val updateRepository = remember(context) { UpdateRepository(context.applicationContext) }
    var updateState by remember { mutableStateOf<UpdateUiState>(UpdateUiState.NotChecked) }
    var updateNotificationsEnabled by remember { mutableStateOf(UpdateNotifier.notificationsEnabled(context)) }
    val updateChannel = remember(context) { updateRepository.distributionChannel() }
    LaunchedEffect(section, updateChannel) {
        if (section == SettingsSection.ABOUT && updateChannel == UpdateDistributionChannel.GITHUB_SIDELOAD) {
            runCatching { UpdateBackgroundChecks.ensureScheduled(context.applicationContext) }
            UpdateInstallationStateStore.consumeInstalled(context.applicationContext)?.let { installed ->
                updateState = UpdateUiStateMachine.transition(
                    updateState,
                    UpdateUiEvent.InstallationConfirmed(installed.versionCode, installed.tag)
                )
            }
        }
    }
    val launchUpdateInstaller: (java.io.File) -> Unit = { file ->
        updateState = UpdateUiStateMachine.transition(updateState, UpdateUiEvent.InstallStarted)
        githubReleaseScope.launch {
            val release = (updateState as? UpdateUiState.VerifyingInstall)?.release
            val verifiedApk = release?.let { expectedRelease ->
                withContext(Dispatchers.IO) { updateRepository.verifyForInstall(file, expectedRelease) }
            }
            if (verifiedApk == null) {
                updateState = UpdateUiStateMachine.transition(
                    updateState,
                    UpdateUiEvent.Failed("APK package, signature or signer verification failed")
                )
            } else {
                val pendingRecorded = UpdateInstallationStateStore.recordPending(
                    context.applicationContext,
                    verifiedApk.release.tag,
                    verifiedApk.release.versionCode
                )
                runCatching {
                    check(pendingRecorded) { "Installation state could not be saved" }
                    updateRepository.launchInstaller(verifiedApk)
                }
                    .onSuccess { launched ->
                        if (!launched) {
                            UpdateInstallationStateStore.clearPending(
                                context.applicationContext,
                                verifiedApk.release.tag,
                                verifiedApk.release.versionCode
                            )
                        }
                        updateState = UpdateUiStateMachine.transition(
                            updateState,
                            if (launched) UpdateUiEvent.InstallerLaunched else UpdateUiEvent.InstallerPermissionRequired
                        )
                    }
                    .onFailure {
                        UpdateInstallationStateStore.clearPending(
                            context.applicationContext,
                            verifiedApk.release.tag,
                            verifiedApk.release.versionCode
                        )
                        updateState = UpdateUiStateMachine.transition(
                            updateState,
                            UpdateUiEvent.Failed(it.message ?: "Installer could not be opened")
                        )
                    }
            }
        }
    }
    val c = DaylightTheme.colors
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            when (section) {
                SettingsSection.APPEARANCE -> {
                    val dynamicColorActive = preferences.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                    AnimatedVisibility(visible = !dynamicColorActive) {
                        Column {
                            ThemePalettePicker(
                                selectedPalette = preferences.paletteId,
                                onSelect = { id -> onUpdatePreferences { it.copy(paletteId = id) } }
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_theme_mode),
                        stacked = true
                    ) {
                        OptionChipGroup(
                            options = listOf(
                                ThemeMode.DARK to stringResource(R.string.theme_mode_dark),
                                ThemeMode.LIGHT to stringResource(R.string.theme_mode_light),
                                ThemeMode.SYSTEM to stringResource(R.string.theme_mode_system),
                                ThemeMode.SCHEDULED to stringResource(R.string.theme_mode_scheduled)
                            ),
                            selected = preferences.themeMode,
                            onSelect = { mode -> onUpdatePreferences { it.copy(themeMode = mode) } },
                            testTagPrefix = "theme_mode"
                        )
                    }
                    LanguageSelectorRow()
                    ShapeControl(
                        label = stringResource(R.string.setting_radius, preferences.screenCornerRadiusDp),
                        value = preferences.screenCornerRadiusDp.toFloat(),
                        valueRange = 0f..48f,
                        onValueChange = { v -> onUpdatePreferences { it.copy(screenCornerRadiusDp = v.roundToInt()) } },
                        testTag = "settings_radius_slider"
                    )
                    ShapeControl(
                        label = stringResource(R.string.setting_card_scale, preferences.cardScale),
                        value = preferences.cardScale,
                        valueRange = 0.85f..1.15f,
                        onValueChange = { v -> onUpdatePreferences { it.copy(cardScale = v) } },
                        testTag = "settings_card_scale_slider"
                    )
                    ShapeControl(
                        label = stringResource(R.string.setting_time_scale, preferences.timeScale),
                        value = preferences.timeScale,
                        valueRange = 0.85f..1.15f,
                        onValueChange = { v -> onUpdatePreferences { it.copy(timeScale = v) } },
                        testTag = "settings_time_scale_slider"
                    )
                    ShapeControl(
                        label = stringResource(R.string.setting_surface_opacity, preferences.surfaceOpacityPercent),
                        value = preferences.surfaceOpacityPercent.toFloat(),
                        valueRange = 75f..100f,
                        onValueChange = { v -> onUpdatePreferences { it.copy(surfaceOpacityPercent = v.roundToInt()) } },
                        testTag = "settings_opacity_slider"
                    )
                    SettingRow(title = stringResource(R.string.setting_dynamic_color)) {
                        SwitchControl(
                            checked = preferences.dynamicColor,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(dynamicColor = on) } },
                            contentDescriptionText = stringResource(R.string.setting_dynamic_color)
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_reduce_motion)) {
                        SwitchControl(
                            checked = preferences.reduceMotion,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(reduceMotion = on) } },
                            contentDescriptionText = stringResource(R.string.setting_reduce_motion)
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_haptics),
                        showDivider = false
                    ) {
                        SwitchControl(
                            checked = preferences.hapticsEnabled,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(hapticsEnabled = on) } },
                            contentDescriptionText = stringResource(R.string.setting_haptics)
                        )
                    }
                }

                SettingsSection.CLOCK -> {
                    SettingRow(title = stringResource(R.string.setting_clock_format)) {
                        OptionChipGroup(
                            options = listOf(
                                ClockFormat.H12 to stringResource(R.string.format_12h),
                                ClockFormat.H24 to stringResource(R.string.format_24h)
                            ),
                            selected = preferences.clockFormat,
                            onSelect = { f -> onUpdatePreferences { it.copy(clockFormat = f) } },
                            testTagPrefix = "clock_fmt"
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_global_clock_style),
                        stacked = true
                    ) {
                        OptionChipGroup(
                            options = listOf(
                                ClockStyle.DIGITAL to stringResource(R.string.style_digital),
                                ClockStyle.ANALOG to stringResource(R.string.style_analog),
                                ClockStyle.HYBRID to stringResource(R.string.style_hybrid)
                            ),
                            selected = preferences.globalClockStyle,
                            onSelect = { s -> onUpdatePreferences { it.copy(globalClockStyle = s) } },
                            testTagPrefix = "global_style"
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_analog_dial)) {
                        OptionChipGroup(
                            options = listOf(
                                AnalogDial.CLASSIC to stringResource(R.string.dial_classic),
                                AnalogDial.MINIMAL to stringResource(R.string.dial_minimal)
                            ),
                            selected = preferences.analogDial,
                            onSelect = { d -> onUpdatePreferences { it.copy(analogDial = d) } }
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_show_seconds)) {
                        SwitchControl(
                            checked = preferences.showSeconds,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(showSeconds = on) } },
                            contentDescriptionText = stringResource(R.string.setting_show_seconds)
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_show_date)) {
                        SwitchControl(
                            checked = preferences.showDate,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(showDate = on) } },
                            contentDescriptionText = stringResource(R.string.setting_show_date)
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_smooth_seconds)) {
                        SwitchControl(
                            checked = preferences.smoothSecondHand,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(smoothSecondHand = on) } },
                            contentDescriptionText = stringResource(R.string.setting_smooth_seconds)
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_first_weekday),
                        showDivider = false
                    ) {
                        OptionChipGroup(
                            options = listOf(
                                true to stringResource(R.string.weekday_mon),
                                false to stringResource(R.string.weekday_sun)
                            ),
                            selected = preferences.firstWeekdayMonday,
                            onSelect = { mon -> onUpdatePreferences { it.copy(firstWeekdayMonday = mon) } }
                        )
                    }
                }

                SettingsSection.NAVIGATION -> {
                    SettingRow(
                        title = stringResource(R.string.setting_nav_labels),
                        subtitle = stringResource(R.string.setting_nav_labels_subtitle)
                    ) {
                        SwitchControl(
                            checked = preferences.showNavLabels,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(showNavLabels = on) } },
                            contentDescriptionText = stringResource(R.string.setting_nav_labels),
                            testTag = "settings_switch_nav_labels"
                        )
                    }

                    SettingRow(
                        title = stringResource(R.string.setting_home_screen),
                        subtitle = stringResource(R.string.setting_home_screen_subtitle),
                        stacked = true
                    ) {
                        OptionChipGroup(
                            options = listOf(
                                PrimaryTab.WORLD to stringResource(R.string.nav_world),
                                PrimaryTab.ALARMS to stringResource(R.string.nav_alarms),
                                PrimaryTab.TIMERS to stringResource(R.string.nav_timers),
                                PrimaryTab.STOPWATCH to stringResource(R.string.nav_stopwatch)
                            ),
                            selected = preferences.homeScreenTab,
                            onSelect = { tab ->
                                onUpdatePreferences { it.copy(homeScreenTab = tab) }
                            },
                            testTagPrefix = "settings_home_tab"
                        )
                    }

                    AnimatedVisibility(visible = preferences.homeScreenTab == PrimaryTab.WORLD) {
                        SettingRow(
                            title = stringResource(R.string.setting_world_default_mode),
                            subtitle = stringResource(R.string.setting_world_default_mode_subtitle),
                            stacked = true
                        ) {
                            SegmentedControl(
                                options = listOf(
                                    WorldMode.COMBINED to stringResource(R.string.world_mode_combined_short),
                                    WorldMode.GLOBE to stringResource(R.string.world_mode_globe_short),
                                    WorldMode.LIST to stringResource(R.string.world_mode_list_short)
                                ),
                                selected = preferences.worldClockDefaultMode,
                                onSelect = { mode ->
                                    onUpdatePreferences { it.copy(worldClockDefaultMode = mode) }
                                },
                                testTagPrefix = "settings_world_default_mode"
                            )
                        }
                    }

                    SettingRow(
                        title = stringResource(R.string.setting_nav_visible_sections),
                        subtitle = stringResource(R.string.setting_nav_note),
                        stacked = true,
                        showDivider = false
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            PrimaryTab.entries.forEach { tab ->
                                PillChip(
                                    label = primaryTabLabel(tab, short = false),
                                    selected = tab in preferences.visibleTabs,
                                    onClick = { onToggleTabVisibility(tab) }
                                )
                            }
                        }
                    }
                }

                SettingsSection.ALARMS -> {
                    DeliveryStatusCard(
                        status = deliveryStatus,
                        onRequestNotifications = onRequestNotifications,
                        onOpenNotificationSettings = onOpenNotificationSettings,
                        onOpenExactAlarmSettings = onOpenExactAlarmSettings
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingRow(title = stringResource(R.string.setting_alarm_default_sound)) {
                        StatusBadge(text = stringResource(R.string.alarm_sound_system_default), tone = BadgeTone.ACCENT)
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_alarm_default_snooze),
                        stacked = true
                    ) {
                        SegmentedControl(
                            options = AppReferenceData.snoozeOptions.map { it to "$it" },
                            selected = preferences.defaultSnoozeMinutes,
                            onSelect = { m -> onUpdatePreferences { it.copy(defaultSnoozeMinutes = m) } }
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_alarm_default_autostop),
                        stacked = true
                    ) {
                        SegmentedControl(
                            options = AppReferenceData.autoStopOptions.map { it to "$it" },
                            selected = preferences.defaultAutoStopMinutes,
                            onSelect = { m -> onUpdatePreferences { it.copy(defaultAutoStopMinutes = m) } }
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_alarm_show_label)) {
                        SwitchControl(
                            checked = preferences.showAlarmLabel,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(showAlarmLabel = on) } },
                            contentDescriptionText = stringResource(R.string.setting_alarm_show_label),
                            testTag = "settings_alarm_show_label"
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_alarm_show_days)) {
                        SwitchControl(
                            checked = preferences.showAlarmRepeatDays,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(showAlarmRepeatDays = on) } },
                            contentDescriptionText = stringResource(R.string.setting_alarm_show_days),
                            testTag = "settings_alarm_show_days"
                        )
                    }
                    SettingRow(title = stringResource(R.string.setting_alarm_fade)) {
                        SwitchControl(
                            checked = preferences.defaultAlarmFade,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(defaultAlarmFade = on) } },
                            contentDescriptionText = stringResource(R.string.setting_alarm_fade)
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_alarm_vibration),
                        showDivider = false
                    ) {
                        SwitchControl(
                            checked = preferences.defaultAlarmVibration,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(defaultAlarmVibration = on) } },
                            contentDescriptionText = stringResource(R.string.setting_alarm_vibration)
                        )
                    }
                }

                SettingsSection.TIMERS_SW -> {
                    SettingRow(title = stringResource(R.string.setting_timer_keep_screen)) {
                        SwitchControl(
                            checked = preferences.timerKeepScreenOn,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(timerKeepScreenOn = on) } },
                            contentDescriptionText = stringResource(R.string.setting_timer_keep_screen)
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_timer_sound),
                        showDivider = false
                    ) {
                        StatusBadge(text = stringResource(R.string.alarm_sound_system_default), tone = BadgeTone.NEUTRAL)
                    }
                }

                SettingsSection.CONNECTIVITY -> {
                    val tokenMask = "••••••••••••"
                    val hasStoredToken = integrations.homeAssistant.hasStoredToken
                    val haTokenInput = androidx.compose.runtime.remember(hasStoredToken) {
                        androidx.compose.runtime.mutableStateOf(if (hasStoredToken) tokenMask else "")
                    }
                    val tokenEdited = androidx.compose.runtime.remember(hasStoredToken) {
                        androidx.compose.runtime.mutableStateOf(false)
                    }
                    val manualLatInput = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
                    val manualLonInput = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }

                    // Weather (Open-Meteo HTTPS)
                    val weatherStatus = integrationStatusLabel(integrations.weather.state, integrations.weather.errorDetail)
                    val weatherSubtitle = integrations.weather.temperatureC?.let { temp ->
                        "$weatherStatus · " + String.format(java.util.Locale.ROOT, "%.1f°C", temp)
                    } ?: weatherStatus
                    SettingRow(
                        title = stringResource(R.string.setting_source_weather),
                        subtitle = weatherSubtitle,
                        showDivider = !preferences.weatherSourceEnabled
                    ) {
                        SwitchControl(
                            checked = preferences.weatherSourceEnabled,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(weatherSourceEnabled = on) } },
                            contentDescriptionText = stringResource(R.string.setting_source_weather)
                        )
                    }
                    if (preferences.weatherSourceEnabled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.integration_weather_solar_attribution),
                                style = MaterialTheme.typography.bodySmall,
                                color = DaylightTheme.colors.muted
                            )
                            val weather = integrations.weather
                            if (weather.radiationSamples.isNotEmpty()) {
                                Text(
                                    text = stringResource(
                                        R.string.integration_weather_solar_coverage,
                                        weather.diffuseCoverageCount,
                                        weather.radiationSamples.size
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DaylightTheme.colors.muted
                                )
                            }
                            val requestedLat = weather.requestedLatitude
                            val requestedLon = weather.requestedLongitude
                            if (requestedLat != null && requestedLon != null) {
                                Text(
                                    text = stringResource(
                                        R.string.integration_weather_requested_point,
                                        requestedLat,
                                        requestedLon
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DaylightTheme.colors.muted
                                )
                            }
                            val gridLat = weather.radiationGridLatitude
                            val gridLon = weather.radiationGridLongitude
                            if (gridLat != null && gridLon != null) {
                                Text(
                                    text = stringResource(
                                        R.string.integration_weather_model_grid,
                                        gridLat,
                                        gridLon
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DaylightTheme.colors.muted
                                )
                            }
                            ActionButton(
                                text = stringResource(R.string.integration_sync_now),
                                variant = ActionVariant.SECONDARY,
                                onClick = onRefreshWeather,
                                enabled = weather.state != IntegrationState.CONNECTING,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "integration_weather_sync"
                            )
                        }
                        SectionDivider()
                    }

                    // Location (Android LocationManager + manual fallback)
                    val locationStatus = integrationStatusLabel(integrations.location.state, integrations.location.errorDetail)
                    val locLat = integrations.location.latitude
                    val locLon = integrations.location.longitude
                    val locationSubtitle = if (locLat != null && locLon != null) {
                        "$locationStatus · " + String.format(java.util.Locale.ROOT, "%.3f, %.3f", locLat, locLon)
                    } else {
                        locationStatus
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_location_auto),
                        subtitle = locationSubtitle,
                        showDivider = !preferences.locationOptIn
                    ) {
                        SwitchControl(
                            checked = preferences.locationOptIn,
                            onCheckedChange = { on ->
                                onUpdatePreferences { it.copy(locationOptIn = on) }
                                if (on) onRequestLocationPermission()
                            },
                            contentDescriptionText = stringResource(R.string.setting_location_auto)
                        )
                    }
                    if (preferences.locationOptIn) {
                        val manualLat = manualLatInput.value.replace(',', '.').toDoubleOrNull()
                        val manualLon = manualLonInput.value.replace(',', '.').toDoubleOrNull()
                        val hasManualCoordinateInput = manualLatInput.value.isNotBlank() || manualLonInput.value.isNotBlank()
                        val manualCoordinatesValid = manualLat != null && manualLon != null &&
                            com.example.data.integrations.LocationIntegrationRepository.isValidCoordinates(manualLat, manualLon)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                DaylightTextField(
                                    value = manualLatInput.value,
                                    onValueChange = { manualLatInput.value = it },
                                    label = stringResource(R.string.integration_lat_label),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f)
                                )
                                DaylightTextField(
                                    value = manualLonInput.value,
                                    onValueChange = { manualLonInput.value = it },
                                    label = stringResource(R.string.integration_lon_label),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ActionButton(
                                    text = stringResource(R.string.integration_grant_permission),
                                    variant = ActionVariant.GHOST,
                                    onClick = onRequestLocationPermission,
                                    modifier = Modifier.weight(1f)
                                )
                                ActionButton(
                                    text = stringResource(
                                        if (hasManualCoordinateInput) R.string.integration_apply_coords
                                        else R.string.integration_refresh_location
                                    ),
                                    variant = ActionVariant.SECONDARY,
                                    onClick = {
                                        if (hasManualCoordinateInput && manualCoordinatesValid) {
                                            onSetManualLocation(manualLat, manualLon)
                                        } else if (!hasManualCoordinateInput) {
                                            onRefreshLocation()
                                        }
                                    },
                                    enabled = (!hasManualCoordinateInput || manualCoordinatesValid) &&
                                        integrations.location.state != IntegrationState.CONNECTING,
                                    modifier = Modifier.weight(1f),
                                    testTag = "integration_location_refresh"
                                )
                            }
                            if (hasManualCoordinateInput && !manualCoordinatesValid) {
                                Text(
                                    text = stringResource(R.string.location_coordinates_invalid),
                                    color = DaylightTheme.colors.danger,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        SectionDivider()
                    }

                    // Calendar (Android CalendarContract)
                    val calendarStatus = integrationStatusLabel(integrations.calendar.state, integrations.calendar.errorDetail)
                    val calendarSubtitle = if (preferences.calendarOptIn &&
                        (integrations.calendar.calendars.isNotEmpty() || integrations.calendar.upcomingEvents.isNotEmpty())
                    ) {
                        "$calendarStatus · " + stringResource(
                            R.string.integration_calendar_count,
                            integrations.calendar.calendars.size,
                            integrations.calendar.upcomingEvents.size
                        )
                    } else {
                        calendarStatus
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_calendar_opt_in),
                        subtitle = calendarSubtitle,
                        showDivider = !preferences.calendarOptIn
                    ) {
                        SwitchControl(
                            checked = preferences.calendarOptIn,
                            onCheckedChange = { on ->
                                onUpdatePreferences { it.copy(calendarOptIn = on) }
                                if (on) onRequestCalendarPermission()
                            },
                            contentDescriptionText = stringResource(R.string.setting_calendar_opt_in)
                        )
                    }
                    if (preferences.calendarOptIn) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ActionButton(
                                text = stringResource(R.string.integration_sync_now),
                                variant = ActionVariant.SECONDARY,
                                onClick = onRefreshCalendar,
                                enabled = integrations.calendar.state != IntegrationState.CONNECTING,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "integration_calendar_sync"
                            )
                        }
                        SectionDivider()
                    }

                    // Home Assistant (Keystore-encrypted token)
                    val haStatus = integrationStatusLabel(
                        integrations.homeAssistant.state,
                        integrations.homeAssistant.errorDetail
                    )
                    val haSubtitle = integrations.homeAssistant.entityCount?.let { count ->
                        "$haStatus · " + stringResource(R.string.ha_entities_count, count)
                    } ?: haStatus
                    SettingRow(
                        title = stringResource(R.string.setting_ha_opt_in),
                        subtitle = haSubtitle,
                        showDivider = !preferences.homeAssistantOptIn
                    ) {
                        SwitchControl(
                            checked = preferences.homeAssistantOptIn,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(homeAssistantOptIn = on) } },
                            contentDescriptionText = stringResource(R.string.setting_ha_opt_in),
                            testTag = "settings_ha_toggle"
                        )
                    }
                    if (preferences.homeAssistantOptIn) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            DaylightTextField(
                                value = preferences.homeAssistantUrl,
                                onValueChange = { url -> onUpdatePreferences { it.copy(homeAssistantUrl = url) } },
                                label = stringResource(R.string.setting_ha_url),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                            )
                            if (preferences.homeAssistantUrl.trim().startsWith("http://", ignoreCase = true)) {
                                Text(
                                    text = stringResource(R.string.ha_http_warning),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = DaylightTheme.colors.warning,
                                    modifier = Modifier.testTag("ha_http_warning")
                                )
                            }
                            DaylightTextField(
                                value = haTokenInput.value,
                                onValueChange = { next ->
                                    if (!tokenEdited.value && hasStoredToken && next.startsWith(tokenMask)) {
                                        haTokenInput.value = next.removePrefix(tokenMask)
                                    } else {
                                        haTokenInput.value = next
                                    }
                                    tokenEdited.value = true
                                },
                                label = stringResource(R.string.ha_token_label),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.testTag("ha_token_input")
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ActionButton(
                                    text = stringResource(R.string.action_save),
                                    variant = ActionVariant.PRIMARY,
                                    onClick = {
                                        if (tokenEdited.value) {
                                            val candidate = haTokenInput.value.trim()
                                            if (candidate.isEmpty()) {
                                                val cleared = onClearHomeAssistantToken()
                                                if (cleared) {
                                                    haTokenInput.value = ""
                                                    tokenEdited.value = false
                                                }
                                            } else {
                                                val saved = onSaveHomeAssistantToken(candidate)
                                                if (saved) {
                                                    haTokenInput.value = tokenMask
                                                    tokenEdited.value = false
                                                }
                                            }
                                        }
                                    },
                                    enabled = tokenEdited.value,
                                    modifier = Modifier.weight(1f),
                                    testTag = "ha_save_token_button"
                                )
                                ActionButton(
                                    text = stringResource(R.string.integration_test_connection),
                                    variant = ActionVariant.SECONDARY,
                                    onClick = onTestHomeAssistant,
                                    enabled = integrations.homeAssistant.state != IntegrationState.CONNECTING,
                                    modifier = Modifier.weight(1f),
                                    testTag = "ha_test_button"
                                )
                            }
                            if (hasStoredToken) {
                                ActionButton(
                                    text = stringResource(R.string.action_delete),
                                    variant = ActionVariant.GHOST,
                                    onClick = {
                                        val cleared = onClearHomeAssistantToken()
                                        if (cleared) {
                                            haTokenInput.value = ""
                                            tokenEdited.value = false
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "ha_delete_token_button"
                                )
                            }

                            val haStatusObj = integrations.homeAssistant
                            val signalItems = listOf(
                                HaSleepSignalKind.CONFIDENCE to R.string.ha_signal_confidence,
                                HaSleepSignalKind.DURATION to R.string.ha_signal_duration,
                                HaSleepSignalKind.SEGMENT to R.string.ha_signal_segment,
                                HaSleepSignalKind.SLEEP_STATE_OCCUPANCY to R.string.ha_signal_state,
                                HaSleepSignalKind.STAGE to R.string.ha_signal_stage,
                                HaSleepSignalKind.ONSET to R.string.ha_signal_onset,
                                HaSleepSignalKind.WAKE_TIME to R.string.ha_signal_wake,
                                HaSleepSignalKind.HEART_RATE to R.string.ha_signal_heart_rate,
                                HaSleepSignalKind.SPO2 to R.string.ha_signal_spo2,
                                HaSleepSignalKind.RESPIRATORY_RATE to R.string.ha_signal_respiratory_rate
                            )
                            Text(
                                text = stringResource(R.string.ha_sleep_signals_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = DaylightTheme.colors.text,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            signalItems.forEach { (kind, titleRes) ->
                                val selectedIds = haStatusObj.bindings.getAll(kind)
                                val summaries = selectedIds.map { id ->
                                    haStatusObj.entities.firstOrNull { it.entityId == id }
                                        ?.let { "${it.friendlyName} · ${it.formattedState}" } ?: id
                                }
                                SheetOptionRow(
                                    title = stringResource(titleRes),
                                    subtitle = summaries.takeIf { it.isNotEmpty() }?.joinToString("\n")
                                        ?: stringResource(R.string.ha_not_selected),
                                    selected = selectedIds.isNotEmpty(),
                                    onClick = { onOpenHaSleepSignalPicker(kind) },
                                    testTag = "ha_sleep_signal_${kind.name.lowercase()}"
                                )
                            }
                        }
                        SectionDivider()
                    }

                    SettingRow(
                        title = stringResource(R.string.setting_offline_mode),
                        subtitle = stringResource(R.string.setting_connectivity_note)
                    ) {
                        SwitchControl(
                            checked = preferences.appOfflineMode,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(appOfflineMode = on) } },
                            contentDescriptionText = stringResource(R.string.setting_offline_mode)
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_data_saver),
                        showDivider = false
                    ) {
                        SwitchControl(
                            checked = preferences.dataSaver,
                            onCheckedChange = { on -> onUpdatePreferences { it.copy(dataSaver = on) } },
                            contentDescriptionText = stringResource(R.string.setting_data_saver)
                        )
                    }
                }

                SettingsSection.PRIVACY -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ActionButton(
                            text = stringResource(R.string.setting_privacy_export),
                            variant = ActionVariant.SECONDARY,
                            onClick = onExportData,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    ActionButton(
                        text = stringResource(R.string.setting_privacy_delete),
                        variant = ActionVariant.DANGER,
                            onClick = { showClearHistoryConfirmation = true },
                        testTag = "privacy_clear_history_button"
                    )
                }

                SettingsSection.ABOUT -> {
                    SettingRow(
                        title = stringResource(R.string.setting_about_app),
                        subtitle = stringResource(R.string.setting_about_phase)
                    ) {
                        StatusBadge(
                            text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            tone = BadgeTone.ACCENT
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = stringResource(R.string.update_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(
                            R.string.update_installed_version,
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (updateChannel == UpdateDistributionChannel.GOOGLE_PLAY) {
                        Text(
                            text = stringResource(R.string.update_play_channel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        ActionButton(
                            text = stringResource(R.string.update_open_play),
                            variant = ActionVariant.SECONDARY,
                            onClick = { updateRepository.openPlayStore() },
                            testTag = "updates_open_play"
                        )
                    } else {
                        when (val state = updateState) {
                            UpdateUiState.NotChecked -> Unit
                            UpdateUiState.Checking -> StatusBadge(
                                text = stringResource(R.string.update_checking), tone = BadgeTone.ACCENT
                            )
                            UpdateUiState.UpToDate -> StatusBadge(
                                text = stringResource(R.string.update_up_to_date), tone = BadgeTone.TEAL
                            )
                            is UpdateUiState.Failed -> Text(
                                text = stringResource(R.string.update_failed, state.reason),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            is UpdateUiState.Available -> {
                                StatusBadge(text = stringResource(R.string.update_available), tone = BadgeTone.ACCENT)
                                Text(
                                    text = stringResource(
                                        R.string.update_available_version,
                                        state.release.versionName,
                                        state.release.versionCode
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = stringResource(R.string.update_published, state.release.publishedAt),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(stringResource(R.string.update_release_notes), style = MaterialTheme.typography.labelLarge)
                                Text(
                                    text = state.release.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 10,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                )
                                ActionButton(
                                    text = stringResource(R.string.update_open_release),
                                    variant = ActionVariant.SECONDARY,
                                    onClick = {
                                        context.startActivity(
                                            android.content.Intent(
                                                android.content.Intent.ACTION_VIEW,
                                                android.net.Uri.parse(state.release.releaseUrl)
                                            )
                                        )
                                    },
                                    testTag = "updates_open_release"
                                )
                                ActionButton(
                                    text = stringResource(R.string.update_download),
                                    variant = ActionVariant.SECONDARY,
                                    onClick = {
                                        updateState = UpdateUiStateMachine.transition(updateState, UpdateUiEvent.DownloadStarted)
                                        githubReleaseScope.launch {
                                            val downloaded = try {
                                                Result.success(withContext(Dispatchers.IO) { updateRepository.download(state.release) })
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                                throw cancelled
                                            } catch (failure: Exception) {
                                                Result.failure(failure)
                                            }
                                            updateState = downloaded.fold(
                                                onSuccess = { UpdateUiStateMachine.transition(updateState, UpdateUiEvent.DownloadCompleted(it)) },
                                                onFailure = { UpdateUiStateMachine.transition(updateState, UpdateUiEvent.Failed(it.message ?: "Download failed")) }
                                            )
                                        }
                                    },
                                    testTag = "updates_download_apk"
                                )
                            }
                            is UpdateUiState.Downloading -> StatusBadge(
                                text = stringResource(R.string.update_downloading), tone = BadgeTone.ACCENT
                            )
                            is UpdateUiState.Downloaded -> {
                                StatusBadge(text = stringResource(R.string.update_downloaded), tone = BadgeTone.TEAL)
                                ActionButton(
                                    text = stringResource(R.string.update_install),
                                    onClick = { launchUpdateInstaller(state.file) },
                                    testTag = "updates_install_apk"
                                )
                            }
                            is UpdateUiState.VerifyingInstall -> StatusBadge(
                                text = stringResource(R.string.update_verifying_install), tone = BadgeTone.ACCENT
                            )
                            is UpdateUiState.InstallPending -> {
                                StatusBadge(
                                    text = stringResource(R.string.update_install_pending), tone = BadgeTone.WARNING
                                )
                                ActionButton(
                                    text = stringResource(R.string.update_install),
                                    onClick = { launchUpdateInstaller(state.file) },
                                    testTag = "updates_install_retry"
                                )
                            }
                            is UpdateUiState.Installed -> StatusBadge(
                                text = stringResource(R.string.update_installed, state.tag, state.versionCode),
                                tone = BadgeTone.TEAL
                            )
                        }
                        SettingRow(
                            title = stringResource(R.string.update_notifications),
                            showDivider = false
                        ) {
                            SwitchControl(
                                checked = updateNotificationsEnabled,
                                onCheckedChange = { enabled ->
                                    updateNotificationsEnabled = enabled
                                    UpdateNotifier.setNotificationsEnabled(context, enabled)
                                    if (enabled) onRequestNotifications()
                                },
                                contentDescriptionText = stringResource(R.string.update_notifications)
                            )
                        }
                        ActionButton(
                            text = stringResource(
                                if (updateState == UpdateUiState.Checking) R.string.update_checking else R.string.update_check
                            ),
                            enabled = updateState != UpdateUiState.Checking &&
                                updateState !is UpdateUiState.Downloading &&
                                updateState !is UpdateUiState.VerifyingInstall &&
                                updateState !is UpdateUiState.InstallPending,
                            variant = ActionVariant.SECONDARY,
                            onClick = {
                                updateState = UpdateUiStateMachine.transition(updateState, UpdateUiEvent.CheckStarted)
                                githubReleaseScope.launch {
                                    val (result, downloadedFile) = withContext(Dispatchers.IO) {
                                        val checked = updateRepository.check()
                                        val downloaded = (checked as? UpdateCheckResult.Available)?.let {
                                            updateRepository.findVerifiedDownloaded(it.release)
                                        }
                                        checked to downloaded
                                    }
                                    updateState = UpdateUiStateMachine.transition(updateState, UpdateUiEvent.CheckCompleted(result))
                                    if (downloadedFile != null) {
                                        updateState = UpdateUiStateMachine.transition(updateState, UpdateUiEvent.DownloadedFileFound(downloadedFile))
                                    }
                                }
                            },
                            testTag = "updates_manual_check"
                        )
                        Text(
                            text = stringResource(R.string.update_legacy_reinstall),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_about_package),
                        subtitle = BuildConfig.APPLICATION_ID
                    ) { }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.setting_about_unverified_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = stringResource(R.string.setting_about_unverified_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        when (val state = githubReleaseState) {
                            GitHubReleaseUiState.NotChecked -> StatusBadge(
                                text = stringResource(R.string.setting_about_release_not_checked),
                                tone = BadgeTone.WARNING
                            )
                            GitHubReleaseUiState.Checking -> StatusBadge(
                                text = stringResource(R.string.setting_about_release_checking),
                                tone = BadgeTone.ACCENT
                            )
                            is GitHubReleaseUiState.Confirmed -> {
                                StatusBadge(
                                    text = stringResource(R.string.setting_about_release_confirmed),
                                    tone = BadgeTone.TEAL
                                )
                                Text(
                                    text = stringResource(
                                        R.string.setting_about_release_id,
                                        state.releaseId
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = stringResource(
                                        R.string.setting_about_release_code,
                                        BuildConfig.RELEASE_VERIFICATION_CODE
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            is GitHubReleaseUiState.Failed -> {
                                StatusBadge(
                                    text = stringResource(R.string.setting_about_release_failed),
                                    tone = BadgeTone.DANGER
                                )
                                Text(
                                    text = state.reason,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        ActionButton(
                            text = stringResource(
                                if (githubReleaseState == GitHubReleaseUiState.Checking)
                                    R.string.setting_about_release_checking
                                else R.string.setting_about_release_check
                            ),
                            onClick = {
                                githubReleaseState = GitHubReleaseUiState.Checking
                                githubReleaseScope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        GitHubReleaseVerifier.check()
                                    }
                                    githubReleaseState = when (result) {
                                        is GitHubReleaseVerification.Confirmed ->
                                            GitHubReleaseUiState.Confirmed(result.releaseId)
                                        is GitHubReleaseVerification.Failed ->
                                            GitHubReleaseUiState.Failed(result.reason)
                                    }
                                }
                            },
                            enabled = githubReleaseState != GitHubReleaseUiState.Checking,
                            variant = ActionVariant.SECONDARY,
                            testTag = "about_check_github_release"
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_about_model),
                        subtitle = stringResource(R.string.setting_about_model_note)
                    ) {
                        StatusBadge(
                            text = "$WAKE_MODEL_VERSION (Kotlin)",
                            tone = BadgeTone.WARNING
                        )
                    }
                    SettingRow(
                        title = stringResource(R.string.setting_about_font),
                        subtitle = stringResource(R.string.setting_about_font_note),
                        showDivider = false
                    ) {
                        StatusBadge(text = "OFL 1.1", tone = BadgeTone.NEUTRAL)
                    }
                }

                SettingsSection.WIDGETS -> Unit
            }
        }
    }

    if (showClearHistoryConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearHistoryConfirmation = false },
            title = { Text(stringResource(R.string.history_clear_confirm_title)) },
            text = { Text(stringResource(R.string.history_clear_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearHistoryConfirmation = false
                        onClearHistory()
                    },
                    modifier = Modifier.testTag("privacy_clear_history_confirm_button")
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

private sealed interface GitHubReleaseUiState {
    data object NotChecked : GitHubReleaseUiState
    data object Checking : GitHubReleaseUiState
    data class Confirmed(val releaseId: Long) : GitHubReleaseUiState
    data class Failed(val reason: String) : GitHubReleaseUiState
}

@Composable
fun ThemePalettePicker(
    selectedPalette: ThemePaletteId,
    onSelect: (ThemePaletteId) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val normalizedSelected = DaylightPalettes.normalizeId(selectedPalette)
    val previewDark = c.isDark
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = if (maxWidth >= 560.dp) 4 else 2
        val gap = 10.dp
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            DaylightPalettes.pairs.chunked(cols).forEach { rowPairs ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    rowPairs.forEach { pair ->
                        val pal = pair.resolve(previewDark)
                        val opp = pair.resolve(!previewDark)
                        val isSelected = pair.id == normalizedSelected
                        Surface(
                            onClick = { onSelect(pair.id) },
                            shape = RoundedCornerShape(16.dp),
                            color = c.surface2,
                            border = BorderStroke(
                                width = if (isSelected) 2.dp else 1.dp,
                                color = if (isSelected) c.accent else c.border
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("palette_${pair.id.name.lowercase()}")
                                .semantics { selected = isSelected }
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(pal.background)
                                        .padding(7.dp),
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 22.dp, height = 22.dp)
                                            .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
                                            .background(pal.surface2)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(width = 22.dp, height = 28.dp)
                                            .clip(RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
                                            .background(pal.accent)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(width = 18.dp, height = 18.dp)
                                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
                                            .background(pal.secondary)
                                    )
                                    Spacer(modifier = Modifier.weight(1f))
                                    // Shows opposite light/dark counterpart accent subtly
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(opp.background)
                                            .border(1.5.dp, opp.accent, RoundedCornerShape(6.dp))
                                    )
                                }
                                Spacer(modifier = Modifier.height(7.dp))
                                Text(
                                    text = stringResource(pair.displayNameRes),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) c.accent else c.text,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    if (rowPairs.size < cols) {
                        repeat(cols - rowPairs.size) { Spacer(modifier = Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
fun ShapeControl(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    testTag: String? = null
) {
    val c = DaylightTheme.colors
    SettingRow(title = label) {
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = c.accent,
                activeTrackColor = c.accent,
                inactiveTrackColor = c.surface3
            ),
            modifier = Modifier
                .width(156.dp)
                .semantics { contentDescription = label }
                .let { if (testTag != null) it.testTag(testTag) else it }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageSelectorRow() {
    val context = LocalContext.current
    val selectedTag = AppLocaleManager.getSelectedLanguageTag(context)
    val systemLabel = stringResource(R.string.language_system)
    SettingRow(
        title = stringResource(R.string.setting_language),
        stacked = true
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppLocaleManager.supportedLanguages.forEach { option ->
                val label = if (option.tag.isEmpty()) systemLabel else option.nativeLabel
                PillChip(
                    label = label,
                    selected = selectedTag == option.tag,
                    onClick = {
                        if (selectedTag != option.tag) {
                            AppLocaleManager.setAppLanguage(context, option.tag)
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                (context as? Activity)?.recreate()
                            }
                        }
                    },
                    testTag = "settings_lang_${option.tag.ifEmpty { "system" }}"
                )
            }
        }
    }
}

@Composable
private fun integrationStatusLabel(
    state: com.example.data.integrations.IntegrationState,
    errorDetail: String?
): String = when (state) {
    com.example.data.integrations.IntegrationState.DISABLED ->
        stringResource(R.string.integration_status_disabled)
    com.example.data.integrations.IntegrationState.PERMISSION_REQUIRED ->
        stringResource(R.string.integration_status_permission)
    com.example.data.integrations.IntegrationState.OFFLINE_BLOCKED ->
        stringResource(R.string.integration_status_offline)
    com.example.data.integrations.IntegrationState.DATA_SAVER_BLOCKED ->
        stringResource(R.string.integration_status_data_saver)
    com.example.data.integrations.IntegrationState.LOCATION_REQUIRED ->
        stringResource(R.string.integration_status_location_required)
    com.example.data.integrations.IntegrationState.CONNECTING ->
        stringResource(R.string.integration_status_connecting)
    com.example.data.integrations.IntegrationState.CONNECTED ->
        stringResource(R.string.integration_status_connected)
    com.example.data.integrations.IntegrationState.ERROR ->
        if (errorDetail == "credential_unavailable") {
            stringResource(R.string.integration_credential_unavailable)
        } else if (errorDetail == "non_local_cleartext_target") {
            stringResource(R.string.integration_cleartext_target_not_local)
        } else {
            stringResource(R.string.integration_status_error, errorDetail?.takeIf { it.isNotBlank() } ?: "—")
        }
}
