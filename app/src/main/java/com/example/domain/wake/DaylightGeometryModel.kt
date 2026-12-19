package com.example.domain.wake

import com.example.domain.TimeFormatting
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight geometric daylight estimator for `DaylightRoomConfig` (`daylight_config_b761add1.json`).
 *
 * Produces a *provisional modelled* melanopic EDI curve at the sleeper's eye plane using solar
 * elevation/azimuth (NOAA/Meeus from [TimeFormatting.computeSunDirection]), window orientation,
 * glazing visible transmittance, bed distance, and room reflectance inter-reflection proxy.
 *
 * Clearly labeled `"provisional_room_model"` — NOT a replacement for a calibrated lux/EDI sensor.
 */
object DaylightGeometryModel {

    // Approximate eyelid transmittance for closed eyes in the melanopic band (~480 nm).
    private const val CLOSED_EYELID_TRANSMITTANCE = 0.015
    // Approximate daylight D65 melanopic DER factor (CIE S 026).
    private const val DAYLIGHT_MELANOPIC_DER = 0.91

    data class SolarAngles(
        val elevationDeg: Double,
        val azimuthDeg: Double
    )

    fun computeSolarAngles(epochMs: Long, latitudeDeg: Double, longitudeDeg: Double): SolarAngles {
        val sun = TimeFormatting.computeSunDirection(epochMs)
        val latRad = Math.toRadians(latitudeDeg)
        val lonRad = Math.toRadians(longitudeDeg)

        val sx = sun.x.toDouble()
        val sy = sun.y.toDouble()
        val sz = sun.z.toDouble()

        // Match GlobeGeometry world-to-lat/lon convention:
        // y = sin(lat), x = cos(lat)*sin(lon), z = cos(lat)*cos(lon)
        val upX = cos(latRad) * sin(lonRad)
        val upY = sin(latRad)
        val upZ = cos(latRad) * cos(lonRad)

        val eastX = cos(lonRad)
        val eastY = 0.0
        val eastZ = -sin(lonRad)

        val northX = -sin(latRad) * sin(lonRad)
        val northY = cos(latRad)
        val northZ = -sin(latRad) * cos(lonRad)

        val sinElev = (sx * upX + sy * upY + sz * upZ).coerceIn(-1.0, 1.0)
        val elevDeg = Math.toDegrees(asin(sinElev))
        val east = sx * eastX + sy * eastY + sz * eastZ
        val north = sx * northX + sy * northY + sz * northZ
        var azDeg = Math.toDegrees(kotlin.math.atan2(east, north))
        if (azDeg < 0.0) azDeg += 360.0
        return SolarAngles(elevDeg, azDeg)
    }

    /**
     * Generates modelled pre-wake melanopic EDI samples spanning [startEpochMs, endEpochMs]
     * at [stepMinutes] intervals for the configured room/window/bed geometry.
     */
    fun estimatePrewakeLightSeries(
        config: DaylightRoomConfig,
        startEpochMs: Long,
        endEpochMs: Long,
        stepMinutes: Int = 5
    ): List<LightSample> {
        if (endEpochMs <= startEpochMs || stepMinutes <= 0) return emptyList()
        val stepMs = stepMinutes * 60_000L

        val w = config.window
        val r = config.room
        val b = config.bed
        val loc = config.location

        // Eye position offset from window center
        val rotRad = Math.toRadians(b.rotationDeg)
        val headDx = b.headEndSign * b.headOffsetFromCenterM * sin(rotRad)
        val headDz = b.headEndSign * b.headOffsetFromCenterM * cos(rotRad)
        val dist = max(0.4, b.distanceFromWindowM + headDz)
        val latOffset = b.lateralOffsetM + headDx
        val winCenterY = w.sillHeightM + w.heightM * 0.5
        val dy = winCenterY - b.eyeHeightAboveFloorM
        val d2 = dist * dist + latOffset * latOffset + dy * dy
        val winArea = max(0.1, w.widthM * w.heightM)
        // Approximate projected solid-angle fraction of sky visible through window
        val cosReceiver = dist / sqrt(d2)
        val skyViewFactor = ((winArea * cosReceiver) / (PI * d2)).coerceIn(0.0, 0.5)

        // Simple radiosity inter-reflection multiplier based on room average reflectance
        val areaWalls = 2.0 * (r.widthM + r.depthM) * r.heightM
        val areaFloor = r.widthM * r.depthM
        val avgReflectance = (
            (areaWalls * r.reflectanceWalls + areaFloor * r.reflectanceFloor + areaFloor * r.reflectanceCeiling) /
                max(1.0, areaWalls + 2.0 * areaFloor)
            ).coerceIn(0.0, 0.9)
        val interReflBoost = 1.0 + (avgReflectance / (1.0 - avgReflectance * 0.85)) * (winArea / max(1.0, areaWalls + 2.0 * areaFloor)) * 3.0
        val effectiveTransmittance = (w.visibleTransmittance * w.openAreaFraction).coerceIn(0.0, 1.0)

        val out = mutableListOf<LightSample>()
        var t = startEpochMs
        while (t <= endEpochMs) {
            val angles = computeSolarAngles(t, loc.latitudeDeg, loc.longitudeDeg)
            val elevDeg = angles.elevationDeg

            // Outdoor horizontal illuminance (lux): smooth twilight + clear-sky model
            val outdoorDiffuseLux = when {
                elevDeg <= -12.0 -> 0.05
                elevDeg <= -6.0 -> 0.05 + 12.0 * ((elevDeg + 12.0) / 6.0).pow(2.2)
                elevDeg <= 0.0 -> 12.0 + 380.0 * ((elevDeg + 6.0) / 6.0).pow(2.0)
                else -> 392.0 + 18_500.0 * sin(Math.toRadians(elevDeg)).pow(0.75)
            }

            // Direct sun incidence onto the window plane
            val deltaAzRad = Math.toRadians(angles.azimuthDeg - w.azimuthDeg)
            val cosAz = cos(deltaAzRad).coerceAtLeast(0.0)
            val directBonusLux = if (elevDeg > 0.0 && cosAz > 0.0) {
                val sunNormalLux = 82_000.0 * sin(Math.toRadians(elevDeg)).pow(0.6)
                sunNormalLux * cosAz * cos(Math.toRadians(elevDeg)) * 0.35
            } else {
                0.0
            }

            val indoorPhotopicLux = (outdoorDiffuseLux * skyViewFactor * interReflBoost +
                directBonusLux * skyViewFactor * 0.65) * effectiveTransmittance
            val eyeOpenEdi = (indoorPhotopicLux * DAYLIGHT_MELANOPIC_DER).coerceAtLeast(0.0)
            val eyeClosedEdi = eyeOpenEdi * CLOSED_EYELID_TRANSMITTANCE

            out += LightSample(
                timestampEpochMs = t,
                eyeOpenLux = eyeOpenEdi,
                eyeClosedLux = eyeClosedEdi,
                source = "provisional_room_model"
            )
            t += stepMs
        }
        return out
    }
}
