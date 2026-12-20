package com.example.domain.wake

/** Bounds for editable window geometry, kept in the domain layer for UI and unit-test reuse. */
object WakeConfigGeometryValidation {
    fun errorFeedbackText(localizedError: String?, fallbackError: String?): String? =
        localizedError?.takeIf { it.isNotBlank() } ?: fallbackError?.takeIf { it.isNotBlank() }

    fun maxWindowSillHeightM(roomHeightM: Double, windowHeightM: Double): Double =
        (roomHeightM - windowHeightM).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0

    fun maxWindowHeightM(roomHeightM: Double, sillHeightM: Double): Double =
        (roomHeightM - sillHeightM).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0

    fun minimumRoomHeightM(sillHeightM: Double, windowHeightM: Double): Double =
        (sillHeightM + windowHeightM).takeIf { it.isFinite() } ?: Double.POSITIVE_INFINITY
}
