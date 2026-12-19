package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AlarmEntity::class,
        TimerEntity::class,
        TimerHistoryEntity::class,
        StopwatchSessionEntity::class,
        SavedCityEntity::class,
        NotificationEntity::class,
        PreferenceEntity::class,
        WakeSleepSessionEntity::class,
        WakeConfigEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class DaylightDatabase : RoomDatabase() {
    abstract fun alarmDao(): AlarmDao
    abstract fun timerDao(): TimerDao
    abstract fun stopwatchDao(): StopwatchDao
    abstract fun cityDao(): CityDao
    abstract fun notificationDao(): NotificationDao
    abstract fun preferenceDao(): PreferenceDao
    abstract fun wakeDao(): WakeDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE preferences ADD COLUMN showAlarmLabel INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE preferences ADD COLUMN showAlarmRepeatDays INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS wake_sleep_sessions (
                        nightId TEXT NOT NULL PRIMARY KEY,
                        bedEntryEpochMs INTEGER NOT NULL,
                        lastActivityEpochMs INTEGER,
                        sleepOnsetEpochMs INTEGER,
                        wakeEpochMs INTEGER,
                        source TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS wake_configs (
                        id INTEGER NOT NULL PRIMARY KEY,
                        timezone TEXT NOT NULL,
                        bedMinutesOfDay INTEGER NOT NULL,
                        lastActivityOffsetMin INTEGER NOT NULL,
                        windowStartMinutesOfDay INTEGER NOT NULL,
                        windowEndMinutesOfDay INTEGER NOT NULL,
                        minSleepHours REAL NOT NULL,
                        targetSleepHours REAL NOT NULL,
                        minSleepProbability REAL NOT NULL,
                        tauWakeHours REAL NOT NULL,
                        tauSleepHours REAL NOT NULL,
                        latencyMeanMinutes REAL NOT NULL,
                        latencySdMinutes REAL NOT NULL,
                        simulationSamples INTEGER NOT NULL,
                        allowPopulationPriorAlignment INTEGER NOT NULL,
                        phaseOriginAtEpochMs INTEGER,
                        phaseOriginSource TEXT NOT NULL,
                        useModelledRoomLight INTEGER NOT NULL,
                        addressLabel TEXT NOT NULL,
                        latitudeDeg REAL NOT NULL,
                        longitudeDeg REAL NOT NULL,
                        floorIndex INTEGER NOT NULL,
                        roomWidthM REAL NOT NULL,
                        roomDepthM REAL NOT NULL,
                        roomHeightM REAL NOT NULL,
                        windowAzimuthDeg REAL NOT NULL,
                        windowWidthM REAL NOT NULL,
                        windowHeightM REAL NOT NULL,
                        windowSillHeightM REAL NOT NULL,
                        windowTransmittance REAL NOT NULL,
                        bedDistanceFromWindowM REAL NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE preferences ADD COLUMN homeScreenTab TEXT NOT NULL DEFAULT 'ALARMS'")
                db.execSQL("ALTER TABLE preferences ADD COLUMN worldClockDefaultMode TEXT NOT NULL DEFAULT 'COMBINED'")
            }
        }

        @Volatile
        private var INSTANCE: DaylightDatabase? = null

        fun getInstance(context: Context): DaylightDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    DaylightDatabase::class.java,
                    "daylight_clock.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
