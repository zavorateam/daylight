package com.example.data.integrations

import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Fetches current weather from Open-Meteo (HTTPS, zero API key required)
 * strictly when the user enables the weather source and disables app offline mode.
 */
class WeatherIntegrationRepository(
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun fetchCurrentWeather(
        enabled: Boolean,
        offlineMode: Boolean,
        latitude: Double,
        longitude: Double,
        nowEpochMs: Long = System.currentTimeMillis()
    ): WeatherIntegrationStatus = withContext(Dispatchers.IO) {
        if (!enabled) return@withContext WeatherIntegrationStatus(state = IntegrationState.DISABLED)
        if (offlineMode) return@withContext WeatherIntegrationStatus(state = IntegrationState.OFFLINE_BLOCKED)
        if (!LocationIntegrationRepository.isValidCoordinates(latitude, longitude)) {
            return@withContext WeatherIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = "invalid_coordinates"
            )
        }

        val url = String.format(
            Locale.ROOT,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,weather_code,wind_speed_10m",
            latitude,
            longitude
        )

        runCatching {
            val req = Request.Builder().url(url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext WeatherIntegrationStatus(
                        state = IntegrationState.ERROR,
                        errorDetail = "HTTP ${resp.code}"
                    )
                }
                val body = resp.body?.string().orEmpty()
                parseOpenMeteoResponse(body, nowEpochMs)
            }
        }.getOrElse { err ->
            WeatherIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = err.message ?: err.javaClass.simpleName
            )
        }
    }

    companion object {
        fun parseOpenMeteoResponse(jsonBody: String, syncedAtMs: Long): WeatherIntegrationStatus {
            val root = JSONObject(jsonBody)
            val current = root.optJSONObject("current")
                ?: return WeatherIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = "missing_current_payload"
                )
            val temp = if (current.has("temperature_2m")) current.getDouble("temperature_2m") else null
            val code = if (current.has("weather_code")) current.getInt("weather_code") else null
            val wind = if (current.has("wind_speed_10m")) current.getDouble("wind_speed_10m") else null
            return WeatherIntegrationStatus(
                state = IntegrationState.CONNECTED,
                temperatureC = temp,
                weatherCode = code,
                windKmh = wind,
                lastSyncEpochMs = syncedAtMs
            )
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
