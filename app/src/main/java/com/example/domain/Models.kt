package com.example.domain

import androidx.compose.runtime.Immutable

const val SYSTEM_DEFAULT_ALARM_SOUND = "system_default"

enum class AppRoute {
    WORLD,
    ALARMS,
    TIMERS,
    STOPWATCH,
    WAKE,
    SLEEP,
    SETTINGS,
    WIDGETS,
    NOTIFICATIONS
}

enum class PrimaryTab(val route: AppRoute) {
    WORLD(AppRoute.WORLD),
    ALARMS(AppRoute.ALARMS),
    TIMERS(AppRoute.TIMERS),
    STOPWATCH(AppRoute.STOPWATCH)
}

enum class ThemePaletteId {
    MIDNIGHT_PLUM, // Plum & Coral (canonical palette 1)
    SUNRISE,       // Legacy alias -> maps to MIDNIGHT_PLUM light variant
    GRAPHITE,      // Graphite (canonical palette 4)
    OCEAN,         // Ocean (canonical palette 2)
    LAVENDER,      // Lavender (canonical palette 3)
    AMOLED_BLACK   // Legacy alias -> maps to GRAPHITE dark variant
}

enum class ThemeMode { SYSTEM, DARK, LIGHT, SCHEDULED }

enum class ClockFormat { H12, H24 }

enum class ClockStyle { DIGITAL, ANALOG, HYBRID }

enum class AnalogDial { CLASSIC, MINIMAL }

enum class WorldMode { GLOBE, COMBINED, LIST }

enum class RendererCapability { CANVAS_2D, OPENGL_3D }

enum class WindowWidthClass { COMPACT, MEDIUM, EXPANDED, LARGE, EXTRA_LARGE }

enum class DownMenuDetent { SMALL, MEDIUM, EXPANDED }

enum class NotificationCategory { ALARM, WAKE, WEATHER, CALENDAR, HOME_ASSISTANT, SYNC, PERMISSION, SYSTEM }

enum class NotificationFilter { ALL, UNREAD, ALARMS, WAKE, SYSTEM }

enum class WidgetFamily { WORLD, EARTH, DAY_TIMELINE, ALARM, TIMER, STOPWATCH, WAKE }

enum class WidgetPaletteId { MIDNIGHT_PLUM, CORAL, OCEAN, GRAPHITE }

enum class WidgetSize { SMALL, MEDIUM, LARGE }

enum class SettingsSection {
    APPEARANCE,
    NAVIGATION,
    CONNECTIVITY,
    CLOCK,
    ALARMS,
    TIMERS_SW,
    WIDGETS,
    PRIVACY,
    ABOUT
}

@Immutable
data class AlarmItem(
    val id: Long,
    val hour24: Int,
    val minute: Int,
    val label: String,
    val repeatDays: Set<Int>, // 1=Mon .. 7=Sun
    val enabled: Boolean,
    val soundName: String,
    val volume: Int,
    val fadeIn: Boolean,
    val vibration: Boolean,
    val snoozeMinutes: Int,
    val autoStopMinutes: Int,
    val smartWake: Boolean,
    val dawnMode: Boolean = false,
    val nextTriggerEpochMs: Long? = null,
    val questEnabled: Boolean = false,
    val questDifficulty: AlarmQuestDifficulty = AlarmQuestDifficulty.EASY
) {
    val timeText24: String get() = String.format("%02d:%02d", hour24, minute)
}

@Immutable
data class AlarmDraft(
    val editingId: Long? = null,
    val hour24: Int = 9,
    val minute: Int = 0,
    val label: String = "Alarm",
    val repeatDays: Set<Int> = setOf(1, 2, 3, 4, 5),
    val enabled: Boolean = true,
    val soundName: String = SYSTEM_DEFAULT_ALARM_SOUND,
    val volume: Int = 72,
    val fadeIn: Boolean = true,
    val vibration: Boolean = true,
    val snoozeMinutes: Int = 10,
    val autoStopMinutes: Int = 15,
    val smartWake: Boolean = false,
    val dawnMode: Boolean = false,
    val questEnabled: Boolean = false,
    val questDifficulty: AlarmQuestDifficulty = AlarmQuestDifficulty.EASY
)

@Immutable
data class CityItem(
    val id: String,
    val city: String,
    val country: String,
    val zoneId: String,
    val lat: Double,
    val lon: Double,
    val isFavorite: Boolean = false,
    val hasVerifiedCoordinates: Boolean = true
) {
    val displayName: String
        get() = if (hasVerifiedCoordinates) city else zoneId
}

@Immutable
data class TimerItem(
    val id: Long,
    val name: String,
    val totalSeconds: Int,
    val remainingSeconds: Int,
    val running: Boolean,
    val endElapsedMs: Long? = null,
    val deadlineEpochMs: Long? = null,
    val firedDeadlineEpochMs: Long? = null
)

@Immutable
data class TimerHistoryItem(
    val id: Long,
    val name: String,
    val totalSeconds: Int,
    val completedLabel: String
)

@Immutable
data class StopwatchSessionRecord(
    val id: Long,
    val totalMs: Long,
    val lapCount: Int,
    val savedAtEpochMs: Long,
    val label: String
)

@Immutable
data class PlatformDeliveryStatus(
    val notificationsGranted: Boolean = true,
    val needsNotificationPermissionRequest: Boolean = false,
    val exactAlarmsAllowed: Boolean = true,
    val sdkSupportsExactAlarmSetting: Boolean = false,
    val fullScreenIntentAllowed: Boolean = true,
    val alarmChannelBlocked: Boolean = false,
    val alarmChannelLowImportance: Boolean = false
)

@Immutable
data class StopwatchLap(
    val index: Int,
    val splitMs: Long,
    val totalMs: Long
)

@Immutable
data class StopwatchState(
    val running: Boolean = false,
    val accumulatedMs: Long = 0L,
    val startElapsedMs: Long = 0L,
    val laps: List<StopwatchLap> = emptyList()
)

enum class WakeStatusKey {
    PROVISIONAL_NOT_PERSONALIZED,
    PARTIALLY_PERSONALIZED,
    HIGH_PERSONALIZATION_REQUIRES_EXTERNAL_VALIDATION
}

@Immutable
data class WakeUiState(
    val targetTime: String = "--:--",
    val windowStart: String = "07:30",
    val windowEnd: String = "08:30",
    val hasPhaseAnchor: Boolean = false,
    val phaseOriginAtEpochMs: Long? = null,
    val ediCoveragePercent: Int = 0,
    val psgConnected: Boolean = false,
    val bedMinutesOfDay: Int = 23 * 60,
    val lastActivityOffsetMin: Int = 0,
    val useLastActivityObservation: Boolean = false,
    val windowStartMinutesOfDay: Int = 7 * 60 + 30,
    val windowEndMinutesOfDay: Int = 8 * 60 + 30,
    val minSleepHours: Double = 8.0,
    val targetSleepHours: Double = 9.0,
    val tauWakeHours: Double = 18.2,
    val tauSleepHours: Double = 4.2,
    val latencyMeanMinutes: Double = 10.0,
    val latencySdMinutes: Double = 8.0,
    val simulationSamples: Int = 3000,
    val allowPopulationPriorAlignment: Boolean = false,
    val useModelledRoomLight: Boolean = false,
    val timezone: String = java.util.TimeZone.getDefault().id,
    val addressLabel: String = "",
    val observerLocationConfirmed: Boolean = false,
    val latitudeDeg: Double = 55.684391,
    val longitudeDeg: Double = 37.678478,
    val floorIndex: Int = 7,
    val roomWidthM: Double = 4.5,
    val roomDepthM: Double = 8.2,
    val roomHeightM: Double = 2.65,
    val windowAzimuthDeg: Double = 315.0,
    val windowWidthM: Double = 1.8,
    val windowHeightM: Double = 1.4,
    val windowSillHeightM: Double = 0.9,
    val windowTransmittance: Double = 0.65,
    val bedDistanceFromWindowM: Double = 7.0,
    val observerGroundElevationM: Double = 0.0,
    val floorToFloorM: Double = 2.65,
    val windowHeightAboveGroundM: Double = 17.5,
    val windowOffsetEastM: Double = 0.0,
    val windowOffsetNorthM: Double = 0.0,
    val reflectanceWalls: Double = 0.6,
    val reflectanceFloor: Double = 0.25,
    val reflectanceCeiling: Double = 0.8,
    val reflectanceWindowWall: Double = 0.6,
    val windowOpenAreaFraction: Double = 1.0,
    val bedLateralOffsetM: Double = 0.0,
    val bedRotationDeg: Double = 0.0,
    val headOffsetFromCenterM: Double = 0.65,
    val headEndSign: Double = 1.0,
    val eyeHeightAboveFloorM: Double = 0.75,
    val eyePlaneAzimuthDeg: Double? = null,
    val eyePlaneElevationDeg: Double = 90.0,
    val cieSkyType: Int = 16,
    val isComputing: Boolean = false,
    val errorMessage: String? = null,
    val errorUiText: UiText? = null,
    val selectedCandidateEpochMs: Long? = null,
    val recommendation: com.example.domain.wake.WakeRecommendation? = null,
    val loggedSessions: List<com.example.domain.wake.ModelSleepSession> = emptyList()
) {
    val statusKey: WakeStatusKey
        get() = when (recommendation?.meta?.recommendationStatus) {
            "high_personalization_requires_external_validation" -> WakeStatusKey.HIGH_PERSONALIZATION_REQUIRES_EXTERNAL_VALIDATION
            "partially_personalized" -> WakeStatusKey.PARTIALLY_PERSONALIZED
            else -> WakeStatusKey.PROVISIONAL_NOT_PERSONALIZED
        }
}

@Immutable
data class SleepSession(
    val id: String,
    val dateLabel: String,
    val startTime: String,
    val endTime: String,
    val durationLabel: String,
    val heightFraction: Float,
    val dayShort: String,
    val sourceLabel: String
)

@Immutable
data class WidgetInstanceConfig(
    val id: String,
    val family: WidgetFamily,
    val title: String,
    val size: WidgetSize,
    val style: ClockStyle,
    val opacityPercent: Int = 100,
    val showSecondaryField: Boolean = true,
    val paletteId: WidgetPaletteId = WidgetPaletteId.MIDNIGHT_PLUM
)

@Immutable
data class NotificationItem(
    val id: Long,
    val title: String,
    val message: String,
    val timeLabel: String,
    val unread: Boolean,
    val category: NotificationCategory,
    val targetRoute: AppRoute
)

@Immutable
data class AppPreferences(
    val paletteId: ThemePaletteId = ThemePaletteId.MIDNIGHT_PLUM,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = false,
    val screenCornerRadiusDp: Int = 28,
    val cardScale: Float = 1f,
    val timeScale: Float = 1f,
    val surfaceOpacityPercent: Int = 100,
    val reduceMotion: Boolean = false,
    val hapticsEnabled: Boolean = true,
    val clockFormat: ClockFormat = ClockFormat.H12,
    val showSeconds: Boolean = false,
    val showDate: Boolean = true,
    val globalClockStyle: ClockStyle = ClockStyle.DIGITAL,
    val analogDial: AnalogDial = AnalogDial.CLASSIC,
    val smoothSecondHand: Boolean = true,
    val firstWeekdayMonday: Boolean = true,
    val showNavLabels: Boolean = true,
    val homeScreenTab: PrimaryTab = PrimaryTab.ALARMS,
    val worldClockDefaultMode: WorldMode = WorldMode.COMBINED,
    val visibleTabs: Set<PrimaryTab> = PrimaryTab.entries.toSet(),
    val appOfflineMode: Boolean = true,
    val dataSaver: Boolean = false,
    val weatherSourceEnabled: Boolean = false,
    val calendarOptIn: Boolean = false,
    val homeAssistantOptIn: Boolean = false,
    val homeAssistantUrl: String = "",
    val locationOptIn: Boolean = false,
    val defaultAlarmSound: String = SYSTEM_DEFAULT_ALARM_SOUND,
    val defaultSnoozeMinutes: Int = 8,
    val defaultAutoStopMinutes: Int = 15,
    val defaultAlarmFade: Boolean = true,
    val defaultAlarmVibration: Boolean = true,
    val timerKeepScreenOn: Boolean = true,
    val timerSoundName: String = SYSTEM_DEFAULT_ALARM_SOUND,
    val showAlarmLabel: Boolean = true,
    val showAlarmRepeatDays: Boolean = true
)

sealed interface DownMenuRoute {
    val detent: DownMenuDetent

    data object AlarmEditor : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.EXPANDED
    }

    data object SoundPicker : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.SMALL
    }

    data object SnoozePicker : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.SMALL
    }

    data object AutoStopPicker : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.SMALL
    }

    data class AlarmContext(val alarmId: Long) : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.SMALL
    }

    data class AlarmDeleteConfirm(val alarmId: Long) : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.SMALL
    }

    data class CityDetail(val cityId: String) : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.MEDIUM
    }

    data object AddCity : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.MEDIUM
    }

    data object TimerEditor : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.SMALL
    }

    data class WidgetConfigurator(val widgetId: String) : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.MEDIUM
    }

    data object WakeConfig : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.EXPANDED
    }

    data object LogSleepSession : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.MEDIUM
    }

    data class HaEntityPicker(val role: com.example.data.integrations.HaEntityRole) : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.EXPANDED
    }

    data class HaSleepSignalPicker(val kind: com.example.data.integrations.HaSleepSignalKind) : DownMenuRoute {
        override val detent: DownMenuDetent = DownMenuDetent.EXPANDED
    }
}
