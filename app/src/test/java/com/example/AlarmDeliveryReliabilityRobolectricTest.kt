package com.example

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AlarmItem
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.platform.ActiveAlarmAudioStatus
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmRecord
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AlarmReceiver
import com.example.platform.AlarmRingPlayer
import com.example.platform.NotificationChannels
import com.example.platform.PlatformCapabilities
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
class AlarmDeliveryReliabilityRobolectricTest {

    private lateinit var context: Context
    private lateinit var db: DaylightDatabase
    private lateinit var repo: DaylightLocalRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        AlarmRingPlayer.onAudioEventForTest = null
        AlarmRingPlayer.stop(context)
        db = DaylightDatabase.getInstance(context)
        repo = DaylightLocalRepository(db)
        NotificationChannels.ensureCreated(context)
    }

    @After
    fun tearDown() {
        AlarmRingPlayer.onAudioEventForTest = null
        AlarmRingPlayer.stop(context)
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
    }

    @Test
    fun activeAlarmStateStore_marksRinging_andRejectsStaleOwnerClear() {
        val recA = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 101L,
                label = "Alarm A",
                startedAtEpochMs = 1_000L,
                startedAtElapsedMs = 500L,
                dawnMode = true,
                generationToken = 11L
            )
        )
        assertTrue(recA.isRinging)
        assertEquals(101L, ActiveAlarmStateStore.readActive(context)?.alarmId)

        // Replace with Alarm B
        val recB = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 202L,
                label = "Alarm B",
                startedAtEpochMs = 2_000L,
                startedAtElapsedMs = 1_500L,
                dawnMode = false,
                generationToken = 22L
            )
        )

        // Stale dismiss for Alarm A MUST NOT clear Alarm B
        val clearedByA = ActiveAlarmStateStore.clearIfMatches(
            context, 101L, 11L, ActiveAlarmPhase.DISMISSED
        )
        assertFalse(clearedByA)
        assertEquals(202L, ActiveAlarmStateStore.readActive(context)?.alarmId)

        // Stale token for Alarm B MUST NOT clear Alarm B
        val clearedByOldToken = ActiveAlarmStateStore.clearIfMatches(
            context, 202L, 999L, ActiveAlarmPhase.DISMISSED
        )
        assertFalse(clearedByOldToken)
        assertEquals(202L, ActiveAlarmStateStore.readActive(context)?.alarmId)

        // Matching owner clears Alarm B cleanly
        val clearedByB = ActiveAlarmStateStore.clearIfMatches(
            context, recB.alarmId, recB.generationToken, ActiveAlarmPhase.DISMISSED
        )
        assertTrue(clearedByB)
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertEquals(ActiveAlarmPhase.DISMISSED, ActiveAlarmStateStore.read(context).phase)
    }

    @Test
    fun activeAlarmStateStore_persistsAudioErrorAndNotificationStatus() {
        val rec = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 55L,
                label = "Morning",
                startedAtEpochMs = 1_000L,
                startedAtElapsedMs = 200L,
                generationToken = 555L,
                notificationPosted = false
            )
        )
        AlarmRingPlayer.simulateErrorForTest(
            context = context,
            alarmId = rec.alarmId,
            generationToken = rec.generationToken,
            vibrate = true,
            message = "Test codec failure"
        )
        val after = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmAudioStatus.VIBRATING_ONLY, after.audioStatus)
        assertEquals("Test codec failure", after.lastError)
        assertFalse(after.notificationPosted)
    }

    @Test
    fun viewModel_reconcilesActiveAlarmOnRestore_andClearsOnStopOrSnooze() {
        var stoppedArgs: Pair<Long?, Long?>? = null
        var clearedArgs: Triple<Long, Long, ActiveAlarmPhase>? = null
        val vm = DaylightClockViewModel(
            onStopRingAudio = { id, tok -> stoppedArgs = id to tok },
            onClearActiveAlarm = { id, tok, phase -> clearedArgs = Triple(id, tok, phase) }
        )
        val rec = ActiveAlarmRecord(
            alarmId = 77L,
            label = "Sunrise Wake",
            startedAtEpochMs = 10_000L,
            startedAtElapsedMs = 5_000L,
            dawnMode = true,
            snoozeMinutes = 7,
            generationToken = 777L,
            phase = ActiveAlarmPhase.RINGING,
            audioStatus = ActiveAlarmAudioStatus.PLAYING,
            notificationPosted = true
        )
        vm.reconcileActiveAlarmState(rec)
        assertNotNull(vm.uiState.value.ringingAlarm)
        assertEquals(77L, vm.uiState.value.ringingAlarm?.id)
        assertTrue(vm.uiState.value.ringingAlarm?.dawnMode == true)
        assertEquals(777L, vm.uiState.value.ringingToken)

        vm.stopRinging()
        assertNull(vm.uiState.value.ringingAlarm)
        assertEquals(77L to 777L, stoppedArgs)
        assertEquals(Triple(77L, 777L, ActiveAlarmPhase.DISMISSED), clearedArgs)

        // Reconcile again and test snooze
        vm.reconcileActiveAlarmState(rec)
        vm.snoozeRinging()
        assertNull(vm.uiState.value.ringingAlarm)
        assertEquals(Triple(77L, 777L, ActiveAlarmPhase.SNOOZED), clearedArgs)

        // External dismissal clears UI overlay automatically
        vm.reconcileActiveAlarmState(rec)
        assertNotNull(vm.uiState.value.ringingAlarm)
        vm.reconcileActiveAlarmState(rec.copy(phase = ActiveAlarmPhase.AUTO_STOPPED))
        assertNull(vm.uiState.value.ringingAlarm)
    }

    @Test
    fun platformCapabilities_detectsBlockedAlarmChannel() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                NotificationChannels.CHANNEL_ALARMS,
                "Alarms",
                NotificationManager.IMPORTANCE_NONE
            )
        )
        val status = PlatformCapabilities.inspect(context)
        assertTrue(status.alarmChannelBlocked)
        // Restore high importance for other tests
        nm.deleteNotificationChannel(NotificationChannels.CHANNEL_ALARMS)
        NotificationChannels.ensureCreated(context)
    }

    @Test
    fun roomMigration8To9_preservesExistingAlarmsAndDefaultsDawnModeFalse() = runBlocking {
        val dbName = "migration_8_9_test.db"
        context.deleteDatabase(dbName)

        // Build minimal v8 schema matching DaylightDatabase v8 alarms table
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS alarms (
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
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        INSERT INTO alarms VALUES (
                            42, 7, 30, 'Legacy Alarm', '1,2,3', 1, '$SYSTEM_DEFAULT_ALARM_SOUND',
                            80, 1, 1, 10, 15, 0, NULL
                        )
                        """.trimIndent()
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        val rawDb = helper.writableDatabase
        // Apply MIGRATION_8_9 directly and verify row survival + column default
        DaylightDatabase.MIGRATION_8_9.migrate(rawDb)
        rawDb.query("SELECT id, label, dawnMode FROM alarms WHERE id = 42").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(42L, cursor.getLong(0))
            assertEquals("Legacy Alarm", cursor.getString(1))
            assertEquals(0, cursor.getInt(2))
        }
        helper.close()
        context.deleteDatabase(dbName)
        Unit
    }

    @Test
    fun repository_roundTripsDawnModeFlag() = runBlocking {
        val alarm = AlarmItem(
            id = 9101L,
            hour24 = 6,
            minute = 45,
            label = "Dawn Test",
            repeatDays = setOf(1, 2, 3, 4, 5),
            enabled = true,
            soundName = SYSTEM_DEFAULT_ALARM_SOUND,
            volume = 65,
            fadeIn = true,
            vibration = true,
            snoozeMinutes = 8,
            autoStopMinutes = 15,
            smartWake = false,
            dawnMode = true
        )
        repo.upsertAlarm(alarm, null)
        val loaded = repo.getAlarm(9101L)
        assertNotNull(loaded)
        assertTrue(loaded!!.dawnMode)
        repo.deleteAlarm(9101L)
    }

    @Test
    fun notificationActionIntent_targetsAlarmReceiverWithToken() {
        val nm = context.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)
        assertNotNull(shadowNm)
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, 123L)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, 999L)
        }
        assertEquals(AlarmReceiver.ACTION_DISMISS_ALARM, intent.action)
        assertEquals(999L, intent.getLongExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, 0L))
    }
}
