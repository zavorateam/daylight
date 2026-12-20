package com.example.data.integrations

import com.example.platform.security.CredentialStorage
import com.example.platform.security.SecureCredentialStore
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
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
    client: OkHttpClient = defaultClient(),
    private val localDns: Dns = Dns.SYSTEM
) {
    // HA credentials must never be forwarded through an unvalidated redirect.
    private val client = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun loadBindings(): HomeAssistantBindings = bindingsStore.load()

    fun saveBindings(bindings: HomeAssistantBindings) {
        bindingsStore.save(bindings)
    }

    fun currentStatus(optIn: Boolean, offlineMode: Boolean): HomeAssistantIntegrationStatus {
        val hasToken = credentialStore.hasSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)
        val ksAvailable = credentialStore.isSecureBackendAvailable()
        val credentialReadable = !hasToken ||
            !credentialStore.readSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN).isNullOrBlank()
        val state = when {
            !optIn -> IntegrationState.DISABLED
            offlineMode -> IntegrationState.OFFLINE_BLOCKED
            else -> IntegrationState.DISABLED
        }
        return HomeAssistantIntegrationStatus(
            state = state,
            hasStoredToken = hasToken,
            keystoreAvailable = ksAvailable && credentialReadable,
            bindings = bindingsStore.load(),
            errorDetail = if (hasToken && !credentialReadable) "credential_unavailable" else null
        )
    }

    fun saveToken(token: String): Boolean =
        credentialStore.saveSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN, token)

    fun clearToken(): Boolean =
        credentialStore.clearSecret(SecureCredentialStore.ALIAS_HOME_ASSISTANT_TOKEN)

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
                // Preserve the stored-envelope signal so Settings keeps the explicit Clear action
                // available when ciphertext exists but its device-bound Keystore key is unavailable.
                hasStoredToken = hasToken,
                keystoreAvailable = ksAvailable && !hasToken,
                bindings = bindings,
                errorDetail = if (hasToken) "credential_unavailable" else "missing_token"
            )
        }
        val httpClient = clientFor(baseUrl)

        runCatching {
            val pingReq = Request.Builder()
                .url("$baseUrl/api/")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val pingResponse = httpClient.newCall(pingReq).awaitCancellableResponse(MAX_SMALL_RESPONSE_BYTES)
            if (!pingResponse.isSuccessful) {
                return@withContext HomeAssistantIntegrationStatus(
                    state = IntegrationState.ERROR,
                    hasStoredToken = true,
                    keystoreAvailable = ksAvailable,
                    bindings = bindings,
                    errorDetail = "HTTP ${pingResponse.code}"
                )
            }
            val message = runCatching {
                JSONObject(pingResponse.body.orEmpty()).optString("message", "API running.")
            }.getOrDefault("OK")

            val statesReq = Request.Builder()
                .url("$baseUrl/api/states")
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            val parsedEntities = runCatching {
                val response = httpClient.newCall(statesReq).awaitCancellableResponse(MAX_STATES_RESPONSE_BYTES)
                if (response.isSuccessful) parseEntitiesJson(response.body.orEmpty())
                else throw IllegalStateException("HTTP ${response.code}")
            }.getOrElse { error ->
                if (error is CancellationException) throw error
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
            if (err is CancellationException) throw err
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
        val httpClient = clientFor(baseUrl)
        val payload = JSONObject().put("entity_id", entityId).toString()
        val req = Request.Builder()
            .url("$baseUrl/api/services/$domain/$service")
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            val response = httpClient.newCall(req).awaitCancellableResponse(MAX_SMALL_RESPONSE_BYTES)
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            Result.success(Unit)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun clientFor(baseUrl: String): OkHttpClient {
        if (!baseUrl.startsWith("http://", ignoreCase = true)) return client
        // A .local/.home.arpa suffix is not proof that DNS resolves to a private address. Validate
        // the exact address list OkHttp will use so cleartext DNS rebinding cannot target the WAN.
        return client.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = localDns.lookup(hostname)
                if (addresses.isEmpty() || addresses.any { !isLocalAddress(it) }) {
                    throw UnknownHostException("non_local_cleartext_target")
                }
                return addresses
            }
        }).build()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val ENTITY_ID_REGEX = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")
        private val ALLOWED_CONTROL_DOMAINS = setOf("light", "switch", "script", "scene", "automation")
        private val ALLOWED_SERVICES = setOf("turn_on", "turn_off", "toggle", "trigger")
        private const val MAX_SMALL_RESPONSE_BYTES = 64 * 1024L
        private const val MAX_STATES_RESPONSE_BYTES = 8 * 1024 * 1024L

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
         * HTTPS is allowed for any host. Cleartext HTTP is restricted to local endpoints so a
         * bearer token cannot be sent to an arbitrary public host without transport encryption.
         */
        fun normalizeBaseUrl(raw: String): String? {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https" && scheme != "http") return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            if (uri.rawUserInfo != null) return null
            if (!uri.query.isNullOrEmpty() || !uri.fragment.isNullOrEmpty()) return null
            if (scheme == "http" && !isLocalHttpHost(host)) return null
            return trimmed
        }

        private fun isLocalHttpHost(rawHost: String): Boolean {
            val host = rawHost.removePrefix("[").removeSuffix("]")
                .trimEnd('.').lowercase(java.util.Locale.ROOT)
            if (host == "localhost" || host.endsWith(".localhost") ||
                host.endsWith(".local") || host.endsWith(".home.arpa")
            ) return true

            val ipv4Parts = host.split('.')
            if (ipv4Parts.size == 4 && ipv4Parts.all { part ->
                    part.isNotEmpty() && part.all { it in '0'..'9' } &&
                        part.toIntOrNull()?.let { it in 0..255 && it.toString() == part } == true
                }
            ) {
                val octets = ipv4Parts.map(String::toInt)
                val first = octets[0]
                val second = octets[1]
                return first == 10 ||
                    first == 172 && second in 16..31 ||
                    first == 192 && second == 168 ||
                    first == 127 ||
                    first == 169 && second == 254
            }

            // Only parse IPv6 literals here. Never resolve arbitrary hostnames during validation.
            if (':' in host) {
                val address = runCatching { InetAddress.getByName(host) }.getOrNull()
                    as? Inet6Address ?: return false
                return isLocalAddress(address)
            }
            return false
        }

        private fun isLocalAddress(address: InetAddress): Boolean {
            if (address is Inet4Address) {
                val octets = address.address.map { it.toInt() and 0xFF }
                val first = octets[0]
                val second = octets[1]
                return first == 10 || first == 127 || first == 169 && second == 254 ||
                    first == 172 && second in 16..31 || first == 192 && second == 168
            }
            if (address is Inet6Address) {
                if (address.isLoopbackAddress || address.isLinkLocalAddress) return true
                val bytes = address.address
                if ((bytes[0].toInt() and 0xFE) == 0xFC) return true // Unique-local fc00::/7.
                val mappedIpv4 = bytes.take(10).all { it == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
                if (mappedIpv4) {
                    return isLocalAddress(InetAddress.getByAddress(bytes.copyOfRange(12, 16)))
                }
            }
            return false
        }

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
