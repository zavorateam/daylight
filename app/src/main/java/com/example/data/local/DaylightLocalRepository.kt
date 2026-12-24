package com.example.data.local

import androidx.room.withTransaction
import com.example.data.integrations.HealthSleepSession
import com.example.domain.AlarmItem
import com.example.domain.AppPreferences
import com.example.domain.AppRoute
import com.example.domain.ClockStyle
import com.example.domain.NotificationCategory
import com.example.domain.NotificationItem
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.domain.StopwatchSessionRecord
import com.example.domain.TimerHistoryItem
import com.example.domain.TimerItem
import com.example.domain.wake.DaylightLocationConfig
import com.example.domain.wake.ModelSleepSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Local persistence repository backed by Room (Phase 02).
 * Shared by ViewModel and Android BroadcastReceivers.
 */
class DaylightLocalRepository(
    private val db: DaylightDatabase
) {
    private val alarmDao = db.alarmDao()
    private val timerDao = db.timerDao()
    private val stopwatchDao = db.stopwatchDao()
    private val cityDao = db.cityDao()
    private val notificationDao = db.notificationDao()
    private val preferenceDao = db.preferenceDao()
    private val wakeDao = db.wakeDao()
    private val healthConnectDao = db.healthConnectDao()

    fun observeAlarms(): Flow<List<AlarmItem>> =
        alarmDao.observeAll().map { list -> list.map { it.toDomain() } }

    fun observeTimers(): Flow<List<TimerItem>> =
        timerDao.observeAll().map { list -> list.map { it.toDomain() } }

    fun observeTimerHistory(): Flow<List<TimerHistoryItem>> =
        timerDao.observeHistory().map { list -> list.map { it.toDomain() } }

    fun observeStopwatchSessions(): Flow<List<StopwatchSessionRecord>> =
        stopwatchDao.observeSessions().map { list -> list.map { it.toDomain() } }

    fun observeSavedCities(): Flow<List<SavedCityEntity>> = cityDao.observeAll()

    fun observeNotifications(): Flow<List<NotificationItem>> =
        notificationDao.observeAll().map { list -> list.map { it.toDomain() } }

    fun observePreferences(): Flow<AppPreferences> =
        preferenceDao.observe().map { it?.toDomain() ?: AppPreferences() }

    fun observeWakeConfig(): Flow<WakeConfigEntity> =
        wakeDao.observeConfig().map { it ?: WakeConfigEntity.createDefault() }

    fun observeWakeSleepSessions(): Flow<List<ModelSleepSession>> =
        wakeDao.observeSessions().map { list ->
            list.asSequence()
                .filterNot { it.source == "health_connect" }
                .map { it.toDomain() }
                .toList()
        }

    suspend fun ensureConfigurationInitialized() {
        db.withTransaction {
            val existingPreferences = preferenceDao.get()
            if (existingPreferences == null) {
                preferenceDao.upsert(PreferenceEntity.fromDomain(AppPreferences()))
            } else {
                val legacySoundNames = setOf("Aurora", "Soft rise", "Morning glass", "Sunrise", "Nocturne Bell")
                val normalized = existingPreferences.copy(
                    defaultAlarmSound = existingPreferences.defaultAlarmSound.takeUnless { it in legacySoundNames }
                        ?: SYSTEM_DEFAULT_ALARM_SOUND,
                    timerSoundName = existingPreferences.timerSoundName.takeUnless { it in legacySoundNames }
                        ?: SYSTEM_DEFAULT_ALARM_SOUND
                )
                if (normalized != existingPreferences) preferenceDao.upsert(normalized)
            }

            val existingWakeConfig = wakeDao.getConfig()
            if (existingWakeConfig == null) {
                wakeDao.upsertConfig(WakeConfigEntity.createDefault())
            } else if (!existingWakeConfig.observerLocationConfirmed &&
                existingWakeConfig.addressLabel == DaylightLocationConfig.DEFAULT_ADDRESS
            ) {
                wakeDao.upsertConfig(existingWakeConfig.copy(addressLabel = ""))
            }

            // Row values and fingerprints cannot establish ownership. Preserve legacy candidates
            // for explicit user review, then persist the review-policy version atomically with
            // initialization so concurrent startups cannot race this marker.
            val currentPreferences = checkNotNull(preferenceDao.get())
            if (currentPreferences.legacyDemoPolicyVersion < 1) {
                preferenceDao.upsert(currentPreferences.copy(legacyDemoPolicyVersion = 1))
            }
        }
    }

    // ===== Alarms =====
    suspend fun getAllAlarms(): List<AlarmItem> = alarmDao.getAll().map { it.toDomain() }
    suspend fun getAlarm(id: Long): AlarmItem? = alarmDao.getById(id)?.toDomain()
    suspend fun getAlarmEntity(id: Long): AlarmEntity? = alarmDao.getById(id)

    suspend fun upsertAlarm(item: AlarmItem, nextTriggerEpochMs: Long?) {
        alarmDao.upsert(AlarmEntity.fromDomain(item, nextTriggerEpochMs))
    }

    suspend fun deleteAlarm(id: Long) {
        alarmDao.deleteById(id)
    }

    // ===== Timers =====
    suspend fun getAllTimers(): List<TimerItem> = timerDao.getAll().map { it.toDomain() }
    suspend fun getTimer(id: Long): TimerItem? = timerDao.getById(id)?.toDomain()

    suspend fun upsertTimer(item: TimerItem) {
        timerDao.upsert(TimerEntity.fromDomain(item))
    }

    suspend fun deleteTimer(id: Long) {
        timerDao.deleteById(id)
    }

    suspend fun recordTimerCompletion(
        timer: TimerItem,
        completedAtEpochMs: Long,
        label: String
    ) {
        val updated = timer.copy(
            running = false,
            remainingSeconds = 0,
            endElapsedMs = null,
            firedDeadlineEpochMs = timer.deadlineEpochMs
        )
        val deadline = timer.deadlineEpochMs ?: return
        db.withTransaction {
            // This conditional UPDATE is the durable compare-and-set claim. Concurrent
            // TimerReceiver/SystemTimeReceiver deliveries for the same deadline can
            // produce at most one history row, and a stale deadline cannot complete a
            // timer that has since been restarted with a different deadline.
            val claimed = timerDao.claimCompletion(timer.id, deadline)
            if (claimed == 0) return@withTransaction

            // Keep the claim and history insertion atomic. Allocate a monotonically
            // increasing key inside the same write transaction so simultaneous
            // completions in one millisecond cannot REPLACE each other.
            val latestHistoryId = timerDao.getMaxHistoryId()
            val nextHistoryId = latestHistoryId?.let {
                check(it < Long.MAX_VALUE) { "Timer history ID space exhausted" }
                it + 1L
            } ?: Long.MIN_VALUE
            val historyId = maxOf(completedAtEpochMs, nextHistoryId)
            timerDao.insertHistory(
                TimerHistoryEntity(
                    id = historyId,
                    name = timer.name,
                    totalSeconds = timer.totalSeconds,
                    completedLabel = label,
                    completedAtEpochMs = completedAtEpochMs
                )
            )
        }
    }

    suspend fun clearTimerHistory() {
        timerDao.clearHistory()
    }

    // ===== Stopwatch =====
    suspend fun saveStopwatchSession(totalMs: Long, lapCount: Int, savedAtEpochMs: Long, label: String) {
        stopwatchDao.insertSession(
            StopwatchSessionEntity(
                id = savedAtEpochMs,
                totalMs = totalMs,
                lapCount = lapCount,
                savedAtEpochMs = savedAtEpochMs,
                label = label
            )
        )
    }

    // ===== Cities =====
    suspend fun upsertCity(entity: SavedCityEntity) = cityDao.upsert(entity)
    suspend fun deleteCity(cityId: String) = cityDao.deleteById(cityId)
    suspend fun setHomeCity(cityId: String) = cityDao.setHomeCity(cityId)

    suspend fun updateCityOverride(existing: SavedCityEntity, style: ClockStyle?) {
        cityDao.upsert(existing.copy(styleOverride = style?.name))
    }

    // ===== Notifications =====
    suspend fun logNotification(
        id: Long,
        title: String,
        message: String,
        timeLabel: String,
        category: NotificationCategory,
        targetRoute: AppRoute,
        unread: Boolean = true,
        createdAtEpochMs: Long = id
    ) {
        notificationDao.upsert(
            NotificationEntity(
                id = id,
                title = title,
                message = message,
                timeLabel = timeLabel,
                unread = unread,
                categoryName = category.name,
                targetRouteName = targetRoute.name,
                createdAtEpochMs = createdAtEpochMs
            )
        )
    }

    suspend fun markAllNotificationsRead() = notificationDao.markAllRead()
    suspend fun markNotificationRead(id: Long) = notificationDao.markRead(id)
    suspend fun clearNotifications() = notificationDao.clearAll()

    // ===== Preferences =====
    suspend fun savePreferences(preferences: AppPreferences) {
        db.withTransaction {
            val policyVersion = preferenceDao.get()?.legacyDemoPolicyVersion ?: 0
            preferenceDao.upsert(
                PreferenceEntity.fromDomain(preferences).copy(legacyDemoPolicyVersion = policyVersion)
            )
        }
    }

    // ===== Daylight Wake-up 0.3.1 =====
    suspend fun saveWakeConfig(config: WakeConfigEntity) {
        wakeDao.upsertConfig(config)
    }

    suspend fun getWakeConfig(): WakeConfigEntity =
        wakeDao.getConfig() ?: WakeConfigEntity.createDefault()

    suspend fun saveWakeSleepSession(session: ModelSleepSession) {
        wakeDao.upsertSession(WakeSleepSessionEntity.fromDomain(session))
    }

    suspend fun saveWakeSleepSessions(sessions: List<ModelSleepSession>) {
        wakeDao.upsertSessions(sessions.map { WakeSleepSessionEntity.fromDomain(it) })
    }

    suspend fun deleteWakeSleepSession(nightId: String) {
        wakeDao.deleteSession(nightId)
    }

    suspend fun clearWakeSleepSessions() {
        wakeDao.clearSessions()
    }

    /** Replace the last-read Health Connect provider window, including upstream deletions. */
    suspend fun replaceHealthConnectSessions(sessions: List<HealthSleepSession>) {
        val sessionEntities = sessions.map(HealthConnectSessionEntity::from)
        val stages = sessions.flatMap { session ->
            session.stages.mapIndexed { index, stage ->
                HealthConnectStageEntity.from(session, stage, index)
            }
        }
        val samples = sessions.flatMap { session ->
            buildList {
                session.heartRate.forEach { sample ->
                    add(HealthConnectMetricSampleEntity.from(session, "heart_rate", sample))
                }
                session.oxygenSaturation.forEach { sample ->
                    add(HealthConnectMetricSampleEntity.from(session, "oxygen_saturation", sample))
                }
                session.respiratoryRate.forEach { sample ->
                    add(HealthConnectMetricSampleEntity.from(session, "respiratory_rate", sample))
                }
            }
        }
        healthConnectDao.replaceAllSessionData(sessionEntities, stages, samples)
    }
}
