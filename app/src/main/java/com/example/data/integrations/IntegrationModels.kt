package com.example.data.integrations

import androidx.compose.runtime.Immutable

enum class IntegrationState {
    DISABLED,
    PERMISSION_REQUIRED,
    OFFLINE_BLOCKED,
    CONNECTING,
    CONNECTED,
    ERROR
}

@Immutable
data class CalendarSummary(
    val id: Long,
    val displayName: String,
    val accountName: String
)

@Immutable
data class UpcomingCalendarEvent(
    val id: Long,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val calendarName: String
)

@Immutable
data class CalendarIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val calendars: List<CalendarSummary> = emptyList(),
    val upcomingEvents: List<UpcomingCalendarEvent> = emptyList(),
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
)

@Immutable
data class LocationIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val isManualOverride: Boolean = false,
    val provider: String? = null,
    val lastUpdateEpochMs: Long? = null,
    val errorDetail: String? = null
)

@Immutable
data class WeatherIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val temperatureC: Double? = null,
    val weatherCode: Int? = null,
    val windKmh: Double? = null,
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
)

@Immutable
data class HomeAssistantIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val hasStoredToken: Boolean = false,
    val keystoreAvailable: Boolean = true,
    val serverMessage: String? = null,
    val entityCount: Int? = null,
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
)

@Immutable
data class IntegrationsUiState(
    val calendar: CalendarIntegrationStatus = CalendarIntegrationStatus(),
    val location: LocationIntegrationStatus = LocationIntegrationStatus(),
    val weather: WeatherIntegrationStatus = WeatherIntegrationStatus(),
    val homeAssistant: HomeAssistantIntegrationStatus = HomeAssistantIntegrationStatus()
)
