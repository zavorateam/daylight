package com.example

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DaylightDatabaseMigrationChainRobolectricTest {

    @Test
    fun executesEveryMigrationAgainstBoundedV1FixtureAndPreservesSelectedRows() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    // Bounded v1 fixture: only the legacy columns needed by the migration SQL
                    // and the persisted rows under test are represented here.
                    db.execSQL(
                        """CREATE TABLE preferences (
                            id INTEGER NOT NULL PRIMARY KEY,
                            paletteId TEXT NOT NULL,
                            themeMode TEXT NOT NULL
                        )""".trimIndent()
                    )
                    db.execSQL(
                        """CREATE TABLE alarms (
                            id INTEGER NOT NULL PRIMARY KEY,
                            hour24 INTEGER NOT NULL,
                            minute INTEGER NOT NULL,
                            label TEXT NOT NULL,
                            repeatDaysCsv TEXT NOT NULL,
                            enabled INTEGER NOT NULL,
                            soundName TEXT NOT NULL,
                            volume INTEGER NOT NULL,
                            fadeIn INTEGER NOT NULL,
                            vibration INTEGER NOT NULL,
                            snoozeMinutes INTEGER NOT NULL,
                            autoStopMinutes INTEGER NOT NULL,
                            smartWake INTEGER NOT NULL,
                            nextTriggerEpochMs INTEGER
                        )""".trimIndent()
                    )
                    db.execSQL(
                        "INSERT INTO preferences (id, paletteId, themeMode) VALUES (1, 'OCEAN', 'DARK')"
                    )
                    db.execSQL(
                        """INSERT INTO alarms VALUES (
                            42, 7, 30, 'Legacy alarm', '1,2,3', 1, 'legacy-tone',
                            80, 1, 1, 10, 15, 0, 1800000000000
                        )""".trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)

        try {
            val db = helper.writableDatabase
            db.execSQL("PRAGMA foreign_keys = ON")
            assertEquals(1, db.query("PRAGMA foreign_keys").use { cursor ->
                assertTrue(cursor.moveToFirst())
                cursor.getInt(0)
            })

            DaylightDatabase.MIGRATION_1_2.migrate(db)
            assertPreferenceValue(db, "showAlarmLabel", 1)
            assertPreferenceValue(db, "showAlarmRepeatDays", 1)

            DaylightDatabase.MIGRATION_2_3.migrate(db)
            assertTableExists(db, "wake_sleep_sessions")
            assertTableExists(db, "wake_configs")
            db.execSQL(
                """INSERT INTO wake_configs (
                    id, timezone, bedMinutesOfDay, lastActivityOffsetMin,
                    windowStartMinutesOfDay, windowEndMinutesOfDay, minSleepHours,
                    targetSleepHours, minSleepProbability, tauWakeHours, tauSleepHours,
                    latencyMeanMinutes, latencySdMinutes, simulationSamples,
                    allowPopulationPriorAlignment, phaseOriginAtEpochMs, phaseOriginSource,
                    useModelledRoomLight, addressLabel, latitudeDeg, longitudeDeg, floorIndex,
                    roomWidthM, roomDepthM, roomHeightM, windowAzimuthDeg, windowWidthM,
                    windowHeightM, windowSillHeightM, windowTransmittance, bedDistanceFromWindowM
                ) VALUES (
                    1, 'Europe/London', 1320, 0, 120, 480, 7.0, 8.0, 0.5,
                    24.0, 16.0, 15.0, 5.0, 100, 0, NULL, 'default', 0,
                    'Fixture', 51.5, -0.1, 0, 4.0, 5.0, 2.7, 90.0, 1.2,
                    1.0, 0.8, 0.7, 2.0
                )""".trimIndent()
            )

            DaylightDatabase.MIGRATION_3_4.migrate(db)
            assertPreferenceText(db, "homeScreenTab", "ALARMS")
            assertPreferenceText(db, "worldClockDefaultMode", "COMBINED")

            DaylightDatabase.MIGRATION_4_5.migrate(db)
            assertWakeConfigValue(db, "observerGroundElevationM", 0.0)
            assertWakeConfigValue(db, "floorToFloorM", 2.65)
            assertWakeConfigValue(db, "windowHeightAboveGroundM", 17.5)
            assertWakeConfigValue(db, "windowOffsetEastM", 0.0)
            assertWakeConfigValue(db, "windowOffsetNorthM", 0.0)
            assertWakeConfigValue(db, "reflectanceWalls", 0.6)
            assertWakeConfigValue(db, "reflectanceFloor", 0.25)
            assertWakeConfigValue(db, "reflectanceCeiling", 0.8)
            assertWakeConfigValue(db, "reflectanceWindowWall", 0.6)
            assertWakeConfigValue(db, "windowOpenAreaFraction", 1.0)
            assertWakeConfigValue(db, "bedLateralOffsetM", 0.0)
            assertWakeConfigValue(db, "bedRotationDeg", 0.0)
            assertWakeConfigValue(db, "headOffsetFromCenterM", 0.65)
            assertWakeConfigValue(db, "headEndSign", 1.0)
            assertWakeConfigValue(db, "eyeHeightAboveFloorM", 0.75)
            assertWakeConfigNull(db, "eyePlaneAzimuthDeg")
            assertWakeConfigValue(db, "eyePlaneElevationDeg", 90.0)
            assertWakeConfigValue(db, "cieSkyType", 16)

            DaylightDatabase.MIGRATION_5_6.migrate(db)
            assertWakeConfigValue(db, "useLastActivityObservation", 0)

            DaylightDatabase.MIGRATION_6_7.migrate(db)
            assertWakeConfigValue(db, "observerLocationConfirmed", 0)
            assertTableExists(db, "health_connect_sessions")
            assertTableExists(db, "health_connect_stage_intervals")
            assertTableExists(db, "health_connect_metric_samples")
            assertForeignKey(db, "health_connect_stage_intervals", "sessionKey", "health_connect_sessions")
            assertForeignKey(db, "health_connect_metric_samples", "sessionKey", "health_connect_sessions")
            assertIndex(
                db,
                "health_connect_stage_intervals",
                "index_health_connect_stage_intervals_sessionKey",
                expectedColumns = listOf("sessionKey")
            )
            assertIndex(
                db,
                "health_connect_metric_samples",
                "index_health_connect_metric_samples_sessionKey",
                expectedColumns = listOf("sessionKey")
            )
            assertIndex(
                db,
                "health_connect_metric_samples",
                "index_health_connect_metric_samples_metricType_timeEpochMs",
                expectedColumns = listOf("metricType", "timeEpochMs")
            )

            db.execSQL(
                """INSERT INTO health_connect_sessions (
                    sessionKey, recordId, startEpochMs, endEpochMs, title, notes, dataOrigin, source
                ) VALUES ('session-1', 'record-1', 100, 200, 'Legacy sleep', NULL, 'fixture', 'health_connect')"""
            )
            db.execSQL(
                """INSERT INTO health_connect_stage_intervals (
                    stageKey, sessionKey, sessionRecordId, stageIndex, stage,
                    startEpochMs, endEpochMs, dataOrigin, source
                ) VALUES ('stage-1', 'session-1', 'record-1', 0, 'SLEEPING', 100, 200, 'fixture', 'health_connect')"""
            )
            db.execSQL(
                """INSERT INTO health_connect_metric_samples (
                    sampleKey, sessionKey, sessionRecordId, metricType, recordId,
                    sampleIndex, timeEpochMs, value, unit, dataOrigin, source
                ) VALUES ('metric-1', 'session-1', 'record-1', 'HEART_RATE', 'metric-record-1', 0, 150, 62.0, 'bpm', 'fixture', 'health_connect')"""
            )
            var orphanRejected = false
            try {
                db.execSQL(
                    """INSERT INTO health_connect_stage_intervals (
                        stageKey, sessionKey, sessionRecordId, stageIndex, stage,
                        startEpochMs, endEpochMs, dataOrigin, source
                    ) VALUES ('orphan', 'missing-session', 'missing-record', 0, 'SLEEPING', 100, 200, 'fixture', 'health_connect')"""
                )
            } catch (_: SQLiteConstraintException) {
                orphanRejected = true
            }
            assertTrue("Health Connect child rows must reject missing parent sessions", orphanRejected)

            DaylightDatabase.MIGRATION_7_8.migrate(db)
            assertPreferenceValue(db, "legacyDemoPolicyVersion", 0)

            DaylightDatabase.MIGRATION_8_9.migrate(db)
            assertAlarmValue(db, "dawnMode", 0)
            DaylightDatabase.MIGRATION_9_10.migrate(db)
            assertAlarmValue(db, "questEnabled", 0)
            assertAlarmText(db, "questDifficulty", "EASY")
            assertEquals(
                listOf("OCEAN", "DARK", 1, 1, "ALARMS", "COMBINED", 0),
                db.query(
                    """SELECT paletteId, themeMode, showAlarmLabel, showAlarmRepeatDays,
                        homeScreenTab, worldClockDefaultMode, legacyDemoPolicyVersion
                       FROM preferences WHERE id = 1""".trimIndent()
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    listOf(
                        cursor.getString(0), cursor.getString(1), cursor.getInt(2), cursor.getInt(3),
                        cursor.getString(4), cursor.getString(5), cursor.getInt(6)
                    )
                }
            )
            assertEquals(
                listOf(42L, "Legacy alarm", 1800000000000L, 0),
                db.query("SELECT id, label, nextTriggerEpochMs, dawnMode FROM alarms WHERE id = 42").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    listOf(cursor.getLong(0), cursor.getString(1), cursor.getLong(2), cursor.getInt(3))
                }
            )
            assertEquals(1, countRows(db, "health_connect_sessions"))
            assertEquals(1, countRows(db, "health_connect_stage_intervals"))
            assertEquals(1, countRows(db, "health_connect_metric_samples"))
            assertEquals(0, db.query("PRAGMA foreign_key_check").use { it.countRows() })
            assertIntegrityCheck(db, "after migration chain")

            db.execSQL("DELETE FROM health_connect_sessions WHERE sessionKey = 'session-1'")
            assertEquals(0, countRows(db, "health_connect_sessions"))
            assertEquals(0, countRows(db, "health_connect_stage_intervals"))
            assertEquals(0, countRows(db, "health_connect_metric_samples"))
            assertEquals(0, db.query("PRAGMA foreign_key_check").use { it.countRows() })
            assertIntegrityCheck(db, "after Health Connect cascade deletion")
        } finally {
            helper.close()
        }
    }

    private fun assertPreferenceValue(db: SupportSQLiteDatabase, column: String, expected: Int) {
        assertEquals(expected, db.query("SELECT $column FROM preferences WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            it.getInt(0)
        })
    }

    private fun assertPreferenceText(db: SupportSQLiteDatabase, column: String, expected: String) {
        assertEquals(expected, db.query("SELECT $column FROM preferences WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            it.getString(0)
        })
    }

    private fun assertWakeConfigValue(db: SupportSQLiteDatabase, column: String, expected: Number) {
        assertEquals(expected.toDouble(), db.query("SELECT $column FROM wake_configs WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            it.getDouble(0)
        }, 0.000001)
    }

    private fun assertWakeConfigNull(db: SupportSQLiteDatabase, column: String) {
        assertTrue(db.query("SELECT $column FROM wake_configs WHERE id = 1").use {
            assertTrue(it.moveToFirst())
            it.isNull(0)
        })
    }

    private fun assertAlarmValue(db: SupportSQLiteDatabase, column: String, expected: Int) {
        assertEquals(expected, db.query("SELECT $column FROM alarms WHERE id = 42").use {
            assertTrue(it.moveToFirst())
            it.getInt(0)
        })
    }

    private fun assertAlarmText(db: SupportSQLiteDatabase, column: String, expected: String) {
        assertEquals(expected, db.query("SELECT $column FROM alarms WHERE id = 42").use {
            assertTrue(it.moveToFirst())
            it.getString(0)
        })
    }

    private fun assertTableExists(db: SupportSQLiteDatabase, table: String) {
        assertEquals(1, db.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
            arrayOf(table)
        ).use {
            assertTrue(it.moveToFirst())
            it.getInt(0)
        })
    }

    private fun assertForeignKey(
        db: SupportSQLiteDatabase,
        table: String,
        fromColumn: String,
        targetTable: String
    ) {
        val found = db.query("PRAGMA foreign_key_list($table)").use { cursor ->
            var match = false
            while (cursor.moveToNext()) {
                if (cursor.getString(2) == targetTable &&
                    cursor.getString(3) == fromColumn &&
                    cursor.getString(4) == "sessionKey"
                ) {
                    assertEquals("$table.$fromColumn must not cascade parent updates", "NO ACTION", cursor.getString(5))
                    assertEquals("$table.$fromColumn must cascade parent deletion", "CASCADE", cursor.getString(6))
                    match = true
                }
            }
            match
        }
        assertTrue("Expected $table.$fromColumn to reference $targetTable", found)
    }

    private fun assertIndex(
        db: SupportSQLiteDatabase,
        table: String,
        indexName: String,
        expectedColumns: List<String>,
        expectedUnique: Boolean = false
    ) {
        val indexUnique = db.query("PRAGMA index_list($table)").use { cursor ->
            var found: Boolean? = null
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == indexName) {
                    found = cursor.getInt(cursor.getColumnIndexOrThrow("unique")) != 0
                }
            }
            found
        }
        assertNotNull("Expected index $indexName on $table", indexUnique)
        assertEquals("Unexpected uniqueness for $indexName", expectedUnique, indexUnique)

        val actualColumns = db.query("PRAGMA index_info($indexName)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
            }
        }
        assertEquals("Unexpected indexed columns for $indexName", expectedColumns, actualColumns)
    }

    private fun countRows(db: SupportSQLiteDatabase, table: String): Int =
        db.query("SELECT COUNT(*) FROM $table").use {
            assertTrue(it.moveToFirst())
            it.getInt(0)
        }

    private fun assertIntegrityCheck(db: SupportSQLiteDatabase, stage: String) {
        // SQLite 3.44.x has an upstream false-positive in PRAGMA integrity_check for
        // REAL NOT NULL DEFAULT columns added by ALTER TABLE (SQLite forum thread:
        // https://sqlite.org/forum/forumpost/ee4f6fa5ab; fix check-in 460353dfff8f2fb0).
        // The exact logical defaults and types are asserted before this helper. A
        // self-assignment materializes SQLite's virtual ALTER TABLE defaults without
        // COALESCE/literal replacement; an actual NULL remains NULL and still fails.
        db.execSQL(
            "UPDATE wake_configs SET " +
                "floorToFloorM = floorToFloorM, " +
                "windowHeightAboveGroundM = windowHeightAboveGroundM, " +
                "reflectanceWalls = reflectanceWalls, " +
                "reflectanceFloor = reflectanceFloor, " +
                "reflectanceCeiling = reflectanceCeiling, " +
                "reflectanceWindowWall = reflectanceWindowWall, " +
                "headOffsetFromCenterM = headOffsetFromCenterM, " +
                "eyeHeightAboveFloorM = eyeHeightAboveFloorM"
        )
        val integrityResults = db.query("PRAGMA integrity_check").use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        val sqliteVersion = db.query("SELECT sqlite_version()").use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }
        val sqliteSourceId = db.query("SELECT sqlite_source_id()").use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }
        val wakeConfigColumns = db.query("PRAGMA table_info(wake_configs)").use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val defaultValue = if (cursor.isNull(4)) "NULL" else cursor.getString(4)
                    add(
                        "name=${cursor.getString(1)}, type=${cursor.getString(2)}, " +
                            "notnull=${cursor.getInt(3)}, default=$defaultValue"
                    )
                }
            }
        }
        val wakeConfigCount = countRows(db, "wake_configs")
        val wakeConfigRows = db.query(
            "SELECT id, floorToFloorM, typeof(floorToFloorM) FROM wake_configs ORDER BY id"
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val floorToFloorM = if (cursor.isNull(1)) "NULL" else cursor.getString(1)
                    add(
                        "id=${cursor.getLong(0)}, floorToFloorM=$floorToFloorM, " +
                            "typeof(floorToFloorM)=${cursor.getString(2)}"
                    )
                }
            }
        }
        val diagnostics = "stage=$stage, sqlite_version=$sqliteVersion, " +
            "sqlite_source_id=$sqliteSourceId, wake_configs_columns=$wakeConfigColumns, " +
            "wake_configs_count=$wakeConfigCount, wake_configs_rows=$wakeConfigRows"

        assertEquals("Expected exactly one wake_configs fixture row; $diagnostics", 1, wakeConfigCount)
        assertEquals("PRAGMA integrity_check failed; $diagnostics", listOf("ok"), integrityResults)
    }

    private fun android.database.Cursor.countRows(): Int {
        var count = 0
        while (moveToNext()) count++
        return count
    }
}
