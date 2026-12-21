package com.example.platform

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ActiveAlarmPhase {
    IDLE,
    RINGING,
    SNOOZED,
    DISMISSED,
    AUTO_STOPPED
}

enum class ActiveAlarmAudioStatus {
    IDLE,
    STARTING,
    PLAYING,
    VIBRATING_ONLY,
    ERROR
}

data class ActiveAlarmRecord(
    val alarmId: Long = -1L,
    val label: String = "",
    val startedAtEpochMs: Long = 0L,
    val startedAtElapsedMs: Long = 0L,
    val isSnooze: Boolean = false,
    val dawnMode: Boolean = false,
    val snoozeMinutes: Int = 10,
    val autoStopMinutes: Int = 15,
    val volume: Int = 72,
    val vibration: Boolean = true,
    val fadeIn: Boolean = true,
    val generationToken: Long = 0L,
    val phase: ActiveAlarmPhase = ActiveAlarmPhase.IDLE,
    val audioStatus: ActiveAlarmAudioStatus = ActiveAlarmAudioStatus.IDLE,
    val notificationPosted: Boolean = false,
    val lastError: String? = null
) {
    val isRinging: Boolean
        get() = phase == ActiveAlarmPhase.RINGING && alarmId > 0L
}

/**
 * Persisted single source of truth for the currently active ringing alarm across
 * BroadcastReceiver, MainActivity, and ViewModel. Uses synchronous commit() writes
 * so concurrent receiver/UI transitions never observe stale state or race Room locks.
 */
object ActiveAlarmStateStore {
    private const val PREFS_NAME = "daylight_active_alarm_state"

    private const val KEY_ALARM_ID = "alarm_id"
    private const val KEY_LABEL = "label"
    private const val KEY_STARTED_EPOCH = "started_epoch_ms"
    private const val KEY_STARTED_ELAPSED = "started_elapsed_ms"
    private const val KEY_IS_SNOOZE = "is_snooze"
    private const val KEY_DAWN_MODE = "dawn_mode"
    private const val KEY_SNOOZE_MINUTES = "snooze_minutes"
    private const val KEY_AUTO_STOP_MINUTES = "auto_stop_minutes"
    private const val KEY_VOLUME = "volume"
    private const val KEY_VIBRATION = "vibration"
    private const val KEY_FADE_IN = "fade_in"
    private const val KEY_GENERATION_TOKEN = "generation_token"
    private const val KEY_PHASE = "phase"
    private const val KEY_AUDIO_STATUS = "audio_status"
    private const val KEY_NOTIFICATION_POSTED = "notification_posted"
    private const val KEY_LAST_ERROR = "last_error"

    private val lock = Any()
    private val mutableState = MutableStateFlow(ActiveAlarmRecord())
    val state: StateFlow<ActiveAlarmRecord> = mutableState.asStateFlow()

    @Volatile
    private var lastToken = 0L

    fun nextToken(nowEpochMs: Long = System.currentTimeMillis()): Long {
        synchronized(lock) {
            val candidate = maxOf(nowEpochMs, SystemClock.elapsedRealtime())
            lastToken = if (candidate > lastToken) candidate else lastToken + 1L
            return lastToken
        }
    }

    fun markRinging(context: Context, record: ActiveAlarmRecord): ActiveAlarmRecord {
        synchronized(lock) {
            val normalized = record.copy(
                phase = ActiveAlarmPhase.RINGING,
                generationToken = if (record.generationToken > 0L) record.generationToken else nextToken(record.startedAtEpochMs)
            )
            persistLocked(context, normalized)
            mutableState.value = normalized
            return normalized
        }
    }

    fun updateAudioStatus(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        status: ActiveAlarmAudioStatus,
        error: String? = null
    ) {
        synchronized(lock) {
            val current = readLocked(context)
            if (!matchesOwner(current, alarmId, generationToken)) return
            val updated = current.copy(audioStatus = status, lastError = error)
            persistLocked(context, updated)
            mutableState.value = updated
        }
    }

    fun updateNotificationPosted(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        posted: Boolean
    ) {
        synchronized(lock) {
            val current = readLocked(context)
            if (!matchesOwner(current, alarmId, generationToken)) return
            val updated = current.copy(notificationPosted = posted)
            persistLocked(context, updated)
            mutableState.value = updated
        }
    }

    /**
     * Transitions the active ringing record to [terminalPhase] only if it matches the given
     * [alarmId] and [generationToken] (when provided > 0). Returns true if cleared.
     */
    fun clearIfMatches(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        terminalPhase: ActiveAlarmPhase
    ): Boolean {
        synchronized(lock) {
            val current = readLocked(context)
            if (!current.isRinging) return false
            if (!matchesOwner(current, alarmId, generationToken)) return false
            val updated = current.copy(
                phase = terminalPhase,
                audioStatus = ActiveAlarmAudioStatus.IDLE,
                notificationPosted = false
            )
            persistLocked(context, updated)
            mutableState.value = updated
            return true
        }
    }

    fun clearAll(context: Context, terminalPhase: ActiveAlarmPhase = ActiveAlarmPhase.DISMISSED) {
        synchronized(lock) {
            val updated = ActiveAlarmRecord(phase = terminalPhase)
            persistLocked(context, updated)
            mutableState.value = updated
        }
    }

    fun read(context: Context): ActiveAlarmRecord {
        synchronized(lock) {
            val record = readLocked(context)
            mutableState.value = record
            return record
        }
    }

    fun readActive(context: Context): ActiveAlarmRecord? {
        val record = read(context)
        return record.takeIf { it.isRinging }
    }

    fun matchesOwner(record: ActiveAlarmRecord, alarmId: Long, generationToken: Long): Boolean {
        if (record.alarmId != alarmId) return false
        if (generationToken > 0L && record.generationToken > 0L) {
            return record.generationToken == generationToken
        }
        return true
    }

    private fun readLocked(context: Context): ActiveAlarmRecord {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val alarmId = prefs.getLong(KEY_ALARM_ID, -1L)
        val phaseName = prefs.getString(KEY_PHASE, ActiveAlarmPhase.IDLE.name)
        val phase = ActiveAlarmPhase.entries.firstOrNull { it.name == phaseName } ?: ActiveAlarmPhase.IDLE
        val audioName = prefs.getString(KEY_AUDIO_STATUS, ActiveAlarmAudioStatus.IDLE.name)
        val audioStatus = ActiveAlarmAudioStatus.entries.firstOrNull { it.name == audioName } ?: ActiveAlarmAudioStatus.IDLE
        val token = prefs.getLong(KEY_GENERATION_TOKEN, 0L)
        if (token > lastToken) lastToken = token
        return ActiveAlarmRecord(
            alarmId = alarmId,
            label = prefs.getString(KEY_LABEL, "").orEmpty(),
            startedAtEpochMs = prefs.getLong(KEY_STARTED_EPOCH, 0L),
            startedAtElapsedMs = prefs.getLong(KEY_STARTED_ELAPSED, 0L),
            isSnooze = prefs.getBoolean(KEY_IS_SNOOZE, false),
            dawnMode = prefs.getBoolean(KEY_DAWN_MODE, false),
            snoozeMinutes = prefs.getInt(KEY_SNOOZE_MINUTES, 10),
            autoStopMinutes = prefs.getInt(KEY_AUTO_STOP_MINUTES, 15),
            volume = prefs.getInt(KEY_VOLUME, 72),
            vibration = prefs.getBoolean(KEY_VIBRATION, true),
            fadeIn = prefs.getBoolean(KEY_FADE_IN, true),
            generationToken = token,
            phase = phase,
            audioStatus = audioStatus,
            notificationPosted = prefs.getBoolean(KEY_NOTIFICATION_POSTED, false),
            lastError = prefs.getString(KEY_LAST_ERROR, null)
        )
    }

    private fun persistLocked(context: Context, record: ActiveAlarmRecord) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_ALARM_ID, record.alarmId)
            .putString(KEY_LABEL, record.label)
            .putLong(KEY_STARTED_EPOCH, record.startedAtEpochMs)
            .putLong(KEY_STARTED_ELAPSED, record.startedAtElapsedMs)
            .putBoolean(KEY_IS_SNOOZE, record.isSnooze)
            .putBoolean(KEY_DAWN_MODE, record.dawnMode)
            .putInt(KEY_SNOOZE_MINUTES, record.snoozeMinutes)
            .putInt(KEY_AUTO_STOP_MINUTES, record.autoStopMinutes)
            .putInt(KEY_VOLUME, record.volume)
            .putBoolean(KEY_VIBRATION, record.vibration)
            .putBoolean(KEY_FADE_IN, record.fadeIn)
            .putLong(KEY_GENERATION_TOKEN, record.generationToken)
            .putString(KEY_PHASE, record.phase.name)
            .putString(KEY_AUDIO_STATUS, record.audioStatus.name)
            .putBoolean(KEY_NOTIFICATION_POSTED, record.notificationPosted)
            .putString(KEY_LAST_ERROR, record.lastError)
            .commit()
    }
}
