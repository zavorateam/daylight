package com.example

import com.example.domain.wake.WakeConfigGeometryValidation
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeConfigGeometryBoundsTest {
    @Test
    fun windowSillCannotPlaceOpeningAboveCeiling() {
        assertEquals(1.4, WakeConfigGeometryValidation.maxWindowSillHeightM(2.6, 1.2), 1e-9)
    }

    @Test
    fun windowHeightCannotExtendAboveCeiling() {
        assertEquals(1.4, WakeConfigGeometryValidation.maxWindowHeightM(2.6, 1.2), 1e-9)
    }

    @Test
    fun roomHeightMustContainSillAndWindowOpening() {
        assertEquals(2.6, WakeConfigGeometryValidation.minimumRoomHeightM(1.2, 1.4), 1e-9)
    }

    @Test
    fun nonFiniteWindowMeasurementsProduceSafeBounds() {
        assertEquals(0.0, WakeConfigGeometryValidation.maxWindowSillHeightM(Double.NaN, 1.0), 0.0)
        assertEquals(0.0, WakeConfigGeometryValidation.maxWindowHeightM(2.0, Double.POSITIVE_INFINITY), 0.0)
        assertEquals(Double.POSITIVE_INFINITY, WakeConfigGeometryValidation.minimumRoomHeightM(Double.NaN, 1.0), 0.0)
    }

    @Test
    fun validationFeedbackPrefersLocalizedText() {
        assertEquals("Localized geometry error", WakeConfigGeometryValidation.errorFeedbackText(
            "Localized geometry error",
            "Raw geometry error"
        ))
    }

    @Test
    fun validationFeedbackFallsBackToRawErrorWhenLocalizedTextIsMissingOrBlank() {
        assertEquals("Raw geometry error", WakeConfigGeometryValidation.errorFeedbackText(null, "Raw geometry error"))
        assertEquals("Raw geometry error", WakeConfigGeometryValidation.errorFeedbackText("  ", "Raw geometry error"))
        assertEquals(null, WakeConfigGeometryValidation.errorFeedbackText(null, null))
    }
}
