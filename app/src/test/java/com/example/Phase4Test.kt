package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.integrations.HomeAssistantIntegrationRepository
import com.example.data.integrations.IntegrationState
import com.example.data.integrations.LocationIntegrationRepository
import com.example.data.integrations.WeatherIntegrationRepository
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize
import com.example.platform.security.CredentialStorage
import com.example.platform.widgets.WidgetSnapshot
import com.example.platform.widgets.WidgetStateStore
import com.example.platform.widgets.WidgetTimeMath
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase4Test {

    private class FakeCredentialStorage : CredentialStorage {
        private val map = mutableMapOf<String, String>()
        override fun isSecureBackendAvailable(): Boolean = true
        override fun saveSecret(alias: String, secret: String): Boolean {
            if (secret.isBlank()) return false
            map[alias] = secret
            return true
        }
        override fun readSecret(alias: String): String? = map[alias]
        override fun hasSecret(alias: String): Boolean = map.containsKey(alias)
        override fun clearSecret(alias: String) {
            map.remove(alias)
        }
    }

    @Test
    fun widgetTimeMathComputesChronometerBasesAndFormatsDuration() {
        assertEquals(
            15_000L,
            WidgetTimeMath.timerChronometerBaseElapsed(
                deadlineEpochMs = 1_010_000L,
                nowWallEpochMs = 1_000_000L,
                nowElapsedRealtimeMs = 5_000L
            )
        )
        assertEquals(
            5_000L,
            WidgetTimeMath.timerChronometerBaseElapsed(
                deadlineEpochMs = 999_000L,
                nowWallEpochMs = 1_000_000L,
                nowElapsedRealtimeMs = 5_000L
            )
        )

        assertEquals(
            3_000L,
            WidgetTimeMath.stopwatchChronometerBaseElapsed(
                running = true,
                accumulatedMs = 2_000L,
                startElapsedMs = 5_000L,
                nowElapsedRealtimeMs = 10_000L
            )
        )
        assertEquals(
            8_000L,
            WidgetTimeMath.stopwatchChronometerBaseElapsed(
                running = false,
                accumulatedMs = 2_000L,
                startElapsedMs = 5_000L,
                nowElapsedRealtimeMs = 10_000L
            )
        )

        assertEquals("00:00", WidgetTimeMath.formatDurationSeconds(-5))
        assertEquals("05:09", WidgetTimeMath.formatDurationSeconds(309))
        assertEquals("1:01:02", WidgetTimeMath.formatDurationSeconds(3662))
    }

    @Test
    fun locationCoordinateValidationRejectsOutOfRangeAndNaN() {
        assertTrue(LocationIntegrationRepository.isValidCoordinates(55.7558, 37.6173))
        assertTrue(LocationIntegrationRepository.isValidCoordinates(-90.0, -180.0))
        assertTrue(LocationIntegrationRepository.isValidCoordinates(90.0, 180.0))
        assertFalse(LocationIntegrationRepository.isValidCoordinates(90.1, 0.0))
        assertFalse(LocationIntegrationRepository.isValidCoordinates(0.0, -180.1))
        assertFalse(LocationIntegrationRepository.isValidCoordinates(Double.NaN, 10.0))
        assertFalse(LocationIntegrationRepository.isValidCoordinates(10.0, Double.NaN))
    }

    @Test
    fun weatherParsesOpenMeteoAndRespectsGating() = runBlocking {
        val repo = WeatherIntegrationRepository()

        assertEquals(
            IntegrationState.DISABLED,
            repo.fetchCurrentWeather(enabled = false, offlineMode = false, latitude = 55.75, longitude = 37.61).state
        )
        assertEquals(
            IntegrationState.OFFLINE_BLOCKED,
            repo.fetchCurrentWeather(enabled = true, offlineMode = true, latitude = 55.75, longitude = 37.61).state
        )
        assertEquals(
            IntegrationState.ERROR,
            repo.fetchCurrentWeather(enabled = true, offlineMode = false, latitude = 120.0, longitude = 37.61).state
        )

        val validJson = """
            {"current":{"temperature_2m":14.5,"weather_code":2,"wind_speed_10m":11.2}}
        """.trimIndent()
        val parsed = WeatherIntegrationRepository.parseOpenMeteoResponse(validJson, 123456L)
        assertEquals(IntegrationState.CONNECTED, parsed.state)
        assertEquals(14.5, parsed.temperatureC!!, 0.001)
        assertEquals(2, parsed.weatherCode)
        assertEquals(11.2, parsed.windKmh!!, 0.001)
        assertEquals(123456L, parsed.lastSyncEpochMs)

        val missingPayload = WeatherIntegrationRepository.parseOpenMeteoResponse("{}", 123456L)
        assertEquals(IntegrationState.ERROR, missingPayload.state)
        assertEquals("missing_current_payload", missingPayload.errorDetail)
    }

    @Test
    fun homeAssistantValidatesUrlsAndGatesSecrets() = runBlocking {
        assertEquals("https://ha.local:8123", HomeAssistantIntegrationRepository.normalizeBaseUrl("  https://ha.local:8123/  "))
        assertEquals("http://192.168.1.5:8123", HomeAssistantIntegrationRepository.normalizeBaseUrl("http://192.168.1.5:8123"))
        assertNull(HomeAssistantIntegrationRepository.normalizeBaseUrl(""))
        assertNull(HomeAssistantIntegrationRepository.normalizeBaseUrl("ftp://ha.local"))
        assertNull(HomeAssistantIntegrationRepository.normalizeBaseUrl("https://ha.local/api?token=abc"))
        assertNull(HomeAssistantIntegrationRepository.normalizeBaseUrl("https://ha.local/#frag"))
        assertNull(HomeAssistantIntegrationRepository.normalizeBaseUrl("not-a-url"))

        val creds = FakeCredentialStorage()
        val repo = HomeAssistantIntegrationRepository(creds)

        assertEquals(
            IntegrationState.DISABLED,
            repo.testConnection(optIn = false, offlineMode = false, rawUrl = "https://ha.local").state
        )
        assertEquals(
            IntegrationState.OFFLINE_BLOCKED,
            repo.testConnection(optIn = true, offlineMode = true, rawUrl = "https://ha.local").state
        )
        assertEquals(
            "invalid_url",
            repo.testConnection(optIn = true, offlineMode = false, rawUrl = "ftp://ha.local").errorDetail
        )
        assertEquals(
            "missing_token",
            repo.testConnection(optIn = true, offlineMode = false, rawUrl = "https://ha.local").errorDetail
        )

        assertTrue(repo.saveToken("test-token-value"))
        assertTrue(repo.currentStatus(optIn = true, offlineMode = false).hasStoredToken)
        repo.clearToken()
        assertFalse(repo.currentStatus(optIn = true, offlineMode = false).hasStoredToken)
    }

    @Test
    fun widgetStateStorePersistsSnapshotAndFamilyOverrides() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetStateStore(context)

        val snapshot = WidgetSnapshot(
            homeCityName = "Tokyo",
            homeZoneId = "Asia/Tokyo",
            homeOffsetLabel = "UTC+9",
            worldStyle = ClockStyle.ANALOG,
            worldShowSecondary = false,
            nextAlarmTime = "07:15",
            nextAlarmLabel = "Workout",
            nextAlarmEnabled = true,
            timerName = "Tea",
            timerRunning = true,
            timerDeadlineEpochMs = 1_800_000_000_000L,
            timerRemainingSec = 180,
            stopwatchRunning = true,
            stopwatchAccumulatedMs = 12_345L,
            stopwatchStartElapsedMs = 5_000L,
            stopwatchLapCount = 3,
            wakeRecommendedTime = "07:45",
            wakeWindowLabel = "07:00–08:00",
            wakeStatusLabel = "provisional",
            updatedAtEpochMs = 1_799_000_000_000L
        )
        store.saveSnapshot(snapshot)
        assertEquals(snapshot, store.loadSnapshot())

        val defaults = listOf(
            WidgetInstanceConfig(
                id = "w1",
                family = WidgetFamily.WORLD,
                title = "World Clock",
                size = WidgetSize.MEDIUM,
                style = ClockStyle.DIGITAL,
                opacityPercent = 90,
                showSecondaryField = true
            ),
            WidgetInstanceConfig(
                id = "w2",
                family = WidgetFamily.ALARM,
                title = "Next Alarm",
                size = WidgetSize.SMALL,
                style = ClockStyle.DIGITAL,
                opacityPercent = 85,
                showSecondaryField = true
            )
        )
        store.saveFamilyConfig(
            WidgetInstanceConfig(
                id = "w1",
                family = WidgetFamily.WORLD,
                title = "World Clock",
                size = WidgetSize.LARGE,
                style = ClockStyle.HYBRID,
                opacityPercent = 120,
                showSecondaryField = false
            )
        )
        val merged = store.applyFamilyConfigOverrides(defaults)
        val world = merged.first { it.family == WidgetFamily.WORLD }
        assertEquals(WidgetSize.LARGE, world.size)
        assertEquals(ClockStyle.HYBRID, world.style)
        assertEquals(100, world.opacityPercent)
        assertFalse(world.showSecondaryField)
        assertEquals(ClockStyle.HYBRID, store.getFamilyStyle(WidgetFamily.WORLD))
        assertFalse(store.isSecondaryVisible(WidgetFamily.WORLD))

        val alarm = merged.first { it.family == WidgetFamily.ALARM }
        assertEquals(WidgetSize.SMALL, alarm.size)
        assertEquals(85, alarm.opacityPercent)
        assertTrue(alarm.showSecondaryField)
    }
}
