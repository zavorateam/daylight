package com.example

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.domain.AlarmItem
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.domain.TimerItem
import com.example.platform.AlarmReceiver
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.TimerScheduleFailureReason
import com.example.platform.TimerSchedulePrecision
import com.example.platform.TimerScheduleResult
import com.example.platform.TimerReceiver
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmSchedulerRobolectricTest {

    private lateinit var context: Context
    private lateinit var alarmManager: AlarmManager
    private lateinit var shadowAlarmManager: ShadowAlarmManager
    private var originalExactAlarmsAllowed = true

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        alarmManager = context.getSystemService(AlarmManager::class.java)
        shadowAlarmManager = shadowOf(alarmManager)
        originalExactAlarmsAllowed = alarmManager.canScheduleExactAlarms()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() {
        try {
            listOfNotNull(
                firePendingIntent(ALARM_ID),
                showPendingIntent(ALARM_ID),
                snoozeFirePendingIntent(ALARM_ID),
                snoozeShowPendingIntent(ALARM_ID),
                autoStopPendingIntent(ALARM_ID, AUTO_STOP_TOKEN),
                autoStopPendingIntent(ALARM_ID, OTHER_AUTO_STOP_TOKEN),
                timerPendingIntent(TIMER_ID)
            ).forEach { pendingIntent ->
                runCatching { alarmManager.cancel(pendingIntent) }
                runCatching { pendingIntent.cancel() }
            }
        } finally {
            ShadowAlarmManager.setCanScheduleExactAlarms(originalExactAlarmsAllowed)
            FailingAlarmPermissionAndCancelShadow.permissionQueryFails = false
        }
    }

    @Test
    fun exactAlarmPrivilege_selectsAlarmClockScheduling() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val trigger = AndroidAlarmScheduler(context).scheduleAlarm(sampleAlarm(), NOW)

        assertNotNull(trigger)
        val scheduled = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.type)
        assertEquals(trigger, scheduled.triggerAtTime)
        assertNotNull("exact branch must use AlarmClockInfo", scheduled.alarmClockInfo)
        assertEquals(showPendingIntent(ALARM_ID), scheduled.alarmClockInfo?.showIntent)
        assertNotNull(scheduled.operation)
    }

    @Test
    fun missingExactAlarmPrivilege_usesAllowWhileIdleFallback() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val trigger = AndroidAlarmScheduler(context).scheduleAlarm(sampleAlarm(), NOW)

        assertNotNull(trigger)
        val scheduled = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.type)
        assertEquals(trigger, scheduled.triggerAtTime)
        assertNull("inexact branch must not register AlarmClockInfo", scheduled.alarmClockInfo)
        assertTrue(scheduled.allowWhileIdle)
        assertNotNull(scheduled.operation)
    }

    @Test
    @Config(shadows = [FailingAlarmClockShadow::class])
    fun exactAlarmClockException_fallsBackToAllowWhileIdle() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val trigger = AndroidAlarmScheduler(context).scheduleAlarm(sampleAlarm(), NOW)

        assertNotNull(trigger)
        val scheduled = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(trigger, scheduled.triggerAtTime)
        assertNull(scheduled.alarmClockInfo)
        assertTrue(scheduled.allowWhileIdle)
    }

    @Test
    @Config(shadows = [FailingAllAlarmSchedulingShadow::class])
    fun rejectedExactAndInexactScheduling_returnsNullAndCancelsFireAndShowPendingIntents() {
        val alarm = sampleAlarm()

        val result = AndroidAlarmScheduler(context).scheduleAlarm(alarm, NOW)

        assertNull(result)
        assertTrue("failed scheduling must leave no registered alarms", shadowAlarmManager.scheduledAlarms.isEmpty())
        assertNull(firePendingIntent(alarm.id))
        assertNull(showPendingIntent(alarm.id))
    }

    @Test
    @Config(shadows = [FailingAllAlarmSchedulingShadow::class])
    fun rejectedScheduling_cancelsPreExistingFireAndShowIdentitiesModifiedByUpdateCurrent() {
        val alarm = sampleAlarm()
        val fireBefore = PendingIntent.getBroadcast(
            context,
            10_000 + (alarm.id % 9_000L).toInt(),
            Intent(context, AlarmReceiver::class.java).apply {
                action = AlarmReceiver.ACTION_FIRE_ALARM
                data = Uri.parse("daylight://alarm/${alarm.id}/fire")
                putExtra(AlarmReceiver.EXTRA_TRIGGER_EPOCH_MS, NOW - 60_000L)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showBefore = PendingIntent.getActivity(
            context,
            10_000 + (alarm.id % 9_000L).toInt(),
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("daylight://alarm/${alarm.id}/show/fire")
                putExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID, alarm.id + 1L)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        assertEquals(fireBefore, firePendingIntent(alarm.id))
        assertEquals(showBefore, showPendingIntent(alarm.id))

        val result = AndroidAlarmScheduler(context).scheduleAlarm(alarm, NOW)

        assertNull("rejected scheduling must be reported as unscheduled", result)
        assertNull("FLAG_UPDATE_CURRENT-modified fire identity must be invalidated", firePendingIntent(alarm.id))
        assertNull("FLAG_UPDATE_CURRENT-modified show identity must be invalidated", showPendingIntent(alarm.id))
    }

    @Test
    @Config(shadows = [FailingAlarmPermissionAndCancelShadow::class])
    fun exactAlarmPermissionQueryException_returnsNullBeforeMutatingPendingIntents() {
        FailingAlarmPermissionAndCancelShadow.permissionQueryFails = true
        val alarm = sampleAlarm()

        val result = AndroidAlarmScheduler(context).scheduleAlarm(alarm, NOW)

        assertNull("permission-query failure must be reported as unscheduled", result)
        assertNull("new fire PendingIntent must be invalidated", firePendingIntent(alarm.id))
        assertNull("new show PendingIntent must be invalidated", showPendingIntent(alarm.id))
    }

    @Test
    @Config(shadows = [FailingAlarmPermissionAndCancelShadow::class])
    fun exactAlarmPermissionQueryException_doesNotCancelPreExistingOrdinaryIdentities() {
        FailingAlarmPermissionAndCancelShadow.permissionQueryFails = true
        val alarm = sampleAlarm()
        val fireBefore = PendingIntent.getBroadcast(
            context,
            10_000 + (alarm.id % 9_000L).toInt(),
            Intent(context, AlarmReceiver::class.java).apply {
                action = AlarmReceiver.ACTION_FIRE_ALARM
                data = Uri.parse("daylight://alarm/${alarm.id}/fire")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showBefore = PendingIntent.getActivity(
            context,
            10_000 + (alarm.id % 9_000L).toInt(),
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse("daylight://alarm/${alarm.id}/show/fire")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        assertNull(AndroidAlarmScheduler(context).scheduleAlarm(alarm, NOW))

        assertEquals("existing fire identity must remain valid", fireBefore, firePendingIntent(alarm.id))
        assertEquals("existing show identity must remain valid", showBefore, showPendingIntent(alarm.id))
        fireBefore.cancel()
        showBefore.cancel()
    }

    @Test
    @Config(shadows = [FailingAllAlarmSchedulingShadow::class])
    fun cancelAlarmAndSnooze_bestEffortInvalidatesPendingIntentsWhenAlarmManagerCancelThrows() {
        val alarm = sampleAlarm()
        val fireIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/${alarm.id}/fire")
        }
        val snoozeIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/${alarm.id}/snooze")
        }
        PendingIntent.getBroadcast(
            context,
            10_000 + (alarm.id % 9_000L).toInt(),
            fireIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        PendingIntent.getBroadcast(
            context,
            20_000 + (alarm.id % 9_000L).toInt(),
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        assertNotNull(firePendingIntent(alarm.id))
        assertNotNull(snoozeFirePendingIntent(alarm.id))

        val scheduler = AndroidAlarmScheduler(context)
        scheduler.cancelAlarm(alarm.id)

        assertNull("cancelAlarm must invalidate fire PI even if AlarmManager.cancel throws", firePendingIntent(alarm.id))
        assertNull("cancelAlarm's cancelSnooze path must invalidate snooze PI", snoozeFirePendingIntent(alarm.id))
    }

    @Test
    @Config(shadows = [FailingAllAlarmSchedulingShadow::class])
    fun cancelAlarmAutoStop_bestEffortInvalidatesOnlyRequestedGenerationWhenManagerCancelThrows() {
        val requestedGeneration = AUTO_STOP_TOKEN
        val otherGeneration = OTHER_AUTO_STOP_TOKEN
        val requestedIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$ALARM_ID/auto-stop/$requestedGeneration")
        }
        val otherIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$ALARM_ID/auto-stop/$otherGeneration")
        }
        PendingIntent.getBroadcast(
            context,
            70_000 + (ALARM_ID % 9_000L).toInt(),
            requestedIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        PendingIntent.getBroadcast(
            context,
            70_000 + (ALARM_ID % 9_000L).toInt(),
            otherIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        assertNotNull(autoStopPendingIntent(ALARM_ID, requestedGeneration))
        assertNotNull(autoStopPendingIntent(ALARM_ID, otherGeneration))

        // The shadow throws from AlarmManager.cancel; this call must still invalidate
        // only the URI identity associated with the requested generation token.
        AndroidAlarmScheduler(context).cancelAlarmAutoStop(ALARM_ID, requestedGeneration)

        assertNull(
            "requested generation must be invalidated despite AlarmManager.cancel failure",
            autoStopPendingIntent(ALARM_ID, requestedGeneration)
        )
        assertNotNull(
            "a different generation token must retain its distinct PendingIntent identity",
            autoStopPendingIntent(ALARM_ID, otherGeneration)
        )
    }

    @Test
    fun computeFailure_returnsNullAndCancelsStaleOrdinaryPendingIntentsOnly() {
        val scheduler = AndroidAlarmScheduler(context)
        val validAlarm = sampleAlarm()
        val invalidRepeatDays = sampleAlarm().copy(repeatDays = setOf(0, 8, 99))
        assertNotNull(scheduler.scheduleAlarm(validAlarm, NOW))
        assertTrue(scheduler.scheduleSnooze(validAlarm, NOW + 60_000L))
        assertTrue(scheduler.scheduleAlarmAutoStop(validAlarm.id, NOW + 15 * 60_000L, AUTO_STOP_TOKEN))

        val snoozeFireBefore = snoozeFirePendingIntent(validAlarm.id)
        val snoozeShowBefore = snoozeShowPendingIntent(validAlarm.id)
        val autoStopBefore = autoStopPendingIntent(validAlarm.id, AUTO_STOP_TOKEN)
        assertNotNull(snoozeFireBefore)
        assertNotNull(snoozeShowBefore)
        assertNotNull(autoStopBefore)

        val result = scheduler.scheduleAlarm(invalidRepeatDays, NOW)

        assertNull(result)
        assertNull("stale ordinary fire broadcast must be cancelled", firePendingIntent(invalidRepeatDays.id))
        assertNull("stale ordinary show activity must be cancelled", showPendingIntent(invalidRepeatDays.id))
        assertEquals("snooze fire identity must remain untouched", snoozeFireBefore, snoozeFirePendingIntent(validAlarm.id))
        assertEquals("snooze show identity must remain untouched", snoozeShowBefore, snoozeShowPendingIntent(validAlarm.id))
        assertEquals("generation-scoped auto-stop identity must remain untouched", autoStopBefore,
            autoStopPendingIntent(validAlarm.id, AUTO_STOP_TOKEN))
        assertEquals("only snooze and auto-stop schedules should remain", 2, shadowAlarmManager.scheduledAlarms.size)
    }

    @Test
    fun autoStopWithExactPermissionUsesExactAllowWhileIdleAndGenerationScopedIdentity() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val scheduled = AndroidAlarmScheduler(context)
            .scheduleAlarmAutoStop(ALARM_ID, NOW + 15 * 60_000L, AUTO_STOP_TOKEN)

        assertTrue(scheduled)
        val alarm = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(NOW + 15 * 60_000L, alarm.triggerAtTime)
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, alarm.windowLengthMs)
        assertTrue(alarm.allowWhileIdle)
        assertEquals(autoStopPendingIntent(ALARM_ID, AUTO_STOP_TOKEN), alarm.operation)
    }

    @Test
    fun autoStopWithoutExactPermissionUsesInexactAllowWhileIdle() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val scheduled = AndroidAlarmScheduler(context)
            .scheduleAlarmAutoStop(ALARM_ID, NOW + 15 * 60_000L, AUTO_STOP_TOKEN)

        assertTrue(scheduled)
        val alarm = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
        assertTrue(alarm.allowWhileIdle)
        assertEquals(autoStopPendingIntent(ALARM_ID, AUTO_STOP_TOKEN), alarm.operation)
    }

    @Test
    @Config(shadows = [FailingExactAutoStopShadow::class])
    fun autoStopExactRejectionFallsBackToInexactAllowWhileIdle() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val scheduled = AndroidAlarmScheduler(context)
            .scheduleAlarmAutoStop(ALARM_ID, NOW + 15 * 60_000L, AUTO_STOP_TOKEN)

        assertTrue(scheduled)
        val alarm = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, alarm.windowLengthMs)
        assertTrue(alarm.allowWhileIdle)
        assertEquals(autoStopPendingIntent(ALARM_ID, AUTO_STOP_TOKEN), alarm.operation)
    }

    @Test
    @Config(shadows = [FailingAllAutoStopSchedulingShadow::class])
    fun autoStopRejectingBothSchedulesReturnsFalseAndCancelsPendingIntentEvenIfManagerCancelThrows() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val scheduled = AndroidAlarmScheduler(context)
            .scheduleAlarmAutoStop(ALARM_ID, NOW + 15 * 60_000L, AUTO_STOP_TOKEN)

        assertEquals(false, scheduled)
        assertTrue("failed auto-stop must leave no registered alarms", shadowAlarmManager.scheduledAlarms.isEmpty())
        assertNull("failed auto-stop must cancel its PendingIntent", autoStopPendingIntent(ALARM_ID, AUTO_STOP_TOKEN))
    }

    @Test
    fun timerMissingAlarmManagerReturnsExplicitFailure() {
        val staleIntent = Intent(context, TimerReceiver::class.java).apply {
            action = TimerReceiver.ACTION_FIRE_TIMER
            data = Uri.parse("daylight://timer/$TIMER_ID/fire")
        }
        val stalePendingIntent = PendingIntent.getBroadcast(
            context,
            30_000 + (TIMER_ID % 9_000L).toInt(),
            staleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        assertNotNull(stalePendingIntent)
        val scheduler = AndroidAlarmScheduler(MissingAlarmManagerContext(context))

        val result = scheduler.scheduleTimer(sampleTimer())

        assertEquals(
            TimerScheduleResult.Failed(TimerScheduleFailureReason.ALARM_MANAGER_UNAVAILABLE),
            result
        )
        assertNull("missing AlarmManager must still cancel stale timer PI", timerPendingIntent(TIMER_ID))
    }

    @Test
    fun timerWithoutExactPermissionUsesInexactScheduling() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        val result = AndroidAlarmScheduler(context).scheduleTimer(sampleTimer())

        assertEquals(TimerScheduleResult.Scheduled(TimerSchedulePrecision.INEXACT), result)
        val scheduled = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.type)
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, scheduled.windowLengthMs)
        assertTrue(scheduled.allowWhileIdle)
        assertEquals(timerPendingIntent(TIMER_ID), scheduled.operation)
    }

    @Test
    @Config(shadows = [FailingExactTimerSchedulingShadow::class])
    fun timerExactRejectionFallsBackToInexactScheduling() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val result = AndroidAlarmScheduler(context).scheduleTimer(sampleTimer())

        assertEquals(TimerScheduleResult.Scheduled(TimerSchedulePrecision.INEXACT), result)
        val scheduled = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, scheduled.windowLengthMs)
        assertTrue(scheduled.allowWhileIdle)
        assertEquals(timerPendingIntent(TIMER_ID), scheduled.operation)
    }

    @Test
    @Config(shadows = [FailingAllTimerSchedulingShadow::class])
    fun timerExactAndInexactRejectionReturnsFailureAndCancelsPendingIntentEvenIfManagerCancelThrows() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        val result = AndroidAlarmScheduler(context).scheduleTimer(sampleTimer())

        assertEquals(TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED), result)
        assertTrue("rejected timer must leave no registered alarms", shadowAlarmManager.scheduledAlarms.isEmpty())
        assertNull("rejected timer must cancel speculative PendingIntent", timerPendingIntent(TIMER_ID))
    }

    @Test
    @Config(shadows = [RetryTimerSchedulingShadow::class])
    fun timerCanRetryAfterBothSchedulingAttemptsFailAndKeepsPendingIntentIdentity() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        RetryTimerSchedulingShadow.exactAttempts = 0

        val scheduler = AndroidAlarmScheduler(context)
        val first = scheduler.scheduleTimer(sampleTimer())
        assertEquals(TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED), first)
        assertNull(timerPendingIntent(TIMER_ID))

        val retry = scheduler.scheduleTimer(sampleTimer())

        assertEquals(TimerScheduleResult.Scheduled(TimerSchedulePrecision.EXACT), retry)
        val scheduled = shadowAlarmManager.scheduledAlarms.single()
        assertEquals(timerPendingIntent(TIMER_ID), scheduled.operation)
        assertNotNull(timerPendingIntent(TIMER_ID))
    }

    private fun firePendingIntent(alarmId: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/fire")
        }
        return PendingIntent.getBroadcast(
            context,
            10_000 + (alarmId % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showPendingIntent(alarmId: Long): PendingIntent? {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("daylight://alarm/$alarmId/show/fire")
        }
        return PendingIntent.getActivity(
            context,
            10_000 + (alarmId % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun snoozeFirePendingIntent(alarmId: Long): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/snooze")
        }
        return PendingIntent.getBroadcast(
            context,
            20_000 + (alarmId % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun snoozeShowPendingIntent(alarmId: Long): PendingIntent? {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("daylight://alarm/$alarmId/show/snooze")
        }
        return PendingIntent.getActivity(
            context,
            20_000 + (alarmId % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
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

    private fun timerPendingIntent(timerId: Long): PendingIntent? {
        val intent = Intent(context, TimerReceiver::class.java).apply {
            action = TimerReceiver.ACTION_FIRE_TIMER
            data = Uri.parse("daylight://timer/$timerId/fire")
        }
        return PendingIntent.getBroadcast(
            context,
            30_000 + (timerId % 9_000L).toInt(),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun sampleAlarm() = AlarmItem(
        id = ALARM_ID,
        hour24 = 23,
        minute = 59,
        label = "Scheduler branch test",
        repeatDays = emptySet(),
        enabled = true,
        soundName = SYSTEM_DEFAULT_ALARM_SOUND,
        volume = 70,
        fadeIn = false,
        vibration = true,
        snoozeMinutes = 8,
        autoStopMinutes = 15,
        smartWake = false
    )

    private fun sampleTimer() = TimerItem(
        id = TIMER_ID,
        name = "Timer scheduler branch test",
        totalSeconds = 300,
        remainingSeconds = 300,
        running = true,
        deadlineEpochMs = NOW + 300_000L,
        firedDeadlineEpochMs = null
    )

    companion object {
        private const val ALARM_ID = 81_234L
        private const val NOW = 1_735_689_600_000L
        private const val AUTO_STOP_TOKEN = 7_654_321L
        private const val OTHER_AUTO_STOP_TOKEN = 7_654_322L
        private const val TIMER_ID = 82_345L
    }
}

private class MissingAlarmManagerContext(base: Context) : ContextWrapper(base) {
    override fun getSystemService(name: String): Any? =
        if (name == Context.ALARM_SERVICE) null else super.getSystemService(name)
}

@Implements(AlarmManager::class)
class FailingAlarmClockShadow : ShadowAlarmManager() {
    @Implementation
    override fun setAlarmClock(info: AlarmManager.AlarmClockInfo, operation: PendingIntent) {
        throw SecurityException("Simulated exact alarm rejection")
    }
}

@Implements(AlarmManager::class)
class FailingAllAlarmSchedulingShadow : ShadowAlarmManager() {
    @Implementation
    override fun setAlarmClock(info: AlarmManager.AlarmClockInfo, operation: PendingIntent) {
        throw SecurityException("Simulated exact alarm rejection")
    }

    @Implementation
    override fun setAndAllowWhileIdle(type: Int, triggerAtMillis: Long, operation: PendingIntent) {
        throw SecurityException("Simulated inexact alarm rejection")
    }

    @Implementation
    override fun cancel(operation: PendingIntent) {
        throw SecurityException("Simulated AlarmManager cancellation failure")
    }
}

@Implements(AlarmManager::class)
class FailingAlarmPermissionAndCancelShadow : ShadowAlarmManager() {
    @Implementation
    override fun canScheduleExactAlarms(): Boolean {
        if (permissionQueryFails) {
            throw SecurityException("Simulated exact-alarm permission query failure")
        }
        return true
    }

    @Implementation
    override fun cancel(operation: PendingIntent) {
        throw SecurityException("Simulated AlarmManager cancellation failure")
    }

    companion object {
        var permissionQueryFails: Boolean = false
    }
}

@Implements(AlarmManager::class)
class FailingExactAutoStopShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated exact auto-stop rejection")
    }
}

@Implements(AlarmManager::class)
class FailingAllAutoStopSchedulingShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated exact auto-stop rejection")
    }

    @Implementation
    override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated inexact auto-stop rejection")
    }

    @Implementation
    override fun cancel(operation: PendingIntent) {
        throw SecurityException("Simulated AlarmManager cancel failure")
    }
}

@Implements(AlarmManager::class)
class FailingExactTimerSchedulingShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated exact timer rejection")
    }
}

@Implements(AlarmManager::class)
class FailingAllTimerSchedulingShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated exact timer rejection")
    }

    @Implementation
    override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated inexact timer rejection")
    }

    @Implementation
    override fun cancel(operation: PendingIntent) {
        throw SecurityException("Simulated timer cancellation failure")
    }
}

@Implements(AlarmManager::class)
class RetryTimerSchedulingShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        if (exactAttempts++ == 0) throw SecurityException("Simulated first exact timer rejection")
        super.setExactAndAllowWhileIdle(type, triggerAtMs, operation)
    }

    @Implementation
    override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("Simulated first inexact timer rejection")
    }

    companion object {
        var exactAttempts: Int = 0
    }
}
