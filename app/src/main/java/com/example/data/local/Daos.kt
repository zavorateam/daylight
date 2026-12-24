package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface AlarmDao {
    @Query("SELECT * FROM alarms ORDER BY id ASC")
    fun observeAll(): Flow<List<AlarmEntity>>

    @Query("SELECT * FROM alarms ORDER BY id ASC")
    suspend fun getAll(): List<AlarmEntity>

    @Query("SELECT * FROM alarms WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): AlarmEntity?

    @Query("SELECT COUNT(*) FROM alarms")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AlarmEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<AlarmEntity>)

    @Query("DELETE FROM alarms WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface TimerDao {
    @Query("SELECT * FROM timers ORDER BY id ASC")
    fun observeAll(): Flow<List<TimerEntity>>

    @Query("SELECT * FROM timers ORDER BY id ASC")
    suspend fun getAll(): List<TimerEntity>

    @Query("SELECT * FROM timers WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TimerEntity?

    @Query("SELECT COUNT(*) FROM timers")
    suspend fun count(): Int

    @Query("""
        UPDATE timers
        SET running = 0, remainingSeconds = 0, firedDeadlineEpochMs = :deadlineEpochMs
        WHERE id = :timerId
          AND running = 1
          AND deadlineEpochMs = :deadlineEpochMs
          AND (firedDeadlineEpochMs IS NULL OR firedDeadlineEpochMs != :deadlineEpochMs)
    """)
    suspend fun claimCompletion(timerId: Long, deadlineEpochMs: Long): Int

    @Query("SELECT COUNT(*) FROM timer_history")
    suspend fun countHistory(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TimerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<TimerEntity>)

    @Query("DELETE FROM timers WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM timer_history ORDER BY completedAtEpochMs DESC LIMIT 50")
    fun observeHistory(): Flow<List<TimerHistoryEntity>>

    @Query("SELECT * FROM timer_history WHERE id = :id LIMIT 1")
    suspend fun getHistoryById(id: Long): TimerHistoryEntity?

    @Query("SELECT MAX(id) FROM timer_history")
    suspend fun getMaxHistoryId(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entity: TimerHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryAll(entities: List<TimerHistoryEntity>)

    @Query("DELETE FROM timer_history")
    suspend fun clearHistory()

    @Query("DELETE FROM timer_history WHERE id = :id")
    suspend fun deleteHistoryById(id: Long)
}

@Dao
interface StopwatchDao {
    @Query("SELECT * FROM stopwatch_sessions ORDER BY savedAtEpochMs DESC LIMIT 30")
    fun observeSessions(): Flow<List<StopwatchSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(entity: StopwatchSessionEntity)

    @Query("DELETE FROM stopwatch_sessions")
    suspend fun clearSessions()
}

@Dao
interface CityDao {
    @Query("SELECT * FROM saved_cities ORDER BY sortOrder ASC")
    fun observeAll(): Flow<List<SavedCityEntity>>

    @Query("SELECT * FROM saved_cities ORDER BY sortOrder ASC")
    suspend fun getAll(): List<SavedCityEntity>

    @Query("SELECT COUNT(*) FROM saved_cities")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SavedCityEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<SavedCityEntity>)

    @Query("DELETE FROM saved_cities WHERE cityId = :cityId")
    suspend fun deleteById(cityId: String)

    @Query("DELETE FROM saved_cities")
    suspend fun clearAll()

    @Query("UPDATE saved_cities SET isHome = (cityId = :cityId)")
    suspend fun setHomeCity(cityId: String)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAtEpochMs DESC LIMIT 100")
    fun observeAll(): Flow<List<NotificationEntity>>

    @Query("SELECT * FROM notifications WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): NotificationEntity?

    @Query("SELECT COUNT(*) FROM notifications")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: NotificationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<NotificationEntity>)

    @Query("UPDATE notifications SET unread = 0")
    suspend fun markAllRead()

    @Query("UPDATE notifications SET unread = 0 WHERE id = :id")
    suspend fun markRead(id: Long)

    @Query("DELETE FROM notifications")
    suspend fun clearAll()

    @Query("DELETE FROM notifications WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface PreferenceDao {
    @Query("SELECT * FROM preferences WHERE id = 1 LIMIT 1")
    fun observe(): Flow<PreferenceEntity?>

    @Query("SELECT * FROM preferences WHERE id = 1 LIMIT 1")
    suspend fun get(): PreferenceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PreferenceEntity)
}

@Dao
interface WakeDao {
    @Query("SELECT * FROM wake_sleep_sessions ORDER BY bedEntryEpochMs DESC")
    fun observeSessions(): Flow<List<WakeSleepSessionEntity>>

    @Query("SELECT * FROM wake_sleep_sessions ORDER BY bedEntryEpochMs DESC")
    suspend fun getSessions(): List<WakeSleepSessionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(entity: WakeSleepSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessions(entities: List<WakeSleepSessionEntity>)

    @Query("DELETE FROM wake_sleep_sessions WHERE nightId = :nightId")
    suspend fun deleteSession(nightId: String)

    @Query("DELETE FROM wake_sleep_sessions")
    suspend fun clearSessions()

    @Query("SELECT * FROM wake_configs WHERE id = 1 LIMIT 1")
    fun observeConfig(): Flow<WakeConfigEntity?>

    @Query("SELECT * FROM wake_configs WHERE id = 1 LIMIT 1")
    suspend fun getConfig(): WakeConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConfig(entity: WakeConfigEntity)
}

@Dao
interface HealthConnectDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(entity: HealthConnectSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSessions(entities: List<HealthConnectSessionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStages(entities: List<HealthConnectStageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSamples(entities: List<HealthConnectMetricSampleEntity>)

    @Query("DELETE FROM health_connect_stage_intervals WHERE sessionKey = :sessionKey")
    suspend fun deleteStages(sessionKey: String)

    @Query("DELETE FROM health_connect_metric_samples WHERE sessionKey = :sessionKey")
    suspend fun deleteSamples(sessionKey: String)

    @Transaction
    suspend fun replaceSessionData(
        session: HealthConnectSessionEntity,
        stages: List<HealthConnectStageEntity>,
        samples: List<HealthConnectMetricSampleEntity>
    ) {
        deleteStages(session.sessionKey)
        deleteSamples(session.sessionKey)
        upsertSession(session)
        if (stages.isNotEmpty()) insertStages(stages)
        if (samples.isNotEmpty()) insertSamples(samples)
    }

    @Query("DELETE FROM health_connect_stage_intervals")
    suspend fun deleteAllStages()

    @Query("DELETE FROM health_connect_metric_samples")
    suspend fun deleteAllSamples()

    @Query("DELETE FROM health_connect_sessions")
    suspend fun deleteAllSessions()

    /** Replace the rolling provider snapshot atomically, including records deleted upstream. */
    @Transaction
    suspend fun replaceAllSessionData(
        sessions: List<HealthConnectSessionEntity>,
        stages: List<HealthConnectStageEntity>,
        samples: List<HealthConnectMetricSampleEntity>
    ) {
        deleteAllStages()
        deleteAllSamples()
        deleteAllSessions()
        if (sessions.isNotEmpty()) upsertSessions(sessions)
        if (stages.isNotEmpty()) insertStages(stages)
        if (samples.isNotEmpty()) insertSamples(samples)
    }

    @Query("SELECT * FROM health_connect_sessions WHERE sessionKey = :sessionKey LIMIT 1")
    suspend fun getSession(sessionKey: String): HealthConnectSessionEntity?

    @Query("SELECT * FROM health_connect_sessions ORDER BY startEpochMs DESC")
    suspend fun getSessions(): List<HealthConnectSessionEntity>

    @Query("SELECT * FROM health_connect_stage_intervals WHERE sessionKey = :sessionKey ORDER BY startEpochMs ASC")
    suspend fun getStages(sessionKey: String): List<HealthConnectStageEntity>

    @Query("SELECT * FROM health_connect_metric_samples WHERE sessionKey = :sessionKey ORDER BY timeEpochMs ASC")
    suspend fun getSamples(sessionKey: String): List<HealthConnectMetricSampleEntity>
}

