package com.example.ui.state

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.WorldCityCatalog
import com.example.data.integrations.LocationIntegrationRepository
import com.example.data.local.DaylightLocalRepository
import com.example.data.local.SavedCityEntity
import com.example.data.local.WakeConfigEntity
import com.example.data.local.withPythonCompatibleGeometry
import com.example.domain.AlarmDraft
import com.example.domain.AlarmItem
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.domain.AlarmScheduleCalculator
import com.example.domain.AppPreferences
import com.example.domain.AppRoute
import com.example.domain.ClockStyle
import com.example.domain.DownMenuRoute
import com.example.domain.NotificationCategory
import com.example.domain.NotificationFilter
import com.example.domain.NotificationItem
import com.example.domain.PlatformDeliveryStatus
import com.example.domain.PrimaryTab
import com.example.domain.SettingsSection
import com.example.domain.StopwatchLap
import com.example.domain.StopwatchState
import com.example.domain.TimerHistoryItem
import com.example.domain.TimerItem
import com.example.domain.TimerStateCalculator
import com.example.domain.UiText
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize
import com.example.domain.WorldMode
import com.example.domain.wake.ModelSleepSession
import com.example.domain.wake.WakeErrorCode
import com.example.domain.wake.WakeModelInputError
import com.example.domain.wake.WakeOptimizer
import com.example.platform.AlarmTimerScheduler
import com.example.platform.NoOpAlarmTimerScheduler
import com.example.platform.TimerScheduleFailureReason
import com.example.platform.TimerScheduleResult
import com.example.platform.AlarmQuestStoreResult
import com.example.platform.AlarmQuestStoreStatus
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DaylightClockViewModel(
    private val elapsedRealtimeProvider: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClockProvider: () -> Long = { System.currentTimeMillis() },
    private val repository: DaylightLocalRepository? = null,
    private val scheduler: AlarmTimerScheduler = NoOpAlarmTimerScheduler,
    private val onStopRingAudio: (Long?, Long?) -> Unit = { _, _ -> },
    private val onClearActiveAlarm: (Long, Long, com.example.platform.ActiveAlarmPhase, Long?) -> Boolean = { _, _, _, _ -> true },
    private val onSnoozeActiveAlarm: (AlarmItem, Long, Long) -> Boolean = { alarm, token, trigger ->
        val scheduled = scheduler.scheduleSnooze(alarm, trigger)
        if (!scheduled) false else {
            onClearActiveAlarm(alarm.id, token, com.example.platform.ActiveAlarmPhase.SNOOZED, trigger)
                .also { cleared -> if (!cleared) scheduler.cancelSnooze(alarm.id) }
        }
    },
    private val onCancelAlarmOwner: (Long) -> Boolean = { true },
    private val onReadQuestState: (Long, Long) -> AlarmQuestStoreResult = { _, _ ->
        AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
    },
    private val onSubmitQuestAnswer: (Long, Long, String) -> AlarmQuestStoreResult = { _, _, _ ->
        AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
    },
    private val onArmQuestRecovery: (Long, Long) -> AlarmQuestStoreResult = { _, _ ->
        AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
    },
    private val onConfirmQuestRecovery: (Long, Long) -> AlarmQuestStoreResult = { _, _ ->
        AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
    },
    private val onCanDismissQuest: (Long, Long, Boolean) -> Boolean = { _, _, questEnabled -> !questEnabled },
    private val onCanCancelAlarmOwner: (Long) -> Boolean = { true },
    private val onClearQuestState: (Long, Long) -> Unit = { _, _ -> },
    private val defaultAlarmLabel: String = "Alarm",
    private val defaultTimerLabel: String = "Timer",
    private val timerCompletedFormat: (String) -> String = { "Completed at $it" },
    private val calendarRepository: com.example.data.integrations.CalendarIntegrationRepository? = null,
    private val locationRepository: com.example.data.integrations.LocationIntegrationRepository? = null,
    private val weatherRepository: com.example.data.integrations.WeatherIntegrationRepository? = null,
    private val homeAssistantRepository: com.example.data.integrations.HomeAssistantIntegrationRepository? = null,
    private val widgetStateStore: com.example.platform.widgets.WidgetStateStore? = null,
    private val onRefreshWidgets: () -> Unit = {}
) : ViewModel() {

    private data class WeatherRequestKey(
        val enabled: Boolean,
        val offlineMode: Boolean,
        val dataSaverMode: Boolean,
        val latitude: Double,
        val longitude: Double,
        val observerLocationConfirmed: Boolean
    )

    private val _uiState = MutableStateFlow(
        DaylightClockUiState(nowEpochMs = wallClockProvider())
    )
    val uiState: StateFlow<DaylightClockUiState> = _uiState.asStateFlow()

    private var nextId: Long = 1000L
    private var timerCreationInFlight = false
    private var cachedCityEntities: Map<String, SavedCityEntity> = emptyMap()
    private var cachedWakeConfig: WakeConfigEntity = WakeConfigEntity.createDefault()
    // Confirmation is deliberately process-local: a persisted legacy `true` flag cannot
    // prove that the offset itself was explicitly reviewed by the user in this session.
    private var confirmedLastActivityOffsetMin: Int? = null
    private var wakeComputeJob: Job? = null
    private var initialLaunchRouteApplied: Boolean = false
    private val navigationRevision = AtomicLong(0L)
    private val weatherRequestRevision = AtomicLong(0L)
    private val homeAssistantRequestRevision = AtomicLong(0L)
    private val calendarRequestRevision = AtomicLong(0L)
    private val locationRequestRevision = AtomicLong(0L)
    private val automaticRefreshEpochMs = mutableMapOf<String, Long>()
    private var homeAssistantConnectionJob: Job? = null
    private var calendarRefreshJob: Job? = null
    private var locationRefreshJob: Job? = null
    private var weatherRefreshJob: Job? = null
    private var weatherRefreshKey: WeatherRequestKey? = null
    private var weatherRefreshRevision: Long = 0L
    private var weatherRefreshPending = false

    init {
        if (repository != null) {
            bootstrapPersistence(repository)
        }
        widgetStateStore?.let { store ->
            _uiState.update { state ->
                state.copy(widgets = store.applyFamilyConfigOverrides(state.widgets))
            }
        }
        startClockLoops()
        recomputeWakeRecommendation()
    }

    fun refreshLocale(context: Context, locale: Locale) {
        _uiState.update { state ->
            val localizedCities = WorldCityCatalog.localizeCatalog(
                catalog = state.cities,
                context = context,
                locale = locale
            )
            state.copy(cities = localizedCities)
        }
    }

    private fun bootstrapPersistence(repo: DaylightLocalRepository) {
        viewModelScope.launch {
            repo.ensureConfigurationInitialized()
            val alarms = repo.getAllAlarms()
            val timers = repo.getAllTimers()
            val now = wallClockProvider()
            var alarmSchedulingFailed = false
            // Re-sync OS AlarmManager schedules for enabled alarms and active timers on launch
            val resyncedAlarms = alarms.map { alarm ->
                if (alarm.enabled) {
                    val nextMs = scheduler.scheduleAlarm(alarm, now)
                    if (nextMs == null) alarmSchedulingFailed = true
                    repo.upsertAlarm(alarm, nextMs)
                    alarm.copy(nextTriggerEpochMs = nextMs)
                } else alarm
            }
            if (alarmSchedulingFailed) {
                _uiState.update { it.copy(toast = UiText.Resource(R.string.alarm_schedule_failed)) }
            }
            var timerSchedulingFailed = false
            timers.forEach { timer ->
                if (timer.running && timer.deadlineEpochMs != null && timer.deadlineEpochMs > now) {
                    if (scheduleTimerResult(timer) is TimerScheduleResult.Failed) {
                        timerSchedulingFailed = true
                        val paused = pauseTimerAfterScheduleFailure(timer, now)
                        _uiState.update { state ->
                            state.copy(timers = state.timers.map { current ->
                                if (current.id == paused.id) paused else current
                            })
                        }
                        runCatching { repo.upsertTimer(paused) }
                    }
                }
            }
            _uiState.update {
                it.copy(
                    alarms = resyncedAlarms,
                    alarmScheduleStatusReady = true,
                    toast = if (timerSchedulingFailed) UiText.Resource(R.string.timer_schedule_failed) else it.toast
                )
            }
        }
        viewModelScope.launch {
            repo.observeAlarms().collect { alarms ->
                val maxId = alarms.maxOfOrNull { it.id } ?: 0L
                if (maxId >= nextId) nextId = maxId + 1L
                _uiState.update { it.copy(alarms = alarms) }
            }
        }
        viewModelScope.launch {
            repo.observeTimers().collect { dbTimers ->
                val maxId = dbTimers.maxOfOrNull { it.id } ?: 0L
                if (maxId >= nextId) nextId = maxId + 1L
                val nowWall = wallClockProvider()
                val nowMono = elapsedRealtimeProvider()
                _uiState.update { state ->
                    val existingById = state.timers.associateBy { it.id }
                    val merged = dbTimers.map { dbTimer ->
                        val local = existingById[dbTimer.id]
                        if (dbTimer.running && dbTimer.deadlineEpochMs != null) {
                            val remMs = (dbTimer.deadlineEpochMs - nowWall).coerceAtLeast(0L)
                            val remSec = ((remMs + 999L) / 1000L).toInt()
                            val monoEnd = if (local?.running == true && local.deadlineEpochMs == dbTimer.deadlineEpochMs && local.endElapsedMs != null) {
                                local.endElapsedMs
                            } else {
                                nowMono + remMs
                            }
                            dbTimer.copy(remainingSeconds = remSec, endElapsedMs = monoEnd)
                        } else {
                            dbTimer.copy(endElapsedMs = null)
                        }
                    }
                    state.copy(timers = merged)
                }
            }
        }
        viewModelScope.launch {
            repo.observeTimerHistory().collect { history ->
                _uiState.update { it.copy(timerHistory = history) }
            }
        }
        viewModelScope.launch {
            repo.observeStopwatchSessions().collect { sessions ->
                _uiState.update { it.copy(stopwatchSessions = sessions) }
            }
        }
        viewModelScope.launch {
            repo.observeSavedCities().collect { entities ->
                cachedCityEntities = entities.associateBy { it.cityId }
                val ids = entities.map { it.cityId }
                val homeId = entities.firstOrNull { it.isHome }?.cityId ?: ids.firstOrNull().orEmpty()
                val overrides = entities.mapNotNull { e ->
                    e.styleOverride?.let { raw ->
                        runCatching { ClockStyle.valueOf(raw) }.getOrNull()?.let { e.cityId to it }
                    }
                }.toMap()
                val favorites = entities.filter { it.isFavorite }.map { it.cityId }.toSet()
                _uiState.update { state ->
                    val updatedCities = state.cities.map { city ->
                        if (city.id in cachedCityEntities) city.copy(isFavorite = city.id in favorites) else city
                    }
                    val sel = if (state.selectedCityId in ids) state.selectedCityId else homeId
                    state.copy(
                        cities = updatedCities,
                        savedCityIds = ids,
                        homeCityId = homeId,
                        selectedCityId = sel,
                        cityClockOverrides = overrides
                    )
                }
            }
        }
        viewModelScope.launch {
            repo.observeNotifications().collect { items ->
                _uiState.update { it.copy(notifications = items) }
            }
        }
        viewModelScope.launch {
            repo.observePreferences().collect { prefs ->
                val previous = _uiState.value.preferences
                _uiState.update { state -> applyPreferences(state, prefs, applyInitialRoute = true) }
                if (prefs != previous) refreshAutomaticIntegrations()
            }
        }
        viewModelScope.launch {
            repo.observeWakeConfig().collect { cfg ->
                val validated = runCatching { cfg.withPythonCompatibleGeometry() }
                validated.onSuccess { safeCfg ->
                    if (safeCfg.lastActivityOffsetMin != cachedWakeConfig.lastActivityOffsetMin ||
                        safeCfg.useLastActivityObservation != cachedWakeConfig.useLastActivityObservation
                    ) {
                        confirmedLastActivityOffsetMin = null
                    }
                    cachedWakeConfig = safeCfg
                    syncWakeUiFromConfig(safeCfg)
                    recomputeWakeRecommendation()
                }.onFailure { error ->
                    cachedWakeConfig = cfg
                    syncWakeUiFromConfig(cfg)
                    reportWakeGeometryError(error)
                }
            }
        }
        viewModelScope.launch {
            repo.observeWakeSleepSessions().collect { sessions ->
                _uiState.update { state ->
                    state.copy(wake = state.wake.copy(loggedSessions = sessions))
                }
                recomputeWakeRecommendation()
            }
        }
    }

    private fun startClockLoops() {
        // Wall clock & deadline-based timer tick loop
        viewModelScope.launch {
            while (true) {
                delay(250L)
                val nowWall = wallClockProvider()
                val nowMono = elapsedRealtimeProvider()
                var completedTimerToPersist: TimerItem? = null

                _uiState.update { state ->
                    var newlyFinished: TimerItem? = null
                    val updatedTimers = state.timers.map { t ->
                        val deadlineElapsed = t.endElapsedMs
                        if (t.running && (deadlineElapsed != null || t.deadlineEpochMs != null)) {
                            val remMs = when {
                                deadlineElapsed != null -> (deadlineElapsed - nowMono).coerceAtLeast(0L)
                                else -> (t.deadlineEpochMs!! - nowWall).coerceAtLeast(0L)
                            }
                            val remSec = ((remMs + 999L) / 1000L).toInt()
                            if (remMs <= 0L) {
                                val alreadyFired = t.deadlineEpochMs != null && t.firedDeadlineEpochMs == t.deadlineEpochMs
                                val done = t.copy(
                                    running = false,
                                    remainingSeconds = 0,
                                    endElapsedMs = null,
                                    firedDeadlineEpochMs = t.deadlineEpochMs
                                )
                                if (!alreadyFired && newlyFinished == null && state.finishedTimer == null) {
                                    newlyFinished = done
                                    completedTimerToPersist = t
                                }
                                done
                            } else if (remSec != t.remainingSeconds) {
                                t.copy(remainingSeconds = remSec)
                            } else {
                                t
                            }
                        } else t
                    }
                    val done = newlyFinished
                    val updatedHistory = if (done != null && repository == null) {
                        listOf(
                            TimerHistoryItem(
                                id = ++nextId,
                                name = done.name,
                                totalSeconds = done.totalSeconds,
                                completedLabel = AlarmScheduleCalculator.formatShortEventTime(nowWall)
                            )
                        ) + state.timerHistory
                    } else state.timerHistory

                    val swMs = if (state.stopwatch.running) {
                        state.stopwatch.accumulatedMs + (nowMono - state.stopwatch.startElapsedMs).coerceAtLeast(0L)
                    } else state.stopwatch.accumulatedMs

                    state.copy(
                        nowEpochMs = nowWall,
                        timers = updatedTimers,
                        timerHistory = updatedHistory,
                        finishedTimer = state.finishedTimer ?: newlyFinished,
                        stopwatchDisplayMs = swMs
                    )
                }

                completedTimerToPersist?.let { timer ->
                    if (repository != null) {
                        val timeStr = AlarmScheduleCalculator.formatShortEventTime(nowWall)
                        viewModelScope.launch {
                            val stored = repository.getTimer(timer.id)
                            val shouldRecord = stored != null && TimerStateCalculator.shouldFireCompletion(
                                running = stored.running,
                                deadlineEpochMs = stored.deadlineEpochMs,
                                firedDeadlineEpochMs = stored.firedDeadlineEpochMs,
                                nowEpochMs = nowWall
                            )
                            if (shouldRecord) {
                                repository.recordTimerCompletionAndNotification(
                                    timer = checkNotNull(stored),
                                    completedAtEpochMs = nowWall,
                                    label = timerCompletedFormat(timeStr),
                                    notificationTitle = timer.name,
                                    notificationMessage = timerCompletedFormat(timeStr),
                                    notificationTimeLabel = timeStr
                                )
                            }
                        }
                    }
                }
            }
        }
        // High-frequency stopwatch display loop only while running
        viewModelScope.launch {
            while (true) {
                if (_uiState.value.stopwatch.running) {
                    val nowMono = elapsedRealtimeProvider()
                    _uiState.update { state ->
                        if (!state.stopwatch.running) state
                        else state.copy(
                            stopwatchDisplayMs = state.stopwatch.accumulatedMs +
                                (nowMono - state.stopwatch.startElapsedMs).coerceAtLeast(0L)
                        )
                    }
                    delay(33L)
                } else {
                    delay(120L)
                }
            }
        }
    }

    // ===== Platform status & deep-links =====
    fun updateDeliveryStatus(status: PlatformDeliveryStatus) {
        _uiState.update { it.copy(deliveryStatus = status) }
    }

    fun reconcileActiveAlarmState(record: com.example.platform.ActiveAlarmRecord) {
        if (!record.isRinging) {
            _uiState.update { state ->
                if (state.ringingAlarm == null) state
                else state.copy(
                    ringingAlarm = null,
                    ringingStartedAtElapsedMs = 0L,
                    ringingToken = 0L,
                    ringingAudioStatus = com.example.platform.ActiveAlarmAudioStatus.IDLE,
                    ringingNotificationPosted = true,
                    ringingQuestPrompt = null,
                    ringingQuestStatus = null,
                    ringingQuestFeedbackResId = null
                )
            }
            return
        }

        // Only a generation already confirmed by ActiveAlarmStateStore may load its
        // persisted challenge. Activity intents never create or reset Quest state.
        val questState = if (record.questEnabled) {
            onReadQuestState(record.alarmId, record.generationToken)
        } else null
        val questFeedback = when (questState?.status) {
            AlarmQuestStoreStatus.CORRUPT, AlarmQuestStoreStatus.STALE -> R.string.alarm_quest_corrupt
            AlarmQuestStoreStatus.PERSISTENCE_FAILED -> R.string.alarm_quest_persistence_error
            else -> null
        }

        val current = _uiState.value
        val existing = current.alarms.firstOrNull { it.id == record.alarmId }
            ?: current.ringingAlarm?.takeIf { it.id == record.alarmId }
        if (existing != null) {
            val resolvedAlarm = if (existing.dawnMode != record.dawnMode || existing.label != record.label ||
                existing.questEnabled != record.questEnabled
            ) {
                existing.copy(
                    dawnMode = record.dawnMode,
                    label = record.label.ifBlank { existing.label },
                    questEnabled = record.questEnabled
                )
            } else existing
            _uiState.update {
                it.copy(
                    ringingAlarm = resolvedAlarm,
                    ringingStartedAtElapsedMs = record.startedAtElapsedMs,
                    ringingToken = record.generationToken,
                    ringingAudioStatus = record.audioStatus,
                    ringingNotificationPosted = record.notificationPosted,
                    ringingQuestPrompt = questState?.prompt,
                    ringingQuestStatus = questState?.status,
                    ringingQuestFeedbackResId = questFeedback
                )
            }
        } else if (repository != null) {
            viewModelScope.launch {
                val loaded = repository.getAlarm(record.alarmId) ?: AlarmItem(
                    id = record.alarmId,
                    hour24 = 0,
                    minute = 0,
                    label = record.label.ifBlank { defaultAlarmLabel },
                    repeatDays = emptySet(),
                    enabled = false,
                    soundName = SYSTEM_DEFAULT_ALARM_SOUND,
                    volume = record.volume,
                    fadeIn = record.fadeIn,
                    vibration = record.vibration,
                    snoozeMinutes = record.snoozeMinutes,
                    autoStopMinutes = record.autoStopMinutes,
                    smartWake = false,
                    dawnMode = record.dawnMode,
                    questEnabled = record.questEnabled
                )
                _uiState.update {
                    it.copy(
                        ringingAlarm = loaded.copy(
                            dawnMode = record.dawnMode,
                            questEnabled = record.questEnabled
                        ),
                        ringingStartedAtElapsedMs = record.startedAtElapsedMs,
                        ringingToken = record.generationToken,
                        ringingAudioStatus = record.audioStatus,
                        ringingNotificationPosted = record.notificationPosted,
                        ringingQuestPrompt = questState?.prompt,
                        ringingQuestStatus = questState?.status,
                        ringingQuestFeedbackResId = questFeedback
                    )
                }
            }
        } else {
            val fallback = AlarmItem(
                id = record.alarmId,
                hour24 = 0,
                minute = 0,
                label = record.label.ifBlank { defaultAlarmLabel },
                repeatDays = emptySet(),
                enabled = false,
                soundName = SYSTEM_DEFAULT_ALARM_SOUND,
                volume = record.volume,
                fadeIn = record.fadeIn,
                vibration = record.vibration,
                snoozeMinutes = record.snoozeMinutes,
                autoStopMinutes = record.autoStopMinutes,
                smartWake = false,
                dawnMode = record.dawnMode,
                questEnabled = record.questEnabled
            )
            _uiState.update {
                it.copy(
                    ringingAlarm = fallback,
                    ringingStartedAtElapsedMs = record.startedAtElapsedMs,
                    ringingToken = record.generationToken,
                    ringingAudioStatus = record.audioStatus,
                    ringingNotificationPosted = record.notificationPosted,
                    ringingQuestPrompt = questState?.prompt,
                    ringingQuestStatus = questState?.status,
                    ringingQuestFeedbackResId = questFeedback
                )
            }
        }
    }

    fun openAlarmFromIntent(
        alarmId: Long,
        generationToken: Long = 0L,
        activeQuestEnabled: Boolean? = null
    ) {
        if (generationToken <= 0L) {
            navigate(AppRoute.ALARMS)
            return
        }
        val requestRevision = navigationRevision.incrementAndGet()
        val currentRing = _uiState.value.ringingAlarm?.takeIf {
            it.id == alarmId && _uiState.value.ringingToken == generationToken
        }
        val existing = _uiState.value.alarms.firstOrNull { it.id == alarmId }
        if (existing != null) {
            val resolved = existing.copy(
                questEnabled = activeQuestEnabled ?: currentRing?.questEnabled ?: existing.questEnabled
            )
            _uiState.update {
                it.copy(
                    previousRoute = if (it.route == AppRoute.ALARMS) it.previousRoute else it.route,
                    route = AppRoute.ALARMS,
                    downMenuStack = emptyList(),
                    alarmDraft = null,
                    ringingAlarm = resolved,
                    ringingToken = if (generationToken > 0L) generationToken else it.ringingToken,
                    ringingStartedAtElapsedMs = if (it.ringingStartedAtElapsedMs > 0L &&
                        it.ringingToken == generationToken && it.ringingAlarm?.id == alarmId
                    ) it.ringingStartedAtElapsedMs else elapsedRealtimeProvider(),
                    ringingQuestPrompt = if (it.ringingToken == generationToken && it.ringingAlarm?.id == alarmId)
                        it.ringingQuestPrompt else null,
                    ringingQuestStatus = if (it.ringingToken == generationToken && it.ringingAlarm?.id == alarmId)
                        it.ringingQuestStatus else null,
                    ringingQuestFeedbackResId = null
                )
            }
        } else if (repository != null) {
            _uiState.update { it.copy(downMenuStack = emptyList(), alarmDraft = null) }
            viewModelScope.launch {
                val loaded = repository.getAlarm(alarmId) ?: return@launch
                val questEnabled = activeQuestEnabled ?: currentRing?.questEnabled ?: loaded.questEnabled
                _uiState.update {
                    if (navigationRevision.get() == requestRevision &&
                        it.downMenuStack.isEmpty() && it.alarmDraft == null
                    ) {
                        it.copy(
                            previousRoute = if (it.route == AppRoute.ALARMS) it.previousRoute else it.route,
                            route = AppRoute.ALARMS,
                            ringingAlarm = loaded.copy(questEnabled = questEnabled),
                            ringingToken = if (generationToken > 0L) generationToken else it.ringingToken,
                            ringingStartedAtElapsedMs = if (it.ringingStartedAtElapsedMs > 0L &&
                                it.ringingToken == generationToken && it.ringingAlarm?.id == alarmId
                            ) it.ringingStartedAtElapsedMs else elapsedRealtimeProvider(),
                            ringingQuestPrompt = if (it.ringingToken == generationToken && it.ringingAlarm?.id == alarmId)
                                it.ringingQuestPrompt else null,
                            ringingQuestStatus = if (it.ringingToken == generationToken && it.ringingAlarm?.id == alarmId)
                                it.ringingQuestStatus else null,
                            ringingQuestFeedbackResId = null
                        )
                    } else {
                        it.copy(
                            ringingAlarm = loaded.copy(questEnabled = questEnabled),
                            ringingToken = if (generationToken > 0L) generationToken else it.ringingToken,
                            ringingQuestPrompt = null,
                            ringingQuestStatus = null,
                            ringingQuestFeedbackResId = null
                        )
                    }
                }
            }
        }
    }

    fun openTimerFromIntent(timerId: Long) {
        val requestRevision = navigationRevision.incrementAndGet()
        val existing = _uiState.value.timers.firstOrNull { it.id == timerId }
        if (existing != null) {
            _uiState.update {
                it.copy(
                    previousRoute = if (it.route == AppRoute.TIMERS) it.previousRoute else it.route,
                    route = AppRoute.TIMERS,
                    downMenuStack = emptyList(),
                    alarmDraft = null,
                    finishedTimer = existing
                )
            }
        } else if (repository != null) {
            _uiState.update { it.copy(downMenuStack = emptyList(), alarmDraft = null) }
            viewModelScope.launch {
                val loaded = repository.getTimer(timerId) ?: return@launch
                _uiState.update {
                    if (navigationRevision.get() == requestRevision &&
                        it.downMenuStack.isEmpty() && it.alarmDraft == null
                    ) {
                        it.copy(
                            previousRoute = if (it.route == AppRoute.TIMERS) it.previousRoute else it.route,
                            route = AppRoute.TIMERS,
                            finishedTimer = loaded
                        )
                    } else {
                        it.copy(finishedTimer = loaded)
                    }
                }
            }
        }
    }

    // ===== Navigation =====
    fun navigate(route: AppRoute) {
        navigationRevision.incrementAndGet()
        _uiState.update { state ->
            state.copy(
                previousRoute = if (state.route == route) state.previousRoute else state.route,
                route = route,
                downMenuStack = emptyList(),
                alarmDraft = null
            )
        }
    }

    fun navigateBackFromSecondary() {
        navigationRevision.incrementAndGet()
        _uiState.update { state ->
            val target = when (state.route) {
                AppRoute.SLEEP -> AppRoute.WAKE
                AppRoute.WIDGETS -> if (state.previousRoute == AppRoute.SETTINGS) AppRoute.SETTINGS else AppRoute.ALARMS
                else -> if (PrimaryTab.entries.any { it.route == state.previousRoute }) state.previousRoute else AppRoute.ALARMS
            }
            state.copy(route = target, downMenuStack = emptyList(), alarmDraft = null)
        }
    }

    // ===== DownMenu stack =====
    fun pushDownMenu(route: DownMenuRoute) {
        navigationRevision.incrementAndGet()
        _uiState.update { it.copy(downMenuStack = it.downMenuStack + route) }
    }

    fun popDownMenu() {
        navigationRevision.incrementAndGet()
        _uiState.update { state ->
            if (state.downMenuStack.isEmpty()) state
            else {
                val popped = state.downMenuStack.dropLast(1)
                val clearDraft = popped.none { it is DownMenuRoute.AlarmEditor }
                state.copy(
                    downMenuStack = popped,
                    alarmDraft = if (clearDraft) null else state.alarmDraft
                )
            }
        }
    }

    fun closeAllDownMenus() {
        navigationRevision.incrementAndGet()
        _uiState.update { it.copy(downMenuStack = emptyList(), alarmDraft = null) }
    }

    // ===== Toast =====
    fun showToast(text: UiText) {
        _uiState.update { it.copy(toast = text, toastMessage = null) }
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(toast = UiText.Dynamic(message), toastMessage = message) }
    }

    fun clearToast() {
        _uiState.update { it.copy(toast = null, toastMessage = null) }
    }

    // ===== Alarms =====
    private fun canClearQuestAlarm(alarmId: Long): Boolean {
        val state = _uiState.value
        val active = state.ringingAlarm?.takeIf { it.id == alarmId && it.questEnabled } ?: return true
        return onCanDismissQuest(active.id, state.ringingToken, active.questEnabled)
    }

    fun toggleAlarm(id: Long, enabled: Boolean) {
        if (!enabled && (!onCanCancelAlarmOwner(id) || !canClearQuestAlarm(id) || !onCancelAlarmOwner(id))) {
            _uiState.update { it.copy(toast = UiText.Resource(R.string.alarm_change_failed)) }
            return
        }
        val now = wallClockProvider()
        val currentAlarm = _uiState.value.alarms.firstOrNull { it.id == id } ?: return
        val updatedAlarm = currentAlarm.copy(enabled = enabled)
        val exactAllowed = _uiState.value.deliveryStatus.exactAlarmsAllowed
        val nextTrigger = if (enabled) scheduler.scheduleAlarm(updatedAlarm, now) else {
            scheduler.cancelAlarm(updatedAlarm.id)
            null
        }
        val scheduledAlarm = updatedAlarm.copy(nextTriggerEpochMs = nextTrigger)
        val schedulingFailed = enabled && nextTrigger == null
        val toast = if (schedulingFailed) {
            UiText.Resource(R.string.alarm_schedule_failed)
        } else if (enabled) {
            val p = AlarmScheduleCalculator.computeCountdown(checkNotNull(nextTrigger), now)
            UiText.AlarmScheduled(p.lessThanMinute, p.days, p.hours, p.minutes, exactAllowed)
        } else null

        _uiState.update { state ->
            val list = state.alarms.map { if (it.id == id) scheduledAlarm else it }
            state.copy(
                alarms = list,
                ringingAlarm = if (!enabled && state.ringingAlarm?.id == id) null else state.ringingAlarm,
                ringingToken = if (!enabled && state.ringingAlarm?.id == id) 0L else state.ringingToken,
                ringingAudioStatus = if (!enabled && state.ringingAlarm?.id == id) {
                    com.example.platform.ActiveAlarmAudioStatus.IDLE
                } else state.ringingAudioStatus,
                ringingQuestPrompt = if (!enabled && state.ringingAlarm?.id == id) null else state.ringingQuestPrompt,
                ringingQuestStatus = if (!enabled && state.ringingAlarm?.id == id) null else state.ringingQuestStatus,
                ringingQuestFeedbackResId = if (!enabled && state.ringingAlarm?.id == id) null else state.ringingQuestFeedbackResId,
                toast = toast ?: state.toast
            )
        }

        repository?.let { repo ->
            viewModelScope.launch { repo.upsertAlarm(scheduledAlarm, nextTrigger) }
        }
    }

    fun openNewAlarmEditor() {
        val prefs = _uiState.value.preferences
        val draft = AlarmDraft(
            editingId = null,
            hour24 = 9,
            minute = 0,
            label = defaultAlarmLabel,
            repeatDays = setOf(1, 2, 3, 4, 5),
            enabled = true,
            soundName = SYSTEM_DEFAULT_ALARM_SOUND,
            volume = 70,
            fadeIn = prefs.defaultAlarmFade,
            vibration = prefs.defaultAlarmVibration,
            snoozeMinutes = prefs.defaultSnoozeMinutes,
            autoStopMinutes = prefs.defaultAutoStopMinutes,
            smartWake = false,
            dawnMode = false
        )
        _uiState.update {
            it.copy(alarmDraft = draft, downMenuStack = listOf(DownMenuRoute.AlarmEditor))
        }
    }

    fun openEditAlarmEditor(alarmId: Long) {
        val alarm = _uiState.value.alarms.firstOrNull { it.id == alarmId } ?: return
        val draft = AlarmDraft(
            editingId = alarm.id,
            hour24 = alarm.hour24,
            minute = alarm.minute,
            label = alarm.label,
            repeatDays = alarm.repeatDays,
            enabled = alarm.enabled,
            soundName = SYSTEM_DEFAULT_ALARM_SOUND,
            volume = alarm.volume,
            fadeIn = alarm.fadeIn,
            vibration = alarm.vibration,
            snoozeMinutes = alarm.snoozeMinutes,
            autoStopMinutes = alarm.autoStopMinutes,
            smartWake = alarm.smartWake,
            dawnMode = alarm.dawnMode,
            questEnabled = alarm.questEnabled,
            questDifficulty = alarm.questDifficulty
        )
        _uiState.update {
            it.copy(alarmDraft = draft, downMenuStack = listOf(DownMenuRoute.AlarmEditor))
        }
    }

    fun updateAlarmDraft(transform: (AlarmDraft) -> AlarmDraft) {
        _uiState.update { state ->
            val current = state.alarmDraft ?: return@update state
            state.copy(alarmDraft = transform(current))
        }
    }

    fun saveAlarmDraft() {
        val now = wallClockProvider()
        val state = _uiState.value
        val draft = state.alarmDraft ?: return
        val cleanLabel = draft.label.trim().ifEmpty { defaultAlarmLabel }
        val savedAlarm = if (draft.editingId != null) {
            state.alarms.firstOrNull { it.id == draft.editingId }?.copy(
                hour24 = draft.hour24,
                minute = draft.minute,
                label = cleanLabel,
                repeatDays = draft.repeatDays,
                enabled = draft.enabled,
                soundName = SYSTEM_DEFAULT_ALARM_SOUND,
                volume = draft.volume,
                fadeIn = draft.fadeIn,
                vibration = draft.vibration,
                snoozeMinutes = draft.snoozeMinutes,
                autoStopMinutes = draft.autoStopMinutes,
                smartWake = draft.smartWake,
                dawnMode = draft.dawnMode,
                questEnabled = draft.questEnabled,
                questDifficulty = draft.questDifficulty
            ) ?: return
        } else {
            AlarmItem(
                id = ++nextId,
                hour24 = draft.hour24,
                minute = draft.minute,
                label = cleanLabel,
                repeatDays = draft.repeatDays,
                enabled = draft.enabled,
                soundName = SYSTEM_DEFAULT_ALARM_SOUND,
                volume = draft.volume,
                fadeIn = draft.fadeIn,
                vibration = draft.vibration,
                snoozeMinutes = draft.snoozeMinutes,
                autoStopMinutes = draft.autoStopMinutes,
                smartWake = draft.smartWake,
                dawnMode = draft.dawnMode,
                questEnabled = draft.questEnabled,
                questDifficulty = draft.questDifficulty
            )
        }
        val nextTrigger = if (savedAlarm.enabled) scheduler.scheduleAlarm(savedAlarm, now) else {
            scheduler.cancelAlarm(savedAlarm.id)
            null
        }
        val scheduledAlarm = savedAlarm.copy(nextTriggerEpochMs = nextTrigger)
        val schedulingFailed = savedAlarm.enabled && nextTrigger == null
        val toast = if (schedulingFailed) {
            UiText.Resource(R.string.alarm_schedule_failed)
        } else if (savedAlarm.enabled) {
            val p = AlarmScheduleCalculator.computeCountdown(checkNotNull(nextTrigger), now)
            UiText.AlarmScheduled(
                p.lessThanMinute,
                p.days,
                p.hours,
                p.minutes,
                state.deliveryStatus.exactAlarmsAllowed
            )
        } else UiText.Resource(R.string.alarm_saved_toast)

        _uiState.update { current ->
            val updatedList = if (draft.editingId != null) {
                current.alarms.map { if (it.id == savedAlarm.id) scheduledAlarm else it }
            } else listOf(scheduledAlarm) + current.alarms
            current.copy(
                alarms = updatedList,
                alarmDraft = null,
                downMenuStack = emptyList(),
                toast = toast
            )
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.upsertAlarm(scheduledAlarm, nextTrigger) }
        }
    }

    fun duplicateAlarm(alarmId: Long) {
        var copyItem: AlarmItem? = null
        _uiState.update { state ->
            val orig = state.alarms.firstOrNull { it.id == alarmId } ?: return@update state
            val copy = orig.copy(id = ++nextId, enabled = false)
            copyItem = copy
            state.copy(
                alarms = state.alarms + copy,
                downMenuStack = emptyList(),
                toast = UiText.Resource(R.string.alarm_duplicated_toast)
            )
        }
        copyItem?.let { copy ->
            repository?.let { repo ->
                viewModelScope.launch { repo.upsertAlarm(copy, null) }
            }
        }
    }

    fun deleteAlarm(alarmId: Long) {
        if (!onCanCancelAlarmOwner(alarmId) || !canClearQuestAlarm(alarmId) || !onCancelAlarmOwner(alarmId)) {
            _uiState.update { it.copy(toast = UiText.Resource(R.string.alarm_change_failed)) }
            return
        }
        scheduler.cancelAlarm(alarmId)
        _uiState.update { state ->
            state.copy(
                alarms = state.alarms.filterNot { it.id == alarmId },
                ringingAlarm = if (state.ringingAlarm?.id == alarmId) null else state.ringingAlarm,
                ringingToken = if (state.ringingAlarm?.id == alarmId) 0L else state.ringingToken,
                ringingAudioStatus = if (state.ringingAlarm?.id == alarmId) {
                    com.example.platform.ActiveAlarmAudioStatus.IDLE
                } else state.ringingAudioStatus,
                ringingQuestPrompt = if (state.ringingAlarm?.id == alarmId) null else state.ringingQuestPrompt,
                ringingQuestStatus = if (state.ringingAlarm?.id == alarmId) null else state.ringingQuestStatus,
                ringingQuestFeedbackResId = if (state.ringingAlarm?.id == alarmId) null else state.ringingQuestFeedbackResId,
                downMenuStack = emptyList(),
                toast = UiText.Resource(R.string.alarm_deleted_toast)
            )
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.deleteAlarm(alarmId) }
        }
    }

    fun stopRinging() {
        val current = _uiState.value.ringingAlarm
        val token = _uiState.value.ringingToken
        if (current == null) return
        if (!onCanDismissQuest(current.id, token, current.questEnabled)) {
            _uiState.update {
                it.copy(
                    ringingQuestFeedbackResId = when (it.ringingQuestStatus) {
                        AlarmQuestStoreStatus.PERSISTENCE_FAILED -> R.string.alarm_quest_persistence_error
                        AlarmQuestStoreStatus.CORRUPT, AlarmQuestStoreStatus.STALE -> R.string.alarm_quest_corrupt
                        else -> null
                    }
                )
            }
            return
        }
        val cleared = onClearActiveAlarm(current.id, token, com.example.platform.ActiveAlarmPhase.DISMISSED, null)
        if (!cleared) {
            _uiState.update { it.copy(ringingAudioStatus = com.example.platform.ActiveAlarmAudioStatus.ERROR) }
            return
        }
        scheduler.cancelAlarmAutoStop(current.id, token)
        if (current.questEnabled) onClearQuestState(current.id, token)
        onStopRingAudio(current.id, token.takeIf { it > 0L })
        _uiState.update {
            it.copy(
                ringingAlarm = null,
                ringingStartedAtElapsedMs = 0L,
                ringingToken = 0L,
                ringingAudioStatus = com.example.platform.ActiveAlarmAudioStatus.IDLE,
                ringingNotificationPosted = true,
                ringingQuestPrompt = null,
                ringingQuestStatus = null,
                ringingQuestFeedbackResId = null
            )
        }
    }

    fun stopRinging(alarmId: Long, generationToken: Long) {
        val state = _uiState.value
        if (state.ringingAlarm?.id != alarmId || state.ringingToken != generationToken) return
        stopRinging()
    }

    fun snoozeRinging() {
        val current = _uiState.value.ringingAlarm ?: return
        val token = _uiState.value.ringingToken
        val mins = current.snoozeMinutes
        val trigger = AlarmScheduleCalculator.computeSnoozeTrigger(wallClockProvider(), mins)
        val snoozed = onSnoozeActiveAlarm(current, token, trigger)
        if (!snoozed) {
            _uiState.update { it.copy(toast = UiText.Resource(R.string.alarm_snooze_schedule_failed)) }
            return
        }
        scheduler.cancelAlarmAutoStop(current.id, token)
        onStopRingAudio(current.id, token.takeIf { it > 0L })
        _uiState.update { state ->
            state.copy(
                ringingAlarm = null,
                ringingStartedAtElapsedMs = 0L,
                ringingToken = 0L,
                ringingAudioStatus = com.example.platform.ActiveAlarmAudioStatus.IDLE,
                ringingNotificationPosted = true,
                ringingQuestPrompt = null,
                ringingQuestStatus = null,
                ringingQuestFeedbackResId = null,
                toast = UiText.Resource(R.string.alarm_snoozed_toast, mins)
            )
        }
    }

    fun snoozeRinging(alarmId: Long, generationToken: Long) {
        val state = _uiState.value
        if (state.ringingAlarm?.id != alarmId || state.ringingToken != generationToken) return
        snoozeRinging()
    }

    fun submitQuestAnswer(alarmId: Long, token: Long, answer: String) {
        val state = _uiState.value
        val current = state.ringingAlarm?.takeIf {
            it.id == alarmId && it.questEnabled && state.ringingToken == token
        } ?: return
        if (token <= 0L) return
        val result = onSubmitQuestAnswer(current.id, token, answer)
        val feedback = when (result.status) {
            AlarmQuestStoreStatus.READY -> R.string.alarm_quest_wrong
            AlarmQuestStoreStatus.PERSISTENCE_FAILED -> R.string.alarm_quest_persistence_error
            AlarmQuestStoreStatus.CORRUPT, AlarmQuestStoreStatus.STALE -> R.string.alarm_quest_corrupt
            else -> null
        }
        _uiState.update { state ->
            if (state.ringingAlarm?.id != current.id || state.ringingToken != token) state
            else state.copy(
                ringingQuestPrompt = result.prompt ?: state.ringingQuestPrompt,
                ringingQuestStatus = result.status,
                ringingQuestFeedbackResId = feedback
            )
        }
    }

    fun armQuestRecovery(alarmId: Long, token: Long) = updateQuestRecoveryState(alarmId, token) { id, generation ->
        onArmQuestRecovery(id, generation)
    }

    fun confirmQuestRecovery(alarmId: Long, token: Long) = updateQuestRecoveryState(alarmId, token) { id, generation ->
        onConfirmQuestRecovery(id, generation)
    }

    private fun updateQuestRecoveryState(
        alarmId: Long,
        token: Long,
        action: (Long, Long) -> AlarmQuestStoreResult
    ) {
        val state = _uiState.value
        val current = state.ringingAlarm?.takeIf {
            it.id == alarmId && it.questEnabled && state.ringingToken == token
        } ?: return
        if (token <= 0L) return
        val result = action(current.id, token)
        val feedback = when (result.status) {
            AlarmQuestStoreStatus.PERSISTENCE_FAILED -> R.string.alarm_quest_persistence_error
            AlarmQuestStoreStatus.CORRUPT, AlarmQuestStoreStatus.STALE -> R.string.alarm_quest_corrupt
            else -> null
        }
        _uiState.update { state ->
            if (state.ringingAlarm?.id != current.id || state.ringingToken != token) state
            else state.copy(
                ringingQuestPrompt = result.prompt ?: state.ringingQuestPrompt,
                ringingQuestStatus = result.status,
                ringingQuestFeedbackResId = feedback
            )
        }
    }

    // ===== World Clock & Globe =====
    fun setWorldMode(mode: WorldMode) {
        _uiState.update { it.copy(worldMode = mode) }
    }

    fun selectCity(cityId: String) {
        _uiState.update { it.copy(selectedCityId = cityId) }
    }

    fun openCityDetail(cityId: String) {
        _uiState.update {
            it.copy(
                selectedCityId = cityId,
                downMenuStack = it.downMenuStack + DownMenuRoute.CityDetail(cityId)
            )
        }
    }

    fun addCity(cityId: String) {
        var added = false
        var nextSortOrder = 0
        _uiState.update { state ->
            if (cityId in state.savedCityIds) {
                state
            } else {
                added = true
                nextSortOrder = state.savedCityIds.size
                state.copy(
                    savedCityIds = state.savedCityIds + cityId,
                    homeCityId = if (state.savedCityIds.isEmpty()) cityId else state.homeCityId,
                    selectedCityId = cityId,
                    downMenuStack = emptyList(),
                    toast = UiText.Resource(R.string.world_city_added_toast)
                )
            }
        }
        if (!added) return
        repository?.let { repo ->
            val city = _uiState.value.cities.firstOrNull { it.id == cityId }
            val entity = SavedCityEntity(
                cityId = cityId,
                sortOrder = nextSortOrder,
                isHome = nextSortOrder == 0,
                isFavorite = city?.isFavorite ?: false,
                styleOverride = null
            )
            cachedCityEntities = cachedCityEntities + (cityId to entity)
            viewModelScope.launch { repo.upsertCity(entity) }
        }
    }

    fun removeCity(cityId: String) {
        var nextHomeId = ""
        var didRemove = false
        _uiState.update { state ->
            if (cityId !in state.savedCityIds) return@update state
            didRemove = true
            val nextSaved = state.savedCityIds.filterNot { it == cityId }
            nextHomeId = if (cityId == state.homeCityId) nextSaved.firstOrNull().orEmpty() else state.homeCityId
            state.copy(
                savedCityIds = nextSaved,
                homeCityId = nextHomeId,
                selectedCityId = if (state.selectedCityId == cityId) nextHomeId else state.selectedCityId,
                downMenuStack = emptyList()
            )
        }
        if (!didRemove) return
        repository?.let { repo ->
            cachedCityEntities = cachedCityEntities - cityId
            cachedCityEntities = cachedCityEntities.mapValues { (id, entity) ->
                entity.copy(isHome = id == nextHomeId)
            }
            viewModelScope.launch {
                repo.deleteCity(cityId)
                repo.setHomeCity(nextHomeId)
            }
        }
    }

    fun setHomeCity(cityId: String) {
        cachedCityEntities = cachedCityEntities.mapValues { (id, entity) ->
            entity.copy(isHome = (id == cityId))
        }
        _uiState.update {
            it.copy(
                homeCityId = cityId,
                selectedCityId = cityId,
                downMenuStack = emptyList(),
                toast = UiText.Resource(R.string.world_home_updated_toast)
            )
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.setHomeCity(cityId) }
        }
    }

    fun toggleFavoriteCity(cityId: String) {
        var newFav = false
        _uiState.update { state ->
            state.copy(cities = state.cities.map {
                if (it.id == cityId) {
                    newFav = !it.isFavorite
                    it.copy(isFavorite = newFav)
                } else it
            })
        }
        repository?.let { repo ->
            cachedCityEntities[cityId]?.let { existing ->
                val updated = existing.copy(isFavorite = newFav)
                cachedCityEntities = cachedCityEntities + (cityId to updated)
                viewModelScope.launch { repo.upsertCity(updated) }
            }
        }
    }

    fun setCityClockOverride(cityId: String, style: ClockStyle?) {
        _uiState.update { state ->
            val next = state.cityClockOverrides.toMutableMap()
            if (style == null) next.remove(cityId) else next[cityId] = style
            state.copy(cityClockOverrides = next)
        }
        repository?.let { repo ->
            cachedCityEntities[cityId]?.let { existing ->
                viewModelScope.launch { repo.updateCityOverride(existing, style) }
            }
        }
    }

    fun updateGlobeTransform(rotX: Float, rotY: Float, zoom: Float) {
        _uiState.update {
            it.copy(
                globeRotX = rotX.coerceIn(-1.45f, 1.45f),
                globeRotY = rotY,
                globeZoom = zoom.coerceIn(0.85f, 2.5f)
            )
        }
    }

    fun setGlobeTimeOffset(minutes: Int) {
        _uiState.update { it.copy(globeTimeOffsetMin = minutes.coerceIn(-720, 720)) }
    }

    fun resetGlobe() {
        _uiState.update {
            it.copy(globeRotX = 0.42f, globeRotY = -0.65f, globeZoom = 1.0f, globeTimeOffsetMin = 0)
        }
    }

    // ===== Timers =====
    private fun scheduleTimerResult(timer: TimerItem): TimerScheduleResult = try {
        scheduler.scheduleTimer(timer)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)
    }

    private fun pauseTimerAfterScheduleFailure(timer: TimerItem, nowEpochMs: Long): TimerItem {
        val remaining = TimerStateCalculator.remainingSeconds(
            running = timer.running,
            deadlineEpochMs = timer.deadlineEpochMs,
            storedRemainingSeconds = timer.remainingSeconds,
            nowEpochMs = nowEpochMs
        )
        return timer.copy(
            running = false,
            remainingSeconds = remaining,
            endElapsedMs = null,
            deadlineEpochMs = null,
            firedDeadlineEpochMs = null
        )
    }

    private fun showTimerScheduleFailure() {
        showToast(UiText.Resource(R.string.timer_schedule_failed))
    }

    private suspend fun restoreTimerAfterPersistenceFailure(
        repo: DaylightLocalRepository,
        previous: TimerItem,
        attempted: TimerItem,
        nowEpochMs: Long
    ): TimerItem {
        if (attempted.running) runCatching { scheduler.cancelTimer(attempted.id) }
        val restored = if (previous.running) {
            if (scheduleTimerResult(previous) is TimerScheduleResult.Scheduled) {
                previous
            } else {
                pauseTimerAfterScheduleFailure(previous, nowEpochMs)
            }
        } else {
            previous
        }
        _uiState.update { state ->
            val updated = state.timers.map { timer ->
                if (timer.id == previous.id) restored else timer
            }
            state.copy(timers = if (updated.any { it.id == previous.id }) updated else updated + restored)
        }
        if (previous.running && !restored.running) runCatching { repo.upsertTimer(restored) }
        showToast(UiText.Resource(R.string.timer_persist_failed))
        return restored
    }

    fun toggleTimer(id: Long) {
        val nowMono = elapsedRealtimeProvider()
        val nowWall = wallClockProvider()
        val current = _uiState.value.timers.firstOrNull { it.id == id } ?: return
        val changed = if (current.running) {
            val remMs = when {
                current.endElapsedMs != null -> (current.endElapsedMs - nowMono).coerceAtLeast(0L)
                current.deadlineEpochMs != null -> (current.deadlineEpochMs - nowWall).coerceAtLeast(0L)
                else -> current.remainingSeconds * 1000L
            }
            current.copy(
                running = false,
                remainingSeconds = ((remMs + 999L) / 1000L).toInt(),
                endElapsedMs = null,
                deadlineEpochMs = null,
                firedDeadlineEpochMs = null
            )
        } else {
            val startSec = if (current.remainingSeconds <= 0) current.totalSeconds else current.remainingSeconds
            current.copy(
                running = true,
                remainingSeconds = startSec,
                endElapsedMs = nowMono + startSec * 1000L,
                deadlineEpochMs = nowWall + startSec * 1000L,
                firedDeadlineEpochMs = null
            )
        }

        if (changed.running) {
            if (scheduleTimerResult(changed) !is TimerScheduleResult.Scheduled) {
                showTimerScheduleFailure()
                return
            }
        } else {
            runCatching { scheduler.cancelTimer(changed.id) }
        }
        _uiState.update { state ->
            state.copy(timers = state.timers.map { timer -> if (timer.id == id) changed else timer })
        }
        repository?.let { repo ->
            viewModelScope.launch {
                try {
                    repo.upsertTimer(changed)
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        restoreTimerAfterPersistenceFailure(repo, current, changed, nowWall)
                    }
                    throw cancelled
                } catch (_: Exception) {
                    restoreTimerAfterPersistenceFailure(repo, current, changed, nowWall)
                }
            }
        }
    }

    fun resetTimer(id: Long) {
        val previous = _uiState.value.timers.firstOrNull { it.id == id } ?: return
        runCatching { scheduler.cancelTimer(id) }
        val resetItem = previous.copy(
            running = false,
            remainingSeconds = previous.totalSeconds,
            endElapsedMs = null,
            deadlineEpochMs = null,
            firedDeadlineEpochMs = null
        )
        _uiState.update { state ->
            state.copy(timers = state.timers.map { timer -> if (timer.id == id) resetItem else timer })
        }
        repository?.let { repo ->
            viewModelScope.launch {
                try {
                    repo.upsertTimer(resetItem)
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        restoreTimerAfterPersistenceFailure(repo, previous, resetItem, wallClockProvider())
                    }
                    throw cancelled
                } catch (_: Exception) {
                    restoreTimerAfterPersistenceFailure(repo, previous, resetItem, wallClockProvider())
                }
            }
        }
    }

    fun deleteTimer(id: Long) {
        val previous = _uiState.value.timers.firstOrNull { it.id == id } ?: return
        runCatching { scheduler.cancelTimer(id) }
        _uiState.update { state -> state.copy(timers = state.timers.filterNot { it.id == id }) }
        repository?.let { repo ->
            viewModelScope.launch {
                try {
                    repo.deleteTimer(id)
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        restoreTimerAfterPersistenceFailure(
                            repo,
                            previous,
                            previous.copy(running = false, deadlineEpochMs = null, endElapsedMs = null),
                            wallClockProvider()
                        )
                    }
                    throw cancelled
                } catch (_: Exception) {
                    restoreTimerAfterPersistenceFailure(
                        repo,
                        previous,
                        previous.copy(running = false, deadlineEpochMs = null, endElapsedMs = null),
                        wallClockProvider()
                    )
                }
            }
        }
    }

    private fun rollbackCreatedTimer(id: Long) {
        _uiState.update { state -> state.copy(timers = state.timers.filterNot { it.id == id }) }
        runCatching { scheduler.cancelTimer(id) }
    }

    fun createTimer(name: String, totalSeconds: Int, onComplete: () -> Unit = {}): Boolean {
        if (timerCreationInFlight) return false
        timerCreationInFlight = true
        val safeSec = totalSeconds.coerceIn(10, 10800)
        val nowMono = elapsedRealtimeProvider()
        val nowWall = wallClockProvider()
        val cleanName = name.trim().ifEmpty { defaultTimerLabel }
        val created = TimerItem(
            id = ++nextId,
            name = cleanName,
            totalSeconds = safeSec,
            remainingSeconds = safeSec,
            running = true,
            endElapsedMs = nowMono + safeSec * 1000L,
            deadlineEpochMs = nowWall + safeSec * 1000L,
            firedDeadlineEpochMs = null
        )
        val scheduleResult = try {
            scheduleTimerResult(created)
        } catch (cancelled: CancellationException) {
            timerCreationInFlight = false
            onComplete()
            throw cancelled
        }
        if (scheduleResult !is TimerScheduleResult.Scheduled) {
            timerCreationInFlight = false
            showTimerScheduleFailure()
            onComplete()
            return false
        }

        _uiState.update { state ->
            state.copy(
                timers = state.timers + created,
                downMenuStack = emptyList()
            )
        }
        val repo = repository
        if (repo == null) {
            timerCreationInFlight = false
            onComplete()
        } else {
            viewModelScope.launch {
                try {
                    repo.upsertTimer(created)
                } catch (cancelled: CancellationException) {
                    rollbackCreatedTimer(created.id)
                    throw cancelled
                } catch (error: Exception) {
                    rollbackCreatedTimer(created.id)
                    showToast(UiText.Resource(R.string.timer_persist_failed))
                } finally {
                    timerCreationInFlight = false
                    onComplete()
                }
            }
        }
        return true
    }

    fun dismissFinishedTimer() {
        _uiState.update { it.copy(finishedTimer = null) }
    }

    fun repeatFinishedTimer() {
        val done = _uiState.value.finishedTimer ?: return
        val nowMono = elapsedRealtimeProvider()
        val nowWall = wallClockProvider()
        val current = _uiState.value.timers.firstOrNull { it.id == done.id } ?: done
        val restarted = current.copy(
            running = true,
            remainingSeconds = current.totalSeconds,
            endElapsedMs = nowMono + current.totalSeconds * 1000L,
            deadlineEpochMs = nowWall + current.totalSeconds * 1000L,
            firedDeadlineEpochMs = null
        )
        if (scheduleTimerResult(restarted) !is TimerScheduleResult.Scheduled) {
            showTimerScheduleFailure()
            return
        }
        _uiState.update { state ->
            state.copy(
                finishedTimer = null,
                timers = state.timers.map { timer -> if (timer.id == restarted.id) restarted else timer }
            )
        }
        repository?.let { repo ->
            viewModelScope.launch {
                try {
                    repo.upsertTimer(restarted)
                } catch (cancelled: CancellationException) {
                    val restored = withContext(NonCancellable) {
                        restoreTimerAfterPersistenceFailure(repo, current, restarted, nowWall)
                    }
                    _uiState.update { it.copy(finishedTimer = restored) }
                    throw cancelled
                } catch (_: Exception) {
                    val restored = restoreTimerAfterPersistenceFailure(repo, current, restarted, nowWall)
                    _uiState.update { it.copy(finishedTimer = restored) }
                }
            }
        }
    }

    // ===== Stopwatch =====
    fun toggleStopwatch() {
        val nowMono = elapsedRealtimeProvider()
        _uiState.update { state ->
            val sw = state.stopwatch
            if (sw.running) {
                val total = sw.accumulatedMs + (nowMono - sw.startElapsedMs).coerceAtLeast(0L)
                state.copy(
                    stopwatch = sw.copy(running = false, accumulatedMs = total, startElapsedMs = 0L),
                    stopwatchDisplayMs = total
                )
            } else {
                state.copy(
                    stopwatch = sw.copy(running = true, startElapsedMs = nowMono)
                )
            }
        }
    }

    fun recordStopwatchLap() {
        val nowMono = elapsedRealtimeProvider()
        _uiState.update { state ->
            val sw = state.stopwatch
            if (!sw.running) return@update state
            val nowTotal = sw.accumulatedMs + (nowMono - sw.startElapsedMs).coerceAtLeast(0L)
            val prevTotal = sw.laps.lastOrNull()?.totalMs ?: 0L
            val lap = StopwatchLap(
                index = sw.laps.size + 1,
                splitMs = (nowTotal - prevTotal).coerceAtLeast(0L),
                totalMs = nowTotal
            )
            state.copy(
                stopwatch = sw.copy(laps = sw.laps + lap),
                stopwatchDisplayMs = nowTotal
            )
        }
    }

    fun resetStopwatch() {
        _uiState.update {
            it.copy(stopwatch = StopwatchState(), stopwatchDisplayMs = 0L)
        }
    }

    fun saveStopwatchSession() {
        val state = _uiState.value
        val total = state.stopwatchDisplayMs
        val lapCount = state.stopwatch.laps.size
        val now = wallClockProvider()
        if (total <= 0L) return
        val label = AlarmScheduleCalculator.formatShortEventTime(now)
        _uiState.update { it.copy(toast = UiText.Resource(R.string.sw_saved_toast), toastMessage = null) }
        repository?.let { repo ->
            viewModelScope.launch {
                repo.saveStopwatchSession(
                    totalMs = total,
                    lapCount = lapCount,
                    savedAtEpochMs = now,
                    label = label
                )
            }
        }
    }

    // ===== Daylight Wake-up 0.3.1 =====
    private fun formatMinutesOfDay(minutes: Int): String {
        val m = ((minutes % 1440) + 1440) % 1440
        return String.format(Locale.ROOT, "%02d:%02d", m / 60, m % 60)
    }

    private fun syncWakeUiFromConfig(cfg: WakeConfigEntity) {
        _uiState.update { state ->
            state.copy(
                wake = state.wake.copy(
                    windowStart = formatMinutesOfDay(cfg.windowStartMinutesOfDay),
                    windowEnd = formatMinutesOfDay(cfg.windowEndMinutesOfDay),
                    hasPhaseAnchor = cfg.phaseOriginAtEpochMs != null,
                    phaseOriginAtEpochMs = cfg.phaseOriginAtEpochMs,
                    bedMinutesOfDay = cfg.bedMinutesOfDay,
                    lastActivityOffsetMin = cfg.lastActivityOffsetMin,
                    useLastActivityObservation = cfg.useLastActivityObservation &&
                        confirmedLastActivityOffsetMin == cfg.lastActivityOffsetMin,
                    windowStartMinutesOfDay = cfg.windowStartMinutesOfDay,
                    windowEndMinutesOfDay = cfg.windowEndMinutesOfDay,
                    minSleepHours = cfg.minSleepHours,
                    targetSleepHours = cfg.targetSleepHours,
                    tauWakeHours = cfg.tauWakeHours,
                    tauSleepHours = cfg.tauSleepHours,
                    latencyMeanMinutes = cfg.latencyMeanMinutes,
                    latencySdMinutes = cfg.latencySdMinutes,
                    simulationSamples = cfg.simulationSamples,
                    allowPopulationPriorAlignment = cfg.allowPopulationPriorAlignment,
                    useModelledRoomLight = cfg.useModelledRoomLight,
                    timezone = cfg.timezone,
                    addressLabel = cfg.addressLabel,
                    observerLocationConfirmed = cfg.observerLocationConfirmed,
                    latitudeDeg = cfg.latitudeDeg,
                    longitudeDeg = cfg.longitudeDeg,
                    floorIndex = cfg.floorIndex,
                    roomWidthM = cfg.roomWidthM,
                    roomDepthM = cfg.roomDepthM,
                    roomHeightM = cfg.roomHeightM,
                    windowAzimuthDeg = cfg.windowAzimuthDeg,
                    windowWidthM = cfg.windowWidthM,
                    windowHeightM = cfg.windowHeightM,
                    windowSillHeightM = cfg.windowSillHeightM,
                    windowTransmittance = cfg.windowTransmittance,
                    bedDistanceFromWindowM = cfg.bedDistanceFromWindowM,
                    observerGroundElevationM = cfg.observerGroundElevationM,
                    floorToFloorM = cfg.floorToFloorM,
                    windowHeightAboveGroundM = cfg.windowHeightAboveGroundM,
                    windowOffsetEastM = cfg.windowOffsetEastM,
                    windowOffsetNorthM = cfg.windowOffsetNorthM,
                    reflectanceWalls = cfg.reflectanceWalls,
                    reflectanceFloor = cfg.reflectanceFloor,
                    reflectanceCeiling = cfg.reflectanceCeiling,
                    reflectanceWindowWall = cfg.reflectanceWindowWall,
                    windowOpenAreaFraction = cfg.windowOpenAreaFraction,
                    bedLateralOffsetM = cfg.bedLateralOffsetM,
                    bedRotationDeg = cfg.bedRotationDeg,
                    headOffsetFromCenterM = cfg.headOffsetFromCenterM,
                    headEndSign = cfg.headEndSign,
                    eyeHeightAboveFloorM = cfg.eyeHeightAboveFloorM,
                    eyePlaneAzimuthDeg = cfg.eyePlaneAzimuthDeg,
                    eyePlaneElevationDeg = cfg.eyePlaneElevationDeg,
                    cieSkyType = cfg.cieSkyType
                )
            )
        }
    }

    private fun buildNightTimestamps(cfg: WakeConfigEntity, referenceEpochMs: Long): Triple<Long, Long, Long> {
        val tz = TimeZone.getTimeZone(cfg.timezone)
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = referenceEpochMs
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // Anchor wake date to tomorrow morning so bedtime is tonight (or previous evening if bedtime >= 12:00)
        cal.add(Calendar.DAY_OF_YEAR, 1)
        val wakeYear = cal.get(Calendar.YEAR)
        val wakeDay = cal.get(Calendar.DAY_OF_YEAR)

        fun atMinuteOfDay(dayOffset: Int, minuteOfDay: Int): Long {
            val c = Calendar.getInstance(tz).apply {
                clear()
                set(Calendar.YEAR, wakeYear)
                set(Calendar.DAY_OF_YEAR, wakeDay + dayOffset)
                set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
                set(Calendar.MINUTE, minuteOfDay % 60)
            }
            return c.timeInMillis
        }

        val bedDayOffset = if (cfg.bedMinutesOfDay >= 12 * 60) -1 else 0
        val bedMs = atMinuteOfDay(bedDayOffset, cfg.bedMinutesOfDay)
        val winStartMs = atMinuteOfDay(0, cfg.windowStartMinutesOfDay)
        val winEndOffset = if (cfg.windowEndMinutesOfDay <= cfg.windowStartMinutesOfDay) 1 else 0
        val winEndMs = atMinuteOfDay(winEndOffset, cfg.windowEndMinutesOfDay)
        return Triple(bedMs, winStartMs, winEndMs)
    }

    fun recomputeWakeRecommendation() {
        val cfg = runCatching { cachedWakeConfig.withPythonCompatibleGeometry() }.getOrElse { error ->
            reportWakeGeometryError(error)
            return
        }
        val sessions = _uiState.value.wake.loggedSessions.filterNot { it.source == "health_connect" }
        val now = wallClockProvider()
        val confirmedLastActivityOffset = confirmedLastActivityOffsetMin
        wakeComputeJob?.cancel()
        wakeComputeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(wake = it.wake.copy(isComputing = true, errorMessage = null, errorUiText = null))
            }
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val (bedMs, winStartMs, winEndMs) = buildNightTimestamps(cfg, now)
                    val lastActivityMs = if (
                        cfg.useLastActivityObservation &&
                        confirmedLastActivityOffset == cfg.lastActivityOffsetMin &&
                        cfg.lastActivityOffsetMin >= 0
                    ) {
                        bedMs + cfg.lastActivityOffsetMin * 60_000L
                    } else null
                    val currentSession = ModelSleepSession(
                        bedEntryEpochMs = bedMs,
                        lastActivityEpochMs = lastActivityMs,
                        wakeEpochMs = null,
                        sleepOnsetEpochMs = null,
                        source = "configured_schedule_forecast",
                        nightId = "current"
                    )
                    val modelCfg = cfg.toWakeModelConfig()
                    val cycleDist = WakeOptimizer.fitCycleDistribution(modelCfg)
                    val onsetCal = WakeOptimizer.fitSleepOnsetLatency(sessions, modelCfg)
                    // Photopic daylight transfer and melanopic EDI are different
                    // quantities. Until a measured SPD/EDI series is supplied, do not
                    // pass a photopic room estimate into the optimizer's EDI score.
                    val lightSamples = emptyList<com.example.domain.wake.LightSample>()
                    val lightNote = if (cfg.useModelledRoomLight) {
                        "photopic_room_model_does_not_supply_melanopic_edi"
                    } else {
                        "no_measured_melanopic_edi_source"
                    }
                    WakeOptimizer.recommendAlarm(
                        currentSession = currentSession,
                        history = sessions,
                        config = modelCfg,
                        windowStartEpochMs = winStartMs,
                        windowEndEpochMs = winEndMs,
                        cycleDistribution = cycleDist,
                        stageProfile = null,
                        lightSamples = lightSamples,
                        lightSourceNote = lightNote,
                        sleepOnsetCalibration = onsetCal
                    )
                }
            }
            _uiState.update { state ->
                result.fold(
                    onSuccess = { rec ->
                        val activeSel = state.wake.selectedCandidateEpochMs?.takeIf { sel ->
                            rec.allCandidatesChronological.any { it.epochMs == sel }
                        }
                        val activeCand = rec.allCandidatesChronological.firstOrNull { it.epochMs == activeSel } ?: rec.best
                        val covPct = ((activeCand.prewakeLightCoverageFraction ?: 0.0) * 100.0).roundToInt()
                        state.copy(
                            wake = state.wake.copy(
                                isComputing = false,
                                errorMessage = null,
                                targetTime = activeCand.localTimeText,
                                windowStart = formatMinutesOfDay(cfg.windowStartMinutesOfDay),
                                windowEnd = formatMinutesOfDay(cfg.windowEndMinutesOfDay),
                                ediCoveragePercent = covPct,
                                selectedCandidateEpochMs = activeSel,
                                recommendation = rec
                            )
                        )
                    },
                    onFailure = { err ->
                        val errUiText = if (err is WakeModelInputError) {
                            when (err.errorCode) {
                                WakeErrorCode.WINDOW_END_BEFORE_START -> UiText.Resource(R.string.wake_err_window_order)
                                WakeErrorCode.BED_AFTER_WINDOW_END -> UiText.Resource(R.string.wake_err_bed_after_window)
                                WakeErrorCode.INVALID_SLEEP_WINDOW -> UiText.Resource(R.string.wake_err_invalid_window)
                                WakeErrorCode.NO_CANDIDATE_MEETS_MIN_SLEEP -> UiText.Resource(
                                    R.string.wake_err_no_candidate,
                                    err.errorArgs.getOrNull(0) ?: 0.0,
                                    err.errorArgs.getOrNull(1) ?: 0
                                )
                                null -> UiText.Dynamic(err.message ?: "")
                            }
                        } else {
                            UiText.Resource(R.string.wake_err_generic)
                        }
                        state.copy(
                            wake = state.wake.copy(
                                isComputing = false,
                                errorMessage = err.message,
                                errorUiText = errUiText,
                                recommendation = null
                            )
                        )
                    }
                )
            }
        }
    }

    fun updateWakeConfigEntity(transform: (WakeConfigEntity) -> WakeConfigEntity) {
        val previous = cachedWakeConfig
        val next = runCatching { transform(previous).withPythonCompatibleGeometry() }
            .getOrElse { error ->
                reportWakeGeometryError(error)
                return
            }
        val explicitlyConfirmed = next.lastActivityOffsetExplicitlyConfirmed
        next.lastActivityOffsetExplicitlyConfirmed = false
        confirmedLastActivityOffsetMin = when {
            !next.useLastActivityObservation -> null
            explicitlyConfirmed -> next.lastActivityOffsetMin
            next.lastActivityOffsetMin != previous.lastActivityOffsetMin -> null
            else -> confirmedLastActivityOffsetMin
        }
        cachedWakeConfig = next
        syncWakeUiFromConfig(next)
        repository?.let { repo ->
            viewModelScope.launch { repo.saveWakeConfig(next) }
        }
        recomputeWakeRecommendation()
        // WakeConfig controls Earth/Timeline observer and bedtime data. Refresh
        // the rich widget snapshot immediately instead of waiting for onResume.
        runCatching { syncWidgetsSnapshot() }
    }

    private fun reportWakeGeometryError(error: Throwable) {
        val message = error.message?.takeIf { it.isNotBlank() } ?: "Invalid room geometry"
        _uiState.update { state ->
            state.copy(
                wake = state.wake.copy(
                    isComputing = false,
                    targetTime = "--:--",
                    errorMessage = message,
                    errorUiText = UiText.Dynamic(message),
                    recommendation = null,
                    selectedCandidateEpochMs = null
                )
            )
        }
    }

    fun selectWakeCandidate(epochMs: Long) {
        _uiState.update { state ->
            val rec = state.wake.recommendation ?: return@update state
            val cand = rec.allCandidatesChronological.firstOrNull { it.epochMs == epochMs } ?: return@update state
            state.copy(
                wake = state.wake.copy(
                    selectedCandidateEpochMs = epochMs,
                    targetTime = cand.localTimeText,
                    ediCoveragePercent = ((cand.prewakeLightCoverageFraction ?: 0.0) * 100.0).roundToInt()
                )
            )
        }
    }

    fun setPhaseAnchor(hour24: Int, minute: Int) {
        updateWakeConfigEntity { cfg ->
            val tz = TimeZone.getTimeZone(cfg.timezone)
            val cal = Calendar.getInstance(tz).apply {
                timeInMillis = wallClockProvider()
                set(Calendar.HOUR_OF_DAY, hour24.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            cfg.copy(phaseOriginAtEpochMs = cal.timeInMillis, phaseOriginSource = "manual_anchor")
        }
    }

    fun clearPhaseAnchor() {
        updateWakeConfigEntity { cfg ->
            cfg.copy(phaseOriginAtEpochMs = null, phaseOriginSource = "unanchored")
        }
    }

    fun toggleModelledRoomLight() {
        updateWakeConfigEntity { it.copy(useModelledRoomLight = !it.useModelledRoomLight) }
    }

    fun logSleepSession(
        bedMinutesOfDay: Int,
        wakeMinutesOfDay: Int,
        source: String,
        daysAgo: Int = 1
    ) {
        val cfg = cachedWakeConfig
        val tz = TimeZone.getTimeZone(cfg.timezone)
        val now = wallClockProvider()
        val cal = Calendar.getInstance(tz).apply {
            timeInMillis = now
            add(Calendar.DAY_OF_YEAR, -daysAgo.coerceAtLeast(0))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val wakeYear = cal.get(Calendar.YEAR)
        val wakeDay = cal.get(Calendar.DAY_OF_YEAR)

        fun atDay(offset: Int, minOfDay: Int): Long = Calendar.getInstance(tz).apply {
            clear()
            set(Calendar.YEAR, wakeYear)
            set(Calendar.DAY_OF_YEAR, wakeDay + offset)
            set(Calendar.HOUR_OF_DAY, ((minOfDay % 1440) + 1440) % 1440 / 60)
            set(Calendar.MINUTE, ((minOfDay % 1440) + 1440) % 1440 % 60)
        }.timeInMillis

        val bedOffset = if (bedMinutesOfDay >= wakeMinutesOfDay) -1 else 0
        val bedMs = atDay(bedOffset, bedMinutesOfDay)
        val wakeMs = atDay(0, wakeMinutesOfDay)
        val session = ModelSleepSession(
            bedEntryEpochMs = bedMs,
            // The manual form records only bed entry and wake time. Do not fabricate
            // sleep onset or movement timestamps: the optimizer must retain its configured
            // latency distribution and uncertainty until an actual source supplies them.
            lastActivityEpochMs = null,
            wakeEpochMs = wakeMs,
            sleepOnsetEpochMs = null,
            source = source,
            nightId = "night_${System.currentTimeMillis()}_$daysAgo"
        )
        _uiState.update { state ->
            val updated = (listOf(session) + state.wake.loggedSessions)
                .sortedByDescending { it.bedEntryEpochMs }
            state.copy(
                wake = state.wake.copy(loggedSessions = updated),
                downMenuStack = emptyList(),
                toast = UiText.Resource(R.string.sleep_saved_toast),
                toastMessage = null
            )
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.saveWakeSleepSession(session) }
        }
        recomputeWakeRecommendation()
    }

    fun deleteSleepSession(nightId: String) {
        _uiState.update { state ->
            state.copy(
                wake = state.wake.copy(
                    loggedSessions = state.wake.loggedSessions.filterNot { it.nightId == nightId }
                )
            )
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.deleteWakeSleepSession(nightId) }
        }
        recomputeWakeRecommendation()
    }

    fun applyWakeTimeToNewAlarm() {
        val state = _uiState.value
        val target = state.wake.targetTime
        val parts = target.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
        val min = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val prefs = state.preferences
        val existing = state.alarms.firstOrNull {
            it.smartWake || it.label.equals("Daylight Wake-up", ignoreCase = true)
        }
        val draft = if (existing != null) {
            AlarmDraft(
                editingId = existing.id,
                hour24 = hour,
                minute = min,
                label = existing.label.ifBlank { "Daylight Wake-up" },
                repeatDays = existing.repeatDays,
                enabled = true,
                soundName = SYSTEM_DEFAULT_ALARM_SOUND,
                volume = existing.volume,
                fadeIn = existing.fadeIn,
                dawnMode = existing.dawnMode,
                vibration = existing.vibration,
                snoozeMinutes = existing.snoozeMinutes,
                autoStopMinutes = existing.autoStopMinutes,
                smartWake = true
            )
        } else {
            AlarmDraft(
                editingId = null,
                hour24 = hour,
                minute = min,
                label = "Daylight Wake-up",
                repeatDays = setOf(1, 2, 3, 4, 5),
                enabled = true,
                soundName = SYSTEM_DEFAULT_ALARM_SOUND,
                volume = 72,
                fadeIn = true,
                vibration = prefs.defaultAlarmVibration,
                snoozeMinutes = prefs.defaultSnoozeMinutes,
                autoStopMinutes = prefs.defaultAutoStopMinutes,
                smartWake = true
            )
        }
        _uiState.update {
            it.copy(
                alarmDraft = draft,
                downMenuStack = listOf(DownMenuRoute.AlarmEditor)
            )
        }
    }

    // ===== Settings =====
    fun setSettingsSection(section: SettingsSection) {
        navigationRevision.incrementAndGet()
        if (section == SettingsSection.WIDGETS) {
            navigate(AppRoute.WIDGETS)
        } else {
            _uiState.update { state ->
                val nextRoute = if (state.route == AppRoute.WIDGETS) AppRoute.SETTINGS else state.route
                state.copy(
                    settingsSection = section,
                    route = nextRoute,
                    downMenuStack = if (nextRoute != state.route) emptyList() else state.downMenuStack,
                    alarmDraft = if (nextRoute != state.route) null else state.alarmDraft
                )
            }
        }
    }

    private fun applyPreferences(
        state: DaylightClockUiState,
        prefs: AppPreferences,
        applyInitialRoute: Boolean
    ): DaylightClockUiState {
        val weatherGateChanged = prefs.weatherSourceEnabled != state.preferences.weatherSourceEnabled ||
            prefs.appOfflineMode != state.preferences.appOfflineMode ||
            prefs.dataSaver != state.preferences.dataSaver
        if (weatherGateChanged) {
            // Do not allow an older response to repopulate state after a source/gating change.
            weatherRequestRevision.incrementAndGet()
            automaticRefreshEpochMs.remove("weather")
        }
        if (prefs.locationOptIn != state.preferences.locationOptIn) {
            automaticRefreshEpochMs.remove("location")
            locationRequestRevision.incrementAndGet()
            locationRefreshJob?.cancel()
        }
        if (prefs.calendarOptIn != state.preferences.calendarOptIn) {
            automaticRefreshEpochMs.remove("calendar")
            calendarRequestRevision.incrementAndGet()
            calendarRefreshJob?.cancel()
        }
        if (prefs.homeAssistantOptIn != state.preferences.homeAssistantOptIn ||
            prefs.appOfflineMode != state.preferences.appOfflineMode ||
            prefs.homeAssistantUrl != state.preferences.homeAssistantUrl
        ) {
            automaticRefreshEpochMs.remove("home_assistant")
            homeAssistantRequestRevision.incrementAndGet()
            homeAssistantConnectionJob?.cancel()
        }
        val weatherStatus = when {
            !prefs.weatherSourceEnabled -> com.example.data.integrations.WeatherIntegrationStatus(
                state = com.example.data.integrations.IntegrationState.DISABLED
            )
            prefs.appOfflineMode -> com.example.data.integrations.WeatherIntegrationStatus(
                state = com.example.data.integrations.IntegrationState.OFFLINE_BLOCKED
            )
            prefs.dataSaver -> com.example.data.integrations.WeatherIntegrationStatus(
                state = com.example.data.integrations.IntegrationState.DATA_SAVER_BLOCKED
            )
            else -> state.integrations.weather
        }
        val locationStatus = if (!prefs.locationOptIn) {
            com.example.data.integrations.LocationIntegrationStatus(
                state = com.example.data.integrations.IntegrationState.DISABLED
            )
        } else state.integrations.location
        val calendarStatus = if (!prefs.calendarOptIn) {
            com.example.data.integrations.CalendarIntegrationStatus(
                state = com.example.data.integrations.IntegrationState.DISABLED
            )
        } else state.integrations.calendar
        val homeAssistantStatus = if (
            prefs.homeAssistantOptIn != state.preferences.homeAssistantOptIn ||
            prefs.appOfflineMode != state.preferences.appOfflineMode
        ) {
            homeAssistantRepository?.currentStatus(prefs.homeAssistantOptIn, prefs.appOfflineMode)
                ?: state.integrations.homeAssistant
        } else state.integrations.homeAssistant
        val integrations = state.integrations.copy(
            weather = weatherStatus,
            location = locationStatus,
            calendar = calendarStatus,
            homeAssistant = homeAssistantStatus
        )
        return if (applyInitialRoute && !initialLaunchRouteApplied) {
            initialLaunchRouteApplied = true
            val startRoute = prefs.homeScreenTab.route
            val startWorldMode = if (prefs.homeScreenTab == PrimaryTab.WORLD) {
                prefs.worldClockDefaultMode
            } else {
                state.worldMode
            }
            state.copy(
                preferences = prefs,
                integrations = integrations,
                route = startRoute,
                previousRoute = startRoute,
                worldMode = startWorldMode
            )
        } else {
            val updatedWorldMode = if (prefs.worldClockDefaultMode != state.preferences.worldClockDefaultMode) {
                prefs.worldClockDefaultMode
            } else {
                state.worldMode
            }
            state.copy(preferences = prefs, integrations = integrations, worldMode = updatedWorldMode)
        }
    }

    fun updatePreferences(transform: (AppPreferences) -> AppPreferences) {
        initialLaunchRouteApplied = true
        var nextPrefs: AppPreferences? = null
        _uiState.update { state ->
            val updated = transform(state.preferences)
            nextPrefs = updated
            applyPreferences(state, updated, applyInitialRoute = false)
        }
        nextPrefs?.let { prefs ->
            repository?.let { repo ->
                viewModelScope.launch { repo.savePreferences(prefs) }
            }
        }
    }

    fun toggleTabVisibility(tab: PrimaryTab) {
        updatePreferences { prefs ->
            val current = prefs.visibleTabs
            val next = if (tab in current) {
                if (current.size <= 2) current else current - tab
            } else {
                current + tab
            }
            prefs.copy(visibleTabs = next)
        }
    }

    fun clearHistory() {
        _uiState.update {
            it.copy(
                notifications = emptyList(),
                timerHistory = emptyList(),
                toast = UiText.Resource(R.string.history_cleared_toast),
                toastMessage = null
            )
        }
        repository?.let { repo ->
            viewModelScope.launch {
                repo.clearNotifications()
                repo.clearTimerHistory()
            }
        }
    }

    /**
     * Builds a sanitized JSON snapshot of local user data for sharing/backup.
     * Deliberately excludes any stored credentials or Home Assistant access tokens.
     */
    fun buildExportJson(): String {
        val state = _uiState.value
        val prefs = state.preferences
        val root = org.json.JSONObject()
        root.put("app", "Daylight Clock")
        root.put("exportedAtEpochMs", System.currentTimeMillis())

        val prefsJson = org.json.JSONObject()
            .put("paletteId", prefs.paletteId.name)
            .put("themeMode", prefs.themeMode.name)
            .put("clockFormat", prefs.clockFormat.name)
            .put("globalClockStyle", prefs.globalClockStyle.name)
            .put("homeScreenTab", prefs.homeScreenTab.name)
            .put("worldClockDefaultMode", prefs.worldClockDefaultMode.name)
            .put("screenCornerRadiusDp", prefs.screenCornerRadiusDp)
            .put("offlineMode", prefs.appOfflineMode)
        root.put("preferences", prefsJson)

        root.put("homeCityId", state.homeCityId)
        root.put("savedCityIds", org.json.JSONArray(state.savedCityIds))

        val alarmsArr = org.json.JSONArray()
        state.alarms.forEach { a ->
            alarmsArr.put(
                org.json.JSONObject()
                    .put("id", a.id)
                    .put("time", a.timeText24)
                    .put("label", a.label)
                    .put("enabled", a.enabled)
                    .put("sound", a.soundName)
                    .put("dawnMode", a.dawnMode)
                    .put("repeatDays", org.json.JSONArray(a.repeatDays.toList()))
            )
        }
        root.put("alarms", alarmsArr)

        val timersArr = org.json.JSONArray()
        state.timers.forEach { t ->
            timersArr.put(
                org.json.JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("totalSeconds", t.totalSeconds)
                    .put("remainingSeconds", t.remainingSeconds)
                    .put("running", t.running)
            )
        }
        root.put("timers", timersArr)

        val sleepArr = org.json.JSONArray()
        state.wake.loggedSessions.forEach { s ->
            sleepArr.put(
                org.json.JSONObject()
                    .put("nightId", s.nightId)
                    .put("bedEntryEpochMs", s.bedEntryEpochMs)
                    .put("sleepOnsetEpochMs", s.sleepOnsetEpochMs ?: org.json.JSONObject.NULL)
                    .put("wakeEpochMs", s.wakeEpochMs ?: org.json.JSONObject.NULL)
                    .put("source", s.source)
            )
        }
        root.put("sleepSessions", sleepArr)
        return root.toString(2)
    }

    // ===== Widgets =====
    fun updateWidgetSize(widgetId: String, size: WidgetSize) {
        var updatedConfig: WidgetInstanceConfig? = null
        _uiState.update { state ->
            val updated = state.widgets.map {
                if (it.id == widgetId) it.copy(size = size).also { u -> updatedConfig = u } else it
            }
            state.copy(widgets = updated)
        }
        updatedConfig?.let { widgetStateStore?.saveFamilyConfig(it) }
        syncWidgetsSnapshot()
    }

    fun updateWidgetConfig(widgetId: String, transform: (WidgetInstanceConfig) -> WidgetInstanceConfig) {
        var updatedConfig: WidgetInstanceConfig? = null
        _uiState.update { state ->
            val updated = state.widgets.map {
                if (it.id == widgetId) transform(it).also { u -> updatedConfig = u } else it
            }
            state.copy(widgets = updated)
        }
        updatedConfig?.let { widgetStateStore?.saveFamilyConfig(it) }
        syncWidgetsSnapshot()
    }

    fun syncWidgetsSnapshot() {
        val store = widgetStateStore ?: return
        val state = _uiState.value
        val nowEpochMs = wallClockProvider()
        val configuredHome = state.cities.firstOrNull { it.id == state.homeCityId }
        val homeZoneId = configuredHome?.zoneId ?: TimeZone.getDefault().id
        val homeCityName = configuredHome?.displayName ?: homeZoneId
        val tz = TimeZone.getTimeZone(homeZoneId)
        val homeZoneValid = tz.id.equals(homeZoneId, ignoreCase = true) ||
            homeZoneId.equals("UTC", ignoreCase = true) || homeZoneId.equals("GMT", ignoreCase = true)
        val offsetHours = if (homeZoneValid) tz.getOffset(nowEpochMs) / 3_600_000.0 else null
        val offsetStr = offsetHours?.let { offset ->
            if (offset % 1.0 == 0.0) {
                val h = offset.toInt()
                if (h >= 0) "UTC+$h" else "UTC$h"
            } else {
                val sign = if (offset >= 0) "+" else ""
                String.format(Locale.ROOT, "UTC%s%.1f", sign, offset)
            }
        }.orEmpty()
        val nextAlarmSchedule = state.alarms.asSequence()
            .filter { it.enabled }
            .mapNotNull { alarm ->
                AlarmScheduleCalculator.computeNextTrigger(alarm, nowEpochMs, TimeZone.getDefault())
                    ?.let { alarm to it }
            }
            .minByOrNull { (_, schedule) -> schedule.triggerEpochMs }
        val nextAlarm = nextAlarmSchedule?.first
        val activeTimer = state.timers.firstOrNull { it.running } ?: state.timers.firstOrNull()
        val worldCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.WORLD }
        val alarmCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.ALARM }
        val timerCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.TIMER }
        val swCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.STOPWATCH }
        val wakeCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.WAKE }
        store.saveSnapshot(
            com.example.platform.widgets.WidgetSnapshot(
                homeCityName = homeCityName,
                homeZoneId = homeZoneId,
                homeZoneUsesSystemDefault = configuredHome == null,
                homeOffsetLabel = offsetStr,
                worldStyle = worldCfg?.style ?: ClockStyle.DIGITAL,
                worldShowSecondary = worldCfg?.showSecondaryField ?: true,
                nextAlarmTime = nextAlarm?.timeText24,
                nextAlarmLabel = nextAlarm?.label,
                nextAlarmEnabled = nextAlarm?.enabled ?: false,
                alarmShowSecondary = alarmCfg?.showSecondaryField ?: true,
                timerName = activeTimer?.name,
                timerRunning = activeTimer?.running ?: false,
                timerDeadlineEpochMs = activeTimer?.deadlineEpochMs,
                timerRemainingSec = activeTimer?.remainingSeconds ?: 0,
                timerShowSecondary = timerCfg?.showSecondaryField ?: true,
                stopwatchRunning = state.stopwatch.running,
                stopwatchAccumulatedMs = state.stopwatch.accumulatedMs,
                stopwatchStartElapsedMs = state.stopwatch.startElapsedMs,
                stopwatchLapCount = state.stopwatch.laps.size,
                stopwatchShowSecondary = swCfg?.showSecondaryField ?: true,
                wakeRecommendedTime = state.wake.recommendation?.let { state.wake.targetTime }.orEmpty(),
                wakeWindowLabel = state.wake.recommendation?.let {
                    "${state.wake.windowStart}–${state.wake.windowEnd}"
                }.orEmpty(),
                wakeStatusLabel = state.wake.recommendation?.meta?.recommendationStatus.orEmpty(),
                wakeShowSecondary = wakeCfg?.showSecondaryField ?: true,
                updatedAtEpochMs = nowEpochMs
            )
        )
        val defaultWidgetPalette = when (state.preferences.paletteId) {
            com.example.domain.ThemePaletteId.OCEAN -> com.example.domain.WidgetPaletteId.OCEAN
            com.example.domain.ThemePaletteId.GRAPHITE, com.example.domain.ThemePaletteId.AMOLED_BLACK -> com.example.domain.WidgetPaletteId.GRAPHITE
            com.example.domain.ThemePaletteId.SUNRISE -> com.example.domain.WidgetPaletteId.CORAL
            else -> com.example.domain.WidgetPaletteId.MIDNIGHT_PLUM
        }
        val use24Hour = state.preferences.clockFormat == com.example.domain.ClockFormat.H24
        val hasHomeCityCoords = configuredHome?.hasVerifiedCoordinates == true
        val observerConfirmed = state.wake.observerLocationConfirmed
        val resolvedLat = when {
            observerConfirmed -> state.wake.latitudeDeg
            hasHomeCityCoords -> configuredHome.lat
            else -> Double.NaN
        }
        val resolvedLon = when {
            observerConfirmed -> state.wake.longitudeDeg
            hasHomeCityCoords -> configuredHome.lon
            else -> Double.NaN
        }
        val resolvedZone = if (observerConfirmed) state.wake.timezone else homeZoneId
        // Historical sessions and wake recommendations are not confirmed plans.
        // The Timeline marker represents an actual enabled alarm's next trigger only.
        val observerTimeZone = TimeZone.getTimeZone(resolvedZone)
        val observerZoneValid = observerTimeZone.id.equals(resolvedZone, ignoreCase = true) ||
            resolvedZone.equals("UTC", ignoreCase = true) || resolvedZone.equals("GMT", ignoreCase = true)
        val scheduledWakeMin = nextAlarmSchedule?.second?.triggerEpochMs?.takeIf { observerZoneValid }?.let { triggerEpochMs ->
            val targetCalendar = Calendar.getInstance(observerTimeZone).apply { timeInMillis = triggerEpochMs }
            val nowCalendar = Calendar.getInstance(observerTimeZone).apply { timeInMillis = nowEpochMs }
            val belongsToToday = targetCalendar.get(Calendar.YEAR) == nowCalendar.get(Calendar.YEAR) &&
                targetCalendar.get(Calendar.DAY_OF_YEAR) == nowCalendar.get(Calendar.DAY_OF_YEAR)
            if (belongsToToday) {
                targetCalendar.get(Calendar.HOUR_OF_DAY) * 60 + targetCalendar.get(Calendar.MINUTE)
            } else {
                null
            }
        }
        // WakeConfig starts at 23:00. Treat only a non-default value as evidence
        // that the user explicitly configured a planned bedtime; never project the
        // untouched default as a confirmed bed-entry event.
        val scheduledBedMin = state.wake.bedMinutesOfDay
            .takeIf { it in 0..1439 && it != 23 * 60 }
        val earthCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.EARTH }
        val timelineCfg = state.widgets.firstOrNull { it.family == com.example.domain.WidgetFamily.DAY_TIMELINE }
        store.saveRichContext(
            com.example.platform.widgets.WidgetRichContext(
                observerLocationConfirmed = observerConfirmed || hasHomeCityCoords,
                observerLat = resolvedLat,
                observerLon = resolvedLon,
                observerZoneId = resolvedZone,
                locationLabel = if (observerConfirmed) state.wake.addressLabel.ifBlank { homeCityName } else homeCityName,
                scheduledBedMinutes = scheduledBedMin,
                scheduledWakeMinutes = scheduledWakeMin,
                hasConfirmedSchedule = scheduledBedMin != null || scheduledWakeMin != null,
                activeRingingAlarmLabel = state.ringingAlarm?.label,
                defaultPaletteId = defaultWidgetPalette,
                use24Hour = use24Hour,
                earthPaletteId = earthCfg?.paletteId ?: defaultWidgetPalette,
                earthShowSecondary = earthCfg?.showSecondaryField ?: true,
                timelinePaletteId = timelineCfg?.paletteId ?: defaultWidgetPalette,
                timelineShowSecondary = timelineCfg?.showSecondaryField ?: true,
                updatedAtEpochMs = nowEpochMs
            )
        )
        runCatching { onRefreshWidgets() }
    }

    // ===== Phase 04 Opt-In Integrations =====
    fun refreshIntegrationsStatus() {
        val prefs = _uiState.value.preferences
        homeAssistantRepository?.let { ha ->
            val haStatus = ha.currentStatus(prefs.homeAssistantOptIn, prefs.appOfflineMode)
            _uiState.update { it.copy(integrations = it.integrations.copy(homeAssistant = haStatus)) }
        }
        refreshAutomaticIntegrations()
    }

    /** Refreshes opted-in sources when the app enters the foreground, with bounded per-source cadence. */
    fun refreshAutomaticIntegrations() {
        val prefs = _uiState.value.preferences
        val hasLocationPermission = locationRepository?.hasLocationPermission() == true
        if (prefs.locationOptIn && (!hasLocationPermission || shouldAutomaticallyRefresh("location", 15 * 60_000L))) {
            // The repository checks runtime permission before reading any device location.
            if (!hasLocationPermission) automaticRefreshEpochMs.remove("location")
            refreshLocationIntegration()
        }
        if (prefs.weatherSourceEnabled && !prefs.appOfflineMode && !prefs.dataSaver &&
            shouldAutomaticallyRefresh("weather", 30 * 60_000L)
        ) {
            // The repository blocks offline/Data Saver and requires confirmed observer coordinates.
            refreshWeatherIntegration()
        }
        val hasCalendarPermission = calendarRepository?.hasReadCalendarPermission() == true
        if (prefs.calendarOptIn && (!hasCalendarPermission || shouldAutomaticallyRefresh("calendar", 15 * 60_000L))) {
            if (!hasCalendarPermission) automaticRefreshEpochMs.remove("calendar")
            refreshCalendarIntegration()
        }
        if (prefs.homeAssistantOptIn && !prefs.appOfflineMode &&
            homeAssistantRepository?.currentStatus(true, false)?.hasStoredToken == true &&
            shouldAutomaticallyRefresh("home_assistant", 5 * 60_000L)
        ) {
            testHomeAssistantConnection()
        }
    }

    private fun shouldAutomaticallyRefresh(source: String, minimumIntervalMs: Long): Boolean {
        val now = wallClockProvider()
        val previous = automaticRefreshEpochMs[source]
        if (previous != null && now >= previous && now - previous < minimumIntervalMs) return false
        automaticRefreshEpochMs[source] = now
        return true
    }

    fun refreshCalendarIntegration() {
        val repo = calendarRepository ?: return
        val optIn = _uiState.value.preferences.calendarOptIn
        val revision = calendarRequestRevision.incrementAndGet()
        calendarRefreshJob?.cancel()
        calendarRefreshJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(integrations = state.integrations.copy(
                    calendar = state.integrations.calendar.copy(state = com.example.data.integrations.IntegrationState.CONNECTING)
                ))
            }
            val status = repo.loadSummary(optIn = optIn, nowEpochMs = wallClockProvider())
            val stillCurrent = revision == calendarRequestRevision.get() &&
                _uiState.value.preferences.calendarOptIn == optIn
            if (stillCurrent) {
                _uiState.update { it.copy(integrations = it.integrations.copy(calendar = status)) }
            }
        }
    }

    fun onCalendarPermissionResult() {
        automaticRefreshEpochMs.remove("calendar")
        refreshCalendarIntegration()
    }

    fun onLocationPermissionResult() {
        automaticRefreshEpochMs.remove("location")
        refreshLocationIntegration()
    }

    fun refreshLocationIntegration(manualLat: Double? = null, manualLon: Double? = null) {
        val repo = locationRepository ?: return
        val optIn = _uiState.value.preferences.locationOptIn
        val revision = locationRequestRevision.incrementAndGet()
        locationRefreshJob?.cancel()
        locationRefreshJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(integrations = state.integrations.copy(
                    location = state.integrations.location.copy(state = com.example.data.integrations.IntegrationState.CONNECTING)
                ))
            }
            val status = repo.loadLocation(
                optIn = optIn,
                manualLat = manualLat,
                manualLon = manualLon,
                nowEpochMs = wallClockProvider()
            )
            val stillCurrent = revision == locationRequestRevision.get() &&
                _uiState.value.preferences.locationOptIn == optIn
            if (!stillCurrent) return@launch
            _uiState.update { it.copy(integrations = it.integrations.copy(location = status)) }
            if (status.state == com.example.data.integrations.IntegrationState.CONNECTED &&
                status.latitude != null && status.longitude != null
            ) {
                updateWakeConfigEntity { cfg ->
                    cfg.copy(
                        latitudeDeg = status.latitude,
                        longitudeDeg = status.longitude,
                        observerLocationConfirmed = true
                    )
                }
                // A pending forecast for a previous observer point must not overwrite the new one.
                weatherRequestRevision.incrementAndGet()
                if (_uiState.value.preferences.weatherSourceEnabled) {
                    automaticRefreshEpochMs.remove("weather")
                    refreshAutomaticIntegrations()
                }
            }
        }
    }

    fun confirmManualObserverLocation() {
        val wake = _uiState.value.wake
        if (!LocationIntegrationRepository.isValidCoordinates(wake.latitudeDeg, wake.longitudeDeg)) {
            _uiState.update { it.copy(toast = UiText.Resource(R.string.location_coordinates_invalid)) }
            return
        }
        updateWakeConfigEntity { it.copy(observerLocationConfirmed = true) }
        if (_uiState.value.preferences.weatherSourceEnabled) {
            automaticRefreshEpochMs.remove("weather")
            refreshAutomaticIntegrations()
        }
    }

    fun refreshWeatherIntegration() {
        val repo = weatherRepository ?: return
        val requestKey = currentWeatherRequestKey()
        val requestRevision = weatherRequestRevision.get()
        if (weatherRefreshJob?.isActive == true) {
            // Ignore duplicate taps for the same request. If the observer point or source gates
            // changed during a blocking OkHttp call, queue one fresh request after it completes.
            if (requestKey != weatherRefreshKey || requestRevision != weatherRefreshRevision) {
                weatherRefreshPending = true
            }
            return
        }

        weatherRefreshKey = requestKey
        weatherRefreshRevision = requestRevision
        val refreshJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            _uiState.update {
                it.copy(
                    integrations = it.integrations.copy(
                        weather = it.integrations.weather.copy(state = com.example.data.integrations.IntegrationState.CONNECTING)
                    )
                )
            }
            try {
                val result = repo.fetchCurrentWeather(
                    enabled = requestKey.enabled,
                    offlineMode = requestKey.offlineMode,
                    latitude = requestKey.latitude,
                    longitude = requestKey.longitude,
                    dataSaverMode = requestKey.dataSaverMode,
                    observerLocationConfirmed = requestKey.observerLocationConfirmed
                )
                val requestStillCurrent = requestRevision == weatherRequestRevision.get() &&
                    requestKey == currentWeatherRequestKey()
                if (requestStillCurrent) {
                    weatherRefreshPending = false
                    _uiState.update { it.copy(integrations = it.integrations.copy(weather = result)) }
                } else {
                    weatherRefreshPending = true
                }
            } finally {
                weatherRefreshJob = null
                weatherRefreshKey = null
                if (weatherRefreshPending) {
                    weatherRefreshPending = false
                    refreshWeatherIntegration()
                }
            }
        }
        weatherRefreshJob = refreshJob
        refreshJob.start()
    }

    private fun currentWeatherRequestKey(): WeatherRequestKey {
        val preferences = _uiState.value.preferences
        // Weather uses the explicitly confirmed observer point, never a city or guessed location.
        return WeatherRequestKey(
            enabled = preferences.weatherSourceEnabled,
            offlineMode = preferences.appOfflineMode,
            dataSaverMode = preferences.dataSaver,
            latitude = cachedWakeConfig.latitudeDeg,
            longitude = cachedWakeConfig.longitudeDeg,
            observerLocationConfirmed = cachedWakeConfig.observerLocationConfirmed
        )
    }

    fun saveHomeAssistantToken(token: String): Boolean {
        val repo = homeAssistantRepository
        val saved = repo?.saveToken(token) ?: false
        homeAssistantRequestRevision.incrementAndGet()
        homeAssistantConnectionJob?.cancel()
        if (saved) automaticRefreshEpochMs.remove("home_assistant")
        val prefs = _uiState.value.preferences
        val prev = _uiState.value.integrations.homeAssistant
        val base = repo?.currentStatus(prefs.homeAssistantOptIn, prefs.appOfflineMode) ?: prev
        _uiState.update {
            it.copy(
                integrations = it.integrations.copy(
                    homeAssistant = base.copy(
                        entities = prev.entities,
                        entityCount = prev.entityCount,
                        errorDetail = if (saved) null else "keystore_error"
                    )
                ),
                toast = UiText.Resource(
                    if (saved) R.string.ha_token_saved_toast else R.string.ha_token_error_toast
                ),
                toastMessage = null
            )
        }
        if (saved && prefs.homeAssistantOptIn && !prefs.appOfflineMode) testHomeAssistantConnection()
        return saved
    }

    fun clearHomeAssistantToken(): Boolean {
        val repo = homeAssistantRepository
        homeAssistantRequestRevision.incrementAndGet()
        homeAssistantConnectionJob?.cancel()
        val cleared = repo?.clearToken() ?: false
        if (cleared) automaticRefreshEpochMs.remove("home_assistant")
        val prefs = _uiState.value.preferences
        val base = repo?.currentStatus(prefs.homeAssistantOptIn, prefs.appOfflineMode)
            ?: _uiState.value.integrations.homeAssistant
        _uiState.update {
            it.copy(
                integrations = it.integrations.copy(homeAssistant = base),
                toast = UiText.Resource(
                    if (cleared) R.string.ha_token_cleared_toast else R.string.ha_token_clear_error_toast
                ),
                toastMessage = null
            )
        }
        return cleared
    }

    fun testHomeAssistantConnection() {
        val repo = homeAssistantRepository ?: return
        if (homeAssistantConnectionJob?.isActive == true) return
        val prefs = _uiState.value.preferences
        val revision = homeAssistantRequestRevision.incrementAndGet()
        homeAssistantConnectionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    integrations = it.integrations.copy(
                        homeAssistant = it.integrations.homeAssistant.copy(
                            state = com.example.data.integrations.IntegrationState.CONNECTING,
                            errorDetail = null
                        )
                    )
                )
            }
            val status = repo.testConnection(
                optIn = prefs.homeAssistantOptIn,
                offlineMode = prefs.appOfflineMode,
                rawUrl = prefs.homeAssistantUrl,
                nowEpochMs = wallClockProvider()
            )
            val latestPrefs = _uiState.value.preferences
            val stillCurrent = revision == homeAssistantRequestRevision.get() &&
                latestPrefs.homeAssistantOptIn == prefs.homeAssistantOptIn &&
                latestPrefs.appOfflineMode == prefs.appOfflineMode &&
                latestPrefs.homeAssistantUrl == prefs.homeAssistantUrl
            if (stillCurrent) {
                _uiState.update { it.copy(integrations = it.integrations.copy(homeAssistant = status)) }
            }
        }
    }

    fun bindHomeAssistantEntity(role: com.example.data.integrations.HaEntityRole, entityId: String?) {
        val repo = homeAssistantRepository
        _uiState.update { state ->
            val nextBindings = state.integrations.homeAssistant.bindings.withRole(role, entityId)
            repo?.saveBindings(nextBindings)
            state.copy(
                integrations = state.integrations.copy(
                    homeAssistant = state.integrations.homeAssistant.copy(bindings = nextBindings)
                )
            )
        }
        popDownMenu()
    }

    fun toggleHomeAssistantSleepSignal(
        kind: com.example.data.integrations.HaSleepSignalKind,
        entityId: String
    ) {
        val repo = homeAssistantRepository
        _uiState.update { state ->
            val current = state.integrations.homeAssistant.bindings.getAll(kind)
            val updated = if (entityId in current) current - entityId else current + entityId
            val nextBindings = state.integrations.homeAssistant.bindings.withSleepSignals(kind, updated)
            repo?.saveBindings(nextBindings)
            state.copy(
                integrations = state.integrations.copy(
                    homeAssistant = state.integrations.homeAssistant.copy(bindings = nextBindings)
                )
            )
        }
    }

    fun clearHomeAssistantSleepSignal(kind: com.example.data.integrations.HaSleepSignalKind) {
        val repo = homeAssistantRepository
        _uiState.update { state ->
            val nextBindings = state.integrations.homeAssistant.bindings.withSleepSignals(kind, emptySet())
            repo?.saveBindings(nextBindings)
            state.copy(
                integrations = state.integrations.copy(
                    homeAssistant = state.integrations.homeAssistant.copy(bindings = nextBindings)
                )
            )
        }
    }

    fun triggerHomeAssistantEntity(role: com.example.data.integrations.HaEntityRole) {
        val repo = homeAssistantRepository ?: return
        val state = _uiState.value
        val prefs = state.preferences
        val entityId = state.integrations.homeAssistant.bindings.get(role) ?: return
        val service = when (entityId.substringBefore('.')) {
            "automation" -> "trigger"
            "scene", "script" -> "turn_on"
            else -> "toggle"
        }
        viewModelScope.launch {
            val result = repo.callEntityService(
                optIn = prefs.homeAssistantOptIn,
                offlineMode = prefs.appOfflineMode,
                rawUrl = prefs.homeAssistantUrl,
                entityId = entityId,
                service = service
            )
            _uiState.update { cur ->
                val msg = if (result.isSuccess) {
                    UiText.Resource(R.string.ha_service_sent_toast)
                } else {
                    UiText.Resource(R.string.ha_service_error_toast)
                }
                cur.copy(toast = msg, toastMessage = null)
            }
        }
    }

    // ===== Notifications =====
    fun setNotificationFilter(filter: NotificationFilter) {
        _uiState.update { it.copy(notificationFilter = filter) }
    }

    fun markAllNotificationsRead() {
        _uiState.update { state ->
            state.copy(notifications = state.notifications.map { it.copy(unread = false) })
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.markAllNotificationsRead() }
        }
    }

    fun clearNotifications() {
        _uiState.update { it.copy(notifications = emptyList()) }
        repository?.let { repo ->
            viewModelScope.launch { repo.clearNotifications() }
        }
    }

    fun openNotification(id: Long) {
        navigationRevision.incrementAndGet()
        _uiState.update { state ->
            val target = state.notifications.firstOrNull { it.id == id } ?: return@update state
            state.copy(
                notifications = state.notifications.map { if (it.id == id) it.copy(unread = false) else it },
                previousRoute = state.route,
                route = target.targetRoute,
                downMenuStack = emptyList(),
                alarmDraft = null
            )
        }
        repository?.let { repo ->
            viewModelScope.launch { repo.markNotificationRead(id) }
        }
    }

    fun filteredNotifications(state: DaylightClockUiState): List<NotificationItem> {
        return when (state.notificationFilter) {
            NotificationFilter.ALL -> state.notifications
            NotificationFilter.UNREAD -> state.notifications.filter { it.unread }
            NotificationFilter.ALARMS -> state.notifications.filter { it.category == NotificationCategory.ALARM }
            NotificationFilter.WAKE -> state.notifications.filter { it.category == NotificationCategory.WAKE }
            NotificationFilter.SYSTEM -> state.notifications.filter {
                it.category in setOf(
                    NotificationCategory.WEATHER,
                    NotificationCategory.CALENDAR,
                    NotificationCategory.HOME_ASSISTANT,
                    NotificationCategory.SYNC,
                    NotificationCategory.PERMISSION,
                    NotificationCategory.SYSTEM
                )
            }
        }
    }

    class Factory(
        private val repository: DaylightLocalRepository,
        private val scheduler: AlarmTimerScheduler,
        private val onStopRingAudio: (Long?, Long?) -> Unit,
        private val onClearActiveAlarm: (Long, Long, com.example.platform.ActiveAlarmPhase, Long?) -> Boolean = { _, _, _, _ -> true },
        private val onSnoozeActiveAlarm: (AlarmItem, Long, Long) -> Boolean = { alarm, token, trigger ->
            val scheduled = scheduler.scheduleSnooze(alarm, trigger)
            if (!scheduled) false else {
                onClearActiveAlarm(alarm.id, token, com.example.platform.ActiveAlarmPhase.SNOOZED, trigger)
                    .also { cleared -> if (!cleared) scheduler.cancelSnooze(alarm.id) }
            }
        },
        private val onCancelAlarmOwner: (Long) -> Boolean = { true },
        private val onReadQuestState: (Long, Long) -> AlarmQuestStoreResult = { _, _ ->
            AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        },
        private val onSubmitQuestAnswer: (Long, Long, String) -> AlarmQuestStoreResult = { _, _, _ ->
            AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        },
        private val onArmQuestRecovery: (Long, Long) -> AlarmQuestStoreResult = { _, _ ->
            AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        },
        private val onConfirmQuestRecovery: (Long, Long) -> AlarmQuestStoreResult = { _, _ ->
            AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        },
        private val onCanDismissQuest: (Long, Long, Boolean) -> Boolean = { _, _, questEnabled -> !questEnabled },
        private val onCanCancelAlarmOwner: (Long) -> Boolean = { true },
        private val onClearQuestState: (Long, Long) -> Unit = { _, _ -> },
        private val defaultAlarmLabel: String = "Alarm",
        private val defaultTimerLabel: String = "Timer",
        private val timerCompletedFormat: (String) -> String = { "Completed at $it" },
        private val calendarRepository: com.example.data.integrations.CalendarIntegrationRepository? = null,
        private val locationRepository: com.example.data.integrations.LocationIntegrationRepository? = null,
        private val weatherRepository: com.example.data.integrations.WeatherIntegrationRepository? = null,
        private val homeAssistantRepository: com.example.data.integrations.HomeAssistantIntegrationRepository? = null,
        private val widgetStateStore: com.example.platform.widgets.WidgetStateStore? = null,
        private val onRefreshWidgets: () -> Unit = {}
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DaylightClockViewModel(
                repository = repository,
                scheduler = scheduler,
                onStopRingAudio = onStopRingAudio,
                onClearActiveAlarm = onClearActiveAlarm,
                onSnoozeActiveAlarm = onSnoozeActiveAlarm,
                onCancelAlarmOwner = onCancelAlarmOwner,
                onReadQuestState = onReadQuestState,
                onSubmitQuestAnswer = onSubmitQuestAnswer,
                onArmQuestRecovery = onArmQuestRecovery,
                onConfirmQuestRecovery = onConfirmQuestRecovery,
                onCanDismissQuest = onCanDismissQuest,
                onCanCancelAlarmOwner = onCanCancelAlarmOwner,
                onClearQuestState = onClearQuestState,
                defaultAlarmLabel = defaultAlarmLabel,
                defaultTimerLabel = defaultTimerLabel,
                timerCompletedFormat = timerCompletedFormat,
                calendarRepository = calendarRepository,
                locationRepository = locationRepository,
                weatherRepository = weatherRepository,
                homeAssistantRepository = homeAssistantRepository,
                widgetStateStore = widgetStateStore,
                onRefreshWidgets = onRefreshWidgets
            ) as T
        }
    }
}
