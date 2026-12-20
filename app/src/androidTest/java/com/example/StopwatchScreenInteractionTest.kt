package com.example

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import com.example.design.DaylightClockTheme
import com.example.domain.StopwatchState
import com.example.domain.WindowWidthClass
import com.example.feature.stopwatch.StopwatchScreen
import org.junit.Rule
import org.junit.Test

class StopwatchScreenInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stoppedElapsedSessionDoesNotExposeSaveAction() {
        composeRule.setContent {
            DaylightClockTheme {
                StopwatchScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    stopwatch = StopwatchState(accumulatedMs = 1_250L),
                    displayMs = 1_250L,
                    onToggle = {},
                    onLap = {},
                    onReset = {}
                )
            }
        }

        composeRule.onAllNodesWithTag("sw_save_button").assertCountEquals(0)
    }

    @Test
    fun saveActionIsNotShownWhileStopwatchIsRunning() {
        composeRule.setContent {
            DaylightClockTheme {
                StopwatchScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    stopwatch = StopwatchState(running = true, startElapsedMs = 1L),
                    displayMs = 1_250L,
                    onToggle = {},
                    onLap = {},
                    onReset = {}
                )
            }
        }

        composeRule.onAllNodesWithTag("sw_save_button").assertCountEquals(0)
    }
}
