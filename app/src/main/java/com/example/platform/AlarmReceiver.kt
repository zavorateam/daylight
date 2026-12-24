package com.example.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.AlarmEntity
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.platform.widgets.WidgetUpdateCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
                val scheduler = AndroidAlarmScheduler(appContext)
                val now = System.currentTimeMillis()
                val elapsedNow = SystemClock.elapsedRealtime()
                val notifManager = appContext.getSystemService(NotificationManager::class.java)
                val incomingToken = intent.getLongExtra(EXTRA_GENERATION_TOKEN, 0L)
                if (action == ACTION_FIRE_ALARM && intent.getLongExtra(EXTRA_TRIGGER_EPOCH_MS, 0L) <= 0L) {
                    return@launch
                }
                val repo = try {
                    DaylightLocalRepository(DaylightDatabase.getInstance(appContext))
                } catch (error: Exception) {
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    if (action != ACTION_FIRE_ALARM) throw error
                    val triggerEpoch = intent.getLongExtra(EXTRA_TRIGGER_EPOCH_MS, 0L)
                    reportUnverifiedDelivery(locContext, notifManager, appContext, alarmId, triggerEpoch, error)
                    return@launch
                }

                when (action) {
                    ACTION_FIRE_ALARM -> {
                        val isSnooze = intent.getBooleanExtra(EXTRA_IS_SNOOZE, false)
                        val triggerEpoch = intent.getLongExtra(EXTRA_TRIGGER_EPOCH_MS, 0L)
                        if (triggerEpoch <= 0L) return@launch
                        val alarmEntity = try {
                            alarmEntityReadForTest?.invoke(repo, alarmId) ?: repo.getAlarmEntity(alarmId)
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            reportUnverifiedDelivery(locContext, notifManager, appContext, alarmId, triggerEpoch, error)
                            return@launch
                        } ?: return@launch
                        val alarm = try {
                            alarmEntity.toDomain()
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            reportUnverifiedDelivery(locContext, notifManager, appContext, alarmId, triggerEpoch, error)
                            return@launch
                        }
                        val recoveredFailure = runCatching {
                            AlarmDeliveryFailureStore.clearIfMatches(appContext, alarmId, triggerEpoch)
                        }.getOrDefault(false)
                        if (recoveredFailure) {
                            runCatching { notifManager?.cancel(ALARM_DELIVERY_FAILURE_NOTIFICATION_ID) }
                        }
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
                                questEnabled = alarm.questEnabled,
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

                        if (activeRecord.questEnabled) {
                            val questInitialization = runCatching {
                                AlarmQuestStateStore.ensureChallenge(
                                    appContext,
                                    activeRecord.alarmId,
                                    activeRecord.generationToken,
                                    alarm.questDifficulty
                                )
                            }
                            val questResult = questInitialization.getOrNull()
                            if (questResult == null || questResult.status !in setOf(
                                    AlarmQuestStoreStatus.READY,
                                    AlarmQuestStoreStatus.SOLVED,
                                    AlarmQuestStoreStatus.RECOVERY_ARMED,
                                    AlarmQuestStoreStatus.RECOVERY_CONFIRMED
                                )
                            ) {
                                Log.e(
                                    "AlarmReceiver",
                                    "Quest challenge unavailable for alarm=${activeRecord.alarmId} generation=${activeRecord.generationToken}; manual dismissal remains locked",
                                    questInitialization.exceptionOrNull()
                                )
                            }
                        }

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
                        if (!isAutoStop) {
                            val dismissalAllowed = runCatching {
                                val activeRecord = ActiveAlarmStateStore.readActive(appContext)
                                    ?: return@runCatching false
                                ActiveAlarmStateStore.matchesOwner(activeRecord, alarmId, incomingToken) &&
                                    AlarmQuestStateStore.canDismissAlarm(appContext, activeRecord)
                            }.getOrDefault(false)
                            if (!dismissalAllowed) return@launch
                        }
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
                    pendingResult?.finish()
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

    private fun reportUnverifiedDelivery(
        localizedContext: Context,
        notificationManager: NotificationManager?,
        appContext: Context,
        alarmId: Long,
        triggerEpochMs: Long,
        error: Exception
    ) {
        val recorded = runCatching {
            AlarmDeliveryFailureStore.record(appContext, alarmId, triggerEpochMs, error)
        }.getOrDefault(false)
        Log.e("AlarmReceiver", "Unable to verify scheduled alarm delivery; occurrence failed closed (recorded=$recorded)", error)
        runCatching {
            val notice = NotificationCompat.Builder(localizedContext, NotificationChannels.CHANNEL_EVENTS)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(localizedContext.getString(R.string.alarm_delivery_unverified_title))
                .setContentText(localizedContext.getString(R.string.alarm_delivery_unverified_message))
                .setStyle(NotificationCompat.BigTextStyle().bigText(
                    localizedContext.getString(R.string.alarm_delivery_unverified_message)
                ))
                .setContentIntent(
                    PendingIntent.getActivity(
                        appContext,
                        ALARM_DELIVERY_FAILURE_NOTIFICATION_ID,
                        Intent(appContext, MainActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        ),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                )
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            if (notificationManager != null && PlatformCapabilities.inspect(appContext).notificationsGranted) {
                notificationManager.notify(ALARM_DELIVERY_FAILURE_NOTIFICATION_ID, notice)
            }
        }
    }

    companion object {
        /** Test-only signal to await goAsync completion without timing-based sleeps. */
        @Volatile
        internal var onReceiverFinishedForTest: () -> Unit = {}

        /** Overrides only the Room lookup in receiver tests; production always reads Room. */
        @Volatile
        internal var alarmEntityReadForTest: (suspend (DaylightLocalRepository, Long) -> AlarmEntity?)? = null

        const val ALARM_DELIVERY_FAILURE_NOTIFICATION_ID = 41999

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
