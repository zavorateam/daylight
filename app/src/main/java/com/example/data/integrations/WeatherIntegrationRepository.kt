package com.example.data.integrations

import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Fetches current weather and hourly solar irradiance from Open-Meteo (HTTPS, zero API key
 * required) strictly when the user enables the source, confirms observer coordinates, and has
 * neither offline mode nor Data Saver enabled. Radiation remains in W/m².
 * Radiation remains in W/m² and is never silently converted to photopic lux or melanopic EDI.
 */
class WeatherIntegrationRepository(
    client: OkHttpClient = defaultClient()
) {
    // The Open-Meteo endpoint is HTTPS; do not follow a server redirect that downgrades to HTTP.
    private val client = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun fetchCurrentWeather(
        enabled: Boolean,
        offlineMode: Boolean,
        latitude: Double,
        longitude: Double,
        dataSaverMode: Boolean = false,
        observerLocationConfirmed: Boolean = false
    ): WeatherIntegrationStatus {
        if (!enabled) return WeatherIntegrationStatus(state = IntegrationState.DISABLED)
        if (offlineMode) return WeatherIntegrationStatus(state = IntegrationState.OFFLINE_BLOCKED)
        if (dataSaverMode) return WeatherIntegrationStatus(state = IntegrationState.DATA_SAVER_BLOCKED)
        if (!LocationIntegrationRepository.isValidCoordinates(latitude, longitude)) {
            return WeatherIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = "invalid_coordinates"
            )
        }
        if (!observerLocationConfirmed) {
            return WeatherIntegrationStatus(
                state = IntegrationState.LOCATION_REQUIRED,
                requestedLatitude = latitude,
                requestedLongitude = longitude
            )
        }

        val url = String.format(
            Locale.ROOT,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,weather_code,wind_speed_10m" +
                "&hourly=diffuse_radiation,direct_radiation,direct_normal_irradiance,shortwave_radiation" +
                "&past_hours=24&forecast_hours=48&timezone=UTC&timeformat=unixtime",
            latitude,
            longitude
        )

        return try {
            val req = Request.Builder().url(url).get().build()
            val response = client.newCall(req).awaitCancellableResponse()
            if (!response.isSuccessful) {
                WeatherIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = "HTTP ${response.code}",
                    requestedLatitude = latitude,
                    requestedLongitude = longitude
                )
            } else {
                // Stamp completion, not request start, after the full response body is read.
                parseOpenMeteoResponse(
                    response.body.orEmpty(),
                    System.currentTimeMillis(),
                    latitude,
                    longitude
                )
            }
        } catch (err: Exception) {
            if (err is CancellationException) throw err
            WeatherIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = err.message ?: err.javaClass.simpleName,
                requestedLatitude = latitude,
                requestedLongitude = longitude
            )
        }
    }

    companion object {
        fun parseOpenMeteoResponse(
            jsonBody: String,
            syncedAtMs: Long,
            requestedLatitude: Double,
            requestedLongitude: Double
        ): WeatherIntegrationStatus = runCatching {
            require(LocationIntegrationRepository.isValidCoordinates(requestedLatitude, requestedLongitude))
            val root = JSONObject(jsonBody)
            val current = root.optJSONObject("current")
                ?: return WeatherIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = "missing_current_payload",
                    requestedLatitude = requestedLatitude,
                    requestedLongitude = requestedLongitude
                )
            val temp = current.nullableFiniteNumber("temperature_2m")
            val code = current.nullableInteger("weather_code")
            val wind = current.nullableFiniteNumber("wind_speed_10m")
            require(temp == null || temp in -100.0..70.0)
            require(code == null || code in 0..99)
            require(wind == null || wind in 0.0..500.0)
            val radiation = parseRadiationSamples(root.optJSONObject("hourly"), root.optJSONObject("hourly_units"))
            val gridLatitude = root.nullableFiniteNumber("latitude")
                ?: throw IllegalArgumentException("missing_grid_latitude")
            val gridLongitude = root.nullableFiniteNumber("longitude")
                ?: throw IllegalArgumentException("missing_grid_longitude")
            require(LocationIntegrationRepository.isValidCoordinates(gridLatitude, gridLongitude))
            WeatherIntegrationStatus(
                state = IntegrationState.CONNECTED,
                temperatureC = temp,
                weatherCode = code,
                windKmh = wind,
                radiationSamples = radiation,
                requestedLatitude = requestedLatitude,
                requestedLongitude = requestedLongitude,
                radiationGridLatitude = gridLatitude,
                radiationGridLongitude = gridLongitude,
                lastSyncEpochMs = syncedAtMs
            )
        }.getOrElse {
            WeatherIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = "invalid_weather_payload",
                requestedLatitude = requestedLatitude,
                requestedLongitude = requestedLongitude
            )
        }

        private fun parseRadiationSamples(hourly: JSONObject?, units: JSONObject?): List<WeatherRadiationSample> {
            requireNotNull(hourly) { "missing_hourly_payload" }
            requireNotNull(units) { "missing_hourly_units" }
            val times = hourly.getJSONArray("time")
            val diffuse = hourly.getJSONArray("diffuse_radiation")
            val direct = hourly.getJSONArray("direct_radiation")
            val directNormal = hourly.getJSONArray("direct_normal_irradiance")
            val global = hourly.getJSONArray("shortwave_radiation")
            require(
                listOf(diffuse.length(), direct.length(), directNormal.length(), global.length())
                    .all { it == times.length() }
            ) { "misaligned_hourly_arrays" }
            require(times.length() in 1..MAX_HOURLY_SAMPLES) { "invalid_hourly_sample_count" }
            listOf("diffuse_radiation", "direct_radiation", "direct_normal_irradiance", "shortwave_radiation")
                .forEach { field -> require(units.optString(field) == RADIATION_UNIT) { "invalid_unit_$field" } }

            var previousEpochSeconds: Long? = null
            return buildList(times.length()) {
                for (index in 0 until times.length()) {
                    val rawTime = times.get(index)
                    require(rawTime is Number) { "invalid_time_type" }
                    val timeAsDouble = rawTime.toDouble()
                    require(timeAsDouble.isFinite() && timeAsDouble == timeAsDouble.toLong().toDouble()) {
                        "invalid_time_value"
                    }
                    val epochSeconds = timeAsDouble.toLong()
                    require(epochSeconds in MIN_EPOCH_SECONDS..MAX_EPOCH_SECONDS && epochSeconds % 3600L == 0L) {
                        "invalid_hourly_timestamp"
                    }
                    previousEpochSeconds?.let { previous ->
                        require(epochSeconds - previous == 3600L) { "non_hourly_or_duplicate_timestamps" }
                    }
                    previousEpochSeconds = epochSeconds
                    val intervalEndMs = epochSeconds * MILLIS_PER_SECOND
                    add(
                        WeatherRadiationSample(
                            intervalStartEpochMs = intervalEndMs - HOUR_MILLIS,
                            intervalEndEpochMs = intervalEndMs,
                            diffuseHorizontalIrradianceWm2 = nullableRadiation(diffuse, index),
                            directHorizontalIrradianceWm2 = nullableRadiation(direct, index),
                            directNormalIrradianceWm2 = nullableRadiation(directNormal, index),
                            globalHorizontalIrradianceWm2 = nullableRadiation(global, index)
                        )
                    )
                }
            }
        }

        private fun nullableRadiation(values: JSONArray, index: Int): Double? {
            if (values.isNull(index)) return null
            val raw = values.get(index)
            require(raw is Number) { "invalid_radiation_value_type" }
            val value = raw.toDouble()
            require(value.isFinite() && value in 0.0..MAX_RADIATION_W_M2) { "invalid_radiation_value" }
            return value
        }

        private fun JSONObject.nullableFiniteNumber(key: String): Double? {
            if (!has(key) || isNull(key)) return null
            val value = get(key)
            require(value is Number) { "invalid_number_$key" }
            return value.toDouble().also { require(it.isFinite()) { "non_finite_$key" } }
        }

        private fun JSONObject.nullableInteger(key: String): Int? {
            if (!has(key) || isNull(key)) return null
            val value = nullableFiniteNumber(key) ?: return null
            require(value == value.toInt().toDouble()) { "invalid_integer_$key" }
            return value.toInt()
        }

        private const val MILLIS_PER_SECOND = 1_000L
        private const val HOUR_MILLIS = 60L * 60L * 1_000L
        private const val MIN_EPOCH_SECONDS = -62_135_596_800L
        private const val MAX_EPOCH_SECONDS = 253_402_300_799L
        private const val MAX_HOURLY_SAMPLES = 100
        private const val MAX_RADIATION_W_M2 = 2_000.0
        private const val RADIATION_UNIT = "W/m²"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
