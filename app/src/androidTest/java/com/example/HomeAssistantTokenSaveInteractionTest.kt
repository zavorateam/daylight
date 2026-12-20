package com.example

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import com.example.data.integrations.HomeAssistantIntegrationStatus
import com.example.data.integrations.IntegrationsUiState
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

class HomeAssistantTokenSaveInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun failedSavePreservesTokenDraftAndKeepsSaveEnabled() {
        var saveCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = SettingsSection.CONNECTIVITY,
                    preferences = AppPreferences(homeAssistantOptIn = true),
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
                    onSaveHomeAssistantToken = { saveCalls++; false },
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

        val tokenField = composeRule.onNodeWithTag("ha_token_input")
        tokenField.performScrollTo()
        tokenField.performTextInput("failed-token-draft")
        composeRule.onNodeWithTag("ha_save_token_button").performScrollTo().performClick()

        assertEquals(
            "failed-token-draft",
            tokenField.fetchSemanticsNode().config[SemanticsProperties.InputText].text
        )
        composeRule.onNodeWithTag("ha_save_token_button").assertIsEnabled()
        composeRule.runOnIdle { assertEquals(1, saveCalls) }
    }

    @Test
    fun successfulSaveMasksAndClearsTokenDraft() {
        var savedToken: String? = null
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = SettingsSection.CONNECTIVITY,
                    preferences = AppPreferences(homeAssistantOptIn = true),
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
                    onSaveHomeAssistantToken = { token -> savedToken = token; true },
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

        val tokenField = composeRule.onNodeWithTag("ha_token_input")
        tokenField.performScrollTo()
        tokenField.performTextInput("successful-token")
        composeRule.onNodeWithTag("ha_save_token_button").performScrollTo().performClick()

        composeRule.runOnIdle { assertEquals("successful-token", savedToken) }
        composeRule.onNodeWithTag("ha_save_token_button").assertIsNotEnabled()
    }

    @Test
    fun failedClearRetainsStoredTokenAffordanceAndMaskedValue() {
        var clearCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = SettingsSection.CONNECTIVITY,
                    preferences = AppPreferences(homeAssistantOptIn = true),
                    deliveryStatus = PlatformDeliveryStatus(),
                    integrations = IntegrationsUiState(
                        homeAssistant = HomeAssistantIntegrationStatus(hasStoredToken = true)
                    ),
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
                    onClearHomeAssistantToken = { clearCalls++; false },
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

        val tokenField = composeRule.onNodeWithTag("ha_token_input")
        tokenField.performScrollTo()
        assertEquals(
            "••••••••••••",
            tokenField.fetchSemanticsNode().config[SemanticsProperties.InputText].text
        )
        composeRule.onNodeWithTag("ha_delete_token_button").performScrollTo().performClick()

        assertEquals(
            "••••••••••••",
            tokenField.fetchSemanticsNode().config[SemanticsProperties.InputText].text
        )
        composeRule.onNodeWithTag("ha_delete_token_button").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(1, clearCalls) }
    }
}
