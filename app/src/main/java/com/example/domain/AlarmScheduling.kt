package com.example.domain

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class AlarmScheduleResult(
    val triggerEpochMs: Long,
    val adjustedForDstGap: Boolean,
    val zoneId: String
)

/**
 * DST- and timezone-safe scheduling math for Phase 02.
 * API 24+ compatible (uses java.util.Calendar / TimeZone without java.time desugaring).
 */
object AlarmScheduleCalculator {

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun computeNextTrigger(
        alarm: AlarmItem,
        nowEpochMs: Long,
        timeZone: TimeZone = TimeZone.getDefault()
    ): AlarmScheduleResult? {
        if (!alarm.enabled) return null
        val hour = alarm.hour24.coerceIn(0, 23)
        val minute = alarm.minute.coerceIn(0, 59)

        val baseCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowEpochMs
        }
        val baseYear = baseCal.get(Calendar.YEAR)
        val baseMonth = baseCal.get(Calendar.MONTH)
        val baseDay = baseCal.get(Calendar.DAY_OF_MONTH)

        // Check up to 8 days ahead so every repeating weekday and DST transition is covered
        for (dayOffset in 0..8) {
            val dayCal = Calendar.getInstance(timeZone).apply {
                clear()
                set(baseYear, baseMonth, baseDay, 12, 0, 0)
                add(Calendar.DAY_OF_MONTH, dayOffset)
            }
            val isoDay = calendarDayToIso(dayCal.get(Calendar.DAY_OF_WEEK))
            if (alarm.repeatDays.isNotEmpty() && isoDay !in alarm.repeatDays) {
                continue
            }
            val year = dayCal.get(Calendar.YEAR)
            val month = dayCal.get(Calendar.MONTH)
            val day = dayCal.get(Calendar.DAY_OF_MONTH)

            val candidate = resolveLocalDateTime(
                year = year,
                month = month,
                day = day,
                hour = hour,
                minute = minute,
                nowEpochMs = nowEpochMs,
                timeZone = timeZone
            )
            if (candidate != null) {
                return candidate
            }
        }
        return null
    }

    /**
     * Resolves a local wall-clock (year, month, day, hour, minute) in [timeZone]
     * strictly after [nowEpochMs], handling both DST fall-back (ambiguous hour)
     * and DST spring-forward (non-existent gap).
     */
    private fun resolveLocalDateTime(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        nowEpochMs: Long,
        timeZone: TimeZone
    ): AlarmScheduleResult? {
        // Lenient calendar resolution gives the standard post-gap instant on spring-forward
        // and one of the two instants on fall-back.
        val resolved = Calendar.getInstance(timeZone).apply {
            clear()
            isLenient = true
            set(year, month, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val baseInstant = resolved.timeInMillis
        val gapAdjusted = resolved.get(Calendar.HOUR_OF_DAY) != hour ||
            resolved.get(Calendar.MINUTE) != minute ||
            resolved.get(Calendar.DAY_OF_MONTH) != day

        if (gapAdjusted) {
            return if (baseInstant > nowEpochMs) {
                AlarmScheduleResult(
                    triggerEpochMs = baseInstant,
                    adjustedForDstGap = true,
                    zoneId = timeZone.id
                )
            } else {
                null
            }
        }

        // Check possible ambiguous fall-back occurrences around baseInstant (+/- dstSavings, +/- 1h)
        val shiftCandidates = buildList {
            add(0L)
            val dst = timeZone.dstSavings.toLong()
            if (dst > 0L) {
                add(-dst)
                add(dst)
            }
            add(-3_600_000L)
            add(3_600_000L)
        }.distinct()

        val validInstants = shiftCandidates.mapNotNull { delta ->
            val candidateMs = baseInstant + delta
            if (candidateMs <= nowEpochMs) return@mapNotNull null
            val probe = Calendar.getInstance(timeZone).apply { timeInMillis = candidateMs }
            val matchesLocal = probe.get(Calendar.YEAR) == year &&
                probe.get(Calendar.MONTH) == month &&
                probe.get(Calendar.DAY_OF_MONTH) == day &&
                probe.get(Calendar.HOUR_OF_DAY) == hour &&
                probe.get(Calendar.MINUTE) == minute
            if (matchesLocal) candidateMs else null
        }.sorted()

        val earliest = validInstants.firstOrNull() ?: return null
        return AlarmScheduleResult(
            triggerEpochMs = earliest,
            adjustedForDstGap = false,
            zoneId = timeZone.id
        )
    }

    fun computeSnoozeTrigger(nowEpochMs: Long, snoozeMinutes: Int): Long {
        val safeMinutes = snoozeMinutes.coerceIn(1, 120)
        return nowEpochMs + safeMinutes * 60_000L
    }

    fun calendarDayToIso(calendarDayOfWeek: Int): Int {
        return when (calendarDayOfWeek) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }
    }

    data class CountdownParts(
        val lessThanMinute: Boolean,
        val days: Long,
        val hours: Long,
        val minutes: Long
    )

    fun computeCountdown(targetEpochMs: Long, nowEpochMs: Long): CountdownParts {
        val diffMin = ((targetEpochMs - nowEpochMs).coerceAtLeast(0L) + 59_999L) / 60_000L
        val days = diffMin / (24L * 60L)
        val hours = (diffMin % (24L * 60L)) / 60L
        val minutes = diffMin % 60L
        return CountdownParts(
            lessThanMinute = diffMin <= 1L,
            days = days,
            hours = hours,
            minutes = minutes
        )
    }

    fun formatShortEventTime(epochMs: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = epochMs }
        val hh = cal.get(Calendar.HOUR_OF_DAY)
        val mm = cal.get(Calendar.MINUTE)
        return String.format(Locale.US, "%02d:%02d", hh, mm)
    }

    fun estimateNextDayMs(nowEpochMs: Long): Long = nowEpochMs + DAY_MS
}

/**
 * Pure idempotent timer completion rules so duplicate broadcast deliveries
 * or process restarts never emit duplicate completion notifications/history.
 */
object TimerStateCalculator {

    fun remainingSeconds(
        running: Boolean,
        deadlineEpochMs: Long?,
        storedRemainingSeconds: Int,
        nowEpochMs: Long
    ): Int {
        if (!running || deadlineEpochMs == null) return storedRemainingSeconds.coerceAtLeast(0)
        val remMs = (deadlineEpochMs - nowEpochMs).coerceAtLeast(0L)
        return ((remMs + 999L) / 1000L).toInt()
    }

    fun shouldFireCompletion(
        running: Boolean,
        deadlineEpochMs: Long?,
        firedDeadlineEpochMs: Long?,
        nowEpochMs: Long
    ): Boolean {
        if (!running || deadlineEpochMs == null) return false
        if (firedDeadlineEpochMs == deadlineEpochMs) return false
        return nowEpochMs >= deadlineEpochMs
    }

    fun shouldFireBroadcast(
        expectedDeadlineEpochMs: Long,
        storedDeadlineEpochMs: Long?,
        storedFiredDeadlineEpochMs: Long?,
        running: Boolean
    ): Boolean {
        if (expectedDeadlineEpochMs <= 0L) return false
        if (!running || storedDeadlineEpochMs == null) return false
        if (storedDeadlineEpochMs != expectedDeadlineEpochMs) return false
        return storedFiredDeadlineEpochMs != expectedDeadlineEpochMs
    }
}
