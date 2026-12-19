package com.example.data.integrations

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        if (manualLat != null && manualLon != null && isValidCoordinates(manualLat, manualLon)) {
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
            val candidates = listOfNotNull(
                runCatching { mgr.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull(),
                runCatching { mgr.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull(),
                runCatching { mgr.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
            )
            val best: Location? = candidates.maxByOrNull { it.time }
            if (best != null) {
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
            LocationIntegrationStatus(
                state = IntegrationState.ERROR,
                errorDetail = err.message ?: err.javaClass.simpleName
            )
        }
    }

    companion object {
        fun isValidCoordinates(lat: Double, lon: Double): Boolean {
            return !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0
        }
    }
}
