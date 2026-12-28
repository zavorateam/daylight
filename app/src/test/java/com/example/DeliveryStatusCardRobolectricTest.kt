package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.design.DaylightClockTheme
import com.example.design.DeliveryStatusCard
import com.example.domain.PlatformDeliveryStatus
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeliveryStatusCardRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun blockedAlarmChannelShowsLocalizedExplanationAndAction() {
        var settingsClicks = 0
        render(
            status = PlatformDeliveryStatus(alarmChannelBlocked = true),
            onOpenAlarmChannelSettings = { settingsClicks++ }
        )

        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.delivery_alarm_channel_blocked)
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.delivery_alarm_channel_blocked_note)
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("delivery_open_alarm_channel_settings_button")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, settingsClicks)
    }

    @Test
    fun minLowAlarmChannelShowsFallbackExplanationAndAction() {
        var settingsClicks = 0
        render(
            status = PlatformDeliveryStatus(alarmChannelLowImportance = true),
            onOpenAlarmChannelSettings = { settingsClicks++ }
        )

        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.delivery_alarm_channel_low_importance)
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.delivery_alarm_channel_low_importance_note)
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("delivery_open_alarm_channel_settings_button")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, settingsClicks)
    }

    @Test
    fun fullScreenIntentStatusIsVisibleByDefaultForSettingsAlarmCard() {
        render(status = PlatformDeliveryStatus(fullScreenIntentAllowed = true))

        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.delivery_status_full_screen_title)
        ).assertIsDisplayed()
    }

    private fun render(
        status: PlatformDeliveryStatus,
        onOpenAlarmChannelSettings: () -> Unit = {}
    ) {
        composeRule.setContent {
            DaylightClockTheme {
                DeliveryStatusCard(
                    status = status,
                    onRequestNotifications = {},
                    onOpenNotificationSettings = {},
                    onOpenExactAlarmSettings = {},
                    onOpenAlarmChannelSettings = onOpenAlarmChannelSettings
                )
            }
        }
        composeRule.waitForIdle()
    }
}
