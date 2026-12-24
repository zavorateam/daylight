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
    DAWN,
    DAY,
    DUSK,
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
 * Phase policy: civil twilight is bounded by -6° elevation; apparent sunrise/sunset by -0.833°.
 * The -6°..-0.833° interval is DAWN before local solar noon and DUSK after it.
 * Continuous polar day/night retain their explicit states and are rendered as Day/Night.
 */
object SolarEventsCalculator {
    private const val DEG_TO_RAD = Math.PI / 180.0
    private const val RAD_TO_DEG = 180.0 / Math.PI
    // Standard apparent sunrise/sunset zenith including refraction & solar semi-diameter (90.833 deg)
    private const val OFFICIAL_ZENITH_DEG = 90.833
    private const val APPARENT_HORIZON_DEG = -0.833
    private const val CIVIL_TWILIGHT_DEG = -6.0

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

        // Local noon used as reference to evaluate NOAA fractional year stably across DST changes
        val localNoonCal = Calendar.getInstance(tz).apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }
        val localNoonEpochMs = localNoonCal.timeInMillis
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
        val civilZenithRad = (90.0 - CIVIL_TWILIGHT_DEG) * DEG_TO_RAD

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
        // Anchor to actual local noon (not a UTC reconstruction of local date fields).
        // Normalize the local solar-noon clock value so date-line offsets in either
        // direction remain on the observer's civil date; the local-noon epoch also
        // preserves the correct UTC offset on DST transition dates.
        val solarNoonLocalMin = ((solarNoonUtcMin + noonOffsetMin) % 1440.0 + 1440.0) % 1440.0
        val solarNoonEpochMs = localNoonEpochMs + ((solarNoonLocalMin - 720.0) * 60_000.0).toLong()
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
        val cosCivilHa = if (kotlin.math.abs(denom) < 1e-9) {
            val sinElevation = sin(latRad) * sin(declRad)
            if (sinElevation > sin(CIVIL_TWILIGHT_DEG * DEG_TO_RAD)) -2.0 else 2.0
        } else {
            (cos(civilZenithRad) / denom) - tan(latRad) * tan(declRad)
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
            cosHa > 1.0 && cosCivilHa > 1.0 -> {
                SolarEvents(
                    state = SolarState.POLAR_NIGHT,
                    solarNoonEpochMs = solarNoonEpochMs,
                    solarNoonMinutesOfDay = solarNoonMod,
                    dayLengthMinutes = 0,
                    sunElevationDeg = elevationNowDeg
                )
            }
            cosHa > 1.0 -> {
                // No apparent sunrise, but civil twilight still occurs: retain Dawn/Dusk
                // on either side of solar noon instead of incorrectly calling it polar night.
                SolarEvents(
                    state = classifyState(elevationNowDeg, instantMillis, solarNoonEpochMs),
                    solarNoonEpochMs = solarNoonEpochMs,
                    solarNoonMinutesOfDay = solarNoonMod,
                    dayLengthMinutes = 0,
                    sunElevationDeg = elevationNowDeg
                )
            }
            else -> {
                val haDeg = acos(cosHa.coerceIn(-1.0, 1.0)) * RAD_TO_DEG
                val sunriseEpochMs = solarNoonEpochMs - (4.0 * haDeg * 60_000.0).toLong()
                val sunsetEpochMs = solarNoonEpochMs + (4.0 * haDeg * 60_000.0).toLong()

                val sunriseMod = minutesOfDayInZone(sunriseEpochMs, tz)
                val sunsetMod = minutesOfDayInZone(sunsetEpochMs, tz)
                val dayLen = ((sunsetEpochMs - sunriseEpochMs) / 60_000L).toInt().coerceIn(0, 1440)
                val state = classifyState(elevationNowDeg, instantMillis, solarNoonEpochMs)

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

    /** Classifies one physical instant; timezone affects the displayed clock/date, not elevation. */
    internal fun classifyState(
        elevationDeg: Double,
        instantMillis: Long,
        solarNoonEpochMs: Long
    ): SolarState = when {
        elevationDeg >= APPARENT_HORIZON_DEG -> SolarState.DAY
        elevationDeg >= CIVIL_TWILIGHT_DEG -> {
            if (instantMillis < solarNoonEpochMs) SolarState.DAWN else SolarState.DUSK
        }
        else -> SolarState.NIGHT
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

    private fun minutesOfDayInZone(epochMs: Long, tz: TimeZone): Int {
        val cal = Calendar.getInstance(tz).apply { timeInMillis = epochMs }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
}
