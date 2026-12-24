package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabaseLockedException
import android.database.sqlite.SQLiteException
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AlarmItem
import com.example.domain.AlarmQuestDifficulty
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmRecord
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AlarmPlaybackService
import com.example.platform.AlarmQuestStateStore
import com.example.platform.AlarmQuestStoreStatus
import com.example.platform.AlarmReceiver
import com.example.platform.AlarmDeliveryFailureStore
import com.example.platform.AlarmRingPlayer
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.NotificationChannels
import com.example.platform.SystemTimeReceiver
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmReceiverIntegrationRobolectricTest {

    private lateinit var context: Context
    private lateinit var repository: DaylightLocalRepository
    private lateinit var notificationManager: NotificationManager
    private lateinit var alarmManager: AlarmManager
    private lateinit var applicationShadow: org.robolectric.shadows.ShadowApplication
    private var originalPostNotificationsPermission = PackageManager.PERMISSION_DENIED
    private var originalExactAlarmsAllowed = true
    private var originalBootCount = -1
    private var originalForceCommitFailure = false
    private var originalSharedPreferences: android.content.SharedPreferences? = null
    private var originalQuestForceCommitFailure = false
    private var originalQuestSharedPreferences: android.content.SharedPreferences? = null
    private var originalAudioEventHook: ((String) -> Unit)? = null
    private var originalReceiverFinishedHook: () -> Unit = {}
    private var originalAlarmEntityReadHook: (suspend (DaylightLocalRepository, Long) -> com.example.data.local.AlarmEntity?)? = null
    private var originalDeliveryFailurePreferences: android.content.SharedPreferences? = null
    private var originalNotificationChannelIds: Set<String> = emptySet()
    private var originalPostNotificationsPermissionCaptured = false
    private var originalExactAlarmsAllowedCaptured = false
    private var originalBootCountCaptured = false
    private var originalTestHooksCaptured = false
    private var originalNotificationChannelsCaptured = false

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        applicationShadow = shadowOf(context.applicationContext as android.app.Application)
        originalBootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        originalBootCountCaptured = true
        originalPostNotificationsPermission = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
        originalPostNotificationsPermissionCaptured = true
        originalForceCommitFailure = ActiveAlarmStateStore.forceCommitFailureForTest
        originalSharedPreferences = ActiveAlarmStateStore.sharedPreferencesForTest
        originalQuestForceCommitFailure = AlarmQuestStateStore.forceCommitFailureForTest
        originalQuestSharedPreferences = AlarmQuestStateStore.preferencesForTest
        originalAudioEventHook = AlarmRingPlayer.onAudioEventForTest
        originalReceiverFinishedHook = AlarmReceiver.onReceiverFinishedForTest
        originalAlarmEntityReadHook = AlarmReceiver.alarmEntityReadForTest
        originalDeliveryFailurePreferences = AlarmDeliveryFailureStore.preferencesForTest
        originalTestHooksCaptured = true
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        AlarmQuestStateStore.forceCommitFailureForTest = false
        AlarmQuestStateStore.preferencesForTest = context.getSharedPreferences(
            "quest-receiver-test-${System.nanoTime()}", Context.MODE_PRIVATE
        )
        AlarmQuestStateStore.preferencesForTest?.edit()?.clear()?.commit()
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        AlarmReceiver.alarmEntityReadForTest = null
        AlarmDeliveryFailureStore.preferencesForTest = null
        AlarmDeliveryFailureStore.clearForTest(context)
        AlarmRingPlayer.onAudioEventForTest = null
        AlarmRingPlayer.stop(context)
        repository = DaylightLocalRepository(DaylightDatabase.getInstance(context))
        alarmManager = context.getSystemService(AlarmManager::class.java)
        originalExactAlarmsAllowed = alarmManager.canScheduleExactAlarms()
        originalExactAlarmsAllowedCaptured = true
        notificationManager = context.getSystemService(NotificationManager::class.java)
        originalNotificationChannelIds = notificationManager.notificationChannels.map { it.id }.toSet()
        originalNotificationChannelsCaptured = true
        NotificationChannels.ensureCreated(context)
        repository.deleteAlarm(ALARM_ID)
        applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(
            PackageManager.PERMISSION_GRANTED,
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
        )
    }

    @After
    fun tearDown() = runBlocking {
        if (::repository.isInitialized) {
            runCatching { repository.deleteAlarm(ALARM_ID) }
        }

        if (::context.isInitialized) {
            runCatching { AndroidAlarmScheduler(context).cancelAlarm(ALARM_ID) }
            // Snooze has a distinct PendingIntent identity from ordinary fire.
            runCatching { AndroidAlarmScheduler(context).cancelSnooze(ALARM_ID) }

            val active = runCatching { ActiveAlarmStateStore.read(context) }.getOrNull()
            if (active?.alarmId == ALARM_ID) {
                if (active.generationToken > 0L) {
                    runCatching {
                        AndroidAlarmScheduler(context).cancelAlarmAutoStop(ALARM_ID, active.generationToken)
                    }
                    if (::notificationManager.isInitialized) {
                        runCatching {
                            notificationManager.cancel(
                                AlarmReceiver.notificationTag(ALARM_ID, active.generationToken),
                                NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                            )
                        }
                    }
                }
                runCatching { ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE) }
                runCatching { AlarmRingPlayer.stop(context) }
                if (::notificationManager.isInitialized) {
                    runCatching {
                        ActiveAlarmStateStore.runIfNoRingingOwner(context) {
                            notificationManager.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                        }
                    }
                }
            }
            runCatching { shadowOf(Looper.getMainLooper()).idle() }
        }

        if (::context.isInitialized) {
            runCatching { AlarmDeliveryFailureStore.preferencesForTest = null }
            runCatching { AlarmDeliveryFailureStore.clearForTest(context) }
            runCatching { notificationManager.cancel(AlarmReceiver.ALARM_DELIVERY_FAILURE_NOTIFICATION_ID) }
        }
        if (originalTestHooksCaptured) {
            runCatching { ActiveAlarmStateStore.forceCommitFailureForTest = originalForceCommitFailure }
            runCatching { ActiveAlarmStateStore.sharedPreferencesForTest = originalSharedPreferences }
            runCatching { AlarmQuestStateStore.forceCommitFailureForTest = originalQuestForceCommitFailure }
            runCatching { AlarmQuestStateStore.preferencesForTest = originalQuestSharedPreferences }
            runCatching { AlarmRingPlayer.onAudioEventForTest = originalAudioEventHook }
            runCatching { AlarmReceiver.onReceiverFinishedForTest = originalReceiverFinishedHook }
            runCatching { AlarmReceiver.alarmEntityReadForTest = originalAlarmEntityReadHook }
            runCatching { AlarmDeliveryFailureStore.preferencesForTest = originalDeliveryFailurePreferences }
        }
        if (originalExactAlarmsAllowedCaptured) {
            runCatching { ShadowAlarmManager.setCanScheduleExactAlarms(originalExactAlarmsAllowed) }
        }
        if (originalPostNotificationsPermissionCaptured && ::context.isInitialized) {
            runCatching {
                if (originalPostNotificationsPermission == PackageManager.PERMISSION_GRANTED) {
                    applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
                }
                assertEquals(
                    originalPostNotificationsPermission,
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                )
            }
        }
        if (originalBootCountCaptured && ::context.isInitialized) {
            runCatching { Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, originalBootCount) }
        }
        if (originalNotificationChannelsCaptured && ::notificationManager.isInitialized) {
            notificationManager.notificationChannels
                .asSequence()
                .map { it.id }
                .filterNot { it in originalNotificationChannelIds }
                .forEach { channelId -> runCatching { notificationManager.deleteNotificationChannel(channelId) } }
        }
    }

    @Test
    fun exactAlarmPermissionGrantResynchronizesEnabledPersistedAlarm() = runBlocking {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarm = sampleAlarm()
        repository.upsertAlarm(alarm, null)

        SystemTimeReceiver().onReceive(
            context,
            Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        )

        awaitCondition("enabled alarm receives a persisted next trigger") {
            runBlocking {
                repository.getAlarmEntity(ALARM_ID)?.let {
                    it.enabled && it.nextTriggerEpochMs != null
                } == true
            }
        }
        val persisted = repository.getAlarmEntity(ALARM_ID)!!
        assertTrue(persisted.enabled)
        assertNotNull(persisted.nextTriggerEpochMs)
        assertNotNull("resync must install the AlarmReceiver PendingIntent", firePendingIntent())
    }

    @Test
    fun receiverRejectsMismatchedTriggerWithoutStartingPlaybackOrPublishingNotification() = runBlocking {
        val expectedTrigger = System.currentTimeMillis() + 60_000L
        repository.upsertAlarm(sampleAlarm(), expectedTrigger)
        val mismatched = expectedTrigger + 1L

        deliverAndAwaitReceiver(fireIntent(mismatched))
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertNull(firePendingIntent())
        assertNull(
            shadowOf(notificationManager).getNotification(
                NotificationChannels.ALARM_NOTIFICATION_BASE_ID
            )
        )
        assertTrue(repository.getAlarm(ALARM_ID)!!.enabled)
    }

    @Test
    fun matchingTriggerClaimsAlarmPublishesNotificationAndTerminalDismissalCancelsIt() = runBlocking {
        val trigger = System.currentTimeMillis() - 1_000L
        repository.upsertAlarm(sampleAlarm(), trigger)

        deliverAndAwaitReceiver(fireIntent(trigger))

        awaitCondition("matching delivery claims a ringing generation") {
            ActiveAlarmStateStore.readActive(context)?.alarmId == ALARM_ID
        }
        val owner = ActiveAlarmStateStore.readActive(context)!!
        assertEquals(trigger, owner.triggerEpochMs)
        assertEquals(ActiveAlarmPhase.RINGING, owner.phase)
        assertEquals(
            "delivery starts the playback foreground service",
            AlarmPlaybackService::class.java.name,
            applicationShadow.getNextStartedService()?.component?.className
        )
        assertNotNull("delivery schedules a generation-scoped auto-stop", autoStopPendingIntent(owner.generationToken))
        assertNotNull(
            "delivery publishes the alarm notification",
            shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
        )
        assertFalse("one-shot delivery consumes the persisted alarm", repository.getAlarm(ALARM_ID)!!.enabled)

        val dismiss = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$ALARM_ID/dismiss/${owner.generationToken}")
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, ALARM_ID)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, owner.generationToken)
        }
        deliverAndAwaitReceiver(dismiss)

        awaitCondition("matching terminal action clears the active generation") {
            ActiveAlarmStateStore.read(context).phase == ActiveAlarmPhase.DISMISSED
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertNull(autoStopPendingIntent(owner.generationToken))
        assertNull(
            "terminal dismissal cancels the shared alarm notification",
            shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
        )
    }

    @Test
    fun roomReadFailuresFailClosedPersistOccurrenceAndRecoverOnSuccessfulRead() = runBlocking {
        val failures = listOf(
            SQLiteDatabaseLockedException("database is locked"),
            SQLiteException("database disk image is malformed"),
            IllegalStateException("corruption-style row decode failure")
        )
        failures.forEachIndexed { index, failure ->
            val trigger = System.currentTimeMillis() - 10_000L - index
            repository.upsertAlarm(sampleAlarm(), trigger)
            AlarmReceiver.alarmEntityReadForTest = { _, _ -> throw failure }

            deliverAndAwaitReceiver(fireIntent(trigger))

            val recorded = AlarmDeliveryFailureStore.read(context)
            assertNotNull("${failure.javaClass.simpleName} must be durably observable", recorded)
            assertEquals(ALARM_ID, recorded?.alarmId)
            assertEquals(trigger, recorded?.triggerEpochMs)
            assertEquals(failure.javaClass.simpleName, recorded?.reason)
            assertNull("unverified Room data must never claim a ringing generation", ActiveAlarmStateStore.readActive(context))
            assertNotNull(
                "a user-visible delivery failure notice must be posted",
                shadowOf(notificationManager).getNotification(null, AlarmReceiver.ALARM_DELIVERY_FAILURE_NOTIFICATION_ID)
            )
            assertTrue("the persisted schedule remains available for recovery", repository.getAlarm(ALARM_ID)!!.enabled)
        }

        val recoveredTrigger = AlarmDeliveryFailureStore.read(context)?.triggerEpochMs
            ?: error("expected recorded occurrence")
        repository.upsertAlarm(sampleAlarm(), recoveredTrigger)
        AlarmReceiver.alarmEntityReadForTest = null
        deliverAndAwaitReceiver(fireIntent(recoveredTrigger))

        assertNull("successful verification clears the matching failure marker", AlarmDeliveryFailureStore.read(context))
        assertNull(
            "successful recovery removes the failure notice",
            shadowOf(notificationManager).getNotification(null, AlarmReceiver.ALARM_DELIVERY_FAILURE_NOTIFICATION_ID)
        )
        assertEquals(ALARM_ID, ActiveAlarmStateStore.readActive(context)?.alarmId)
    }

    @Test
    fun questEnabledFirePersistsChallengeAndBothNotificationDismissalEntrypointsRequireSolution() = runBlocking {
        val trigger = System.currentTimeMillis() - 1_000L
        repository.upsertAlarm(
            sampleAlarm(questEnabled = true, questDifficulty = AlarmQuestDifficulty.MEDIUM),
            trigger
        )

        deliverAndAwaitReceiver(fireIntent(trigger))

        val owner = ActiveAlarmStateStore.readActive(context) ?: error("expected active alarm")
        assertTrue("the successful claim persists the alarm's Quest setting", owner.questEnabled)
        assertEquals(AlarmQuestStoreStatus.READY, AlarmQuestStateStore.current(
            context, owner.alarmId, owner.generationToken
        ).status)
        assertEquals(
            AlarmQuestDifficulty.MEDIUM,
            AlarmQuestStateStore.current(context, owner.alarmId, owner.generationToken).prompt?.difficulty
        )

        val notification = shadowOf(notificationManager)
            .getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            ?: error("expected alarm notification")
        assertNotNull("notification deleteIntent must be present", notification.deleteIntent)
        assertEquals(
            "Stop action and deleteIntent share the same generation-bound PendingIntent",
            notification.actions.last().actionIntent,
            notification.deleteIntent
        )

        val stopIntent = dismissIntent(owner.alarmId, owner.generationToken)
        deliverAndAwaitReceiver(stopIntent)
        assertEquals("manual Stop remains blocked", ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)

        // The notification deleteIntent routes to the same ACTION_DISMISS_ALARM receiver.
        val deleteIntent = dismissIntent(owner.alarmId, owner.generationToken).apply {
            data = Uri.parse("daylight://alarm/${owner.alarmId}/notification-delete/${owner.generationToken}")
        }
        deliverAndAwaitReceiver(deleteIntent)
        assertEquals("notification deletion remains blocked", ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)

        val solved = AlarmQuestStateStore.submitAnswer(
            context,
            owner.alarmId,
            owner.generationToken,
            checkNotNull(AlarmQuestStateStore.preferencesForTest)
                .getInt("answer", Int.MIN_VALUE).toString()
        )
        assertEquals(AlarmQuestStoreStatus.SOLVED, solved.status)

        deliverAndAwaitReceiver(stopIntent)
        assertEquals(ActiveAlarmPhase.DISMISSED, ActiveAlarmStateStore.read(context).phase)
    }

    @Test
    fun missingOrCorruptQuestStateFailsClosedForManualDismissal() {
        val owner = claimQuestAlarm(questEnabled = true)
        val missingStateDismissal = dismissIntent(owner.alarmId, owner.generationToken)
        deliverAndAwaitReceiver(missingStateDismissal)
        assertEquals(ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)

        val prefs = checkNotNull(AlarmQuestStateStore.preferencesForTest)
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.ensureChallenge(
            context,
            owner.alarmId,
            owner.generationToken - 1L,
            AlarmQuestDifficulty.EASY
        ).status)
        deliverAndAwaitReceiver(missingStateDismissal)
        assertEquals("a challenge for an older generation cannot unlock dismissal", ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)

        prefs.edit().clear().commit()
        prefs.edit()
            .putLong("alarm_id", owner.alarmId)
            .putLong("generation", owner.generationToken)
            .putString("difficulty", "NOT_A_DIFFICULTY")
            .putString("operation", "NOT_AN_OPERATION")
            .commit()
        deliverAndAwaitReceiver(missingStateDismissal)
        assertEquals("corrupt matching-generation state also fails closed", ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)
    }

    @Test
    fun autoStopBypassesUnsolvedQuestAndClearsActiveGeneration() {
        val owner = claimQuestAlarm(questEnabled = true)
        assertEquals(AlarmQuestStoreStatus.READY, AlarmQuestStateStore.ensureChallenge(
            context, owner.alarmId, owner.generationToken, AlarmQuestDifficulty.EASY
        ).status)

        val autoStop = dismissIntent(owner.alarmId, owner.generationToken).apply {
            data = Uri.parse("daylight://alarm/${owner.alarmId}/auto-stop/${owner.generationToken}")
            putExtra(AlarmReceiver.EXTRA_IS_AUTO_STOP, true)
        }
        deliverAndAwaitReceiver(autoStop)

        assertEquals(ActiveAlarmPhase.AUTO_STOPPED, ActiveAlarmStateStore.read(context).phase)
    }

    @Test
    fun challengePersistenceFailureDoesNotSkipPlaybackOrBoundedAutoStop() = runBlocking {
        AlarmQuestStateStore.forceCommitFailureForTest = true
        val trigger = System.currentTimeMillis() - 1_000L
        repository.upsertAlarm(sampleAlarm(questEnabled = true), trigger)

        deliverAndAwaitReceiver(fireIntent(trigger))

        val owner = ActiveAlarmStateStore.readActive(context) ?: error("expected claimed alarm")
        assertTrue(owner.questEnabled)
        assertNotNull("auto-stop remains scheduled after Quest persistence failure", autoStopPendingIntent(owner.generationToken))
        assertEquals(
            "delivery still starts the playback service so the alarm is not silently lost",
            AlarmPlaybackService::class.java.name,
            applicationShadow.getNextStartedService()?.component?.className
        )
        assertFalse("missing challenge state cannot authorize dismissal", AlarmQuestStateStore.canDismissAlarm(context, owner))
        deliverAndAwaitReceiver(dismissIntent(owner.alarmId, owner.generationToken))
        assertEquals("receiver also fails closed after challenge persistence failure", ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)
    }

    private fun claimQuestAlarm(questEnabled: Boolean): ActiveAlarmRecord {
        val now = System.currentTimeMillis()
        val result = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = ALARM_ID,
                label = "Quest receiver test",
                startedAtEpochMs = now,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                generationToken = ActiveAlarmStateStore.nextToken(now),
                questEnabled = questEnabled
            )
        )
        assertEquals(com.example.platform.ActiveAlarmClaimStatus.CLAIMED, result.status)
        return checkNotNull(result.record)
    }

    private fun dismissIntent(alarmId: Long, generationToken: Long) = Intent(context, AlarmReceiver::class.java).apply {
        action = AlarmReceiver.ACTION_DISMISS_ALARM
        data = Uri.parse("daylight://alarm/$alarmId/dismiss/$generationToken")
        putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
        putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
    }

    private fun sampleAlarm(
        questEnabled: Boolean = false,
        questDifficulty: AlarmQuestDifficulty = AlarmQuestDifficulty.EASY
    ) = AlarmItem(
        id = ALARM_ID,
        hour24 = 7,
        minute = 30,
        label = "Receiver integration",
        repeatDays = emptySet(),
        enabled = true,
        soundName = SYSTEM_DEFAULT_ALARM_SOUND,
        volume = 10,
        fadeIn = false,
        vibration = false,
        snoozeMinutes = 5,
        autoStopMinutes = 10,
        smartWake = false,
        questEnabled = questEnabled,
        questDifficulty = questDifficulty
    )

    private fun fireIntent(trigger: Long) = Intent(context, AlarmReceiver::class.java).apply {
        action = AlarmReceiver.ACTION_FIRE_ALARM
        data = Uri.parse("daylight://alarm/$ALARM_ID/fire")
        putExtra(AlarmReceiver.EXTRA_ALARM_ID, ALARM_ID)
        putExtra(AlarmReceiver.EXTRA_TRIGGER_EPOCH_MS, trigger)
    }

    private fun firePendingIntent(): PendingIntent? = PendingIntent.getBroadcast(
        context,
        10_000 + (ALARM_ID % 9_000L).toInt(),
        fireIntent(0L).apply { data = Uri.parse("daylight://alarm/$ALARM_ID/fire") },
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
    )

    private fun autoStopPendingIntent(generationToken: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$ALARM_ID/auto-stop/$generationToken")
        }
        return PendingIntent.getBroadcast(
            context,
            70_000 + (ALARM_ID % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (System.nanoTime() < deadline) {
            if (condition()) return
            Thread.sleep(10L)
        }
        assertTrue("Timed out waiting for: $description", condition())
    }

    private fun deliverAndAwaitReceiver(intent: Intent) {
        val completion = CountDownLatch(1)
        val previousHook = AlarmReceiver.onReceiverFinishedForTest
        AlarmReceiver.onReceiverFinishedForTest = { completion.countDown() }
        try {
            AlarmReceiver().onReceive(context, intent)
            assertTrue(
                "AlarmReceiver goAsync completion callback",
                completion.await(5, TimeUnit.SECONDS)
            )
        } finally {
            AlarmReceiver.onReceiverFinishedForTest = previousHook
        }
    }

    private companion object {
        const val ALARM_ID = 98_761L
    }
}
