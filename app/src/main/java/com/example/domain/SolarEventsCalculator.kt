package com.example.domain

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

enum class SolarState {
    DAY,
    NIGHT,
    POLAR_DAY,
    POLAR_NIGHT,
    UNAVAILABLE
}

data class SolarEvents(
    val state: SolarState,
    val sunriseEpochMs: Long? = null,
    val sunsetEpochMs: Long? = null,
    val solarNoonEpochMs: Long? = null,
    val sunriseMinutesOfDay: Int? = null,
    val sunsetMinutesOfDay: Int? = null,
    val solarNoonMinutesOfDay: Int? = null,
    val dayLengthMinutes: Int? = null,
    val sunElevationDeg: Double? = null
)

/**
 * Pure JVM NOAA/Meeus solar event calculator for Day Timeline and Earth widgets (DL-080).
 * Uses the exact same solar declination & equation-of-time conventions as [TimeFormatting.computeSunDirection].
 * Handles DST transitions, IANA timezones, polar day/night, and invalid/unconfirmed coordinates.
 */
object SolarEventsCalculator {
    private const val DEG_TO_RAD = Math.PI / 180.0
    private const val RAD_TO_DEG = 180.0 / Math.PI
    // Standard apparent sunrise/sunset zenith including refraction & solar semi-diameter (90.833 deg)
    private const val OFFICIAL_ZENITH_DEG = 90.833
    private const val APPARENT_HORIZON_DEG = -0.833

    fun compute(
        instantMillis: Long,
        latitudeDeg: Double,
        longitudeDeg: Double,
        zoneId: String,
        locationConfirmed: Boolean = true
    ): SolarEvents {
        if (!locationConfirmed ||
            latitudeDeg.isNaN() || longitudeDeg.isNaN() ||
            latitudeDeg.isInfinite() || longitudeDeg.isInfinite() ||
            latitudeDeg !in -90.0..90.0 ||
            longitudeDeg !in -180.0..180.0
        ) {
            return SolarEvents(state = SolarState.UNAVAILABLE)
        }

        val tz = resolveTimeZone(zoneId) ?: return SolarEvents(state = SolarState.UNAVAILABLE)
        val cal = Calendar.getInstance(tz).apply { timeInMillis = instantMillis }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)

        val localMidnightCal = Calendar.getInstance(tz).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }
        val localMidnightMs = localMidnightCal.timeInMillis

        // Local noon used as reference to evaluate NOAA fractional year stably across DST changes
        val localNoonCal = Calendar.getInstance(tz).apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }
        val noonOffsetMin = tz.getOffset(localNoonCal.timeInMillis) / 60_000.0
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        val daysInYear = cal.getActualMaximum(Calendar.DAY_OF_YEAR).coerceAtLeast(365)

        val gamma = (2.0 * Math.PI / daysInYear) * (dayOfYear - 1)
        val eqTimeMin = 229.18 * (
            0.000075 +
                0.001868 * cos(gamma) -
                0.032077 * sin(gamma) -
                0.014615 * cos(2.0 * gamma) -
                0.040849 * sin(2.0 * gamma)
            )
        val declRad = 0.006918 -
            0.399912 * cos(gamma) +
            0.070257 * sin(gamma) -
            0.006758 * cos(2.0 * gamma) +
            0.000907 * sin(2.0 * gamma) -
            0.002697 * cos(3.0 * gamma) +
            0.00148 * sin(3.0 * gamma)

        val latRad = latitudeDeg * DEG_TO_RAD
        val zenithRad = OFFICIAL_ZENITH_DEG * DEG_TO_RAD

        // Instantaneous solar elevation using TimeFormatting.computeSunDirection for parity with the Earth globe
        val sunVec = TimeFormatting.computeSunDirection(instantMillis)
        val obsLatRad = latitudeDeg * DEG_TO_RAD
        val obsLonRad = longitudeDeg * DEG_TO_RAD
        val obsX = cos(obsLatRad) * sin(obsLonRad)
        val obsY = sin(obsLatRad)
        val obsZ = cos(obsLatRad) * cos(obsLonRad)
        val cosZenithNow = (sunVec.x * obsX + sunVec.y * obsY + sunVec.z * obsZ).coerceIn(-1.0, 1.0)
        val elevationNowDeg = 90.0 - acos(cosZenithNow) * RAD_TO_DEG

        val solarNoonUtcMin = 720.0 - 4.0 * longitudeDeg - eqTimeMin
        val solarNoonLocalMin = (solarNoonUtcMin + noonOffsetMin)
        val solarNoonEpochMs = utcMinutesToEpochMs(year, month, day, solarNoonUtcMin)
        val solarNoonMod = minutesOfDayInZone(solarNoonEpochMs, tz)

        val denom = cos(latRad) * cos(declRad)
        val cosHa = if (kotlin.math.abs(denom) < 1e-9) {
            // At a geographic pole, solar elevation is constant throughout the day.
            // Compare it with the same apparent horizon used by the hour-angle equation;
            // sign-only classification is wrong in the ±0.833° refraction band.
            val sinElevation = sin(latRad) * sin(declRad)
            if (sinElevation > sin(APPARENT_HORIZON_DEG * DEG_TO_RAD)) -2.0 else 2.0
        } else {
            (cos(zenithRad) / denom) - tan(latRad) * tan(declRad)
        }

        return when {
            cosHa < -1.0 -> {
                SolarEvents(
                    state = SolarState.POLAR_DAY,
                    solarNoonEpochMs = solarNoonEpochMs,
                    solarNoonMinutesOfDay = solarNoonMod,
                    dayLengthMinutes = 1440,
                    sunElevationDeg = elevationNowDeg
                )
            }
            cosHa > 1.0 -> {
                SolarEvents(
                    state = SolarState.POLAR_NIGHT,
                    solarNoonEpochMs = solarNoonEpochMs,
                    solarNoonMinutesOfDay = solarNoonMod,
                    dayLengthMinutes = 0,
                    sunElevationDeg = elevationNowDeg
                )
            }
            else -> {
                val haDeg = acos(cosHa.coerceIn(-1.0, 1.0)) * RAD_TO_DEG
                val sunriseUtcMin = solarNoonUtcMin - 4.0 * haDeg
                val sunsetUtcMin = solarNoonUtcMin + 4.0 * haDeg
                val sunriseEpochMs = utcMinutesToEpochMs(year, month, day, sunriseUtcMin)
                val sunsetEpochMs = utcMinutesToEpochMs(year, month, day, sunsetUtcMin)

                val sunriseMod = minutesOfDayInZone(sunriseEpochMs, tz)
                val sunsetMod = minutesOfDayInZone(sunsetEpochMs, tz)
                val dayLen = ((sunsetEpochMs - sunriseEpochMs) / 60_000L).toInt().coerceIn(0, 1440)
                val state = if (elevationNowDeg >= APPARENT_HORIZON_DEG) SolarState.DAY else SolarState.NIGHT

                SolarEvents(
                    state = state,
                    sunriseEpochMs = sunriseEpochMs,
                    sunsetEpochMs = sunsetEpochMs,
                    solarNoonEpochMs = solarNoonEpochMs,
                    sunriseMinutesOfDay = sunriseMod,
                    sunsetMinutesOfDay = sunsetMod,
                    solarNoonMinutesOfDay = solarNoonMod,
                    dayLengthMinutes = dayLen,
                    sunElevationDeg = elevationNowDeg
                )
            }
        }
    }

    fun formatMinutes(minutesOfDay: Int, use24Hour: Boolean): String {
        val wrapped = ((minutesOfDay % 1440) + 1440) % 1440
        val h24 = wrapped / 60
        val m = wrapped % 60
        return if (use24Hour) {
            String.format(java.util.Locale.US, "%02d:%02d", h24, m)
        } else {
            val suffix = if (h24 >= 12) "PM" else "AM"
            val h12 = when {
                h24 == 0 -> 12
                h24 > 12 -> h24 - 12
                else -> h24
            }
            String.format(java.util.Locale.US, "%d:%02d %s", h12, m, suffix)
        }
    }

    fun currentMinutesOfDay(instantMillis: Long, zoneId: String): Int? {
        val tz = resolveTimeZone(zoneId) ?: return null
        return minutesOfDayInZone(instantMillis, tz)
    }

    private fun resolveTimeZone(zoneId: String): TimeZone? {
        val candidateId = zoneId.trim()
        if (candidateId.isEmpty()) return null
        val zone = TimeZone.getTimeZone(candidateId)
        return zone.takeIf {
            it.id.equals(candidateId, ignoreCase = true) ||
                candidateId.equals("GMT", ignoreCase = true) ||
                candidateId.equals("UTC", ignoreCase = true)
        }
    }

    private fun utcMinutesToEpochMs(year: Int, month: Int, day: Int, utcMinutes: Double): Long {
        val utcMidnight = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }.timeInMillis
        return utcMidnight + (utcMinutes * 60_000.0).toLong()
    }

    private fun minutesOfDayInZone(epochMs: Long, tz: TimeZone): Int {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = epochMs }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
}
