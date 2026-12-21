package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.data.local.AlarmEntity
import com.example.data.local.NotificationEntity
import com.example.data.local.SavedCityEntity
import com.example.data.local.TimerEntity
import com.example.data.local.TimerHistoryEntity
import com.example.domain.AlarmItem
import com.example.domain.AppPreferences
import com.example.domain.PrimaryTab
import com.example.domain.ThemePaletteId
import com.example.domain.TimerItem
import com.example.domain.WorldMode
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.NotificationChannels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.awaitAll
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
    fun initializesConfigurationWithoutSeedingUserOwnedRecords() = runBlocking {
        repo.ensureConfigurationInitialized()
        assertEquals(0, repo.getAllAlarms().size)
        assertEquals(0, repo.getAllTimers().size)
        assertEquals(0, repo.observeTimerHistory().first().size)
        assertEquals(0, repo.observeSavedCities().first().size)
        assertEquals(0, repo.observeNotifications().first().size)

        val defaultPrefs = repo.observePreferences().first()
        assertEquals(true, defaultPrefs.showAlarmLabel)
        assertEquals(true, defaultPrefs.showAlarmRepeatDays)
        assertEquals(true, defaultPrefs.showNavLabels)
        assertEquals(PrimaryTab.ALARMS, defaultPrefs.homeScreenTab)
        assertEquals(WorldMode.LIST, defaultPrefs.worldClockDefaultMode)
        assertEquals(true, defaultPrefs.showWakeUpAlarmCard)

        val updatedPrefs = AppPreferences(
            paletteId = ThemePaletteId.OCEAN,
            screenCornerRadiusDp = 16,
            showAlarmLabel = false,
            showAlarmRepeatDays = false,
            showNavLabels = false,
            homeScreenTab = PrimaryTab.WORLD,
            worldClockDefaultMode = WorldMode.GLOBE,
            showWakeUpAlarmCard = false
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
        assertEquals(false, loaded.showWakeUpAlarmCard)
    }

    @Test
    fun configurationInitializationPreservesUserSelectedSoundPreferences() = runBlocking {
        val preferences = AppPreferences(
            defaultAlarmSound = "content://user/alarm-tone",
            timerSoundName = "content://user/timer-tone"
        )
        repo.savePreferences(preferences)

        repo.ensureConfigurationInitialized()
        repo.savePreferences(preferences)
        assertEquals(1, db.preferenceDao().get()?.legacyDemoPolicyVersion)
        repo.ensureConfigurationInitialized()

        val loaded = repo.observePreferences().first()
        assertEquals("content://user/alarm-tone", loaded.defaultAlarmSound)
        assertEquals("content://user/timer-tone", loaded.timerSoundName)
    }

    @Test
    fun preservesRowsMatchingExactLegacySeedFingerprintsForManualReview() = runBlocking {
        db.alarmDao().upsert(
            AlarmEntity.fromDomain(
                AlarmItem(
                    id = 1L, hour24 = 7, minute = 30, label = "Будни", repeatDays = setOf(1, 2, 3, 4, 5),
                    enabled = true, soundName = "Aurora", volume = 68, fadeIn = true,
                    vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false
                )
            )
        )
        db.alarmDao().upsert(
            AlarmEntity.fromDomain(
                AlarmItem(
                    id = 2L, hour24 = 7, minute = 20, label = "Weekend", repeatDays = setOf(6, 7),
                    enabled = false, soundName = "Soft rise", volume = 62, fadeIn = true,
                    vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false
                )
            )
        )
        db.timerDao().upsert(TimerEntity.fromDomain(TimerItem(1L, "Tea", 300, 184, false)))
        db.timerDao().upsert(TimerEntity.fromDomain(TimerItem(2L, "Break", 900, 624, false)))
        db.timerDao().insertHistoryAll(
            listOf(
                TimerHistoryEntity(101L, "Pomodoro", 1500, "Yesterday · 16:40", 1_700_000_000_000L),
                TimerHistoryEntity(102L, "Tea", 300, "Yesterday · 09:12", 1_700_000_100_000L)
            )
        )
        db.notificationDao().upsert(
            NotificationEntity(
                id = 1L,
                title = "Wake-up: provisional",
                message = "No PSG calibration or melanopic EDI (< 80%)",
                timeLabel = "Today · 07:42",
                unread = true,
                categoryName = "WAKE",
                targetRouteName = "WAKE",
                createdAtEpochMs = 1_700_000_200_000L
            )
        )
        db.cityDao().upsertAll(
            listOf(
                SavedCityEntity("moscow", 0, true, true),
                SavedCityEntity("london", 1, false, false),
                SavedCityEntity("new-york", 2, false, false),
                SavedCityEntity("tokyo", 3, false, false),
                SavedCityEntity("sydney", 4, false, false)
            )
        )

        repo.ensureConfigurationInitialized()

        assertNotNull(db.alarmDao().getById(1L))
        assertNotNull(db.alarmDao().getById(2L))
        assertEquals(2, db.timerDao().getAll().size)
        assertNotNull(db.timerDao().getHistoryById(101L))
        assertNotNull(db.timerDao().getHistoryById(102L))
        assertNotNull(db.notificationDao().getById(1L))
        assertEquals(5, db.cityDao().getAll().size)
        assertEquals(1, db.preferenceDao().get()?.legacyDemoPolicyVersion)
    }

    @Test
    fun concurrentConfigurationInitializationSerializesPolicyVersionAndDefaults() = runBlocking {
        (1..16).map {
            async(Dispatchers.IO) { repo.ensureConfigurationInitialized() }
        }.awaitAll()

        assertNotNull(db.preferenceDao().get())
        assertNotNull(db.wakeDao().getConfig())
        assertEquals(1, db.preferenceDao().get()?.legacyDemoPolicyVersion)
    }

    @Test
    fun configurationInitializationPreservesPolicyVersionAcrossReopenAndRepeatedStartup() = runBlocking {
        val databaseName = "dl073-reopen-test.db"
        context.deleteDatabase(databaseName)
        val firstDb = Room.databaseBuilder(context, DaylightDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        try {
            val firstRepo = DaylightLocalRepository(firstDb)
            firstRepo.ensureConfigurationInitialized()
            firstRepo.savePreferences(AppPreferences(paletteId = ThemePaletteId.OCEAN))
            firstDb.alarmDao().upsert(
                AlarmEntity.fromDomain(
                    AlarmItem(
                        id = 2L, hour24 = 7, minute = 20, label = "Weekend", repeatDays = setOf(6, 7),
                        enabled = false, soundName = "Soft rise", volume = 62, fadeIn = true,
                        vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false
                    )
                )
            )
        } finally {
            firstDb.close()
        }

        val reopenedDb = Room.databaseBuilder(context, DaylightDatabase::class.java, databaseName)
            .allowMainThreadQueries()
            .build()
        try {
            val reopenedRepo = DaylightLocalRepository(reopenedDb)
            reopenedRepo.ensureConfigurationInitialized()
            reopenedRepo.ensureConfigurationInitialized()

            assertEquals(1, reopenedDb.preferenceDao().get()?.legacyDemoPolicyVersion)
            assertEquals(ThemePaletteId.OCEAN.name, reopenedDb.preferenceDao().get()?.paletteId)
            assertNotNull(reopenedDb.alarmDao().getById(2L))
        } finally {
            reopenedDb.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun legacyDemoPolicyVersionAdvancesOnceAndNeverDeletesUserRows() = runBlocking {
        repo.ensureConfigurationInitialized()
        val initialPolicyVersion = db.preferenceDao().get()?.legacyDemoPolicyVersion
        assertEquals(1, initialPolicyVersion)

        db.alarmDao().upsert(
            AlarmEntity.fromDomain(
                AlarmItem(
                    id = 2L, hour24 = 7, minute = 20, label = "Weekend", repeatDays = setOf(6, 7),
                    enabled = false, soundName = "Soft rise", volume = 62, fadeIn = true,
                    vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false
                )
            )
        )
        repo.ensureConfigurationInitialized()

        assertNotNull(db.alarmDao().getById(2L))
        assertEquals(1, db.preferenceDao().get()?.legacyDemoPolicyVersion)
    }

    @Test
    fun preservesLegacyRowsThatDifferFromSeedFingerprints() = runBlocking {
        db.alarmDao().upsert(
            AlarmEntity.fromDomain(
                AlarmItem(
                    id = 2L, hour24 = 7, minute = 20, label = "My weekend alarm", repeatDays = setOf(6, 7),
                    enabled = false, soundName = "Soft rise", volume = 62, fadeIn = true,
                    vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false
                )
            )
        )
        db.timerDao().upsert(TimerEntity.fromDomain(TimerItem(1L, "Tea", 300, 300, false)))
        db.timerDao().insertHistory(TimerHistoryEntity(101L, "My Pomodoro", 1500, "Yesterday", 1_700_000_000_000L))
        db.notificationDao().upsert(
            NotificationEntity(1L, "Wake-up", "User-authored notification", "Today", true, "WAKE", "WAKE", 1_700_000_000_000L)
        )
        db.cityDao().upsert(SavedCityEntity("london", 0, true, false))

        repo.ensureConfigurationInitialized()

        assertNotNull(db.alarmDao().getById(2L))
        assertNotNull(db.timerDao().getById(1L))
        assertNotNull(db.timerDao().getHistoryById(101L))
        assertNotNull(db.notificationDao().getById(1L))
        assertEquals(listOf(SavedCityEntity("london", 0, true, false)), db.cityDao().getAll())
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
        repo.ensureConfigurationInitialized()
        val testAlarm = AlarmItem(
            id = 901L,
            hour24 = 8,
            minute = 0,
            label = "Test alarm",
            repeatDays = emptySet(),
            enabled = true,
            soundName = "system_default",
            volume = 50,
            fadeIn = false,
            vibration = false,
            snoozeMinutes = 5,
            autoStopMinutes = 10,
            smartWake = false
        )
        repo.upsertAlarm(testAlarm, null)
        val firstAlarm = repo.getAllAlarms().first()
        val trigger = scheduler.scheduleAlarm(firstAlarm)
        assertNotNull(trigger)
        scheduler.cancelAlarm(firstAlarm.id)
    }
}
