package com.example.data.integrations

import java.time.Instant

/** Persistence-only representation of records imported by older builds. No Health Connect SDK
 * or runtime provider is linked into the app; these types keep legacy Room rows readable. */
enum class HealthSleepStage {
    UNKNOWN, AWAKE, SLEEPING, OUT_OF_BED, AWAKE_IN_BED, LIGHT, DEEP, REM
}

data class HealthSleepStageSample(
    val stage: HealthSleepStage,
    val start: Instant,
    val end: Instant
)

data class HealthTimedValue(
    val time: Instant,
    val value: Double,
    val unit: String,
    val dataOrigin: String,
    val recordId: String,
    val sampleIndex: Int
)

data class HealthSleepSession(
    val id: String,
    val start: Instant,
    val end: Instant,
    val title: String?,
    val notes: String?,
    val stages: List<HealthSleepStageSample>,
    val heartRate: List<HealthTimedValue>,
    val oxygenSaturation: List<HealthTimedValue>,
    val respiratoryRate: List<HealthTimedValue>,
    val dataOrigin: String,
    val source: String = "health_connect"
)
