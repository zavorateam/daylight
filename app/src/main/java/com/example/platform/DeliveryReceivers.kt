package com.example.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.domain.TimerStateCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Coordinates active alarm ringtone and vibration playback across Activity and BroadcastReceivers.
 */
object AlarmRingPlayer {
    @Volatile
    private var activePlayer: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var fadeRunnable: Runnable? = null

    fun start(context: Context, vibrate: Boolean, volumePercent: Int, fadeIn: Boolean) {
        mainHandler.post {
            stopOnMain(context)
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri == null) {
                if (vibrate) startVibration(context)
                return@post
            }
            val player = MediaPlayer()
            val targetVolume = volumePercent.coerceIn(0, 100) / 100f
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                player.setDataSource(context.applicationContext, uri)
                player.isLooping = true
                player.setVolume(if (fadeIn) 0f else targetVolume, if (fadeIn) 0f else targetVolume)
                player.setOnPreparedListener { prepared ->
                    if (activePlayer !== player) return@setOnPreparedListener
                    prepared.start()
                    if (fadeIn && targetVolume > 0f) {
                        val startedAt = SystemClock.elapsedRealtime()
                        val ramp = object : Runnable {
                            override fun run() {
                                if (activePlayer !== player) return
                                val progress = ((SystemClock.elapsedRealtime() - startedAt).toFloat() /
                                    FADE_IN_DURATION_MS).coerceIn(0f, 1f)
                                runCatching { player.setVolume(targetVolume * progress, targetVolume * progress) }
                                if (progress < 1f) mainHandler.postDelayed(this, FADE_STEP_MS)
                            }
                        }
                        fadeRunnable = ramp
                        mainHandler.post(ramp)
                    }
                }
                player.setOnErrorListener { failed, _, _ ->
                    if (activePlayer === failed) activePlayer = null
                    runCatching { failed.release() }
                    true
                }
                activePlayer = player
                player.prepareAsync()
            } catch (_: Throwable) {
                if (activePlayer === player) activePlayer = null
                runCatching { player.release() }
            }
            if (vibrate) startVibration(context) else runCatching { resolveVibrator(context)?.cancel() }
        }
    }

    fun stop(context: Context) {
        mainHandler.post { stopOnMain(context) }
    }

    private fun stopOnMain(context: Context) {
        fadeRunnable?.let(mainHandler::removeCallbacks)
        fadeRunnable = null
        activePlayer?.let { player ->
            runCatching { if (player.isPlaying) player.stop() }
            runCatching { player.release() }
        }
        activePlayer = null
        runCatching { resolveVibrator(context)?.cancel() }
    }

    private fun startVibration(context: Context) {
        runCatching {
            val pattern = longArrayOf(0, 500, 350, 500)
            val vibrator = resolveVibrator(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        }
    }

    private fun resolveVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private const val FADE_IN_DURATION_MS = 20_000L
    private const val FADE_STEP_MS = 200L
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val alarmId = intent.getLongExtra(EXTRA_ALARM_ID, -1L)
        if (alarmId <= 0L) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val locContext = AppLocaleManager.localizedContext(appContext)
        NotificationChannels.ensureCreated(locContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = DaylightLocalRepository(DaylightDatabase.getInstance(appContext))
                val scheduler = AndroidAlarmScheduler(appContext)
                val now = System.currentTimeMillis()
                val notifManager = appContext.getSystemService(NotificationManager::class.java)

                when (action) {
                    ACTION_FIRE_ALARM -> {
                        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
                        val alarm = repo.getAlarm(alarmId) ?: return@launch
                        if (!isSnooze) {
                            if (alarm.repeatDays.isNotEmpty()) {
                                val nextMs = scheduler.scheduleAlarm(alarm, now + 60_000L)
                                repo.upsertAlarm(alarm, nextMs)
                            } else {
                                repo.upsertAlarm(alarm.copy(enabled = false), null)
                            }
                        }

                        val timeStr = AlarmScheduleCalculator.formatShortEventTime(now)
                        val label = alarm.label.ifBlank { locContext.getString(R.string.alarm_default_label) }
                        repo.logNotification(
                            id = now,
                            title = locContext.getString(R.string.notif_alarm_fired_title, label),
                            message = if (isSnooze) {
                                locContext.getString(R.string.notif_alarm_snoozed_fired_msg, timeStr)
                            } else {
                                locContext.getString(R.string.notif_alarm_fired_msg, timeStr)
                            },
                            timeLabel = timeStr,
                            category = NotificationCategory.ALARM,
                            targetRoute = AppRoute.ALARMS,
                            unread = true,
                            createdAtEpochMs = now
                        )

                        AlarmRingPlayer.start(appContext, alarm.vibration, alarm.volume, alarm.fadeIn)
                        scheduler.scheduleAlarmAutoStop(
                            alarm.id,
                            now + alarm.autoStopMinutes.coerceIn(1, 120) * 60_000L
                        )
                        postAlarmNotification(locContext, notifManager, alarmId, label, alarm.snoozeMinutes)
                    }

                    ACTION_SNOOZE_ALARM -> {
                        AlarmRingPlayer.stop(appContext)
                        scheduler.cancelAlarmAutoStop(alarmId)
                        notifManager?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + alarmId.toInt())
                        val alarm = repo.getAlarm(alarmId) ?: return@launch
                        val trigger = AlarmScheduleCalculator.computeSnoozeTrigger(now, alarm.snoozeMinutes)
                        scheduler.scheduleSnooze(alarm, trigger)
                        val timeStr = AlarmScheduleCalculator.formatShortEventTime(now)
                        repo.logNotification(
                            id = now,
                            title = locContext.getString(R.string.notif_alarm_snoozed_title, alarm.label),
                            message = locContext.getString(R.string.alarm_snoozed_toast, alarm.snoozeMinutes),
                            timeLabel = timeStr,
                            category = NotificationCategory.ALARM,
                            targetRoute = AppRoute.ALARMS,
                            unread = false,
                            createdAtEpochMs = now
                        )
                    }

                    ACTION_DISMISS_ALARM -> {
                        AlarmRingPlayer.stop(appContext)
                        scheduler.cancelAlarmAutoStop(alarmId)
                        notifManager?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + alarmId.toInt())
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postAlarmNotification(
        context: Context,
        notifManager: NotificationManager?,
        alarmId: Long,
        label: String,
        snoozeMinutes: Int
    ) {
        if (notifManager == null) return
        if (!PlatformCapabilities.inspect(context).notificationsGranted) return

        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_ALARM_ID, alarmId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPending = PendingIntent.getActivity(
            context,
            40_000 + (alarmId % 5_000L).toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_SNOOZE_ALARM
            putExtra(EXTRA_ALARM_ID, alarmId)
        }
        val snoozePending = PendingIntent.getBroadcast(
            context,
            45_000 + (alarmId % 5_000L).toInt(),
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_DISMISS_ALARM
            putExtra(EXTRA_ALARM_ID, alarmId)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            50_000 + (alarmId % 5_000L).toInt(),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(label)
            .setContentText(context.getString(R.string.notif_alarm_ringing_now))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openPending)
            .setFullScreenIntent(openPending, true)
            .addAction(0, context.getString(R.string.alarm_snooze_button, snoozeMinutes), snoozePending)
            .addAction(0, context.getString(R.string.action_stop), dismissPending)
            .setDeleteIntent(dismissPending)
            .build()

        runCatching {
            notifManager.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + alarmId.toInt(), notification)
        }
    }

    companion object {
        const val ACTION_FIRE_ALARM = "com.example.action.FIRE_ALARM"
        const val ACTION_SNOOZE_ALARM = "com.example.action.SNOOZE_ALARM"
        const val ACTION_DISMISS_ALARM = "com.example.action.DISMISS_ALARM"
        const val EXTRA_ALARM_ID = "extra_alarm_id"
        const val EXTRA_IS_SNOOZE = "extra_is_snooze"
        const val EXTRA_ALARM_LABEL = "extra_alarm_label"
        const val EXTRA_OPEN_ALARM_ID = "extra_open_alarm_id"
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val timerId = intent.getLongExtra(EXTRA_TIMER_ID, -1L)
        if (timerId <= 0L) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val locContext = AppLocaleManager.localizedContext(appContext)
        NotificationChannels.ensureCreated(locContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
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
                        repo.recordTimerCompletion(
                            timer = timer,
                            completedAtEpochMs = now,
                            label = locContext.getString(R.string.timer_completed_at, timeStr)
                        )
                        repo.logNotification(
                            id = now,
                            title = locContext.getString(R.string.notif_timer_done_title, timer.name),
                            message = locContext.getString(R.string.timer_completed_at, timeStr),
                            timeLabel = timeStr,
                            category = NotificationCategory.SYSTEM,
                            targetRoute = AppRoute.TIMERS,
                            unread = true,
                            createdAtEpochMs = now
                        )
                        postTimerNotification(locContext, notifManager, timer.id, timer.name)
                    }

                    ACTION_REPEAT_TIMER -> {
                        notifManager?.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt())
                        val timer = repo.getTimer(timerId) ?: return@launch
                        val deadline = now + timer.totalSeconds * 1000L
                        val restarted = timer.copy(
                            running = true,
                            remainingSeconds = timer.totalSeconds,
                            deadlineEpochMs = deadline,
                            firedDeadlineEpochMs = null
                        )
                        repo.upsertTimer(restarted)
                        scheduler.scheduleTimer(restarted)
                    }

                    ACTION_DISMISS_TIMER -> {
                        notifManager?.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt())
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postTimerNotification(
        context: Context,
        notifManager: NotificationManager?,
        timerId: Long,
        name: String
    ) {
        if (notifManager == null) return
        if (!PlatformCapabilities.inspect(context).notificationsGranted) return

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
            .setContentTitle(context.getString(R.string.notif_timer_done_title, name))
            .setContentText(context.getString(R.string.notif_timer_done_msg))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, context.getString(R.string.action_repeat), repeatPending)
            .addAction(0, context.getString(R.string.action_done), dismissPending)
            .build()

        runCatching {
            notifManager.notify(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt(), notification)
        }
    }

    companion object {
        const val ACTION_FIRE_TIMER = "com.example.action.FIRE_TIMER"
        const val ACTION_REPEAT_TIMER = "com.example.action.REPEAT_TIMER"
        const val ACTION_DISMISS_TIMER = "com.example.action.DISMISS_TIMER"
        const val EXTRA_TIMER_ID = "extra_timer_id"
        const val EXTRA_DEADLINE_MS = "extra_deadline_ms"
        const val EXTRA_OPEN_TIMER_ID = "extra_open_timer_id"
    }
}

/**
 * Reschedules all enabled alarms and active timers after reboot, timezone change,
 * manual time change, or app update.
 */
class SystemTimeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val locContext = AppLocaleManager.localizedContext(appContext)
        NotificationChannels.ensureCreated(locContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = DaylightLocalRepository(DaylightDatabase.getInstance(appContext))
                val scheduler = AndroidAlarmScheduler(appContext)
                val now = System.currentTimeMillis()

                repo.getAllAlarms().forEach { alarm ->
                    if (alarm.enabled) {
                        val nextMs = scheduler.scheduleAlarm(alarm, now)
                        repo.upsertAlarm(alarm, nextMs)
                    } else {
                        scheduler.cancelAlarm(alarm.id)
                    }
                }

                repo.getAllTimers().forEach { timer ->
                    if (timer.running && timer.deadlineEpochMs != null) {
                        if (timer.deadlineEpochMs > now) {
                            scheduler.scheduleTimer(timer)
                        } else if (TimerStateCalculator.shouldFireCompletion(
                                running = true,
                                deadlineEpochMs = timer.deadlineEpochMs,
                                firedDeadlineEpochMs = timer.firedDeadlineEpochMs,
                                nowEpochMs = now
                            )
                        ) {
                            val timeStr = AlarmScheduleCalculator.formatShortEventTime(now)
                            repo.recordTimerCompletion(
                                timer = timer,
                                completedAtEpochMs = now,
                                label = locContext.getString(R.string.timer_completed_at, timeStr)
                            )
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED
        )
    }
}
