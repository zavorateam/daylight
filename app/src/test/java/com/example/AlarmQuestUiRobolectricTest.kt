package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.design.DaylightClockTheme
import com.example.domain.AlarmItem
import com.example.domain.AlarmDraft
import com.example.domain.AlarmQuestDifficulty
import com.example.domain.AlarmQuestOperation
import com.example.domain.ClockFormat
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.feature.alarms.AlarmRingingOverlay
import com.example.feature.alarms.AlarmEditorSheet
import com.example.platform.AlarmQuestPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmQuestUiRobolectricTest {
    @get:Rule val composeRule = createComposeRule()

    private val alarm = AlarmItem(
        id = 42L, hour24 = 7, minute = 15, label = "Quest alarm", repeatDays = emptySet(),
        enabled = true, soundName = SYSTEM_DEFAULT_ALARM_SOUND, volume = 70, fadeIn = false,
        vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false,
        questEnabled = true, questDifficulty = AlarmQuestDifficulty.EASY
    )

    @Test
    fun questAlarmKeepsStopDisabledUntilSolvedAndSubmitsOnlyEnteredAnswer() {
        var submitted: String? = null
        var stopped = false
        val prompt = AlarmQuestPrompt(
            alarmId = 42L, generationToken = 900L, difficulty = AlarmQuestDifficulty.EASY,
            left = 4, operation = AlarmQuestOperation.ADD, right = 5
        )
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = alarm,
                    clockFormat = ClockFormat.H24,
                    questPrompt = prompt,
                    questGenerationToken = 900L,
                    questSolved = false,
                    onQuestSubmit = { alarmId, token, answer ->
                        assertEquals(42L, alarmId)
                        assertEquals(900L, token)
                        submitted = answer
                    },
                    onSnooze = {},
                    onStop = { stopped = true },
                    elapsedOverrideMsForTest = 0L
                )
            }
        }
        composeRule.onNodeWithTag("ringing_quest_difficulty").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_quest_expression").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_stop_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("ringing_quest_answer").performTextInput("9")
        composeRule.onNodeWithTag("ringing_quest_submit").performClick()
        composeRule.runOnIdle { assertEquals("9", submitted) }
        composeRule.onNodeWithTag("ringing_stop_button").assertIsNotEnabled()
        assertTrue(!stopped)
    }

    @Test
    fun solvedQuestEnablesStopAndRecoveryRequiresSecondAction() {
        var armed by mutableStateOf(false)
        var solved by mutableStateOf(false)
        var confirmed = false
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = alarm,
                    clockFormat = ClockFormat.H24,
                    questPrompt = null,
                    questGenerationToken = 901L,
                    questSolved = solved,
                    questRecoveryArmed = armed,
                    onArmQuestRecovery = { alarmId, token ->
                        assertEquals(42L, alarmId)
                        assertEquals(901L, token)
                        armed = true
                    },
                    onConfirmQuestRecovery = { alarmId, token ->
                        assertEquals(42L, alarmId)
                        assertEquals(901L, token)
                        confirmed = true
                        solved = true
                    },
                    onSnooze = {},
                    onStop = {},
                    elapsedOverrideMsForTest = 0L
                )
            }
        }
        composeRule.onNodeWithTag("ringing_quest_recovery_arm").performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(armed) }
        composeRule.onNodeWithTag("ringing_quest_recovery_confirm").performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertTrue(confirmed) }
        composeRule.onNodeWithTag("ringing_stop_button").assertIsEnabled()
    }

    @Test
    fun nonQuestAlarmRetainsEnabledStopAction() {
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = alarm.copy(questEnabled = false),
                    clockFormat = ClockFormat.H24,
                    onSnooze = {},
                    onStop = {},
                    elapsedOverrideMsForTest = 0L
                )
            }
        }
        composeRule.onNodeWithTag("ringing_stop_button").assertIsEnabled()
    }

    @Test
    fun alarmEditorPersistsPerAlarmDifficulty() {
        var draft by mutableStateOf(AlarmDraft(questEnabled = false))
        composeRule.setContent {
            DaylightClockTheme {
                AlarmEditorSheet(
                    draft = draft,
                    clockFormat = ClockFormat.H24,
                    onUpdateDraft = { transform -> draft = transform(draft) },
                    onOpenSoundPicker = {},
                    onOpenSnoozePicker = {},
                    onOpenAutoStopPicker = {}
                )
            }
        }
        composeRule.onNodeWithTag("alarm_editor_quest_toggle").performScrollTo().performClick()
        composeRule.runOnIdle { assertTrue(draft.questEnabled) }
        composeRule.onNodeWithTag("alarm_editor_quest_hard").performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle {
            assertTrue(draft.questEnabled)
            assertEquals(AlarmQuestDifficulty.HARD, draft.questDifficulty)
        }

    }

    @Test
    fun solvedQuestEnablesStop() {
        var stopped = false
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = alarm,
                    clockFormat = ClockFormat.H24,
                    questSolved = true,
                    onSnooze = {},
                    onStop = {},
                    onStopForGeneration = { alarmId, token ->
                        assertEquals(42L, alarmId)
                        assertEquals(902L, token)
                        stopped = true
                    },
                    questGenerationToken = 902L,
                    elapsedOverrideMsForTest = 0L
                )
            }
        }
        composeRule.onNodeWithTag("ringing_stop_button").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertTrue(stopped) }
    }
}
