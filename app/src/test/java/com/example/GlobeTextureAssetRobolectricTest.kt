package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.feature.worldclock.GlobeTextureData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GlobeTextureAssetRobolectricTest {
  @Test
  fun publicDomainEquirectangularTexturesDecodeAndPreserveReliefSemantics() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val data = GlobeTextureData.load(context)

    assertNotNull("All four globe texture resources must decode", data)
    val textures = requireNotNull(data)
    assertEquals(1024, textures.width)
    assertEquals(512, textures.height)
    assertEquals(1024 * 512, textures.getDayPixels().size)
    assertEquals(1024 * 512, textures.getNightLightPixels().size)
    assertEquals(1024 * 512 * 4, textures.buildNormalWaterBytes().size)

    val openOcean = textures.sampleElevationLatLon(0.0, -30.0)
    val highTerrain = textures.sampleElevationLatLon(27.99, 86.93)
    assertTrue("Ocean relief must remain close to the base sphere", openOcean < 0.08f)
    assertTrue("High terrain must contribute visible relief", highTerrain > 0.65f)
  }
}
