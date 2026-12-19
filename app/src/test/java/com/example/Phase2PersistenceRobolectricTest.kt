package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AppPreferences
import com.example.domain.PrimaryTab
import com.example.domain.ThemePaletteId
import com.example.domain.TimerItem
import com.example.domain.WorldMode
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.NotificationChannels
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase2PersistenceRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: DaylightDatabase
    private lateinit var repo: DaylightLocalRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, DaylightDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = DaylightLocalRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun seedsAndPersistsPreferencesAndAlarms() = runBlocking {
        val now = 1_780_000_000_000L
        repo.ensureSeeded(now)
        val alarms = repo.getAllAlarms()
        assertEquals(4, alarms.size)

        val defaultPrefs = repo.observePreferences().first()
        assertEquals(true, defaultPrefs.showAlarmLabel)
        assertEquals(true, defaultPrefs.showAlarmRepeatDays)
        assertEquals(true, defaultPrefs.showNavLabels)
        assertEquals(PrimaryTab.ALARMS, defaultPrefs.homeScreenTab)
        assertEquals(WorldMode.COMBINED, defaultPrefs.worldClockDefaultMode)

        val updatedPrefs = AppPreferences(
            paletteId = ThemePaletteId.OCEAN,
            screenCornerRadiusDp = 16,
            showAlarmLabel = false,
            showAlarmRepeatDays = false,
            showNavLabels = false,
            homeScreenTab = PrimaryTab.WORLD,
            worldClockDefaultMode = WorldMode.GLOBE
        )
        repo.savePreferences(updatedPrefs)
        val loaded = repo.observePreferences().first()
        assertEquals(ThemePaletteId.OCEAN, loaded.paletteId)
        assertEquals(16, loaded.screenCornerRadiusDp)
        assertEquals(false, loaded.showAlarmLabel)
        assertEquals(false, loaded.showAlarmRepeatDays)
        assertEquals(false, loaded.showNavLabels)
        assertEquals(PrimaryTab.WORLD, loaded.homeScreenTab)
        assertEquals(WorldMode.GLOBE, loaded.worldClockDefaultMode)
    }

    @Test
    fun timerCompletionRecordsFiredDeadlineAndHistory() = runBlocking {
        val deadline = 1_780_000_060_000L
        val timer = TimerItem(
            id = 77L,
            name = "Чай",
            totalSeconds = 60,
            remainingSeconds = 60,
            running = true,
            deadlineEpochMs = deadline,
            firedDeadlineEpochMs = null
        )
        repo.upsertTimer(timer)
        repo.recordTimerCompletion(timer, deadline, "Завершён в 10:00")

        val stored = repo.getTimer(77L)
        assertNotNull(stored)
        assertEquals(false, stored!!.running)
        assertEquals(deadline, stored.firedDeadlineEpochMs)
        val history = repo.observeTimerHistory().first()
        assertEquals(1, history.size)
        assertEquals("Чай", history.first().name)
    }

    @Test
    fun createsNotificationChannelsAndSchedulesWithoutCrash() = runBlocking {
        NotificationChannels.ensureCreated(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        assertNotNull(nm?.getNotificationChannel(NotificationChannels.CHANNEL_ALARMS))
        assertNotNull(nm?.getNotificationChannel(NotificationChannels.CHANNEL_TIMERS))
        assertNotNull(nm?.getNotificationChannel(NotificationChannels.CHANNEL_EVENTS))

        val scheduler = AndroidAlarmScheduler(context)
        repo.ensureSeeded(System.currentTimeMillis())
        val firstAlarm = repo.getAllAlarms().first()
        val trigger = scheduler.scheduleAlarm(firstAlarm)
        assertNotNull(trigger)
        scheduler.cancelAlarm(firstAlarm.id)
    }
}
