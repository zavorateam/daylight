package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.click
import com.example.design.DaylightClockTheme
import com.example.domain.TimerItem
import com.example.feature.timers.TimersScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TimersScreenInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun presetIsDisabledAfterFirstTapUntilCreationCompletes() {
        val isAddingTimer = mutableStateOf(false)
        val addCount = mutableIntStateOf(0)

        composeRule.setContent {
            DaylightClockTheme {
                TimersScreen(
                    timers = emptyList(),
                    onToggleTimer = {},
                    onResetTimer = {},
                    onDeleteTimer = {},
                    onOpenEditor = {},
                    onAddPreset = {
                        addCount.intValue++
                        isAddingTimer.value = true
                    },
                    isAddingTimer = isAddingTimer.value
                )
            }
        }

        val preset = composeRule.onNodeWithTag("timer_preset_300")
        preset.performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(1, addCount.intValue) }

        preset.assertIsNotEnabled()
        preset.performTouchInput { click() }
        composeRule.runOnIdle { assertEquals(1, addCount.intValue) }
    }

    @Test
    fun deletingTimerRequiresExplicitConfirmation() {
        var deleteCalls = 0
        composeRule.setContent {
            DaylightClockTheme {
                TimersScreen(
                    timers = listOf(
                        TimerItem(
                            id = 42L,
                            name = "Tea",
                            totalSeconds = 300,
                            remainingSeconds = 180,
                            running = false
                        )
                    ),
                    onToggleTimer = {},
                    onResetTimer = {},
                    onDeleteTimer = { deleteCalls++ },
                    onOpenEditor = {},
                    onAddPreset = {}
                )
            }
        }

        val startDescription = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.timer_start_named_cd, "Tea")
        composeRule.onNodeWithTag("timer_toggle_42").assert(hasContentDescription(startDescription))
        composeRule.onNodeWithTag("timer_delete_42").performClick()
        composeRule.onNodeWithTag("timer_delete_confirm_button").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(0, deleteCalls) }

        composeRule.onNodeWithTag("timer_delete_confirm_button").performClick()
        composeRule.runOnIdle { assertEquals(1, deleteCalls) }
    }
}
