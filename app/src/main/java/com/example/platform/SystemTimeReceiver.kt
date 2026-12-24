package com.example.platform

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.domain.TimerItem
import com.example.domain.TimerStateCalculator
import com.example.platform.widgets.WidgetUpdateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private fun postTimerScheduleFailureNotification(
    context: Context,
    notificationManager: NotificationManager?,
    timer: TimerItem
) {
    val manager = notificationManager ?: return
    if (!canPostTimerNotification(context, manager)) return
    val openIntent = Intent(context, MainActivity::class.java).apply {
        putExtra(TimerReceiver.EXTRA_OPEN_TIMER_ID, timer.id)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
    }
    val openPending = PendingIntent.getActivity(
        context,
        55_000 + (timer.id % 5_000L).toInt(),
        openIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notification = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_TIMERS)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(timer.name)
        .setContentText(context.getString(R.string.timer_schedule_failed))
        .setContentIntent(openPending)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .build()
    runCatching {
        manager.notify(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timer.id.toInt(), notification)
    }
}

/**
 * Reschedules all enabled alarms and active timers after reboot, date/timezone change,
 * manual time change, or app update, and refreshes launcher widgets.
 */
class SystemTimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (!isSupportedAction(action)) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext
                val locContext = AppLocaleManager.localizedContext(appContext)
                NotificationChannels.ensureCreated(locContext)
                val repo = DaylightLocalRepository(DaylightDatabase.getInstance(appContext))
                val scheduler = AndroidAlarmScheduler(appContext)
                val now = System.currentTimeMillis()
                val notifManager = appContext.getSystemService(NotificationManager::class.java)
                // Elapsed realtime and the MediaPlayer instance do not survive a reboot.
                // Never restore a pre-reboot ringing overlay from the persisted record.
                if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    val persistedState = ActiveAlarmStateStore.read(appContext)
                    if (persistedState.phase == ActiveAlarmPhase.RINGING && persistedState.alarmId > 0L) {
                        val clearResult = ActiveAlarmStateStore.clearIfMatchesResult(
                                appContext,
                                persistedState.alarmId,
                                persistedState.generationToken,
                                ActiveAlarmPhase.AUTO_STOPPED,
                                forceTransientTerminalOnFailure = true
                            )
                        if (clearResult == ActiveAlarmClearResult.PERSISTED ||
                            clearResult == ActiveAlarmClearResult.TRANSIENT_TERMINAL
                        ) {
                            AlarmRingPlayer.stop(appContext, persistedState.alarmId, persistedState.generationToken)
                            scheduler.cancelAlarmAutoStop(persistedState.alarmId, persistedState.generationToken)
                            ActiveAlarmStateStore.runIfNoRingingOwner(appContext) {
                                notifManager?.cancel(
                                    AlarmReceiver.notificationTag(persistedState.alarmId, persistedState.generationToken),
                                    NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                                )
                                notifManager?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                                // Remove a notification created by the pre-generation-tag build.
                                notifManager?.cancel(
                                    NotificationChannels.ALARM_NOTIFICATION_BASE_ID + persistedState.alarmId.toInt()
                                )
                            }
                        }
                    }
                }

                val persistedAlarmState = ActiveAlarmStateStore.read(appContext)
                repo.getAllAlarms().forEach { alarm ->
                    if (alarm.enabled) {
                        val nextMs = scheduler.scheduleAlarm(alarm, now)
                        repo.upsertAlarm(alarm, nextMs)
                    } else {
                        scheduler.cancelAlarm(alarm.id)
                    }
                }

                // Schedule snooze after ordinary alarms have been restored: cancelAlarm()
                // also cancels the snooze PendingIntent for a disabled one-shot alarm.
                if (persistedAlarmState.phase == ActiveAlarmPhase.SNOOZED &&
                    persistedAlarmState.snoozeTriggerEpochMs > 0L
                ) {
                    repo.getAlarm(persistedAlarmState.alarmId)?.let { snoozedAlarm ->
                        ActiveAlarmStateStore.ensureSnoozeScheduled(
                            appContext,
                            persistedAlarmState.alarmId,
                            persistedAlarmState.generationToken,
                            persistedAlarmState.snoozeTriggerEpochMs,
                            scheduleSnooze = {
                                scheduler.scheduleSnooze(snoozedAlarm, persistedAlarmState.snoozeTriggerEpochMs)
                            },
                            cancelSnooze = { scheduler.cancelSnooze(persistedAlarmState.alarmId) }
                        )
                    }
                }

                // RTC auto-stop deadlines must be rebased after a wall-clock change.
                // The remaining duration comes from elapsed realtime on the same boot,
                // so moving the system clock backward cannot extend an active ring.
                if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
                    val activeState = ActiveAlarmStateStore.expireIfNeeded(appContext)
                    if (!activeState.isRinging && activeState.phase == ActiveAlarmPhase.AUTO_STOPPED &&
                        activeState.alarmId > 0L
                    ) {
                        AlarmRingPlayer.stop(appContext, activeState.alarmId, activeState.generationToken)
                        scheduler.cancelAlarmAutoStop(activeState.alarmId, activeState.generationToken)
                        ActiveAlarmStateStore.runIfNoRingingOwner(appContext) {
                            notifManager?.apply {
                                cancel(
                                    AlarmReceiver.notificationTag(activeState.alarmId, activeState.generationToken),
                                    NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                                )
                                cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                            }
                        }
                    } else if (activeState.isRinging) {
                        val activeRing = activeState
                        val remaining = ActiveAlarmStateStore.remainingAutoStopMs(appContext, activeRing)
                        if (remaining > 0L) {
                            val scheduled = runCatching {
                                scheduler.scheduleAlarmAutoStop(
                                    activeRing.alarmId,
                                    System.currentTimeMillis() + remaining,
                                    activeRing.generationToken
                                )
                            }.getOrDefault(false)
                            if (!scheduled) {
                                AlarmRingPlayer.scheduleAutoStopFallback(
                                    appContext,
                                    activeRing.alarmId,
                                    activeRing.generationToken,
                                    remaining
                                )
                            }
                        }
                    }
                }

                repo.getAllTimers().forEach { timer ->
                    if (timer.running && timer.deadlineEpochMs != null) {
                        if (timer.deadlineEpochMs > now) {
                            val result = runCatching { scheduler.scheduleTimer(timer) }
                                .getOrElse {
                                    TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)
                                }
                            if (result is TimerScheduleResult.Failed) {
                                val paused = timer.copy(
                                    running = false,
                                    remainingSeconds = TimerStateCalculator.remainingSeconds(
                                        running = true,
                                        deadlineEpochMs = timer.deadlineEpochMs,
                                        storedRemainingSeconds = timer.remainingSeconds,
                                        nowEpochMs = now
                                    ),
                                    deadlineEpochMs = null,
                                    firedDeadlineEpochMs = null
                                )
                                runCatching { repo.upsertTimer(paused) }.onFailure { error ->
                                    Log.e("SystemTimeReceiver", "Unable to persist paused timer ${timer.id} after scheduling rejection", error)
                                }
                                runCatching {
                                    repo.logNotification(
                                        id = now,
                                        title = timer.name,
                                        message = locContext.getString(R.string.timer_schedule_failed),
                                        timeLabel = AlarmScheduleCalculator.formatShortEventTime(now),
                                        category = NotificationCategory.SYSTEM,
                                        targetRoute = AppRoute.TIMERS,
                                        unread = true,
                                        createdAtEpochMs = now
                                    )
                                }.onFailure { error ->
                                    Log.e("SystemTimeReceiver", "Unable to record timer scheduling failure for ${timer.id}", error)
                                }
                                postTimerScheduleFailureNotification(appContext, notifManager, timer)
                            }
                        } else if (TimerStateCalculator.shouldFireCompletion(
                                running = true,
                                deadlineEpochMs = timer.deadlineEpochMs,
                                firedDeadlineEpochMs = timer.firedDeadlineEpochMs,
                                nowEpochMs = now
                            )
                        ) {
                            val timeStr = AlarmScheduleCalculator.formatShortEventTime(now)
                            val completion = repo.recordTimerCompletionAndNotification(
                                timer = timer,
                                completedAtEpochMs = now,
                                label = locContext.getString(R.string.timer_completed_at, timeStr),
                                notificationTitle = locContext.getString(R.string.notif_timer_done_title, timer.name),
                                notificationMessage = locContext.getString(R.string.timer_completed_at, timeStr),
                                notificationTimeLabel = timeStr
                            )
                            if (completion is com.example.data.local.TimerCompletionResult.Completed) {
                                val posted = TimerReceiver().postTimerNotification(
                                    locContext,
                                    notifManager,
                                    timer.id,
                                    completion.notification
                                )
                                if (!posted) {
                                    Log.i("SystemTimeReceiver", "Timer ${timer.id} completion retained in history; OS notification unavailable")
                                }
                            }
                        }
                    }
                }
                WidgetUpdateCoordinator.refreshAll(appContext)
            } finally {
                pendingResult?.finish()
                onReceiverFinishedForTest()
            }
        }
    }

    companion object {
        @Volatile
        internal var onReceiverFinishedForTest: () -> Unit = {}

        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )

        internal fun isSupportedAction(action: String): Boolean = action in SUPPORTED_ACTIONS
    }
}
