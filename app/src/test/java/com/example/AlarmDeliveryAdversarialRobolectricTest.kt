package com.example

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.example.domain.AlarmItem
import com.example.platform.ActiveAlarmClaimStatus
import com.example.platform.ActiveAlarmClaimResult
import com.example.platform.ActiveAlarmClearResult
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmRecord
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.AlarmReceiver
import com.example.platform.NotificationChannels
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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
class AlarmDeliveryAdversarialRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 10)
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        NotificationChannels.ensureCreated(context)
    }

    @After
    fun tearDown() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
    }

    @Test
    fun concurrentDuplicateClaimsProduceOneOwnerAndOneEligibleDeliverySideEffect() {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val trigger = now - 250L
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val records = listOf(1L, 2L).map { token ->
            ActiveAlarmRecord(
                alarmId = 20_001L,
                label = "Concurrent delivery",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = trigger,
                generationToken = token
            )
        }

        try {
            val futures = records.map { record ->
                executor.submit<ActiveAlarmClaimResult> {
                    ready.countDown()
                    check(release.await(5, TimeUnit.SECONDS)) { "claim release timed out" }
                    ActiveAlarmStateStore.claimRinging(context, record)
                }
            }
            assertTrue("both claimants reached the barrier", ready.await(5, TimeUnit.SECONDS))
            release.countDown()
            val results = futures.map { it.get(5, TimeUnit.SECONDS) }

            assertEquals(1, results.count { it.status == ActiveAlarmClaimStatus.CLAIMED })
            assertEquals(1, results.count { it.status == ActiveAlarmClaimStatus.DUPLICATE })
            val owner = ActiveAlarmStateStore.readActive(context)
            assertNotNull(owner)
            assertEquals(ActiveAlarmPhase.RINGING, owner?.phase)
            assertEquals(20_001L, owner?.alarmId)
            assertTrue(records.any { it.generationToken == owner?.generationToken })

            // Model the receiver's post-claim dispatch gate. Only the winning claim
            // may enter the guarded start/notification section.
            val eligibleDispatches = AtomicInteger()
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            results.mapNotNull { it.record }.forEach { claimed ->
                ActiveAlarmStateStore.runIfCurrentRingingOwner(
                    context, claimed.alarmId, claimed.generationToken
                ) {
                    eligibleDispatches.incrementAndGet()
                    notificationManager.notify(
                        NotificationChannels.ALARM_NOTIFICATION_BASE_ID,
                        Notification.Builder(context, NotificationChannels.CHANNEL_ALARMS)
                            .setSmallIcon(R.drawable.ic_launcher_foreground)
                            .setContentTitle(claimed.label)
                            .build()
                    )
                }
            }

            assertEquals("only one claim can dispatch start/notification", 1, eligibleDispatches.get())
            assertNotNull(
                shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            )
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun concurrentDistinctAlarmClaimsProduceOneFirstOwnerAndOneGuardedDeliverySideEffect() {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val records = listOf(
            ActiveAlarmRecord(
                alarmId = 20_011L,
                label = "First competing alarm",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now - 200L,
                generationToken = 211L
            ),
            ActiveAlarmRecord(
                alarmId = 20_012L,
                label = "Second competing alarm",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now - 100L,
                generationToken = 212L
            )
        )

        try {
            val futures = records.map { record ->
                executor.submit<ActiveAlarmClaimResult> {
                    ready.countDown()
                    check(release.await(5, TimeUnit.SECONDS)) { "claim release timed out" }
                    ActiveAlarmStateStore.claimRinging(context, record)
                }
            }
            assertTrue("both distinct alarm claimants reached the barrier", ready.await(5, TimeUnit.SECONDS))
            release.countDown()
            val results = futures.map { it.get(5, TimeUnit.SECONDS) }

            assertEquals(1, results.count { it.status == ActiveAlarmClaimStatus.CLAIMED })
            assertEquals(1, results.count { it.status == ActiveAlarmClaimStatus.ACTIVE_OWNER })
            val owner = ActiveAlarmStateStore.readActive(context)
            assertNotNull(owner)
            assertEquals(ActiveAlarmPhase.RINGING, owner?.phase)
            assertTrue(records.any { it.alarmId == owner?.alarmId && it.generationToken == owner?.generationToken })

            // Both candidates attempt the real owner guard. Only the first-wins
            // generation may enter the modeled service-start/notification section.
            val guardedSideEffects = AtomicInteger()
            val startAttempts = AtomicInteger()
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            records.forEach { candidate ->
                ActiveAlarmStateStore.runIfCurrentRingingOwner(
                    context, candidate.alarmId, candidate.generationToken
                ) {
                    guardedSideEffects.incrementAndGet()
                    startAttempts.incrementAndGet()
                    notificationManager.notify(
                        NotificationChannels.ALARM_NOTIFICATION_BASE_ID,
                        Notification.Builder(context, NotificationChannels.CHANNEL_ALARMS)
                            .setSmallIcon(R.drawable.ic_launcher_foreground)
                            .setContentTitle(candidate.label)
                            .build()
                    )
                }
            }

            assertEquals("exactly one candidate owns the active slot", 1,
                records.count { it.alarmId == owner?.alarmId && it.generationToken == owner?.generationToken })
            assertEquals("only the owner may perform guarded delivery effects", 1, guardedSideEffects.get())
            assertEquals("only the owner may attempt a service start", 1, startAttempts.get())
            assertNotNull(
                shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            )
        } finally {
            release.countDown()
            executor.shutdownNow()
            executor.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun staleAutoStopCannotClearNewGenerationOrRunItsCleanup() {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val scheduler = AndroidAlarmScheduler(context)
        val oldOwner = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 20_002L,
                label = "Old generation",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now - 100L,
                generationToken = 200L
            )
        ).record ?: error("old generation must claim the slot")
        val oldTimeoutAt = now + 5L * 60_000L
        assertTrue(scheduler.scheduleAlarmAutoStop(oldOwner.alarmId, oldTimeoutAt, oldOwner.generationToken))
        assertNotNull(autoStopPendingIntent(oldOwner.alarmId, oldOwner.generationToken))
        assertTrue(
            ActiveAlarmStateStore.clearIfMatches(
                context, oldOwner.alarmId, oldOwner.generationToken, ActiveAlarmPhase.DISMISSED
            )
        )
        val newOwner = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = oldOwner.alarmId,
                label = "New generation",
                startedAtEpochMs = now + 1L,
                startedAtElapsedMs = elapsed + 1L,
                triggerEpochMs = now + 1L,
                generationToken = 201L
            )
        ).record ?: error("new generation must claim the released slot")
        val newTimeoutAt = now + 10L * 60_000L
        assertTrue(scheduler.scheduleAlarmAutoStop(newOwner.alarmId, newTimeoutAt, newOwner.generationToken))
        assertNotNull("new generation must own a distinct timeout PendingIntent",
            autoStopPendingIntent(newOwner.alarmId, newOwner.generationToken))

        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val newNotification = Notification.Builder(context, NotificationChannels.CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(newOwner.label)
            .build()
        val newTag = AlarmReceiver.notificationTag(newOwner.alarmId, newOwner.generationToken)
        notificationManager.notify(newTag, NotificationChannels.ALARM_NOTIFICATION_BASE_ID, newNotification)
        notificationManager.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID, newNotification)

        val staleAutoStop = ActiveAlarmStateStore.clearIfMatchesResult(
            context,
            oldOwner.alarmId,
            oldOwner.generationToken,
            ActiveAlarmPhase.AUTO_STOPPED,
            forceTransientTerminalOnFailure = true
        )
        assertEquals(ActiveAlarmClearResult.NOT_MATCHED, staleAutoStop)
        // Exercise cancellation identity independently: even if a delayed cleanup
        // path reaches this primitive, the old token must not match the new timeout.
        scheduler.cancelAlarmAutoStop(oldOwner.alarmId, oldOwner.generationToken)
        assertNull("old generation timeout should be canceled",
            autoStopPendingIntent(oldOwner.alarmId, oldOwner.generationToken))
        assertNotNull("stale timeout cancellation must preserve the new generation timeout",
            autoStopPendingIntent(newOwner.alarmId, newOwner.generationToken))
        var sharedNotificationCleanupRan = false
        assertFalse(
            ActiveAlarmStateStore.runIfNoRingingOwner(context) {
                sharedNotificationCleanupRan = true
                notificationManager.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            }
        )
        assertFalse(sharedNotificationCleanupRan)
        assertEquals(newOwner.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
        assertNotNull(shadowOf(notificationManager).getNotification(newTag, NotificationChannels.ALARM_NOTIFICATION_BASE_ID))
        assertNotNull("stale auto-stop replay must preserve the shared foreground notification",
            shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID))
        scheduler.cancelAlarmAutoStop(newOwner.alarmId, newOwner.generationToken)
    }

    @Test
    fun reloadedSnoozePreferencesSurviveBootCountChangeAndRejectPriorGenerationIntents() {
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        val originalTrigger = now - 100L
        val oldOwner = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 20_003L,
                label = "Snooze across reboot",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = originalTrigger,
                generationToken = 300L
            )
        ).record ?: error("initial generation must claim the slot")
        val exactDeadline = now + 7L * 60_000L
        var initiallyScheduledDeadline = 0L
        assertEquals(
            ActiveAlarmClearResult.PERSISTED,
            ActiveAlarmStateStore.snoozeIfMatches(
                context,
                oldOwner.alarmId,
                oldOwner.generationToken,
                exactDeadline,
                scheduleSnooze = { initiallyScheduledDeadline = exactDeadline; true },
                cancelSnooze = {}
            )
        )
        assertEquals(exactDeadline, initiallyScheduledDeadline)

        // Drop the injected preference reference and re-read committed preferences.
        // This exercises storage reconstruction; it does not kill the Robolectric process.
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 11)
        val reopened = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.SNOOZED, reopened.phase)
        assertEquals(oldOwner.alarmId, reopened.alarmId)
        assertEquals(oldOwner.generationToken, reopened.generationToken)
        assertEquals(exactDeadline, reopened.snoozeTriggerEpochMs)
        assertFalse(reopened.isRinging)

        var restoredScheduleDeadline = 0L
        assertTrue(
            ActiveAlarmStateStore.ensureSnoozeScheduled(
                context,
                reopened.alarmId,
                reopened.generationToken,
                reopened.snoozeTriggerEpochMs,
                scheduleSnooze = { restoredScheduleDeadline = reopened.snoozeTriggerEpochMs; true },
                cancelSnooze = {}
            )
        )
        assertEquals("boot restore must reuse the exact persisted deadline", exactDeadline, restoredScheduleDeadline)

        val staleScheduledFire = ActiveAlarmStateStore.claimRinging(
            context,
            reopened.copy(
                startedAtEpochMs = now + 1L,
                startedAtElapsedMs = elapsed + 1L,
                triggerEpochMs = originalTrigger,
                isSnooze = false,
                generationToken = reopened.generationToken + 1L
            )
        )
        assertEquals(
            "replaying the already-consumed original trigger must be rejected as a duplicate",
            ActiveAlarmClaimStatus.DUPLICATE,
            staleScheduledFire.status
        )
        assertEquals(ActiveAlarmPhase.SNOOZED, ActiveAlarmStateStore.read(context).phase)
        assertEquals(oldOwner.generationToken, ActiveAlarmStateStore.read(context).generationToken)
        assertEquals(
            ActiveAlarmClearResult.NOT_MATCHED,
            ActiveAlarmStateStore.clearIfMatchesResult(
                context,
                oldOwner.alarmId,
                oldOwner.generationToken,
                ActiveAlarmPhase.AUTO_STOPPED,
                forceTransientTerminalOnFailure = true
            )
        )

        val resumed = ActiveAlarmStateStore.claimRinging(
            context,
            reopened.copy(
                startedAtEpochMs = exactDeadline,
                startedAtElapsedMs = elapsed + 2L,
                triggerEpochMs = exactDeadline,
                isSnooze = true,
                bootCount = -1,
                generationToken = oldOwner.generationToken + 1L
            )
        ).record ?: error("only the exact persisted snooze occurrence may resume")
        assertEquals(ActiveAlarmPhase.RINGING, resumed.phase)
        assertEquals(oldOwner.generationToken + 1L, resumed.generationToken)
        assertEquals(11, resumed.bootCount)
        assertEquals(
            ActiveAlarmClearResult.NOT_MATCHED,
            ActiveAlarmStateStore.clearIfMatchesResult(
                context,
                resumed.alarmId,
                oldOwner.generationToken,
                ActiveAlarmPhase.AUTO_STOPPED,
                forceTransientTerminalOnFailure = true
            )
        )
        assertEquals(resumed.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
        assertNull(ActiveAlarmStateStore.read(context).lastError)
    }

    @Test
    fun schedulingNextRegularOccurrenceDoesNotCancelCurrentGenerationAutoStop() {
        val scheduler = AndroidAlarmScheduler(context)
        val alarmId = 20_013L
        val generationToken = 213L
        val now = System.currentTimeMillis()
        assertEquals(
            ActiveAlarmClaimStatus.CLAIMED,
            ActiveAlarmStateStore.claimRinging(
                context,
                ActiveAlarmRecord(
                    alarmId = alarmId,
                    label = "Currently ringing",
                    startedAtEpochMs = now,
                    startedAtElapsedMs = SystemClock.elapsedRealtime(),
                    triggerEpochMs = now - 1_000L,
                    generationToken = generationToken
                )
            ).status
        )
        val autoStopIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/auto-stop/$generationToken")
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
            putExtra(AlarmReceiver.EXTRA_IS_AUTO_STOP, true)
        }
        val requestCode = 70_000 + (alarmId % 9_000L).toInt()

        assertTrue(
            scheduler.scheduleAlarmAutoStop(
                alarmId,
                now + 10 * 60_000L,
                generationToken
            )
        )
        val beforeReschedule = PendingIntent.getBroadcast(
            context,
            requestCode,
            autoStopIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        assertNotNull("ringing generation must own an auto-stop PendingIntent", beforeReschedule)

        val nextAlarm = AlarmItem(
            id = alarmId,
            hour24 = 8,
            minute = 0,
            label = "Next occurrence",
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
        assertNotNull("regular occurrence should be scheduled", scheduler.scheduleAlarm(nextAlarm, now))

        val afterReschedule = PendingIntent.getBroadcast(
            context,
            requestCode,
            autoStopIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        assertNotNull(
            "scheduling the next regular occurrence must not cancel the active generation timeout",
            afterReschedule
        )

        scheduler.cancelAlarmAutoStop(alarmId, generationToken)
        scheduler.cancelAlarm(alarmId)
    }

    private fun autoStopPendingIntent(alarmId: Long, generationToken: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/auto-stop/$generationToken")
        }
        return PendingIntent.getBroadcast(
            context,
            70_000 + (alarmId % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
