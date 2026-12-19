package com.example

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.data.integrations.CalendarIntegrationRepository
import com.example.data.integrations.HomeAssistantIntegrationRepository
import com.example.data.integrations.LocationIntegrationRepository
import com.example.data.integrations.WeatherIntegrationRepository
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AppRoute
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
            onStopRingAudio = {
                AlarmRingPlayer.stop(applicationContext)
                val nm = getSystemService(NotificationManager::class.java)
                val ringingId = viewModel.uiState.value.ringingAlarm?.id
                if (ringingId != null) {
                    nm?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID + ringingId.toInt())
                }
            },
            defaultAlarmLabel = locCtx.getString(R.string.alarm_default_label),
            defaultTimerLabel = locCtx.getString(R.string.timer_default_name),
            timerCompletedFormat = { t -> locCtx.getString(R.string.timer_completed_at, t) },
            calendarRepository = CalendarIntegrationRepository(applicationContext),
            locationRepository = LocationIntegrationRepository(applicationContext),
            weatherRepository = WeatherIntegrationRepository(),
            homeAssistantRepository = HomeAssistantIntegrationRepository(credStore, haBindingsStore),
            healthConnectRepository = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                com.example.data.integrations.HealthConnectSleepRepository(applicationContext)
            } else null,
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
        viewModel.syncWidgetsSnapshot()
        viewModel.refreshAutomaticIntegrations()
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
            viewModel.openAlarmFromIntent(alarmId)
            intent.removeExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID)
        }
        val timerId = intent.getLongExtra(TimerReceiver.EXTRA_OPEN_TIMER_ID, -1L)
        if (timerId > 0L) {
            viewModel.openTimerFromIntent(timerId)
            intent.removeExtra(TimerReceiver.EXTRA_OPEN_TIMER_ID)
        }
    }
}
