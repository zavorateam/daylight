package com.example.data.integrations

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class HealthConnectAvailability { AVAILABLE, INSTALL_OR_UPDATE_REQUIRED, NOT_SUPPORTED }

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

data class HealthConnectReadResult(
    val sessions: List<HealthSleepSession>,
    val readAt: Instant,
    val source: String = "health_connect"
)

/**
 * Read-only Health Connect access. The caller owns runtime permission UI and should call
 * [requiredPermissions] through PermissionController's request contract only after consent.
 * Health Connect stages are never represented as PSG observations.
 */
class HealthConnectSleepRepository(context: Context) {
    private val appContext = context.applicationContext

    fun availability(): HealthConnectAvailability {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return HealthConnectAvailability.NOT_SUPPORTED
        return when (HealthConnectClient.getSdkStatus(appContext)) {
            HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.INSTALL_OR_UPDATE_REQUIRED
            else -> HealthConnectAvailability.NOT_SUPPORTED
        }
    }

    fun requiredPermissions(): Set<String> = setOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(RespiratoryRateRecord::class)
    )

    fun permissionRequestContract() = PermissionController.createRequestPermissionResultContract()

    suspend fun grantedPermissions(): Set<String> {
        if (availability() != HealthConnectAvailability.AVAILABLE) return emptySet()
        return try {
            HealthConnectClient.getOrCreate(appContext).permissionController.getGrantedPermissions()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptySet()
        }
    }

    suspend fun readSleepSessions(
        start: Instant,
        end: Instant
    ): HealthConnectReadResult {
        require(end.isAfter(start)) { "Health Connect query end must be after start" }
        check(availability() == HealthConnectAvailability.AVAILABLE) { "health_connect_not_available" }
        val client = HealthConnectClient.getOrCreate(appContext)
        val granted = client.permissionController.getGrantedPermissions()
        check(HealthPermission.getReadPermission(SleepSessionRecord::class) in granted) {
            "health_connect_sleep_permission_required"
        }

        val permissionSnapshot = requiredPermissions().intersect(granted)
        val sessionRecords = readAll(
            client,
            ReadRecordsRequest(
                recordType = SleepSessionRecord::class,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                pageSize = MAX_SESSIONS_PER_REFRESH
            ),
            ReadBudget(MAX_SESSIONS_PER_REFRESH)
        ).filterIsInstance<SleepSessionRecord>().sortedBy { it.startTime }
        check(sessionRecords.size <= MAX_SESSIONS_PER_REFRESH) {
            "health_connect_session_limit_exceeded"
        }
        val metricReadBudget = ReadBudget(MAX_METRIC_RECORDS_PER_REFRESH)
        val sessions = sessionRecords

        val canReadHeartRate = HealthPermission.getReadPermission(HeartRateRecord::class) in granted
        val canReadOxygen = HealthPermission.getReadPermission(OxygenSaturationRecord::class) in granted
        val canReadRespiratory = HealthPermission.getReadPermission(RespiratoryRateRecord::class) in granted

        val result = sessions.map { session ->
            val overlapping = TimeRangeFilter.between(session.startTime, session.endTime)
            val hr = if (canReadHeartRate) readAll(
                client,
                ReadRecordsRequest(HeartRateRecord::class, timeRangeFilter = overlapping, pageSize = 1000),
                metricReadBudget
            ).filterIsInstance<HeartRateRecord>().asSequence().flatMap { record ->
                record.samples.asSequence().mapIndexed { index, sample ->
                    HealthTimedValue(
                        sample.time,
                        sample.beatsPerMinute.toDouble(),
                        "bpm",
                        record.metadata.dataOrigin.packageName,
                        record.metadata.id,
                        index
                    )
                }
            }.filter { it.time >= session.startTime && it.time <= session.endTime }
                .sortedBy { it.time }
                .take(MAX_METRIC_SAMPLES_PER_SESSION)
                .toList() else emptyList()

            val spo2 = if (canReadOxygen) readAll(
                client,
                ReadRecordsRequest(OxygenSaturationRecord::class, timeRangeFilter = overlapping, pageSize = 1000),
                metricReadBudget
            ).filterIsInstance<OxygenSaturationRecord>().asSequence().map { record ->
                HealthTimedValue(
                    record.time,
                    record.percentage.value,
                    "%",
                    record.metadata.dataOrigin.packageName,
                    record.metadata.id,
                    0
                )
            }.filter { it.time >= session.startTime && it.time <= session.endTime }
                .sortedBy { it.time }
                .take(MAX_METRIC_SAMPLES_PER_SESSION)
                .toList() else emptyList()

            val respiratory = if (canReadRespiratory) readAll(
                client,
                ReadRecordsRequest(RespiratoryRateRecord::class, timeRangeFilter = overlapping, pageSize = 1000),
                metricReadBudget
            ).filterIsInstance<RespiratoryRateRecord>().asSequence().map { record ->
                HealthTimedValue(
                    record.time,
                    record.rate,
                    "breaths/min",
                    record.metadata.dataOrigin.packageName,
                    record.metadata.id,
                    0
                )
            }.filter { it.time >= session.startTime && it.time <= session.endTime }
                .sortedBy { it.time }
                .take(MAX_METRIC_SAMPLES_PER_SESSION)
                .toList() else emptyList()

            HealthSleepSession(
                id = session.metadata.id,
                start = session.startTime,
                end = session.endTime,
                title = session.title,
                notes = session.notes,
                stages = session.stages.asSequence().take(MAX_STAGES_PER_SESSION).mapNotNull { stage ->
                    if (!stage.endTime.isAfter(stage.startTime)) return@mapNotNull null
                    HealthSleepStageSample(stage.stage.toDomainStage(), stage.startTime, stage.endTime)
                }.sortedBy { it.start }.toList(),
                heartRate = hr,
                oxygenSaturation = spo2,
                respiratoryRate = respiratory,
                dataOrigin = session.metadata.dataOrigin.packageName
            )
        }
        // Publish a coherent permission snapshot. If any permission was revoked while the
        // multi-record read was in flight, discard the partial snapshot and let the caller retry.
        val grantedAfterRead = client.permissionController.getGrantedPermissions()
        if (!permissionSnapshot.all { it in grantedAfterRead }) {
            throw SecurityException("health_connect_permissions_changed_during_read")
        }
        return HealthConnectReadResult(result, Instant.now())
    }

    private suspend fun <T : androidx.health.connect.client.records.Record> readAll(
        client: HealthConnectClient,
        initialRequest: ReadRecordsRequest<T>,
        budget: ReadBudget
    ): List<T> {
        val records = ArrayList<T>()
        val pageGuard = HealthConnectPageGuard()
        var pageToken: String? = null
        do {
            currentCoroutineContext().ensureActive()
            val response = client.readRecords(
                if (pageToken == null) initialRequest else ReadRecordsRequest(
                    initialRequest.recordType,
                    initialRequest.timeRangeFilter,
                    initialRequest.dataOriginFilter,
                    initialRequest.ascendingOrder,
                    initialRequest.pageSize,
                    pageToken
                )
            )
            check(response.records.size <= budget.remainingRecords) {
                "health_connect_record_limit_exceeded"
            }
            records += response.records
            budget.remainingRecords -= response.records.size
            pageToken = response.pageToken
            pageGuard.onPage(pageToken)
        } while (pageToken != null)
        currentCoroutineContext().ensureActive()
        return records
    }

    private fun Int.toDomainStage(): HealthSleepStage = when (this) {
        SleepSessionRecord.STAGE_TYPE_AWAKE -> HealthSleepStage.AWAKE
        SleepSessionRecord.STAGE_TYPE_SLEEPING -> HealthSleepStage.SLEEPING
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> HealthSleepStage.OUT_OF_BED
        SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED -> HealthSleepStage.AWAKE_IN_BED
        SleepSessionRecord.STAGE_TYPE_LIGHT -> HealthSleepStage.LIGHT
        SleepSessionRecord.STAGE_TYPE_DEEP -> HealthSleepStage.DEEP
        SleepSessionRecord.STAGE_TYPE_REM -> HealthSleepStage.REM
        else -> HealthSleepStage.UNKNOWN
    }

    private companion object {
        const val MAX_METRIC_RECORDS_PER_REFRESH = 20_000
        const val MAX_SESSIONS_PER_REFRESH = 100
        const val MAX_METRIC_SAMPLES_PER_SESSION = 1_000
        const val MAX_STAGES_PER_SESSION = 500
    }

    private class ReadBudget(var remainingRecords: Int)
}

internal class HealthConnectPageGuard(private val maxPages: Int = 100) {
    private var pagesRead = 0
    private val issuedTokens = mutableSetOf<String>()

    init {
        require(maxPages > 0)
    }

    fun onPage(nextPageToken: String?) {
        pagesRead++
        check(pagesRead <= maxPages) { "health_connect_page_limit_exceeded" }
        if (nextPageToken != null) {
            check(nextPageToken.isNotBlank()) { "health_connect_empty_page_token" }
            check(issuedTokens.add(nextPageToken)) { "health_connect_repeated_page_token" }
        }
    }
}
