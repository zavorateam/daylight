package com.example.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.MainActivity
import com.example.domain.AlarmItem
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.TimerItem
import java.util.TimeZone

interface AlarmTimerScheduler {
    /** Returns the scheduled trigger epoch ms if scheduled, or null if alarm disabled/skipped. */
    fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long = System.currentTimeMillis()): Long?
    fun cancelAlarm(alarmId: Long)
    fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long)
    fun scheduleAlarmAutoStop(alarmId: Long, triggerEpochMs: Long, generationToken: Long = 0L) = Unit
    fun cancelAlarmAutoStop(alarmId: Long) = Unit
    fun scheduleTimer(timer: TimerItem)
    fun cancelTimer(timerId: Long)
}

object NoOpAlarmTimerScheduler : AlarmTimerScheduler {
    override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? =
        AlarmScheduleCalculator.computeNextTrigger(alarm, nowEpochMs, TimeZone.getDefault())?.triggerEpochMs

    override fun cancelAlarm(alarmId: Long) = Unit
    override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long) = Unit
    override fun scheduleAlarmAutoStop(alarmId: Long, triggerEpochMs: Long, generationToken: Long) = Unit
    override fun cancelAlarmAutoStop(alarmId: Long) = Unit
    override fun scheduleTimer(timer: TimerItem) = Unit
    override fun cancelTimer(timerId: Long) = Unit
}

class AndroidAlarmScheduler(
    private val context: Context
) : AlarmTimerScheduler {

    private val alarmManager: AlarmManager?
        get() = context.getSystemService(AlarmManager::class.java)

    override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? {
        cancelAlarmAutoStop(alarm.id)
        if (!alarm.enabled) {
            cancelAlarm(alarm.id)
            return null
        }
        val next = AlarmScheduleCalculator.computeNextTrigger(
            alarm = alarm,
            nowEpochMs = nowEpochMs,
            timeZone = TimeZone.getDefault()
        ) ?: return null

        scheduleAlarmAt(
            alarmId = alarm.id,
            triggerEpochMs = next.triggerEpochMs,
            isSnooze = false,
            label = alarm.label
        )
        return next.triggerEpochMs
    }

    override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long) {
        scheduleAlarmAt(
            alarmId = alarm.id,
            triggerEpochMs = triggerEpochMs,
            isSnooze = true,
            label = alarm.label
        )
    }

    override fun scheduleAlarmAutoStop(alarmId: Long, triggerEpochMs: Long, generationToken: Long) {
        val am = alarmManager ?: return
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
            putExtra(AlarmReceiver.EXTRA_IS_AUTO_STOP, true)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            autoStopRequestCode(alarmId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) {
            runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
            }.onFailure {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
            }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
        }
    }

    override fun cancelAlarmAutoStop(alarmId: Long) {
        val am = alarmManager ?: return
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            autoStopRequestCode(alarmId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        am.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun scheduleAlarmAt(
        alarmId: Long,
        triggerEpochMs: Long,
        isSnooze: Boolean,
        label: String
    ) {
        val am = alarmManager ?: return
        val fireIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE_ALARM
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

        if (canExact) {
            runCatching {
                val info = AlarmManager.AlarmClockInfo(triggerEpochMs, showPendingIntent)
                am.setAlarmClock(info, pendingIntent)
            }.onFailure {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
            }
        } else {
            // Honest graceful fallback when user has not granted exact alarm privilege
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerEpochMs, pendingIntent)
        }
    }

    override fun cancelAlarm(alarmId: Long) {
        val am = alarmManager ?: return
        cancelAlarmAutoStop(alarmId)
        listOf(alarmRequestCode(alarmId), snoozeRequestCode(alarmId)).forEach { code ->
            val intent = Intent(context, AlarmReceiver::class.java).apply {
                action = AlarmReceiver.ACTION_FIRE_ALARM
            }
            val pi = PendingIntent.getBroadcast(
                context,
                code,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }
    }

    override fun scheduleTimer(timer: TimerItem) {
        val deadline = timer.deadlineEpochMs
        if (!timer.running || deadline == null) {
            cancelTimer(timer.id)
            return
        }
        val am = alarmManager ?: return
        val fireIntent = Intent(context, TimerReceiver::class.java).apply {
            action = TimerReceiver.ACTION_FIRE_TIMER
            putExtra(TimerReceiver.EXTRA_TIMER_ID, timer.id)
            putExtra(TimerReceiver.EXTRA_DEADLINE_MS, deadline)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            timerRequestCode(timer.id),
            fireIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            runCatching {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, pi)
            }.onFailure {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, pi)
            }
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, deadline, pi)
        }
    }

    override fun cancelTimer(timerId: Long) {
        val am = alarmManager ?: return
        val intent = Intent(context, TimerReceiver::class.java).apply {
            action = TimerReceiver.ACTION_FIRE_TIMER
        }
        val pi = PendingIntent.getBroadcast(
            context,
            timerRequestCode(timerId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    companion object {
        private fun alarmRequestCode(id: Long): Int = 10_000 + (id % 9_000L).toInt()
        private fun snoozeRequestCode(id: Long): Int = 20_000 + (id % 9_000L).toInt()
        private fun timerRequestCode(id: Long): Int = 30_000 + (id % 9_000L).toInt()
        private fun autoStopRequestCode(id: Long): Int = 70_000 + (id % 9_000L).toInt()
    }
}
