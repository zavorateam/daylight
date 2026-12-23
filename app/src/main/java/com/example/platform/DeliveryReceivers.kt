package com.example.platform

import android.app.AlarmManager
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
import androidx.core.content.ContextCompat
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
    private var autoStopFallbackRunnable: Runnable? = null

    /**
     * Test hook allowing Robolectric tests to verify owner-scoped audio start/stop/error
     * handling without requiring a real system ringtone codec.
     */
    @Volatile
    internal var onAudioEventForTest: ((String) -> Unit)? = null

    fun currentOwner(): Pair<Long, Long> = ownerAlarmId to ownerToken

    /** True when this process already attempted the active owner's playback/fallback. */
    fun hasPlayerFor(alarmId: Long, generationToken: Long): Boolean =
        ownerAlarmId == alarmId && ownerToken == generationToken

    internal fun hasAutoStopFallbackForTest(): Boolean = autoStopFallbackRunnable != null

    /** In-process last resort when AlarmManager refuses both exact and inexact auto-stop. */
    fun scheduleAutoStopFallback(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        delayMs: Long
    ) {
        val appContext = context.applicationContext
        ActiveAlarmStateStore.runIfCurrentRingingOwner(appContext, alarmId, generationToken) {
            autoStopFallbackRunnable?.let(mainHandler::removeCallbacks)
            val task = Runnable {
                val result = ActiveAlarmStateStore.clearIfMatchesResult(
                    appContext,
                    alarmId,
                    generationToken,
                    ActiveAlarmPhase.AUTO_STOPPED,
                    forceTransientTerminalOnFailure = true
                )
                if (result == ActiveAlarmClearResult.PERSISTED ||
                    result == ActiveAlarmClearResult.TRANSIENT_TERMINAL
                ) {
                    stop(appContext, alarmId, generationToken)
                    ActiveAlarmStateStore.runIfNoRingingOwner(appContext) {
                        appContext.getSystemService(NotificationManager::class.java)?.apply {
                            cancel(AlarmReceiver.notificationTag(alarmId, generationToken), NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                            cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                        }
                    }
                }
            }
            autoStopFallbackRunnable = task
            mainHandler.postDelayed(task, delayMs.coerceAtLeast(1_000L))
        }
    }

    fun start(
        context: Context,
        vibrate: Boolean,
        volumePercent: Int,
        fadeIn: Boolean,
        alarmId: Long = -1L,
        generationToken: Long = 0L,
        dawnMode: Boolean = false,
        autoStopFallbackDelayMs: Long? = null
    ) {
        val appContext = context.applicationContext
        mainHandler.post {
            if (alarmId > 0L) {
                val persistedOwner = ActiveAlarmStateStore.readActive(appContext)
                if (persistedOwner == null || !ActiveAlarmStateStore.matchesOwner(persistedOwner, alarmId, generationToken)) {
                    onAudioEventForTest?.invoke("stale-start-rejected:$alarmId:$generationToken")
                    return@post
                }
            }
            // Idempotent start if same owner is already active
            if (alarmId > 0L && generationToken > 0L &&
                ownerAlarmId == alarmId && ownerToken == generationToken && activePlayer != null
            ) {
                autoStopFallbackDelayMs?.let { delay ->
                    scheduleAutoStopFallback(appContext, alarmId, generationToken, delay)
                }
                return@post
            }
            stopOnMain(appContext, targetAlarmId = null, targetToken = null)
            ownerAlarmId = alarmId
            ownerToken = generationToken
            autoStopFallbackDelayMs?.takeIf { alarmId > 0L && generationToken > 0L }?.let { delay ->
                // Install only after stopOnMain(), which removes the previous owner's
                // fallback. This keeps the new generation's fallback alive.
                scheduleAutoStopFallback(appContext, alarmId, generationToken, delay)
            }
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
                    val vibrationStarted = startVibration(appContext)
                    if (alarmId > 0L) {
                        ActiveAlarmStateStore.updateAudioStatus(
                            appContext,
                            alarmId,
                            generationToken,
                            if (vibrationStarted) ActiveAlarmAudioStatus.VIBRATING_ONLY else ActiveAlarmAudioStatus.ERROR,
                            error = if (vibrationStarted) "No system alarm tone URI" else "No system alarm tone URI and vibration unavailable"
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

    /** Starts the media-playback foreground service for production alarm delivery. */
    fun startForeground(
        context: Context,
        vibrate: Boolean,
        volumePercent: Int,
        fadeIn: Boolean,
        alarmId: Long,
        generationToken: Long,
        dawnMode: Boolean,
        autoStopFallbackDelayMs: Long?,
        label: String,
        snoozeMinutes: Int
    ): Boolean {
        val intent = Intent(context.applicationContext, AlarmPlaybackService::class.java).apply {
            action = AlarmPlaybackService.ACTION_START
            putExtra(AlarmPlaybackService.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmPlaybackService.EXTRA_GENERATION_TOKEN, generationToken)
            putExtra(AlarmPlaybackService.EXTRA_VIBRATE, vibrate)
            putExtra(AlarmPlaybackService.EXTRA_VOLUME, volumePercent)
            putExtra(AlarmPlaybackService.EXTRA_FADE_IN, fadeIn)
            putExtra(AlarmPlaybackService.EXTRA_DAWN_MODE, dawnMode)
            putExtra(AlarmPlaybackService.EXTRA_AUTO_STOP_FALLBACK_MS, autoStopFallbackDelayMs ?: 0L)
            putExtra(AlarmPlaybackService.EXTRA_LABEL, label)
            putExtra(AlarmPlaybackService.EXTRA_SNOOZE_MINUTES, snoozeMinutes)
        }
        return runCatching {
            ContextCompat.startForegroundService(context.applicationContext, intent)
            true
        }.getOrElse { error ->
            Log.w(TAG, "Foreground playback service unavailable; attempting in-process playback", error)
            start(
                context, vibrate, volumePercent, fadeIn, alarmId, generationToken,
                dawnMode, autoStopFallbackDelayMs
            )
            false
        }
    }

    /**
     * Stops playback only if [alarmId] and [generationToken] match the current owner
     * (or, when [alarmId] is null, only when no RINGING owner exists).
     */
    fun stop(context: Context, alarmId: Long? = null, generationToken: Long? = null) {
        val appContext = context.applicationContext
        mainHandler.post {
            if (alarmId != null && alarmId > 0L) {
                val inProcessMatches = ownerAlarmId == alarmId &&
                    ((ownerToken <= 0L && (generationToken == null || generationToken <= 0L)) ||
                        (ownerToken > 0L && generationToken == ownerToken))
                val persisted = ActiveAlarmStateStore.read(appContext)
                val persistedMatches = ActiveAlarmStateStore.matchesOwner(
                    persisted, alarmId, generationToken ?: 0L
                )
                if (!inProcessMatches && !persistedMatches) return@post
                stopOnMain(appContext, alarmId, generationToken)
                ActiveAlarmStateStore.runIfNoDifferentRingingOwner(
                    appContext, alarmId, generationToken ?: 0L
                ) {
                    appContext.stopService(Intent(appContext, AlarmPlaybackService::class.java))
                }
                return@post
            }
            ActiveAlarmStateStore.runIfNoRingingOwner(appContext) {
                stopOnMain(appContext, alarmId, generationToken)
                appContext.stopService(Intent(appContext, AlarmPlaybackService::class.java))
            }
        }
    }

    internal fun stopFromService(context: Context, alarmId: Long, generationToken: Long) {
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
        val vibrationStarted = vibrate && startVibration(context.applicationContext)
        ActiveAlarmStateStore.updateAudioStatus(
            context.applicationContext,
            alarmId,
            generationToken,
            if (vibrationStarted) ActiveAlarmAudioStatus.VIBRATING_ONLY else ActiveAlarmAudioStatus.ERROR,
            error = if (vibrationStarted) message else "$message; vibration unavailable"
        )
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
        var handled = false
        val ownerMatched = alarmId > 0L && ActiveAlarmStateStore.runIfCurrentRingingOwner(
            appContext, alarmId, generationToken
        ) {
            if (activePlayer === failed && ownerAlarmId == alarmId && ownerToken == generationToken) {
                handled = true
                Log.w(TAG, "Alarm audio error for id=$alarmId token=$generationToken: $detail")
                fadeRunnable?.let(mainHandler::removeCallbacks)
                fadeRunnable = null
                activePlayer = null
            }
        }
        if (!ownerMatched || !handled) {
            // A delayed callback from a replaced generation must never start its
            // vibration pattern over the newer owner's alarm.
            if (activePlayer === failed) {
                fadeRunnable?.let(mainHandler::removeCallbacks)
                fadeRunnable = null
                activePlayer = null
                if (ownerAlarmId == alarmId && ownerToken == generationToken) {
                    ownerAlarmId = -1L
                    ownerToken = 0L
                }
            }
            runCatching { failed.release() }
            return
        }
        runCatching { failed.release() }
        var vibrationStarted = false
        var statusUpdated = false
        val stillCurrentOwner = ActiveAlarmStateStore.runIfCurrentRingingOwner(
            appContext, alarmId, generationToken
        ) {
            if (ownerAlarmId == alarmId && ownerToken == generationToken) {
                statusUpdated = true
                vibrationStarted = vibrate && startVibration(appContext)
                ActiveAlarmStateStore.updateAudioStatus(
                    appContext,
                    alarmId,
                    generationToken,
                    if (vibrationStarted) ActiveAlarmAudioStatus.VIBRATING_ONLY else ActiveAlarmAudioStatus.ERROR,
                    error = if (vibrationStarted) detail ?: "Audio playback failed" else "${detail ?: "Audio playback failed"}; vibration unavailable"
                )
            }
        }
        if (!stillCurrentOwner || !statusUpdated) return
        onAudioEventForTest?.invoke("error:$alarmId:$generationToken:${detail.orEmpty()}")
    }

    internal fun handlePlayerErrorForTest(
        context: Context,
        failed: MediaPlayer,
        alarmId: Long,
        generationToken: Long,
        vibrate: Boolean,
        detail: String?
    ) = handlePlayerError(context.applicationContext, failed, alarmId, generationToken, vibrate, detail)

    private fun stopOnMain(context: Context, targetAlarmId: Long?, targetToken: Long?) {
        if (targetAlarmId != null && targetAlarmId > 0L && ownerAlarmId > 0L) {
            if (ownerAlarmId != targetAlarmId) return
            if (ownerToken > 0L && (targetToken == null || targetToken <= 0L || ownerToken != targetToken)) return
            if (ownerToken <= 0L && targetToken != null && targetToken > 0L) return
        }
        fadeRunnable?.let(mainHandler::removeCallbacks)
        fadeRunnable = null
        autoStopFallbackRunnable?.let(mainHandler::removeCallbacks)
        autoStopFallbackRunnable = null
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

    private fun startVibration(context: Context): Boolean {
        return runCatching {
            val pattern = longArrayOf(0, 500, 350, 500)
            val vibrator = resolveVibrator(context) ?: return false
            if (!vibrator.hasVibrator()) return false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, 0)
            }
            true
        }.getOrDefault(false)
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

        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Keep all fallible setup after goAsync inside the completion guard.
                // Locale or channel initialization must never leak the BroadcastReceiver
                // pending result if the platform rejects a setup operation.
                val locContext = AppLocaleManager.localizedContext(appContext)
                NotificationChannels.ensureCreated(locContext)
                val repo = DaylightLocalRepository(DaylightDatabase.getInstance(appContext))
                val scheduler = AndroidAlarmScheduler(appContext)
                val now = System.currentTimeMillis()
                val elapsedNow = SystemClock.elapsedRealtime()
                val notifManager = appContext.getSystemService(NotificationManager::class.java)
                val incomingToken = intent.getLongExtra(EXTRA_GENERATION_TOKEN, 0L)

                when (action) {
                    ACTION_FIRE_ALARM -> {
                        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
                        val alarmEntity = repo.getAlarmEntity(alarmId) ?: return@launch
                        val alarm = alarmEntity.toDomain()
                        val triggerEpoch = intent.getLongExtra(EXTRA_TRIGGER_EPOCH_MS, 0L)
                        if (triggerEpoch <= 0L) return@launch
                        if (isSnooze) {
                            val persisted = ActiveAlarmStateStore.read(appContext)
                            if (!AlarmDeliveryValidation.acceptsSnoozeFire(persisted, alarmId, triggerEpoch)) return@launch
                        } else {
                            if (!AlarmDeliveryValidation.acceptsScheduledFire(
                                    alarmEntity.enabled,
                                    alarmEntity.nextTriggerEpochMs,
                                    triggerEpoch
                                )
                            ) return@launch
                        }
                        val timeStr = AlarmScheduleCalculator.formatShortEventTime(now)
                        val label = alarm.label.ifBlank { locContext.getString(R.string.alarm_default_label) }
                        val token = ActiveAlarmStateStore.nextToken(now)
                        // Duplicate detection and publishing are one synchronized store
                        // transition; two concurrent receiver deliveries cannot both win.
                        val claim = ActiveAlarmStateStore.claimRinging(
                            appContext,
                            ActiveAlarmRecord(
                                alarmId = alarm.id,
                                label = label,
                                startedAtEpochMs = now,
                                startedAtElapsedMs = elapsedNow,
                                triggerEpochMs = triggerEpoch,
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
                        val activeRecord = claim.record ?: run {
                            // FIRST-WINS: a distinct occurrence that loses the active
                            // slot is consumed, not queued for an unexpected later ring.
                            // A failed durable claim is different: leave its schedule
                            // untouched so a later delivery can retry safely.
                            if (claim.status == ActiveAlarmClaimStatus.ACTIVE_OWNER && !isSnooze) {
                                runCatching {
                                    if (alarm.repeatDays.isNotEmpty()) {
                                        val nextMs = scheduler.scheduleAlarm(alarm, now + 60_000L)
                                        repo.upsertAlarm(alarm, nextMs)
                                    } else {
                                        repo.upsertAlarm(alarm.copy(enabled = false), null)
                                    }
                                }
                            }
                            return@launch
                        }

                        // Establish delivery safety before any non-critical Room or
                        // notification work. A DB/log failure must not leave a claimed
                        // RINGING record without its timeout or audio attempt.
                        val autoStopScheduled = runCatching {
                            scheduler.scheduleAlarmAutoStop(
                                alarm.id,
                                now + alarm.autoStopMinutes.coerceIn(1, 120) * 60_000L,
                                generationToken = activeRecord.generationToken
                            )
                        }.getOrDefault(false)

                        AlarmRingPlayer.startForeground(
                            context = appContext,
                            vibrate = alarm.vibration,
                            volumePercent = alarm.volume,
                            fadeIn = alarm.fadeIn,
                            alarmId = alarm.id,
                            generationToken = activeRecord.generationToken,
                            dawnMode = alarm.dawnMode,
                            autoStopFallbackDelayMs = if (!autoStopScheduled) {
                                (activeRecord.startedAtEpochMs + alarm.autoStopMinutes.coerceIn(1, 120) * 60_000L -
                                    System.currentTimeMillis()).coerceAtLeast(1_000L)
                            } else null,
                            label = alarm.label,
                            snoozeMinutes = alarm.snoozeMinutes
                        )

                        runCatching {
                            if (!isSnooze) {
                                if (alarm.repeatDays.isNotEmpty()) {
                                    val nextMs = scheduler.scheduleAlarm(alarm, now + 60_000L)
                                    repo.upsertAlarm(alarm, nextMs)
                                } else {
                                    repo.upsertAlarm(alarm.copy(enabled = false), null)
                                }
                            }
                        }

                        runCatching { repo.logNotification(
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
                        ) }

                        val posted = postAlarmNotification(
                            context = locContext,
                            notifManager = notifManager,
                            alarmId = alarmId,
                            label = label,
                            snoozeMinutes = alarm.snoozeMinutes,
                            generationToken = activeRecord.generationToken
                        )
                        runCatching {
                            ActiveAlarmStateStore.updateNotificationPosted(
                                appContext,
                                alarmId,
                                activeRecord.generationToken,
                                posted
                            )
                        }
                        runCatching { WidgetUpdateCoordinator.refreshAll(appContext) }
                    }

                    ACTION_SNOOZE_ALARM -> {
                        val alarm = repo.getAlarm(alarmId) ?: return@launch
                        val trigger = AlarmScheduleCalculator.computeSnoozeTrigger(now, alarm.snoozeMinutes)
                        val snoozeResult = ActiveAlarmStateStore.snoozeIfMatches(
                            appContext,
                            alarmId,
                            incomingToken,
                            trigger,
                            scheduleSnooze = { scheduler.scheduleSnooze(alarm, trigger) },
                            cancelSnooze = { scheduler.cancelSnooze(alarmId) }
                        )
                        // The store serializes schedule + durable state transition. If
                        // either fails, the current ring and its auto-stop remain active.
                        if (snoozeResult != ActiveAlarmClearResult.PERSISTED) return@launch

                        AlarmRingPlayer.stop(appContext, alarmId, incomingToken.takeIf { it > 0L })
                        scheduler.cancelAlarmAutoStop(alarmId, incomingToken)
                        ActiveAlarmStateStore.runIfNoRingingOwner(appContext) {
                            notifManager?.apply {
                                cancel(notificationTag(alarmId, incomingToken), NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                                cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                            }
                        }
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
                        val clearResult = ActiveAlarmStateStore.clearIfMatchesResult(
                            appContext,
                            alarmId,
                            incomingToken,
                            terminal,
                            forceTransientTerminalOnFailure = isAutoStop
                        )
                        if (clearResult != ActiveAlarmClearResult.PERSISTED &&
                            clearResult != ActiveAlarmClearResult.TRANSIENT_TERMINAL
                        ) return@launch

                        AlarmRingPlayer.stop(appContext, alarmId, incomingToken.takeIf { it > 0L })
                        scheduler.cancelAlarmAutoStop(alarmId, incomingToken)
                        ActiveAlarmStateStore.runIfNoRingingOwner(appContext) {
                            notifManager?.apply {
                                cancel(notificationTag(alarmId, incomingToken), NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                                cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                            }
                        }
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
                try {
                    pendingResult.finish()
                } finally {
                    onReceiverFinishedForTest()
                }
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
        val notification = AlarmNotificationFactory.build(context, alarmId, label, snoozeMinutes, generationToken)
        // This tag is generation-specific, so removing it cannot affect a newer owner.
        runCatching {
            notifManager.cancel(notificationTag(alarmId, generationToken), NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
        }
        var posted = false
        val ownerMatched = ActiveAlarmStateStore.runIfCurrentRingingOwner(context, alarmId, generationToken) {
            posted = runCatching {
                notifManager.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID, notification)
                true
            }.getOrDefault(false)
        }
        return ownerMatched && posted
    }

    companion object {
        /** Test-only signal to await goAsync completion without timing-based sleeps. */
        @Volatile
        internal var onReceiverFinishedForTest: () -> Unit = {}

        fun notificationTag(alarmId: Long, generationToken: Long): String =
            "daylight_alarm_${alarmId}_$generationToken"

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
        if (!isSupportedAction(action)) return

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
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )

        internal fun isSupportedAction(action: String): Boolean = action in SUPPORTED_ACTIONS
    }
}
