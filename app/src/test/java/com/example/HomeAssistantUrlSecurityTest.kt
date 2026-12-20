package com.example

import com.example.data.integrations.HomeAssistantIntegrationRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeAssistantUrlSecurityTest {

    @Test
    fun httpsAllowsPublicHomeAssistantHosts() {
        assertEquals(
            "https://ha.example.com:8123",
            HomeAssistantIntegrationRepository.normalizeBaseUrl(" https://ha.example.com:8123/ ")
        )
    }

    @Test
    fun httpAllowsExplicitPublicAndLocalHomeAssistantEndpoints() {
        listOf(
            "http://10.0.0.20:8123",
            "http://10.0.0.8:8123",
            "http://172.20.0.5:8123",
            "http://127.0.0.1:8123",
            "http://169.254.10.2:8123",
            "http://homeassistant.local:8123",
            "http://ha.home.arpa:8123",
            "http://localhost:8123",
            "http://[::1]:8123",
            "http://[fd12:3456:789a::1]:8123",
            "http://ha.example.com:8123",
            "http://8.8.8.8:8123",
            "http://172.32.0.1:8123",
            "http://192.0.2.10:8123"
        ).forEach { url ->
            assertEquals(url, HomeAssistantIntegrationRepository.normalizeBaseUrl(url))
        }
    }

    @Test
    fun httpStillRejectsMalformedOrCredentialBearingUrls() {
        listOf(
            "http://user:password@10.0.0.20:8123",
            "http://10.0.0.20:8123/?token=secret",
            "ftp://10.0.0.20:8123",
            "file:///etc/passwd",
            "http://"
        ).forEach { url ->
            assertNull("Unexpectedly accepted $url", HomeAssistantIntegrationRepository.normalizeBaseUrl(url))
        }
    }
}
