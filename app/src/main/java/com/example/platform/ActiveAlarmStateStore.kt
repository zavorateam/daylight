package com.example.platform

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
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

enum class ActiveAlarmClearResult {
    PERSISTED,
    TRANSIENT_TERMINAL,
    PERSISTENCE_FAILED_ACTIVE,
    SCHEDULE_FAILED,
    NOT_MATCHED
}

enum class ActiveAlarmClaimStatus {
    CLAIMED,
    DUPLICATE,
    ACTIVE_OWNER,
    STALE_SNOOZE,
    PERSISTENCE_FAILED
}

data class ActiveAlarmClaimResult(
    val status: ActiveAlarmClaimStatus,
    val record: ActiveAlarmRecord? = null
)

data class ActiveAlarmRecord(
    val alarmId: Long = -1L,
    val label: String = "",
    val startedAtEpochMs: Long = 0L,
    val startedAtElapsedMs: Long = 0L,
    val triggerEpochMs: Long = 0L,
    val snoozeTriggerEpochMs: Long = 0L,
    val bootCount: Int = -1,
    val isSnooze: Boolean = false,
    val dawnMode: Boolean = false,
    val snoozeMinutes: Int = 10,
    val autoStopMinutes: Int = 15,
    val volume: Int = 72,
    val vibration: Boolean = true,
    val fadeIn: Boolean = true,
    val generationToken: Long = 0L,
    val questEnabled: Boolean = false,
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
    // Long.MAX_VALUE is reserved as an invalid/corrupt sentinel so incrementing a
    // persisted generation can never wrap into a negative token.
    private const val MAX_GENERATION_TOKEN = Long.MAX_VALUE - 1L
    private const val MAX_AUTO_STOP_DURATION_MS = 120L * 60_000L
    private const val MAX_SAFE_ALARM_TIMESTAMP_MS = Long.MAX_VALUE - MAX_AUTO_STOP_DURATION_MS

    private const val KEY_ALARM_ID = "alarm_id"
    private const val KEY_LABEL = "label"
    private const val KEY_STARTED_EPOCH = "started_epoch_ms"
    private const val KEY_STARTED_ELAPSED = "started_elapsed_ms"
    private const val KEY_TRIGGER_EPOCH = "trigger_epoch_ms"
    private const val KEY_SNOOZE_TRIGGER_EPOCH = "snooze_trigger_epoch_ms"
    private const val KEY_BOOT_COUNT = "boot_count"
    private const val KEY_IS_SNOOZE = "is_snooze"
    private const val KEY_DAWN_MODE = "dawn_mode"
    private const val KEY_SNOOZE_MINUTES = "snooze_minutes"
    private const val KEY_AUTO_STOP_MINUTES = "auto_stop_minutes"
    private const val KEY_VOLUME = "volume"
    private const val KEY_VIBRATION = "vibration"
    private const val KEY_FADE_IN = "fade_in"
    private const val KEY_GENERATION_TOKEN = "generation_token"
    private const val KEY_QUEST_ENABLED = "quest_enabled"
    private const val KEY_PHASE = "phase"
    private const val KEY_AUDIO_STATUS = "audio_status"
    private const val KEY_NOTIFICATION_POSTED = "notification_posted"
    private const val KEY_LAST_ERROR = "last_error"

    private val lock = Any()
    private val mutableState = MutableStateFlow(ActiveAlarmRecord())
    val state: StateFlow<ActiveAlarmRecord> = mutableState.asStateFlow()

    // A failed synchronous write is kept visible in this process and marked as ERROR.
    // It is deliberately transient: after process death only the durable value remains.
    private var transientRecord: ActiveAlarmRecord? = null

    internal var forceCommitFailureForTest: Boolean = false
    internal var sharedPreferencesForTest: SharedPreferences? = null

    @Volatile
    private var lastToken = 0L

    fun nextToken(nowEpochMs: Long = System.currentTimeMillis()): Long {
        synchronized(lock) {
            val candidate = maxOf(nowEpochMs, SystemClock.elapsedRealtime())
            check(lastToken < MAX_GENERATION_TOKEN) { "Active alarm generation token space exhausted" }
            lastToken = if (candidate in 1L..MAX_GENERATION_TOKEN && candidate > lastToken) {
                candidate
            } else {
                lastToken + 1L
            }
            return lastToken
        }
    }

    /** Simulates process death for persistence/recovery tests; never used by app flows. */
    internal fun resetProcessStateForTest() {
        synchronized(lock) {
            transientRecord = null
            lastToken = 0L
            mutableState.value = ActiveAlarmRecord()
        }
    }

    internal fun markRinging(context: Context, record: ActiveAlarmRecord): ActiveAlarmRecord {
        val result = claimRinging(context, record)
        return result.record ?: error("Alarm slot claim rejected: ${result.status}")
    }

    /**
     * Atomically claims the single active slot. The current RINGING/SNOOZED owner
     * cannot be displaced. The sole in-place transition is that owner's exact,
     * persisted snooze deadline returning from SNOOZED to RINGING.
     */
    fun claimRinging(context: Context, record: ActiveAlarmRecord): ActiveAlarmClaimResult {
        synchronized(lock) {
            val current = expireRingingIfNeeded(context, readLocked(context))
            if (current.alarmId == record.alarmId && record.triggerEpochMs > 0L &&
                current.triggerEpochMs == record.triggerEpochMs
            ) {
                return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.DUPLICATE)
            }
            val isExactSnoozeResume = current.phase == ActiveAlarmPhase.SNOOZED &&
                record.alarmId == current.alarmId && record.isSnooze &&
                record.triggerEpochMs > 0L && record.triggerEpochMs == current.snoozeTriggerEpochMs
            when (current.phase) {
                ActiveAlarmPhase.RINGING ->
                    return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.ACTIVE_OWNER)
                ActiveAlarmPhase.SNOOZED -> {
                    if (!isExactSnoozeResume) {
                        return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.ACTIVE_OWNER)
                    }
                }
                else -> if (record.isSnooze) {
                    return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.STALE_SNOOZE)
                }
            }
            // A Quest snooze resumes the same challenge generation. Preserve its token
            // and opt-in even if the alarm's editable settings changed while snoozed.
            val claimRecord = if (isExactSnoozeResume && current.questEnabled) {
                record.copy(
                    generationToken = current.generationToken,
                    questEnabled = current.questEnabled
                )
            } else record
            val normalized = runCatching { normalizeRingingRecord(context, claimRecord) }.getOrElse {
                return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.PERSISTENCE_FAILED)
            }
            // A receiver must not start audio or publish a ringing UI unless the
            // generation claim is durable. SharedPreferences may expose a failed
            // commit's in-memory editor values, so pin the previous record in the
            // process-local overlay until a later successful transition.
            if (!persistLocked(context, normalized)) {
                transientRecord = current
                mutableState.value = current
                return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.PERSISTENCE_FAILED)
            }
            transientRecord = null
            mutableState.value = normalized
            return ActiveAlarmClaimResult(ActiveAlarmClaimStatus.CLAIMED, normalized)
        }
    }

    /** Compatibility helper for callers/tests that only need the claimed record. */
    fun markRingingUnlessDuplicate(context: Context, record: ActiveAlarmRecord): ActiveAlarmRecord? =
        claimRinging(context, record).record

    fun updateAudioStatus(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        status: ActiveAlarmAudioStatus,
        error: String? = null
    ) {
        synchronized(lock) {
            val current = readLocked(context)
            if (!current.isRinging || !matchesOwner(current, alarmId, generationToken)) return
            val updated = current.copy(audioStatus = status, lastError = error)
            persistAndPublishLocked(context, updated)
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
            if (!current.isRinging || !matchesOwner(current, alarmId, generationToken)) return
            val updated = current.copy(notificationPosted = posted)
            persistAndPublishLocked(context, updated)
        }
    }

    /**
     * Transitions the active ringing record to [terminalPhase] only if it matches the given
     * [alarmId] and the exact positive generation token for tokened records.
     * Returns true if the in-process record was transitioned to the terminal phase.
     */
    fun clearIfMatches(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        terminalPhase: ActiveAlarmPhase,
        snoozeTriggerEpochMs: Long? = null,
        forceTransientTerminalOnFailure: Boolean = false
    ): Boolean = clearIfMatchesResult(
        context,
        alarmId,
        generationToken,
        terminalPhase,
        snoozeTriggerEpochMs,
        forceTransientTerminalOnFailure
    ) == ActiveAlarmClearResult.PERSISTED

    fun clearIfMatchesResult(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        terminalPhase: ActiveAlarmPhase,
        snoozeTriggerEpochMs: Long? = null,
        forceTransientTerminalOnFailure: Boolean = false
    ): ActiveAlarmClearResult {
        synchronized(lock) {
            val current = readLocked(context)
            if (!current.isRinging) return ActiveAlarmClearResult.NOT_MATCHED
            if (!matchesOwner(current, alarmId, generationToken)) return ActiveAlarmClearResult.NOT_MATCHED
            val updated = current.copy(
                phase = terminalPhase,
                snoozeTriggerEpochMs = if (terminalPhase == ActiveAlarmPhase.SNOOZED) {
                    snoozeTriggerEpochMs?.takeIf { it > 0L } ?: current.snoozeTriggerEpochMs
                } else 0L,
                audioStatus = ActiveAlarmAudioStatus.IDLE,
                notificationPosted = false
            )
            if (persistLocked(context, updated)) {
                transientRecord = null
                mutableState.value = updated
                return ActiveAlarmClearResult.PERSISTED
            }
            // User Stop/Snooze must fail closed: retain the active ring so the UI
            // can retry, instead of pretending a non-durable dismissal succeeded.
            // Expiry/reboot may force a terminal in-process tombstone because their
            // time/boot predicates independently prevent replay in this process.
            val failed = if (forceTransientTerminalOnFailure) {
                updated.copy(audioStatus = ActiveAlarmAudioStatus.ERROR, lastError = "Unable to persist active alarm state")
            } else {
                current.copy(audioStatus = ActiveAlarmAudioStatus.ERROR, lastError = "Unable to persist active alarm state")
            }
            transientRecord = failed
            mutableState.value = failed
            return if (forceTransientTerminalOnFailure) {
                ActiveAlarmClearResult.TRANSIENT_TERMINAL
            } else {
                ActiveAlarmClearResult.PERSISTENCE_FAILED_ACTIVE
            }
        }
    }

    /**
     * Schedules the durable snooze occurrence and changes RINGING -> SNOOZED
     * under the same process lock. A failed schedule or failed persistence leaves
     * the current ring as owner; a failed persistence also cancels the speculative PI.
     */
    fun snoozeIfMatches(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        snoozeTriggerEpochMs: Long,
        scheduleSnooze: () -> Boolean,
        cancelSnooze: () -> Unit
    ): ActiveAlarmClearResult {
        synchronized(lock) {
            val current = readLocked(context)
            if (!current.isRinging || !matchesOwner(current, alarmId, generationToken) ||
                snoozeTriggerEpochMs <= 0L
            ) return ActiveAlarmClearResult.NOT_MATCHED

            val scheduled = runCatching(scheduleSnooze).getOrDefault(false)
            if (!scheduled) {
                runCatching(cancelSnooze)
                return ActiveAlarmClearResult.SCHEDULE_FAILED
            }

            val updated = current.copy(
                phase = ActiveAlarmPhase.SNOOZED,
                snoozeTriggerEpochMs = snoozeTriggerEpochMs,
                audioStatus = ActiveAlarmAudioStatus.IDLE,
                notificationPosted = false
            )
            if (persistLocked(context, updated)) {
                transientRecord = null
                mutableState.value = updated
                return ActiveAlarmClearResult.PERSISTED
            }

            runCatching(cancelSnooze)
            transientRecord = current
            mutableState.value = current
            return ActiveAlarmClearResult.PERSISTENCE_FAILED_ACTIVE
        }
    }

    /** Re-arms a persisted snooze only while the exact same generation/deadline still owns it. */
    fun ensureSnoozeScheduled(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        snoozeTriggerEpochMs: Long,
        scheduleSnooze: () -> Boolean,
        cancelSnooze: () -> Unit
    ): Boolean {
        synchronized(lock) {
            val current = readLocked(context)
            if (current.phase != ActiveAlarmPhase.SNOOZED || current.alarmId != alarmId ||
                current.generationToken != generationToken ||
                current.snoozeTriggerEpochMs != snoozeTriggerEpochMs || snoozeTriggerEpochMs <= 0L
            ) return false
            val scheduled = runCatching(scheduleSnooze).getOrDefault(false)
            if (!scheduled) runCatching(cancelSnooze)
            return scheduled
        }
    }

    /** Clears a matching persisted snooze owner before its alarm row is disabled/deleted. */
    fun clearSnoozedIfMatches(context: Context, alarmId: Long, generationToken: Long): Boolean {
        synchronized(lock) {
            val current = readLocked(context)
            if (current.phase != ActiveAlarmPhase.SNOOZED || current.alarmId != alarmId ||
                !matchesOwner(current, alarmId, generationToken)
            ) return true
            val dismissed = current.copy(
                phase = ActiveAlarmPhase.DISMISSED,
                snoozeTriggerEpochMs = 0L,
                audioStatus = ActiveAlarmAudioStatus.IDLE,
                notificationPosted = false
            )
            if (persistLocked(context, dismissed)) {
                transientRecord = null
                mutableState.value = dismissed
                return true
            }
            transientRecord = current
            mutableState.value = current
            return false
        }
    }

    /**
     * Runs a short external side effect only while the exact generation still owns
     * the RINGING slot. The store lock prevents a terminal transition/new claim from
     * interleaving between validation and the side effect.
     */
    fun runIfCurrentRingingOwner(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        action: () -> Unit
    ): Boolean = synchronized(lock) {
        val current = readLocked(context)
        if (!current.isRinging || !matchesOwner(current, alarmId, generationToken)) {
            return@synchronized false
        }
        action()
        true
    }

    /**
     * Runs terminal cleanup only while no RINGING generation exists. This prevents
     * an older generation from canceling the shared foreground notification posted
     * by a newer owner after the old generation's durable terminal transition.
     */
    fun runIfNoRingingOwner(context: Context, action: () -> Unit): Boolean = synchronized(lock) {
        if (readLocked(context).isRinging) return@synchronized false
        action()
        true
    }

    /**
     * Runs a generation-scoped service side effect when there is no different
     * RINGING owner. The target may still be the current owner (for an explicit
     * stop), but an intervening claim by another generation blocks the effect.
     */
    fun runIfNoDifferentRingingOwner(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        action: () -> Unit
    ): Boolean = synchronized(lock) {
        val current = readLocked(context)
        if (current.isRinging && !matchesOwner(current, alarmId, generationToken)) {
            return@synchronized false
        }
        action()
        true
    }

    fun clearAll(context: Context, terminalPhase: ActiveAlarmPhase = ActiveAlarmPhase.DISMISSED) {
        synchronized(lock) {
            val updated = ActiveAlarmRecord(phase = terminalPhase)
            persistAndPublishLocked(context, updated)
        }
    }

    fun read(context: Context): ActiveAlarmRecord {
        synchronized(lock) {
            val record = readLocked(context)
            mutableState.value = record
            return record
        }
    }

    /** Expires a ringing generation using elapsed realtime when boot identity is known. */
    fun expireIfNeeded(context: Context): ActiveAlarmRecord = synchronized(lock) {
        val record = expireRingingIfNeeded(context, readLocked(context))
        mutableState.value = record
        record
    }

    /** Remaining duration for the persisted auto-stop deadline, independent of wall-clock edits on the same boot. */
    fun remainingAutoStopMs(
        context: Context,
        record: ActiveAlarmRecord,
        nowEpochMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Long {
        if (!record.isRinging) return 0L
        val nowBoot = currentBootCount(context)
        val sameKnownBoot = nowBoot >= 0 && record.bootCount >= 0 && nowBoot == record.bootCount
        val bootChanged = nowBoot >= 0 && record.bootCount >= 0 && nowBoot != record.bootCount
        if (bootChanged) return 0L
        val durationMs = record.autoStopMinutes.coerceIn(1, 120) * 60_000L
        return if (sameKnownBoot && record.startedAtElapsedMs > 0L) {
            (record.startedAtElapsedMs + durationMs - nowElapsedMs).coerceAtLeast(0L)
        } else {
            (record.startedAtEpochMs + durationMs - nowEpochMs).coerceAtLeast(0L)
        }
    }

    fun readActive(context: Context): ActiveAlarmRecord? {
        val record = read(context)
        return record.takeIf { it.isRinging }
    }

    fun matchesOwner(record: ActiveAlarmRecord, alarmId: Long, generationToken: Long): Boolean {
        if (record.alarmId != alarmId) return false
        // A tokenless legacy action must not be a wildcard for a newer generation.
        if (record.generationToken > 0L) {
            return generationToken > 0L && record.generationToken == generationToken
        }
        return generationToken <= 0L
    }

    fun currentBootCount(context: Context): Int = runCatching {
        Settings.Global.getInt(context.applicationContext.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }.getOrDefault(-1)

    private fun normalizeRingingRecord(context: Context, record: ActiveAlarmRecord): ActiveAlarmRecord {
        // Trusted in-process claims from older callers/tests may omit the newer
        // timing fields. Complete them at claim time; persisted snapshots are never
        // repaired this way and must pass the strict read validation below.
        val nowEpochMs = System.currentTimeMillis().coerceIn(1L..MAX_SAFE_ALARM_TIMESTAMP_MS)
        val startedAtEpochMs = record.startedAtEpochMs.takeIf {
            it in 1L..MAX_SAFE_ALARM_TIMESTAMP_MS
        } ?: nowEpochMs
        val startedAtElapsedMs = record.startedAtElapsedMs.takeIf {
            it in 1L..MAX_SAFE_ALARM_TIMESTAMP_MS
        } ?: SystemClock.elapsedRealtime().coerceIn(1L..MAX_SAFE_ALARM_TIMESTAMP_MS)
        val triggerEpochMs = record.triggerEpochMs.takeIf {
            it in 1L..MAX_SAFE_ALARM_TIMESTAMP_MS
        } ?: startedAtEpochMs
        return record.copy(
            phase = ActiveAlarmPhase.RINGING,
            startedAtEpochMs = startedAtEpochMs,
            startedAtElapsedMs = startedAtElapsedMs,
            triggerEpochMs = triggerEpochMs,
            bootCount = record.bootCount.takeIf { it >= 0 } ?: currentBootCount(context),
            snoozeTriggerEpochMs = record.snoozeTriggerEpochMs.coerceIn(0L..MAX_SAFE_ALARM_TIMESTAMP_MS),
            snoozeMinutes = record.snoozeMinutes.coerceIn(1..120),
            autoStopMinutes = record.autoStopMinutes.coerceIn(1..120),
            volume = record.volume.coerceIn(0..100),
            generationToken = record.generationToken.takeIf {
                it in 1L..MAX_GENERATION_TOKEN
            } ?: nextToken()
        )
    }

    /**
     * A lost Handler fallback or missed AlarmManager delivery must not let an
     * already-expired RINGING generation block every later alarm indefinitely.
     * Same-boot expiry uses elapsed realtime so wall-clock edits cannot extend it.
     */
    private fun expireRingingIfNeeded(context: Context, record: ActiveAlarmRecord): ActiveAlarmRecord {
        if (!record.isRinging) return record
        if (remainingAutoStopMs(context, record) > 0L) return record

        val terminal = record.copy(
            phase = ActiveAlarmPhase.AUTO_STOPPED,
            snoozeTriggerEpochMs = 0L,
            audioStatus = ActiveAlarmAudioStatus.IDLE,
            notificationPosted = false
        )
        if (!persistLocked(context, terminal)) {
            // A transient tombstone is safe here: the old generation has already
            // exceeded its bounded delivery window. After process death, the
            // durable RINGING record is checked and expired again on the next fire.
            transientRecord = terminal
        } else {
            transientRecord = null
        }
        mutableState.value = terminal
        return terminal
    }

    private fun readLocked(context: Context): ActiveAlarmRecord {
        transientRecord?.let { return it }
        val prefs = try {
            sharedPreferencesForTest
                ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        } catch (_: RuntimeException) {
            return publishCorruptIdle(context)
        }

        // A typed SharedPreferences getter throws ClassCastException when a key was
        // written with another type. Read the entire snapshot as untrusted; never
        // combine defaults from a malformed RINGING record into a replayable owner.
        var malformed = false
        fun readLong(key: String, default: Long): Long = try {
            prefs.getLong(key, default)
        } catch (_: Exception) {
            malformed = true
            default
        }
        fun readInt(key: String, default: Int): Int = try {
            prefs.getInt(key, default)
        } catch (_: Exception) {
            malformed = true
            default
        }
        fun readBoolean(key: String, default: Boolean): Boolean = try {
            prefs.getBoolean(key, default)
        } catch (_: Exception) {
            malformed = true
            default
        }
        fun readString(key: String, default: String?): String? = try {
            prefs.getString(key, default)
        } catch (_: Exception) {
            malformed = true
            default
        }

        val alarmId = readLong(KEY_ALARM_ID, -1L)
        val phaseName = readString(KEY_PHASE, ActiveAlarmPhase.IDLE.name)
        val phase = ActiveAlarmPhase.entries.firstOrNull { it.name == phaseName } ?: run {
            malformed = true
            ActiveAlarmPhase.IDLE
        }
        val audioName = readString(KEY_AUDIO_STATUS, ActiveAlarmAudioStatus.IDLE.name)
        val audioStatus = ActiveAlarmAudioStatus.entries.firstOrNull { it.name == audioName } ?: run {
            malformed = true
            ActiveAlarmAudioStatus.IDLE
        }
        val token = readLong(KEY_GENERATION_TOKEN, 0L)
        val stored = ActiveAlarmRecord(
            alarmId = alarmId,
            label = readString(KEY_LABEL, "").orEmpty(),
            startedAtEpochMs = readLong(KEY_STARTED_EPOCH, 0L),
            startedAtElapsedMs = readLong(KEY_STARTED_ELAPSED, 0L),
            triggerEpochMs = readLong(KEY_TRIGGER_EPOCH, 0L),
            snoozeTriggerEpochMs = readLong(KEY_SNOOZE_TRIGGER_EPOCH, 0L),
            bootCount = readInt(KEY_BOOT_COUNT, -1),
            isSnooze = readBoolean(KEY_IS_SNOOZE, false),
            dawnMode = readBoolean(KEY_DAWN_MODE, false),
            snoozeMinutes = readInt(KEY_SNOOZE_MINUTES, 10),
            autoStopMinutes = readInt(KEY_AUTO_STOP_MINUTES, 15),
            volume = readInt(KEY_VOLUME, 72),
            vibration = readBoolean(KEY_VIBRATION, true),
            fadeIn = readBoolean(KEY_FADE_IN, true),
            generationToken = token,
            questEnabled = readBoolean(KEY_QUEST_ENABLED, false),
            phase = phase,
            audioStatus = audioStatus,
            notificationPosted = readBoolean(KEY_NOTIFICATION_POSTED, false),
            lastError = readString(KEY_LAST_ERROR, null)
        )
        val invalidRange = stored.alarmId < -1L ||
            stored.startedAtEpochMs < 0L ||
            stored.startedAtElapsedMs < 0L ||
            stored.triggerEpochMs < 0L ||
            stored.snoozeTriggerEpochMs < 0L ||
            stored.snoozeTriggerEpochMs > MAX_SAFE_ALARM_TIMESTAMP_MS ||
            stored.bootCount < -1 ||
            stored.snoozeMinutes !in 1..120 ||
            stored.autoStopMinutes !in 1..120 ||
            stored.volume !in 0..100 ||
            stored.generationToken !in 0L..MAX_GENERATION_TOKEN ||
            (stored.phase == ActiveAlarmPhase.RINGING && stored.alarmId <= 0L) ||
            (stored.phase == ActiveAlarmPhase.RINGING && !hasCompleteRingingFields(stored)) ||
            (stored.phase == ActiveAlarmPhase.SNOOZED &&
                (stored.alarmId <= 0L || stored.snoozeTriggerEpochMs <= 0L || stored.generationToken <= 0L ||
                    !hasCompleteRingingFields(stored)))
        if (malformed || invalidRange) return publishCorruptIdle(context)

        // Only a fully decoded and validated snapshot may influence future token
        // allocation. In particular, malformed Long.MAX_VALUE data cannot poison it.
        if (stored.generationToken > lastToken) lastToken = stored.generationToken

        if (stored.isRinging && stored.generationToken <= 0L) {
            // Upgrade an in-flight pre-generation record before accepting any legacy
            // tokenless notification/AlarmManager action against it.
            // A wall-clock timestamp is persisted data, not an identity source. Do not
            // let a valid-range but implausibly large timestamp exhaust generation IDs.
            val upgradedToken = runCatching { nextToken() }.getOrElse {
                return publishCorruptIdle(context)
            }
            val upgraded = stored.copy(
                generationToken = upgradedToken,
                bootCount = stored.bootCount.takeIf { it >= 0 } ?: currentBootCount(context)
            )
            if (persistLocked(context, upgraded)) {
                mutableState.value = upgraded
                return upgraded
            }
            val failed = upgraded.copy(
                audioStatus = ActiveAlarmAudioStatus.ERROR,
                lastError = "Unable to persist upgraded active alarm generation"
            )
            transientRecord = failed
            mutableState.value = failed
            return failed
        }
        return stored
    }

    private fun hasCompleteRingingFields(record: ActiveAlarmRecord): Boolean =
        record.alarmId > 0L && record.startedAtEpochMs in 1L..MAX_SAFE_ALARM_TIMESTAMP_MS &&
            record.startedAtElapsedMs in 1L..MAX_SAFE_ALARM_TIMESTAMP_MS &&
            record.triggerEpochMs in 1L..MAX_SAFE_ALARM_TIMESTAMP_MS

    private fun publishCorruptIdle(context: Context): ActiveAlarmRecord {
        val safe = ActiveAlarmRecord(
            phase = ActiveAlarmPhase.IDLE,
            audioStatus = ActiveAlarmAudioStatus.ERROR,
            lastError = "Malformed persisted active alarm state"
        )
        val persisted = runCatching { persistLocked(context, safe) }.getOrDefault(false)
        transientRecord = safe.takeUnless { persisted }
        mutableState.value = safe
        return safe
    }

    private fun persistAndPublishLocked(context: Context, record: ActiveAlarmRecord): ActiveAlarmRecord {
        return if (persistLocked(context, record)) {
            transientRecord = null
            mutableState.value = record
            record
        } else {
            val failed = record.copy(
                audioStatus = ActiveAlarmAudioStatus.ERROR,
                lastError = "Unable to persist active alarm state"
            )
            transientRecord = failed
            mutableState.value = failed
            failed
        }
    }

    private fun persistLocked(context: Context, record: ActiveAlarmRecord): Boolean {
        return runCatching {
            val prefs = sharedPreferencesForTest
                ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val editor = prefs.edit()
                .putLong(KEY_ALARM_ID, record.alarmId)
                .putString(KEY_LABEL, record.label)
                .putLong(KEY_STARTED_EPOCH, record.startedAtEpochMs)
                .putLong(KEY_STARTED_ELAPSED, record.startedAtElapsedMs)
                .putLong(KEY_TRIGGER_EPOCH, record.triggerEpochMs)
                .putLong(KEY_SNOOZE_TRIGGER_EPOCH, record.snoozeTriggerEpochMs)
                .putInt(KEY_BOOT_COUNT, record.bootCount)
                .putBoolean(KEY_IS_SNOOZE, record.isSnooze)
                .putBoolean(KEY_DAWN_MODE, record.dawnMode)
                .putInt(KEY_SNOOZE_MINUTES, record.snoozeMinutes)
                .putInt(KEY_AUTO_STOP_MINUTES, record.autoStopMinutes)
                .putInt(KEY_VOLUME, record.volume)
                .putBoolean(KEY_VIBRATION, record.vibration)
                .putBoolean(KEY_FADE_IN, record.fadeIn)
                .putLong(KEY_GENERATION_TOKEN, record.generationToken)
                .putBoolean(KEY_QUEST_ENABLED, record.questEnabled)
                .putString(KEY_PHASE, record.phase.name)
                .putString(KEY_AUDIO_STATUS, record.audioStatus.name)
                .putBoolean(KEY_NOTIFICATION_POSTED, record.notificationPosted)
                .putString(KEY_LAST_ERROR, record.lastError)
            !forceCommitFailureForTest && editor.commit()
        }.getOrDefault(false)
    }
}

internal object AlarmDeliveryValidation {
    fun acceptsScheduledFire(
        alarmEnabled: Boolean,
        expectedTriggerEpochMs: Long?,
        incomingTriggerEpochMs: Long
    ): Boolean = alarmEnabled && incomingTriggerEpochMs > 0L &&
        expectedTriggerEpochMs != null && expectedTriggerEpochMs == incomingTriggerEpochMs

    fun acceptsSnoozeFire(
        record: ActiveAlarmRecord,
        alarmId: Long,
        incomingTriggerEpochMs: Long
    ): Boolean = incomingTriggerEpochMs > 0L && record.alarmId == alarmId &&
        record.phase == ActiveAlarmPhase.SNOOZED && record.snoozeTriggerEpochMs == incomingTriggerEpochMs
}
