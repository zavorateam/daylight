package com.example.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class AlarmDisplayParts(
    val numerals: String,
    val period: String,
    val accessibilityText: String
)

data class CityTimeData(
    val timeText: String,
    val dateText: String,
    val hour24: Int,
    val minute: Int,
    val second: Int,
    val utcOffsetLabel: String,
    val offsetFromHomeMinutes: Int
)

data class StopwatchDisplayParts(
    val main: String,
    val centiseconds: String
)

data class SunDirectionVector(
    val x: Double,
    val y: Double,
    val z: Double
)

object TimeFormatting {

    fun formatAlarmDisplay(hour24: Int, minute: Int, format: ClockFormat): AlarmDisplayParts {
        val h = ((hour24 % 24) + 24) % 24
        val m = ((minute % 60) + 60) % 60
        return when (format) {
            ClockFormat.H24 -> {
                val txt = String.format(Locale.US, "%02d:%02d", h, m)
                AlarmDisplayParts(numerals = txt, period = "", accessibilityText = txt)
            }
            ClockFormat.H12 -> {
                val h12 = when {
                    h == 0 -> 12
                    h > 12 -> h - 12
                    else -> h
                }
                val period = if (h >= 12) "PM" else "AM"
                val num = String.format(Locale.US, "%d:%02d", h12, m)
                AlarmDisplayParts(
                    numerals = num,
                    period = period,
                    accessibilityText = "$num $period"
                )
            }
        }
    }

    fun formatDuration(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        val hours = s / 3600
        val minutes = (s % 3600) / 60
        val seconds = s % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatStopwatch(elapsedMs: Long): StopwatchDisplayParts {
        val safeMs = elapsedMs.coerceAtLeast(0L)
        val totalCs = safeMs / 10L
        val cs = (totalCs % 100L).toInt()
        val totalSec = totalCs / 100L
        val sec = (totalSec % 60L).toInt()
        val min = (totalSec / 60L).toInt()
        return StopwatchDisplayParts(
            main = String.format(Locale.US, "%02d:%02d", min, sec),
            centiseconds = String.format(Locale.US, ".%02d", cs)
        )
    }

    fun formatOffsetDelta(
        minutesDiff: Int,
        sameTimeLabel: String = "Same time",
        hoursOnlyFormat: String = "%s%d h",
        hoursMinutesFormat: String = "%s%d h %d m"
    ): String {
        if (minutesDiff == 0) return sameTimeLabel
        val sign = if (minutesDiff > 0) "+" else "−"
        val abs = kotlin.math.abs(minutesDiff)
        val h = abs / 60
        val m = abs % 60
        return if (m == 0) {
            String.format(Locale.US, hoursOnlyFormat, sign, h)
        } else {
            String.format(Locale.US, hoursMinutesFormat, sign, h, m)
        }
    }

    fun formatGlobeOffsetLabel(
        offsetMinutes: Int,
        nowLabel: String = "Now",
        hoursFormat: String = "%s%s h"
    ): String {
        if (offsetMinutes == 0) return nowLabel
        val hours = offsetMinutes / 60.0
        val sign = if (offsetMinutes > 0) "+" else "−"
        val absHours = kotlin.math.abs(hours)
        val formatted = if (offsetMinutes % 60 == 0) {
            String.format(Locale.US, "%.0f", absHours)
        } else {
            String.format(Locale.US, "%.1f", absHours)
        }
        return String.format(Locale.US, hoursFormat, sign, formatted)
    }

    fun computeCityTimeData(
        zoneId: String,
        homeZoneId: String,
        instantMillis: Long,
        clockFormat: ClockFormat,
        showSeconds: Boolean,
        locale: Locale = Locale.getDefault()
    ): CityTimeData {
        val tz = TimeZone.getTimeZone(zoneId)
        val homeTz = TimeZone.getTimeZone(homeZoneId)
        val date = Date(instantMillis)

        val timePattern = when (clockFormat) {
            ClockFormat.H24 -> if (showSeconds) "HH:mm:ss" else "HH:mm"
            ClockFormat.H12 -> if (showSeconds) "h:mm:ss a" else "h:mm a"
        }
        // Keep ASCII digits and AM/PM for the condensed Abel numeral font.
        val timeFmt = SimpleDateFormat(timePattern, Locale.US).apply { timeZone = tz }
        val dateFmt = SimpleDateFormat("EEE, d MMM", locale).apply {
            timeZone = tz
            (numberFormat as? java.text.DecimalFormat)?.let { nf ->
                nf.decimalFormatSymbols = java.text.DecimalFormatSymbols.getInstance(locale).apply {
                    zeroDigit = '0'
                }
            }
        }

        val cal = Calendar.getInstance(tz).apply { timeInMillis = instantMillis }
        val offsetMs = tz.getOffset(instantMillis)
        val offsetMin = offsetMs / 60_000
        val homeOffsetMin = homeTz.getOffset(instantMillis) / 60_000

        val sign = if (offsetMin >= 0) "+" else "−"
        val absOff = kotlin.math.abs(offsetMin)
        val utcLabel = if (absOff % 60 == 0) {
            "UTC$sign${absOff / 60}"
        } else {
            String.format(Locale.US, "UTC%s%d:%02d", sign, absOff / 60, absOff % 60)
        }

        return CityTimeData(
            timeText = timeFmt.format(date),
            dateText = dateFmt.format(date),
            hour24 = cal.get(Calendar.HOUR_OF_DAY),
            minute = cal.get(Calendar.MINUTE),
            second = cal.get(Calendar.SECOND),
            utcOffsetLabel = utcLabel,
            offsetFromHomeMinutes = offsetMin - homeOffsetMin
        )
    }

    /**
     * Computes a physically accurate solar direction unit vector in Earth-fixed coordinates
     * from a UTC epoch timestamp (in ms) using the NOAA/Meeus solar position approximation
     * (mean longitude, equation of center, axial obliquity, and equation of time; ~0.01° precision).
     */
    fun computeSunDirection(instantMillis: Long): SunDirectionVector {
        // Days since J2000.0 (2000-01-01 12:00:00 UTC)
        val d = (instantMillis / 86_400_000.0) + 2_440_587.5 - 2_451_545.0
        val degToRad = PI / 180.0

        // Mean solar anomaly and mean longitude (degrees)
        val gDeg = ((357.529 + 0.98560028 * d) % 360.0 + 360.0) % 360.0
        val qDeg = ((280.459 + 0.98564736 * d) % 360.0 + 360.0) % 360.0
        val gRad = gDeg * degToRad

        // Geocentric apparent ecliptic longitude & axial obliquity
        val lDeg = ((qDeg + 1.915 * sin(gRad) + 0.020 * sin(2.0 * gRad)) % 360.0 + 360.0) % 360.0
        val eDeg = 23.439 - 0.00000036 * d
        val lRad = lDeg * degToRad
        val eRad = eDeg * degToRad

        // Solar declination
        val decl = kotlin.math.asin((sin(eRad) * sin(lRad)).coerceIn(-1.0, 1.0))

        // Right ascension (degrees) -> Equation of Time (degrees)
        val raDeg = kotlin.math.atan2(cos(eRad) * sin(lRad), cos(lRad)) / degToRad
        var eqTimeDeg = (qDeg - raDeg) % 360.0
        if (eqTimeDeg > 180.0) eqTimeDeg -= 360.0
        if (eqTimeDeg < -180.0) eqTimeDeg += 360.0

        // Subsolar longitude in degrees (East positive)
        val utcDayFrac = ((instantMillis % 86_400_000L) + 86_400_000L) % 86_400_000L
        val utcHours = utcDayFrac / 3_600_000.0
        val subsolarLon = (12.0 - utcHours) * 15.0 - eqTimeDeg
        val lonRad = subsolarLon * degToRad

        return SunDirectionVector(
            x = cos(decl) * sin(lonRad),
            y = sin(decl),
            z = cos(decl) * cos(lonRad)
        )
    }

    fun parseTimeInput(raw: String): Pair<Int, Int>? {
        val trimmed = raw.trim()
        val parts = trimmed.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h to m
    }
}
