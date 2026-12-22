package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class ReleaseIdentityTest {
  @Test
  fun applicationIdAndVersionMatchTheOwnerApprovedRelease() {
    assertEquals("ru.zavorateam.daylightclock.vkmpzq", BuildConfig.APPLICATION_ID)
    assertEquals("0.911.2026", BuildConfig.VERSION_NAME)
    assertEquals(1, BuildConfig.VERSION_CODE)
  }
}
