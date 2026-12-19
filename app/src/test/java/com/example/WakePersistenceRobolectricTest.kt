package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
        repo.ensureSeeded(1_766_000_000_000L)
        val initial = repo.getWakeConfig()
        assertEquals("Europe/Moscow", initial.timezone)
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
}
