package com.example

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.example.design.DaylightClockTheme
import com.example.feature.wake.LogSleepSessionSheet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LogSleepSessionSheetInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun saveIsDisabledAfterFirstSubmission() {
        var saveCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                LogSleepSessionSheet { _, _, _, _ -> saveCalls++ }
            }
        }

        val save = composeRule.onNodeWithTag("log_sleep_save_button")
        save.performTouchInput { click() }
        save.assertIsNotEnabled()
        save.performTouchInput { click() }

        composeRule.runOnIdle { assertEquals(1, saveCalls) }
    }
}
