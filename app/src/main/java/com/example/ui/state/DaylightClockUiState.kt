package com.example.ui.state

import androidx.compose.runtime.Immutable
import com.example.data.AppReferenceData
import com.example.domain.AlarmDraft
import com.example.domain.AlarmItem
import com.example.platform.AlarmQuestPrompt
import com.example.platform.AlarmQuestStoreStatus
import com.example.domain.AppPreferences
import com.example.domain.AppRoute
import com.example.domain.CityItem
import com.example.domain.ClockStyle
import com.example.domain.DownMenuRoute
import com.example.domain.NotificationFilter
import com.example.domain.NotificationItem
import com.example.domain.PlatformDeliveryStatus
import com.example.domain.SettingsSection
import com.example.domain.SleepSession
import com.example.domain.StopwatchSessionRecord
import com.example.domain.StopwatchState
import com.example.domain.TimerHistoryItem
import com.example.domain.TimerItem
import com.example.domain.UiText
import com.example.domain.WakeUiState
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WorldMode

@Immutable
data class DaylightClockUiState(
    val route: AppRoute = AppRoute.ALARMS,
    val previousRoute: AppRoute = AppRoute.ALARMS,
    val preferences: AppPreferences = AppPreferences(),
    val alarms: List<AlarmItem> = emptyList(),
    val alarmScheduleStatusReady: Boolean = false,
    val alarmDraft: AlarmDraft? = null,
    val ringingAlarm: AlarmItem? = null,
    val ringingStartedAtElapsedMs: Long = 0L,
    val ringingToken: Long = 0L,
    val ringingAudioStatus: com.example.platform.ActiveAlarmAudioStatus = com.example.platform.ActiveAlarmAudioStatus.IDLE,
    val ringingNotificationPosted: Boolean = true,
    val ringingQuestPrompt: AlarmQuestPrompt? = null,
    val ringingQuestStatus: AlarmQuestStoreStatus? = null,
    val ringingQuestFeedbackResId: Int? = null,
    val cities: List<CityItem> = AppReferenceData.cityCatalog,
    val savedCityIds: List<String> = emptyList(),
    val homeCityId: String = "",
    val selectedCityId: String = "",
    val cityClockOverrides: Map<String, ClockStyle> = emptyMap(),
    val worldMode: WorldMode = WorldMode.LIST,
    val globeRotX: Float = 0.42f,
    val globeRotY: Float = -0.65f,
    val globeZoom: Float = 1.0f,
    val globeTimeOffsetMin: Int = 0,
    val nowEpochMs: Long = System.currentTimeMillis(),
    val timers: List<TimerItem> = emptyList(),
    val timerHistory: List<TimerHistoryItem> = emptyList(),
    val finishedTimer: TimerItem? = null,
    val stopwatch: StopwatchState = StopwatchState(),
    val stopwatchDisplayMs: Long = 0L,
    val stopwatchSessions: List<StopwatchSessionRecord> = emptyList(),
    val wake: WakeUiState = WakeUiState(),
    val sleepSessions: List<SleepSession> = emptyList(),
    val settingsSection: SettingsSection = SettingsSection.APPEARANCE,
    val widgets: List<WidgetInstanceConfig> = AppReferenceData.widgetFamilies,
    val notifications: List<NotificationItem> = emptyList(),
    val notificationFilter: NotificationFilter = NotificationFilter.ALL,
    val deliveryStatus: PlatformDeliveryStatus = PlatformDeliveryStatus(),
    val integrations: com.example.data.integrations.IntegrationsUiState = com.example.data.integrations.IntegrationsUiState(),
    val downMenuStack: List<DownMenuRoute> = emptyList(),
    val toast: UiText? = null,
    val toastMessage: String? = null
) {
    val unreadNotificationCount: Int get() = notifications.count { it.unread }
    val savedCities: List<CityItem>
        get() = savedCityIds.mapNotNull { id -> cities.firstOrNull { it.id == id } }
}
