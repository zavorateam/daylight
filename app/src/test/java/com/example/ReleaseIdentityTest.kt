package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseIdentityTest {
  @Test
  fun applicationIdAndVersionMatchTheNextReleaseCandidate() {
    assertEquals("ru.zavorateam.daylightclock.vkmpzq", BuildConfig.APPLICATION_ID)
    assertEquals("0.912.2026", BuildConfig.VERSION_NAME)
    assertEquals(2, BuildConfig.VERSION_CODE)
  }
}
