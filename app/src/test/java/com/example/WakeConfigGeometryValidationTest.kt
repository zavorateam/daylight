package com.example

import com.example.data.local.WakeConfigEntity
import com.example.data.local.withPythonCompatibleGeometry
import com.example.domain.WakeUiState
import com.example.domain.wake.DaylightLocationConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class WakeConfigGeometryValidationTest {

    @Test
    fun wakeUiDoesNotPresentCanonicalLocationAsConfirmedUserLocation() {
        val wake = WakeUiState()

        assertEquals(55.684391, wake.latitudeDeg, 0.0)
        assertEquals(37.678478, wake.longitudeDeg, 0.0)
        assertEquals("", wake.addressLabel)
        assertEquals(false, wake.observerLocationConfirmed)
        assertEquals(java.util.TimeZone.getDefault().id, wake.timezone)
        assertEquals("Судостроительная улица, 27к3, Москва, Россия", DaylightLocationConfig.DEFAULT_ADDRESS)
    }

    @Test
    fun canonicalDefaultsAreAcceptedWithoutChangingAnyMeasurement() {
        val config = WakeConfigEntity.createDefault()

        assertEquals(config, config.withPythonCompatibleGeometry())
    }

    @Test
    fun physicallyValidBoundaryGeometryIsAccepted() {
        val config = WakeConfigEntity.createDefault().copy(
            roomWidthM = 4.5,
            roomDepthM = 8.2,
            roomHeightM = 2.65,
            windowAzimuthDeg = 0.0,
            windowWidthM = 4.5,
            windowHeightM = 2.65,
            windowSillHeightM = 0.0,
            windowTransmittance = 1.0,
            windowOpenAreaFraction = 1e-6,
            reflectanceWalls = 0.0,
            reflectanceFloor = 0.0,
            reflectanceCeiling = 0.0,
            reflectanceWindowWall = 0.0,
            bedDistanceFromWindowM = 4.1,
            bedLateralOffsetM = 0.0,
            bedRotationDeg = 90.0,
            headOffsetFromCenterM = 2.25,
            headEndSign = 1.0,
            eyeHeightAboveFloorM = 2.65 / 2.0,
            eyePlaneAzimuthDeg = 359.999,
            eyePlaneElevationDeg = -90.0
        )

        assertEquals(config, config.withPythonCompatibleGeometry())
    }

    @Test
    fun bearingsKeepCanonicalPeriodicSemantics() {
        val config = WakeConfigEntity.createDefault().copy(
            windowAzimuthDeg = -10.0,
            eyePlaneAzimuthDeg = 720.0
        )

        assertEquals(config, config.withPythonCompatibleGeometry())
    }

    @Test
    fun bedCentreMayLieOnRoomBoundaryWhenDerivedEyePointRemainsInside() {
        val base = WakeConfigEntity.createDefault()
        val atWindowWall = base.copy(bedDistanceFromWindowM = 0.0)
        val atFarWall = base.copy(bedDistanceFromWindowM = base.roomDepthM, headEndSign = -1.0)

        assertEquals(atWindowWall, atWindowWall.withPythonCompatibleGeometry())
        assertEquals(atFarWall, atFarWall.withPythonCompatibleGeometry())
    }

    @Test
    fun rejectsNonFiniteAndNonPositiveDimensions() {
        val base = WakeConfigEntity.createDefault()
        listOf(
            base.copy(roomWidthM = 0.0),
            base.copy(roomWidthM = Double.NaN),
            base.copy(roomDepthM = Double.NEGATIVE_INFINITY),
            base.copy(roomHeightM = -1.0),
            base.copy(windowWidthM = 0.0),
            base.copy(windowWidthM = Double.POSITIVE_INFINITY),
            base.copy(windowHeightM = -0.1),
            base.copy(floorToFloorM = 0.0),
            base.copy(windowHeightAboveGroundM = Double.NaN),
            base.copy(windowOffsetEastM = Double.POSITIVE_INFINITY),
            base.copy(windowOffsetNorthM = Double.NaN),
            base.copy(observerGroundElevationM = Double.NEGATIVE_INFINITY)
        ).forEach(::assertRejected)
    }

    @Test
    fun rejectsWindowThatDoesNotFitRoomOrHasInvalidOpticalGeometry() {
        val base = WakeConfigEntity.createDefault()
        listOf(
            base.copy(windowWidthM = base.roomWidthM + 0.001),
            base.copy(windowSillHeightM = -0.001),
            base.copy(windowSillHeightM = base.roomHeightM),
            base.copy(windowHeightM = base.roomHeightM + 0.001, windowSillHeightM = 0.0),
            base.copy(windowAzimuthDeg = Double.NaN),
            base.copy(windowAzimuthDeg = Double.NEGATIVE_INFINITY),
            base.copy(windowTransmittance = -0.001),
            base.copy(windowTransmittance = 1.001),
            base.copy(windowOpenAreaFraction = 0.0),
            base.copy(windowOpenAreaFraction = 1.001),
            base.copy(reflectanceWalls = -0.001),
            base.copy(reflectanceFloor = 1.0),
            base.copy(reflectanceCeiling = Double.NaN),
            base.copy(reflectanceWindowWall = Double.POSITIVE_INFINITY)
        ).forEach(::assertRejected)
    }

    @Test
    fun rejectsBedAndDerivedEyePointsOutsideRoom() {
        val base = WakeConfigEntity.createDefault()
        listOf(
            base.copy(bedDistanceFromWindowM = -0.001),
            base.copy(bedDistanceFromWindowM = base.roomDepthM + 0.001),
            base.copy(bedLateralOffsetM = base.roomWidthM / 2.0 + 0.001),
            base.copy(bedLateralOffsetM = Double.NaN),
            base.copy(bedRotationDeg = Double.POSITIVE_INFINITY),
            base.copy(headOffsetFromCenterM = -0.001),
            base.copy(headEndSign = 0.0),
            base.copy(eyeHeightAboveFloorM = 0.0),
            base.copy(eyeHeightAboveFloorM = base.roomHeightM),
            base.copy(eyePlaneAzimuthDeg = Double.NaN),
            base.copy(eyePlaneAzimuthDeg = Double.POSITIVE_INFINITY),
            base.copy(eyePlaneElevationDeg = -90.001),
            base.copy(eyePlaneElevationDeg = 90.001),
            base.copy(headOffsetFromCenterM = 3.0, bedRotationDeg = 90.0),
            base.copy(headOffsetFromCenterM = 2.0, bedRotationDeg = 0.0),
            base.copy(headOffsetFromCenterM = 8.0, bedRotationDeg = 0.0, headEndSign = -1.0)
        ).forEach(::assertRejected)
    }

    @Test
    fun derivedEyeBoundsAreEnforcedAcrossBedRotations() {
        val base = WakeConfigEntity.createDefault().copy(
            bedDistanceFromWindowM = 4.0,
            bedLateralOffsetM = 0.0,
            headOffsetFromCenterM = 3.0
        )

        for (rotation in 0..345 step 15) {
            val radians = Math.toRadians(rotation.toDouble())
            val eyeX = base.headEndSign * base.headOffsetFromCenterM * kotlin.math.sin(radians)
            if (eyeX < -base.roomWidthM / 2.0 || eyeX > base.roomWidthM / 2.0) {
                assertRejected(base.copy(bedRotationDeg = rotation.toDouble()))
            } else {
                val accepted = base.copy(bedRotationDeg = rotation.toDouble())
                assertEquals(accepted, accepted.withPythonCompatibleGeometry())
            }
        }
    }

    private fun assertRejected(config: WakeConfigEntity) {
        try {
            config.withPythonCompatibleGeometry()
            fail("Expected invalid room geometry to be rejected: $config")
        } catch (_: IllegalArgumentException) {
            // Expected: validation must preserve the invalid input as an explicit error.
        }
    }
}
