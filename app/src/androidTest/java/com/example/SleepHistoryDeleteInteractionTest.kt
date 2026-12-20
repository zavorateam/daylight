package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.design.DaylightClockTheme
import com.example.domain.wake.ModelSleepSession
import com.example.feature.wake.SleepHistoryScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SleepHistoryDeleteInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun deletingSleepSessionRequiresExplicitConfirmation() {
        var deletedNightId: String? = null
        composeRule.setContent {
            DaylightClockTheme {
                SleepHistoryScreen(
                    sessions = listOf(
                        ModelSleepSession(
                            bedEntryEpochMs = 1_000_000L,
                            wakeEpochMs = 29_800_000L,
                            source = "manual_session",
                            nightId = "night-test"
                        )
                    ),
                    timezone = "UTC",
                    historyCoverageDays = 1.0,
                    onAddSession = {},
                    onDeleteSession = { deletedNightId = it },
                    onBackToWake = {}
                )
            }
        }

        composeRule.onNodeWithTag("sleep_delete_night-test").performClick()
        composeRule.onNodeWithTag("sleep_delete_confirm_button").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(null, deletedNightId) }

        composeRule.onNodeWithTag("sleep_delete_confirm_button").performClick()
        composeRule.runOnIdle { assertEquals("night-test", deletedNightId) }
    }
}
