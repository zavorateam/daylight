package com.example.platform

import android.app.NotificationManager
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
import androidx.core.content.ContextCompat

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
