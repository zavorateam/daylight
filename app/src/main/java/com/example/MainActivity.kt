package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.example.data.integrations.CalendarIntegrationRepository
import com.example.data.integrations.HomeAssistantIntegrationRepository
import com.example.data.integrations.LocationIntegrationRepository
import com.example.data.integrations.WeatherIntegrationRepository
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AppRoute
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AlarmReceiver
import com.example.platform.AlarmRingPlayer
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.AppLocaleManager
import com.example.platform.NotificationChannels
import com.example.platform.PlatformCapabilities
import com.example.platform.TimerReceiver
import com.example.platform.security.SecureCredentialStore
import com.example.platform.widgets.EXTRA_OPEN_ROUTE
import com.example.platform.widgets.WidgetStateStore
import com.example.platform.widgets.WidgetUpdateCoordinator
import com.example.ui.DaylightClockApp
import com.example.ui.state.DaylightClockViewModel

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    private val viewModel: DaylightClockViewModel by viewModels {
        val db = DaylightDatabase.getInstance(applicationContext)
        val repo = DaylightLocalRepository(db)
        val scheduler = AndroidAlarmScheduler(applicationContext)
        val locCtx = AppLocaleManager.localizedContext(applicationContext)
        val credStore = SecureCredentialStore(applicationContext)
        val haBindingsStore = com.example.data.integrations.HomeAssistantBindingsStore(applicationContext)
        val widgetStore = WidgetStateStore(applicationContext)
        DaylightClockViewModel.Factory(
            repository = repo,
            scheduler = scheduler,
            onStopRingAudio = { alarmId, token ->
                val targetId = alarmId ?: viewModel.uiState.value.ringingAlarm?.id
                val targetToken = token ?: viewModel.uiState.value.ringingToken.takeIf { it > 0L }
                AlarmRingPlayer.stop(applicationContext, targetId, targetToken)
                val nm = getSystemService(NotificationManager::class.java)
                if (targetId != null && targetId > 0L && targetToken != null && targetToken > 0L) {
                    ActiveAlarmStateStore.runIfNoRingingOwner(applicationContext) {
                        nm?.apply {
                            cancel(
                                AlarmReceiver.notificationTag(targetId, targetToken),
                                NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                            )
                            cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                        }
                    }
                }
            },
            onClearActiveAlarm = { alarmId, token, phase, snoozeTriggerEpochMs ->
                ActiveAlarmStateStore.clearIfMatches(
                    applicationContext,
                    alarmId,
                    token,
                    phase,
                    snoozeTriggerEpochMs = snoozeTriggerEpochMs
                )
            },
            onSnoozeActiveAlarm = { alarm, token, trigger ->
                ActiveAlarmStateStore.snoozeIfMatches(
                    applicationContext,
                    alarm.id,
                    token,
                    trigger,
                    scheduleSnooze = { scheduler.scheduleSnooze(alarm, trigger) },
                    cancelSnooze = { scheduler.cancelSnooze(alarm.id) }
                ) == com.example.platform.ActiveAlarmClearResult.PERSISTED
            },
            onCancelAlarmOwner = { alarmId ->
                val active = ActiveAlarmStateStore.read(applicationContext)
                if (active.alarmId != alarmId) {
                    true
                } else when (active.phase) {
                    com.example.platform.ActiveAlarmPhase.RINGING -> {
                        val cleared = ActiveAlarmStateStore.clearIfMatchesResult(
                            applicationContext,
                            alarmId,
                            active.generationToken,
                            com.example.platform.ActiveAlarmPhase.DISMISSED
                        ) == com.example.platform.ActiveAlarmClearResult.PERSISTED
                        if (cleared) {
                            AlarmRingPlayer.stop(applicationContext, alarmId, active.generationToken)
                            scheduler.cancelAlarmAutoStop(alarmId, active.generationToken)
                            ActiveAlarmStateStore.runIfNoRingingOwner(applicationContext) {
                                getSystemService(NotificationManager::class.java)?.apply {
                                    cancel(
                                        AlarmReceiver.notificationTag(alarmId, active.generationToken),
                                        NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                                    )
                                    cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                                }
                            }
                        }
                        cleared
                    }
                    com.example.platform.ActiveAlarmPhase.SNOOZED -> {
                        val cleared = ActiveAlarmStateStore.clearSnoozedIfMatches(
                            applicationContext, alarmId, active.generationToken
                        )
                        if (cleared) {
                            scheduler.cancelSnooze(alarmId)
                            ActiveAlarmStateStore.runIfNoRingingOwner(applicationContext) {
                                getSystemService(NotificationManager::class.java)
                                    ?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                            }
                        }
                        cleared
                    }
                    else -> true
                }
            },
            defaultAlarmLabel = locCtx.getString(R.string.alarm_default_label),
            defaultTimerLabel = locCtx.getString(R.string.timer_default_name),
            timerCompletedFormat = { t -> locCtx.getString(R.string.timer_completed_at, t) },
            calendarRepository = CalendarIntegrationRepository(applicationContext),
            locationRepository = LocationIntegrationRepository(applicationContext),
            weatherRepository = WeatherIntegrationRepository(),
            homeAssistantRepository = HomeAssistantIntegrationRepository(credStore, haBindingsStore),
            widgetStateStore = widgetStore,
            onRefreshWidgets = { WidgetUpdateCoordinator.refreshAll(applicationContext) }
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val locCtx = AppLocaleManager.localizedContext(applicationContext)
        NotificationChannels.ensureCreated(locCtx)
        viewModel.refreshLocale(locCtx, AppLocaleManager.resolveActiveLocale(applicationContext))
        viewModel.updateDeliveryStatus(PlatformCapabilities.inspect(this))
        viewModel.refreshIntegrationsStatus()
        val activeAlarmState = ActiveAlarmStateStore.read(applicationContext)
        restoreActiveAlarmPlayback(activeAlarmState)
        restorePersistedSnoozeSchedule(activeAlarmState)
        viewModel.reconcileActiveAlarmState(activeAlarmState)
        lifecycleScope.launch {
            ActiveAlarmStateStore.state.collect { record ->
                viewModel.reconcileActiveAlarmState(record)
            }
        }
        handleLaunchIntent(intent)

        setContent {
            DaylightClockApp(viewModel = viewModel)
        }
    }

    override fun onResume() {
        super.onResume()
        val locCtx = AppLocaleManager.localizedContext(applicationContext)
        viewModel.refreshLocale(locCtx, AppLocaleManager.resolveActiveLocale(applicationContext))
        viewModel.updateDeliveryStatus(PlatformCapabilities.inspect(this))
        val activeAlarmState = ActiveAlarmStateStore.read(applicationContext)
        restoreActiveAlarmPlayback(activeAlarmState)
        restorePersistedSnoozeSchedule(activeAlarmState)
        viewModel.reconcileActiveAlarmState(activeAlarmState)
        viewModel.syncWidgetsSnapshot()
        viewModel.refreshAutomaticIntegrations()
    }

    private fun restoreActiveAlarmPlayback(record: com.example.platform.ActiveAlarmRecord) {
        if (!record.isRinging) return
        val current = ActiveAlarmStateStore.expireIfNeeded(applicationContext)
        if (current.alarmId != record.alarmId || current.generationToken != record.generationToken) return
        if (!current.isRinging) {
            AlarmRingPlayer.stop(applicationContext, record.alarmId, record.generationToken)
            runCatching {
                AndroidAlarmScheduler(applicationContext).cancelAlarmAutoStop(
                    record.alarmId,
                    record.generationToken
                )
            }
            runCatching {
                ActiveAlarmStateStore.runIfNoRingingOwner(applicationContext) {
                    applicationContext.getSystemService(NotificationManager::class.java)?.apply {
                        cancel(
                            AlarmReceiver.notificationTag(record.alarmId, record.generationToken),
                            NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                        )
                        cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                        // Remove the untagged notification used by pre-generation builds.
                        cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + record.alarmId.toInt())
                    }
                }
            }
            return
        }
        val remainingAutoStopMs = ActiveAlarmStateStore.remainingAutoStopMs(applicationContext, current)
        val expiresAt = System.currentTimeMillis() + remainingAutoStopMs
        // Refresh the generation-scoped timeout when recovering a legacy record or
        // reopening after process death; never depend on the old PendingIntent token.
        val autoStopScheduled = runCatching {
            AndroidAlarmScheduler(applicationContext).scheduleAlarmAutoStop(
                record.alarmId,
                expiresAt,
                record.generationToken
            )
        }.getOrDefault(false)
        val fallbackDelayMs = if (!autoStopScheduled) {
            remainingAutoStopMs.coerceAtLeast(1_000L)
        } else null
        if (!AlarmRingPlayer.hasPlayerFor(record.alarmId, record.generationToken)) {
            AlarmRingPlayer.startForeground(
                context = applicationContext,
                vibrate = record.vibration,
                volumePercent = record.volume,
                fadeIn = record.fadeIn,
                alarmId = record.alarmId,
                generationToken = record.generationToken,
                dawnMode = record.dawnMode,
                autoStopFallbackDelayMs = fallbackDelayMs,
                label = record.label,
                snoozeMinutes = record.snoozeMinutes
            )
        } else if (fallbackDelayMs != null) {
            AlarmRingPlayer.scheduleAutoStopFallback(
                applicationContext,
                record.alarmId,
                record.generationToken,
                fallbackDelayMs
            )
        }
    }

    private fun restorePersistedSnoozeSchedule(record: com.example.platform.ActiveAlarmRecord) {
        if (record.phase != com.example.platform.ActiveAlarmPhase.SNOOZED ||
            record.alarmId <= 0L || record.snoozeTriggerEpochMs <= 0L
        ) return
        lifecycleScope.launch(Dispatchers.IO) {
            val repo = DaylightLocalRepository(DaylightDatabase.getInstance(applicationContext))
            val alarm = repo.getAlarm(record.alarmId) ?: return@launch
            // Keep the exact persisted trigger so AlarmReceiver's deadline check
            // remains authoritative, including when the deadline is already past.
            val scheduler = AndroidAlarmScheduler(applicationContext)
            ActiveAlarmStateStore.ensureSnoozeScheduled(
                applicationContext,
                record.alarmId,
                record.generationToken,
                record.snoozeTriggerEpochMs,
                scheduleSnooze = { scheduler.scheduleSnooze(alarm, record.snoozeTriggerEpochMs) },
                cancelSnooze = { scheduler.cancelSnooze(record.alarmId) }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        intent ?: return
        val openRouteName = intent.getStringExtra(EXTRA_OPEN_ROUTE)
        if (!openRouteName.isNullOrBlank()) {
            runCatching { AppRoute.valueOf(openRouteName) }.getOrNull()?.let { route ->
                viewModel.navigate(route)
            }
            intent.removeExtra(EXTRA_OPEN_ROUTE)
        }
        val alarmId = intent.getLongExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID, -1L)
        if (alarmId > 0L) {
            val token = intent.getLongExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, 0L)
            val active = ActiveAlarmStateStore.readActive(applicationContext)
            if (token > 0L && active != null && ActiveAlarmStateStore.matchesOwner(active, alarmId, token)) {
                viewModel.openAlarmFromIntent(alarmId, token)
            } else {
                viewModel.navigate(AppRoute.ALARMS)
            }
            intent.removeExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID)
            intent.removeExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN)
        }
        val timerId = intent.getLongExtra(TimerReceiver.EXTRA_OPEN_TIMER_ID, -1L)
        if (timerId > 0L) {
            viewModel.openTimerFromIntent(timerId)
            intent.removeExtra(TimerReceiver.EXTRA_OPEN_TIMER_ID)
        }
    }
}
