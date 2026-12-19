package com.example.data.local

import kotlin.math.sin
import kotlin.math.cos

/** Rejects room geometry that cannot be represented by the canonical Python room model. */
internal fun WakeConfigEntity.withPythonCompatibleGeometry(): WakeConfigEntity {
    fun requireFinite(name: String, value: Double) {
        require(value.isFinite()) { "$name must be finite" }
    }

    fun requirePositive(name: String, value: Double) {
        requireFinite(name, value)
        require(value > 0.0) { "$name must be positive" }
    }

    listOf(
        "roomWidthM" to roomWidthM,
        "roomDepthM" to roomDepthM,
        "roomHeightM" to roomHeightM,
        "windowWidthM" to windowWidthM,
        "windowHeightM" to windowHeightM,
        "windowSillHeightM" to windowSillHeightM,
        "windowAzimuthDeg" to windowAzimuthDeg,
        "windowTransmittance" to windowTransmittance,
        "windowOpenAreaFraction" to windowOpenAreaFraction,
        "bedDistanceFromWindowM" to bedDistanceFromWindowM,
        "bedLateralOffsetM" to bedLateralOffsetM,
        "bedRotationDeg" to bedRotationDeg,
        "headOffsetFromCenterM" to headOffsetFromCenterM,
        "headEndSign" to headEndSign,
        "eyeHeightAboveFloorM" to eyeHeightAboveFloorM,
        "eyePlaneElevationDeg" to eyePlaneElevationDeg,
        "observerGroundElevationM" to observerGroundElevationM,
        "floorToFloorM" to floorToFloorM,
        "windowHeightAboveGroundM" to windowHeightAboveGroundM,
        "windowOffsetEastM" to windowOffsetEastM,
        "windowOffsetNorthM" to windowOffsetNorthM
    ).forEach { (name, value) -> requireFinite(name, value) }

    requirePositive("roomWidthM", roomWidthM)
    requirePositive("roomDepthM", roomDepthM)
    requirePositive("roomHeightM", roomHeightM)
    requirePositive("windowWidthM", windowWidthM)
    requirePositive("windowHeightM", windowHeightM)
    requirePositive("floorToFloorM", floorToFloorM)
    require(windowHeightAboveGroundM >= 0.0) { "windowHeightAboveGroundM must be non-negative" }

    require(windowWidthM <= roomWidthM) { "Window width cannot exceed room width" }
    require(windowSillHeightM >= 0.0 && windowSillHeightM + windowHeightM <= roomHeightM) {
        "Window opening must fit between the room floor and ceiling"
    }
    // The reference model treats bearings periodically (window azimuth modulo 360).
    require(windowTransmittance in 0.0..1.0) { "windowTransmittance must be in [0, 1]" }
    require(windowOpenAreaFraction > 0.0 && windowOpenAreaFraction <= 1.0) {
        "windowOpenAreaFraction must be in (0, 1]"
    }

    listOf(
        "reflectanceWalls" to reflectanceWalls,
        "reflectanceFloor" to reflectanceFloor,
        "reflectanceCeiling" to reflectanceCeiling,
        "reflectanceWindowWall" to reflectanceWindowWall
    ).forEach { (name, value) ->
        requireFinite(name, value)
        require(value >= 0.0 && value < 1.0) { "$name must be in [0, 1)" }
    }

    require(bedDistanceFromWindowM >= 0.0 && bedDistanceFromWindowM <= roomDepthM) {
        "Bed centre must be inside the room depth"
    }
    require(bedLateralOffsetM >= -roomWidthM / 2.0 && bedLateralOffsetM <= roomWidthM / 2.0) {
        "Bed centre must be inside the room width"
    }
    require(headOffsetFromCenterM >= 0.0) { "headOffsetFromCenterM must be non-negative" }
    require(headEndSign == -1.0 || headEndSign == 1.0) { "headEndSign must be -1 or 1" }
    require(eyeHeightAboveFloorM > 0.0 && eyeHeightAboveFloorM < roomHeightM) {
        "Eye height must be inside the room"
    }
    require(eyePlaneElevationDeg in -90.0..90.0) { "eyePlaneElevationDeg must be in [-90, 90]" }
    eyePlaneAzimuthDeg?.let { azimuth ->
        requireFinite("eyePlaneAzimuthDeg", azimuth)
    }

    // Match compute_eye_geometry(): the head point is offset along the rotated bed axis.
    val yaw = Math.toRadians(bedRotationDeg)
    val eyeX = bedLateralOffsetM + headEndSign * headOffsetFromCenterM * sin(yaw)
    val eyeY = bedDistanceFromWindowM + headEndSign * headOffsetFromCenterM * cos(yaw)
    require(eyeX.isFinite() && eyeX >= -roomWidthM / 2.0 && eyeX <= roomWidthM / 2.0) {
        "Computed eye point is outside the room width; check bed position/rotation"
    }
    require(eyeY.isFinite() && eyeY > 0.0 && eyeY < roomDepthM) {
        "Computed eye point is outside the room depth; check bed distance/rotation"
    }

    // Validation is deliberately non-mutating: impossible measurements must remain visible as errors.
    return this
}
