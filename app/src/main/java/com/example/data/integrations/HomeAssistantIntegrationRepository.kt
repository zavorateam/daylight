package com.example.data.integrations

import com.example.platform.security.CredentialStorage
import com.example.platform.security.SecureCredentialStore
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects to a user-configured Home Assistant instance over HTTPS (or local LAN HTTP when allowed).
 * Access tokens are read exclusively from [CredentialStorage] (Android Keystore) and are never logged.
 */
class HomeAssistantIntegrationRepository(
    private val credentialStore: CredentialStorage,
    private val client: OkHttpClient = defaultClient()
) {

    fun currentStatus(optIn: Boolean, offlineMode: Boolean): HomeAssistantIntegrationStatus {
        val hasToken = credentialStore.hasSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
        val ksAvailable = credentialStore.isSecureBackendAvailable()
        val state = when {
            !optIn -> IntegrationState.DISABLED
            offlineMode -> IntegrationState.OFFLINE_BLOCKED
            else -> IntegrationState.DISABLED
        }
        return HomeAssistantIntegrationStatus(
            state = state,
            hasStoredToken = hasToken,
            keystoreAvailable = ksAvailable
        )
    }

    fun saveToken(token: String): Boolean =
        credentialStore.saveSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN, token)

    fun clearToken() {
        credentialStore.clearSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
    }

    suspend fun testConnection(
        optIn: Boolean,
        offlineMode: Boolean,
        rawUrl: String,
        nowEpochMs: Long = System.currentTimeMillis()
    ): HomeAssistantIntegrationStatus = withContext(Dispatchers.IO) {
        val hasToken = credentialStore.hasSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
        val ksAvailable = credentialStore.isSecureBackendAvailable()
        if (!optIn) {
            return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.DISABLED,
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable
            )
        }
        if (offlineMode) {
            return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.OFFLINE_BLOCKED,
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable
            )
        }
        val baseUrl = normalizeBaseUrl(rawUrl)
            ?: return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.ERROR,
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable,
                errorDetail = "invalid_url"
            )
        val token = credentialStore.readSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
        if (token.isNullOrBlank()) {
            return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.ERROR,
                hasStoredToken = false,
                keystoreAvailable = ksAvailable,
                errorDetail = "missing_token"
            )
        }

        runCatching {
            val pingReq = Request.Builder()
                .url("$baseUrl/api/")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val message = client.newCall(pingReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext HomeAssistantIntegrationStatus(
                        state = IntegrationState.ERROR,
                        hasStoredToken = true,
                        keystoreAvailable = ksAvailable,
                        errorDetail = "HTTP ${resp.code}"
                    )
                }
                val body = resp.body?.string().orEmpty()
                runCatching { JSONObject(body).optString("message", "API running.") }.getOrDefault("OK")
            }

            val statesReq = Request.Builder()
                .url("$baseUrl/api/states")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val entityCount = runCatching {
                client.newCall(statesReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        JSONArray(resp.body?.string().orEmpty()).length()
                    } else null
                }
            }.getOrNull()

            HomeAssistantIntegrationStatus(
                state = IntegrationState.CONNECTED,
                hasStoredToken = true,
                keystoreAvailable = ksAvailable,
                serverMessage = message,
                entityCount = entityCount,
                lastSyncEpochMs = nowEpochMs
            )
        }.getOrElse { err ->
            HomeAssistantIntegrationStatus(
                state = IntegrationState.ERROR,
                hasStoredToken = true,
                keystoreAvailable = ksAvailable,
                errorDetail = err.message ?: err.javaClass.simpleName
            )
        }
    }

    companion object {
        /**
         * Validates and normalizes a Home Assistant base URL.
         * Allows only `https` and `http` schemes with a non-empty host and no query/fragment.
         */
        fun normalizeBaseUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            if (uri.host.isNullOrBlank()) return null
            if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) return null
            return trimmed
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
