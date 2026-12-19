package com.example.data.local

import com.example.data.SyntheticRepositories
import com.example.domain.AlarmItem
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.AppPreferences
import com.example.domain.AppRoute
import com.example.domain.ClockStyle
import com.example.domain.NotificationCategory
import com.example.domain.NotificationItem
import com.example.domain.StopwatchSessionRecord
import com.example.domain.TimerHistoryItem
import com.example.domain.TimerItem
import com.example.domain.wake.ModelSleepSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.TimeZone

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
        wakeDao.observeSessions().map { list -> list.map { it.toDomain() } }

    suspend fun ensureSeeded(
        nowEpochMs: Long,
        seedData: SyntheticRepositories.LocalizedSeedData? = null
    ) {
        if (preferenceDao.get() == null) {
            preferenceDao.upsert(PreferenceEntity.fromDomain(AppPreferences()))
        }
        if (wakeDao.getConfig() == null) {
            wakeDao.upsertConfig(WakeConfigEntity.createDefault())
        }
        if (alarmDao.count() == 0) {
            val tz = TimeZone.getDefault()
            val alarmsToSeed = seedData?.alarms ?: SyntheticRepositories.defaultAlarms
            alarmDao.upsertAll(
                alarmsToSeed.map { alarm ->
                    val next = AlarmScheduleCalculator.computeNextTrigger(alarm, nowEpochMs, tz)?.triggerEpochMs
                    AlarmEntity.fromDomain(alarm, next)
                }
            )
        }
        if (timerDao.count() == 0) {
            val timersToSeed = seedData?.timers ?: SyntheticRepositories.defaultTimers
            val historyToSeed = seedData?.timerHistory ?: SyntheticRepositories.defaultTimerHistory
            timerDao.upsertAll(
                timersToSeed.map { TimerEntity.fromDomain(it) }
            )
            timerDao.insertHistoryAll(
                historyToSeed.mapIndexed { idx, h ->
                    TimerHistoryEntity(
                        id = h.id,
                        name = h.name,
                        totalSeconds = h.totalSeconds,
                        completedLabel = h.completedLabel,
                        completedAtEpochMs = nowEpochMs - (idx + 1) * 3_600_000L
                    )
                }
            )
        }
        if (cityDao.count() == 0) {
            val catalogById = SyntheticRepositories.cityCatalog.associateBy { it.id }
            cityDao.upsertAll(
                SyntheticRepositories.defaultSavedCityIds.mapIndexed { index, cityId ->
                    SavedCityEntity(
                        cityId = cityId,
                        sortOrder = index,
                        isHome = cityId == "moscow",
                        isFavorite = catalogById[cityId]?.isFavorite ?: false,
                        styleOverride = null
                    )
                }
            )
        }
        if (notificationDao.count() == 0) {
            val notifToSeed = seedData?.notifications ?: SyntheticRepositories.defaultNotifications
            notificationDao.upsertAll(
                notifToSeed.mapIndexed { idx, item ->
                    NotificationEntity.fromDomain(item, nowEpochMs - idx * 60_000L)
                }
            )
        }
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
}
