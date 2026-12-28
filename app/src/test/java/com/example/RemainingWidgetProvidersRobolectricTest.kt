package com.example

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Chronometer
import android.widget.ImageView
import android.widget.TextClock
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.domain.AppRoute
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WidgetPaletteId
import com.example.platform.widgets.AlarmWidgetProvider
import com.example.platform.widgets.EXTRA_OPEN_ROUTE
import com.example.platform.widgets.TimerWidgetProvider
import com.example.platform.widgets.StopwatchWidgetProvider
import com.example.platform.widgets.WakeWidgetProvider
import com.example.platform.widgets.WidgetPerInstanceConfig
import com.example.platform.widgets.WidgetSnapshot
import com.example.platform.widgets.WidgetStateStore
import com.example.platform.widgets.WidgetTimeMath
import com.example.platform.widgets.WorldClockWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemainingWidgetProvidersRobolectricTest {

    private lateinit var context: Context
    private lateinit var store: WidgetStateStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("daylight_widgets", Context.MODE_PRIVATE).edit().clear().commit()
        store = WidgetStateStore(context)
    }

    private fun config(id: Int, style: ClockStyle = ClockStyle.DIGITAL, secondary: Boolean = true) {
        store.saveInstanceConfig(
            WidgetPerInstanceConfig(
                appWidgetId = id,
                paletteId = WidgetPaletteId.GRAPHITE,
                style = style,
                showSecondary = secondary
            )
        )
    }

    private fun applied(remoteViews: android.widget.RemoteViews): View = remoteViews.apply(context, null)

    private fun text(root: View, id: Int): String = root.findViewById<TextView>(id).text.toString()

    private fun isChronometerStarted(chronometer: Chronometer): Boolean {
        val started = Chronometer::class.java.getDeclaredField("mStarted")
        started.isAccessible = true
        return started.getBoolean(chronometer)
    }

    private fun assertRoute(root: View, expected: AppRoute) {
        val application = context.applicationContext as Application
        assertTrue("widget root must be clickable", root.performClick())
        val launched = shadowOf(application).getNextStartedActivity()
        assertNotNull("widget click must launch MainActivity", launched)
        assertEquals(MainActivity::class.java.name, launched!!.component?.className)
        assertEquals(expected.name, launched.getStringExtra(EXTRA_OPEN_ROUTE))
    }

    @Test
    fun worldClock_rendersDigitalAnalogHybridAndCityFallbackWithRoute() {
        store.saveSnapshot(
            WidgetSnapshot(homeCityName = "", homeZoneId = "Europe/London", homeOffsetLabel = "UTC+00:00")
        )

        config(101, ClockStyle.DIGITAL, secondary = false)
        val digital = applied(WorldClockWidgetProvider.buildRemoteViews(context, 101))
        assertEquals("Europe/London", text(digital, R.id.widget_world_city))
        assertEquals(View.VISIBLE, digital.findViewById<TextClock>(R.id.widget_world_clock).visibility)
        assertEquals(View.GONE, digital.findViewById<ImageView>(R.id.widget_world_dial).visibility)
        assertEquals(View.GONE, digital.findViewById<View>(R.id.widget_world_subtitle).visibility)
        assertEquals("Europe/London", digital.findViewById<TextClock>(R.id.widget_world_clock).timeZone)
        assertRoute(digital, AppRoute.WORLD)

        config(102, ClockStyle.ANALOG)
        val analog = applied(WorldClockWidgetProvider.buildRemoteViews(context, 102))
        val analogDial = analog.findViewById<ImageView>(R.id.widget_world_dial)
        assertEquals(View.GONE, analog.findViewById<TextClock>(R.id.widget_world_clock).visibility)
        assertEquals(View.VISIBLE, analogDial.visibility)
        assertNotNull(analogDial.drawable)
        assertEquals(View.VISIBLE, analog.findViewById<View>(R.id.widget_world_subtitle).visibility)

        config(103, ClockStyle.HYBRID)
        val hybrid = applied(WorldClockWidgetProvider.buildRemoteViews(context, 103))
        assertEquals(View.VISIBLE, hybrid.findViewById<TextClock>(R.id.widget_world_clock).visibility)
        assertEquals(View.VISIBLE, hybrid.findViewById<ImageView>(R.id.widget_world_dial).visibility)
        assertNotNull(hybrid.findViewById<ImageView>(R.id.widget_world_dial).drawable)
    }

    @Test
    fun alarm_rendersEnabledAndEmptyStatesWithLabelFallbackAndRoute() {
        store.saveSnapshot(
            WidgetSnapshot(nextAlarmTime = "07:15", nextAlarmLabel = "Work", nextAlarmEnabled = true)
        )
        config(201, secondary = true)
        val enabled = applied(AlarmWidgetProvider.buildRemoteViews(context, 201))
        assertEquals("Work", text(enabled, R.id.widget_alarm_label))
        assertEquals("07:15", text(enabled, R.id.widget_alarm_time))
        assertEquals(context.getString(R.string.alarm_enabled), text(enabled, R.id.widget_alarm_status))
        assertEquals(View.VISIBLE, enabled.findViewById<View>(R.id.widget_alarm_status).visibility)
        assertRoute(enabled, AppRoute.ALARMS)

        store.saveSnapshot(WidgetSnapshot(nextAlarmTime = "08:00", nextAlarmEnabled = false))
        config(202, secondary = false)
        val disabled = applied(AlarmWidgetProvider.buildRemoteViews(context, 202))
        assertEquals(context.getString(R.string.nav_alarms), text(disabled, R.id.widget_alarm_label))
        assertEquals(context.getString(R.string.widget_no_alarm_short), text(disabled, R.id.widget_alarm_time))
        assertEquals(context.getString(R.string.alarm_empty), text(disabled, R.id.widget_alarm_status))
        assertEquals(View.GONE, disabled.findViewById<View>(R.id.widget_alarm_status).visibility)

        store.saveSnapshot(WidgetSnapshot(nextAlarmTime = "  ", nextAlarmEnabled = true))
        val blankTime = applied(AlarmWidgetProvider.buildRemoteViews(context, 203))
        assertEquals(context.getString(R.string.widget_no_alarm_short), text(blankTime, R.id.widget_alarm_time))
    }

    @Test
    fun timer_rendersRunningPausedIdleAndNameFallbackWithRoute() {
        val now = System.currentTimeMillis()
        store.saveSnapshot(
            WidgetSnapshot(
                timerName = "Tea",
                timerRunning = true,
                timerDeadlineEpochMs = now + 120_000L,
                timerRemainingSec = 120
            )
        )
        config(301, secondary = true)
        val running = applied(TimerWidgetProvider.buildRemoteViews(context, 301))
        val runningChronometer = running.findViewById<Chronometer>(R.id.widget_timer_chronometer)
        assertEquals("Tea", text(running, R.id.widget_timer_label))
        assertEquals(View.VISIBLE, runningChronometer.visibility)
        assertEquals(View.GONE, running.findViewById<View>(R.id.widget_timer_static).visibility)
        assertTrue(isChronometerStarted(runningChronometer))
        assertTrue(runningChronometer.isCountDown)
        val expectedBase = WidgetTimeMath.timerChronometerBaseElapsed(
            deadlineEpochMs = now + 120_000L,
            nowWallEpochMs = now,
            nowElapsedRealtimeMs = SystemClock.elapsedRealtime()
        )
        assertTrue(kotlin.math.abs(runningChronometer.base - expectedBase) <= 1_000L)
        assertEquals(context.getString(R.string.widget_state_running), text(running, R.id.widget_timer_state))
        assertRoute(running, AppRoute.TIMERS)

        store.saveSnapshot(
            WidgetSnapshot(timerRunning = false, timerRemainingSec = 65)
        )
        config(302, secondary = false)
        val paused = applied(TimerWidgetProvider.buildRemoteViews(context, 302))
        assertEquals(context.getString(R.string.nav_timers), text(paused, R.id.widget_timer_label))
        assertEquals(View.GONE, paused.findViewById<View>(R.id.widget_timer_chronometer).visibility)
        assertEquals(View.VISIBLE, paused.findViewById<View>(R.id.widget_timer_static).visibility)
        assertEquals("01:05", text(paused, R.id.widget_timer_static))
        assertEquals(context.getString(R.string.widget_state_paused), text(paused, R.id.widget_timer_state))
        assertEquals(View.GONE, paused.findViewById<View>(R.id.widget_timer_state).visibility)

        store.saveSnapshot(WidgetSnapshot(timerRemainingSec = 0))
        val idle = applied(TimerWidgetProvider.buildRemoteViews(context, 303))
        assertEquals("00:00", text(idle, R.id.widget_timer_static))
        assertEquals(context.getString(R.string.widget_state_idle), text(idle, R.id.widget_timer_state))

        store.saveSnapshot(
            WidgetSnapshot(timerRunning = true, timerDeadlineEpochMs = now - 1_000L, timerRemainingSec = 9)
        )
        val expired = applied(TimerWidgetProvider.buildRemoteViews(context, 304))
        assertEquals(View.GONE, expired.findViewById<View>(R.id.widget_timer_chronometer).visibility)
        assertEquals(View.VISIBLE, expired.findViewById<View>(R.id.widget_timer_static).visibility)
        assertEquals("00:09", text(expired, R.id.widget_timer_static))

        store.saveSnapshot(WidgetSnapshot(timerRunning = true, timerDeadlineEpochMs = null, timerRemainingSec = 11))
        val missingDeadline = applied(TimerWidgetProvider.buildRemoteViews(context, 305))
        assertEquals(View.GONE, missingDeadline.findViewById<View>(R.id.widget_timer_chronometer).visibility)
        assertEquals("00:11", text(missingDeadline, R.id.widget_timer_static))
    }

    @Test
    fun stopwatch_rendersRunningAndStoppedChronometersLapCountAndRoute() {
        store.saveSnapshot(
            WidgetSnapshot(
                stopwatchRunning = true,
                stopwatchAccumulatedMs = 12_000L,
                // Robolectric's elapsed realtime starts near zero; keep the start
                // positive so the provider exercises the running-time branch.
                stopwatchStartElapsedMs = 1L,
                stopwatchLapCount = 3
            )
        )
        config(401, secondary = true)
        val running = applied(StopwatchWidgetProvider.buildRemoteViews(context, 401))
        val runningChronometer = running.findViewById<Chronometer>(R.id.widget_sw_chronometer)
        assertTrue(isChronometerStarted(runningChronometer))
        assertEquals(
            store.loadSnapshot().stopwatchStartElapsedMs - store.loadSnapshot().stopwatchAccumulatedMs,
            runningChronometer.base
        )
        assertEquals(context.getString(R.string.sw_laps_title, 3), text(running, R.id.widget_sw_meta))
        assertEquals(View.VISIBLE, running.findViewById<View>(R.id.widget_sw_meta).visibility)
        assertRoute(running, AppRoute.STOPWATCH)

        store.saveSnapshot(
            WidgetSnapshot(stopwatchRunning = false, stopwatchAccumulatedMs = 42_000L, stopwatchLapCount = 0)
        )
        config(402, secondary = false)
        val stopped = applied(StopwatchWidgetProvider.buildRemoteViews(context, 402))
        val stoppedChronometer = stopped.findViewById<Chronometer>(R.id.widget_sw_chronometer)
        assertFalse(isChronometerStarted(stoppedChronometer))
        assertEquals(context.getString(R.string.sw_laps_title, 0), text(stopped, R.id.widget_sw_meta))
        assertEquals(View.GONE, stopped.findViewById<View>(R.id.widget_sw_meta).visibility)

        store.saveSnapshot(
            WidgetSnapshot(stopwatchRunning = true, stopwatchAccumulatedMs = 7_000L, stopwatchStartElapsedMs = 0L)
        )
        val runningWithoutStart = applied(StopwatchWidgetProvider.buildRemoteViews(context, 403))
        val fallbackChronometer = runningWithoutStart.findViewById<Chronometer>(R.id.widget_sw_chronometer)
        assertTrue(isChronometerStarted(fallbackChronometer))
        val elapsedBefore = SystemClock.elapsedRealtime()
        val expectedFallbackBase = elapsedBefore - 7_000L
        assertTrue(kotlin.math.abs(fallbackChronometer.base - expectedFallbackBase) <= 1_000L)
    }

    @Test
    fun wake_rendersAllRecognizedStatusesAndHidesUnknownOrDisabledSecondary() {
        val cases = listOf(
            "high_personalization_requires_external_validation" to R.string.wake_status_high,
            "partially_personalized" to R.string.wake_status_partial,
            "provisional_not_personalized" to R.string.wake_status_provisional
        )
        cases.forEachIndexed { index, (token, expectedResource) ->
            store.saveSnapshot(
                WidgetSnapshot(
                    wakeRecommendedTime = "07:30",
                    wakeWindowLabel = "07:15–07:45",
                    wakeStatusLabel = token
                )
            )
            config(501 + index)
            val root = applied(WakeWidgetProvider.buildRemoteViews(context, 501 + index))
            assertEquals("07:30", text(root, R.id.widget_wake_time))
            assertEquals("07:15–07:45", text(root, R.id.widget_wake_window))
            assertEquals(context.getString(expectedResource), text(root, R.id.widget_wake_status))
            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.widget_wake_status).visibility)
            if (index == 0) assertRoute(root, AppRoute.WAKE)
        }

        store.saveSnapshot(WidgetSnapshot(wakeStatusLabel = "unknown"))
        val unknown = applied(WakeWidgetProvider.buildRemoteViews(context, 510))
        assertEquals("", text(unknown, R.id.widget_wake_status))
        assertEquals(View.GONE, unknown.findViewById<View>(R.id.widget_wake_status).visibility)

        store.saveSnapshot(WidgetSnapshot(wakeStatusLabel = "partially_personalized"))
        config(511, secondary = false)
        val hidden = applied(WakeWidgetProvider.buildRemoteViews(context, 511))
        assertEquals(context.getString(R.string.wake_status_partial), text(hidden, R.id.widget_wake_status))
        assertEquals(View.GONE, hidden.findViewById<View>(R.id.widget_wake_status).visibility)
    }

    @Test
    fun eachProviderLifecycleUpdatesInstancesRebuildsOptionsAndDeletesOnlyRequestedConfigs() {
        val manager = AppWidgetManager.getInstance(context)
        store.saveSnapshot(
            WidgetSnapshot(
                homeCityName = "London",
                homeZoneId = "Europe/London",
                homeOffsetLabel = "UTC",
                nextAlarmTime = "06:30",
                nextAlarmLabel = "Alarm",
                nextAlarmEnabled = true,
                timerName = "Timer",
                timerRemainingSec = 60,
                stopwatchLapCount = 2,
                wakeRecommendedTime = "07:00",
                wakeWindowLabel = "06:45–07:15",
                wakeStatusLabel = "partially_personalized"
            )
        )
        val cases = listOf(
            LifecycleCase(WidgetFamily.WORLD, WorldClockWidgetProvider(), WorldClockWidgetProvider::class.java),
            LifecycleCase(WidgetFamily.ALARM, AlarmWidgetProvider(), AlarmWidgetProvider::class.java),
            LifecycleCase(WidgetFamily.TIMER, TimerWidgetProvider(), TimerWidgetProvider::class.java),
            LifecycleCase(WidgetFamily.STOPWATCH, StopwatchWidgetProvider(), StopwatchWidgetProvider::class.java),
            LifecycleCase(WidgetFamily.WAKE, WakeWidgetProvider(), WakeWidgetProvider::class.java)
        )

        cases.forEachIndexed { index, item ->
            val first = 600 + index * 10
            val second = first + 1
            val retained = first + 2
            config(first, style = ClockStyle.ANALOG, secondary = true)
            config(second, style = ClockStyle.DIGITAL, secondary = false)
            config(retained)
            val component = ComponentName(context, item.providerClass)
            shadowOf(manager).bindAppWidgetId(first, component)
            shadowOf(manager).bindAppWidgetId(second, component)
            shadowOf(manager).bindAppWidgetId(retained, component)

            item.provider.onUpdate(context, manager, intArrayOf(first, second))
            val firstView = shadowOf(manager).getViewFor(first)
            val secondView = shadowOf(manager).getViewFor(second)
            assertNotNull("${item.family} first instance update", firstView)
            assertNotNull("${item.family} second instance update", secondView)
            assertEquals(View.VISIBLE, firstView.findViewById<View>(secondaryViewId(item.family)).visibility)
            assertEquals(View.GONE, secondView.findViewById<View>(secondaryViewId(item.family)).visibility)
            if (item.family == WidgetFamily.WORLD) {
                assertEquals(View.VISIBLE, firstView.findViewById<View>(R.id.widget_world_dial).visibility)
                assertEquals(View.GONE, secondView.findViewById<View>(R.id.widget_world_dial).visibility)
            }

            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 180)
            }
            config(first, style = ClockStyle.DIGITAL, secondary = false)
            item.provider.onAppWidgetOptionsChanged(context, manager, first, options)
            val optionsView = shadowOf(manager).getViewFor(first)
            assertNotNull("${item.family} options update", optionsView)
            assertEquals(View.GONE, optionsView.findViewById<View>(secondaryViewId(item.family)).visibility)
            if (item.family == WidgetFamily.WORLD) {
                assertEquals(View.VISIBLE, optionsView.findViewById<View>(R.id.widget_world_clock).visibility)
                assertEquals(View.GONE, optionsView.findViewById<View>(R.id.widget_world_dial).visibility)
            }

            item.provider.onDeleted(context, intArrayOf(first, second))
            val fallbackPalette = when (item.family) {
                WidgetFamily.WORLD -> WidgetPaletteId.OCEAN
                WidgetFamily.ALARM -> WidgetPaletteId.CORAL
                else -> WidgetPaletteId.MIDNIGHT_PLUM
            }
            assertEquals(fallbackPalette, store.loadInstanceConfig(first, item.family).paletteId)
            assertEquals(fallbackPalette, store.loadInstanceConfig(second, item.family).paletteId)
            assertEquals(WidgetPaletteId.GRAPHITE, store.loadInstanceConfig(retained, item.family).paletteId)
        }
    }

    private data class LifecycleCase(
        val family: WidgetFamily,
        val provider: android.appwidget.AppWidgetProvider,
        val providerClass: Class<out android.appwidget.AppWidgetProvider>
    )

    private fun secondaryViewId(family: WidgetFamily): Int = when (family) {
        WidgetFamily.WORLD -> R.id.widget_world_subtitle
        WidgetFamily.ALARM -> R.id.widget_alarm_status
        WidgetFamily.TIMER -> R.id.widget_timer_state
        WidgetFamily.STOPWATCH -> R.id.widget_sw_meta
        WidgetFamily.WAKE -> R.id.widget_wake_status
        else -> error("Excluded widget family: $family")
    }
}
