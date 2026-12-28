package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.feature.worldclock.GlobeGeometry
import com.example.feature.worldclock.WorldGeoData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlobeGeometryRobolectricTest {

    @Test
    fun loadsNaturalEarth110mBinaryAssetCompletely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val geo = WorldGeoData.load(context)
        assertEquals(127, geo.landRings.size)
        assertEquals(24, geo.lakeRings.size)
        assertTrue("Every loaded lake ring must contain at least three 3D points",
            geo.lakeRings.all { it.size >= 9 && it.size % 3 == 0 })
        assertEquals(333, geo.borderLines.size)
    }

    @Test
    fun clipsAllLandLakesAndBordersSafelyFromSixViewpoints() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val geo = WorldGeoData.load(context)
        val viewpoints = listOf(
            0.42f to -0.65f,   // Moscow / Europe default
            0.0f to 3.14159f,  // Pacific / Antimeridian
            1.45f to 0.0f,     // North Pole
            -1.45f to 0.0f,    // South Pole (Antarctica)
            0.25f to 0.0f,     // Atlantic / Prime Meridian
            0.45f to 1.65f     // Americas
        )

        viewpoints.forEach { (rotX, rotY) ->
            var visibleLoops = 0
            geo.landRings.forEach { ring ->
                val loops = GlobeGeometry.clipPolygonToFrontHemisphere(ring, rotX, rotY)
                loops.forEach { loop ->
                    visibleLoops++
                    assertTrue("Loop must have >= 3 pts", loop.size >= 3)
                    loop.forEach { p ->
                        assertFalse(p.x.isNaN() || p.y.isNaN())
                        assertTrue("Point outside unit circle: ${hypot(p.x, p.y)}", hypot(p.x, p.y) <= 1.005f)
                    }
                }
            }
            assertTrue("Expected visible land loops at ($rotX, $rotY)", visibleLoops > 0)

            geo.borderLines.forEach { line ->
                val runs = GlobeGeometry.clipPolylineToFrontHemisphere(line, rotX, rotY)
                runs.forEach { run ->
                    run.forEach { p ->
                        assertFalse(p.x.isNaN() || p.y.isNaN())
                        assertTrue(hypot(p.x, p.y) <= 1.005f)
                    }
                }
            }
        }
    }

    @Test
    fun antarcticaVisibleFromSouthPoleAndHiddenFromNorthPole() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val geo = WorldGeoData.load(context)
        val antarctica = geo.landRings[7] // verified main Antarctica ring
        assertTrue(antarctica.size >= 500 * 3)

        val southLoops = GlobeGeometry.clipPolygonToFrontHemisphere(antarctica, rotX = -1.55f, rotY = 0f)
        val northLoops = GlobeGeometry.clipPolygonToFrontHemisphere(antarctica, rotX = 1.55f, rotY = 0f)

        assertEquals(1, southLoops.size)
        assertTrue(northLoops.isEmpty())
    }

    @Test
    fun shadowCapCoversNightHemisphereCorrectly() {
        // Sun directly at +Z (viewer noon): night hemisphere is on the back => cap empty on front
        val noonCap = GlobeGeometry.buildShadowCap(0.0, 0.0, 1.0, rotX = 0f, rotY = 0f, altitudeRad = 0.0)
        assertTrue(noonCap.isEmpty())

        // Sun directly at -Z (viewer midnight): night hemisphere covers entire front disk
        val midnightCap = GlobeGeometry.buildShadowCap(0.0, 0.0, -1.0, rotX = 0f, rotY = 0f, altitudeRad = 0.0)
        assertTrue(midnightCap.size >= 48)

        // Sun at +X (east limb): terminator splits disk vertically along x = 0
        val duskCap = GlobeGeometry.buildShadowCap(1.0, 0.0, 0.0, rotX = 0f, rotY = 0f, altitudeRad = 0.0)
        assertTrue(duskCap.isNotEmpty())
        assertTrue(duskCap.all { it.x <= 0.02f })
    }

    @Test
    fun realEarthReliefTextureLoadsAndShadesLightAndDarkMasks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tex = com.example.feature.worldclock.GlobeTextureData.load(context)
        assertTrue("GlobeTextureData should load bundled Earth relief maps", tex != null)
        assertEquals(1024, tex!!.width)
        assertEquals(512, tex.height)

        val size = 64
        val buf = IntArray(size * size)
        // Sun at +X (east half lit, west half night)
        tex.renderGlobePixels(buf, size, rotX = 0.2f, rotY = -0.5f, zoom = 1.0f, sunX = 1.0, sunY = 0.0, sunZ = 0.0, isDarkTheme = false)
        val centerIdx = (size / 2) * size + (size / 2 + 12)
        val nightIdx = (size / 2) * size + (size / 2 - 12)
        fun luma(px: Int): Int = ((px ushr 16) and 0xFF) + ((px ushr 8) and 0xFF) + (px and 0xFF)
        assertTrue("Light theme sunlit side must be brighter than night shadow mask", luma(buf[centerIdx]) > luma(buf[nightIdx]))

        tex.renderGlobePixels(buf, size, rotX = 0.2f, rotY = -0.5f, zoom = 1.0f, sunX = 1.0, sunY = 0.0, sunZ = 0.0, isDarkTheme = true)
        assertTrue("Dark theme sunlit light mask must be brighter than night side", luma(buf[centerIdx]) > luma(buf[nightIdx]))
    }
}
