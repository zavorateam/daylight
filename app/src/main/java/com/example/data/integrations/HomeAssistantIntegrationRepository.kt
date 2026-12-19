package com.example.data.integrations

import com.example.platform.security.CredentialStorage
import com.example.platform.security.SecureCredentialStore
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Connects to a user-configured Home Assistant instance over HTTPS (or local HTTP when allowed).
 * Access tokens are read exclusively from [CredentialStorage] (Android Keystore) and are never logged.
 */
class HomeAssistantIntegrationRepository(
    private val credentialStore: CredentialStorage,
    private val bindingsStore: HaBindingsStorage = InMemoryHaBindingsStore(),
    private val client: OkHttpClient = defaultClient()
) {

    fun loadBindings(): HomeAssistantBindings = bindingsStore.load()

    fun saveBindings(bindings: HomeAssistantBindings) {
        bindingsStore.save(bindings)
    }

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
            keystoreAvailable = ksAvailable,
            bindings = bindingsStore.load()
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
        val bindings = bindingsStore.load()
        if (!optIn) {
            return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.DISABLED,
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable,
                bindings = bindings
            )
        }
        if (offlineMode) {
            return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.OFFLINE_BLOCKED,
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable,
                bindings = bindings
            )
        }
        val baseUrl = normalizeBaseUrl(rawUrl)
            ?: return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.ERROR,
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable,
                bindings = bindings,
                errorDetail = "invalid_url"
            )
        val token = credentialStore.readSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
        if (token.isNullOrBlank()) {
            return@withContext HomeAssistantIntegrationStatus(
                state = IntegrationState.ERROR,
                hasStoredToken = false,
                keystoreAvailable = ksAvailable,
                bindings = bindings,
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
                        bindings = bindings,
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
            val parsedEntities = runCatching {
                client.newCall(statesReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        parseEntitiesJson(resp.body?.string().orEmpty())
                    } else null
                }
            }.getOrNull()

            HomeAssistantIntegrationStatus(
                state = IntegrationState.CONNECTED,
                hasStoredToken = true,
                keystoreAvailable = ksAvailable,
                serverMessage = message,
                entityCount = parsedEntities?.size,
                entities = parsedEntities.orEmpty(),
                bindings = bindings,
                lastSyncEpochMs = nowEpochMs
            )
        }.getOrElse { err ->
            HomeAssistantIntegrationStatus(
                state = IntegrationState.ERROR,
                hasStoredToken = true,
                keystoreAvailable = ksAvailable,
                bindings = bindings,
                errorDetail = err.message ?: err.javaClass.simpleName
            )
        }
    }

    /**
     * Triggers a safe Home Assistant service call for a user-bound entity (e.g. light.turn_on / switch.turn_on).
     * Never logs the token. Returns Result<Unit> indicating HTTP success.
     */
    suspend fun callEntityService(
        optIn: Boolean,
        offlineMode: Boolean,
        rawUrl: String,
        entityId: String,
        service: String = "toggle"
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!optIn) return@withContext Result.failure(IllegalStateException("disabled"))
        if (offlineMode) return@withContext Result.failure(IllegalStateException("offline"))
        val baseUrl = normalizeBaseUrl(rawUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("invalid_url"))
        if (!ENTITY_ID_REGEX.matches(entityId)) {
            return@withContext Result.failure(IllegalArgumentException("invalid_entity_id"))
        }
        val domain = entityId.substringBefore('.')
        if (domain !in ALLOWED_CONTROL_DOMAINS) {
            return@withContext Result.failure(IllegalArgumentException("unsupported_domain"))
        }
        if (service !in ALLOWED_SERVICES) {
            return@withContext Result.failure(IllegalArgumentException("unsupported_service"))
        }
        val token = credentialStore.readSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
        if (token.isNullOrBlank()) {
            return@withContext Result.failure(IllegalStateException("missing_token"))
        }
        val payload = JSONObject().put("entity_id", entityId).toString()
        val req = Request.Builder()
            .url("$baseUrl/api/services/$domain/$service")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        runCatching {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
            }
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ENTITY_ID_REGEX = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")
        private val ALLOWED_CONTROL_DOMAINS = setOf("light", "switch", "script", "scene", "automation")
        private val ALLOWED_SERVICES = setOf("turn_on", "turn_off", "toggle", "trigger")

        /**
         * Parses a `/api/states` JSON array into a sorted list of [HomeAssistantEntitySummary].
         * Tolerates missing attributes and non-standard state entries.
         */
        fun parseEntitiesJson(rawJson: String): List<HomeAssistantEntitySummary> {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty()) return emptyList()
            val array = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            val out = ArrayList<HomeAssistantEntitySummary>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val entityId = obj.optString("entity_id", "").trim()
                if (entityId.isEmpty() || '.' !in entityId) continue
                val domain = entityId.substringBefore('.')
                val state = obj.optString("state", "")
                val attrs = obj.optJSONObject("attributes")
                val friendlyName = attrs?.optString("friendly_name", "")?.takeIf { it.isNotBlank() } ?: entityId
                val unit = attrs?.optString("unit_of_measurement", "")?.takeIf { it.isNotBlank() }
                val deviceClass = attrs?.optString("device_class", "")?.takeIf { it.isNotBlank() }
                out.add(
                    HomeAssistantEntitySummary(
                        entityId = entityId,
                        friendlyName = friendlyName,
                        domain = domain,
                        state = state,
                        unit = unit,
                        deviceClass = deviceClass
                    )
                )
            }
            out.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.friendlyName })
            return out
        }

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
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
