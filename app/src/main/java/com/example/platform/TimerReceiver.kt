package com.example.platform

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
import com.example.domain.NotificationItem
import com.example.domain.TimerStateCalculator
import com.example.platform.widgets.WidgetUpdateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val timerId = intent.getLongExtra(EXTRA_TIMER_ID, -1L)
        if (timerId <= 0L) return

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

                when (action) {
                    ACTION_FIRE_TIMER -> {
                        val expectedDeadline = intent.getLongExtra(EXTRA_DEADLINE_MS, -1L)
                        val timer = repo.getTimer(timerId) ?: return@launch
                        val shouldFire = TimerStateCalculator.shouldFireBroadcast(
                            expectedDeadlineEpochMs = expectedDeadline,
                            storedDeadlineEpochMs = timer.deadlineEpochMs,
                            storedFiredDeadlineEpochMs = timer.firedDeadlineEpochMs,
                            running = timer.running
                        )
                        if (!shouldFire) return@launch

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
                            val posted = postTimerNotification(locContext, notifManager, timer.id, completion.notification)
                            if (!posted) {
                                Log.i("TimerReceiver", "Timer ${timer.id} completion retained in history; OS notification unavailable")
                            }
                            WidgetUpdateCoordinator.refreshAll(appContext)
                        }
                    }

                    ACTION_REPEAT_TIMER -> {
                        val timer = repo.getTimer(timerId) ?: return@launch
                        val deadline = now + timer.totalSeconds * 1000L
                        val restarted = timer.copy(
                            running = true,
                            remainingSeconds = timer.totalSeconds,
                            deadlineEpochMs = deadline,
                            firedDeadlineEpochMs = null
                        )
                        val result = runCatching { scheduler.scheduleTimer(restarted) }
                            .getOrElse {
                                TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)
                            }
                        if (result is TimerScheduleResult.Scheduled) {
                            try {
                                repo.upsertTimer(restarted)
                            } catch (error: Exception) {
                                runCatching { scheduler.cancelTimer(timerId) }
                                throw error
                            }
                            notifManager?.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt())
                            WidgetUpdateCoordinator.refreshAll(appContext)
                        } else {
                            // Keep the completed notification (and its Repeat action) so
                            // the user can retry after the platform scheduling failure.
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
                        }
                    }

                    ACTION_DISMISS_TIMER -> {
                        notifManager?.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt())
                        WidgetUpdateCoordinator.refreshAll(appContext)
                    }
                }
            } finally {
                pendingResult?.finish()
                onReceiverFinishedForTest()
            }
        }
    }

    internal fun postTimerNotification(
        context: Context,
        notifManager: NotificationManager?,
        timerId: Long,
        notificationItem: NotificationItem
    ): Boolean {
        val manager = notifManager ?: return false
        if (!canPostTimerNotification(context, manager)) return false

        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_TIMER_ID, timerId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPending = PendingIntent.getActivity(
            context,
            55_000 + (timerId % 5_000L).toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val repeatIntent = Intent(context, TimerReceiver::class.java).apply {
            action = ACTION_REPEAT_TIMER
            putExtra(EXTRA_TIMER_ID, timerId)
        }
        val repeatPending = PendingIntent.getBroadcast(
            context,
            60_000 + (timerId % 5_000L).toInt(),
            repeatIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, TimerReceiver::class.java).apply {
            action = ACTION_DISMISS_TIMER
            putExtra(EXTRA_TIMER_ID, timerId)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            65_000 + (timerId % 5_000L).toInt(),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_TIMERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(notificationItem.title)
            .setContentText(notificationItem.message)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, context.getString(R.string.action_repeat), repeatPending)
            .addAction(0, context.getString(R.string.action_done), dismissPending)
            .build()

        return runCatching {
            manager.notify(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt(), notification)
            true
        }.getOrDefault(false)
    }

    companion object {
        @Volatile
        internal var onReceiverFinishedForTest: () -> Unit = {}

        const val ACTION_FIRE_TIMER = "com.example.action.FIRE_TIMER"
        const val ACTION_REPEAT_TIMER = "com.example.action.REPEAT_TIMER"
        const val ACTION_DISMISS_TIMER = "com.example.action.DISMISS_TIMER"
        const val EXTRA_TIMER_ID = "extra_timer_id"
        const val EXTRA_DEADLINE_MS = "extra_deadline_ms"
        const val EXTRA_OPEN_TIMER_ID = "extra_open_timer_id"
    }
}
