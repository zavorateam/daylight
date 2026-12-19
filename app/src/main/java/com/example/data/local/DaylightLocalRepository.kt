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
        // Alarms, timers, history, saved cities, widgets and notifications are user-owned
        // records. Fresh installs start empty; only exact fingerprints of known legacy demo
        // seeds are removed from older databases. Any edited or unmatched row is retained.
        removeKnownLegacyDemoRecords()
    }

    private suspend fun removeKnownLegacyDemoRecords() = db.withTransaction {
        val weekdayLabels = setOf("Weekdays", "Будни", "Días laborables", "Jours de semaine", "أيام الأسبوع", "सप्ताह के दिन", "工作日")
        val weekendLabels = setOf("Weekend", "Выходные", "Fin de semana", "Week-end", "عطلة نهاية الأسبوع", "सप्ताहांत", "周末")
        val unrushedLabels = setOf("Unrushed", "Без спешки", "Sin prisas", "En douceur", "بلا عجلة", "आराम से", "悠然醒来")
        val teaNames = setOf("Tea", "Чай", "Té", "Thé", "شاي", "चाय", "茶")
        val breakNames = setOf("Break", "Перерыв", "Descanso", "Pause", "استراحة", "ब्रेक", "休息")
        val pomodoroNames = setOf("Pomodoro", "Помодоро", "بومодورو", "पोमोडोरो", "番茄钟")

        data class AlarmSeed(
            val hour: Int, val minute: Int, val repeatDays: String, val enabled: Boolean,
            val volume: Int, val fadeIn: Boolean, val vibration: Boolean,
            val snoozeMinutes: Int, val autoStopMinutes: Int, val smartWake: Boolean, val soundName: String
        )
        val alarmSeeds = listOf(
            Triple(1L, weekdayLabels, AlarmSeed(10, 30, "1,2,3,4,5", true, 72, true, true, 8, 15, false, "Aurora")),
            Triple(2L, weekendLabels, AlarmSeed(7, 20, "6,7", false, 62, true, true, 10, 15, false, "Soft rise")),
            Triple(3L, unrushedLabels, AlarmSeed(8, 30, "", false, 58, false, false, 10, 10, false, "Morning glass")),
            Triple(4L, setOf("Daylight Wake-up"), AlarmSeed(7, 0, "1,3,5", false, 68, true, true, 5, 15, true, "Sunrise"))
        )
        alarmSeeds.forEach { (id, labels, seed) ->
            val row = alarmDao.getById(id) ?: return@forEach
            if (row.label in labels && row.hour24 == seed.hour && row.minute == seed.minute &&
                row.repeatDaysCsv == seed.repeatDays && row.enabled == seed.enabled &&
                row.soundName == seed.soundName && row.volume == seed.volume &&
                row.fadeIn == seed.fadeIn && row.vibration == seed.vibration &&
                row.snoozeMinutes == seed.snoozeMinutes && row.autoStopMinutes == seed.autoStopMinutes &&
                row.smartWake == seed.smartWake
            ) alarmDao.deleteById(id)
        }

        data class TimerSeed(val names: Set<String>, val totalSeconds: Int, val remainingSeconds: Int)
        val timerSeeds = mapOf(
            1L to TimerSeed(teaNames, 300, 184),
            2L to TimerSeed(breakNames, 900, 624)
        )
        timerSeeds.forEach { (id, seed) ->
            val row = timerDao.getById(id) ?: return@forEach
            if (row.name in seed.names && row.totalSeconds == seed.totalSeconds &&
                row.remainingSeconds == seed.remainingSeconds && !row.running &&
                row.deadlineEpochMs == null && row.firedDeadlineEpochMs == null
            ) timerDao.deleteById(id)
        }

        val historySeeds = mapOf(101L to (pomodoroNames to 1500), 102L to (teaNames to 300))
        historySeeds.forEach { (id, seed) ->
            val row = timerDao.getHistoryById(id) ?: return@forEach
            if (row.name in seed.first && row.totalSeconds == seed.second) timerDao.deleteHistoryById(id)
        }

        val legacyNotification = notificationDao.getById(1L)
        if (legacyNotification?.categoryName == "WAKE" && legacyNotification.targetRouteName == "WAKE" &&
            legacyNotification.title.contains("Wake-up", ignoreCase = true) &&
            legacyNotification.message.contains("PSG") && legacyNotification.message.contains("melanopic EDI")
        ) notificationDao.deleteById(1L)

        val exactSeedCities = listOf(
            SavedCityEntity("moscow", 0, true, true),
            SavedCityEntity("london", 1, false, false),
            SavedCityEntity("new-york", 2, false, false),
            SavedCityEntity("tokyo", 3, false, false),
            SavedCityEntity("sydney", 4, false, false)
        )
        if (cityDao.getAll() == exactSeedCities) cityDao.clearAll()
    }

    // ===== Alarms =====
    suspend fun getAllAlarms(): List<AlarmItem> = alarmDao.getAll().map { it.toDomain() }
    suspend fun getAlarm(id: Long): AlarmItem? = alarmDao.getById(id)?.toDomain()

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
        timerDao.upsert(TimerEntity.fromDomain(updated))
        timerDao.insertHistory(
            TimerHistoryEntity(
                id = completedAtEpochMs,
                name = timer.name,
                totalSeconds = timer.totalSeconds,
                completedLabel = label,
                completedAtEpochMs = completedAtEpochMs
            )
        )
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
        preferenceDao.upsert(PreferenceEntity.fromDomain(preferences))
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
