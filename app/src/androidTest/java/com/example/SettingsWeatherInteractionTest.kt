package com.example

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.example.data.integrations.IntegrationState
import com.example.data.integrations.CalendarIntegrationStatus
import com.example.data.integrations.LocationIntegrationStatus
import com.example.data.integrations.IntegrationsUiState
import com.example.data.integrations.WeatherIntegrationStatus
import com.example.design.DaylightClockTheme
import com.example.domain.AppPreferences
import com.example.domain.PlatformDeliveryStatus
import com.example.domain.PrimaryTab
import com.example.domain.SettingsSection
import com.example.domain.WindowWidthClass
import com.example.feature.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SettingsWeatherInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun weatherSyncCannotBeTappedWhileRequestIsConnecting() {
        var refreshCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = SettingsSection.CONNECTIVITY,
                    preferences = AppPreferences(weatherSourceEnabled = true),
                    deliveryStatus = PlatformDeliveryStatus(),
                    integrations = IntegrationsUiState(
                        weather = WeatherIntegrationStatus(state = IntegrationState.CONNECTING)
                    ),
                    onRequestNotifications = {},
                    onOpenNotificationSettings = {},
                    onOpenExactAlarmSettings = {},
                    onRequestCalendarPermission = {},
                    onRefreshCalendar = {},
                    onRequestLocationPermission = {},
                    onRefreshLocation = {},
                    onSetManualLocation = { _, _ -> },
                    onRefreshWeather = { refreshCalls++ },
                    onConnectHealthConnect = {},
                    onRefreshHealthConnect = {},
                    onSaveHomeAssistantToken = { true },
                    onClearHomeAssistantToken = { true },
                    onTestHomeAssistant = {},
                    onOpenHaSleepSignalPicker = {},
                    onSelectSection = {},
                    onUpdatePreferences = {},
                    onToggleTabVisibility = { _: PrimaryTab -> },
                    onExportData = {},
                    onClearHistory = {},
                    onBack = {}
                )
            }
        }

        val syncButton = composeRule.onNodeWithTag("integration_weather_sync")
        syncButton.assertIsNotEnabled()
        syncButton.performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(0, refreshCalls) }
    }

    @Test
    fun calendarAndLocationRefreshCannotBeSubmittedWhileConnecting() {
        var calendarCalls = 0
        var locationCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = SettingsSection.CONNECTIVITY,
                    preferences = AppPreferences(calendarOptIn = true, locationOptIn = true),
                    deliveryStatus = PlatformDeliveryStatus(),
                    integrations = IntegrationsUiState(
                        calendar = CalendarIntegrationStatus(state = IntegrationState.CONNECTING),
                        location = LocationIntegrationStatus(state = IntegrationState.CONNECTING)
                    ),
                    onRequestNotifications = {},
                    onOpenNotificationSettings = {},
                    onOpenExactAlarmSettings = {},
                    onRequestCalendarPermission = {},
                    onRefreshCalendar = { calendarCalls++ },
                    onRequestLocationPermission = {},
                    onRefreshLocation = { locationCalls++ },
                    onSetManualLocation = { _, _ -> locationCalls++ },
                    onRefreshWeather = {},
                    onConnectHealthConnect = {},
                    onRefreshHealthConnect = {},
                    onSaveHomeAssistantToken = { true },
                    onClearHomeAssistantToken = { true },
                    onTestHomeAssistant = {},
                    onOpenHaSleepSignalPicker = {},
                    onSelectSection = {},
                    onUpdatePreferences = {},
                    onToggleTabVisibility = { _: PrimaryTab -> },
                    onExportData = {},
                    onClearHistory = {},
                    onBack = {}
                )
            }
        }

        val calendar = composeRule.onNodeWithTag("integration_calendar_sync")
        val location = composeRule.onNodeWithTag("integration_location_refresh")
        calendar.assertIsNotEnabled()
        location.assertIsNotEnabled()
        calendar.performTouchInput { click() }
        location.performTouchInput { click() }
        composeRule.runOnIdle {
            assertEquals(0, calendarCalls)
            assertEquals(0, locationCalls)
        }
    }

    @Test
    fun clearingHistoryRequiresExplicitConfirmation() {
        var clearCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = SettingsSection.PRIVACY,
                    preferences = AppPreferences(),
                    deliveryStatus = PlatformDeliveryStatus(),
                    onRequestNotifications = {},
                    onOpenNotificationSettings = {},
                    onOpenExactAlarmSettings = {},
                    onRequestCalendarPermission = {},
                    onRefreshCalendar = {},
                    onRequestLocationPermission = {},
                    onRefreshLocation = {},
                    onSetManualLocation = { _, _ -> },
                    onRefreshWeather = {},
                    onConnectHealthConnect = {},
                    onRefreshHealthConnect = {},
                    onSaveHomeAssistantToken = { true },
                    onClearHomeAssistantToken = { true },
                    onTestHomeAssistant = {},
                    onOpenHaSleepSignalPicker = {},
                    onSelectSection = {},
                    onUpdatePreferences = {},
                    onToggleTabVisibility = { _: PrimaryTab -> },
                    onExportData = {},
                    onClearHistory = { clearCalls++ },
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("privacy_clear_history_button").performTouchInput { click() }
        composeRule.onNodeWithTag("privacy_clear_history_confirm_button").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, clearCalls) }

        composeRule.onNodeWithTag("privacy_clear_history_confirm_button").performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(1, clearCalls) }
    }
}
