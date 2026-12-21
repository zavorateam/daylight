package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.design.DaylightClockTheme
import com.example.domain.AlarmItem
import com.example.domain.ClockFormat
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.domain.StopwatchState
import com.example.domain.WindowWidthClass
import com.example.feature.alarms.AlarmScreen
import com.example.feature.stopwatch.StopwatchCardVisualState
import com.example.feature.stopwatch.StopwatchCardVisualStateKey
import com.example.feature.stopwatch.StopwatchScreen
import com.example.feature.timers.TimersScreen
import com.example.feature.wake.SleepHistoryScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UnifiedAddCardsAndStopwatchStateRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun alarmScreen_showsTwoAddCardsWhenWakeCardEnabled_andHidesWakeCardWhenDisabled() {
        var showWake by mutableStateOf(true)
        var wakeClicked = false
        var addClicked = false

        composeRule.setContent {
            DaylightClockTheme {
                AlarmScreen(
                    alarms = emptyList(),
                    clockFormat = ClockFormat.H24,
                    showWakeUpCard = showWake,
                    onToggleAlarm = { _, _ -> },
                    onOpenEditor = {},
                    onOpenContextMenu = {},
                    onNewAlarm = { addClicked = true },
                    onOpenWake = { wakeClicked = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alarm_open_wake_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("alarm_add_button").assertIsDisplayed().performClick()
        assertTrue(wakeClicked)
        assertTrue(addClicked)

        showWake = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alarm_open_wake_button").assertDoesNotExist()
        composeRule.onNodeWithTag("alarm_add_button").assertIsDisplayed()
    }

    @Test
    fun alarmScreen_rendersAddCardsAlongsideExistingAlarms() {
        val sample = AlarmItem(
            id = 1L,
            hour24 = 7,
            minute = 15,
            label = "Morning",
            repeatDays = setOf(1, 2, 3, 4, 5),
            enabled = true,
            soundName = SYSTEM_DEFAULT_ALARM_SOUND,
            volume = 70,
            fadeIn = true,
            vibration = true,
            snoozeMinutes = 8,
            autoStopMinutes = 15,
            smartWake = false
        )
        composeRule.setContent {
            DaylightClockTheme {
                AlarmScreen(
                    alarms = listOf(sample),
                    clockFormat = ClockFormat.H24,
                    showWakeUpCard = true,
                    onToggleAlarm = { _, _ -> },
                    onOpenEditor = {},
                    onOpenContextMenu = {},
                    onNewAlarm = {},
                    onOpenWake = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alarm_card_1").assertIsDisplayed()
        composeRule.onNodeWithTag("alarm_open_wake_button").assertIsDisplayed()
        composeRule.onNodeWithTag("alarm_add_button").assertIsDisplayed()
    }

    @Test
    fun timersScreen_usesAddCardAndInvokesCallback() {
        var timerAdd = false
        composeRule.setContent {
            DaylightClockTheme {
                TimersScreen(
                    timers = emptyList(),
                    onToggleTimer = {},
                    onResetTimer = {},
                    onDeleteTimer = {},
                    onOpenEditor = { timerAdd = true },
                    onAddPreset = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("timer_add_tile").assertIsDisplayed().performClick()
        assertTrue(timerAdd)
    }

    @Test
    fun sleepHistoryScreen_usesAddCardAndInvokesCallback() {
        var sleepAdd = false
        composeRule.setContent {
            DaylightClockTheme {
                SleepHistoryScreen(
                    sessions = emptyList(),
                    timezone = "UTC",
                    historyCoverageDays = 0.0,
                    onAddSession = { sleepAdd = true },
                    onDeleteSession = {},
                    onBackToWake = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sleep_add_session_button").assertIsDisplayed().performClick()
        assertTrue(sleepAdd)
    }

    @Test
    fun stopwatchMainCard_transitionsBetweenThreeVisualStates() {
        var running by mutableStateOf(false)
        var displayMs by mutableLongStateOf(0L)

        composeRule.setContent {
            DaylightClockTheme(reduceMotion = true) {
                StopwatchScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    stopwatch = StopwatchState(running = running, accumulatedMs = displayMs),
                    displayMs = displayMs,
                    onToggle = {},
                    onLap = {},
                    onReset = {}
                )
            }
        }
        composeRule.waitForIdle()

        fun hasBorderModifier(): Boolean {
            val node = composeRule.onNodeWithTag("stopwatch_main_card").fetchSemanticsNode()
            return node.layoutInfo.getModifierInfo().any {
                it.modifier::class.java.simpleName.contains("Border", ignoreCase = true)
            }
        }

        // State 1: stopped at zero -> no background, no border
        composeRule.onNodeWithTag("stopwatch_main_card").assert(
            SemanticsMatcher.expectValue(StopwatchCardVisualStateKey, StopwatchCardVisualState.IDLE_ZERO)
        )
        assertFalse(hasBorderModifier())

        // State 3: running -> background + border
        running = true
        displayMs = 4_250L
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stopwatch_main_card").assert(
            SemanticsMatcher.expectValue(StopwatchCardVisualStateKey, StopwatchCardVisualState.RUNNING)
        )
        assertTrue(hasBorderModifier())

        // State 2: stopped & non-zero -> background only, no border
        running = false
        displayMs = 4_250L
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stopwatch_main_card").assert(
            SemanticsMatcher.expectValue(StopwatchCardVisualStateKey, StopwatchCardVisualState.PAUSED_NONZERO)
        )
        assertFalse(hasBorderModifier())

        // Reset back to zero -> State 1 again
        displayMs = 0L
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stopwatch_main_card").assert(
            SemanticsMatcher.expectValue(StopwatchCardVisualStateKey, StopwatchCardVisualState.IDLE_ZERO)
        )
        assertFalse(hasBorderModifier())
    }

    @Test
    fun migration9To10_addsShowWakeUpAlarmCardWithDefaultTrue() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbName = "migration_9_10_test.db"
        context.deleteDatabase(dbName)
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(9) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS preferences (
                            id INTEGER NOT NULL PRIMARY KEY,
                            homeScreenTab TEXT NOT NULL,
                            worldClockDefaultMode TEXT NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL("INSERT INTO preferences (id, homeScreenTab, worldClockDefaultMode) VALUES (1, 'ALARMS', 'LIST')")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        DaylightDatabase.MIGRATION_9_10.migrate(rawDb)
        rawDb.query("SELECT id, showWakeUpAlarmCard FROM preferences WHERE id = 1").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(1))
        }
        helper.close()
        context.deleteDatabase(dbName)
    }
}
