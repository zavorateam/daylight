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
        WakeConfigEntity::class,
        HealthConnectSessionEntity::class,
        HealthConnectStageEntity::class,
        HealthConnectMetricSampleEntity::class
    ],
    version = 10,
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
    abstract fun healthConnectDao(): HealthConnectDao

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

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN observerGroundElevationM REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN floorToFloorM REAL NOT NULL DEFAULT 2.65")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN windowHeightAboveGroundM REAL NOT NULL DEFAULT 17.5")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN windowOffsetEastM REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN windowOffsetNorthM REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN reflectanceWalls REAL NOT NULL DEFAULT 0.6")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN reflectanceFloor REAL NOT NULL DEFAULT 0.25")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN reflectanceCeiling REAL NOT NULL DEFAULT 0.8")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN reflectanceWindowWall REAL NOT NULL DEFAULT 0.6")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN windowOpenAreaFraction REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN bedLateralOffsetM REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN bedRotationDeg REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN headOffsetFromCenterM REAL NOT NULL DEFAULT 0.65")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN headEndSign REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN eyeHeightAboveFloorM REAL NOT NULL DEFAULT 0.75")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN eyePlaneAzimuthDeg REAL")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN eyePlaneElevationDeg REAL NOT NULL DEFAULT 90.0")
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN cieSkyType INTEGER NOT NULL DEFAULT 16")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // The previous default last-activity offset was not evidence of movement.
                // Preserve it as an editable value but keep its use disabled until confirmed.
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN useLastActivityObservation INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Existing observer coordinates may be the canonical default, not user-confirmed.
                db.execSQL("ALTER TABLE wake_configs ADD COLUMN observerLocationConfirmed INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS health_connect_sessions (
                        sessionKey TEXT NOT NULL PRIMARY KEY,
                        recordId TEXT NOT NULL,
                        startEpochMs INTEGER NOT NULL,
                        endEpochMs INTEGER NOT NULL,
                        title TEXT,
                        notes TEXT,
                        dataOrigin TEXT NOT NULL,
                        source TEXT NOT NULL
                    )""".trimIndent()
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS health_connect_stage_intervals (
                        stageKey TEXT NOT NULL PRIMARY KEY,
                        sessionKey TEXT NOT NULL,
                        sessionRecordId TEXT NOT NULL,
                        stageIndex INTEGER NOT NULL,
                        stage TEXT NOT NULL,
                        startEpochMs INTEGER NOT NULL,
                        endEpochMs INTEGER NOT NULL,
                        dataOrigin TEXT NOT NULL,
                        source TEXT NOT NULL,
                        FOREIGN KEY(sessionKey) REFERENCES health_connect_sessions(sessionKey)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_health_connect_stage_intervals_sessionKey " +
                        "ON health_connect_stage_intervals(sessionKey)"
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS health_connect_metric_samples (
                        sampleKey TEXT NOT NULL PRIMARY KEY,
                        sessionKey TEXT NOT NULL,
                        sessionRecordId TEXT NOT NULL,
                        metricType TEXT NOT NULL,
                        recordId TEXT NOT NULL,
                        sampleIndex INTEGER NOT NULL,
                        timeEpochMs INTEGER NOT NULL,
                        value REAL NOT NULL,
                        unit TEXT NOT NULL,
                        dataOrigin TEXT NOT NULL,
                        source TEXT NOT NULL,
                        FOREIGN KEY(sessionKey) REFERENCES health_connect_sessions(sessionKey)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )""".trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_health_connect_metric_samples_sessionKey " +
                        "ON health_connect_metric_samples(sessionKey)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_health_connect_metric_samples_metricType_timeEpochMs " +
                        "ON health_connect_metric_samples(metricType, timeEpochMs)"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE preferences ADD COLUMN legacyDemoPolicyVersion INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN dawnMode INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alarms ADD COLUMN questEnabled INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE alarms ADD COLUMN questDifficulty TEXT NOT NULL DEFAULT 'EASY'")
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
                    .addMigrations(
                        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                        MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                        MIGRATION_9_10
                    )
                    // Fail closed on an unsupported downgrade rather than deleting user data.
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
