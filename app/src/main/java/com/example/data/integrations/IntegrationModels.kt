package com.example.data.integrations

import androidx.compose.runtime.Immutable

private val HA_ENTITY_ID_PATTERN = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")

enum class IntegrationState {
    DISABLED,
    PERMISSION_REQUIRED,
    OFFLINE_BLOCKED,
    DATA_SAVER_BLOCKED,
    LOCATION_REQUIRED,
    CONNECTING,
    CONNECTED,
    ERROR
}

@Immutable
data class CalendarSummary(
    val id: Long,
    val displayName: String,
    val accountName: String
)

@Immutable
data class UpcomingCalendarEvent(
    val id: Long,
    val title: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val calendarName: String
)

@Immutable
data class CalendarIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val calendars: List<CalendarSummary> = emptyList(),
    val upcomingEvents: List<UpcomingCalendarEvent> = emptyList(),
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
)

@Immutable
data class LocationIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val isManualOverride: Boolean = false,
    val provider: String? = null,
    val lastUpdateEpochMs: Long? = null,
    val errorDetail: String? = null
)

@Immutable
data class WeatherRadiationSample(
    /** Open-Meteo hourly radiation values are means over the preceding hour. */
    val intervalStartEpochMs: Long,
    val intervalEndEpochMs: Long,
    val diffuseHorizontalIrradianceWm2: Double?,
    val directHorizontalIrradianceWm2: Double?,
    val directNormalIrradianceWm2: Double?,
    val globalHorizontalIrradianceWm2: Double?,
    val source: String = "open_meteo_weather_forecast"
)

@Immutable
data class WeatherIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val temperatureC: Double? = null,
    val weatherCode: Int? = null,
    val windKmh: Double? = null,
    val radiationSamples: List<WeatherRadiationSample> = emptyList(),
    val requestedLatitude: Double? = null,
    val requestedLongitude: Double? = null,
    val radiationGridLatitude: Double? = null,
    val radiationGridLongitude: Double? = null,
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
) {
    val diffuseCoverageCount: Int
        get() = radiationSamples.count { it.diffuseHorizontalIrradianceWm2 != null }
}

enum class HaEntityRole(val preferredDomains: List<String>) {
    LIGHT_SENSOR(listOf("sensor")),
    SLEEP_SENSOR(listOf("binary_sensor", "sensor")),
    WAKE_LIGHT(listOf("light")),
    ROUTINE_SWITCH(listOf("switch", "script", "scene", "automation"));

    fun accepts(entity: HomeAssistantEntitySummary): Boolean {
        if (entity.domain !in preferredDomains || entity.entityId.substringBefore('.') != entity.domain) return false
        val searchable = "${entity.entityId} ${entity.friendlyName}".lowercase(java.util.Locale.ROOT)
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll(searchable.replace('_', ' '))
            .map { it.value }
            .toList()
        return when (this) {
            LIGHT_SENSOR -> entity.deviceClass.equals("illuminance", ignoreCase = true) ||
                entity.unit.equals("lx", ignoreCase = true) ||
                entity.unit.equals("lux", ignoreCase = true) ||
                matchesAnyTermOrPhrase(
                    tokens,
                    searchable,
                    listOf(
                        "lux", "illuminance", "light level", "ambient light", "brightness",
                        "освещ*", "яркост*", "люкс", "свет*",
                        "luminosité", "luminosite", "éclairement", "eclairement", "lumière", "lumiere",
                        "iluminación", "iluminacion", "luminosidad", "luz",
                        "سطوع", "إضاءة", "اضاءة", "ضوء", "لوكس",
                        "प्रकाश", "रोशनी", "照度", "光照", "亮度", "光强"
                    ),
                    substringTerms = setOf("照度", "光照", "亮度", "光强")
                )
            SLEEP_SENSOR -> {
                val deviceClass = entity.deviceClass?.lowercase(java.util.Locale.ROOT)
                val sleepTerms = listOf(
                    "sleep", "sleeping", "asleep", "awake", "sleep duration", "sleep quality", "sleep stage",
                    "presence", "occupancy", "occupied", "in bed", "bed occupied", "bedroom presence",
                    "bedroom occupancy", "сон", "спит", "спящий", "сна", "бодрств*", "присутств*",
                    "занятость", "кровати", "в кровати", "сон длительность", "sommeil", "endormi", "éveil",
                    "eveil", "présence", "presence", "occupation", "lit occupé", "lit occupe",
                    "durée sommeil", "duree sommeil", "sueño", "sueno", "dormido", "despierto",
                    "presencia", "ocupación", "ocupacion", "cama ocupada", "duración sueño", "duracion sueno",
                    "睡眠", "睡觉", "入睡", "清醒", "在床", "卧床", "占用", "有人",
                    "نوم", "نائم", "مستيقظ", "حضور", "إشغال", "اشغال", "في السرير",
                    "नींद", "सोना", "सोया", "जागना", "उपस्थिति", "बिस्तर पर"
                )
                val hasSemanticName = matchesAnyTermOrPhrase(
                    tokens,
                    searchable,
                    sleepTerms,
                    substringTerms = setOf("睡眠", "睡觉", "入睡", "清醒", "在床", "卧床", "占用", "有人")
                )
                if (entity.domain == "binary_sensor") {
                    deviceClass in setOf("occupancy", "presence") || hasSemanticName
                } else {
                    val measurementClasses = setOf(
                        "temperature", "humidity", "pressure", "illuminance", "voltage", "current",
                        "power", "energy", "frequency", "battery", "distance", "speed", "carbon_dioxide",
                        "carbon_monoxide", "pm1", "pm10", "pm25", "nitrogen_dioxide", "ozone",
                        "sound_pressure", "signal_strength"
                    )
                    val measurementWords = setOf(
                        "temperature", "temp", "humidity", "pressure", "heart", "heartrate", "bpm",
                        "steps", "step", "calories", "energy", "power", "voltage", "current", "battery",
                        "distance", "speed", "температура", "влажность", "давление", "пульс", "сердце",
                        "шаги", "калории", "энергия", "température", "temperature", "humidité", "humidite",
                        "presión", "presion", "temperatura", "frecuencia", "ritmo", "pasos", "calorías",
                        "calorias", "batterie", "température", "الحرارة", "رطوبة", "ضغط", "نبض", "درجة",
                        "तापमान", "नमी", "दबाव", "हृदय", "कदम"
                    )
                    deviceClass !in measurementClasses && tokens.none { it in measurementWords } && hasSemanticName
                }
            }
            WAKE_LIGHT, ROUTINE_SWITCH -> true
        }
    }
}

private fun matchesAnyTermOrPhrase(
    tokens: List<String>,
    searchable: String,
    terms: List<String>,
    substringTerms: Set<String> = emptySet()
): Boolean {
    if (substringTerms.any(searchable::contains)) return true
    return terms.any { term ->
        val normalized = term.lowercase(java.util.Locale.ROOT)
        val prefixMatch = normalized.endsWith('*')
        val parts = normalized.removeSuffix("*").split(Regex("[\\s_]+"))
        when {
            parts.size == 1 && prefixMatch -> tokens.any { it.startsWith(parts.single()) }
            parts.size == 1 -> parts.single() in tokens
            else -> tokens.windowed(parts.size).any { it == parts }
        }
    }
}

@Immutable
data class HomeAssistantEntitySummary(
    val entityId: String,
    val friendlyName: String,
    val domain: String,
    val state: String,
    val unit: String? = null,
    val deviceClass: String? = null,
    val stateClass: String? = null,
    val confidenceValue: Double? = null,
    val confidenceScale: String? = null,
    val stageValue: String? = null,
    val segmentValue: String? = null,
    val lastChanged: String? = null
) {
    val formattedState: String
        get() = if (!unit.isNullOrBlank() && state.isNotBlank() && state != "unknown" && state != "unavailable") {
            "$state $unit"
        } else {
            state
        }

    val numericStateOrNull: Double?
        get() = state.toDoubleOrNull()?.takeIf { it.isFinite() }

    val normalizedConfidenceOrNull: Double?
        get() {
            val value = confidenceValue ?: numericStateOrNull ?: return null
            val scale = confidenceScale?.trim()?.lowercase(java.util.Locale.ROOT)
            val normalizedUnit = unit?.trim()?.lowercase(java.util.Locale.ROOT)
            val normalized = when {
                normalizedUnit in setOf("%", "percent", "percentage") &&
                    scale in setOf(null, "%", "percent", "percentage", "0-100") -> value / 100.0
                normalizedUnit.isNullOrBlank() && scale in setOf("%", "percent", "percentage", "0-100") -> value / 100.0
                normalizedUnit.isNullOrBlank() && scale in setOf("0-1", "ratio", "fraction") -> value
                normalizedUnit.isNullOrBlank() && value in 0.0..1.0 && scale == null -> value
                else -> return null
            }
            return normalized.takeIf { it.isFinite() && it in 0.0..1.0 }
        }

    val durationSecondsOrNull: Double?
        get() {
            val value = numericStateOrNull ?: return null
            val multiplier = when (unit?.trim()?.lowercase(java.util.Locale.ROOT)) {
                "s", "sec", "second", "seconds" -> 1.0
                "ms", "millisecond", "milliseconds" -> 0.001
                "min", "mins", "minute", "minutes" -> 60.0
                "h", "hr", "hour", "hours" -> 3600.0
                else -> return null
            }
            return (value * multiplier).takeIf { it.isFinite() && it >= 0.0 }
        }
}

/** Typed signals used by sleep-data integrations; deliberately separate from HA control roles. */
enum class HaSleepSignalKind {
    CONFIDENCE,
    DURATION,
    SEGMENT,
    SLEEP_STATE_OCCUPANCY,
    STAGE,
    ONSET,
    WAKE_TIME,
    HEART_RATE,
    SPO2,
    RESPIRATORY_RATE
}

/** Strict semantic classifier. Names are token/phrase matched; values and units must agree. */
object HaSleepSignalCatalog {
    private val timestampRegex = Regex("^\\d{4}-\\d{2}-\\d{2}T.*(?:Z|[+-]\\d{2}:?\\d{2})$")
    private val recognizedSleepStages = setOf(
        "awake", "sleeping", "light", "deep", "rem", "n1", "n2", "n3",
        "unknown", "out_of_bed", "awake_in_bed"
    )

    fun classify(entity: HomeAssistantEntitySummary): HaSleepSignalKind? {
        val tokens = Regex("[\\p{L}\\p{N}]+")
            .findAll("${entity.entityId} ${entity.friendlyName}".lowercase(java.util.Locale.ROOT).replace('_', ' '))
            .map { it.value }.toList()
        fun has(vararg words: String) = words.any { it in tokens }
        fun hasPhrase(vararg words: String) = words.isNotEmpty() && tokens.windowed(words.size).any { it == words.toList() }
        if (entity.entityId.substringBefore('.') != entity.domain) return null
        val unit = entity.unit?.trim()?.lowercase(java.util.Locale.ROOT)
        val deviceClass = entity.deviceClass?.trim()?.lowercase(java.util.Locale.ROOT)
        val illuminanceMetadata = setOf("lx", "lux", "illuminance", "illuminance_lux", "fc", "foot_candle", "foot-candle")
        val isIlluminance = deviceClass in illuminanceMetadata || unit in illuminanceMetadata ||
            entity.stageValue?.trim()?.lowercase(java.util.Locale.ROOT) in illuminanceMetadata ||
            entity.segmentValue?.trim()?.lowercase(java.util.Locale.ROOT) in illuminanceMetadata
        val state = entity.state.trim()
        val numeric = entity.numericStateOrNull
        val scalarAvailable = state.isNotEmpty() && state !in setOf("unknown", "unavailable", "none")

        // Confidence is checked first and can never be interpreted as a stage.
        val confidenceScale = entity.confidenceScale?.trim()?.lowercase(java.util.Locale.ROOT)
        val explicitConfidenceScale = unit in setOf("%", "percent", "percentage") ||
            confidenceScale in setOf("%", "percent", "percentage", "0-100", "0-1", "ratio", "fraction")
        val confidenceStateMissing = numeric == null && entity.confidenceValue == null
        if (entity.domain == "sensor" && has("sleep") && has("confidence") &&
            (entity.normalizedConfidenceOrNull != null || (confidenceStateMissing && explicitConfidenceScale)) &&
            !isIlluminance) {
            return HaSleepSignalKind.CONFIDENCE
        }
        if (entity.domain == "sensor" && has("sleep") && has("duration") &&
            unit in setOf("ms", "millisecond", "milliseconds", "s", "sec", "second", "seconds", "min", "mins", "minute", "minutes", "h", "hr", "hour", "hours")) {
            return HaSleepSignalKind.DURATION
        }
        val segmentMetadataNumeric = entity.segmentValue?.toDoubleOrNull()?.takeIf { it.isFinite() }
        if (entity.domain == "sensor" && has("sleep") && has("segment") &&
            (unit in setOf("segment", "segments", "count", "ms", "millisecond", "milliseconds", "s", "sec", "second", "seconds", "min", "mins", "minute", "minutes") || segmentMetadataNumeric != null) &&
            !has("confidence", "stage") && !isIlluminance) {
            return HaSleepSignalKind.SEGMENT
        }
        val normalizedStage = (entity.stageValue ?: state).trim().lowercase(java.util.Locale.ROOT)
            .replace('-', '_').replace(' ', '_')
        if (entity.domain == "sensor" && has("sleep") && has("stage") &&
            normalizedStage in recognizedSleepStages && !has("confidence") && !isIlluminance) {
            return HaSleepSignalKind.STAGE
        }
        val sleepOrBedContext = has("sleep", "sleeping", "asleep", "awake") ||
            hasPhrase("in", "bed") || hasPhrase("bed", "occupied") || hasPhrase("bed", "occupancy") ||
            (has("bed") && has("presence", "occupancy", "occupied"))
        if (entity.domain == "binary_sensor" && sleepOrBedContext &&
            state.lowercase(java.util.Locale.ROOT) in setOf("on", "off") &&
            (deviceClass in setOf("occupancy", "presence") || has("asleep", "sleeping", "occupancy", "occupied") ||
                hasPhrase("in", "bed") || hasPhrase("bed", "occupied") || hasPhrase("bed", "occupancy"))) {
            return HaSleepSignalKind.SLEEP_STATE_OCCUPANCY
        }
        if (entity.domain == "sensor" && hasPhrase("sleep", "state") &&
            state.lowercase(java.util.Locale.ROOT).replace('-', '_').replace(' ', '_') in
            setOf("asleep", "sleeping", "awake", "in_bed", "out_of_bed")) {
            return HaSleepSignalKind.SLEEP_STATE_OCCUPANCY
        }
        if (entity.domain == "sensor" && has("sleep") &&
            (has("onset") || hasPhrase("sleep", "start")) && !has("stage") && timestampRegex.matches(state)) {
            return HaSleepSignalKind.ONSET
        }
        if (entity.domain == "sensor" && has("sleep") &&
            (has("wakeup") || has("wake") || hasPhrase("sleep", "end")) && timestampRegex.matches(state)) {
            return HaSleepSignalKind.WAKE_TIME
        }
        if (entity.domain == "sensor" && has("sleep") &&
            (has("heartrate") || hasPhrase("heart", "rate")) && numeric != null && unit in setOf("bpm", "beats/min", "beat/min")) {
            return HaSleepSignalKind.HEART_RATE
        }
        if (entity.domain == "sensor" && has("sleep") &&
            (has("spo2") || hasPhrase("oxygen", "saturation")) && numeric != null &&
            unit in setOf("%", "percent", "percentage")) {
            return HaSleepSignalKind.SPO2
        }
        if (entity.domain == "sensor" && has("sleep") &&
            (hasPhrase("respiratory", "rate") || hasPhrase("breathing", "rate")) && numeric != null &&
            unit in setOf("/min", "breaths/min", "rpm")) {
            return HaSleepSignalKind.RESPIRATORY_RATE
        }
        return null
    }
}

@Immutable
data class HomeAssistantBindings(
    val lightSensorEntityId: String? = null,
    val sleepSensorEntityId: String? = null,
    val wakeLightEntityId: String? = null,
    val routineSwitchEntityId: String? = null,
    val sleepSignalEntityIds: Map<HaSleepSignalKind, Set<String>> = emptyMap()
) {
    fun get(kind: HaSleepSignalKind): String? = getAll(kind).firstOrNull()

    fun getAll(kind: HaSleepSignalKind): Set<String> = sleepSignalEntityIds[kind].orEmpty()

    fun withSleepSignal(kind: HaSleepSignalKind, entityId: String?): HomeAssistantBindings {
        val clean = entityId?.trim()?.takeIf { it.isNotEmpty() }
        if (clean != null && (
                !HA_ENTITY_ID_PATTERN.matches(clean) || clean.substringBefore('.') !in SLEEP_SIGNAL_DOMAINS ||
                    clean == wakeLightEntityId
            )) return this
        return copy(sleepSignalEntityIds = sleepSignalEntityIds.toMutableMap().apply {
            if (clean == null) remove(kind) else put(kind, setOf(clean))
        }.toMap())
    }

    fun addSleepSignal(kind: HaSleepSignalKind, entityId: String): HomeAssistantBindings {
        val clean = entityId.trim().takeIf { it.isNotEmpty() } ?: return this
        if (!HA_ENTITY_ID_PATTERN.matches(clean) || clean.substringBefore('.') !in SLEEP_SIGNAL_DOMAINS ||
            clean == wakeLightEntityId
        ) return this
        return copy(sleepSignalEntityIds = sleepSignalEntityIds + (kind to (getAll(kind) + clean)))
    }

    fun withSleepSignals(kind: HaSleepSignalKind, entityIds: Collection<String>): HomeAssistantBindings {
        val candidates = entityIds.map { it.trim() }.filter { it.isNotEmpty() }
        if (candidates.any {
                !HA_ENTITY_ID_PATTERN.matches(it) || it.substringBefore('.') !in SLEEP_SIGNAL_DOMAINS ||
                    it == wakeLightEntityId
            }) return this
        val clean = candidates.toSet()
        return copy(sleepSignalEntityIds = sleepSignalEntityIds.toMutableMap().apply {
            if (clean.isEmpty()) remove(kind) else put(kind, clean)
        }.toMap())
    }

    /** Migrate the legacy single sleep binding only when entity metadata identifies one safe type. */
    fun migrateLegacySleepBinding(entities: List<HomeAssistantEntitySummary>): HomeAssistantBindings {
        val legacy = sleepSensorEntityId ?: return this
        val entity = entities.firstOrNull { it.entityId == legacy } ?: return this
        val kind = HaSleepSignalCatalog.classify(entity) ?: return this
        return copy(sleepSensorEntityId = null, sleepSignalEntityIds = sleepSignalEntityIds + (kind to (getAll(kind) + legacy)))
    }

    fun get(role: HaEntityRole): String? = when (role) {
        HaEntityRole.LIGHT_SENSOR -> lightSensorEntityId
        HaEntityRole.SLEEP_SENSOR -> sleepSensorEntityId
            ?: get(HaSleepSignalKind.DURATION)
            ?: get(HaSleepSignalKind.SLEEP_STATE_OCCUPANCY)
            ?: get(HaSleepSignalKind.STAGE)
            ?: get(HaSleepSignalKind.SEGMENT)
            ?: get(HaSleepSignalKind.CONFIDENCE)
            ?: get(HaSleepSignalKind.ONSET)
            ?: get(HaSleepSignalKind.WAKE_TIME)
            ?: get(HaSleepSignalKind.HEART_RATE)
            ?: get(HaSleepSignalKind.SPO2)
            ?: get(HaSleepSignalKind.RESPIRATORY_RATE)
        HaEntityRole.WAKE_LIGHT -> wakeLightEntityId
        HaEntityRole.ROUTINE_SWITCH -> routineSwitchEntityId
    }

    fun withRole(role: HaEntityRole, entityId: String?): HomeAssistantBindings {
        val clean = entityId?.takeIf { it.isNotBlank() }
        return when (role) {
            HaEntityRole.LIGHT_SENSOR -> copy(lightSensorEntityId = clean)
            HaEntityRole.SLEEP_SENSOR -> copy(sleepSensorEntityId = clean, sleepSignalEntityIds = emptyMap())
            HaEntityRole.WAKE_LIGHT -> {
                if (clean != null &&
                    (!HA_ENTITY_ID_PATTERN.matches(clean) || clean.substringBefore('.') != "light")
                ) return this
                copy(
                    wakeLightEntityId = clean,
                    sleepSensorEntityId = if (clean != null && sleepSensorEntityId == clean) null else sleepSensorEntityId,
                    sleepSignalEntityIds = if (clean == null) sleepSignalEntityIds else
                        sleepSignalEntityIds.mapValues { (_, ids) -> ids - clean }.filterValues { it.isNotEmpty() }
                )
            }
            HaEntityRole.ROUTINE_SWITCH -> copy(routineSwitchEntityId = clean)
        }
    }

    companion object {
        private val SLEEP_SIGNAL_DOMAINS = setOf("sensor", "binary_sensor")
    }
}

@Immutable
data class HomeAssistantIntegrationStatus(
    val state: IntegrationState = IntegrationState.DISABLED,
    val hasStoredToken: Boolean = false,
    val keystoreAvailable: Boolean = true,
    val serverMessage: String? = null,
    val entityCount: Int? = null,
    val entities: List<HomeAssistantEntitySummary> = emptyList(),
    val bindings: HomeAssistantBindings = HomeAssistantBindings(),
    val lastSyncEpochMs: Long? = null,
    val errorDetail: String? = null
) {
    fun boundEntity(role: HaEntityRole): HomeAssistantEntitySummary? {
        val id = bindings.get(role) ?: return null
        return entities.firstOrNull { it.entityId == id }
    }
}

@Immutable
data class IntegrationsUiState(
    val calendar: CalendarIntegrationStatus = CalendarIntegrationStatus(),
    val location: LocationIntegrationStatus = LocationIntegrationStatus(),
    val weather: WeatherIntegrationStatus = WeatherIntegrationStatus(),
    val homeAssistant: HomeAssistantIntegrationStatus = HomeAssistantIntegrationStatus(),
    val healthConnect: HealthConnectIntegrationStatus = HealthConnectIntegrationStatus()
)

@Immutable
data class HealthConnectIntegrationStatus(
    val availability: HealthConnectAvailability = HealthConnectAvailability.NOT_SUPPORTED,
    val grantedPermissions: Set<String> = emptySet(),
    val sessions: List<HealthSleepSession> = emptyList(),
    val isLoading: Boolean = false,
    val lastReadEpochMs: Long? = null,
    val errorCode: String? = null
) {
    val canReadSleep: Boolean
        get() = androidx.health.connect.client.permission.HealthPermission
            .getReadPermission(androidx.health.connect.client.records.SleepSessionRecord::class) in grantedPermissions

    val canReadAllRequestedData: Boolean
        get() = listOf(
            androidx.health.connect.client.permission.HealthPermission
                .getReadPermission(androidx.health.connect.client.records.SleepSessionRecord::class),
            androidx.health.connect.client.permission.HealthPermission
                .getReadPermission(androidx.health.connect.client.records.HeartRateRecord::class),
            androidx.health.connect.client.permission.HealthPermission
                .getReadPermission(androidx.health.connect.client.records.OxygenSaturationRecord::class),
            androidx.health.connect.client.permission.HealthPermission
                .getReadPermission(androidx.health.connect.client.records.RespiratoryRateRecord::class)
        ).all { it in grantedPermissions }
}
