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

enum class HaEntityRole(val preferredDomains: List<String>) {
    LIGHT_SENSOR(listOf("sensor")),
    SLEEP_SENSOR(listOf("binary_sensor", "sensor")),
    WAKE_LIGHT(listOf("light")),
    ROUTINE_SWITCH(listOf("switch", "script", "scene", "automation"))
}

@Immutable
data class HomeAssistantEntitySummary(
    val entityId: String,
    val friendlyName: String,
    val domain: String,
    val state: String,
    val unit: String? = null,
    val deviceClass: String? = null
) {
    val formattedState: String
        get() = if (!unit.isNullOrBlank() && state.isNotBlank() && state != "unknown" && state != "unavailable") {
            "$state $unit"
        } else {
            state
        }

    val numericStateOrNull: Double?
        get() = state.replace(',', '.').toDoubleOrNull()
}

@Immutable
data class HomeAssistantBindings(
    val lightSensorEntityId: String? = null,
    val sleepSensorEntityId: String? = null,
    val wakeLightEntityId: String? = null,
    val routineSwitchEntityId: String? = null
) {
    fun get(role: HaEntityRole): String? = when (role) {
        HaEntityRole.LIGHT_SENSOR -> lightSensorEntityId
        HaEntityRole.SLEEP_SENSOR -> sleepSensorEntityId
        HaEntityRole.WAKE_LIGHT -> wakeLightEntityId
        HaEntityRole.ROUTINE_SWITCH -> routineSwitchEntityId
    }

    fun withRole(role: HaEntityRole, entityId: String?): HomeAssistantBindings {
        val clean = entityId?.takeIf { it.isNotBlank() }
        return when (role) {
            HaEntityRole.LIGHT_SENSOR -> copy(lightSensorEntityId = clean)
            HaEntityRole.SLEEP_SENSOR -> copy(sleepSensorEntityId = clean)
            HaEntityRole.WAKE_LIGHT -> copy(wakeLightEntityId = clean)
            HaEntityRole.ROUTINE_SWITCH -> copy(routineSwitchEntityId = clean)
        }
    }
}

@Immutable
data class HomeAssistantIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val hasStoredToken: Boolean = false,
    val keystoreAvailable: Boolean = true,
    val serverMessage: String? = null,
    val entityCount: Int? = null,
    val entities: List<HomeAssistantEntitySummary> = emptyList(),
    val bindings: HomeAssistantBindings = HomeAssistantBindings(),
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
) {
    fun boundEntity(role: HaEntityRole): HomeAssistantEntitySummary? {
        val id = bindings.get(role) ?: return null
        return entities.firstOrNull { it.entityId == id }
    }
}

@Immutable
data class IntegrationsUiState(
    val calendar: CalendarIntegrationStatus = CalendarIntegrationStatus(),
    val location: LocationIntegrationStatus = LocationIntegrationStatus(),
    val weather: WeatherIntegrationStatus = WeatherIntegrationStatus(),
    val homeAssistant: HomeAssistantIntegrationStatus = HomeAssistantIntegrationStatus()
)
