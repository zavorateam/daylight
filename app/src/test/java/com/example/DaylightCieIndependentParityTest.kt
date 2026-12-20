package com.example

import com.example.domain.wake.DaylightCieModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Independent end-to-end parity fixtures evaluated with
 * public/assets/aistudio/daylight_wakeup_model_bcdf57f7.py's
 * make_sky_state/compute_eye_geometry/compute_one_timestep pipeline.
 *
 * The fixtures deliberately vary location, solar position, facade bearing,
 * skyline shape, bed yaw, and eye-plane bearing/elevation. Expected lux values
 * are the Python reference's six-decimal CSV outputs, not Kotlin-derived data.
 */
class DaylightCieIndependentParityTest {
    private data class Fixture(
        val name: String,
        val timestamp: String,
        val latitude: Double,
        val longitude: Double,
        val facadeAzimuth: Double,
        val skyType: Int,
        val skylineAzimuths: List<Double>,
        val skylineElevations: List<Double>,
        val bedRotation: Double,
        val eyePlaneAzimuth: Double,
        val eyePlaneElevation: Double,
        val expectedSunAltitude: Double,
        val expectedSunAzimuth: Double,
        val expectedDirectLux: Double,
        val expectedReflectedLux: Double,
        val expectedTotalLux: Double,
        val expectedRadiosityIterations: Int
    )

    private fun input(fixture: Fixture, diffuseLux: Double = 12_000.0) =
        DaylightCieModel.Input(
            timestamp = Instant.parse(fixture.timestamp),
            temporalSupport = DaylightCieModel.TemporalSupport.POINT_OBSERVATION,
            diffuse = DaylightCieModel.DiffuseInput.IlluminanceLux(diffuseLux),
            diffuseSource = "independent-python-parity-fixture:${fixture.name}",
            cieSkyType = fixture.skyType,
            location = DaylightCieModel.Location(
                fixture.latitude,
                fixture.longitude,
                ZoneId.of("UTC")
            ),
            window = DaylightCieModel.Window(
                azimuthDeg = fixture.facadeAzimuth,
                widthM = 1.4,
                heightM = 1.2,
                sillHeightM = 0.7,
                visibleTransmittance = 0.68,
                openAreaFraction = 1.0
            ),
            room = DaylightCieModel.Room(
                widthM = 3.6,
                depthM = 4.8,
                heightM = 2.7,
                wallReflectance = 0.52,
                floorReflectance = 0.28,
                ceilingReflectance = 0.74,
                windowWallReflectance = 0.48
            ),
            eye = DaylightCieModel.Eye(
                distanceFromWindowM = 2.2,
                lateralOffsetM = 0.25,
                rotationDeg = fixture.bedRotation,
                headOffsetFromCenterM = 0.35,
                headEndSign = 1.0,
                heightAboveFloorM = 1.15,
                planeAzimuthDeg = fixture.eyePlaneAzimuth,
                planeElevationDeg = fixture.eyePlaneElevation
            ),
            skyline = DaylightCieModel.SkylineProfile(
                fixture.skylineAzimuths,
                fixture.skylineElevations,
                "independent-python-fixture:${fixture.name}"
            ),
            geometryProvenance = "independent-python-fixture-geometry",
            resolution = DaylightCieModel.Resolution(
                windowGridX = 2,
                windowGridZ = 2,
                roomGridX = 2,
                roomGridY = 2,
                roomGridZ = 2,
                radiosityMaxIterations = 60,
                radiosityTolerance = 1e-7,
                skyAltitudeSteps = 18,
                skyAzimuthSteps = 72
            )
        )

    private val fixtures = listOf(
        Fixture(
            name = "london-summer-south",
            timestamp = "2026-06-21T12:00:00Z",
            latitude = 51.5,
            longitude = 0.0,
            facadeAzimuth = 180.0,
            skyType = 5,
            skylineAzimuths = listOf(0.0, 90.0, 180.0, 270.0),
            skylineElevations = listOf(1.0, 0.0, 2.0, 0.0),
            bedRotation = 18.0,
            eyePlaneAzimuth = 165.0,
            eyePlaneElevation = 8.0,
            expectedSunAltitude = 61.950877,
            expectedSunAzimuth = 179.352158,
            expectedDirectLux = 301.931519,
            expectedReflectedLux = 142.642109,
            expectedTotalLux = 444.573628,
            expectedRadiosityIterations = 41
        ),
        Fixture(
            name = "moscow-winter-southwest",
            timestamp = "2026-12-21T09:00:00Z",
            latitude = 55.684391,
            longitude = 37.678478,
            facadeAzimuth = 225.0,
            skyType = 9,
            skylineAzimuths = listOf(0.0, 60.0, 120.0, 180.0, 240.0, 300.0),
            skylineElevations = listOf(0.0, 1.0, 2.0, 1.0, 0.0, 1.0),
            bedRotation = -12.0,
            eyePlaneAzimuth = 205.0,
            eyePlaneElevation = 0.0,
            expectedSunAltitude = 10.686998,
            expectedSunAzimuth = 173.685170,
            expectedDirectLux = 588.378485,
            expectedReflectedLux = 227.630324,
            expectedTotalLux = 816.008809,
            expectedRadiosityIterations = 42
        ),
        Fixture(
            name = "sydney-equinox-east",
            timestamp = "2026-09-22T06:00:00Z",
            latitude = -33.8688,
            longitude = 151.2093,
            facadeAzimuth = 90.0,
            skyType = 4,
            skylineAzimuths = listOf(0.0, 45.0, 90.0, 135.0, 180.0, 225.0, 270.0, 315.0),
            skylineElevations = listOf(0.0, 1.0, 2.0, 1.0, 0.0, 1.0, 0.0, 1.0),
            bedRotation = 24.0,
            eyePlaneAzimuth = 75.0,
            eyePlaneElevation = 22.0,
            expectedSunAltitude = 21.698547,
            expectedSunAzimuth = 286.481077,
            expectedDirectLux = 172.710259,
            expectedReflectedLux = 86.199608,
            expectedTotalLux = 258.909867,
            expectedRadiosityIterations = 40
        ),
        Fixture(
            name = "london-winter-south-blocked-sun",
            timestamp = "2026-12-21T12:00:00Z",
            latitude = 51.5,
            longitude = 0.0,
            facadeAzimuth = 180.0,
            skyType = 5,
            skylineAzimuths = listOf(
                0.0, 90.0, 160.5156819698719, 180.5156819698719, 200.5156819698719, 270.0
            ),
            skylineElevations = listOf(2.0, 2.0, 35.0, 40.0, 35.0, 2.0),
            bedRotation = 18.0,
            eyePlaneAzimuth = 165.0,
            eyePlaneElevation = 8.0,
            expectedSunAltitude = 15.078589,
            expectedSunAzimuth = 180.515682,
            expectedDirectLux = 0.0,
            expectedReflectedLux = 92.262593,
            expectedTotalLux = 92.262593,
            expectedRadiosityIterations = 40
        )
    )

    @Test
    fun variedLocationsFacadesSkylinesAndEyePlanesMatchPythonReference() {
        fixtures.forEach { fixture ->
            val result = DaylightCieModel.calculate(input(fixture))
            assertEquals("${fixture.name}: sun altitude", fixture.expectedSunAltitude, result.sunAltitudeDeg, 1e-6)
            assertEquals("${fixture.name}: sun azimuth", fixture.expectedSunAzimuth, result.sunAzimuthDeg, 1e-6)
            assertEquals("${fixture.name}: sky type", fixture.skyType, result.cieSkyTypeUsed)
            assertEquals("${fixture.name}: direct lux", fixture.expectedDirectLux, result.directWindowDiffuseLux, 2e-4)
            assertEquals("${fixture.name}: reflected lux", fixture.expectedReflectedLux, result.roomReflectedDiffuseLux, 2e-4)
            assertEquals("${fixture.name}: total lux", fixture.expectedTotalLux, result.eyePlaneTotalDiffuseLux, 2e-4)
            assertEquals("${fixture.name}: radiosity iterations", fixture.expectedRadiosityIterations, result.radiosityIterations)
            assertTrue("${fixture.name}: radiosity must converge", result.radiosityConverged)
        }
    }

    @Test
    fun irregularWeatherSamplesInterpolateDhiAndChooseNearestSkyType() {
        val fixture = fixtures.first()
        val first = input(fixture, diffuseLux = 6_000.0).copy(
            timestamp = Instant.parse("2026-06-21T08:00:00Z"),
            cieSkyType = 5
        )
        val middle = input(fixture, diffuseLux = 12_000.0).copy(
            timestamp = Instant.parse("2026-06-21T10:30:00Z"),
            cieSkyType = 9
        )
        val last = input(fixture, diffuseLux = 9_000.0).copy(
            timestamp = Instant.parse("2026-06-21T11:15:00Z"),
            cieSkyType = 4
        )

        val profile = DaylightCieModel.calculateProfile(
            inputs = listOf(first, middle, last),
            stepMinutes = 45
        )

        assertEquals(6, profile.samples.size)
        assertEquals(9_600.0, profile.samples[2].diffuseHorizontalIlluminanceLux, 1e-9)
        assertEquals(11_400.0, profile.samples[3].diffuseHorizontalIlluminanceLux, 1e-9)
        assertEquals(9, profile.samples[3].cieSkyTypeUsed)
        assertEquals(10_000.0, profile.samples[4].diffuseHorizontalIlluminanceLux, 1e-9)
        assertEquals(4, profile.samples[4].cieSkyTypeUsed)
        assertEquals("linear-interpolation", profile.samples[4].diffuseSource)
    }

    @Test
    fun nonFlatSkylineInterpolationIsCircularAndUsesHighestDuplicateObstruction() {
        val skyline = DaylightCieModel.SkylineProfile(
            azimuthsDeg = listOf(350.0, 10.0, 90.0, 180.0, 270.0, -10.0),
            obstructionElevationsDeg = listOf(10.0, 30.0, 8.0, 18.0, 4.0, 20.0),
            provenance = "independent-survey-fixture"
        )

        assertEquals(25.0, skyline.elevationAt(0.0), 1e-12)
        assertEquals(22.5, skyline.elevationAt(355.0), 1e-12)
        assertEquals(13.0, skyline.elevationAt(135.0), 1e-12)
        assertEquals(25.0, skyline.elevationAt(-360.0), 1e-12)
    }

    @Test
    fun measuredSkylineBlocksSunDirectionAndWindowRaysWhileDiffuseReflectionsRemain() {
        val fixture = fixtures.last()
        val input = input(fixture)
        val result = DaylightCieModel.calculate(input)
        val obstructionAtSun = input.skyline.elevationAt(result.sunAzimuthDeg)

        assertEquals(fixture.expectedSunAltitude, result.sunAltitudeDeg, 1e-6)
        assertEquals(fixture.expectedSunAzimuth, result.sunAzimuthDeg, 1e-6)
        assertTrue(
            "measured skyline must obstruct the solar direction",
            result.sunAltitudeDeg < obstructionAtSun
        )
        assertEquals(40.0, obstructionAtSun, 1e-9)
        assertEquals("blocked eye-plane window contribution", 0.0, result.directWindowDiffuseLux, 0.0)
        assertEquals("diffuse room reflections remain", fixture.expectedReflectedLux, result.roomReflectedDiffuseLux, 2e-4)
        assertEquals(fixture.expectedTotalLux, result.eyePlaneTotalDiffuseLux, 2e-4)
        assertEquals(fixture.expectedRadiosityIterations, result.radiosityIterations)
        assertTrue("radiosity must converge", result.radiosityConverged)
    }

    @Test
    fun solarPositionAndLuxAreInvariantAcrossUtcAndSummerDstZones() {
        val fixture = fixtures.first()
        val utcInput = input(fixture)
        val londonSummerInput = utcInput.copy(
            location = utcInput.location.copy(timeZone = ZoneId.of("Europe/London"))
        )

        // The same Instant is the same physical moment worldwide. ZoneId only
        // changes its civil-time representation; solar geometry is determined
        // by UTC time and geographic coordinates, not the observer's clock zone.
        assertEquals(0, utcInput.timestamp.atZone(utcInput.location.timeZone).offset.totalSeconds)
        assertEquals(
            "London must be observing summer DST for this fixture",
            3_600,
            londonSummerInput.timestamp.atZone(londonSummerInput.location.timeZone).offset.totalSeconds
        )

        val utcResult = DaylightCieModel.calculate(utcInput)
        val londonSummerResult = DaylightCieModel.calculate(londonSummerInput)

        assertEquals("sun altitude", utcResult.sunAltitudeDeg, londonSummerResult.sunAltitudeDeg, 1e-12)
        assertEquals("sun azimuth", utcResult.sunAzimuthDeg, londonSummerResult.sunAzimuthDeg, 1e-12)
        assertEquals("zenith luminance", utcResult.zenithLuminanceCdPerM2, londonSummerResult.zenithLuminanceCdPerM2, 1e-12)
        assertEquals("window diffuse lux", utcResult.directWindowDiffuseLux, londonSummerResult.directWindowDiffuseLux, 1e-12)
        assertEquals("room reflected lux", utcResult.roomReflectedDiffuseLux, londonSummerResult.roomReflectedDiffuseLux, 1e-12)
        assertEquals("eye-plane total lux", utcResult.eyePlaneTotalDiffuseLux, londonSummerResult.eyePlaneTotalDiffuseLux, 1e-12)
    }
}
