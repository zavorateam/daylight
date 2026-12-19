package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.data.integrations.HealthSleepSession
import com.example.data.integrations.HealthSleepStageSample
import com.example.data.integrations.HealthTimedValue

@Entity(tableName = "health_connect_sessions")
data class HealthConnectSessionEntity(
    @PrimaryKey val sessionKey: String,
    val recordId: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val title: String?,
    val notes: String?,
    val dataOrigin: String,
    val source: String = "health_connect"
) {
    companion object {
        fun from(session: HealthSleepSession): HealthConnectSessionEntity {
            val origin = session.dataOrigin
            return HealthConnectSessionEntity(
                sessionKey = healthConnectSessionKey(origin, session.id),
                recordId = session.id,
                startEpochMs = session.start.toEpochMilli(),
                endEpochMs = session.end.toEpochMilli(),
                title = session.title,
                notes = session.notes,
                dataOrigin = origin,
                source = "health_connect"
            )
        }
    }
}

@Entity(
    tableName = "health_connect_stage_intervals",
    foreignKeys = [ForeignKey(
        entity = HealthConnectSessionEntity::class,
        parentColumns = ["sessionKey"],
        childColumns = ["sessionKey"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["sessionKey"])]
)
data class HealthConnectStageEntity(
    @PrimaryKey val stageKey: String,
    val sessionKey: String,
    val sessionRecordId: String,
    val stageIndex: Int,
    val stage: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val dataOrigin: String,
    val source: String = "health_connect"
) {
    companion object {
        fun from(session: HealthSleepSession, sample: HealthSleepStageSample, index: Int): HealthConnectStageEntity {
            val sessionKey = healthConnectSessionKey(session.dataOrigin, session.id)
            return HealthConnectStageEntity(
                stageKey = "$sessionKey:stage:$index",
                sessionKey = sessionKey,
                sessionRecordId = session.id,
                stageIndex = index,
                stage = sample.stage.name,
                startEpochMs = sample.start.toEpochMilli(),
                endEpochMs = sample.end.toEpochMilli(),
                dataOrigin = session.dataOrigin,
                source = "health_connect"
            )
        }
    }
}

@Entity(
    tableName = "health_connect_metric_samples",
    foreignKeys = [ForeignKey(
        entity = HealthConnectSessionEntity::class,
        parentColumns = ["sessionKey"],
        childColumns = ["sessionKey"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(value = ["sessionKey"]), Index(value = ["metricType", "timeEpochMs"])]
)
data class HealthConnectMetricSampleEntity(
    @PrimaryKey val sampleKey: String,
    val sessionKey: String,
    val sessionRecordId: String,
    val metricType: String,
    val recordId: String,
    val sampleIndex: Int,
    val timeEpochMs: Long,
    val value: Double,
    val unit: String,
    val dataOrigin: String,
    val source: String = "health_connect"
) {
    companion object {
        fun from(
            session: HealthSleepSession,
            metricType: String,
            sample: HealthTimedValue
        ): HealthConnectMetricSampleEntity {
            val sessionKey = healthConnectSessionKey(session.dataOrigin, session.id)
            val originPart = "${sample.dataOrigin.length}:${sample.dataOrigin}"
            val recordPart = "${sample.recordId.length}:${sample.recordId}"
            return HealthConnectMetricSampleEntity(
                sampleKey = "$sessionKey:$metricType:$originPart:$recordPart:${sample.sampleIndex}",
                sessionKey = sessionKey,
                sessionRecordId = session.id,
                metricType = metricType,
                recordId = sample.recordId,
                sampleIndex = sample.sampleIndex,
                timeEpochMs = sample.time.toEpochMilli(),
                value = sample.value,
                unit = sample.unit,
                dataOrigin = sample.dataOrigin,
                source = "health_connect"
            )
        }
    }
}

private fun healthConnectSessionKey(dataOrigin: String, recordId: String): String =
    "${dataOrigin.length}:$dataOrigin:$recordId"
