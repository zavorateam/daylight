package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: TimerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<TimerEntity>)

    @Query("DELETE FROM timers WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT * FROM timer_history ORDER BY completedAtEpochMs DESC LIMIT 50")
    fun observeHistory(): Flow<List<TimerHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entity: TimerHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryAll(entities: List<TimerHistoryEntity>)

    @Query("DELETE FROM timer_history")
    suspend fun clearHistory()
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

    @Query("SELECT COUNT(*) FROM saved_cities")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SavedCityEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<SavedCityEntity>)

    @Query("DELETE FROM saved_cities WHERE cityId = :cityId")
    suspend fun deleteById(cityId: String)

    @Query("UPDATE saved_cities SET isHome = (cityId = :cityId)")
    suspend fun setHomeCity(cityId: String)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAtEpochMs DESC LIMIT 100")
    fun observeAll(): Flow<List<NotificationEntity>>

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

