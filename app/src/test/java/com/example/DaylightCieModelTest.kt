package com.example

import com.example.domain.wake.DaylightCieModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Assert.assertThrows
import java.time.Instant
import java.time.ZoneId

class DaylightCieModelTest {
    private fun input(
        windowAzimuth: Double = 0.0,
        diffuse: DaylightCieModel.DiffuseInput = DaylightCieModel.DiffuseInput.IlluminanceLux(10_000.0),
        skyType: Int = 16
    ) = DaylightCieModel.Input(
        timestamp = Instant.parse("2026-06-21T12:00:00Z"),
        temporalSupport = DaylightCieModel.TemporalSupport.POINT_OBSERVATION,
        diffuse = diffuse,
        diffuseSource = "unit-test-observation",
        cieSkyType = skyType,
        location = DaylightCieModel.Location(51.5, 0.0, ZoneId.of("Europe/London")),
        window = DaylightCieModel.Window(windowAzimuth, 1.2, 1.0, 0.8, 0.7, 1.0),
        room = DaylightCieModel.Room(3.0, 4.0, 2.5, 0.5, 0.3, 0.7, 0.5),
        eye = DaylightCieModel.Eye(2.0, 0.0, 0.0, 0.0, 1.0, 1.2, null, 0.0),
        skyline = DaylightCieModel.SkylineProfile(listOf(0.0, 90.0, 180.0, 270.0), listOf(0.0, 0.0, 0.0, 0.0), "test-horizon"),
        geometryProvenance = "unit-test-geometry",
        resolution = DaylightCieModel.Resolution(
            windowGridX = 2, windowGridZ = 2, roomGridX = 1, roomGridY = 1, roomGridZ = 1,
            radiosityMaxIterations = 20, skyAltitudeSteps = 12, skyAzimuthSteps = 48
        )
    )

    @Test
    fun overcastSkyUsesExpectedRelativeLuminanceAndNormalization() {
        assertEquals(1.0 / 3.0, DaylightCieModel.overcastRelativeLuminance(0.0), 1e-12)
        assertEquals(1.0, DaylightCieModel.overcastRelativeLuminance(90.0), 1e-12)
        val result = DaylightCieModel.calculate(input())
        assertEquals(10_000.0 / (7.0 * Math.PI / 9.0), result.zenithLuminanceCdPerM2, 1e-9)
        assertEquals(DaylightCieModel.TemporalSupport.POINT_OBSERVATION, result.temporalSupport)
    }

    @Test
    fun skylineInterpolationWrapsAcrossNorthAndPrecomputesDuplicates() {
        val skyline = DaylightCieModel.SkylineProfile(
            azimuthsDeg = listOf(350.0, 10.0, -10.0),
            obstructionElevationsDeg = listOf(10.0, 30.0, 20.0),
            provenance = "survey"
        )
        assertEquals(25.0, skyline.elevationAt(0.0), 1e-12)
        assertEquals(22.5, skyline.elevationAt(355.0), 1e-12)
        assertEquals(25.0, skyline.elevationAt(-360.0), 1e-12)
    }

    @Test
    fun negativeWindowAzimuthMatchesEquivalentPositiveBearing() {
        val negative = DaylightCieModel.calculate(input(windowAzimuth = -10.0))
        val positive = DaylightCieModel.calculate(input(windowAzimuth = 350.0))
        assertEquals(positive.directWindowDiffuseLux, negative.directWindowDiffuseLux, 1e-9)
        assertEquals(positive.roomReflectedDiffuseLux, negative.roomReflectedDiffuseLux, 1e-9)
    }

    @Test
    fun rejectsInvalidIrradianceEfficacyAndReflectance() {
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(diffuse = DaylightCieModel.DiffuseInput.Irradiance(100.0, 684.0)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(diffuse = DaylightCieModel.DiffuseInput.Irradiance(Double.NaN, 500.0)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.Room(3.0, 4.0, 2.5, 1.0, 0.3, 0.7, 0.5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(diffuse = DaylightCieModel.DiffuseInput.Irradiance(-1.0, 500.0)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.Eye(2.0, 0.0, 0.0, 0.0, 0.5, 1.2, null, 0.0)
        }
        val zero = DaylightCieModel.calculate(
            input(diffuse = DaylightCieModel.DiffuseInput.Irradiance(0.0, 500.0))
        )
        assertEquals(0.0, zero.diffuseHorizontalIlluminanceLux, 0.0)
        assertEquals(0.0, zero.eyePlaneTotalDiffuseLux, 0.0)
    }

    @Test
    fun resultRetainsIrradianceBasisAndEfficacy() {
        val result = DaylightCieModel.calculate(
            input(diffuse = DaylightCieModel.DiffuseInput.Irradiance(20.0, 500.0))
        )
        assertEquals(10_000.0, result.diffuseHorizontalIlluminanceLux, 1e-9)
        assertEquals(20.0, result.diffuseInputValue, 0.0)
        assertEquals(DaylightCieModel.DiffuseBasis.HORIZONTAL_IRRADIANCE_W_M2, result.diffuseInputBasis)
        assertEquals(500.0, result.luminousEfficacyLmPerW!!, 0.0)
        assertTrue(result.diffuseSource.isNotBlank())
    }
}
