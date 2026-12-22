package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.feature.worldclock.WorldGeoData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldGeoAssetRobolectricTest {
  @Test
  fun naturalEarthBinaryLoadsAllThreeGroupsAsFiniteUnitSphereVectors() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val geometry = WorldGeoData.load(context)

    assertEquals(127, geometry.landRings.size)
    assertEquals(24, geometry.lakeRings.size)
    assertEquals(333, geometry.borderLines.size)

    (geometry.landRings + geometry.lakeRings + geometry.borderLines).forEach { points ->
      assertTrue(points.size >= 6)
      assertEquals(0, points.size % 3)
      points.toList().chunked(3).forEach { vector ->
        assertTrue(vector.all(Float::isFinite))
        val lengthSquared = vector.sumOf { (it * it).toDouble() }
        assertTrue("Expected a unit-sphere vector, got $lengthSquared", lengthSquared in 0.998..1.002)
      }
    }
  }
}
