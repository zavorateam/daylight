package com.example.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.example.MainActivity
import com.example.domain.AlarmItem
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.TimerItem
import java.util.TimeZone

enum class TimerSchedulePrecision {
    EXACT,
    INEXACT,
    IN_PROCESS
}

enum class TimerScheduleFailureReason {
    NOT_RUNNING,
    ALARM_MANAGER_UNAVAILABLE,
    PENDING_INTENT_CREATION_FAILED,
    SCHEDULING_REJECTED
}

sealed interface TimerScheduleResult {
    data class Scheduled(val precision: TimerSchedulePrecision) : TimerScheduleResult
    data class Failed(val reason: TimerScheduleFailureReason) : TimerScheduleResult
}

interface AlarmTimerScheduler {
    /** Returns the trigger epoch ms only when AlarmManager accepts the schedule. */
    fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long = System.currentTimeMillis()): Long?
    fun cancelAlarm(alarmId: Long)
    fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long): Boolean
    fun cancelSnooze(alarmId: Long)
    fun scheduleAlarmAutoStop(alarmId: Long, triggerEpochMs: Long, generationToken: Long = 0L): Boolean = false
    fun cancelAlarmAutoStop(alarmId: Long, generationToken: Long = 0L) = Unit
    /** Returns a typed success only after timer delivery has been accepted by the scheduler. */
    fun scheduleTimer(timer: TimerItem): TimerScheduleResult
    fun cancelTimer(timerId: Long)
}

object NoOpAlarmTimerScheduler : AlarmTimerScheduler {
    override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? =
        AlarmScheduleCalculator.computeNextTrigger(alarm, nowEpochMs, TimeZone.getDefault())?.triggerEpochMs

    override fun cancelAlarm(alarmId: Long) = Unit
    override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long) = true
    override fun cancelSnooze(alarmId: Long) = Unit
    override fun scheduleAlarmAutoStop(alarmId: Long, triggerEpochMs: Long, generationToken: Long): Boolean = false
    override fun cancelAlarmAutoStop(alarmId: Long, generationToken: Long) = Unit
    override fun scheduleTimer(timer: TimerItem): TimerScheduleResult =
        if (timer.running && timer.deadlineEpochMs != null) {
            TimerScheduleResult.Scheduled(TimerSchedulePrecision.IN_PROCESS)
        } else {
            TimerScheduleResult.Failed(TimerScheduleFailureReason.NOT_RUNNING)
        }
    override fun cancelTimer(timerId: Long) = Unit
}

class AndroidAlarmScheduler(
    private val context: Context
) : AlarmTimerScheduler {

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(AlarmManager::class.java)

    override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? {
        if (!alarm.enabled) {
            cancelAlarm(alarm.id)
            return null
        }
        // A missing AlarmManager cannot accept this occurrence; clear only stale
        // ordinary-alarm intents so an older occurrence cannot fire or open the app.
        if (alarmManager == null) {
            cancelOrdinaryAlarmIntents(alarm.id)
            return null
        }
        val next = AlarmScheduleCalculator.computeNextTrigger(
            alarm = alarm,
            nowEpochMs = nowEpochMs,
            timeZone = TimeZone.getDefault()
        ) ?: run {
            // Keep snooze and generation-scoped auto-stop intents independent.
            cancelOrdinaryAlarmIntents(alarm.id)
            return null
        }

        val scheduled = scheduleAlarmAt(
            alarmId = alarm.id,
            triggerEpochMs = next.triggerEpochMs,
            isSnooze = false,
            label = alarm.label
        )
        return next.triggerEpochMs.takeIf { scheduled }
    }

    override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long): Boolean =
        scheduleAlarmAt(
            alarmId = alarm.id,
            triggerEpochMs = triggerEpochMs,
            isSnooze = true,
            label = alarm.label
        )

    override fun cancelSnooze(alarmId: Long) {
        cancelAlarmPendingIntent(alarmId, snoozeRequestCode(alarmId), "snooze")
    }

    override fun scheduleAlarmAutoStop(alarmId: Long, triggerEpochMs: Long, generationToken: Long): Boolean {
        val am = runCatching { alarmManager }.getOrNull() ?: return false
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/auto-stop/$generationToken")
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
            putExtra(AlarmReceiver.EXTRA_IS_AUTO_STOP, true)
        }
        val pendingIntent = runCatching {
            PendingIntent.getBroadcast(
                context,
                autoStopRequestCode(alarmId),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull() ?: return false
        // A permission-query failure must not suppress the inexact safety timeout.
        val canExact = runCatching {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        }.getOrDefault(false)
        val scheduled = if (canExact) {
            runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
                true
            }.getOrElse {
                runCatching {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
                    true
                }.getOrDefault(false)
            }
        } else {
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
                true
            }.getOrDefault(false)
        }
        if (!scheduled) {
            // Cancellation is best-effort, but failure in one API must not prevent
            // cleanup of the other PendingIntent identity.
            runCatching { am.cancel(pendingIntent) }
            runCatching { pendingIntent.cancel() }
        }
        return scheduled
    }

    override fun cancelAlarmAutoStop(alarmId: Long, generationToken: Long) {
        val am = alarmManager ?: return
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/auto-stop/$generationToken")
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            autoStopRequestCode(alarmId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pendingIntent != null) {
            am.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    private fun scheduleAlarmAt(
        alarmId: Long,
        triggerEpochMs: Long,
        isSnooze: Boolean,
        label: String
    ): Boolean {
        val am = alarmManager ?: run {
            if (!isSnooze) cancelOrdinaryAlarmIntents(alarmId)
            return false
        }
        val fireIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/${if (isSnooze) "snooze" else "fire"}")
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_IS_SNOOZE, isSnooze)
            putExtra(AlarmReceiver.EXTRA_ALARM_LABEL, label)
            putExtra(AlarmReceiver.EXTRA_TRIGGER_EPOCH_MS, triggerEpochMs)
        }
        val requestCode = if (isSnooze) snoozeRequestCode(alarmId) else alarmRequestCode(alarmId)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            fireIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val showIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("daylight://alarm/$alarmId/show/${if (isSnooze) "snooze" else "fire"}")
            putExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID, alarmId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val showPendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            showIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }

        val scheduled = if (canExact) {
            runCatching {
                val info = AlarmManager.AlarmClockInfo(triggerEpochMs, showPendingIntent)
                am.setAlarmClock(info, pendingIntent)
                true
            }.getOrElse {
                runCatching {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
                    true
                }.getOrDefault(false)
            }
        } else {
            // Honest graceful fallback when user has not granted exact alarm privilege
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
                true
            }.getOrDefault(false)
        }
        if (!scheduled) {
            am.cancel(pendingIntent)
            pendingIntent.cancel()
            showPendingIntent.cancel()
        }
        return scheduled
    }

    override fun cancelAlarm(alarmId: Long) {
        // Auto-stop belongs to the currently ringing generation, not the future
        // scheduled occurrence. Stop/Snooze/auto-stop explicitly cancel that PI.
        cancelAlarmPendingIntent(alarmId, alarmRequestCode(alarmId), "fire")
        cancelSnooze(alarmId)
    }

    /**
     * Removes only the ordinary future-fire broadcast and its AlarmClockInfo
     * show activity. Snooze and generation-scoped auto-stop use distinct intents
     * and are deliberately left untouched.
     */
    private fun cancelOrdinaryAlarmIntents(alarmId: Long) {
        val fireIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/fire")
        }
        val firePendingIntent = PendingIntent.getBroadcast(
            context,
            alarmRequestCode(alarmId),
            fireIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        firePendingIntent?.let { pendingIntent ->
            alarmManager?.cancel(pendingIntent)
            pendingIntent.cancel()
        }

        val showIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("daylight://alarm/$alarmId/show/fire")
        }
        val showPendingIntent = PendingIntent.getActivity(
            context,
            alarmRequestCode(alarmId),
            showIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        showPendingIntent?.cancel()
    }

    private fun cancelAlarmPendingIntent(alarmId: Long, requestCode: Int, kind: String) {
        val am = alarmManager ?: return
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
            data = Uri.parse("daylight://alarm/$alarmId/$kind")
        }
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    override fun scheduleTimer(timer: TimerItem): TimerScheduleResult {
        val deadline = timer.deadlineEpochMs
        if (!timer.running || deadline == null) {
            runCatching { cancelTimer(timer.id) }
            return TimerScheduleResult.Failed(TimerScheduleFailureReason.NOT_RUNNING)
        }
        val am = runCatching { alarmManager }.getOrNull()
            ?: run {
                runCatching { cancelTimer(timer.id) }
                return TimerScheduleResult.Failed(TimerScheduleFailureReason.ALARM_MANAGER_UNAVAILABLE)
            }
        val pi = try {
            val fireIntent = Intent(context, TimerReceiver::class.java).apply {
                action = TimerReceiver.ACTION_FIRE_TIMER
                data = Uri.parse("daylight://timer/${timer.id}/fire")
                putExtra(TimerReceiver.EXTRA_TIMER_ID, timer.id)
                putExtra(TimerReceiver.EXTRA_DEADLINE_MS, deadline)
            }
            PendingIntent.getBroadcast(
                context,
                timerRequestCode(timer.id),
                fireIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } catch (_: Exception) {
            return TimerScheduleResult.Failed(TimerScheduleFailureReason.PENDING_INTENT_CREATION_FAILED)
        }
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
        } else {
            true
        }
        if (canExact) {
            val exactScheduled = runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, pi)
            }.isSuccess
            if (exactScheduled) return TimerScheduleResult.Scheduled(TimerSchedulePrecision.EXACT)
        }

        val inexactScheduled = runCatching {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, pi)
        }.isSuccess
        if (inexactScheduled) return TimerScheduleResult.Scheduled(TimerSchedulePrecision.INEXACT)

        // Both scheduling attempts failed. Keep cleanup independent: a manager
        // cancellation exception must not prevent invalidating the speculative PI.
        runCatching { am.cancel(pi) }
        runCatching { pi.cancel() }
        return TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)
    }

    override fun cancelTimer(timerId: Long) {
        val am = runCatching { alarmManager }.getOrNull()
        val pi = runCatching {
            val intent = Intent(context, TimerReceiver::class.java).apply {
                action = TimerReceiver.ACTION_FIRE_TIMER
                data = Uri.parse("daylight://timer/$timerId/fire")
            }
            PendingIntent.getBroadcast(
                context,
                timerRequestCode(timerId),
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
        }.getOrNull()
        if (pi != null) {
            runCatching { am?.cancel(pi) }
            runCatching { pi.cancel() }
        }
    }

    companion object {
        private fun alarmRequestCode(id: Long): Int = 10_000 + (id % 9_000L).toInt()
        private fun snoozeRequestCode(id: Long): Int = 20_000 + (id % 9_000L).toInt()
        private fun timerRequestCode(id: Long): Int = 30_000 + (id % 9_000L).toInt()
        private fun autoStopRequestCode(id: Long): Int = 70_000 + (id % 9_000L).toInt()
    }
}
