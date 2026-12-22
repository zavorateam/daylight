package com.example.platform

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R

/**
 * Keeps alarm audio in a media-playback foreground service after the exact-alarm
 * BroadcastReceiver returns. Android's exact-alarm FGS-start exemption applies to
 * normal alarm delivery; this service is deliberately not started from BOOT_COMPLETED.
 */
class AlarmPlaybackService : Service() {
    private var foregroundActive = false
    private var serviceAlarmId = -1L
    private var serviceGenerationToken = 0L
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val record = ActiveAlarmStateStore.expireIfNeeded(applicationContext)
        if (!record.isRinging) {
            if (record.phase == ActiveAlarmPhase.AUTO_STOPPED && record.alarmId > 0L) {
                cleanupTerminalGeneration(record)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val remainingAutoStopMs = ActiveAlarmStateStore.remainingAutoStopMs(applicationContext, record)
        val expiresAt = System.currentTimeMillis() + remainingAutoStopMs
        val requestMatchesOwner = intent == null || (
            intent.action == ACTION_START &&
                intent.hasExtra(EXTRA_ALARM_ID) &&
                intent.hasExtra(EXTRA_GENERATION_TOKEN) &&
                ActiveAlarmStateStore.matchesOwner(
                    record,
                    intent.getLongExtra(EXTRA_ALARM_ID, -1L),
                    intent.getLongExtra(EXTRA_GENERATION_TOKEN, 0L)
                )
            )
        if (!requestMatchesOwner) {
            // Ignore stale starts. If this service already owns the current generation,
            // a late command from an older one must not stop the live foreground service.
            if (foregroundActive && serviceAlarmId == record.alarmId &&
                serviceGenerationToken == record.generationToken
            ) return START_STICKY
            if (foregroundActive) {
                if (removeForegroundIfNoRingingOwner()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                // A different generation already owns the slot. Stop only the old
                // player's audio and keep this foreground service alive for its
                // newer start command; removing the shared FGS notification here
                // would erase the new owner's notification.
                AlarmRingPlayer.stopFromService(applicationContext, serviceAlarmId, serviceGenerationToken)
                return START_STICKY
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val label = intent?.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { record.label }
        val snoozeMinutes = intent?.getIntExtra(EXTRA_SNOOZE_MINUTES, record.snoozeMinutes)
            ?: record.snoozeMinutes
        NotificationChannels.ensureCreated(this)
        val notification = AlarmNotificationFactory.build(
            this, record.alarmId, label, snoozeMinutes, record.generationToken
        )
        var foregroundError: Exception? = null
        val ownerStillCurrent = ActiveAlarmStateStore.runIfCurrentRingingOwner(
            applicationContext, record.alarmId, record.generationToken
        ) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceCompat.startForeground(
                        this,
                        NotificationChannels.ALARM_NOTIFICATION_BASE_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NotificationChannels.ALARM_NOTIFICATION_BASE_ID, notification)
                }
                foregroundActive = true
                serviceAlarmId = record.alarmId
                serviceGenerationToken = record.generationToken
            } catch (error: Exception) {
                foregroundError = error
            }
        }
        if (!ownerStillCurrent) {
            if (removeForegroundIfNoRingingOwner()) {
                stopSelf(startId)
                return START_NOT_STICKY
            }
            if (foregroundActive && serviceAlarmId == record.alarmId &&
                serviceGenerationToken == record.generationToken
            ) {
                AlarmRingPlayer.stopFromService(applicationContext, serviceAlarmId, serviceGenerationToken)
            }
            return if (foregroundActive) START_STICKY else START_NOT_STICKY
        }

        if (foregroundError != null) {
            Log.e(TAG, "Unable to promote alarm playback to foreground service", foregroundError)
            val fallbackDelay = intent?.getLongExtra(EXTRA_AUTO_STOP_FALLBACK_MS, 0L)
                ?.takeIf { it > 0L }?.coerceAtMost(remainingAutoStopMs)
            if (foregroundActive) {
                // A failed notification update must not stop an already-foreground
                // service or tear down its current playback generation.
                AlarmRingPlayer.start(
                    this,
                    intent?.getBooleanExtra(EXTRA_VIBRATE, record.vibration) ?: record.vibration,
                    intent?.getIntExtra(EXTRA_VOLUME, record.volume) ?: record.volume,
                    intent?.getBooleanExtra(EXTRA_FADE_IN, record.fadeIn) ?: record.fadeIn,
                    record.alarmId,
                    record.generationToken,
                    intent?.getBooleanExtra(EXTRA_DAWN_MODE, record.dawnMode) ?: record.dawnMode,
                    fallbackDelay
                )
                serviceAlarmId = record.alarmId
                serviceGenerationToken = record.generationToken
                ActiveAlarmStateStore.runIfCurrentRingingOwner(
                    applicationContext, record.alarmId, record.generationToken
                ) {
                    runCatching {
                        getSystemService(android.app.NotificationManager::class.java)
                            ?.notify(NotificationChannels.ALARM_NOTIFICATION_BASE_ID, notification)
                    }
                }
                return START_STICKY
            }
            AlarmRingPlayer.start(
                this,
                intent?.getBooleanExtra(EXTRA_VIBRATE, record.vibration) ?: record.vibration,
                intent?.getIntExtra(EXTRA_VOLUME, record.volume) ?: record.volume,
                intent?.getBooleanExtra(EXTRA_FADE_IN, record.fadeIn) ?: record.fadeIn,
                record.alarmId,
                record.generationToken,
                intent?.getBooleanExtra(EXTRA_DAWN_MODE, record.dawnMode) ?: record.dawnMode,
                fallbackDelay ?: remainingAutoStopMs
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val fallbackDelay = if (intent == null) {
            val scheduled = runCatching {
                AndroidAlarmScheduler(applicationContext).scheduleAlarmAutoStop(
                    record.alarmId, expiresAt, record.generationToken
                )
            }.getOrDefault(false)
            if (!scheduled) remainingAutoStopMs else null
        } else {
            intent.getLongExtra(EXTRA_AUTO_STOP_FALLBACK_MS, 0L)
                .takeIf { it > 0L }?.coerceAtMost(remainingAutoStopMs)
        }
        AlarmRingPlayer.start(
            this,
            intent?.getBooleanExtra(EXTRA_VIBRATE, record.vibration) ?: record.vibration,
            intent?.getIntExtra(EXTRA_VOLUME, record.volume) ?: record.volume,
            intent?.getBooleanExtra(EXTRA_FADE_IN, record.fadeIn) ?: record.fadeIn,
            record.alarmId,
            record.generationToken,
            intent?.getBooleanExtra(EXTRA_DAWN_MODE, record.dawnMode) ?: record.dawnMode,
            fallbackDelay
        )
        return START_STICKY
    }

    private fun cleanupTerminalGeneration(record: ActiveAlarmRecord) {
        AlarmRingPlayer.stop(applicationContext, record.alarmId, record.generationToken)
        runCatching {
            AndroidAlarmScheduler(applicationContext).cancelAlarmAutoStop(
                record.alarmId, record.generationToken
            )
        }
        ActiveAlarmStateStore.runIfNoRingingOwner(applicationContext) {
            getSystemService(android.app.NotificationManager::class.java)?.apply {
                cancel(
                    AlarmReceiver.notificationTag(record.alarmId, record.generationToken),
                    NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                )
                cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            }
        }
    }

    /** Detach and remove the shared notification only when no generation is ringing. */
    private fun removeForegroundIfNoRingingOwner(): Boolean =
        ActiveAlarmStateStore.runIfNoRingingOwner(applicationContext) {
            if (foregroundActive) {
                AlarmRingPlayer.stopFromService(applicationContext, serviceAlarmId, serviceGenerationToken)
                // DETACH prevents a later asynchronous stopService/onDestroy from
                // removing a newer generation's notification after this lock exits.
                stopForeground(STOP_FOREGROUND_DETACH)
                getSystemService(android.app.NotificationManager::class.java)
                    ?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                foregroundActive = false
                serviceAlarmId = -1L
                serviceGenerationToken = 0L
            }
        }

    override fun onDestroy() {
        if (foregroundActive && serviceAlarmId > 0L) {
            val alarmId = serviceAlarmId
            val generationToken = serviceGenerationToken
            val noDifferentOwner = ActiveAlarmStateStore.runIfNoDifferentRingingOwner(
                applicationContext, alarmId, generationToken
            ) {
                // Always detach before destruction. If a different generation is
                // already ringing, its shared notification must survive this service.
                stopForeground(STOP_FOREGROUND_DETACH)
                getSystemService(android.app.NotificationManager::class.java)
                    ?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
            }
            if (!noDifferentOwner) stopForeground(STOP_FOREGROUND_DETACH)
            foregroundActive = false
            serviceAlarmId = -1L
            serviceGenerationToken = 0L
            AlarmRingPlayer.stopFromService(applicationContext, alarmId, generationToken)
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AlarmPlaybackService"
        const val ACTION_START = "com.example.action.START_ALARM_PLAYBACK"
        const val EXTRA_ALARM_ID = "alarm_playback_alarm_id"
        const val EXTRA_GENERATION_TOKEN = "alarm_playback_generation_token"
        const val EXTRA_VIBRATE = "alarm_playback_vibrate"
        const val EXTRA_VOLUME = "alarm_playback_volume"
        const val EXTRA_FADE_IN = "alarm_playback_fade_in"
        const val EXTRA_DAWN_MODE = "alarm_playback_dawn_mode"
        const val EXTRA_AUTO_STOP_FALLBACK_MS = "alarm_playback_auto_stop_fallback_ms"
        const val EXTRA_LABEL = "alarm_playback_label"
        const val EXTRA_SNOOZE_MINUTES = "alarm_playback_snooze_minutes"
    }
}

internal object AlarmNotificationFactory {
    fun build(
        context: Context,
        alarmId: Long,
        label: String,
        snoozeMinutes: Int,
        generationToken: Long
    ): Notification {
        val locContext = AppLocaleManager.localizedContext(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            data = android.net.Uri.parse("daylight://alarm/$alarmId/open/$generationToken")
            putExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPending = android.app.PendingIntent.getActivity(
            context,
            40_000 + (alarmId % 5_000L).toInt(),
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_SNOOZE_ALARM
            data = android.net.Uri.parse("daylight://alarm/$alarmId/snooze-action/$generationToken")
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
        }
        val snoozePending = android.app.PendingIntent.getBroadcast(
            context,
            45_000 + (alarmId % 5_000L).toInt(),
            snoozeIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_DISMISS_ALARM
            data = android.net.Uri.parse("daylight://alarm/$alarmId/dismiss-action/$generationToken")
            putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, generationToken)
        }
        val dismissPending = android.app.PendingIntent.getBroadcast(
            context,
            50_000 + (alarmId % 5_000L).toInt(),
            dismissIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )

        val capabilities = PlatformCapabilities.inspect(context)
        return NotificationCompat.Builder(context, NotificationChannels.CHANNEL_ALARMS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(label)
            .setContentText(locContext.getString(R.string.notif_alarm_ringing_now))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, locContext.getString(R.string.alarm_snooze_button, snoozeMinutes), snoozePending)
            .addAction(0, locContext.getString(R.string.action_stop), dismissPending)
            .setDeleteIntent(dismissPending)
            .apply {
                if (capabilities.fullScreenIntentAllowed) setFullScreenIntent(openPending, true)
            }
            .build()
    }
}
