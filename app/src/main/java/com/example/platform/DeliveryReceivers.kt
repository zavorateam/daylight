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
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.domain.TimerStateCalculator
import com.example.platform.widgets.WidgetUpdateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Coordinates owner-scoped active alarm ringtone and vibration playback across Activity
 * and BroadcastReceivers. A stale stop request for alarm A (or an older generation token)
 * cannot stop alarm B.
 */
object AlarmRingPlayer {
    private const val TAG = "AlarmRingPlayer"

    @Volatile
    private var activePlayer: MediaPlayer? = null

    @Volatile
    private var ownerAlarmId: Long = -1L

    @Volatile
    private var ownerToken: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var fadeRunnable: Runnable? = null

    /**
     * Test hook allowing Robolectric tests to verify owner-scoped audio start/stop/error
     * handling without requiring a real system ringtone codec.
     */
    @Volatile
    internal var onAudioEventForTest: ((String) -> Unit)? = null

    fun currentOwner(): Pair<Long, Long> = ownerAlarmId to ownerToken

    fun start(
        context: Context,
        vibrate: Boolean,
        volumePercent: Int,
        fadeIn: Boolean,
        alarmId: Long = -1L,
        generationToken: Long = 0L,
        dawnMode: Boolean = false
    ) {
        val appContext = context.applicationContext
        mainHandler.post {
            // Idempotent start if same owner is already active
            if (alarmId > 0L && generationToken > 0L &&
                ownerAlarmId == alarmId && ownerToken == generationToken && activePlayer != null
            ) {
                return@post
            }
            stopOnMain(appContext, targetAlarmId = null, targetToken = null)
            ownerAlarmId = alarmId
            ownerToken = generationToken
            val effectiveFade = fadeIn || dawnMode
            val fadeDurationMs = if (dawnMode) DAWN_FADE_IN_DURATION_MS else FADE_IN_DURATION_MS

            if (alarmId > 0L) {
                ActiveAlarmStateStore.updateAudioStatus(
                    appContext, alarmId, generationToken, ActiveAlarmAudioStatus.STARTING
                )
            }

            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            if (uri == null) {
                if (vibrate) {
                    startVibration(appContext)
                    if (alarmId > 0L) {
                        ActiveAlarmStateStore.updateAudioStatus(
                            appContext, alarmId, generationToken, ActiveAlarmAudioStatus.VIBRATING_ONLY,
                            error = "No system alarm tone URI"
                        )
                    }
                } else if (alarmId > 0L) {
                    ActiveAlarmStateStore.updateAudioStatus(
                        appContext, alarmId, generationToken, ActiveAlarmAudioStatus.ERROR,
                        error = "No system alarm tone URI"
                    )
                }
                onAudioEventForTest?.invoke("no_uri:$alarmId:$generationToken")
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
                player.setDataSource(appContext, uri)
                player.isLooping = true
                player.setVolume(if (effectiveFade) 0f else targetVolume, if (effectiveFade) 0f else targetVolume)
                player.setOnPreparedListener { prepared ->
                    if (activePlayer !== player || ownerAlarmId != alarmId || ownerToken != generationToken) {
                        runCatching { prepared.release() }
                        return@setOnPreparedListener
                    }
                    runCatching {
                        prepared.start()
                        if (alarmId > 0L) {
                            ActiveAlarmStateStore.updateAudioStatus(
                                appContext, alarmId, generationToken, ActiveAlarmAudioStatus.PLAYING
                            )
                        }
                        onAudioEventForTest?.invoke("playing:$alarmId:$generationToken")
                    }.onFailure { err ->
                        handlePlayerError(appContext, player, alarmId, generationToken, vibrate, err.message)
                        return@setOnPreparedListener
                    }
                    if (effectiveFade && targetVolume > 0f) {
                        val startedAt = SystemClock.elapsedRealtime()
                        val ramp = object : Runnable {
                            override fun run() {
                                if (activePlayer !== player || ownerAlarmId != alarmId || ownerToken != generationToken) {
                                    return
                                }
                                val progress = ((SystemClock.elapsedRealtime() - startedAt).toFloat() /
                                    fadeDurationMs).coerceIn(0f, 1f)
                                val curved = if (dawnMode) progress * progress else progress
                                runCatching { player.setVolume(targetVolume * curved, targetVolume * curved) }
                                if (progress < 1f) {
                                    mainHandler.postDelayed(this, FADE_STEP_MS)
                                } else {
                                    fadeRunnable = null
                                }
                            }
                        }
                        fadeRunnable = ramp
                        mainHandler.post(ramp)
                    }
                }
                player.setOnErrorListener { failed, what, extra ->
                    handlePlayerError(
                        appContext,
                        failed,
                        alarmId,
                        generationToken,
                        vibrate,
                        "MediaPlayer error ($what/$extra)"
                    )
                    true
                }
                activePlayer = player
                player.prepareAsync()
            } catch (err: Throwable) {
                handlePlayerError(appContext, player, alarmId, generationToken, vibrate, err.message)
            }

            if (vibrate) startVibration(appContext) else runCatching { resolveVibrator(appContext)?.cancel() }
        }
    }

    /**
     * Stops playback only if [alarmId] and [generationToken] match the current owner
     * (or unconditionally when [alarmId] is null).
     */
    fun stop(context: Context, alarmId: Long? = null, generationToken: Long? = null) {
        val appContext = context.applicationContext
        mainHandler.post { stopOnMain(appContext, alarmId, generationToken) }
    }

    internal fun simulateErrorForTest(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        vibrate: Boolean,
        message: String
    ) {
        ActiveAlarmStateStore.updateAudioStatus(
            context.applicationContext,
            alarmId,
            generationToken,
            if (vibrate) ActiveAlarmAudioStatus.VIBRATING_ONLY else ActiveAlarmAudioStatus.ERROR,
            error = message
        )
        if (vibrate) startVibration(context.applicationContext)
        onAudioEventForTest?.invoke("error:$alarmId:$generationToken:$message")
    }

    private fun handlePlayerError(
        appContext: Context,
        failed: MediaPlayer,
        alarmId: Long,
        generationToken: Long,
        vibrate: Boolean,
        detail: String?
    ) {
        Log.w(TAG, "Alarm audio error for id=$alarmId token=$generationToken: $detail")
        if (activePlayer === failed) {
            fadeRunnable?.let(mainHandler::removeCallbacks)
            fadeRunnable = null
            activePlayer = null
        }
        runCatching { failed.release() }
        if (alarmId > 0L) {
            ActiveAlarmStateStore.updateAudioStatus(
                appContext,
                alarmId,
                generationToken,
                if (vibrate) ActiveAlarmAudioStatus.VIBRATING_ONLY else ActiveAlarmAudioStatus.ERROR,
                error = detail ?: "Audio playback failed"
            )
        }
        onAudioEventForTest?.invoke("error:$alarmId:$generationToken:${detail.orEmpty()}")
    }

    private fun stopOnMain(context: Context, targetAlarmId: Long?, targetToken: Long?) {
        if (targetAlarmId != null && targetAlarmId > 0L && ownerAlarmId > 0L) {
            if (ownerAlarmId != targetAlarmId) return
            if (targetToken != null && targetToken > 0L && ownerToken > 0L && ownerToken != targetToken) return
        }
        fadeRunnable?.let(mainHandler::removeCallbacks)
        fadeRunnable = null
        activePlayer?.let { player ->
            runCatching { if (player.isPlaying) player.stop() }
            runCatching { player.release() }
        }
        activePlayer = null
        val stoppedId = ownerAlarmId
        val stoppedToken = ownerToken
        ownerAlarmId = -1L
        ownerToken = 0L
        runCatching { resolveVibrator(context)?.cancel() }
        if (stoppedId > 0L) {
            onAudioEventForTest?.invoke("stopped:$stoppedId:$stoppedToken")
        }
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
    private const val DAWN_FADE_IN_DURATION_MS = 45_000L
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
                val elapsedNow = SystemClock.elapsedRealtime()
                val notifManager = appContext.getSystemService(NotificationManager::class.java)
                val incomingToken = intent.getLongExtra(EXTRA_GENERATION_TOKEN, 0L)

                when (action) {
                    ACTION_FIRE_ALARM -> {
                        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
                        val alarm = repo.getAlarm(alarmId) ?: return@launch

                        // Guard against duplicate delivery of the exact same trigger instant
                        val triggerEpoch = intent.getLongExtra(EXTRA_TRIGGER_EPOCH_MS, 0L)
                        val existingActive = ActiveAlarmStateStore.readActive(appContext)
                        if (existingActive != null && existingActive.alarmId == alarmId &&
                            triggerEpoch > 0L && kotlin.math.abs(existingActive.startedAtEpochMs - triggerEpoch) < 2_000L
                        ) {
                            return@launch
                        }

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
                        val token = ActiveAlarmStateStore.nextToken(now)
                        val activeRecord = ActiveAlarmStateStore.markRinging(
                            appContext,
                            ActiveAlarmRecord(
                                alarmId = alarm.id,
                                label = label,
                                startedAtEpochMs = now,
                                startedAtElapsedMs = elapsedNow,
                                isSnooze = isSnooze,
                                dawnMode = alarm.dawnMode,
                                snoozeMinutes = alarm.snoozeMinutes,
                                autoStopMinutes = alarm.autoStopMinutes,
                                volume = alarm.volume,
                                vibration = alarm.vibration,
                                fadeIn = alarm.fadeIn,
                                generationToken = token,
                                phase = ActiveAlarmPhase.RINGING,
                                audioStatus = ActiveAlarmAudioStatus.STARTING,
                                notificationPosted = false
                            )
                        )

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

                        scheduler.scheduleAlarmAutoStop(
                            alarm.id,
                            now + alarm.autoStopMinutes.coerceIn(1, 120) * 60_000L,
                            generationToken = activeRecord.generationToken
                        )

                        val posted = postAlarmNotification(
                            context = locContext,
                            notifManager = notifManager,
                            alarmId = alarmId,
                            label = label,
                            snoozeMinutes = alarm.snoozeMinutes,
                            generationToken = activeRecord.generationToken
                        )
                        ActiveAlarmStateStore.updateNotificationPosted(
                            appContext,
                            alarmId,
                            activeRecord.generationToken,
                            posted
                        )

                        // Start audio/vibration with honest owner tracking even when notifications are denied
                        // so active state store faithfully reflects audioStatus and UI opens immediately on launch.
                        AlarmRingPlayer.start(
                            context = appContext,
                            vibrate = alarm.vibration,
                            volumePercent = alarm.volume,
                            fadeIn = alarm.fadeIn,
                            alarmId = alarm.id,
                            generationToken = activeRecord.generationToken,
                            dawnMode = alarm.dawnMode
                        )
                        WidgetUpdateCoordinator.refreshAll(appContext)
                    }

                    ACTION_SNOOZE_ALARM -> {
                        val cleared = ActiveAlarmStateStore.clearIfMatches(
                            appContext,
                            alarmId,
                            incomingToken,
                            ActiveAlarmPhase.SNOOZED
                        )
                        val active = ActiveAlarmStateStore.readActive(appContext)
                        if (!cleared && active != null && active.alarmId != alarmId) {
                            // Stale broadcast for a previous alarm must not silence or cancel current alarm
                            return@launch
                        }
                        if (!cleared && incomingToken > 0L) {
                            // Stale token for same alarm already dismissed/replaced
                            return@launch
                        }

                        AlarmRingPlayer.stop(appContext, alarmId, incomingToken.takeIf { it > 0L })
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
                        WidgetUpdateCoordinator.refreshAll(appContext)
                    }

                    ACTION_DISMISS_ALARM -> {
                        val isAutoStop = intent.getBooleanExtra(EXTRA_IS_AUTO_STOP, false)
                        val terminal = if (isAutoStop) ActiveAlarmPhase.AUTO_STOPPED else ActiveAlarmPhase.DISMISSED
                        val cleared = ActiveAlarmStateStore.clearIfMatches(
                            appContext,
                            alarmId,
                            incomingToken,
                            terminal
                        )
                        val active = ActiveAlarmStateStore.readActive(appContext)
                        if (!cleared && active != null && active.alarmId != alarmId) {
                            return@launch
                        }
                        if (!cleared && incomingToken > 0L) {
                            return@launch
                        }

                        AlarmRingPlayer.stop(appContext, alarmId, incomingToken.takeIf { it > 0L })
                        scheduler.cancelAlarmAutoStop(alarmId)
                        notifManager?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + alarmId.toInt())
                        if (isAutoStop) {
                            val alarm = repo.getAlarm(alarmId)
                            val label = alarm?.label?.ifBlank { locContext.getString(R.string.alarm_default_label) }
                                ?: locContext.getString(R.string.alarm_default_label)
                            val timeStr = AlarmScheduleCalculator.formatShortEventTime(now)
                            repo.logNotification(
                                id = now,
                                title = locContext.getString(R.string.notif_alarm_autostopped_title, label),
                                message = locContext.getString(R.string.notif_alarm_autostopped_msg, timeStr),
                                timeLabel = timeStr,
                                category = NotificationCategory.ALARM,
                                targetRoute = AppRoute.ALARMS,
                                unread = true,
                                createdAtEpochMs = now
                            )
                        }
                        WidgetUpdateCoordinator.refreshAll(appContext)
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
        snoozeMinutes: Int,
        generationToken: Long
    ): Boolean {
        if (notifManager == null) return false
        val capabilities = PlatformCapabilities.inspect(context)
        if (!capabilities.notificationsGranted || capabilities.alarmChannelBlocked) return false

        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(EXTRA_OPEN_ALARM_ID, alarmId)
            putExtra(EXTRA_GENERATION_TOKEN, generationToken)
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
            putExtra(EXTRA_GENERATION_TOKEN, generationToken)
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
            putExtra(EXTRA_GENERATION_TOKEN, generationToken)
        }
        val dismissPending = PendingIntent.getBroadcast(
            context,
            50_000 + (alarmId % 5_000L).toInt(),
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(label)
            .setContentText(context.getString(R.string.notif_alarm_ringing_now))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openPending)
            .addAction(0, context.getString(R.string.alarm_snooze_button, snoozeMinutes), snoozePending)
            .addAction(0, context.getString(R.string.action_stop), dismissPending)
            .setDeleteIntent(dismissPending)

        if (capabilities.fullScreenIntentAllowed) {
            builder.setFullScreenIntent(openPending, true)
        }

        return runCatching {
            notifManager.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + alarmId.toInt(), builder.build())
            true
        }.getOrDefault(false)
    }

    companion object {
        const val ACTION_FIRE_ALARM = "com.example.action.FIRE_ALARM"
        const val ACTION_SNOOZE_ALARM = "com.example.action.SNOOZE_ALARM"
        const val ACTION_DISMISS_ALARM = "com.example.action.DISMISS_ALARM"
        const val EXTRA_ALARM_ID = "extra_alarm_id"
        const val EXTRA_IS_SNOOZE = "extra_is_snooze"
        const val EXTRA_IS_AUTO_STOP = "extra_is_auto_stop"
        const val EXTRA_ALARM_LABEL = "extra_alarm_label"
        const val EXTRA_OPEN_ALARM_ID = "extra_open_alarm_id"
        const val EXTRA_GENERATION_TOKEN = "extra_generation_token"
        const val EXTRA_TRIGGER_EPOCH_MS = "extra_trigger_epoch_ms"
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
                        WidgetUpdateCoordinator.refreshAll(appContext)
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
                        WidgetUpdateCoordinator.refreshAll(appContext)
                    }

                    ACTION_DISMISS_TIMER -> {
                        notifManager?.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + timerId.toInt())
                        WidgetUpdateCoordinator.refreshAll(appContext)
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
 * Reschedules all enabled alarms and active timers after reboot, date/timezone change,
 * manual time change, or app update, and refreshes launcher widgets.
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
                WidgetUpdateCoordinator.refreshAll(appContext)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED
        )
    }
}
