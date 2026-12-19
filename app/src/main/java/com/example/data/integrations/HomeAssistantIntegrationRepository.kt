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
                    } else {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                }
            }.getOrElse {
                return@withContext HomeAssistantIntegrationStatus(
                    state = IntegrationState.ERROR,
                    hasStoredToken = true,
                    keystoreAvailable = ksAvailable,
                    bindings = bindings,
                    errorDetail = "entity_inventory_unavailable"
                )
            }

            // Upgrade the legacy single sleep binding only after the corresponding entity's
            // actual state metadata is available. The legacy value remains intact if unresolved.
            val migratedBindings = bindings.migrateLegacySleepBinding(parsedEntities.orEmpty())
            if (migratedBindings != bindings) bindingsStore.save(migratedBindings)

            HomeAssistantIntegrationStatus(
                state = IntegrationState.CONNECTED,
                hasStoredToken = true,
                keystoreAvailable = ksAvailable,
                serverMessage = message,
                entityCount = parsedEntities.size,
                entities = parsedEntities,
                bindings = migratedBindings,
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
         * Parses a valid `/api/states` JSON array into a sorted list of [HomeAssistantEntitySummary].
         * A real empty array is valid; blank/malformed payloads and malformed entries are errors.
         * Missing optional attributes remain tolerated.
         */
        fun parseEntitiesJson(rawJson: String): List<HomeAssistantEntitySummary> {
            val trimmed = rawJson.trim()
            require(trimmed.isNotEmpty()) { "empty_entity_inventory_payload" }
            val array = JSONArray(trimmed)
            val out = ArrayList<HomeAssistantEntitySummary>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i)
                    ?: throw IllegalArgumentException("invalid_entity_inventory_entry_$i")
                val entityId = obj.optString("entity_id", "").trim()
                require(ENTITY_ID_REGEX.matches(entityId)) { "invalid_entity_id_at_$i" }
                val domain = entityId.substringBefore('.')
                val stateValue = obj.opt("state")
                require(stateValue is String && stateValue.isNotBlank()) { "invalid_entity_state_at_$i" }
                val state = stateValue
                val attrs = obj.optJSONObject("attributes")
                val friendlyName = attrs?.optString("friendly_name", "")?.takeIf { it.isNotBlank() } ?: entityId
                val unit = attrs?.optString("unit_of_measurement", "")?.takeIf { it.isNotBlank() }
                val deviceClass = attrs?.optString("device_class", "")?.takeIf { it.isNotBlank() }
                val stateClass = attrs?.optString("state_class", "")?.takeIf { it.isNotBlank() }
                fun scalarString(key: String): String? {
                    val value = attrs?.opt(key) ?: return null
                    return when (value) {
                        is String -> value.takeIf { it.isNotBlank() && it.length <= 128 }
                        is Number -> value.toString().takeIf { it.length <= 64 }
                        is Boolean -> value.toString()
                        else -> null
                    }
                }
                fun finiteNumber(key: String): Double? = scalarString(key)
                    ?.toDoubleOrNull()?.takeIf { it.isFinite() }
                out.add(
                    HomeAssistantEntitySummary(
                        entityId = entityId,
                        friendlyName = friendlyName,
                        domain = domain,
                        state = state,
                        unit = unit,
                        deviceClass = deviceClass,
                        stateClass = stateClass,
                        confidenceValue = finiteNumber("confidence"),
                        confidenceScale = scalarString("confidence_scale") ?: scalarString("confidence_unit"),
                        stageValue = scalarString("sleep_stage") ?: scalarString("stage"),
                        segmentValue = scalarString("sleep_segment") ?: scalarString("segment"),
                        lastChanged = obj.optString("last_changed", "").takeIf { it.isNotBlank() && it.length <= 64 }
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
