package com.example

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import com.example.design.DaylightClockTheme
import com.example.domain.AlarmDraft
import com.example.domain.AlarmItem
import com.example.domain.ClockFormat
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.feature.alarms.AlarmEditorSheet
import com.example.feature.alarms.AlarmCard
import com.example.feature.alarms.AlarmRingingMotion
import com.example.feature.alarms.AlarmRingingOverlay
import com.example.platform.ActiveAlarmAudioStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmRingingUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleAlarm(
        label: String = "Morning Alarm",
        dawnMode: Boolean = false,
        hour24: Int = 7,
        minute: Int = 30
    ) = AlarmItem(
        id = 1L,
        hour24 = hour24,
        minute = minute,
        label = label,
        repeatDays = setOf(1, 2, 3, 4, 5),
        enabled = true,
        soundName = SYSTEM_DEFAULT_ALARM_SOUND,
        volume = 72,
        fadeIn = true,
        vibration = true,
        snoozeMinutes = 10,
        autoStopMinutes = 15,
        smartWake = false,
        dawnMode = dawnMode
    )

    @Test
    fun motion_normalAndDawn_stayBoundedAndHonorReduceMotion() {
        val t0 = AlarmRingingMotion.compute(0L, dawnMode = true, reduceMotion = false)
        val t30 = AlarmRingingMotion.compute(30_000L, dawnMode = true, reduceMotion = false)
        val t60 = AlarmRingingMotion.compute(60_000L, dawnMode = true, reduceMotion = false)
        assertEquals(0f, t0.dawnProgress, 0.001f)
        assertEquals(2f / 3f, t30.dawnProgress, 0.001f)
        assertEquals(1f, t60.dawnProgress, 0.001f)
        assertEquals(1f, AlarmRingingMotion.compute(45_000L, dawnMode = true, reduceMotion = false).dawnProgress, 0.001f)
        assertTrue(t60.glowAlpha > t0.glowAlpha)

        val spread0 = AlarmRingingMotion.compute(0L, dawnMode = false, reduceMotion = false)
        val spread1 = AlarmRingingMotion.compute(1_000L, dawnMode = false, reduceMotion = false)
        val spread2 = AlarmRingingMotion.compute(2_000L, dawnMode = false, reduceMotion = false)
        val spread3 = AlarmRingingMotion.compute(3_000L, dawnMode = false, reduceMotion = false)
        val spread4 = AlarmRingingMotion.compute(4_000L, dawnMode = false, reduceMotion = false)
        assertTrue(spread1.digitScaleY > spread0.digitScaleY)
        assertTrue(spread2.digitScaleY > spread1.digitScaleY)
        assertTrue(spread3.digitScaleY > spread2.digitScaleY)
        assertTrue(spread4.digitScaleY > spread3.digitScaleY)

        for (ms in 0L..10_000L step 250L) {
            val frame = AlarmRingingMotion.compute(ms, dawnMode = false, reduceMotion = false)
            assertTrue(frame.digitScaleY in 1.0f..1.10f)
            assertTrue(frame.digitOffsetYPx in 0f..12f)
        }

        val reduced = AlarmRingingMotion.compute(1_500L, dawnMode = true, reduceMotion = true)
        assertEquals(1.0f, reduced.digitScaleY, 0.0001f)
        assertEquals(0.0f, reduced.digitOffsetYPx, 0.0001f)
    }

    @Test
    fun palette_dawnProgressTransitionsFromDarkNightToWarmMorning() {
        val start = AlarmRingingMotion.resolvePalette(dawnMode = true, dawnProgress = 0f)
        val end = AlarmRingingMotion.resolvePalette(dawnMode = true, dawnProgress = 1f)
        assertTrue(end.topCenter.red > start.topCenter.red)
        assertTrue(end.topCenter.green > start.topCenter.green)
    }

    @Test
    fun ringingOverlay_normalAndDawn_showActionsAndTriggerCallbacks() {
        var snoozed = false
        var stopped = false
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = sampleAlarm(dawnMode = true, label = "Sunrise"),
                    clockFormat = ClockFormat.H24,
                    onSnooze = { snoozed = true },
                    onStop = { stopped = true },
                    elapsedOverrideMsForTest = 15_000L
                )
            }
        }
        composeRule.onNodeWithTag("ringing_overlay_dawn").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_snooze_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("ringing_stop_button").assertIsDisplayed().performClick()
        assertTrue(snoozed)
        assertTrue(stopped)
    }

    @Test
    fun ringingOverlay_h12AndEmptyLabelAndAudioFallback_renderCleanly() {
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = sampleAlarm(label = "", hour24 = 18, minute = 5),
                    clockFormat = ClockFormat.H12,
                    audioStatus = ActiveAlarmAudioStatus.VIBRATING_ONLY,
                    notificationPosted = true,
                    onSnooze = {},
                    onStop = {},
                    elapsedOverrideMsForTest = 2_000L
                )
            }
        }
        composeRule.onNodeWithTag("ringing_overlay_normal").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_period_label").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_delivery_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_snooze_button").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_stop_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ru")
    fun ringingOverlay_audioFailureShowsLocalizedDeliveryUnavailableBadge() {
        composeRule.setContent {
            DaylightClockTheme {
                AlarmRingingOverlay(
                    alarm = sampleAlarm(),
                    clockFormat = ClockFormat.H24,
                    audioStatus = ActiveAlarmAudioStatus.ERROR,
                    notificationPosted = true,
                    onSnooze = {},
                    onStop = {},
                    elapsedOverrideMsForTest = 1_000L
                )
            }
        }

        composeRule.onNodeWithText("Сигнал будильника недоступен").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_delivery_warning").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_snooze_button").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_stop_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ru")
    fun ringingOverlay_russianLocaleLongLabelLargeFont_keepsControlsVisible() {
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.4f)) {
                DaylightClockTheme {
                    AlarmRingingOverlay(
                        alarm = sampleAlarm(
                            dawnMode = true,
                            label = "Очень длинное название утреннего будильника для проверки обрезки текста"
                        ),
                        clockFormat = ClockFormat.H24,
                        onSnooze = {},
                        onStop = {},
                        elapsedOverrideMsForTest = 45_000L
                    )
                }
            }
        }
        composeRule.onNodeWithTag("ringing_overlay_dawn").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_snooze_button").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_stop_button").assertIsDisplayed()
    }

    @Test
    fun alarmEditorSheet_togglesDawnModeInDraft() {
        var draft by mutableStateOf(AlarmDraft(dawnMode = false))
        composeRule.setContent {
            DaylightClockTheme {
                AlarmEditorSheet(
                    draft = draft,
                    clockFormat = ClockFormat.H24,
                    onUpdateDraft = { draft = it(draft) },
                    onOpenSoundPicker = {},
                    onOpenSnoozePicker = {},
                    onOpenAutoStopPicker = {}
                )
            }
        }
        composeRule.onNodeWithTag("alarm_editor_dawn_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(draft.dawnMode)
    }

    @Test
    fun alarmCard_scheduleFailureBadgeRequiresReadyEnabledAndMissingTrigger() {
        var currentAlarm by mutableStateOf(sampleAlarm())
        var ready by mutableStateOf(false)
        composeRule.setContent {
            DaylightClockTheme {
                AlarmCard(
                    alarm = currentAlarm,
                    clockFormat = ClockFormat.H24,
                    cardHeight = 280.dp,
                    showLabel = false,
                    showRepeatDays = false,
                    alarmScheduleStatusReady = ready,
                    onToggle = {},
                    onEdit = {},
                    onOpenMenu = {}
                )
            }
        }

        composeRule.onAllNodesWithTag("alarm_schedule_failed_1").assertCountEquals(0)

        ready = true
        composeRule.waitForIdle()
        // AlarmCard merges descendant semantics into its card-level content description.
        // Inspect the unmerged tree to assert that the warning badge itself is visible.
        composeRule.onNodeWithTag("alarm_schedule_failed_1", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Not scheduled", useUnmergedTree = true).assertIsDisplayed()
        val cardDescription = composeRule.onNodeWithTag("alarm_card_1")
            .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
        assertTrue(cardDescription.contains("Could not schedule this alarm. It remains enabled in your list, but it will not ring until scheduling succeeds."))

        currentAlarm = currentAlarm.copy(enabled = false)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("alarm_schedule_failed_1").assertCountEquals(0)

        currentAlarm = currentAlarm.copy(enabled = true, nextTriggerEpochMs = 1_735_700_000_000L)
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("alarm_schedule_failed_1").assertCountEquals(0)
    }
}
