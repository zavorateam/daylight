package com.example

import com.example.domain.AlarmItem
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.TimerStateCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class Phase2SchedulingUnitTest {

    private fun alarm(
        hour24: Int,
        minute: Int,
        repeatDays: Set<Int> = emptySet(),
        enabled: Boolean = true
    ) = AlarmItem(
        id = 1L,
        hour24 = hour24,
        minute = minute,
        label = "Test",
        repeatDays = repeatDays,
        enabled = enabled,
        soundName = "Aurora",
        volume = 70,
        fadeIn = true,
        vibration = true,
        snoozeMinutes = 10,
        autoStopMinutes = 15,
        smartWake = false
    )

    private fun epochOf(
        zone: TimeZone,
        year: Int,
        month1Based: Int,
        day: Int,
        hour: Int,
        minute: Int,
        second: Int = 0
    ): Long = Calendar.getInstance(zone).apply {
        clear()
        set(year, month1Based - 1, day, hour, minute, second)
    }.timeInMillis

    @Test
    fun disabledAlarmReturnsNull() {
        val tz = TimeZone.getTimeZone("Europe/Moscow")
        val now = epochOf(tz, 2026, 6, 15, 7, 0)
        assertNull(AlarmScheduleCalculator.computeNextTrigger(alarm(8, 0, enabled = false), now, tz))
    }

    @Test
    fun oneShotBeforeNowSchedulesToday() {
        val tz = TimeZone.getTimeZone("Europe/Moscow")
        val now = epochOf(tz, 2026, 6, 15, 7, 0)
        val result = AlarmScheduleCalculator.computeNextTrigger(alarm(8, 30), now, tz)
        assertNotNull(result)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = result!!.triggerEpochMs }
        assertEquals(15, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal.get(Calendar.MINUTE))
        assertFalse(result!!.adjustedForDstGap)
    }

    @Test
    fun oneShotAfterNowSchedulesTomorrow() {
        val tz = TimeZone.getTimeZone("Europe/Moscow")
        val now = epochOf(tz, 2026, 6, 15, 9, 0)
        val result = AlarmScheduleCalculator.computeNextTrigger(alarm(8, 30), now, tz)
        assertNotNull(result)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = result!!.triggerEpochMs }
        assertEquals(16, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal.get(Calendar.MINUTE))
    }

    @Test
    fun repeatingAlarmSkipsToMatchingWeekday() {
        val tz = TimeZone.getTimeZone("Europe/Moscow")
        // 2026-06-15 is Monday (ISO 1). Repeating only Wed/Fri (3, 5).
        val now = epochOf(tz, 2026, 6, 15, 7, 0)
        val result = AlarmScheduleCalculator.computeNextTrigger(alarm(8, 0, repeatDays = setOf(3, 5)), now, tz)
        assertNotNull(result)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = result!!.triggerEpochMs }
        assertEquals(17, cal.get(Calendar.DAY_OF_MONTH)) // Wednesday
    }

    @Test
    fun dstSpringForwardGapShiftsSafely() {
        val ny = TimeZone.getTimeZone("America/New_York")
        // Spring-forward in US 2026: Sunday March 8 at 02:00 -> 03:00
        val now = epochOf(ny, 2026, 3, 8, 1, 30)
        val result = AlarmScheduleCalculator.computeNextTrigger(alarm(2, 30), now, ny)
        assertNotNull(result)
        assertTrue(result!!.adjustedForDstGap)
        assertTrue(result.triggerEpochMs > now)
        val cal = Calendar.getInstance(ny).apply { timeInMillis = result.triggerEpochMs }
        assertEquals(8, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(3, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, cal.get(Calendar.MINUTE))
    }

    @Test
    fun dstFallBackPicksEarliestValidOccurrenceStrictlyAfterNow() {
        val ny = TimeZone.getTimeZone("America/New_York")
        // Fall-back in US 2026: Sunday Nov 1 at 02:00 -> 01:00 (01:30 happens twice!)
        val beforeFirst = epochOf(ny, 2026, 11, 1, 0, 45)
        val firstResult = AlarmScheduleCalculator.computeNextTrigger(alarm(1, 30), beforeFirst, ny)
        assertNotNull(firstResult)
        assertFalse(firstResult!!.adjustedForDstGap)

        // Advance past the first 01:30 EDT by 10 minutes -> must pick the second 01:30 EST (+50 min)
        val betweenBoth = firstResult.triggerEpochMs + 10 * 60_000L
        val secondResult = AlarmScheduleCalculator.computeNextTrigger(alarm(1, 30), betweenBoth, ny)
        assertNotNull(secondResult)
        assertEquals(firstResult.triggerEpochMs + 60 * 60_000L, secondResult!!.triggerEpochMs)
    }

    @Test
    fun timezoneChangeProducesDifferentUtcTrigger() {
        val msk = TimeZone.getTimeZone("Europe/Moscow")
        val ny = TimeZone.getTimeZone("America/New_York")
        val now = epochOf(msk, 2026, 6, 15, 0, 0)
        val rMsk = AlarmScheduleCalculator.computeNextTrigger(alarm(8, 0), now, msk)!!
        val rNy = AlarmScheduleCalculator.computeNextTrigger(alarm(8, 0), now, ny)!!
        // Moscow UTC+3 vs New York UTC-4 in June => 7 hours apart
        assertEquals(7L * 3_600_000L, rNy.triggerEpochMs - rMsk.triggerEpochMs)
    }

    @Test
    fun snoozeTriggerAddsExactMinutes() {
        val now = 1_700_000_000_000L
        assertEquals(now + 10 * 60_000L, AlarmScheduleCalculator.computeSnoozeTrigger(now, 10))
    }

    @Test
    fun timerCompletionIsIdempotent() {
        val deadline = 1_000_000L
        assertTrue(TimerStateCalculator.shouldFireCompletion(true, deadline, null, 1_000_000L))
        assertFalse(TimerStateCalculator.shouldFireCompletion(true, deadline, deadline, 1_000_500L))
        assertFalse(TimerStateCalculator.shouldFireCompletion(true, deadline, null, 999_999L))
        assertFalse(TimerStateCalculator.shouldFireCompletion(false, deadline, null, 1_000_500L))

        assertTrue(TimerStateCalculator.shouldFireBroadcast(deadline, deadline, null, running = true))
        assertFalse(TimerStateCalculator.shouldFireBroadcast(deadline, deadline, deadline, running = true))
        assertFalse(TimerStateCalculator.shouldFireBroadcast(deadline, deadline + 5000L, null, running = true))
        assertFalse(TimerStateCalculator.shouldFireBroadcast(deadline, deadline, null, running = false))
    }
}
