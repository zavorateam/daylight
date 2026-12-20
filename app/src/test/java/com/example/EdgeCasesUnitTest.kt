package com.example

import com.example.domain.AlarmItem
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.ClockFormat
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.domain.TimeFormatting
import com.example.domain.TimerStateCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.sqrt

class EdgeCasesUnitTest {

    private fun alarm(
        hour24: Int,
        minute: Int,
        enabled: Boolean = true,
        repeatDays: Set<Int> = emptySet()
    ) = AlarmItem(
        id = 1L,
        hour24 = hour24,
        minute = minute,
        label = "Edge",
        repeatDays = repeatDays,
        enabled = enabled,
        soundName = SYSTEM_DEFAULT_ALARM_SOUND,
        volume = 70,
        fadeIn = false,
        vibration = true,
        snoozeMinutes = 10,
        autoStopMinutes = 15,
        smartWake = false
    )

    private fun epochAt(tz: TimeZone, year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int, second: Int = 0): Long =
        Calendar.getInstance(tz).apply {
            clear()
            set(year, monthZeroBased, day, hour, minute, second)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun alarmSchedule_yearEndRolloverAndExactNowBoundary() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = epochAt(utc, 2026, Calendar.DECEMBER, 31, 23, 59, 0)

        // Exact current minute must schedule next day (Jan 1, 2027), never <= now
        val result = AlarmScheduleCalculator.computeNextTrigger(alarm(23, 59), now, utc)
        assertNotNull(result)
        assertTrue(result!!.triggerEpochMs > now)
        val cal = Calendar.getInstance(utc).apply { timeInMillis = result.triggerEpochMs }
        assertEquals(2027, cal.get(Calendar.YEAR))
        assertEquals(Calendar.JANUARY, cal.get(Calendar.MONTH))
        assertEquals(1, cal.get(Calendar.DAY_OF_MONTH))
        assertEquals(23, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(59, cal.get(Calendar.MINUTE))
    }

    @Test
    fun alarmSchedule_disabledAndCoercedInputsAndSnoozeClamping() {
        val utc = TimeZone.getTimeZone("UTC")
        val now = epochAt(utc, 2026, Calendar.JUNE, 15, 10, 0)

        assertNull(AlarmScheduleCalculator.computeNextTrigger(alarm(12, 0, enabled = false), now, utc))

        val coerced = AlarmScheduleCalculator.computeNextTrigger(alarm(hour24 = 99, minute = -5), now, utc)
        assertNotNull(coerced)
        val cal = Calendar.getInstance(utc).apply { timeInMillis = coerced!!.triggerEpochMs }
        assertEquals(23, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))

        assertEquals(now + 60_000L, AlarmScheduleCalculator.computeSnoozeTrigger(now, snoozeMinutes = 0))
        assertEquals(now + 60_000L, AlarmScheduleCalculator.computeSnoozeTrigger(now, snoozeMinutes = -20))
        assertEquals(now + 120L * 60_000L, AlarmScheduleCalculator.computeSnoozeTrigger(now, snoozeMinutes = 999))
    }

    @Test
    fun alarmSchedule_southernHemisphereDstSpringForwardAndFallBack() {
        val sydney = TimeZone.getTimeZone("Australia/Sydney")

        // 2026-10-04: DST starts at 02:00 AEST -> jumps to 03:00 AEDT
        val beforeSpring = epochAt(sydney, 2026, Calendar.OCTOBER, 4, 1, 30)
        val springResult = AlarmScheduleCalculator.computeNextTrigger(alarm(2, 30), beforeSpring, sydney)
        assertNotNull(springResult)
        assertTrue(springResult!!.adjustedForDstGap)
        assertTrue(springResult.triggerEpochMs > beforeSpring)

        // 2026-04-05: DST ends at 03:00 AEDT -> falls back to 02:00 AEST (02:30 occurs twice)
        val beforeFall = epochAt(sydney, 2026, Calendar.APRIL, 5, 1, 0)
        val fallResult = AlarmScheduleCalculator.computeNextTrigger(alarm(2, 30), beforeFall, sydney)
        assertNotNull(fallResult)
        assertFalse(fallResult!!.adjustedForDstGap)
        // Must pick the earlier occurrence (before second occurrence 1 hour later)
        val afterFirst = fallResult.triggerEpochMs + 1_000L
        val secondOccurrence = AlarmScheduleCalculator.computeNextTrigger(alarm(2, 30), afterFirst, sydney)
        assertNotNull(secondOccurrence)
        assertEquals(3_600_000L, secondOccurrence!!.triggerEpochMs - fallResult.triggerEpochMs)
    }

    @Test
    fun alarmSchedule_weeklyRepeatSkipsNonMatchingDays() {
        val utc = TimeZone.getTimeZone("UTC")
        // 2026-06-15 is Monday (ISO 1). Alarm set only for Sunday (ISO 7) at 08:00.
        val monday = epochAt(utc, 2026, Calendar.JUNE, 15, 9, 0)
        val result = AlarmScheduleCalculator.computeNextTrigger(alarm(8, 0, repeatDays = setOf(7)), monday, utc)
        assertNotNull(result)
        val cal = Calendar.getInstance(utc).apply { timeInMillis = result!!.triggerEpochMs }
        assertEquals(Calendar.SUNDAY, cal.get(Calendar.DAY_OF_WEEK))
        assertEquals(21, cal.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun alarmSchedule_countdownBoundaries() {
        val base = 1_000_000L
        val zero = AlarmScheduleCalculator.computeCountdown(base, base)
        assertTrue(zero.lessThanMinute)
        assertEquals(0L, zero.days)
        assertEquals(0L, zero.hours)
        assertEquals(0L, zero.minutes)

        val past = AlarmScheduleCalculator.computeCountdown(base - 10_000L, base)
        assertTrue(past.lessThanMinute)

        val exactOneMin = AlarmScheduleCalculator.computeCountdown(base + 60_000L, base)
        assertTrue(exactOneMin.lessThanMinute)
        assertEquals(1L, exactOneMin.minutes)

        val multiDay = AlarmScheduleCalculator.computeCountdown(base + (2L * 86_400_000L + 3L * 3_600_000L + 15L * 60_000L), base)
        assertFalse(multiDay.lessThanMinute)
        assertEquals(2L, multiDay.days)
        assertEquals(3L, multiDay.hours)
        assertEquals(15L, multiDay.minutes)
    }

    @Test
    fun timerStateCalculator_edgeAndIdempotencyCases() {
        assertEquals(0, TimerStateCalculator.remainingSeconds(false, null, -5, 1_000L))
        assertEquals(12, TimerStateCalculator.remainingSeconds(true, null, 12, 1_000L))
        assertEquals(1, TimerStateCalculator.remainingSeconds(true, 1_001L, 0, 1_000L))
        assertEquals(0, TimerStateCalculator.remainingSeconds(true, 1_000L, 5, 1_000L))

        assertFalse(TimerStateCalculator.shouldFireCompletion(false, 1_000L, null, 2_000L))
        assertFalse(TimerStateCalculator.shouldFireCompletion(true, null, null, 2_000L))
        assertFalse(TimerStateCalculator.shouldFireCompletion(true, 1_000L, 1_000L, 2_000L))
        assertFalse(TimerStateCalculator.shouldFireCompletion(true, 1_001L, null, 1_000L))
        assertTrue(TimerStateCalculator.shouldFireCompletion(true, 1_000L, null, 1_000L))

        assertFalse(TimerStateCalculator.shouldFireBroadcast(0L, 0L, null, true))
        assertFalse(TimerStateCalculator.shouldFireBroadcast(5_000L, 4_000L, null, true))
        assertFalse(TimerStateCalculator.shouldFireBroadcast(5_000L, 5_000L, 5_000L, true))
        assertFalse(TimerStateCalculator.shouldFireBroadcast(5_000L, 5_000L, null, false))
        assertTrue(TimerStateCalculator.shouldFireBroadcast(5_000L, 5_000L, null, true))
    }

    @Test
    fun timeFormatting_midnightNoonWrapDurationsAndDateLine() {
        val midnight12 = TimeFormatting.formatAlarmDisplay(0, 0, ClockFormat.H12)
        assertEquals("12:00", midnight12.numerals)
        assertEquals("AM", midnight12.period)

        val noon12 = TimeFormatting.formatAlarmDisplay(12, 0, ClockFormat.H12)
        assertEquals("12:00", noon12.numerals)
        assertEquals("PM", noon12.period)

        val wrapped = TimeFormatting.formatAlarmDisplay(-1, 65, ClockFormat.H24)
        assertEquals("23:05", wrapped.numerals)

        assertEquals("00:00", TimeFormatting.formatDuration(-10))
        assertEquals("00:59", TimeFormatting.formatDuration(59))
        assertEquals("01:00", TimeFormatting.formatDuration(60))
        assertEquals("1:01:01", TimeFormatting.formatDuration(3661))

        val negSw = TimeFormatting.formatStopwatch(-500L)
        assertEquals("00:00", negSw.main)
        assertEquals(".00", negSw.centiseconds)

        // > 24 hours stopwatch formatting (25h 02m 03.45s = 1502 min 03.45s)
        val longSw = TimeFormatting.formatStopwatch(((25L * 3600L + 2L * 60L + 3L) * 1000L) + 450L)
        assertEquals("1502:03", longSw.main)
        assertEquals(".45", longSw.centiseconds)

        assertEquals("Same time", TimeFormatting.formatOffsetDelta(0))
        assertEquals("+5 h 45 m", TimeFormatting.formatOffsetDelta(345))
        assertEquals("−3 h 30 m", TimeFormatting.formatOffsetDelta(-210))
        assertEquals("Now", TimeFormatting.formatGlobeOffsetLabel(0))
        assertEquals("+5.5 h", TimeFormatting.formatGlobeOffsetLabel(330))
        assertEquals("−11 h", TimeFormatting.formatGlobeOffsetLabel(-660))

        // International Date Line: UTC+14 vs UTC-11 = 25 hours difference (1500 minutes)
        val instant = epochAt(TimeZone.getTimeZone("UTC"), 2026, Calendar.JUNE, 21, 12, 0)
        val kiritimati = TimeFormatting.computeCityTimeData(
            "Pacific/Kiritimati", "Pacific/Pago_Pago", instant, ClockFormat.H24, false, Locale.US
        )
        assertEquals("UTC+14", kiritimati.utcOffsetLabel)
        assertEquals(1500, kiritimati.offsetFromHomeMinutes)

        // 45-minute offset zone: Nepal
        val kathmandu = TimeFormatting.computeCityTimeData(
            "Asia/Kathmandu", "UTC", instant, ClockFormat.H24, false, Locale.US
        )
        assertEquals("UTC+5:45", kathmandu.utcOffsetLabel)
        assertEquals(345, kathmandu.offsetFromHomeMinutes)
    }

    @Test
    fun parseTimeInput_validAndInvalidCases() {
        assertEquals(0 to 0, TimeFormatting.parseTimeInput("00:00"))
        assertEquals(23 to 59, TimeFormatting.parseTimeInput("23:59"))
        assertEquals(7 to 5, TimeFormatting.parseTimeInput("  7:5  "))

        assertNull(TimeFormatting.parseTimeInput("24:00"))
        assertNull(TimeFormatting.parseTimeInput("12:60"))
        assertNull(TimeFormatting.parseTimeInput("-1:00"))
        assertNull(TimeFormatting.parseTimeInput("12"))
        assertNull(TimeFormatting.parseTimeInput("12:30:00"))
        assertNull(TimeFormatting.parseTimeInput(""))
        assertNull(TimeFormatting.parseTimeInput("ab:cd"))
    }

    @Test
    fun computeSunDirection_alwaysProducesUnitVector() {
        val utc = TimeZone.getTimeZone("UTC")
        val instants = listOf(
            epochAt(utc, 2026, Calendar.MARCH, 20, 12, 0),
            epochAt(utc, 2026, Calendar.JUNE, 21, 12, 0),
            epochAt(utc, 2026, Calendar.DECEMBER, 21, 0, 0),
            epochAt(utc, 2026, Calendar.JANUARY, 1, 6, 30)
        )
        instants.forEach { t ->
            val v = TimeFormatting.computeSunDirection(t)
            val norm = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
            assertTrue("Expected unit vector norm ~1, got $norm", abs(norm - 1.0) < 1e-6)
            assertTrue(v.x.isFinite() && v.y.isFinite() && v.z.isFinite())
        }
    }
}
