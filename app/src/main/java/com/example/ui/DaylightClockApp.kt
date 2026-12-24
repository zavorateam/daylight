package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppReferenceData
import com.example.platform.PlatformCapabilities
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightClockTheme
import com.example.design.DaylightTheme
import com.example.domain.AppRoute
import com.example.domain.DownMenuDetent
import com.example.domain.DownMenuRoute
import com.example.domain.PrimaryTab
import com.example.domain.TimeFormatting
import com.example.domain.WindowWidthClass
import com.example.feature.alarms.AlarmContextSheet
import com.example.feature.alarms.AlarmDeleteConfirmSheet
import com.example.feature.alarms.AlarmEditorSheet
import com.example.feature.alarms.AlarmIntervalPickerSheet
import com.example.feature.alarms.AlarmRingingOverlay
import com.example.feature.alarms.AlarmScreen
import com.example.feature.alarms.AlarmSoundPickerSheet
import com.example.feature.notifications.NotificationsScreen
import com.example.feature.settings.SettingsScreen
import com.example.feature.stopwatch.StopwatchScreen
import com.example.feature.timers.TimerCompletionOverlay
import com.example.feature.timers.TimerEditorSheet
import com.example.feature.timers.TimersScreen
import com.example.feature.wake.LogSleepSessionSheet
import com.example.feature.wake.SleepHistoryScreen
import com.example.feature.wake.WakeConfigSheet
import com.example.feature.wake.WakeScreen
import com.example.feature.widgets.WidgetConfiguratorSheet
import com.example.feature.widgets.WidgetsScreen
import com.example.feature.worldclock.AddCitySheet
import com.example.feature.worldclock.CityDetailSheet
import com.example.feature.worldclock.WorldClockScreen
import com.example.ui.shell.BottomNavigation
import com.example.ui.shell.DownMenuHost
import com.example.ui.shell.FloatingGlobalActions
import com.example.ui.shell.NavigationRail
import com.example.ui.shell.ScreenHost
import com.example.ui.shell.ToastHost
import com.example.ui.shell.classifyWindowWidth
import com.example.ui.state.DaylightClockViewModel

@Composable
fun DaylightClockApp(viewModel: DaylightClockViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val prefs = state.preferences
    val context = LocalContext.current
    var pendingAlarmEnableIds by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var notificationPermissionRequestInFlight by rememberSaveable { mutableStateOf(false) }
    var timerCreationInFlight by remember { mutableStateOf(false) }

    // Keep external app widgets synchronized with the live product state, not only with
    // widget configuration changes or the next Activity resume. Ignore per-tick countdown
    // changes for running timers; their persisted deadline is the authoritative clock.
    LaunchedEffect(
        state.alarms,
        state.timers.map { timer -> if (timer.running) timer.copy(remainingSeconds = 0) else timer },
        state.stopwatch,
        state.wake.recommendation,
        state.wake.targetTime,
        state.wake.loggedSessions,
        state.wake.windowStart,
        state.wake.windowEnd,
        state.wake.observerLocationConfirmed,
        state.wake.latitudeDeg,
        state.wake.longitudeDeg,
        state.wake.bedMinutesOfDay,
        state.wake.windowStartMinutesOfDay,
        state.wake.windowEndMinutesOfDay,
        state.savedCities,
        state.homeCityId,
        state.widgets,
        state.preferences.paletteId,
        state.preferences.themeMode,
        state.preferences.clockFormat,
        state.ringingAlarm
    ) {
        viewModel.syncWidgetsSnapshot()
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionRequestInFlight = false
        viewModel.updateDeliveryStatus(PlatformCapabilities.inspect(context))
        val pending = pendingAlarmEnableIds
        pendingAlarmEnableIds = emptyList()
        if (pending.isNotEmpty()) {
            if (granted) pending.forEach { id -> viewModel.toggleAlarm(id, true) }
            else viewModel.showToast(context.getString(R.string.delivery_notif_note))
        }
    }

    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.updateDeliveryStatus(PlatformCapabilities.inspect(context))
        }
    }

    val openNotificationSettings: () -> Unit = {
        runCatching { context.startActivity(PlatformCapabilities.appNotificationSettingsIntent(context)) }
    }

    val openExactAlarmSettings: () -> Unit = {
        PlatformCapabilities.exactAlarmSettingsIntent(context)?.let { intent ->
            runCatching { context.startActivity(intent) }
        }
    }

    val openFullScreenIntentSettings: () -> Unit = {
        PlatformCapabilities.openFullScreenIntentSettings(context)
    }

    val openAlarmChannelSettings: () -> Unit = {
        PlatformCapabilities.openAlarmChannelSettings(context)
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> viewModel.onCalendarPermissionResult() }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> viewModel.onLocationPermissionResult() }

    DaylightClockTheme(
        paletteId = prefs.paletteId,
        themeMode = prefs.themeMode,
        dynamicColor = prefs.dynamicColor,
        screenCornerRadius = prefs.screenCornerRadiusDp.dp,
        cardScale = prefs.cardScale,
        timeScale = prefs.timeScale,
        surfaceOpacity = prefs.surfaceOpacityPercent / 100f,
        reduceMotion = prefs.reduceMotion,
        hapticsEnabled = prefs.hapticsEnabled
    ) {
        val c = DaylightTheme.colors
        val visibleTabs = remember(prefs.visibleTabs) {
            PrimaryTab.entries.filter { it in prefs.visibleTabs }.ifEmpty { PrimaryTab.entries }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(c.background)
        ) {
            val windowClass = classifyWindowWidth(maxWidth)
            val isCompact = windowClass == WindowWidthClass.COMPACT
            val extendRail = windowClass >= WindowWidthClass.LARGE

            Row(modifier = Modifier.fillMaxSize()) {
                if (!isCompact) {
                    NavigationRail(
                        visibleTabs = visibleTabs,
                        currentRoute = state.route,
                        extended = extendRail,
                        showLabels = prefs.showNavLabels,
                        onSelectRoute = viewModel::navigate
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    ScreenHost(isCompact = isCompact) {
                        Crossfade(
                            targetState = state.route,
                            animationSpec = tween(if (prefs.reduceMotion) 0 else 180),
                            label = "screen_crossfade"
                        ) { route ->
                            when (route) {
                                AppRoute.ALARMS -> AlarmScreen(
                                    alarms = state.alarms,
                                    clockFormat = prefs.clockFormat,
                                    showLabel = prefs.showAlarmLabel,
                                    showRepeatDays = prefs.showAlarmRepeatDays,
                                    showWakeUpCard = true,
                                    alarmScheduleStatusReady = state.alarmScheduleStatusReady,
                                    onToggleAlarm = { id, enabled ->
                                        if (!enabled) {
                                            pendingAlarmEnableIds = pendingAlarmEnableIds - id
                                            viewModel.toggleAlarm(id, false)
                                        } else if (id in pendingAlarmEnableIds) {
                                            pendingAlarmEnableIds = pendingAlarmEnableIds + id
                                        } else if (state.deliveryStatus.needsNotificationPermissionRequest) {
                                            pendingAlarmEnableIds = pendingAlarmEnableIds + id
                                            if (!notificationPermissionRequestInFlight) {
                                                notificationPermissionRequestInFlight = true
                                                requestNotifications()
                                            }
                                        } else {
                                            viewModel.toggleAlarm(id, enabled)
                                        }
                                    },
                                    onOpenEditor = viewModel::openEditAlarmEditor,
                                    onOpenContextMenu = { id ->
                                        viewModel.pushDownMenu(DownMenuRoute.AlarmContext(id))
                                    },
                                    onNewAlarm = viewModel::openNewAlarmEditor,
                                    onOpenWake = { viewModel.navigate(AppRoute.WAKE) }
                                )

                                AppRoute.WORLD -> WorldClockScreen(
                                    windowClass = windowClass,
                                    mode = state.worldMode,
                                    cities = state.savedCities,
                                    homeCityId = state.homeCityId,
                                    selectedCityId = state.selectedCityId,
                                    cityClockOverrides = state.cityClockOverrides,
                                    globalClockStyle = prefs.globalClockStyle,
                                    clockFormat = prefs.clockFormat,
                                    showSeconds = prefs.showSeconds,
                                    analogDial = prefs.analogDial,
                                    rotX = state.globeRotX,
                                    rotY = state.globeRotY,
                                    zoom = state.globeZoom,
                                    globeTimeOffsetMin = state.globeTimeOffsetMin,
                                    nowEpochMs = state.nowEpochMs,
                                    onSelectMode = viewModel::setWorldMode,
                                    onTransformGlobe = viewModel::updateGlobeTransform,
                                    onOffsetChange = viewModel::setGlobeTimeOffset,
                                    onResetGlobe = viewModel::resetGlobe,
                                    onSelectCity = viewModel::openCityDetail,
                                    onAddCity = { viewModel.pushDownMenu(DownMenuRoute.AddCity) }
                                )

                                AppRoute.TIMERS -> TimersScreen(
                                    timers = state.timers,
                                    onToggleTimer = viewModel::toggleTimer,
                                    onResetTimer = viewModel::resetTimer,
                                    onDeleteTimer = viewModel::deleteTimer,
                                    onOpenEditor = { viewModel.pushDownMenu(DownMenuRoute.TimerEditor) },
                                    isAddingTimer = timerCreationInFlight,
                                    onAddPreset = { sec ->
                                        if (!timerCreationInFlight) {
                                            timerCreationInFlight = true
                                            val started = viewModel.createTimer(
                                                context.getString(R.string.timer_preset_label, sec / 60),
                                                sec
                                            ) { timerCreationInFlight = false }
                                            if (!started) timerCreationInFlight = false
                                        }
                                    }
                                )

                                AppRoute.STOPWATCH -> StopwatchScreen(
                                    windowClass = windowClass,
                                    stopwatch = state.stopwatch,
                                    displayMs = state.stopwatchDisplayMs,
                                    onToggle = viewModel::toggleStopwatch,
                                    onLap = viewModel::recordStopwatchLap,
                                    onReset = viewModel::resetStopwatch
                                )

                                AppRoute.WAKE -> WakeScreen(
                                    wake = state.wake,
                                    clockFormat = prefs.clockFormat,
                                    boundSleepEntities = state.integrations.homeAssistant.bindings.sleepSignalEntityIds.values
                                        .flatten().toSet().mapNotNull { id ->
                                            state.integrations.homeAssistant.entities.firstOrNull { it.entityId == id }
                                        },
                                    onSetPhaseAnchor = viewModel::setPhaseAnchor,
                                    onClearPhaseAnchor = viewModel::clearPhaseAnchor,
                                    onSelectCandidate = viewModel::selectWakeCandidate,
                                    onUpdateConfig = viewModel::updateWakeConfigEntity,
                                    onApplyToAlarm = viewModel::applyWakeTimeToNewAlarm,
                                    onOpenConfig = { viewModel.pushDownMenu(DownMenuRoute.WakeConfig) },
                                    onOpenSleepHistory = { viewModel.navigate(AppRoute.SLEEP) },
                                    onBack = viewModel::navigateBackFromSecondary
                                )

                                AppRoute.SLEEP -> SleepHistoryScreen(
                                    sessions = state.wake.loggedSessions,
                                    timezone = state.wake.timezone,
                                    historyCoverageDays = state.wake.recommendation?.meta?.historyCoverageDays ?: 0.0,
                                    onAddSession = { viewModel.pushDownMenu(DownMenuRoute.LogSleepSession) },
                                    onDeleteSession = viewModel::deleteSleepSession,
                                    onBackToWake = { viewModel.navigate(AppRoute.WAKE) }
                                )

                                AppRoute.SETTINGS -> SettingsScreen(
                                    windowClass = windowClass,
                                    selectedSection = state.settingsSection,
                                    preferences = prefs,
                                    deliveryStatus = state.deliveryStatus,
                                    integrations = state.integrations,
                                    onRequestNotifications = requestNotifications,
                                    onOpenNotificationSettings = openNotificationSettings,
                                    onOpenExactAlarmSettings = openExactAlarmSettings,
                                    onRequestCalendarPermission = {
                                        calendarPermissionLauncher.launch(Manifest.permission.READ_CALENDAR)
                                    },
                                    onRefreshCalendar = viewModel::refreshCalendarIntegration,
                                    onRequestLocationPermission = {
                                        locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                    },
                                    onRefreshLocation = { viewModel.refreshLocationIntegration() },
                                    onSetManualLocation = { lat, lon ->
                                        viewModel.refreshLocationIntegration(manualLat = lat, manualLon = lon)
                                    },
                                    onRefreshWeather = viewModel::refreshWeatherIntegration,
                                    onSaveHomeAssistantToken = viewModel::saveHomeAssistantToken,
                                    onClearHomeAssistantToken = viewModel::clearHomeAssistantToken,
                                    onTestHomeAssistant = viewModel::testHomeAssistantConnection,
                                    onOpenHaSleepSignalPicker = { kind ->
                                        if (state.integrations.homeAssistant.entities.isEmpty() &&
                                            state.integrations.homeAssistant.hasStoredToken
                                        ) {
                                            viewModel.testHomeAssistantConnection()
                                        }
                                        viewModel.pushDownMenu(DownMenuRoute.HaSleepSignalPicker(kind))
                                    },
                                    onSelectSection = viewModel::setSettingsSection,
                                    onUpdatePreferences = viewModel::updatePreferences,
                                    onToggleTabVisibility = viewModel::toggleTabVisibility,
                                    onExportData = {
                                        val payload = viewModel.buildExportJson()
                                        val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(android.content.Intent.EXTRA_SUBJECT, "daylight-clock-export.json")
                                            putExtra(android.content.Intent.EXTRA_TEXT, payload)
                                        }
                                        val started = runCatching {
                                            context.startActivity(
                                                android.content.Intent.createChooser(
                                                    shareIntent,
                                                    context.getString(R.string.setting_privacy_export)
                                                )
                                            )
                                        }.isSuccess
                                        if (started) {
                                            viewModel.showToast(com.example.domain.UiText.Resource(R.string.setting_privacy_toast_export))
                                        }
                                    },
                                    onClearHistory = viewModel::clearHistory,
                                    onBack = viewModel::navigateBackFromSecondary
                                )

                                AppRoute.WIDGETS -> WidgetsScreen(
                                    windowClass = windowClass,
                                    widgets = state.widgets,
                                    showSettingsNav = state.previousRoute == AppRoute.SETTINGS,
                                    onSelectSettingsSection = viewModel::setSettingsSection,
                                    onOpenConfigurator = { id ->
                                        viewModel.pushDownMenu(DownMenuRoute.WidgetConfigurator(id))
                                    },
                                    onRefreshAll = {
                                        viewModel.syncWidgetsSnapshot()
                                    },
                                    onRequestPin = { family ->
                                        com.example.platform.widgets.WidgetUpdateCoordinator.requestPin(context, family)
                                    },
                                    onBack = viewModel::navigateBackFromSecondary
                                )

                                AppRoute.NOTIFICATIONS -> NotificationsScreen(
                                    totalCount = state.notifications.size,
                                    items = viewModel.filteredNotifications(state),
                                    filter = state.notificationFilter,
                                    deliveryStatus = state.deliveryStatus,
                                    onRequestNotifications = requestNotifications,
                                    onOpenNotificationSettings = openNotificationSettings,
                                    onOpenExactAlarmSettings = openExactAlarmSettings,
                                    onOpenFullScreenIntentSettings = openFullScreenIntentSettings,
                                    onOpenAlarmChannelSettings = openAlarmChannelSettings,
                                    onSelectFilter = viewModel::setNotificationFilter,
                                    onMarkAllRead = viewModel::markAllNotificationsRead,
                                    onClearAll = viewModel::clearNotifications,
                                    onOpenItem = viewModel::openNotification,
                                    onBack = viewModel::navigateBackFromSecondary
                                )
                            }
                        }
                    }

                    // Exactly two circular global actions floating on opposite corners:
                    // Notifications on top-start, Settings on top-end
                    FloatingGlobalActions(
                        unreadCount = state.unreadNotificationCount,
                        onNotificationsClick = { viewModel.navigate(AppRoute.NOTIFICATIONS) },
                        onSettingsClick = { viewModel.navigate(AppRoute.SETTINGS) },
                        modifier = Modifier.align(Alignment.TopCenter)
                    )

                    if (isCompact) {
                        BottomNavigation(
                            visibleTabs = visibleTabs,
                            currentRoute = state.route,
                            showLabels = prefs.showNavLabels,
                            reduceMotion = prefs.reduceMotion,
                            onSelectRoute = viewModel::navigate,
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }

                    ToastHost(
                        message = state.toast?.asString() ?: state.toastMessage,
                        onDismiss = viewModel::clearToast,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }

            // Shared DownMenu host (stacked bottom sheet)
            val topSheet = state.downMenuStack.lastOrNull()
            val defaultTimerTitle = stringResource(R.string.timer_default_name)
            var newTimerName by remember(topSheet is DownMenuRoute.TimerEditor, defaultTimerTitle) {
                mutableStateOf(defaultTimerTitle)
            }
            var newTimerMinutes by remember(topSheet is DownMenuRoute.TimerEditor) { mutableStateOf("15") }

            val sheetTitle = when (topSheet) {
                DownMenuRoute.AlarmEditor -> stringResource(
                    if (state.alarmDraft?.editingId != null) R.string.alarm_edit_title else R.string.alarm_new_title
                )
                DownMenuRoute.SoundPicker -> stringResource(R.string.alarm_sound_picker_title)
                DownMenuRoute.SnoozePicker -> stringResource(R.string.alarm_snooze_picker_title)
                DownMenuRoute.AutoStopPicker -> stringResource(R.string.alarm_autostop_picker_title)
                is DownMenuRoute.AlarmContext -> {
                    val a = state.alarms.firstOrNull { it.id == topSheet.alarmId }
                    if (a != null) "${a.timeText24} · ${a.label}" else stringResource(R.string.alarm_default_label)
                }
                is DownMenuRoute.AlarmDeleteConfirm -> stringResource(R.string.action_confirm_delete)
                is DownMenuRoute.CityDetail -> {
                    val city = state.cities.firstOrNull { it.id == topSheet.cityId }
                    if (city != null) {
                        if (city.hasVerifiedCoordinates) "${city.displayName}, ${city.country}" else city.displayName
                    } else ""
                }
                DownMenuRoute.AddCity -> stringResource(R.string.world_add_city)
                DownMenuRoute.TimerEditor -> stringResource(R.string.timer_new_title)
                is DownMenuRoute.WidgetConfigurator -> stringResource(R.string.widget_config_title)
                DownMenuRoute.WakeConfig -> stringResource(R.string.wake_config_title)
                DownMenuRoute.LogSleepSession -> stringResource(R.string.wake_log_sleep_title)
                is DownMenuRoute.HaEntityPicker -> stringResource(
                    when (topSheet.role) {
                        com.example.data.integrations.HaEntityRole.LIGHT_SENSOR -> R.string.ha_role_light_sensor
                        com.example.data.integrations.HaEntityRole.SLEEP_SENSOR -> R.string.ha_role_sleep_sensor
                        com.example.data.integrations.HaEntityRole.WAKE_LIGHT -> R.string.ha_role_wake_light
                        com.example.data.integrations.HaEntityRole.ROUTINE_SWITCH -> R.string.ha_role_routine_switch
                    }
                )
                is DownMenuRoute.HaSleepSignalPicker -> stringResource(
                    when (topSheet.kind) {
                        com.example.data.integrations.HaSleepSignalKind.CONFIDENCE -> R.string.ha_signal_confidence
                        com.example.data.integrations.HaSleepSignalKind.DURATION -> R.string.ha_signal_duration
                        com.example.data.integrations.HaSleepSignalKind.SEGMENT -> R.string.ha_signal_segment
                        com.example.data.integrations.HaSleepSignalKind.SLEEP_STATE_OCCUPANCY -> R.string.ha_signal_state
                        com.example.data.integrations.HaSleepSignalKind.STAGE -> R.string.ha_signal_stage
                        com.example.data.integrations.HaSleepSignalKind.ONSET -> R.string.ha_signal_onset
                        com.example.data.integrations.HaSleepSignalKind.WAKE_TIME -> R.string.ha_signal_wake
                        com.example.data.integrations.HaSleepSignalKind.HEART_RATE -> R.string.ha_signal_heart_rate
                        com.example.data.integrations.HaSleepSignalKind.SPO2 -> R.string.ha_signal_spo2
                        com.example.data.integrations.HaSleepSignalKind.RESPIRATORY_RATE -> R.string.ha_signal_respiratory_rate
                    }
                )
                null -> ""
            }

            val parsedTimerMinutes = newTimerMinutes.toIntOrNull()
            val timerEditorValid = newTimerName.isNotBlank() && parsedTimerMinutes?.let { it in 1..180 } == true

            val sheetFooter: (@Composable () -> Unit)? = when (topSheet) {
                DownMenuRoute.AlarmEditor -> {
                    {
                        ActionButton(
                            text = stringResource(R.string.action_cancel),
                            variant = ActionVariant.GHOST,
                            onClick = viewModel::closeAllDownMenus
                        )
                        ActionButton(
                            text = stringResource(R.string.action_save),
                            variant = ActionVariant.PRIMARY,
                            onClick = viewModel::saveAlarmDraft,
                            testTag = "alarm_save_button"
                        )
                    }
                }
                DownMenuRoute.TimerEditor -> {
                    {
                        ActionButton(
                            text = stringResource(R.string.action_cancel),
                            variant = ActionVariant.GHOST,
                            onClick = viewModel::closeAllDownMenus
                        )
                        ActionButton(
                            text = stringResource(R.string.action_start),
                            variant = ActionVariant.PRIMARY,
                            onClick = {
                                parsedTimerMinutes?.takeIf { timerEditorValid && !timerCreationInFlight }?.let { mins ->
                                    timerCreationInFlight = true
                                    val started = viewModel.createTimer(newTimerName.trim(), mins * 60) {
                                        timerCreationInFlight = false
                                    }
                                    if (!started) timerCreationInFlight = false
                                }
                            },
                            enabled = timerEditorValid && !timerCreationInFlight,
                            testTag = "timer_create_button"
                        )
                    }
                }
                else -> null
            }

            DownMenuHost(
                visible = topSheet != null,
                title = sheetTitle,
                detent = topSheet?.detent ?: DownMenuDetent.MEDIUM,
                hasParent = state.downMenuStack.size > 1,
                onBack = viewModel::popDownMenu,
                onDismissAll = viewModel::closeAllDownMenus,
                footer = sheetFooter
            ) {
                when (topSheet) {
                    DownMenuRoute.AlarmEditor -> {
                        state.alarmDraft?.let { draft ->
                            AlarmEditorSheet(
                                draft = draft,
                                clockFormat = prefs.clockFormat,
                                onUpdateDraft = viewModel::updateAlarmDraft,
                                onOpenSoundPicker = { viewModel.pushDownMenu(DownMenuRoute.SoundPicker) },
                                onOpenSnoozePicker = { viewModel.pushDownMenu(DownMenuRoute.SnoozePicker) },
                                onOpenAutoStopPicker = { viewModel.pushDownMenu(DownMenuRoute.AutoStopPicker) },
                                onOpenWake = {
                                    viewModel.closeAllDownMenus()
                                    if (state.route != AppRoute.WAKE) {
                                        viewModel.navigate(AppRoute.WAKE)
                                    }
                                }
                            )
                        }
                    }
                    DownMenuRoute.SoundPicker -> {
                        state.alarmDraft?.let { draft ->
                            AlarmSoundPickerSheet(
                                selectedSound = draft.soundName,
                                onSelect = { s ->
                                    viewModel.updateAlarmDraft { it.copy(soundName = s) }
                                    viewModel.popDownMenu()
                                }
                            )
                        }
                    }
                    DownMenuRoute.SnoozePicker -> {
                        state.alarmDraft?.let { draft ->
                            AlarmIntervalPickerSheet(
                                options = AppReferenceData.snoozeOptions,
                                selectedMinutes = draft.snoozeMinutes,
                                onSelect = { m ->
                                    viewModel.updateAlarmDraft { it.copy(snoozeMinutes = m) }
                                    viewModel.popDownMenu()
                                }
                            )
                        }
                    }
                    DownMenuRoute.AutoStopPicker -> {
                        state.alarmDraft?.let { draft ->
                            AlarmIntervalPickerSheet(
                                options = AppReferenceData.autoStopOptions,
                                selectedMinutes = draft.autoStopMinutes,
                                onSelect = { m ->
                                    viewModel.updateAlarmDraft { it.copy(autoStopMinutes = m) }
                                    viewModel.popDownMenu()
                                }
                            )
                        }
                    }
                    is DownMenuRoute.AlarmContext -> {
                        AlarmContextSheet(
                            onEdit = { viewModel.openEditAlarmEditor(topSheet.alarmId) },
                            onDuplicate = { viewModel.duplicateAlarm(topSheet.alarmId) },
                            onRequestDelete = {
                                viewModel.pushDownMenu(DownMenuRoute.AlarmDeleteConfirm(topSheet.alarmId))
                            }
                        )
                    }
                    is DownMenuRoute.AlarmDeleteConfirm -> {
                        val a = state.alarms.firstOrNull { it.id == topSheet.alarmId }
                        val lbl = if (a != null) {
                            TimeFormatting.formatAlarmDisplay(a.hour24, a.minute, prefs.clockFormat).accessibilityText
                        } else ""
                        AlarmDeleteConfirmSheet(
                            timeLabel = lbl,
                            onCancel = viewModel::popDownMenu,
                            onConfirmDelete = { viewModel.deleteAlarm(topSheet.alarmId) }
                        )
                    }
                    is DownMenuRoute.CityDetail -> {
                        val city = state.cities.firstOrNull { it.id == topSheet.cityId }
                        if (city != null) {
                            CityDetailSheet(
                                city = city,
                                isHome = city.id == state.homeCityId,
                                homeZoneId = state.cities.firstOrNull { it.id == state.homeCityId }?.zoneId
                                    ?: java.util.TimeZone.getDefault().id,
                                simInstantMs = state.nowEpochMs + state.globeTimeOffsetMin * 60_000L,
                                overrideStyle = state.cityClockOverrides[city.id],
                                globalClockStyle = prefs.globalClockStyle,
                                clockFormat = prefs.clockFormat,
                                showSeconds = prefs.showSeconds,
                                analogDial = prefs.analogDial,
                                onSetStyleOverride = { st -> viewModel.setCityClockOverride(city.id, st) },
                                onSetHome = { viewModel.setHomeCity(city.id) },
                                onToggleFavorite = { viewModel.toggleFavoriteCity(city.id) },
                                onRemove = { viewModel.removeCity(city.id) },
                                canRemove = city.id in state.savedCityIds
                            )
                        }
                    }
                    DownMenuRoute.AddCity -> {
                        val avail = state.cities.filter { it.id !in state.savedCityIds }
                        AddCitySheet(availableCities = avail, onAddCity = viewModel::addCity)
                    }
                    DownMenuRoute.TimerEditor -> {
                        TimerEditorSheet(
                            name = newTimerName,
                            minutesText = newTimerMinutes,
                            onNameChange = { newTimerName = it },
                            onMinutesChange = { newTimerMinutes = it }
                        )
                    }
                    is DownMenuRoute.WidgetConfigurator -> {
                        val parsedInst = com.example.feature.widgets.parseInstalledWidgetKey(topSheet.widgetId)
                        if (parsedInst != null) {
                            val store = remember(context) { com.example.platform.widgets.WidgetStateStore(context) }
                            var instCfg by remember(parsedInst.appWidgetId) {
                                mutableStateOf(store.loadInstanceConfig(parsedInst.appWidgetId, parsedInst.family))
                            }
                            WidgetConfiguratorSheet(
                                family = parsedInst.family,
                                style = instCfg.style,
                                paletteId = instCfg.paletteId,
                                showSecondary = instCfg.showSecondary,
                                appWidgetId = parsedInst.appWidgetId,
                                onChangeStyle = { st ->
                                    val updated = instCfg.copy(style = st)
                                    instCfg = updated
                                    store.saveInstanceConfig(updated)
                                    com.example.platform.widgets.WidgetUpdateCoordinator.refreshInstance(
                                        context, parsedInst.family, parsedInst.appWidgetId
                                    )
                                },
                                onChangePalette = { pid ->
                                    val updated = instCfg.copy(paletteId = pid)
                                    instCfg = updated
                                    store.saveInstanceConfig(updated)
                                    com.example.platform.widgets.WidgetUpdateCoordinator.refreshInstance(
                                        context, parsedInst.family, parsedInst.appWidgetId
                                    )
                                },
                                onChangeSecondary = { sec ->
                                    val updated = instCfg.copy(showSecondary = sec)
                                    instCfg = updated
                                    store.saveInstanceConfig(updated)
                                    com.example.platform.widgets.WidgetUpdateCoordinator.refreshInstance(
                                        context, parsedInst.family, parsedInst.appWidgetId
                                    )
                                }
                            )
                        } else {
                            val w = state.widgets.firstOrNull { it.id == topSheet.widgetId }
                            if (w != null) {
                                WidgetConfiguratorSheet(
                                    family = w.family,
                                    style = w.style,
                                    paletteId = w.paletteId,
                                    showSecondary = w.showSecondaryField,
                                    onChangeStyle = { st -> viewModel.updateWidgetConfig(w.id) { it.copy(style = st) } },
                                    onChangePalette = { pid -> viewModel.updateWidgetConfig(w.id) { it.copy(paletteId = pid) } },
                                    onChangeSecondary = { sec -> viewModel.updateWidgetConfig(w.id) { it.copy(showSecondaryField = sec) } }
                                )
                            }
                        }
                    }
                    DownMenuRoute.WakeConfig -> {
                        WakeConfigSheet(
                            wake = state.wake,
                            clockFormat = prefs.clockFormat,
                            onSetPhaseAnchor = viewModel::setPhaseAnchor,
                            onClearPhaseAnchor = viewModel::clearPhaseAnchor,
                            onUpdateConfig = viewModel::updateWakeConfigEntity,
                            onConfirmLocation = viewModel::confirmManualObserverLocation
                        )
                    }
                    DownMenuRoute.LogSleepSession -> {
                        LogSleepSessionSheet(
                            onSave = viewModel::logSleepSession
                        )
                    }
                    is DownMenuRoute.HaEntityPicker -> {
                        com.example.feature.settings.HaEntityPickerSheet(
                            role = topSheet.role,
                            entities = state.integrations.homeAssistant.entities,
                            selectedEntityId = state.integrations.homeAssistant.bindings.get(topSheet.role),
                            onSelect = { entityId ->
                                viewModel.bindHomeAssistantEntity(topSheet.role, entityId)
                            },
                            onRefresh = viewModel::testHomeAssistantConnection
                        )
                    }
                    is DownMenuRoute.HaSleepSignalPicker -> {
                        com.example.feature.settings.HaSleepSignalPickerSheet(
                            kind = topSheet.kind,
                            entities = state.integrations.homeAssistant.entities,
                            connectionState = state.integrations.homeAssistant.state,
                            selectedEntityIds = state.integrations.homeAssistant.bindings.getAll(topSheet.kind),
                            onToggle = { entityId -> viewModel.toggleHomeAssistantSleepSignal(topSheet.kind, entityId) },
                            onClear = { viewModel.clearHomeAssistantSleepSignal(topSheet.kind) },
                            onRefresh = viewModel::testHomeAssistantConnection
                        )
                    }
                    null -> Unit
                }
            }

            // Fullscreen overlay for a real scheduled alarm.
            state.ringingAlarm?.let { ringing ->
                AlarmRingingOverlay(
                    alarm = ringing,
                    clockFormat = prefs.clockFormat,
                    startedAtElapsedMs = state.ringingStartedAtElapsedMs,
                    audioStatus = state.ringingAudioStatus,
                    notificationPosted = state.ringingNotificationPosted,
                    questPrompt = state.ringingQuestPrompt,
                    questGenerationToken = state.ringingToken,
                    questSolved = state.ringingQuestStatus in setOf(
                        com.example.platform.AlarmQuestStoreStatus.SOLVED,
                        com.example.platform.AlarmQuestStoreStatus.RECOVERY_CONFIRMED
                    ),
                    questRecoveryArmed = state.ringingQuestStatus ==
                        com.example.platform.AlarmQuestStoreStatus.RECOVERY_ARMED,
                    questFeedback = state.ringingQuestFeedbackResId?.let { stringResource(it) },
                    onQuestSubmit = { alarmId, token, answer -> viewModel.submitQuestAnswer(alarmId, token, answer) },
                    onArmQuestRecovery = { alarmId, token -> viewModel.armQuestRecovery(alarmId, token) },
                    onConfirmQuestRecovery = { alarmId, token -> viewModel.confirmQuestRecovery(alarmId, token) },
                    onSnoozeForGeneration = { alarmId, token -> viewModel.snoozeRinging(alarmId, token) },
                    onStopForGeneration = { alarmId, token -> viewModel.stopRinging(alarmId, token) },
                    onSnooze = {},
                    onStop = {}
                )
            }

            // Fullscreen timer completion overlay.
            state.finishedTimer?.let { done ->
                TimerCompletionOverlay(
                    timer = done,
                    onRepeat = viewModel::repeatFinishedTimer,
                    onDismiss = viewModel::dismissFinishedTimer
                )
            }
        }
    }
}
