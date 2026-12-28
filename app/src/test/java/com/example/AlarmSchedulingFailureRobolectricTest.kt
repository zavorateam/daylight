package com.example

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.ViewModelStore
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.data.local.AlarmEntity
import com.example.domain.AlarmItem
import com.example.domain.TimerItem
import com.example.domain.UiText
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.platform.AlarmTimerScheduler
import com.example.platform.TimerSchedulePrecision
import com.example.platform.TimerScheduleFailureReason
import com.example.platform.TimerScheduleResult
import com.example.ui.state.DaylightClockViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmSchedulingFailureRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: DaylightDatabase
    private lateinit var repository: DaylightLocalRepository
    private val viewModelStore = ViewModelStore()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, DaylightDatabase::class.java)
            .allowMainThreadQueries()
            // Keep Room observer and write work deterministic under Robolectric.
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        repository = DaylightLocalRepository(db)
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        if (::db.isInitialized) db.close()
    }

    @Test
    fun persistedAlarmEntity_mapsNextTriggerIntoDomainAndBackByDefault() {
        val persisted = AlarmEntity(
            id = 74L,
            hour24 = 6,
            minute = 45,
            label = "Persisted",
            repeatDaysCsv = "1,3,5",
            enabled = true,
            soundName = SYSTEM_DEFAULT_ALARM_SOUND,
            volume = 72,
            fadeIn = true,
            vibration = true,
            snoozeMinutes = 10,
            autoStopMinutes = 15,
            smartWake = false,
            nextTriggerEpochMs = 1_735_700_000_000L
        )

        val domain = persisted.toDomain()

        assertEquals(persisted.nextTriggerEpochMs, domain.nextTriggerEpochMs)
        assertEquals(persisted.nextTriggerEpochMs, AlarmEntity.fromDomain(domain).nextTriggerEpochMs)
    }

    @Test
    fun newEnabledAlarmWithRejectedSchedule_keepsIntentAndPersistsNoTrigger() = runBlocking {
        val vm = newViewModel()
        // Drain initial repository observer/bootstrap work before interacting with the VM.
        shadowOf(Looper.getMainLooper()).idle()

        vm.openNewAlarmEditor()
        vm.updateAlarmDraft { it.copy(label = "New alarm", enabled = true) }
        vm.saveAlarmDraft()
        // viewModelScope launches on the paused main looper; Room work itself is synchronous.
        shadowOf(Looper.getMainLooper()).idle()

        val saved = repository.getAllAlarms().single()
        assertTrue(saved.enabled)
        assertNull(repository.getAlarmEntity(saved.id)?.nextTriggerEpochMs)
        assertTrue(vm.uiState.value.alarms.single().enabled)
        assertNull(vm.uiState.value.alarms.single().nextTriggerEpochMs)
        assertEquals(UiText.Resource(R.string.alarm_schedule_failed), vm.uiState.value.toast)
    }

    @Test
    fun enablingExistingAlarmWithRejectedSchedule_keepsIntentAndPersistsNoTrigger() = runBlocking {
        val alarm = sampleAlarm(enabled = false)
        repository.upsertAlarm(alarm, null)
        val vm = newViewModel()
        // Ensure the initial Room-backed alarm observer has populated UI state.
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(alarm.id, vm.uiState.value.alarms.single().id)

        vm.toggleAlarm(alarm.id, true)
        // Drain the VM write and resulting repository observer emission.
        shadowOf(Looper.getMainLooper()).idle()

        val saved = repository.getAlarm(alarm.id)!!
        assertTrue(saved.enabled)
        assertNull(repository.getAlarmEntity(alarm.id)?.nextTriggerEpochMs)
        assertTrue(vm.uiState.value.alarms.single().enabled)
        assertNull(vm.uiState.value.alarms.single().nextTriggerEpochMs)
        assertEquals(UiText.Resource(R.string.alarm_schedule_failed), vm.uiState.value.toast)
    }

    @Test
    fun editingEnabledAlarmWithRejectedSchedule_keepsIntentAndPersistsNoTrigger() = runBlocking {
        val alarm = sampleAlarm(enabled = true)
        repository.upsertAlarm(alarm, null)
        val vm = newViewModel()
        shadowOf(Looper.getMainLooper()).idle()

        vm.openEditAlarmEditor(alarm.id)
        vm.updateAlarmDraft { it.copy(hour24 = 8, minute = 15, label = "Edited alarm", enabled = true) }
        vm.saveAlarmDraft()
        shadowOf(Looper.getMainLooper()).idle()

        val saved = repository.getAlarm(alarm.id)!!
        assertEquals("Edited alarm", saved.label)
        assertEquals(8, saved.hour24)
        assertEquals(15, saved.minute)
        assertTrue(saved.enabled)
        assertNull(repository.getAlarmEntity(alarm.id)?.nextTriggerEpochMs)
        assertTrue(vm.uiState.value.alarms.single().enabled)
        assertNull(vm.uiState.value.alarms.single().nextTriggerEpochMs)
        assertEquals(UiText.Resource(R.string.alarm_schedule_failed), vm.uiState.value.toast)
    }

    @Test
    fun bootstrapWithRejectedSchedule_keepsEnabledAlarmAndSurfacesFailure() = runBlocking {
        val alarm = sampleAlarm(enabled = true)
        repository.upsertAlarm(alarm, null)

        val vm = newViewModel()
        // Bootstrap rescheduling and the Room observer both settle before assertions.
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(alarm.id, vm.uiState.value.alarms.single().id)
        assertTrue(vm.uiState.value.alarmScheduleStatusReady)
        assertTrue(repository.getAlarm(alarm.id)!!.enabled)
        assertNull(repository.getAlarmEntity(alarm.id)?.nextTriggerEpochMs)
        assertNull(vm.uiState.value.alarms.single().nextTriggerEpochMs)
        assertEquals(UiText.Resource(R.string.alarm_schedule_failed), vm.uiState.value.toast)
    }

    @Test
    fun bootstrapWithRejectedTimerSchedule_pausesPersistedTimerAndSurfacesFailure() = runBlocking {
        val timer = TimerItem(
            id = 92L,
            name = "Bootstrap timer",
            totalSeconds = 60,
            remainingSeconds = 60,
            running = true,
            deadlineEpochMs = 1_735_689_660_000L,
            firedDeadlineEpochMs = null
        )
        repository.upsertTimer(timer)
        val scheduler = object : AlarmTimerScheduler by RejectingAlarmScheduler {
            override fun scheduleTimer(timer: TimerItem) =
                TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)
        }

        val vm = newViewModel(scheduler)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(repository.getTimer(timer.id)!!.running)
        assertFalse(vm.uiState.value.timers.single { it.id == timer.id }.running)
        assertNotNull(vm.uiState.value.toast)
    }

    private fun newViewModel(scheduler: AlarmTimerScheduler = RejectingAlarmScheduler) = DaylightClockViewModel(
        wallClockProvider = { 1_735_689_600_000L },
        repository = repository,
        scheduler = scheduler
    ).also { viewModelStore.put("alarm-scheduling-failure", it) }

    private fun sampleAlarm(enabled: Boolean) = AlarmItem(
        id = 73L,
        hour24 = 7,
        minute = 30,
        label = "Existing alarm",
        repeatDays = setOf(1, 2, 3, 4, 5),
        enabled = enabled,
        soundName = SYSTEM_DEFAULT_ALARM_SOUND,
        volume = 72,
        fadeIn = true,
        vibration = true,
        snoozeMinutes = 10,
        autoStopMinutes = 15,
        smartWake = false
    )

    private object RejectingAlarmScheduler : AlarmTimerScheduler {
        override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? = null
        override fun cancelAlarm(alarmId: Long) = Unit
        override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long) = true
        override fun cancelSnooze(alarmId: Long) = Unit
        override fun scheduleTimer(timer: com.example.domain.TimerItem) =
            TimerScheduleResult.Scheduled(TimerSchedulePrecision.IN_PROCESS)
        override fun cancelTimer(timerId: Long) = Unit
    }
}
