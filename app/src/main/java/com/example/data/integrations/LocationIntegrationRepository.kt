package com.example.data.integrations

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Provides opt-in device coarse location via Android LocationManager
 * (no Google Play Services dependency required) plus manual coordinate override.
 */
class LocationIntegrationRepository(private val context: Context) {

    fun hasLocationPermission(): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return coarse
    }

    @SuppressLint("MissingPermission")
    suspend fun loadLocation(
        optIn: Boolean,
        manualLat: Double? = null,
        manualLon: Double? = null,
        nowEpochMs: Long = System.currentTimeMillis()
    ): LocationIntegrationStatus = withContext(Dispatchers.IO) {
        if (manualLat != null || manualLon != null) {
            if (manualLat == null || manualLon == null || !isValidCoordinates(manualLat, manualLon)) {
                return@withContext LocationIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = "invalid_manual_coordinates"
                )
            }
            return@withContext LocationIntegrationStatus(
                state = IntegrationState.CONNECTED,
                latitude = manualLat,
                longitude = manualLon,
                isManualOverride = true,
                provider = "manual",
                lastUpdateEpochMs = nowEpochMs
            )
        }
        if (!optIn) return@withContext LocationIntegrationStatus(state = IntegrationState.DISABLED)
        if (!hasLocationPermission()) {
            return@withContext LocationIntegrationStatus(state = IntegrationState.PERMISSION_REQUIRED)
        }
        runCatching {
            val mgr = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return@withContext LocationIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = "location_service_unavailable"
                )
            val current = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                runCatching { mgr.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
            ) {
                withTimeoutOrNull(CURRENT_LOCATION_TIMEOUT_MS) {
                    suspendCancellableCoroutine<Location?> { continuation ->
                        val cancellation = CancellationSignal()
                        continuation.invokeOnCancellation { cancellation.cancel() }
                        runCatching {
                            mgr.getCurrentLocation(
                                LocationManager.NETWORK_PROVIDER,
                                cancellation,
                                context.mainExecutor
                            ) { location ->
                                if (continuation.isActive) continuation.resume(location)
                            }
                        }.onFailure { error ->
                            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
                        }
                    }
                }
            } else null
            val candidates = listOfNotNull(
                current,
                runCatching { mgr.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull(),
                runCatching { mgr.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull(),
                runCatching { mgr.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
            )
            if (!hasLocationPermission()) {
                return@withContext LocationIntegrationStatus(state = IntegrationState.PERMISSION_REQUIRED)
            }
            val best: Location? = candidates.maxByOrNull { it.time }
            if (best != null) {
                if (best.time > nowEpochMs + MAX_FUTURE_CLOCK_SKEW_MS ||
                    nowEpochMs - best.time > MAX_CACHED_LOCATION_AGE_MS ||
                    !isValidCoordinates(best.latitude, best.longitude)
                ) {
                    return@withContext LocationIntegrationStatus(
                        state = IntegrationState.ERROR,
                        errorDetail = "cached_location_stale_or_invalid",
                        provider = best.provider,
                        lastUpdateEpochMs = best.time
                    )
                }
                LocationIntegrationStatus(
                    state = IntegrationState.CONNECTED,
                    latitude = best.latitude,
                    longitude = best.longitude,
                    isManualOverride = false,
                    provider = best.provider,
                    lastUpdateEpochMs = best.time
                )
            } else {
                LocationIntegrationStatus(
                    state = IntegrationState.ERROR,
                    errorDetail = "no_cached_location"
                )
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            if (err is SecurityException && !hasLocationPermission()) {
                return@withContext LocationIntegrationStatus(state = IntegrationState.PERMISSION_REQUIRED)
            }
            LocationIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = err.message ?: err.javaClass.simpleName
            )
        }
    }

    companion object {
        private const val MAX_CACHED_LOCATION_AGE_MS = 6L * 60L * 60L * 1_000L
        private const val MAX_FUTURE_CLOCK_SKEW_MS = 5L * 60L * 1_000L
        private const val CURRENT_LOCATION_TIMEOUT_MS = 12_000L

        fun isValidCoordinates(lat: Double, lon: Double): Boolean {
            return !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0
        }
    }
}
