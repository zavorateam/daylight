package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.integrations.HealthSleepSession
import com.example.data.integrations.HealthSleepStage
import com.example.data.integrations.HealthSleepStageSample
import com.example.data.integrations.HealthTimedValue
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.data.local.WakeConfigEntity
import com.example.domain.wake.ModelSleepSession
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WakePersistenceRobolectricTest {

    private lateinit var db: DaylightDatabase
    private lateinit var repo: DaylightLocalRepository

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, DaylightDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = DaylightLocalRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun wakeConfig_seedsAndPersistsUpdates() = runBlocking {
        repo.ensureConfigurationInitialized()
        val initial = repo.getWakeConfig()
        assertEquals(java.util.TimeZone.getDefault().id, initial.timezone)
        assertEquals("", initial.addressLabel)
        assertEquals(3000, initial.simulationSamples)
        assertEquals(315.0, initial.windowAzimuthDeg, 1e-6)

        val updated = initial.copy(
            tauWakeHours = 19.5,
            windowAzimuthDeg = 180.0,
            useModelledRoomLight = true
        )
        repo.saveWakeConfig(updated)
        val reloaded = repo.observeWakeConfig().first()
        assertEquals(19.5, reloaded.tauWakeHours, 1e-6)
        assertEquals(180.0, reloaded.windowAzimuthDeg, 1e-6)
        assertTrue(reloaded.useModelledRoomLight)
    }

    @Test
    fun wakeSleepSessions_crudWorks() = runBlocking {
        val s1 = ModelSleepSession(
            bedEntryEpochMs = 1_766_000_000_000L,
            lastActivityEpochMs = 1_766_000_480_000L,
            wakeEpochMs = 1_766_028_800_000L,
            sleepOnsetEpochMs = null,
            source = "activity_inferred",
            nightId = "n1"
        )
        repo.saveWakeSleepSession(s1)
        val afterInsert = repo.observeWakeSleepSessions().first()
        assertEquals(1, afterInsert.size)
        assertEquals("n1", afterInsert.first().nightId)

        repo.deleteWakeSleepSession("n1")
        assertTrue(repo.observeWakeSleepSessions().first().isEmpty())
    }

    @Test
    fun healthConnectImportPersistsProvenanceAndSamplesIdempotently() = runBlocking {
        val start = Instant.parse("2026-12-18T22:00:00Z")
        val session = HealthSleepSession(
            id = "hc-session-42",
            start = start,
            end = start.plusSeconds(8 * 60 * 60),
            title = "Sleep",
            notes = null,
            stages = listOf(
                HealthSleepStageSample(HealthSleepStage.DEEP, start.plusSeconds(600), start.plusSeconds(2400))
            ),
            heartRate = listOf(
                HealthTimedValue(start.plusSeconds(900), 54.0, "bpm", "com.health.source", "hr-record-1", 0),
                HealthTimedValue(start.plusSeconds(1200), 52.0, "bpm", "com.health.source", "hr-record-1", 1)
            ),
            oxygenSaturation = listOf(
                HealthTimedValue(start.plusSeconds(1500), 97.0, "%", "com.ox.source", "spo2-record-1", 0)
            ),
            respiratoryRate = listOf(
                HealthTimedValue(start.plusSeconds(1800), 14.0, "breaths/min", "com.resp.source", "rr-record-1", 0)
            ),
            dataOrigin = "com.sleep.source"
        )

        repo.replaceHealthConnectSessions(listOf(session))
        repo.replaceHealthConnectSessions(listOf(session))

        val sessionKey = "${session.dataOrigin.length}:${session.dataOrigin}:${session.id}"
        val storedSession = db.healthConnectDao().getSession(sessionKey)!!
        val stages = db.healthConnectDao().getStages(sessionKey)
        val samples = db.healthConnectDao().getSamples(sessionKey)
        assertEquals(session.id, storedSession.recordId)
        assertEquals(session.start.toEpochMilli(), storedSession.startEpochMs)
        assertEquals(session.end.toEpochMilli(), storedSession.endEpochMs)
        assertEquals("com.sleep.source", storedSession.dataOrigin)
        assertEquals("health_connect", storedSession.source)
        assertEquals(1, stages.size)
        assertEquals("DEEP", stages.single().stage)
        assertEquals(session.id, stages.single().sessionRecordId)
        assertEquals(session.start.plusSeconds(600).toEpochMilli(), stages.single().startEpochMs)
        assertEquals(session.start.plusSeconds(2400).toEpochMilli(), stages.single().endEpochMs)
        assertEquals("com.sleep.source", stages.single().dataOrigin)
        assertEquals(4, samples.size)
        assertEquals(setOf("heart_rate", "oxygen_saturation", "respiratory_rate"), samples.map { it.metricType }.toSet())
        assertEquals(setOf("hr-record-1", "spo2-record-1", "rr-record-1"), samples.map { it.recordId }.toSet())
        assertTrue(samples.all { it.source == "health_connect" })
        assertTrue(samples.any { it.metricType == "heart_rate" && it.unit == "bpm" && it.dataOrigin == "com.health.source" })
        assertTrue(samples.any { it.metricType == "oxygen_saturation" && it.unit == "%" && it.dataOrigin == "com.ox.source" })
        assertTrue(samples.any { it.metricType == "respiratory_rate" && it.unit == "breaths/min" && it.dataOrigin == "com.resp.source" })

        repo.replaceHealthConnectSessions(emptyList())
        assertTrue(db.healthConnectDao().getSessions().isEmpty())
        assertTrue(db.healthConnectDao().getStages(sessionKey).isEmpty())
        assertTrue(db.healthConnectDao().getSamples(sessionKey).isEmpty())
    }

    @Test
    fun legacyHealthConnectWakeRowsAreExcludedFromOptimizerHistory() = runBlocking {
        repo.saveWakeSleepSession(
            ModelSleepSession(
                bedEntryEpochMs = 1_766_000_000_000L,
                lastActivityEpochMs = null,
                wakeEpochMs = 1_766_028_800_000L,
                sleepOnsetEpochMs = null,
                source = "health_connect",
                nightId = "health_connect:legacy"
            )
        )

        assertTrue(repo.observeWakeSleepSessions().first().isEmpty())
    }

    @Test
    fun migration6To7CreatesHealthConnectTablesAndIndexes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            db.execSQL("CREATE TABLE wake_configs (id INTEGER NOT NULL PRIMARY KEY)")
            db.execSQL("INSERT INTO wake_configs (id) VALUES (1)")
            DaylightDatabase.MIGRATION_6_7.migrate(db)
            val observerConfirmation = db.query(
                "SELECT observerLocationConfirmed FROM wake_configs WHERE id = 1"
            )
            assertTrue(observerConfirmation.moveToFirst())
            assertEquals(0, observerConfirmation.getInt(0))
            observerConfirmation.close()
            val wakeConfigColumns = db.query("PRAGMA table_info(wake_configs)")
            var observerDefault: String? = null
            while (wakeConfigColumns.moveToNext()) {
                if (wakeConfigColumns.getString(1) == "observerLocationConfirmed") {
                    observerDefault = wakeConfigColumns.getString(4)
                }
            }
            wakeConfigColumns.close()
            assertEquals("0", observerDefault)
            val tables = db.query(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'health_connect_%' ORDER BY name"
            )
            val names = buildList {
                while (tables.moveToNext()) add(tables.getString(0))
                tables.close()
            }
            assertEquals(
                listOf("health_connect_metric_samples", "health_connect_sessions", "health_connect_stage_intervals"),
                names
            )
            val indexes = db.query(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_health_connect_%'"
            )
            val indexNames = buildList {
                while (indexes.moveToNext()) add(indexes.getString(0))
                indexes.close()
            }
            assertTrue(indexNames.contains("index_health_connect_stage_intervals_sessionKey"))
            assertTrue(indexNames.contains("index_health_connect_metric_samples_sessionKey"))
            assertTrue(indexNames.contains("index_health_connect_metric_samples_metricType_timeEpochMs"))
        } finally {
            helper.close()
        }
    }

    @Test
    fun migration7To8PreservesExistingPreferenceColumnsAndAddsPolicyVersionWithZeroDefault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(null)
            .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            db.execSQL(
                "CREATE TABLE preferences (id INTEGER NOT NULL PRIMARY KEY, paletteId TEXT NOT NULL, themeMode TEXT NOT NULL)"
            )
            db.execSQL("INSERT INTO preferences (id, paletteId, themeMode) VALUES (1, 'OCEAN', 'DARK')")
            DaylightDatabase.MIGRATION_7_8.migrate(db)
            val marker = db.query(
                "SELECT paletteId, themeMode, legacyDemoPolicyVersion FROM preferences WHERE id = 1"
            )
            assertTrue(marker.moveToFirst())
            assertEquals("OCEAN", marker.getString(0))
            assertEquals("DARK", marker.getString(1))
            assertEquals(0, marker.getInt(2))
            marker.close()

            val columns = db.query("PRAGMA table_info(preferences)")
            var markerDefault: String? = null
            var markerNotNull = false
            while (columns.moveToNext()) {
                if (columns.getString(1) == "legacyDemoPolicyVersion") {
                    markerNotNull = columns.getInt(3) == 1
                    markerDefault = columns.getString(4)
                }
            }
            columns.close()
            assertTrue(markerNotNull)
            assertEquals("0", markerDefault)
        } finally {
            helper.close()
        }
    }
}
