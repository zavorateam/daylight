package com.example.domain.wake

import java.time.Instant
import java.time.Duration
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.roundToLong

/**
 * Pure Kotlin implementation of the photopic diffuse-daylight room model in
 * `public/assets/aistudio/daylight_wakeup_model_bcdf57f7.py`.
 *
 * The result is eye-plane photopic illuminance in lux. It is not melanopic EDI
 * and must not be passed to the wake optimizer as melanopic exposure without
 * separately supported spectral data. All absolute brightness originates in
 * the caller's DHI observation. Geometry, glazing and skyline are caller-owned
 * inputs; this class supplies no measured or assumed site values.
 *
 * The canonical reference models diffuse daylight only; it has no direct solar
 * beam term. Its OSM/GeoTIFF skyline acquisition and CSV ingestion are outside
 * this domain port. Timestamp interpolation and sustained threshold crossings
 * are implemented for caller-supplied point observations. The caller must
 * provide a validated skyline profile and timestamped diffuse-horizontal input.
 * Numerical sky normalization follows the Python midpoint quadrature, with
 * configurable resolution.
 *
 * Temporal support is deliberately point-observation only: [Input.timestamp]
 * identifies the observation instant. Some weather APIs publish hourly values
 * as means over the preceding hour; those interval means must be converted by
 * the caller to a documented representative point (for example, the interval
 * midpoint) before constructing this input. The result repeats the support and
 * timestamp so downstream code cannot mistake an interval mean for a modelled
 * instantaneous sample.
 */
object DaylightCieModel {
    private const val EPS = 1e-12
    private const val MAX_PROFILE_SAMPLES = 20_000

    /** Outdoor diffuse-horizontal input. Irradiance conversion requires explicit efficacy. */
    sealed interface DiffuseInput {
        data class IlluminanceLux(val lux: Double) : DiffuseInput
        data class Irradiance(val wattsPerSquareMetre: Double, val luminousEfficacyLmPerW: Double) : DiffuseInput
    }

    data class Location(val latitudeDeg: Double, val longitudeDeg: Double, val timeZone: ZoneId) {
        init {
            require(latitudeDeg.isFinite() && latitudeDeg in -90.0..90.0)
            require(longitudeDeg.isFinite() && longitudeDeg in -180.0..180.0)
        }
    }

    /** Circularly interpolated horizon samples. A real source and its provenance are mandatory. */
    data class SkylineProfile(
        val azimuthsDeg: List<Double>,
        val obstructionElevationsDeg: List<Double>,
        val provenance: String
    ) {
        private val normalizedAzimuths: List<Double>
        private val normalizedElevations: List<Double>

        init {
            require(azimuthsDeg.isNotEmpty() && azimuthsDeg.size == obstructionElevationsDeg.size)
            require(provenance.isNotBlank())
            require(azimuthsDeg.all { it.isFinite() } && obstructionElevationsDeg.all { it.isFinite() && it in -10.0..90.0 })
            val merged = sortedMapOf<Double, Double>()
            azimuthsDeg.indices.forEach { i ->
                val az = normalizeAzimuth(azimuthsDeg[i])
                merged[az] = max(merged[az] ?: -90.0, obstructionElevationsDeg[i])
            }
            normalizedAzimuths = merged.keys.toList()
            normalizedElevations = merged.values.toList()
        }

        fun elevationAt(azimuthDeg: Double): Double {
            require(azimuthDeg.isFinite())
            if (normalizedAzimuths.size == 1) return normalizedElevations.first()
            val xs = normalizedAzimuths
            val ys = normalizedElevations
            var q = normalizeAzimuth(azimuthDeg)
            if (q < xs.first()) q += 360.0
            for (i in xs.indices) {
                val j = (i + 1) % xs.size
                val x0 = xs[i]
                val x1 = if (j == 0) xs[0] + 360.0 else xs[j]
                val query = if (q < x0) q + 360.0 else q
                if (query in x0..x1) {
                    val y1 = ys[j]
                    val t = (query - x0) / (x1 - x0)
                    return ys[i] + t * (y1 - ys[i])
                }
            }
            return ys.first()
        }
    }

    data class Window(
        val azimuthDeg: Double,
        val widthM: Double,
        val heightM: Double,
        val sillHeightM: Double,
        val visibleTransmittance: Double,
        val openAreaFraction: Double
    ) {
        init {
            require(azimuthDeg.isFinite() && widthM.isFinite() && widthM > 0.0)
            require(heightM.isFinite() && heightM > 0.0 && sillHeightM.isFinite() && sillHeightM >= 0.0)
            require(visibleTransmittance.isFinite() && visibleTransmittance in 0.0..1.0)
            require(openAreaFraction.isFinite() && openAreaFraction in 0.0..1.0 && openAreaFraction > 0.0)
        }
    }

    data class Room(
        val widthM: Double,
        val depthM: Double,
        val heightM: Double,
        val wallReflectance: Double,
        val floorReflectance: Double,
        val ceilingReflectance: Double,
        val windowWallReflectance: Double
    ) {
        init {
            require(listOf(widthM, depthM, heightM).all { it.isFinite() && it > 0.0 })
            require(listOf(wallReflectance, floorReflectance, ceilingReflectance, windowWallReflectance)
                .all { it.isFinite() && it >= 0.0 && it < 1.0 })
        }
    }

    data class Eye(
        val distanceFromWindowM: Double,
        val lateralOffsetM: Double,
        val rotationDeg: Double,
        val headOffsetFromCenterM: Double,
        val headEndSign: Double,
        val heightAboveFloorM: Double,
        val planeAzimuthDeg: Double? = null,
        val planeElevationDeg: Double
    ) {
        init {
            require(distanceFromWindowM.isFinite() && distanceFromWindowM >= 0.0)
            require(lateralOffsetM.isFinite() && rotationDeg.isFinite())
            require(headOffsetFromCenterM.isFinite() && headOffsetFromCenterM >= 0.0)
            require(headEndSign == -1.0 || headEndSign == 1.0)
            require(heightAboveFloorM.isFinite() && heightAboveFloorM >= 0.0)
            require(planeAzimuthDeg == null || planeAzimuthDeg.isFinite())
            require(planeElevationDeg.isFinite() && planeElevationDeg in -90.0..90.0)
        }
    }

    data class Resolution(
        val windowGridX: Int = 9,
        val windowGridZ: Int = 7,
        val roomGridX: Int = 5,
        val roomGridY: Int = 5,
        val roomGridZ: Int = 4,
        val radiosityMaxIterations: Int = 60,
        val radiosityTolerance: Double = 1e-7,
        val skyAltitudeSteps: Int = 90,
        val skyAzimuthSteps: Int = 360
    ) {
        init {
            require(listOf(windowGridX, windowGridZ, roomGridX, roomGridY, roomGridZ).all { it in 1..40 })
            require(radiosityMaxIterations > 0 && radiosityTolerance.isFinite() && radiosityTolerance > 0.0)
            require(skyAltitudeSteps in 1..360 && skyAzimuthSteps in 4..1440)
        }
    }

    data class Input(
        val timestamp: Instant,
        val temporalSupport: TemporalSupport,
        val diffuse: DiffuseInput,
        val diffuseSource: String,
        val cieSkyType: Int,
        val location: Location,
        val window: Window,
        val room: Room,
        val eye: Eye,
        val skyline: SkylineProfile,
        val geometryProvenance: String,
        val resolution: Resolution = Resolution(),
        val skyModel: SkyModel = SkyModel.CIE_GENERAL
    ) {
        init {
            require(cieSkyType in 1..16)
            require(diffuseSource.isNotBlank() && geometryProvenance.isNotBlank())
        }
    }

    /** This model evaluates a point observation at [Input.timestamp]. Interval means must be sampled upstream. */
    enum class TemporalSupport { POINT_OBSERVATION }

    enum class SkyModel { CIE_GENERAL, CIE_OVERCAST }

    enum class DiffuseBasis { HORIZONTAL_ILLUMINANCE_LUX, HORIZONTAL_IRRADIANCE_W_M2 }

    data class Result(
        val timestampUtc: Instant,
        val localTime: String,
        val diffuseHorizontalIlluminanceLux: Double,
        val diffuseInputValue: Double,
        val diffuseInputBasis: DiffuseBasis,
        val luminousEfficacyLmPerW: Double?,
        val temporalSupport: TemporalSupport,
        val sunAltitudeDeg: Double,
        val sunAzimuthDeg: Double,
        val cieSkyTypeUsed: Int,
        val zenithLuminanceCdPerM2: Double,
        val directWindowDiffuseLux: Double,
        val roomReflectedDiffuseLux: Double,
        val eyePlaneTotalDiffuseLux: Double,
        val diffuseSource: String,
        val geometryProvenance: String,
        val skylineProvenance: String,
        val radiosityIterations: Int,
        val radiosityConverged: Boolean
    )

    enum class ThresholdCrossingStatus {
        ALREADY_ABOVE_AT_INPUT_START,
        CROSSING_SUSTAINED_AT_SAMPLE_RESOLUTION
    }

    data class ThresholdCrossing(
        val thresholdLux: Double,
        val holdMinutes: Double,
        val timestampUtc: Instant,
        val validationEndUtc: Instant,
        val localTime: String,
        val unixPosixSeconds: Double,
        val validationEndUnixPosixSeconds: Double,
        val status: ThresholdCrossingStatus
    )

    data class ProfileResult(
        val samples: List<Result>,
        val thresholdCrossings: Map<Double, ThresholdCrossing?>
    )

    private data class V(val x: Double, val y: Double, val z: Double) {
        operator fun plus(o: V) = V(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: V) = V(x - o.x, y - o.y, z - o.z)
        operator fun times(k: Double) = V(x * k, y * k, z * k)
        fun dot(o: V) = x * o.x + y * o.y + z * o.z
        fun length() = sqrt(dot(this))
        fun normalized(): V { val n = length(); require(n > EPS); return this * (1.0 / n) }
    }
    private data class WindowPatch(val position: V, val area: Double)
    private data class SurfacePatch(val position: V, val normal: V, val area: Double, val reflectance: Double)
    private data class Solar(val altitude: Double, val azimuth: Double)
    private data class Sky(val type: Int, val zenith: Double, val sun: Solar)

    private fun normalizeAzimuth(azimuthDeg: Double): Double = ((azimuthDeg % 360.0) + 360.0) % 360.0

    private val gradation = mapOf(
        "I" to (4.0 to -0.70), "II" to (1.1 to -0.80), "III" to (0.0 to -1.00),
        "IV" to (-1.0 to -0.55), "V" to (-1.0 to -0.32), "VI" to (-1.0 to -0.15)
    )
    private val indicatrix = mapOf(
        1 to Triple(0.0, -1.0, 0.0), 2 to Triple(2.0, -1.5, 0.15),
        3 to Triple(5.0, -2.5, 0.30), 4 to Triple(10.0, -3.0, 0.45),
        5 to Triple(16.0, -3.0, 0.30), 6 to Triple(24.0, -2.8, 0.15)
    )
    private val typeGroups = mapOf(
        1 to ("I" to 1), 2 to ("I" to 2), 3 to ("II" to 1), 4 to ("II" to 2),
        5 to ("III" to 1), 6 to ("III" to 2), 7 to ("III" to 3), 8 to ("III" to 4),
        9 to ("IV" to 2), 10 to ("IV" to 3), 11 to ("IV" to 4),
        12 to ("V" to 4), 13 to ("V" to 5), 14 to ("VI" to 5), 15 to ("VI" to 6)
    )

    /** Computes one deterministic timestep using the supplied physical inputs. */
    fun calculate(input: Input): Result {
        val dhi = when (val d = input.diffuse) {
            is DiffuseInput.IlluminanceLux -> {
                require(d.lux.isFinite() && d.lux >= 0.0)
                d.lux
            }
            is DiffuseInput.Irradiance -> {
                require(d.wattsPerSquareMetre.isFinite() && d.wattsPerSquareMetre >= 0.0)
                require(d.luminousEfficacyLmPerW.isFinite() && d.luminousEfficacyLmPerW in 0.0..683.0 && d.luminousEfficacyLmPerW > 0.0)
                d.wattsPerSquareMetre * d.luminousEfficacyLmPerW
            }
        }
        require(dhi.isFinite() && dhi >= 0.0) { "Diffuse horizontal input must be finite and non-negative" }
        val sun = solarPosition(input.timestamp, input.location)
        val requestedSkyType = when (input.skyModel) {
            SkyModel.CIE_GENERAL -> input.cieSkyType
            SkyModel.CIE_OVERCAST -> 16
        }
        val skyType = if (requestedSkyType != 16 && sun.altitude <= 0.0) 16 else requestedSkyType
        val norm = if (skyType == 16) 7.0 * PI / 9.0 else horizontalNormalization(skyType, sun, input.resolution)
        require(norm.isFinite() && norm > 0.0)
        val sky = Sky(skyType, dhi / norm, sun)
        val windowPatches = makeWindowPatches(input.window, input.resolution)
        val roomPatches = makeRoomPatches(input.room, input.window, input.resolution)
        val eye = makeEye(input)
        val directEye = irradianceFromWindow(eye.first, eye.second, windowPatches, input, sky)
        val surfaceDirect = roomPatches.map { irradianceFromWindow(it.position, it.normal, windowPatches, input, sky) }
        val viewFactors = buildViewFactors(roomPatches)
        val solved = solveRadiosity(surfaceDirect, roomPatches, viewFactors, input.resolution)
        val reflected = illuminanceAtEye(eye.first, eye.second, roomPatches, solved.first)
        return Result(
            input.timestamp, input.timestamp.atZone(input.location.timeZone).toString(), dhi,
            when (val d = input.diffuse) {
                is DiffuseInput.IlluminanceLux -> d.lux
                is DiffuseInput.Irradiance -> d.wattsPerSquareMetre
            },
            when (input.diffuse) {
                is DiffuseInput.IlluminanceLux -> DiffuseBasis.HORIZONTAL_ILLUMINANCE_LUX
                is DiffuseInput.Irradiance -> DiffuseBasis.HORIZONTAL_IRRADIANCE_W_M2
            },
            (input.diffuse as? DiffuseInput.Irradiance)?.luminousEfficacyLmPerW,
            input.temporalSupport,
            sun.altitude, sun.azimuth, skyType, sky.zenith, directEye, reflected,
            directEye + reflected, input.diffuseSource, input.geometryProvenance,
            input.skyline.provenance, solved.second, solved.third
        )
    }

    /**
     * Computes a bounded time profile from timestamped point observations.
     * Interpolation is linear in DHI lux and chooses the nearer endpoint's sky
     * type, matching the canonical Python `interpolate_weather` contract.
     */
    fun calculateProfile(
        inputs: List<Input>,
        stepMinutes: Int? = null,
        thresholdsLux: List<Double> = emptyList(),
        holdMinutes: Double = 0.0
    ): ProfileResult {
        require(inputs.isNotEmpty()) { "At least one diffuse daylight sample is required" }
        require(inputs.size <= MAX_PROFILE_SAMPLES) { "Profile exceeds the bounded sample limit" }
        require(thresholdsLux.size <= 32) { "Too many profile thresholds" }
        require(thresholdsLux.all { it.isFinite() && it >= 0.0 })
        require(holdMinutes.isFinite() && holdMinutes in 0.0..1440.0)
        if (stepMinutes != null) require(stepMinutes in 1..1440) { "stepMinutes must be between 1 and 1440" }

        val sorted = inputs.sortedBy { it.timestamp }
        require(sorted.zipWithNext().none { (a, b) -> a.timestamp == b.timestamp }) {
            "Duplicate weather timestamp"
        }
        val reference = sorted.first()
        sorted.forEach { sample ->
            require(sample.temporalSupport == TemporalSupport.POINT_OBSERVATION)
            require(sample.location == reference.location && sample.window == reference.window &&
                sample.room == reference.room && sample.eye == reference.eye &&
                sample.skyline == reference.skyline && sample.geometryProvenance == reference.geometryProvenance &&
                sample.resolution == reference.resolution && sample.skyModel == reference.skyModel
            ) { "All profile samples must share location, geometry, skyline, resolution and sky model" }
        }

        val profileInputs = if (stepMinutes == null || sorted.size < 2) sorted else {
            interpolateInputs(sorted, stepMinutes)
        }
        val results = profileInputs.map(::calculate)
        val crossings = thresholdsLux.distinct().associateWith { threshold ->
            findSustainedThresholdCrossing(results, threshold, holdMinutes, reference.location.timeZone)
        }
        return ProfileResult(results, crossings)
    }

    private fun interpolateInputs(samples: List<Input>, stepMinutes: Int): List<Input> {
        val step = Duration.ofMinutes(stepMinutes.toLong())
        val start = samples.first().timestamp
        val end = samples.last().timestamp
        val result = ArrayList<Input>()
        var interval = 0
        var timestamp = start
        while (!timestamp.isAfter(end)) {
            require(result.size < MAX_PROFILE_SAMPLES) { "Interpolated profile exceeds the bounded sample limit" }
            while (interval < samples.size - 2 && samples[interval + 1].timestamp.isBefore(timestamp)) {
                interval++
            }
            val a = samples[interval]
            val b = samples[min(interval + 1, samples.lastIndex)]
            val spanNanos = Duration.between(a.timestamp, b.timestamp).toNanos()
            val fraction = if (spanNanos <= 0L) 0.0 else {
                (Duration.between(a.timestamp, timestamp).toNanos().toDouble() / spanNanos).coerceIn(0.0, 1.0)
            }
            val luxA = diffuseLux(a)
            val luxB = diffuseLux(b)
            val lux = luxA + fraction * (luxB - luxA)
            val skyType = if (fraction < 0.5) a.cieSkyType else b.cieSkyType
            result += a.copy(
                timestamp = timestamp,
                diffuse = DiffuseInput.IlluminanceLux(lux),
                diffuseSource = "linear-interpolation",
                cieSkyType = skyType
            )
            timestamp = timestamp.plus(step)
        }
        if (result.lastOrNull()?.timestamp != end) result += samples.last()
        return result
    }

    private fun diffuseLux(input: Input): Double = when (val diffuse = input.diffuse) {
        is DiffuseInput.IlluminanceLux -> diffuse.lux.also { require(it.isFinite() && it >= 0.0) }
        is DiffuseInput.Irradiance -> {
            require(diffuse.wattsPerSquareMetre.isFinite() && diffuse.wattsPerSquareMetre >= 0.0)
            require(diffuse.luminousEfficacyLmPerW.isFinite() &&
                diffuse.luminousEfficacyLmPerW in 0.0..683.0 && diffuse.luminousEfficacyLmPerW > 0.0)
            diffuse.wattsPerSquareMetre * diffuse.luminousEfficacyLmPerW
        }
    }

    private fun findSustainedThresholdCrossing(
        results: List<Result>,
        thresholdLux: Double,
        holdMinutes: Double,
        timezone: ZoneId
    ): ThresholdCrossing? {
        if (results.size < 2) return null
        val times = results.map { it.timestampUtc }
        val values = results.map { it.eyePlaneTotalDiffuseLux }
        val holdNanos = (holdMinutes * 60.0 * 1_000_000_000.0).roundToLong()
        val startIndex = if (values.first() >= thresholdLux) 0 else 1
        val status = if (startIndex == 0) ThresholdCrossingStatus.ALREADY_ABOVE_AT_INPUT_START
            else ThresholdCrossingStatus.CROSSING_SUSTAINED_AT_SAMPLE_RESOLUTION

        for (index in startIndex..results.lastIndex) {
            val crossed = (index == 0 && values[0] >= thresholdLux) ||
                (index > 0 && values[index - 1] < thresholdLux && values[index] >= thresholdLux)
            if (!crossed) continue

            val crossing = if (index == 0) times[0] else {
                val previousValue = values[index - 1]
                val currentValue = values[index]
                val fraction = if (currentValue == previousValue) 1.0 else
                    ((thresholdLux - previousValue) / (currentValue - previousValue)).coerceIn(0.0, 1.0)
                val spanNanos = Duration.between(times[index - 1], times[index]).toNanos()
                times[index - 1].plusNanos((spanNanos * fraction).roundToLong())
            }
            val validationEnd = crossing.plusNanos(holdNanos)
            var next = index
            var sustained = true
            while (next < times.size && times[next].isBefore(validationEnd)) {
                if (values[next] < thresholdLux) {
                    sustained = false
                    break
                }
                next++
            }
            if (sustained) {
                if (times.last().isBefore(validationEnd)) {
                    sustained = false
                } else if (next < times.size) {
                    val endpointValue = if (next == 0) values[0] else {
                        val previous = next - 1
                        val spanNanos = Duration.between(times[previous], times[next]).toNanos()
                        val fraction = if (spanNanos <= 0L) 0.0 else
                            (Duration.between(times[previous], validationEnd).toNanos().toDouble() / spanNanos)
                                .coerceIn(0.0, 1.0)
                        values[previous] + fraction * (values[next] - values[previous])
                    }
                    if (endpointValue < thresholdLux) sustained = false
                }
            }
            if (sustained) {
                val crossingSeconds = crossing.epochSecond + crossing.nano / 1_000_000_000.0
                val endSeconds = validationEnd.epochSecond + validationEnd.nano / 1_000_000_000.0
                return ThresholdCrossing(
                    thresholdLux = thresholdLux,
                    holdMinutes = holdMinutes,
                    timestampUtc = crossing,
                    validationEndUtc = validationEnd,
                    localTime = crossing.atZone(timezone).toOffsetDateTime().toString(),
                    unixPosixSeconds = crossingSeconds,
                    validationEndUnixPosixSeconds = endSeconds,
                    status = status
                )
            }
        }
        return null
    }

    private fun solarPosition(timestamp: Instant, location: Location): Solar {
        val utc = timestamp.atZone(ZoneId.of("UTC"))
        val day = utc.dayOfYear
        val yearDays = if (utc.toLocalDate().isLeapYear) 366.0 else 365.0
        val hour = utc.hour + utc.minute / 60.0 + (utc.second + utc.nano / 1e9) / 3600.0
        val gamma = 2.0 * PI / yearDays * (day - 1 + (hour - 12.0) / 24.0)
        val eq = 229.18 * (0.000075 + 0.001868 * cos(gamma) - 0.032077 * sin(gamma) -
            0.014615 * cos(2 * gamma) - 0.040849 * sin(2 * gamma))
        val decl = 0.006918 - 0.399912 * cos(gamma) + 0.070257 * sin(gamma) -
            0.006758 * cos(2 * gamma) + 0.000907 * sin(2 * gamma) -
            0.002697 * cos(3 * gamma) + 0.001480 * sin(3 * gamma)
        val solarMinutes = hour * 60.0 + eq + 4.0 * location.longitudeDeg
        val ha = Math.toRadians(solarMinutes / 4.0 - 180.0)
        val lat = Math.toRadians(location.latitudeDeg)
        val cosZenith = (sin(lat) * sin(decl) + cos(lat) * cos(decl) * cos(ha)).coerceIn(-1.0, 1.0)
        val altitude = 90.0 - Math.toDegrees(acos(cosZenith))
        val azimuth = (Math.toDegrees(atan2(sin(ha), cos(ha) * sin(lat) - kotlin.math.tan(decl) * cos(lat))) + 180.0) % 360.0
        return Solar(altitude, azimuth)
    }

    private fun relativeLuminance(altitude: Double, azimuth: Double, sky: Sky): Double {
        if (altitude <= 0.0) return 0.0
        if (sky.type == 16) return overcastRelativeLuminance(altitude)
        val group = typeGroups.getValue(sky.type)
        val (a, b) = gradation.getValue(group.first)
        val (c, d, e) = indicatrix.getValue(group.second)
        val z = Math.toRadians(90.0 - altitude)
        val zs = Math.toRadians(90.0 - sky.sun.altitude)
        val da = Math.toRadians(azimuth - sky.sun.azimuth)
        val cosChi = (cos(zs) * cos(z) + sin(zs) * sin(z) * cos(da)).coerceIn(-1.0, 1.0)
        val chi = acos(cosChi)
        val cosZ = max(1e-9, cos(z))
        val grad = (1.0 + a * exp(b / cosZ)) / (1.0 + a * exp(b))
        fun indic(angle: Double) = 1.0 + c * (exp(d * angle) - exp(d * PI / 2.0)) + e * cos(angle) * cos(angle)
        val fs = indic(zs)
        require(kotlin.math.abs(fs) >= 1e-12) { "Degenerate CIE sky indicatrix normalization" }
        return max(0.0, grad * indic(chi) / fs)
    }

    internal fun overcastRelativeLuminance(altitudeDeg: Double): Double {
        require(altitudeDeg.isFinite() && altitudeDeg in 0.0..90.0)
        return (1.0 + 2.0 * sin(Math.toRadians(altitudeDeg))) / 3.0
    }

    private fun horizontalNormalization(type: Int, sun: Solar, r: Resolution): Double {
        val da = (PI / 2.0) / r.skyAltitudeSteps
        val dz = 2.0 * PI / r.skyAzimuthSteps
        var total = 0.0
        for (i in 0 until r.skyAltitudeSteps) {
            val alt = (i + 0.5) * da
            val weight = sin(alt) * cos(alt) * da * dz
            for (j in 0 until r.skyAzimuthSteps) {
                val az = sun.azimuth + j.toDouble() / r.skyAzimuthSteps * 360.0 - 180.0
                total += relativeLuminance(Math.toDegrees(alt), az, Sky(type, 1.0, sun)) * weight
            }
        }
        return total
    }

    private fun localBasis(azimuthDeg: Double): Pair<Pair<Double, Double>, Pair<Double, Double>> {
        val a = Math.toRadians(normalizeAzimuth(azimuthDeg))
        val outward = sin(a) to cos(a)
        return (cos(a) to -sin(a)) to (-outward.first to -outward.second)
    }

    private fun directionAzAlt(dx: Double, dy: Double, dz: Double, windowAz: Double): Pair<Double, Double> {
        val (t, inward) = localBasis(windowAz)
        val east = t.first * dx + inward.first * dy
        val north = t.second * dx + inward.second * dy
        return (Math.toDegrees(atan2(east, north)) + 360.0) % 360.0 to Math.toDegrees(atan2(dz, hypot(east, north)))
    }

    private fun bearingNormal(az: Double, el: Double, windowAz: Double): V {
        val a = Math.toRadians(az); val e = Math.toRadians(el)
        val world = V(cos(e) * sin(a), cos(e) * cos(a), sin(e))
        val (t, inward) = localBasis(windowAz)
        return V(world.x * t.first + world.y * t.second, world.x * inward.first + world.y * inward.second, world.z).normalized()
    }

    private fun makeEye(input: Input): Pair<V, V> {
        val b = input.eye; val w = input.window
        val yaw = Math.toRadians(b.rotationDeg)
        val x = b.lateralOffsetM + b.headEndSign * b.headOffsetFromCenterM * sin(yaw)
        val y = b.distanceFromWindowM + b.headEndSign * b.headOffsetFromCenterM * cos(yaw)
        // Match the canonical Python write_profile() room-boundary contract:
        // lateral walls are inclusive; near/far depth and floor/ceiling are strict.
        val room = input.room
        require(x.isFinite() && x in -room.widthM / 2.0..room.widthM / 2.0) {
            "Computed eye point is outside the room width; check bed position/rotation"
        }
        require(y.isFinite() && y > 0.0 && y < room.depthM) {
            "Computed eye point is outside the room depth; check bed distance/rotation"
        }
        require(b.heightAboveFloorM > 0.0 && b.heightAboveFloorM < room.heightM) {
            "Eye height must be within the room"
        }
        val az = b.planeAzimuthDeg ?: directionAzAlt(-x, -y,
            w.sillHeightM + w.heightM / 2.0 - b.heightAboveFloorM, w.azimuthDeg).first
        return V(x, y, b.heightAboveFloorM) to bearingNormal(az, b.planeElevationDeg, w.azimuthDeg)
    }

    private fun makeWindowPatches(w: Window, r: Resolution): List<WindowPatch> {
        val width = w.widthM * w.openAreaFraction
        val height = w.heightM * w.openAreaFraction
        val area = width * height / (r.windowGridX * r.windowGridZ)
        val z0 = w.sillHeightM + (w.heightM - height) / 2.0
        return buildList {
            for (ix in 0 until r.windowGridX) for (iz in 0 until r.windowGridZ) {
                add(WindowPatch(V(-width / 2.0 + (ix + 0.5) * width / r.windowGridX, 0.0,
                    z0 + (iz + 0.5) * height / r.windowGridZ), area))
            }
        }
    }

    private fun surfaceGrid(
        origin: V, u: V, v: V, uLength: Double, vLength: Double, nu: Int, nv: Int,
        normal: V, reflectance: Double
    ): List<SurfacePatch> {
        val area = uLength * vLength / (nu * nv)
        return buildList {
            for (i in 0 until nu) for (j in 0 until nv) {
                add(SurfacePatch(origin + u * ((i + 0.5) * uLength / nu) + v * ((j + 0.5) * vLength / nv), normal, area, reflectance))
            }
        }
    }

    private fun makeRoomPatches(room: Room, win: Window, r: Resolution): List<SurfacePatch> {
        val w = room.widthM; val d = room.depthM; val h = room.heightM
        require(win.widthM <= w && win.sillHeightM + win.heightM <= h) { "Window aperture must fit the near wall" }
        val nx = r.roomGridX; val ny = r.roomGridY; val nz = r.roomGridZ
        return buildList {
            addAll(surfaceGrid(V(-w / 2, 0.0, 0.0), V(0.0, 1.0, 0.0), V(0.0, 0.0, 1.0), d, h, ny, nz, V(1.0, 0.0, 0.0), room.wallReflectance))
            addAll(surfaceGrid(V(w / 2, 0.0, 0.0), V(0.0, 1.0, 0.0), V(0.0, 0.0, 1.0), d, h, ny, nz, V(-1.0, 0.0, 0.0), room.wallReflectance))
            addAll(surfaceGrid(V(-w / 2, d, 0.0), V(1.0, 0.0, 0.0), V(0.0, 0.0, 1.0), w, h, nx, nz, V(0.0, -1.0, 0.0), room.wallReflectance))
            addAll(surfaceGrid(V(-w / 2, 0.0, 0.0), V(1.0, 0.0, 0.0), V(0.0, 1.0, 0.0), w, d, nx, ny, V(0.0, 0.0, 1.0), room.floorReflectance))
            addAll(surfaceGrid(V(-w / 2, 0.0, h), V(1.0, 0.0, 0.0), V(0.0, 1.0, 0.0), w, d, nx, ny, V(0.0, 0.0, -1.0), room.ceilingReflectance))
            val side = (w - win.widthM) / 2.0
            if (side > 0.0) {
                addAll(surfaceGrid(V(-w / 2, 0.0, 0.0), V(1.0, 0.0, 0.0), V(0.0, 0.0, 1.0), side, h, max(1, nx / 2), nz, V(0.0, 1.0, 0.0), room.windowWallReflectance))
                addAll(surfaceGrid(V(win.widthM / 2, 0.0, 0.0), V(1.0, 0.0, 0.0), V(0.0, 0.0, 1.0), side, h, max(1, nx / 2), nz, V(0.0, 1.0, 0.0), room.windowWallReflectance))
            }
            if (win.sillHeightM > 0.0) addAll(surfaceGrid(V(-win.widthM / 2, 0.0, 0.0), V(1.0, 0.0, 0.0), V(0.0, 0.0, 1.0), win.widthM, win.sillHeightM, nx, max(1, nz / 2), V(0.0, 1.0, 0.0), room.windowWallReflectance))
            val above = h - win.sillHeightM - win.heightM
            if (above > 0.0) addAll(surfaceGrid(V(-win.widthM / 2, 0.0, win.sillHeightM + win.heightM), V(1.0, 0.0, 0.0), V(0.0, 0.0, 1.0), win.widthM, above, nx, max(1, nz / 2), V(0.0, 1.0, 0.0), room.windowWallReflectance))
        }
    }

    private fun windowLuminance(receiver: V, pane: V, input: Input, sky: Sky): Pair<Double, Double> {
        val vec = pane - receiver
        val distance = vec.length()
        if (distance <= EPS) return 0.0 to distance
        val direction = vec * (1.0 / distance)
        val (az, alt) = directionAzAlt(direction.x, direction.y, direction.z, input.window.azimuthDeg)
        if (alt <= max(0.0, input.skyline.elevationAt(az))) return 0.0 to distance
        return sky.zenith * relativeLuminance(alt, az, sky) * input.window.visibleTransmittance to distance
    }

    private fun irradianceFromWindow(
        receiver: V, normal: V, panes: List<WindowPatch>, input: Input, sky: Sky
    ): Double {
        var total = 0.0
        for (patch in panes) {
            val (luminance, distance) = windowLuminance(receiver, patch.position, input, sky)
            if (luminance <= 0.0) continue
            val paneToReceiver = (receiver - patch.position) * (1.0 / distance)
            val cosWindow = max(0.0, paneToReceiver.y)
            val receiverToWindow = paneToReceiver * -1.0
            val cosReceiver = max(0.0, normal.dot(receiverToWindow))
            total += luminance * cosWindow * cosReceiver * patch.area / (distance * distance)
        }
        return total
    }

    private fun buildViewFactors(patches: List<SurfacePatch>): Array<DoubleArray> {
        val matrix = Array(patches.size) { DoubleArray(patches.size) }
        for (i in patches.indices) for (j in patches.indices) {
            if (i == j) continue
            val delta = patches[j].position - patches[i].position
            val distance = delta.length()
            if (distance <= EPS) continue
            val direction = delta * (1.0 / distance)
            val cr = max(0.0, patches[i].normal.dot(direction))
            val cs = max(0.0, patches[j].normal.dot(direction * -1.0))
            if (cr > 0.0 && cs > 0.0) matrix[i][j] = cr * cs * patches[j].area / (distance * distance)
        }
        return matrix
    }

    private fun solveRadiosity(
        direct: List<Double>, patches: List<SurfacePatch>, factors: Array<DoubleArray>, r: Resolution
    ): Triple<List<Double>, Int, Boolean> {
        var luminance = patches.indices.map { patches[it].reflectance * max(0.0, direct[it]) / PI }
        for (iteration in 1..r.radiosityMaxIterations) {
            var maxDelta = 0.0
            val updated = patches.indices.map { i ->
                var incident = max(0.0, direct[i])
                for (j in patches.indices) incident += factors[i][j] * luminance[j]
                val value = patches[i].reflectance * incident / PI
                maxDelta = max(maxDelta, kotlin.math.abs(value - luminance[i]))
                value
            }
            luminance = updated
            if (maxDelta <= r.radiosityTolerance) return Triple(luminance, iteration, true)
        }
        return Triple(luminance, r.radiosityMaxIterations, false)
    }

    private fun illuminanceAtEye(eye: V, normal: V, patches: List<SurfacePatch>, luminance: List<Double>): Double {
        var total = 0.0
        for (i in patches.indices) {
            val delta = patches[i].position - eye
            val distance = delta.length()
            if (distance <= EPS) continue
            val direction = delta * (1.0 / distance)
            val cosEye = max(0.0, normal.dot(direction))
            val cosPatch = max(0.0, patches[i].normal.dot(direction * -1.0))
            if (cosEye > 0.0 && cosPatch > 0.0) total += luminance[i] * cosEye * cosPatch * patches[i].area / (distance * distance)
        }
        return total
    }
}
