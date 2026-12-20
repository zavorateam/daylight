package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.integrations.HomeAssistantIntegrationRepository
import com.example.data.integrations.IntegrationState
import com.example.data.integrations.LocationIntegrationRepository
import com.example.data.integrations.WeatherIntegrationRepository
import com.example.data.integrations.awaitCancellableResponse
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize
import com.example.platform.security.CredentialStorage
import com.example.platform.widgets.WidgetSnapshot
import com.example.platform.widgets.WidgetStateStore
import com.example.platform.widgets.WidgetTimeMath
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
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
        override fun clearSecret(alias: String): Boolean {
            map.remove(alias)
            return true
        }
    }

    private class UndecryptableCredentialStorage : CredentialStorage {
        override fun saveSecret(alias: String, secret: String): Boolean = false
        override fun readSecret(alias: String): String? = null
        override fun hasSecret(alias: String): Boolean = true
        override fun clearSecret(alias: String): Boolean = false
        override fun isSecureBackendAvailable(): Boolean = true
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
    fun invalidManualLocationNeverFallsBackToDeviceLocation() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = LocationIntegrationRepository(context)

        val invalid = repo.loadLocation(optIn = true, manualLat = 91.0, manualLon = 12.0)
        assertEquals(IntegrationState.ERROR, invalid.state)
        assertEquals("invalid_manual_coordinates", invalid.errorDetail)
        assertNull(invalid.latitude)
        assertNull(invalid.longitude)

        val partial = repo.loadLocation(optIn = true, manualLat = 51.5, manualLon = null)
        assertEquals(IntegrationState.ERROR, partial.state)
        assertEquals("invalid_manual_coordinates", partial.errorDetail)

        val manual = repo.loadLocation(optIn = true, manualLat = 51.5, manualLon = -0.12)
        assertEquals(IntegrationState.CONNECTED, manual.state)
        assertEquals(51.5, manual.latitude!!, 0.000001)
        assertEquals(-0.12, manual.longitude!!, 0.000001)
        assertTrue(manual.isManualOverride)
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
            IntegrationState.DATA_SAVER_BLOCKED,
            repo.fetchCurrentWeather(
                enabled = true,
                offlineMode = false,
                latitude = 55.75,
                longitude = 37.61,
                dataSaverMode = true
            ).state
        )
        assertEquals(
            IntegrationState.LOCATION_REQUIRED,
            repo.fetchCurrentWeather(
                enabled = true,
                offlineMode = false,
                latitude = 55.75,
                longitude = 37.61
            ).state
        )
        assertEquals(
            IntegrationState.ERROR,
            repo.fetchCurrentWeather(enabled = true, offlineMode = false, latitude = 120.0, longitude = 37.61).state
        )

        val validJson = """
            {
              "latitude":55.694107,
              "longitude":37.67495,
              "current":{"temperature_2m":14.5,"weather_code":2,"wind_speed_10m":11.2},
              "hourly_units":{
                "diffuse_radiation":"W/m²",
                "direct_radiation":"W/m²",
                "direct_normal_irradiance":"W/m²",
                "shortwave_radiation":"W/m²"
              },
              "hourly":{
                "time":[1735689600,1735693200,1735696800],
                "diffuse_radiation":[0,12.5,null],
                "direct_radiation":[0,3.0,null],
                "direct_normal_irradiance":[0,125.5,null],
                "shortwave_radiation":[0,15.5,null]
              }
            }
        """.trimIndent()
        val parsed = WeatherIntegrationRepository.parseOpenMeteoResponse(
            validJson, 123456L, 55.684391, 37.678478
        )
        assertEquals(IntegrationState.CONNECTED, parsed.state)
        assertEquals(14.5, parsed.temperatureC!!, 0.001)
        assertEquals(2, parsed.weatherCode)
        assertEquals(11.2, parsed.windKmh!!, 0.001)
        assertEquals(55.694107, parsed.radiationGridLatitude!!, 0.000001)
        assertEquals(37.67495, parsed.radiationGridLongitude!!, 0.000001)
        assertEquals(55.684391, parsed.requestedLatitude!!, 0.000001)
        assertEquals(37.678478, parsed.requestedLongitude!!, 0.000001)
        assertEquals(3, parsed.radiationSamples.size)
        assertEquals(2, parsed.diffuseCoverageCount)
        assertEquals(0.0, parsed.radiationSamples[0].diffuseHorizontalIrradianceWm2!!, 0.001)
        assertEquals(
            (1735689600L - 3600L) * 1000L,
            parsed.radiationSamples[0].intervalStartEpochMs
        )
        assertEquals(1735689600L * 1000L, parsed.radiationSamples[0].intervalEndEpochMs)
        assertEquals(12.5, parsed.radiationSamples[1].diffuseHorizontalIrradianceWm2!!, 0.001)
        assertEquals(125.5, parsed.radiationSamples[1].directNormalIrradianceWm2!!, 0.001)
        assertEquals(15.5, parsed.radiationSamples[1].globalHorizontalIrradianceWm2!!, 0.001)
        assertEquals("open_meteo_weather_forecast", parsed.radiationSamples[1].source)
        assertEquals(null, parsed.radiationSamples[2].diffuseHorizontalIrradianceWm2)
        assertEquals(123456L, parsed.lastSyncEpochMs)

        val missingPayload = WeatherIntegrationRepository.parseOpenMeteoResponse(
            "{}", 123456L, 55.684391, 37.678478
        )
        assertEquals(IntegrationState.ERROR, missingPayload.state)
        assertEquals("missing_current_payload", missingPayload.errorDetail)

        val wrongUnits = validJson.replace("\"W/m²\"", "\"lux\"")
        assertEquals(
            "invalid_weather_payload",
            WeatherIntegrationRepository.parseOpenMeteoResponse(
                wrongUnits, 123456L, 55.684391, 37.678478
            ).errorDetail
        )
        val misaligned = validJson.replace("\"shortwave_radiation\":[0,15.5,null]", "\"shortwave_radiation\":[0,15.5]")
        assertEquals(
            "invalid_weather_payload",
            WeatherIntegrationRepository.parseOpenMeteoResponse(
                misaligned, 123456L, 55.684391, 37.678478
            ).errorDetail
        )
        val duplicateTime = validJson.replace("1735689600,1735693200", "1735689600,1735689600")
        assertEquals(
            "invalid_weather_payload",
            WeatherIntegrationRepository.parseOpenMeteoResponse(
                duplicateTime, 123456L, 55.684391, 37.678478
            ).errorDetail
        )
        val invalidGrid = validJson.replace("\"latitude\":55.694107", "\"latitude\":95.694107")
        assertEquals(
            "invalid_weather_payload",
            WeatherIntegrationRepository.parseOpenMeteoResponse(
                invalidGrid, 123456L, 55.684391, 37.678478
            ).errorDetail
        )
    }

    @Test
    fun weatherRefreshCancellationCancelsInFlightOkHttpCall() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val callCancelled = CountDownLatch(1)
        lateinit var capturedCall: okhttp3.Call
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                capturedCall = chain.call()
                requestStarted.countDown()
                val cancellationDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                while (!chain.call().isCanceled() && System.nanoTime() < cancellationDeadline) {
                    Thread.sleep(5)
                }
                callCancelled.countDown()
                if (!chain.call().isCanceled()) throw IOException("call cancellation was not observed")
                throw IOException("call cancelled")
            }
            .build()
        val repo = WeatherIntegrationRepository(client)
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            repo.fetchCurrentWeather(
                enabled = true,
                offlineMode = false,
                latitude = 51.5,
                longitude = -0.12,
                observerLocationConfirmed = true
            )
        }

        val started = requestStarted.await(5, TimeUnit.SECONDS)
        request.cancelAndJoin()
        assertTrue("request must enter OkHttp before cancellation", started)
        assertTrue("coroutine cancellation must cancel the OkHttp Call", capturedCall.isCanceled())
        assertTrue("OkHttp interceptor must observe call cancellation", callCancelled.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun homeAssistantConnectionCancellationCancelsInFlightOkHttpCall() = runBlocking {
        val requestStarted = CountDownLatch(1)
        val callCancelled = CountDownLatch(1)
        lateinit var capturedCall: okhttp3.Call
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                capturedCall = chain.call()
                requestStarted.countDown()
                val cancellationDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                while (!chain.call().isCanceled() && System.nanoTime() < cancellationDeadline) {
                    Thread.sleep(5)
                }
                callCancelled.countDown()
                if (!chain.call().isCanceled()) throw IOException("call cancellation was not observed")
                throw IOException("call cancelled")
            }
            .build()
        val repo = HomeAssistantIntegrationRepository(FakeCredentialStorage(), client = client)
        assertTrue(repo.saveToken("non-sensitive-test-token"))
        val request = launch(start = CoroutineStart.UNDISPATCHED) {
            repo.testConnection(optIn = true, offlineMode = false, rawUrl = "https://ha.local")
        }

        val started = requestStarted.await(5, TimeUnit.SECONDS)
        request.cancelAndJoin()
        assertTrue("request must enter OkHttp before cancellation", started)
        assertTrue("coroutine cancellation must cancel the Home Assistant Call", capturedCall.isCanceled())
        assertTrue("OkHttp interceptor must observe call cancellation", callCancelled.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun cancellableHttpCallRejectsDeclaredAndStreamedBodiesOverLimit() = runBlocking {
        fun clientFor(body: ResponseBody) = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body)
                    .build()
            }
            .build()

        val declaredLengthFailure = runCatching {
            clientFor("1234".toResponseBody()).newCall(
                Request.Builder().url("https://example.test/declared").build()
            ).awaitCancellableResponse(maxBodyBytes = 3L)
        }.exceptionOrNull()
        assertTrue(declaredLengthFailure is IOException)
        assertEquals("response_too_large", declaredLengthFailure?.message)

        val streamedBody = object : ResponseBody() {
            override fun contentType() = null
            override fun contentLength() = -1L
            override fun source() = Buffer().writeUtf8("1234")
        }
        val streamedLengthFailure = runCatching {
            clientFor(streamedBody).newCall(
                Request.Builder().url("https://example.test/streamed").build()
            ).awaitCancellableResponse(maxBodyBytes = 3L)
        }.exceptionOrNull()
        assertTrue(streamedLengthFailure is IOException)
        assertEquals("response_too_large", streamedLengthFailure?.message)
    }

    @Test
    fun homeAssistantValidatesUrlsAndGatesSecrets() = runBlocking {
        assertEquals("https://ha.local:8123", HomeAssistantIntegrationRepository.normalizeBaseUrl("  https://ha.local:8123/  "))
        assertEquals("http://10.0.0.1:8123", HomeAssistantIntegrationRepository.normalizeBaseUrl("http://10.0.0.1:8123"))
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
    fun unreadableStoredCredentialRemainsClearableAndReportsUnavailableKeystore() = runBlocking {
        val repo = HomeAssistantIntegrationRepository(UndecryptableCredentialStorage())

        val current = repo.currentStatus(optIn = true, offlineMode = false)
        assertTrue(current.hasStoredToken)
        assertFalse(current.keystoreAvailable)
        assertEquals("credential_unavailable", current.errorDetail)

        val result = repo.testConnection(optIn = true, offlineMode = false, rawUrl = "https://ha.local")
        assertEquals(IntegrationState.ERROR, result.state)
        assertTrue(result.hasStoredToken)
        assertFalse(result.keystoreAvailable)
        assertEquals("credential_unavailable", result.errorDetail)
    }

    @Test
    fun failedCredentialClearIsReportedAndStoredEnvelopeRemainsVisible() {
        val repo = HomeAssistantIntegrationRepository(UndecryptableCredentialStorage())

        assertFalse(repo.clearToken())
        val status = repo.currentStatus(optIn = true, offlineMode = false)
        assertTrue(status.hasStoredToken)
        assertFalse(status.keystoreAvailable)
    }

    @Test
    fun localCleartextHostnameMustResolveOnlyToPrivateAddresses() = runBlocking {
        val dnsLookups = AtomicInteger()
        val networkRequests = AtomicInteger()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                dnsLookups.incrementAndGet()
                return listOf(InetAddress.getByName("8.8.8.8"))
            }
        }
        val client = OkHttpClient.Builder()
            .addNetworkInterceptor { chain ->
                networkRequests.incrementAndGet()
                chain.proceed(chain.request())
            }
            .build()
        val credentials = FakeCredentialStorage()
        val repo = HomeAssistantIntegrationRepository(credentials, client = client, localDns = dns)
        assertTrue(repo.saveToken("test-token"))

        val status = repo.testConnection(optIn = true, offlineMode = false, rawUrl = "http://ha.local")

        assertEquals(IntegrationState.ERROR, status.state)
        assertEquals("non_local_cleartext_target", status.errorDetail)
        assertTrue(dnsLookups.get() > 0)
        assertEquals(0, networkRequests.get())
    }

    @Test
    fun localCleartextHostnameRejectsMixedPrivateAndPublicDnsAnswers() = runBlocking {
        val networkRequests = AtomicInteger()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = listOf(
                InetAddress.getByName("10.0.0.10"),
                InetAddress.getByName("8.8.8.8")
            )
        }
        val client = OkHttpClient.Builder()
            .addNetworkInterceptor { chain ->
                networkRequests.incrementAndGet()
                chain.proceed(chain.request())
            }
            .build()
        val repo = HomeAssistantIntegrationRepository(FakeCredentialStorage(), client = client, localDns = dns)
        assertTrue(repo.saveToken("test-token"))

        val status = repo.testConnection(optIn = true, offlineMode = false, rawUrl = "http://ha.local")

        assertEquals("non_local_cleartext_target", status.errorDetail)
        assertEquals(0, networkRequests.get())
    }

    @Test
    fun localCleartextHostnameUsesTheValidatedPrivateDnsAnswer() = runBlocking {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 3_000 }
        val dnsLookups = AtomicInteger()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                dnsLookups.incrementAndGet()
                return listOf(InetAddress.getByName("127.0.0.1"))
            }
        }
        val serverThread = thread {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val response = "HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write(response.toByteArray(Charsets.US_ASCII))
                socket.getOutputStream().flush()
            }
        }
        try {
            val repo = HomeAssistantIntegrationRepository(FakeCredentialStorage(), localDns = dns)
            assertTrue(repo.saveToken("test-token"))
            val status = repo.testConnection(
                optIn = true,
                offlineMode = false,
                rawUrl = "http://ha.local:${server.localPort}"
            )
            serverThread.join(2_000)

            assertEquals("HTTP 401", status.errorDetail)
            assertTrue(dnsLookups.get() > 0)
            assertFalse(serverThread.isAlive)
        } finally {
            server.close()
            serverThread.join(1_000)
        }
    }

    @Test
    fun homeAssistantClientDoesNotFollowRedirects() = runBlocking {
        val origin = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val redirectTarget = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 500
        }
        val redirectFollowed = AtomicBoolean(false)
        val targetThread = thread {
            try {
                redirectTarget.accept().use { redirectFollowed.set(true) }
            } catch (_: SocketTimeoutException) {
                // Expected when redirects are disabled.
            }
        }
        val originThread = thread {
            origin.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val response = "HTTP/1.1 302 Found\r\n" +
                    "Location: http://127.0.0.1:${redirectTarget.localPort}/api/\r\n" +
                    "Content-Length: 0\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write(response.toByteArray(Charsets.US_ASCII))
                socket.getOutputStream().flush()
            }
        }
        try {
            val credentials = FakeCredentialStorage()
            val repo = HomeAssistantIntegrationRepository(credentials)
            assertTrue(repo.saveToken("test-token"))
            val status = repo.testConnection(
                optIn = true,
                offlineMode = false,
                rawUrl = "http://127.0.0.1:${origin.localPort}"
            )
            originThread.join(2_000)
            targetThread.join(1_000)

            assertEquals(IntegrationState.ERROR, status.state)
            assertEquals("HTTP 302", status.errorDetail)
            assertFalse(redirectFollowed.get())
        } finally {
            origin.close()
            redirectTarget.close()
            originThread.join(1_000)
            targetThread.join(1_000)
        }
    }

    @Test
    fun weatherClientDoesNotFollowHttpsToHttpRedirect() = runBlocking {
        val dnsLookups = mutableListOf<String>()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                synchronized(dnsLookups) { dnsLookups.add(hostname) }
                return listOf(InetAddress.getByName("127.0.0.1"))
            }
        }
        val client = OkHttpClient.Builder()
            .dns(dns)
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "http://evil.example/redirect")
                    .body(ByteArray(0).toResponseBody())
                    .build()
            }
            .build()
        val repo = WeatherIntegrationRepository(client)

        val status = repo.fetchCurrentWeather(
            enabled = true,
            offlineMode = false,
            dataSaverMode = false,
            latitude = 51.5,
            longitude = -0.1,
            observerLocationConfirmed = true
        )

        assertEquals(IntegrationState.ERROR, status.state)
        assertEquals("HTTP 302", status.errorDetail)
        assertFalse(synchronized(dnsLookups) { "evil.example" in dnsLookups })
    }

    @Test
    fun weatherClientDoesNotFollowHttpsToHttpsRedirect() = runBlocking {
        val dnsLookups = mutableListOf<String>()
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                synchronized(dnsLookups) { dnsLookups.add(hostname) }
                return listOf(InetAddress.getByName("127.0.0.1"))
            }
        }
        val client = OkHttpClient.Builder()
            .dns(dns)
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "https://evil.example/redirect")
                    .body(ByteArray(0).toResponseBody())
                    .build()
            }
            .build()
        val repo = WeatherIntegrationRepository(client)

        val status = repo.fetchCurrentWeather(
            enabled = true,
            offlineMode = false,
            dataSaverMode = false,
            latitude = 51.5,
            longitude = -0.1,
            observerLocationConfirmed = true
        )

        assertEquals(IntegrationState.ERROR, status.state)
        assertEquals("HTTP 302", status.errorDetail)
        assertFalse(synchronized(dnsLookups) { "evil.example" in dnsLookups })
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

    @Test
    fun alarmScheduledUiTextResolvesWithoutRecursion() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cases = listOf(
            com.example.domain.UiText.AlarmScheduled(true, 0, 0, 0, true),
            com.example.domain.UiText.AlarmScheduled(false, 0, 0, 15, true),
            com.example.domain.UiText.AlarmScheduled(false, 0, 7, 30, false),
            com.example.domain.UiText.AlarmScheduled(false, 2, 3, 10, true)
        )
        cases.forEach { text ->
            val resolved = text.resolve(context)
            assertTrue(resolved.isNotBlank())
        }
    }

    @Test
    fun homeAssistantRequiresHttpsForPublicHosts() {
        assertNull(HomeAssistantIntegrationRepository.normalizeBaseUrl("http://ha.example.com/"))
        assertEquals(
            "https://ha.example.com",
            HomeAssistantIntegrationRepository.normalizeBaseUrl("https://ha.example.com/")
        )
    }

    @Test
    fun applyWakeTimeReusesExistingDaylightWakeupAlarmWithoutDuplicating() {
        val vm = com.example.ui.state.DaylightClockViewModel()
        vm.openNewAlarmEditor()
        vm.updateAlarmDraft {
            it.copy(label = "Daylight Wake-up", smartWake = true, enabled = false, repeatDays = emptySet())
        }
        vm.saveAlarmDraft()
        val beforeCount = vm.uiState.value.alarms.size
        val existingWake = vm.uiState.value.alarms.first { it.smartWake }
        assertFalse(existingWake.enabled)

        vm.applyWakeTimeToNewAlarm()
        val draft = vm.uiState.value.alarmDraft
        assertEquals(existingWake.id, draft?.editingId)
        assertTrue(draft?.smartWake == true)
        assertTrue(draft?.enabled == true)

        vm.saveAlarmDraft()
        val afterAlarms = vm.uiState.value.alarms
        assertEquals(beforeCount, afterAlarms.size)
        val updated = afterAlarms.first { it.id == existingWake.id }
        assertTrue(updated.enabled)
        assertTrue(updated.smartWake)
    }

    @Test
    fun homeAssistantParsesEntitiesJsonWithMissingAttributesAndSorts() {
        val raw = """
            [
              {"entity_id": "sensor.bedroom_lux", "state": "124.5", "attributes": {"friendly_name": "Bedroom Lux", "unit_of_measurement": "lx", "device_class": "illuminance"}},
              {"entity_id": "light.bedside_lamp", "state": "off", "attributes": {"friendly_name": "Bedside Lamp"}},
              {"entity_id": "binary_sensor.bed_occupied", "state": "on"}
            ]
        """.trimIndent()
        val parsed = HomeAssistantIntegrationRepository.parseEntitiesJson(raw)
        assertEquals(3, parsed.size)
        assertEquals("Bedroom Lux", parsed[0].friendlyName)
        assertEquals("Bedside Lamp", parsed[1].friendlyName)
        assertEquals("light", parsed[1].domain)
        val lux = parsed.first { it.entityId == "sensor.bedroom_lux" }
        assertEquals("124.5 lx", lux.formattedState)
        assertEquals(124.5, lux.numericStateOrNull!!, 0.001)
        assertEquals("illuminance", lux.deviceClass)
        val bed = parsed.first { it.entityId == "binary_sensor.bed_occupied" }
        assertEquals("binary_sensor.bed_occupied", bed.friendlyName)
        assertEquals("binary_sensor", bed.domain)
    }

    @Test
    fun homeAssistantEntityRolesOnlyAcceptCompatibleEntities() {
        val lux = com.example.data.integrations.HomeAssistantEntitySummary(
            entityId = "sensor.bedroom_lux",
            friendlyName = "Bedroom Lux",
            domain = "sensor",
            state = "120",
            unit = "lx",
            deviceClass = "illuminance"
        )
        val heartRate = lux.copy(
            entityId = "sensor.resting_heart_rate",
            friendlyName = "Resting heart rate",
            unit = "bpm",
            deviceClass = null
        )
        val bedroomTemperature = lux.copy(
            entityId = "sensor.bedroom_temperature",
            friendlyName = "Bedroom temperature",
            unit = "°C",
            deviceClass = "temperature"
        )
        val bedPresence = lux.copy(
            entityId = "binary_sensor.bed_occupied",
            friendlyName = "Bed occupied",
            domain = "binary_sensor",
            unit = null,
            deviceClass = "occupancy"
        )
        val bedroomMotion = bedPresence.copy(
            entityId = "binary_sensor.bedroom_motion",
            friendlyName = "Bedroom motion",
            deviceClass = "motion"
        )
        val roomPresence = bedPresence.copy(
            entityId = "binary_sensor.room_occupancy",
            friendlyName = "Room occupancy"
        )
        val sleepDuration = lux.copy(
            entityId = "sensor.sleep_duration",
            friendlyName = "Sleep duration",
            unit = "min",
            deviceClass = null
        )
        val lamp = lux.copy(
            entityId = "light.bedside_lamp",
            friendlyName = "Bedside lamp",
            domain = "light",
            unit = null,
            deviceClass = null
        )
        val button = lux.copy(
            entityId = "button.sleep_tracker_reset",
            friendlyName = "Sleep tracker reset",
            domain = "button",
            unit = null,
            deviceClass = null
        )
        val morningRoutine = lux.copy(
            entityId = "switch.morning_routine",
            friendlyName = "Morning routine",
            domain = "switch",
            unit = null,
            deviceClass = null
        )
        val luxuryEnergy = lux.copy(
            entityId = "sensor.luxury_energy_cost",
            friendlyName = "Luxury energy cost",
            unit = "USD",
            deviceClass = null
        )
        val flightLevel = lux.copy(
            entityId = "sensor.flight_level",
            friendlyName = "Flight level",
            unit = null,
            deviceClass = null
        )
        val sleepingAreaTemperature = lux.copy(
            entityId = "sensor.sleeping_area_temperature",
            friendlyName = "Sleeping area temperature",
            unit = "°C",
            deviceClass = "temperature"
        )
        val frenchIlluminance = lux.copy(
            entityId = "sensor.luminosite_piece",
            friendlyName = "Luminosité de la pièce",
            unit = null,
            deviceClass = null
        )
        val chineseSleep = lux.copy(
            entityId = "sensor.睡眠状态",
            friendlyName = "睡眠状态",
            unit = null,
            deviceClass = null
        )

        assertTrue(com.example.data.integrations.HaEntityRole.LIGHT_SENSOR.accepts(lux))
        assertFalse(com.example.data.integrations.HaEntityRole.LIGHT_SENSOR.accepts(heartRate))
        assertFalse(com.example.data.integrations.HaEntityRole.LIGHT_SENSOR.accepts(luxuryEnergy))
        assertFalse(com.example.data.integrations.HaEntityRole.LIGHT_SENSOR.accepts(flightLevel))
        assertTrue(com.example.data.integrations.HaEntityRole.LIGHT_SENSOR.accepts(frenchIlluminance))
        assertTrue(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(bedPresence))
        assertTrue(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(roomPresence))
        assertTrue(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(sleepDuration))
        assertTrue(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(chineseSleep))
        assertFalse(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(heartRate))
        assertFalse(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(bedroomTemperature))
        assertFalse(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(bedroomMotion))
        assertFalse(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR.accepts(sleepingAreaTemperature))
        assertTrue(com.example.data.integrations.HaEntityRole.WAKE_LIGHT.accepts(lamp))
        assertFalse(com.example.data.integrations.HaEntityRole.WAKE_LIGHT.accepts(button))
        assertFalse(com.example.data.integrations.HaEntityRole.ROUTINE_SWITCH.accepts(button))
        assertTrue(com.example.data.integrations.HaEntityRole.ROUTINE_SWITCH.accepts(morningRoutine))
    }

    @Test
    fun homeAssistantBindingsPersistAcrossRoleUpdates() {
        val store = com.example.data.integrations.InMemoryHaBindingsStore()
        val repo = HomeAssistantIntegrationRepository(FakeCredentialStorage(), store)
        val updated = repo.loadBindings()
            .withRole(com.example.data.integrations.HaEntityRole.LIGHT_SENSOR, "sensor.bedroom_lux")
            .withRole(com.example.data.integrations.HaEntityRole.WAKE_LIGHT, "light.bedside_lamp")
        repo.saveBindings(updated)
        val reloaded = repo.currentStatus(optIn = true, offlineMode = false)
        assertEquals("sensor.bedroom_lux", reloaded.bindings.lightSensorEntityId)
        assertEquals("light.bedside_lamp", reloaded.bindings.wakeLightEntityId)
        assertNull(reloaded.bindings.sleepSensorEntityId)
    }

    @Test
    fun daylightGeometryModelRespondsToBedDistanceAndWindowHeight() {
        val tz = java.util.TimeZone.getTimeZone("Europe/Moscow")
        val cal = java.util.Calendar.getInstance(tz).apply {
            clear(); set(2026, java.util.Calendar.JUNE, 21, 7, 0, 0)
        }
        val startMs = cal.timeInMillis
        val endMs = startMs + 60 * 60_000L
        val base = com.example.data.local.WakeConfigEntity.createDefault().copy(
            windowAzimuthDeg = 90.0,
            bedDistanceFromWindowM = 1.0,
            windowHeightM = 1.8
        )
        val farBed = base.copy(bedDistanceFromWindowM = 5.0)
        val shortWin = base.copy(windowHeightM = 0.8)

        val baseMean = com.example.domain.wake.DaylightGeometryModel
            .estimatePrewakeLightSeries(base.toDaylightRoomConfig(), startMs, endMs).map { it.eyeOpenLux ?: 0.0 }.average()
        val farMean = com.example.domain.wake.DaylightGeometryModel
            .estimatePrewakeLightSeries(farBed.toDaylightRoomConfig(), startMs, endMs).map { it.eyeOpenLux ?: 0.0 }.average()
        val shortMean = com.example.domain.wake.DaylightGeometryModel
            .estimatePrewakeLightSeries(shortWin.toDaylightRoomConfig(), startMs, endMs).map { it.eyeOpenLux ?: 0.0 }.average()

        assertTrue("Closer bed must receive more daylight ($baseMean vs $farMean)", baseMean > farMean)
        assertTrue("Taller window must admit more daylight ($baseMean vs $shortMean)", baseMean > shortMean)
    }

    @Test
    fun wakeOptimizerMatchesReferenceFor0730To0745Window() {
        val tz = java.util.TimeZone.getTimeZone("Europe/Moscow")
        fun ts(day: Int, h: Int, m: Int): Long = java.util.Calendar.getInstance(tz).apply {
            clear(); set(2026, java.util.Calendar.DECEMBER, day, h, m, 0)
        }.timeInMillis
        val cfg = com.example.domain.wake.WakeModelConfig()
        val cur = com.example.domain.wake.ModelSleepSession(
            bedEntryEpochMs = ts(19, 23, 0),
            lastActivityEpochMs = ts(19, 23, 8),
            sleepOnsetEpochMs = null,
            wakeEpochMs = null,
            source = "activity_inferred",
            nightId = "cur"
        )
        val rec = com.example.domain.wake.WakeOptimizer.recommendAlarm(
            currentSession = cur,
            history = emptyList(),
            config = cfg,
            windowStartEpochMs = ts(20, 7, 30),
            windowEndEpochMs = ts(20, 7, 45),
            cycleDistribution = com.example.domain.wake.WakeOptimizer.fitCycleDistribution(cfg)
        )
        assertEquals("07:45", rec.best.localTimeText)
        assertEquals(0.932, rec.best.scoreMean, 0.005)
        assertEquals(0.069, rec.best.processSMean, 0.005)
    }
}


