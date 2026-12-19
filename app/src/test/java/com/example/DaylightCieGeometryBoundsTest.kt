package com.example

import com.example.domain.wake.DaylightCieModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * Geometry contract fixtures based on canonical Python write_profile() lines
 * 904-910. Python accepts x on either side wall, but requires 0 < y < depth
 * and 0 < z < height. These tests specify that reference contract for Kotlin.
 *
 * Shared open-area semantic note (Python make_window_patches() lines 448-461;
 * Kotlin makeWindowPatches() lines 382-391): openAreaFraction multiplies BOTH
 * width and height. At 0.5 each dimension is halved, so physical patch area is
 * 0.5 * 0.5 = 0.25 of the nominal area. This documents current cross-language
 * behavior only; it does not endorse treating an area fraction as a linear
 * scale on both dimensions. Room-wall aperture geometry is still based on the
 * nominal window dimensions, so this is also a shared semantic consistency
 * issue, not a claim that the entire room transfer is physically equivalent.
 */
class DaylightCieGeometryBoundsTest {
    private val roomWidth = 4.0
    private val roomDepth = 5.0
    private val roomHeight = 3.0

    @Test
    fun skylineInterpolationWrapsAcrossNorthAzimuth() {
        val profile = DaylightCieModel.SkylineProfile(
            azimuthsDeg = listOf(45.0, 135.0, 225.0, 315.0),
            obstructionElevationsDeg = listOf(10.0, 20.0, 30.0, 40.0),
            provenance = "wrap-regression"
        )
        assertEquals(25.0, profile.elevationAt(0.0), 1e-9)
        assertEquals(28.3333333333, profile.elevationAt(350.0), 1e-8)
    }

    private fun input(
        distanceFromWindow: Double = 2.0,
        lateralOffset: Double = 0.0,
        eyeHeight: Double = 1.5,
        windowWidth: Double = 1.2,
        windowHeight: Double = 1.0,
        sillHeight: Double = 0.5,
        openAreaFraction: Double = 1.0
    ) = DaylightCieModel.Input(
        timestamp = Instant.parse("2026-06-21T12:00:00Z"),
        temporalSupport = DaylightCieModel.TemporalSupport.POINT_OBSERVATION,
        diffuse = DaylightCieModel.DiffuseInput.IlluminanceLux(10_000.0),
        diffuseSource = "geometry-bounds-reference",
        cieSkyType = 16,
        location = DaylightCieModel.Location(51.5, 0.0, ZoneId.of("UTC")),
        window = DaylightCieModel.Window(
            azimuthDeg = 0.0,
            widthM = windowWidth,
            heightM = windowHeight,
            sillHeightM = sillHeight,
            visibleTransmittance = 0.7,
            openAreaFraction = openAreaFraction
        ),
        room = DaylightCieModel.Room(
            roomWidth, roomDepth, roomHeight, 0.5, 0.3, 0.7, 0.5
        ),
        eye = DaylightCieModel.Eye(
            distanceFromWindowM = distanceFromWindow,
            lateralOffsetM = lateralOffset,
            rotationDeg = 0.0,
            headOffsetFromCenterM = 0.0,
            headEndSign = 1.0,
            heightAboveFloorM = eyeHeight,
            planeAzimuthDeg = 180.0,
            planeElevationDeg = 90.0
        ),
        skyline = DaylightCieModel.SkylineProfile(
            listOf(0.0, 90.0, 180.0, 270.0),
            listOf(0.0, 0.0, 0.0, 0.0),
            "flat-test-horizon"
        ),
        geometryProvenance = "fixed-test-room",
        resolution = DaylightCieModel.Resolution(
            windowGridX = 2,
            windowGridZ = 2,
            roomGridX = 1,
            roomGridY = 1,
            roomGridZ = 1,
            radiosityMaxIterations = 10,
            skyAltitudeSteps = 12,
            skyAzimuthSteps = 48
        )
    )

    @Test
    fun rejectsEyeOutsideEitherLateralRoomWall() {
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(lateralOffset = -roomWidth / 2.0 - 0.01))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(lateralOffset = roomWidth / 2.0 + 0.01))
        }
    }

    @Test
    fun rejectsEyeAtOrOutsideNearAndFarDepthBoundaries() {
        // Python write_profile requires 0 < eye.y < room.depth (strict at both ends).
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(distanceFromWindow = 0.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(distanceFromWindow = roomDepth))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(distanceFromWindow = roomDepth + 0.01))
        }
    }

    @Test
    fun rejectsEyeAtOrOutsideFloorAndCeilingBoundaries() {
        // Python write_profile requires 0 < eye.z < room.height (strict at both ends).
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(eyeHeight = 0.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(eyeHeight = roomHeight))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DaylightCieModel.calculate(input(eyeHeight = roomHeight + 0.01))
        }
    }

    @Test
    fun halfOpenAreaFractionCurrentlyMeansQuarterNominalPaneArea() {
        val fraction = 0.5
        val nominalWidth = 1.2
        val nominalHeight = 1.0
        val nominalSill = 0.5
        val scaled = DaylightCieModel.calculate(
            input(
                windowWidth = nominalWidth,
                windowHeight = nominalHeight,
                sillHeight = nominalSill,
                openAreaFraction = fraction
            )
        )
        // Same effective pane geometry as the current implementation's centered
        // width/height scaling, expressed as an explicit smaller pane.
        val equivalentPane = DaylightCieModel.calculate(
            input(
                windowWidth = nominalWidth * fraction,
                windowHeight = nominalHeight * fraction,
                sillHeight = nominalSill + nominalHeight * (1.0 - fraction) / 2.0,
                openAreaFraction = 1.0
            )
        )

        assertEquals(0.25, fraction * fraction, 0.0)
        assertEquals(
            equivalentPane.directWindowDiffuseLux,
            scaled.directWindowDiffuseLux,
            1e-9
        )
    }
}
