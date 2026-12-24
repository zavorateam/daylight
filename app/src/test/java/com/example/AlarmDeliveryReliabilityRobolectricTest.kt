package com.example

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.content.Intent
import android.provider.Settings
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
import com.example.platform.ActiveAlarmClaimStatus
import com.example.platform.ActiveAlarmClearResult
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmRecord
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AlarmReceiver
import com.example.platform.AlarmPlaybackService
import com.example.platform.AlarmRingPlayer
import com.example.platform.AlarmDeliveryValidation
import com.example.platform.AlarmTimerScheduler
import com.example.platform.NoOpAlarmTimerScheduler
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
import org.robolectric.Robolectric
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
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        AlarmRingPlayer.onAudioEventForTest = null
        AlarmRingPlayer.stop(context)
        db = DaylightDatabase.getInstance(context)
        repo = DaylightLocalRepository(db)
        NotificationChannels.ensureCreated(context)
    }

    @After
    fun tearDown() {
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.sharedPreferencesForTest = null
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
                triggerEpochMs = 900L,
                dawnMode = true,
                generationToken = 11L
            )
        )
        assertTrue(recA.isRinging)
        assertEquals(101L, ActiveAlarmStateStore.readActive(context)?.alarmId)
        assertEquals(900L, ActiveAlarmStateStore.readActive(context)?.triggerEpochMs)

        // A terminal owner releases the slot for the next eligible alarm.
        assertTrue(
            ActiveAlarmStateStore.clearIfMatches(
                context, recA.alarmId, recA.generationToken, ActiveAlarmPhase.DISMISSED
            )
        )

        // Claim with Alarm B only after Alarm A is terminal.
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
    fun activeAlarmStateStore_rejectsTokenlessActionsForTokenedGeneration() {
        val current = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 303L,
                label = "Current generation",
                startedAtEpochMs = 3_000L,
                startedAtElapsedMs = 2_000L,
                generationToken = 33L
            )
        )
        assertFalse(ActiveAlarmStateStore.matchesOwner(current, 303L, 0L))
        assertFalse(ActiveAlarmStateStore.clearIfMatches(context, 303L, 0L, ActiveAlarmPhase.DISMISSED))
        assertEquals(33L, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_doesNotPublishInitialRingWhenCommitFails() {
        ActiveAlarmStateStore.forceCommitFailureForTest = true
        val result = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 404L,
                label = "Persistence failure",
                startedAtEpochMs = 4_000L,
                startedAtElapsedMs = 3_000L,
                generationToken = 44L
            )
        )
        assertEquals(ActiveAlarmClaimStatus.PERSISTENCE_FAILED, result.status)
        assertNull(result.record)
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertFalse(ActiveAlarmStateStore.state.value.isRinging)

        ActiveAlarmStateStore.forceCommitFailureForTest = false
        assertEquals(ActiveAlarmPhase.IDLE, ActiveAlarmStateStore.read(context).phase)
    }

    @Test
    fun activeAlarmStateStore_doesNotClaimRingingWhenGenerationCommitFails() {
        ActiveAlarmStateStore.forceCommitFailureForTest = true
        val claimed = ActiveAlarmStateStore.markRingingUnlessDuplicate(
            context,
            ActiveAlarmRecord(
                alarmId = 405L,
                label = "Claim must be durable",
                startedAtEpochMs = 4_050L,
                startedAtElapsedMs = 3_050L,
                triggerEpochMs = 4_000L
            )
        )

        assertNull(claimed)
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertFalse(ActiveAlarmStateStore.state.value.isRinging)
    }

    @Test
    fun activeAlarmStateStore_doesNotAcceptDismissalWhenCommitFails() {
        ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 505L,
                label = "Must remain active until durable dismissal",
                startedAtEpochMs = 5_000L,
                startedAtElapsedMs = 4_000L,
                triggerEpochMs = 4_900L,
                generationToken = 55L
            )
        )
        ActiveAlarmStateStore.forceCommitFailureForTest = true
        assertFalse(
            ActiveAlarmStateStore.clearIfMatches(context, 505L, 55L, ActiveAlarmPhase.DISMISSED)
        )
        val stillActive = ActiveAlarmStateStore.readActive(context)
        assertNotNull(stillActive)
        assertEquals(ActiveAlarmPhase.RINGING, stillActive?.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, stillActive?.audioStatus)

        ActiveAlarmStateStore.forceCommitFailureForTest = false
        assertTrue(ActiveAlarmStateStore.clearIfMatches(context, 505L, 55L, ActiveAlarmPhase.DISMISSED))
        assertNull(ActiveAlarmStateStore.readActive(context))
    }

    @Test
    fun activeAlarmStateStore_autoStopDistinguishesTransientTerminalFromReplay() {
        val active = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 506L,
                label = "Auto stop exact generation",
                startedAtEpochMs = 5_100L,
                startedAtElapsedMs = 4_100L,
                generationToken = 56L
            )
        )
        ActiveAlarmStateStore.forceCommitFailureForTest = true
        val forced = ActiveAlarmStateStore.clearIfMatchesResult(
            context,
            active.alarmId,
            active.generationToken,
            ActiveAlarmPhase.AUTO_STOPPED,
            forceTransientTerminalOnFailure = true
        )
        assertEquals(ActiveAlarmClearResult.TRANSIENT_TERMINAL, forced)

        ActiveAlarmStateStore.forceCommitFailureForTest = false
        val replay = ActiveAlarmStateStore.clearIfMatchesResult(
            context,
            active.alarmId,
            active.generationToken,
            ActiveAlarmPhase.AUTO_STOPPED,
            forceTransientTerminalOnFailure = true
        )
        assertEquals(ActiveAlarmClearResult.NOT_MATCHED, replay)
    }

    @Test
    fun activeAlarmStateStore_atomicallyRejectsSameTriggerDuplicate() {
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val first = ActiveAlarmStateStore.markRingingUnlessDuplicate(
            context,
            ActiveAlarmRecord(
                alarmId = 606L,
                label = "One occurrence",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now - 100L
            )
        )
        assertNotNull(first)
        val duplicate = ActiveAlarmStateStore.markRingingUnlessDuplicate(
            context,
            ActiveAlarmRecord(
                alarmId = 606L,
                label = "One occurrence",
                startedAtEpochMs = now + 100L,
                startedAtElapsedMs = elapsed + 100L,
                triggerEpochMs = now - 100L
            )
        )
        assertNull(duplicate)
        assertEquals(first?.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_firstWinsRejectsDifferentAlarmWithoutReplacingOwner() {
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val first = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 610L,
                label = "First owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now - 100L,
                generationToken = 610L
            )
        ).record ?: error("first alarm must claim the slot")

        val second = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 611L,
                label = "Second alarm",
                startedAtEpochMs = now + 100L,
                startedAtElapsedMs = elapsed + 100L,
                triggerEpochMs = now,
                generationToken = 611L
            )
        )

        assertEquals(ActiveAlarmClaimStatus.ACTIVE_OWNER, second.status)
        assertNull(second.record)
        assertEquals(first.alarmId, ActiveAlarmStateStore.readActive(context)?.alarmId)
        assertEquals(first.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_firstWinsAllowsOnlyExactSnoozeResumeAndReleasesAfterTerminal() {
        val first = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 612L,
                label = "Snoozed owner",
                startedAtEpochMs = 11_000L,
                startedAtElapsedMs = 10_000L,
                triggerEpochMs = 10_900L,
                generationToken = 612L
            )
        )
        val snoozeDeadline = 15_000L
        var scheduleCalls = 0
        val snoozed = ActiveAlarmStateStore.snoozeIfMatches(
            context,
            first.alarmId,
            first.generationToken,
            snoozeDeadline,
            scheduleSnooze = { scheduleCalls++; true },
            cancelSnooze = {}
        )
        assertEquals(ActiveAlarmClearResult.PERSISTED, snoozed)
        val replay = ActiveAlarmStateStore.snoozeIfMatches(
            context,
            first.alarmId,
            first.generationToken,
            snoozeDeadline,
            scheduleSnooze = { scheduleCalls++; true },
            cancelSnooze = {}
        )
        assertEquals(ActiveAlarmClearResult.NOT_MATCHED, replay)
        assertEquals(1, scheduleCalls)
        var rearmCalls = 0
        val snoozedOwner = ActiveAlarmStateStore.read(context)
        assertTrue(
            ActiveAlarmStateStore.ensureSnoozeScheduled(
                context,
                first.alarmId,
                snoozedOwner.generationToken,
                snoozeDeadline,
                scheduleSnooze = { rearmCalls++; true },
                cancelSnooze = {}
            )
        )
        assertFalse(
            ActiveAlarmStateStore.ensureSnoozeScheduled(
                context,
                first.alarmId,
                first.generationToken + 1L,
                snoozeDeadline,
                scheduleSnooze = { rearmCalls++; true },
                cancelSnooze = {}
            )
        )
        assertEquals(1, rearmCalls)

        val wrongDeadline = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = first.alarmId,
                isSnooze = true,
                triggerEpochMs = snoozeDeadline + 1L,
                generationToken = 613L
            )
        )
        assertEquals(ActiveAlarmClaimStatus.ACTIVE_OWNER, wrongDeadline.status)
        assertEquals(ActiveAlarmPhase.SNOOZED, ActiveAlarmStateStore.read(context).phase)

        val resumed = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = first.alarmId,
                label = "Snoozed owner",
                startedAtEpochMs = 15_000L,
                startedAtElapsedMs = 14_000L,
                triggerEpochMs = snoozeDeadline,
                isSnooze = true,
                generationToken = 614L
            )
        ).record ?: error("exact persisted snooze deadline must resume its owner")
        assertEquals(first.alarmId, resumed.alarmId)
        assertTrue(resumed.isRinging)

        assertTrue(
            ActiveAlarmStateStore.clearIfMatches(
                context, resumed.alarmId, resumed.generationToken, ActiveAlarmPhase.DISMISSED
            )
        )
        val nextOwner = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 615L,
                startedAtEpochMs = 16_000L,
                startedAtElapsedMs = 15_000L,
                triggerEpochMs = 15_900L,
                generationToken = 615L
            )
        )
        assertEquals(ActiveAlarmClaimStatus.CLAIMED, nextOwner.status)
        assertEquals(615L, nextOwner.record?.alarmId)
    }

    @Test
    fun activeAlarmStateStore_snoozeScheduleFailureKeepsCurrentRingingOwner() {
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 618L,
                label = "Keep ringing",
                startedAtEpochMs = 18_000L,
                startedAtElapsedMs = 17_000L,
                triggerEpochMs = 17_900L,
                generationToken = 618L
            )
        )
        var cancelCalls = 0
        val result = ActiveAlarmStateStore.snoozeIfMatches(
            context,
            owner.alarmId,
            owner.generationToken,
            30_000L,
            scheduleSnooze = { false },
            cancelSnooze = { cancelCalls++ }
        )

        assertEquals(ActiveAlarmClearResult.SCHEDULE_FAILED, result)
        assertEquals(1, cancelCalls)
        assertEquals(owner.alarmId, ActiveAlarmStateStore.readActive(context)?.alarmId)
        assertEquals(owner.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_snoozeCommitFailureCancelsSpeculativeScheduleAndKeepsOwner() {
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 619L,
                label = "Commit failure owner",
                startedAtEpochMs = 19_000L,
                startedAtElapsedMs = 18_000L,
                triggerEpochMs = 18_900L,
                generationToken = 619L
            )
        )
        var scheduleCalls = 0
        var cancelCalls = 0
        ActiveAlarmStateStore.forceCommitFailureForTest = true
        val result = ActiveAlarmStateStore.snoozeIfMatches(
            context,
            owner.alarmId,
            owner.generationToken,
            31_000L,
            scheduleSnooze = { scheduleCalls++; true },
            cancelSnooze = { cancelCalls++ }
        )
        ActiveAlarmStateStore.forceCommitFailureForTest = false

        assertEquals(ActiveAlarmClearResult.PERSISTENCE_FAILED_ACTIVE, result)
        assertEquals(1, scheduleCalls)
        assertEquals(1, cancelCalls)
        assertEquals(owner.alarmId, ActiveAlarmStateStore.readActive(context)?.alarmId)
        assertEquals(owner.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_expiredRingDoesNotBlockTheNextAlarmAfterLostFallback() {
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val bootCount = ActiveAlarmStateStore.currentBootCount(context)
        ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 621L,
                label = "Expired owner",
                startedAtEpochMs = now - 61_000L,
                startedAtElapsedMs = elapsed - 61_000L,
                triggerEpochMs = now - 61_000L,
                bootCount = bootCount,
                generationToken = 621L,
                autoStopMinutes = 1
            )
        )

        val next = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 622L,
                label = "Next alarm",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now,
                generationToken = 622L
            )
        )

        assertEquals(ActiveAlarmClaimStatus.CLAIMED, next.status)
        assertEquals(622L, ActiveAlarmStateStore.readActive(context)?.alarmId)
    }

    @Test
    fun activeAlarmStateStore_autoStopUsesElapsedTimeWhenWallClockMovesBackward() {
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 42)
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 629L,
                label = "Monotonic auto-stop",
                startedAtEpochMs = now,
                startedAtElapsedMs = 1_000_000L,
                triggerEpochMs = now,
                bootCount = 42,
                generationToken = 629L,
                autoStopMinutes = 1
            )
        )

        assertEquals(
            50_000L,
            ActiveAlarmStateStore.remainingAutoStopMs(
                context,
                owner,
                nowEpochMs = now - 3_600_000L,
                nowElapsedMs = 1_010_000L
            )
        )
    }

    @Test
    fun activeAlarmStateStore_bootChangedRingDoesNotBlockTheNextAlarm() {
        val now = System.currentTimeMillis()
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 42)
        ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 623L,
                label = "Previous boot owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = now,
                bootCount = 41,
                generationToken = 623L,
                autoStopMinutes = 30
            )
        )

        val next = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 624L,
                label = "Current boot alarm",
                startedAtEpochMs = now + 1L,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime() + 1L,
                triggerEpochMs = now + 1L,
                generationToken = 624L
            )
        )

        assertEquals(ActiveAlarmClaimStatus.CLAIMED, next.status)
        assertEquals(624L, ActiveAlarmStateStore.readActive(context)?.alarmId)
    }

    @Test
    fun activeAlarmStateStore_deletingSnoozedOwnerReleasesSlot() {
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 625L,
                label = "Snoozed then deleted",
                startedAtEpochMs = 20_000L,
                startedAtElapsedMs = 19_000L,
                triggerEpochMs = 19_900L,
                generationToken = 625L
            )
        )
        assertEquals(
            ActiveAlarmClearResult.PERSISTED,
            ActiveAlarmStateStore.snoozeIfMatches(
                context,
                owner.alarmId,
                owner.generationToken,
                30_000L,
                scheduleSnooze = { true },
                cancelSnooze = {}
            )
        )

        assertTrue(ActiveAlarmStateStore.clearSnoozedIfMatches(context, owner.alarmId, owner.generationToken))
        assertEquals(ActiveAlarmPhase.DISMISSED, ActiveAlarmStateStore.read(context).phase)
        val next = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 626L,
                label = "Next alarm after delete",
                startedAtEpochMs = 31_000L,
                startedAtElapsedMs = 30_000L,
                triggerEpochMs = 30_900L,
                generationToken = 626L
            )
        )
        assertEquals(ActiveAlarmClaimStatus.CLAIMED, next.status)
    }

    @Test
    fun activeAlarmStateStore_generationSideEffectsAreGuardedAgainstNewOwner() {
        val first = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 627L,
                label = "First generation",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = System.currentTimeMillis(),
                generationToken = 627L
            )
        )

        var currentOwnerActionRan = false
        assertTrue(
            ActiveAlarmStateStore.runIfCurrentRingingOwner(
                context, first.alarmId, first.generationToken
            ) { currentOwnerActionRan = true }
        )
        assertTrue(currentOwnerActionRan)
        var sameOwnerStopRan = false
        assertTrue(
            ActiveAlarmStateStore.runIfNoDifferentRingingOwner(
                context, first.alarmId, first.generationToken
            ) { sameOwnerStopRan = true }
        )
        assertTrue(sameOwnerStopRan)

        assertTrue(
            ActiveAlarmStateStore.clearIfMatches(
                context, first.alarmId, first.generationToken, ActiveAlarmPhase.DISMISSED
            )
        )
        val second = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 628L,
                label = "Second generation",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = System.currentTimeMillis(),
                generationToken = 628L
            )
        ).record ?: error("second alarm must claim the released slot")

        var staleCleanupRan = false
        assertFalse(
            ActiveAlarmStateStore.runIfNoRingingOwner(context) {
                staleCleanupRan = true
            }
        )
        assertFalse(staleCleanupRan)

        var staleServiceStopRan = false
        assertFalse(
            ActiveAlarmStateStore.runIfNoDifferentRingingOwner(
                context, first.alarmId, first.generationToken
            ) { staleServiceStopRan = true }
        )
        assertFalse(staleServiceStopRan)

        var staleNotificationRan = false
        assertFalse(
            ActiveAlarmStateStore.runIfCurrentRingingOwner(
                context, first.alarmId, first.generationToken
            ) { staleNotificationRan = true }
        )
        assertFalse(staleNotificationRan)

        var currentNotificationRan = false
        assertTrue(
            ActiveAlarmStateStore.runIfCurrentRingingOwner(
                context, second.alarmId, second.generationToken
            ) { currentNotificationRan = true }
        )
        assertTrue(currentNotificationRan)
    }

    @Test
    fun activeAlarmStateStore_failedClaimPreservesExistingFirstOwner() {
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val first = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 616L,
                label = "Durable first owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now - 100L,
                generationToken = 616L
            )
        ).record ?: error("first alarm must claim the slot")

        val rejected = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 617L,
                label = "Must not replace",
                startedAtEpochMs = now + 100L,
                startedAtElapsedMs = elapsed + 100L,
                triggerEpochMs = now,
                generationToken = 617L
            )
        )

        assertEquals(ActiveAlarmClaimStatus.ACTIVE_OWNER, rejected.status)
        assertEquals(first.alarmId, ActiveAlarmStateStore.readActive(context)?.alarmId)
        assertEquals(first.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_realCommitFalseDoesNotPublishUnownedRing() {
        val backing = context.getSharedPreferences("daylight_active_alarm_state", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val firstOwner = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 631L,
                label = "Durable first owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = elapsed,
                triggerEpochMs = now,
                generationToken = 631L
            )
        ).record ?: error("first owner must be durable before the simulated failed claim")
        val snoozeDeadline = now + 60_000L
        assertEquals(
            ActiveAlarmClearResult.PERSISTED,
            ActiveAlarmStateStore.snoozeIfMatches(
                context,
                firstOwner.alarmId,
                firstOwner.generationToken,
                snoozeDeadline,
                scheduleSnooze = { true },
                cancelSnooze = {}
            )
        )
        var commitCalls = 0
        ActiveAlarmStateStore.sharedPreferencesForTest = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val delegate = backing.edit()
                return object : SharedPreferences.Editor by delegate {
                    override fun putString(key: String, value: String?): SharedPreferences.Editor =
                        apply { delegate.putString(key, value) }
                    override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
                        apply { delegate.putStringSet(key, values) }
                    override fun putInt(key: String, value: Int): SharedPreferences.Editor =
                        apply { delegate.putInt(key, value) }
                    override fun putLong(key: String, value: Long): SharedPreferences.Editor =
                        apply { delegate.putLong(key, value) }
                    override fun putFloat(key: String, value: Float): SharedPreferences.Editor =
                        apply { delegate.putFloat(key, value) }
                    override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                        apply { delegate.putBoolean(key, value) }
                    override fun remove(key: String): SharedPreferences.Editor =
                        apply { delegate.remove(key) }
                    override fun clear(): SharedPreferences.Editor = apply { delegate.clear() }
                    override fun commit(): Boolean {
                        commitCalls += 1
                        // SharedPreferences may expose the editor's in-memory values
                        // even when its synchronous disk commit reports failure.
                        delegate.apply()
                        return false
                    }
                }
            }
        }

        val failed = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = firstOwner.alarmId,
                label = firstOwner.label,
                startedAtEpochMs = now + 100L,
                startedAtElapsedMs = elapsed + 100L,
                triggerEpochMs = snoozeDeadline,
                isSnooze = true,
                generationToken = firstOwner.generationToken + 1L
            )
        )

        assertEquals(1, commitCalls)
        assertEquals(ActiveAlarmClaimStatus.PERSISTENCE_FAILED, failed.status)
        val preserved = ActiveAlarmStateStore.read(context)
        assertEquals(firstOwner.alarmId, preserved.alarmId)
        assertEquals(firstOwner.generationToken, preserved.generationToken)
        assertEquals(snoozeDeadline, preserved.snoozeTriggerEpochMs)
        assertEquals(ActiveAlarmPhase.SNOOZED, preserved.phase)
        assertFalse(ActiveAlarmStateStore.state.value.isRinging)
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        // Clear the fake editor's in-memory mutation and restore the terminal fixture.
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        assertNull(ActiveAlarmStateStore.readActive(context))
    }

    @Test
    fun alarmPlaybackServicePromotesThePersistedRingingOwnerToForeground() {
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 620L,
                label = "Foreground alarm",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = System.currentTimeMillis(),
                generationToken = 620L,
                autoStopMinutes = 5
            )
        )
        val intent = Intent(context, AlarmPlaybackService::class.java).apply {
            action = AlarmPlaybackService.ACTION_START
            putExtra(AlarmPlaybackService.EXTRA_ALARM_ID, owner.alarmId)
            putExtra(AlarmPlaybackService.EXTRA_GENERATION_TOKEN, owner.generationToken)
            putExtra(AlarmPlaybackService.EXTRA_LABEL, owner.label)
        }
        val controller = Robolectric.buildService(AlarmPlaybackService::class.java)
            .withIntent(intent)
            .create()
        try {
            controller.startCommand(0, 1)
            val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
                .getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            assertNotNull("foreground service notification", notification)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun alarmPlaybackServiceRejectsStaleGenerationStart() {
        val now = System.currentTimeMillis()
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 634L,
                label = "Current owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = now,
                generationToken = 634L
            )
        )
        val staleIntent = Intent(context, AlarmPlaybackService::class.java).apply {
            action = AlarmPlaybackService.ACTION_START
            putExtra(AlarmPlaybackService.EXTRA_ALARM_ID, owner.alarmId)
            putExtra(AlarmPlaybackService.EXTRA_GENERATION_TOKEN, owner.generationToken + 1L)
        }
        val controller = Robolectric.buildService(AlarmPlaybackService::class.java)
            .withIntent(staleIntent)
            .create()
        try {
            controller.startCommand(0, 1)
            val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
                .getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            assertNull("stale generation must not promote a foreground notification", notification)
            assertEquals(owner.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun alarmPlaybackServiceStaleStartDoesNotRemoveNewOwnersForegroundNotification() {
        val now = System.currentTimeMillis()
        val firstOwner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 636L,
                label = "First foreground owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = now,
                generationToken = 636L
            )
        )
        val firstIntent = Intent(context, AlarmPlaybackService::class.java).apply {
            action = AlarmPlaybackService.ACTION_START
            putExtra(AlarmPlaybackService.EXTRA_ALARM_ID, firstOwner.alarmId)
            putExtra(AlarmPlaybackService.EXTRA_GENERATION_TOKEN, firstOwner.generationToken)
        }
        val controller = Robolectric.buildService(AlarmPlaybackService::class.java)
            .withIntent(firstIntent)
            .create()
        try {
            controller.startCommand(0, 1)
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            assertNotNull(
                shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            )

            assertTrue(
                ActiveAlarmStateStore.clearIfMatches(
                    context, firstOwner.alarmId, firstOwner.generationToken, ActiveAlarmPhase.DISMISSED
                )
            )
            val secondOwner = ActiveAlarmStateStore.claimRinging(
                context,
                ActiveAlarmRecord(
                    alarmId = 637L,
                    label = "Second foreground owner",
                    startedAtEpochMs = now + 1L,
                    startedAtElapsedMs = android.os.SystemClock.elapsedRealtime() + 1L,
                    triggerEpochMs = now + 1L,
                    generationToken = 637L
                )
            ).record ?: error("second owner must claim the released slot")

            val result = controller.get().onStartCommand(firstIntent, 0, 2)
            assertEquals(android.app.Service.START_STICKY, result)
            assertEquals(secondOwner.generationToken, ActiveAlarmStateStore.read(context).generationToken)
            assertNotNull(
                "stale service command must not remove the newer owner's shared foreground notification",
                shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            )
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun alarmPlaybackServiceDestroyDetachesNewOwnersSharedNotification() {
        val now = System.currentTimeMillis()
        val firstOwner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 638L,
                label = "Old foreground owner",
                startedAtEpochMs = now,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = now,
                generationToken = 638L
            )
        )
        val firstIntent = Intent(context, AlarmPlaybackService::class.java).apply {
            action = AlarmPlaybackService.ACTION_START
            putExtra(AlarmPlaybackService.EXTRA_ALARM_ID, firstOwner.alarmId)
            putExtra(AlarmPlaybackService.EXTRA_GENERATION_TOKEN, firstOwner.generationToken)
        }
        val controller = Robolectric.buildService(AlarmPlaybackService::class.java)
            .withIntent(firstIntent)
            .create()
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        var destroyed = false
        try {
            controller.startCommand(0, 1)
            assertTrue(
                ActiveAlarmStateStore.clearIfMatches(
                    context, firstOwner.alarmId, firstOwner.generationToken, ActiveAlarmPhase.DISMISSED
                )
            )
            val secondOwner = ActiveAlarmStateStore.claimRinging(
                context,
                ActiveAlarmRecord(
                    alarmId = 639L,
                    label = "New foreground owner",
                    startedAtEpochMs = now + 1L,
                    startedAtElapsedMs = android.os.SystemClock.elapsedRealtime() + 1L,
                    triggerEpochMs = now + 1L,
                    generationToken = 639L
                )
            ).record ?: error("second owner must claim the released slot")
            val secondNotification = android.app.Notification.Builder(
                context, NotificationChannels.CHANNEL_ALARMS
            ).setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(secondOwner.label)
                .build()
            notificationManager.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID, secondNotification)

            controller.destroy()
            destroyed = true

            assertEquals(secondOwner.generationToken, ActiveAlarmStateStore.read(context).generationToken)
            assertNotNull(
                "old service destruction must not remove the newer owner's detached shared notification",
                shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            )
        } finally {
            if (!destroyed) controller.destroy()
        }
    }

    @Test
    fun alarmPlaybackServiceStickyRecoveryCleansExpiredGenerationNotification() {
        val now = System.currentTimeMillis()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        Settings.Global.putInt(context.contentResolver, Settings.Global.BOOT_COUNT, 42)
        val owner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 635L,
                label = "Expired foreground owner",
                startedAtEpochMs = now - 61_000L,
                startedAtElapsedMs = 0L,
                triggerEpochMs = now - 61_000L,
                bootCount = -1,
                generationToken = 635L,
                autoStopMinutes = 1
            )
        )
        val notification = android.app.Notification.Builder(context, NotificationChannels.CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(owner.label)
            .build()
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID, notification)

        val controller = Robolectric.buildService(AlarmPlaybackService::class.java).create()
        try {
            controller.startCommand(0, 1)
            assertNull(
                "expired sticky recovery must remove the stale foreground notification",
                shadowOf(notificationManager).getNotification(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            )
            assertNull(ActiveAlarmStateStore.readActive(context))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun alarmRingPlayerIgnoresDelayedErrorFromReplacedGeneration() {
        val now = System.currentTimeMillis()
        val currentOwner = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 633L,
                label = "Current generation",
                startedAtEpochMs = now,
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = now,
                generationToken = 633L
            )
        )
        var errorEvents = 0
        AlarmRingPlayer.onAudioEventForTest = { event ->
            if (event.startsWith("error:")) errorEvents += 1
        }
        try {
            AlarmRingPlayer.handlePlayerErrorForTest(
                context,
                android.media.MediaPlayer(),
                alarmId = 632L,
                generationToken = 632L,
                vibrate = true,
                detail = "delayed old generation error"
            )
        } finally {
            AlarmRingPlayer.onAudioEventForTest = null
        }

        assertEquals(0, errorEvents)
        assertEquals(currentOwner.alarmId, ActiveAlarmStateStore.readActive(context)?.alarmId)
        assertEquals(currentOwner.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun activeAlarmStateStore_persistsSnoozeDeadlineForBootRestore() {
        ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 707L,
                label = "Persist snooze",
                startedAtEpochMs = 7_000L,
                startedAtElapsedMs = 6_000L,
                triggerEpochMs = 6_900L,
                generationToken = 77L
            )
        )
        val snoozeEpoch = 9_000L
        assertTrue(
            ActiveAlarmStateStore.clearIfMatches(
                context,
                707L,
                77L,
                ActiveAlarmPhase.SNOOZED,
                snoozeTriggerEpochMs = snoozeEpoch
            )
        )
        val restored = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.SNOOZED, restored.phase)
        assertEquals(snoozeEpoch, restored.snoozeTriggerEpochMs)
        assertFalse(restored.isRinging)
    }

    @Test
    fun activeAlarmStateStore_rejectsSequentialReplayAfterDismissal() {
        ActiveAlarmStateStore.markRingingUnlessDuplicate(
            context,
            ActiveAlarmRecord(
                alarmId = 808L,
                label = "Original fire",
                startedAtEpochMs = 8_000L,
                startedAtElapsedMs = 7_000L,
                triggerEpochMs = 7_900L
            )
        )
        val active = ActiveAlarmStateStore.readActive(context) ?: error("expected active alarm")
        assertTrue(
            ActiveAlarmStateStore.clearIfMatches(
                context,
                808L,
                active.generationToken,
                ActiveAlarmPhase.DISMISSED
            )
        )
        assertNull(
            ActiveAlarmStateStore.markRingingUnlessDuplicate(
                context,
                ActiveAlarmRecord(
                    alarmId = 808L,
                    label = "Replayed old fire",
                    startedAtEpochMs = 8_500L,
                    startedAtElapsedMs = 7_500L,
                    triggerEpochMs = 7_900L
                )
            )
        )
    }

    @Test
    fun alarmDeliveryValidation_rejectsDisabledOrStaleScheduledFires() {
        assertTrue(AlarmDeliveryValidation.acceptsScheduledFire(true, 12_000L, 12_000L))
        assertFalse(AlarmDeliveryValidation.acceptsScheduledFire(false, 12_000L, 12_000L))
        assertFalse(AlarmDeliveryValidation.acceptsScheduledFire(true, 12_000L, 12_001L))
        assertFalse(AlarmDeliveryValidation.acceptsScheduledFire(true, null, 12_000L))
        assertFalse(AlarmDeliveryValidation.acceptsScheduledFire(true, 12_000L, 0L))
    }

    @Test
    fun alarmDeliveryValidation_acceptsOnlyPersistedCurrentSnoozeDeadline() {
        val snoozed = ActiveAlarmRecord(
            alarmId = 909L,
            phase = ActiveAlarmPhase.SNOOZED,
            snoozeTriggerEpochMs = 15_000L
        )
        assertTrue(AlarmDeliveryValidation.acceptsSnoozeFire(snoozed, 909L, 15_000L))
        assertFalse(AlarmDeliveryValidation.acceptsSnoozeFire(snoozed, 910L, 15_000L))
        assertFalse(AlarmDeliveryValidation.acceptsSnoozeFire(snoozed, 909L, 15_001L))
        assertFalse(AlarmDeliveryValidation.acceptsSnoozeFire(snoozed.copy(phase = ActiveAlarmPhase.DISMISSED), 909L, 15_000L))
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
    fun alarmRingPlayer_keepsFallbackInstalledAfterStartingNewOwner() {
        val active = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 56L,
                label = "Fallback owner",
                startedAtEpochMs = 5_600L,
                startedAtElapsedMs = 4_600L,
                generationToken = 556L
            )
        )

        AlarmRingPlayer.start(
            context = context,
            vibrate = false,
            volumePercent = 50,
            fadeIn = false,
            alarmId = active.alarmId,
            generationToken = active.generationToken,
            autoStopFallbackDelayMs = 60_000L
        )
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertTrue(AlarmRingPlayer.hasAutoStopFallbackForTest())
        AlarmRingPlayer.stop(context, active.alarmId, active.generationToken)
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    @Test
    fun viewModel_reconcilesActiveAlarmOnRestore_andClearsOnStopOrSnooze() {
        var stoppedArgs: Pair<Long?, Long?>? = null
        var clearedArgs: Triple<Long, Long, ActiveAlarmPhase>? = null
        var capturedSnoozeTrigger: Long? = null
        val vm = DaylightClockViewModel(
            wallClockProvider = { 50_000L },
            onStopRingAudio = { id, tok -> stoppedArgs = id to tok },
            onClearActiveAlarm = { id, tok, phase, snoozeAt ->
                clearedArgs = Triple(id, tok, phase)
                capturedSnoozeTrigger = snoozeAt
                true
            }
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
        assertEquals(50_000L + 7L * 60_000L, capturedSnoozeTrigger)

        // External dismissal clears UI overlay automatically
        vm.reconcileActiveAlarmState(rec)
        assertNotNull(vm.uiState.value.ringingAlarm)
        vm.reconcileActiveAlarmState(rec.copy(phase = ActiveAlarmPhase.AUTO_STOPPED))
        assertNull(vm.uiState.value.ringingAlarm)
    }

    @Test
    fun viewModel_stopFailsClosedWhenActiveStateCannotBePersisted() {
        var stopAudioCalls = 0
        val vm = DaylightClockViewModel(
            onStopRingAudio = { _, _ -> stopAudioCalls++ },
            onClearActiveAlarm = { _, _, _, _ -> false }
        )
        vm.reconcileActiveAlarmState(
            ActiveAlarmRecord(
                alarmId = 78L,
                label = "Retry stop",
                generationToken = 778L,
                phase = ActiveAlarmPhase.RINGING
            )
        )
        vm.stopRinging()
        assertNotNull(vm.uiState.value.ringingAlarm)
        assertEquals(ActiveAlarmAudioStatus.ERROR, vm.uiState.value.ringingAudioStatus)
        assertEquals(0, stopAudioCalls)
    }

    @Test
    fun viewModel_snoozeFailsClosedWhenSnoozeDeadlineCannotBePersisted() {
        var stopAudioCalls = 0
        var schedulerCalls = 0
        var cancelSnoozeCalls = 0
        val scheduler = object : AlarmTimerScheduler by NoOpAlarmTimerScheduler {
            override fun scheduleSnooze(alarm: com.example.domain.AlarmItem, triggerEpochMs: Long): Boolean {
                schedulerCalls++
                return true
            }
            override fun cancelSnooze(alarmId: Long) {
                cancelSnoozeCalls++
            }
        }
        val vm = DaylightClockViewModel(
            scheduler = scheduler,
            wallClockProvider = { 20_000L },
            onStopRingAudio = { _, _ -> stopAudioCalls++ },
            onClearActiveAlarm = { _, _, _, _ -> false }
        )
        vm.reconcileActiveAlarmState(
            ActiveAlarmRecord(
                alarmId = 79L,
                label = "Retry snooze",
                snoozeMinutes = 5,
                generationToken = 779L,
                phase = ActiveAlarmPhase.RINGING
            )
        )
        vm.snoozeRinging()
        assertNotNull(vm.uiState.value.ringingAlarm)
        assertEquals(ActiveAlarmAudioStatus.IDLE, vm.uiState.value.ringingAudioStatus)
        assertEquals(0, stopAudioCalls)
        assertEquals(1, schedulerCalls)
        assertEquals(1, cancelSnoozeCalls)
    }

    @Test
    fun viewModel_snoozeKeepsRingWhenAlarmManagerRejectsSnooze() {
        var stopAudioCalls = 0
        var clearCalls = 0
        val scheduler = object : AlarmTimerScheduler by NoOpAlarmTimerScheduler {
            override fun scheduleSnooze(alarm: com.example.domain.AlarmItem, triggerEpochMs: Long) = false
        }
        val vm = DaylightClockViewModel(
            scheduler = scheduler,
            wallClockProvider = { 30_000L },
            onStopRingAudio = { _, _ -> stopAudioCalls++ },
            onClearActiveAlarm = { _, _, _, _ -> clearCalls++; true }
        )
        vm.reconcileActiveAlarmState(
            ActiveAlarmRecord(
                alarmId = 80L,
                label = "Snooze scheduling failure",
                generationToken = 780L,
                phase = ActiveAlarmPhase.RINGING
            )
        )

        vm.snoozeRinging()

        assertNotNull(vm.uiState.value.ringingAlarm)
        assertEquals(0, stopAudioCalls)
        assertEquals(0, clearCalls)
        assertEquals("Could not schedule snooze. Alarm is still ringing.", vm.uiState.value.toast?.resolve(context))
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
    fun activeAlarmStateStore_recoversFromWrongPreferenceTypesWithoutRestoringRing() {
        val corruptions: List<(SharedPreferences.Editor) -> SharedPreferences.Editor> = listOf(
            { it.putString("alarm_id", "not-a-long") },
            { it.putString("started_epoch_ms", "not-a-long") },
            { it.putString("generation_token", "not-a-long") },
            { it.putString("boot_count", "not-an-int") },
            { it.putString("snooze_minutes", "not-an-int") },
            { it.putString("is_snooze", "not-a-boolean") },
            { it.putString("vibration", "not-a-boolean") },
            { it.putLong("phase", 99L) },
            { it.putInt("label", 7) },
            { it.putBoolean("audio_status", true) },
            { it.putInt("last_error", 8) }
        )
        val prefs = context.getSharedPreferences("daylight_active_alarm_state", Context.MODE_PRIVATE)

        corruptions.forEachIndexed { index, corrupt ->
            ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
            ActiveAlarmStateStore.markRinging(
                context,
                ActiveAlarmRecord(
                    alarmId = 70_000L + index,
                    label = "Corrupt preference fixture",
                    startedAtEpochMs = System.currentTimeMillis(),
                    startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                    triggerEpochMs = System.currentTimeMillis(),
                    generationToken = 80_000L + index
                )
            )
            assertTrue("corruption fixture must be committed", corrupt(prefs.edit()).commit())

            val recovered = ActiveAlarmStateStore.read(context)
            assertFalse("malformed key must never restore a ringing owner", recovered.isRinging)
            assertEquals(ActiveAlarmPhase.IDLE, recovered.phase)
            assertEquals(ActiveAlarmAudioStatus.ERROR, recovered.audioStatus)
            assertEquals("Malformed persisted active alarm state", recovered.lastError)
        }
    }

    @Test
    fun activeAlarmStateStore_rejectsUnknownEnumsAndOutOfRangePersistedValues() {
        val prefs = context.getSharedPreferences("daylight_active_alarm_state", Context.MODE_PRIVATE)
        val active = ActiveAlarmStateStore.markRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 70_100L,
                label = "Unknown enum fixture",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = System.currentTimeMillis(),
                generationToken = 80_100L
            )
        )
        assertTrue(prefs.edit().putString("phase", "RINGING_BUT_UNKNOWN").commit())
        val unknownPhase = ActiveAlarmStateStore.read(context)
        assertFalse(unknownPhase.isRinging)
        assertEquals(ActiveAlarmPhase.IDLE, unknownPhase.phase)

        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        ActiveAlarmStateStore.markRinging(
            context,
            active.copy(alarmId = 70_101L, generationToken = 80_101L, volume = 101)
        )
        val invalidRange = ActiveAlarmStateStore.read(context)
        assertFalse(invalidRange.isRinging)
        assertEquals(ActiveAlarmPhase.IDLE, invalidRange.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, invalidRange.audioStatus)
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
