package com.example.platform

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.AlarmQuestChallenge
import com.example.domain.AlarmQuestDifficulty
import com.example.domain.AlarmQuestOperation
import java.security.SecureRandom
import kotlin.random.Random

data class AlarmQuestPrompt(
    val alarmId: Long,
    val generationToken: Long,
    val difficulty: AlarmQuestDifficulty,
    val left: Int,
    val operation: AlarmQuestOperation,
    val right: Int
) {
    val expression: String get() = "$left ${operation.symbol} $right = ?"
}

enum class AlarmQuestStoreStatus {
    READY,
    SOLVED,
    RECOVERY_ARMED,
    RECOVERY_CONFIRMED,
    STALE,
    CORRUPT,
    PERSISTENCE_FAILED
}

data class AlarmQuestStoreResult(
    val status: AlarmQuestStoreStatus,
    val prompt: AlarmQuestPrompt? = null
)

/**
 * Stores exactly one challenge for the current alarm generation in private, synchronously committed prefs.
 * Snooze and repeated delivery retain the active generation token and therefore retain this challenge.
 * Auto-stop and reboot terminate the old ring without solving it; the next accepted firing has a new
 * generation token and replaces the old challenge on its first ensureChallenge call.
 */
object AlarmQuestStateStore {
    private const val PREFS_NAME = "daylight_alarm_quest"
    private const val KEY_ALARM_ID = "alarm_id"
    private const val KEY_GENERATION = "generation"
    private const val KEY_DIFFICULTY = "difficulty"
    private const val KEY_LEFT = "left"
    private const val KEY_OPERATION = "operation"
    private const val KEY_RIGHT = "right"
    private const val KEY_ANSWER = "answer"
    private const val KEY_SOLVED = "solved"
    private const val KEY_RECOVERY_ARMED = "recovery_armed"
    private const val KEY_RECOVERY_CONFIRMED = "recovery_confirmed"
    private const val KEY_RECOVERY_NONCE = "recovery_nonce"

    internal var preferencesForTest: SharedPreferences? = null
    internal var forceCommitFailureForTest: Boolean = false
    internal var forceApplyThenFailCommitForTest: Boolean = false
    private var failedCommitOwner: Pair<Long, Long>? = null

    internal fun resetForTest() {
        failedCommitOwner = null
    }

    private fun prefs(context: Context): SharedPreferences = preferencesForTest
        ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun ensureChallenge(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        difficulty: AlarmQuestDifficulty,
        random: Random? = null
    ): AlarmQuestStoreResult {
        if (alarmId <= 0L || generationToken <= 0L) return AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        val active = runCatching { ActiveAlarmStateStore.read(context) }.getOrNull()
            ?: return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        if (!active.isRinging || !active.questEnabled ||
            !ActiveAlarmStateStore.matchesOwner(active, alarmId, generationToken)
        ) return AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        val preferences = runCatching { prefs(context) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
        val hasAlarmId = runCatching { preferences.contains(KEY_ALARM_ID) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
        val hasGeneration = runCatching { preferences.contains(KEY_GENERATION) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
        if (hasAlarmId != hasGeneration) return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        if (hasAlarmId) {
            val storedIdentity = runCatching {
                preferences.getLong(KEY_ALARM_ID, -1L) to preferences.getLong(KEY_GENERATION, 0L)
            }.getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
            if (storedIdentity.first <= 0L || storedIdentity.second <= 0L) {
                return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
            }
            if (storedIdentity == (alarmId to generationToken)) {
                val existing = readCurrent(preferences, alarmId, generationToken)
                if (existing.status != AlarmQuestStoreStatus.STALE) return existing
                return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
            }
        }

        val challenge = if (random == null) AlarmQuestChallenge.generate(difficulty)
        else AlarmQuestChallenge.generate(difficulty, random)
        val committed = edit(preferences) {
            putLong(KEY_ALARM_ID, alarmId)
            putLong(KEY_GENERATION, generationToken)
            putString(KEY_DIFFICULTY, difficulty.name)
            putInt(KEY_LEFT, challenge.left)
            putString(KEY_OPERATION, challenge.operation.name)
            putInt(KEY_RIGHT, challenge.right)
            putInt(KEY_ANSWER, challenge.answer)
            putBoolean(KEY_SOLVED, false)
            putBoolean(KEY_RECOVERY_ARMED, false)
            putBoolean(KEY_RECOVERY_CONFIRMED, false)
            remove(KEY_RECOVERY_NONCE)
        }
        if (!committed) {
            failedCommitOwner = alarmId to generationToken
            return AlarmQuestStoreResult(AlarmQuestStoreStatus.PERSISTENCE_FAILED)
        }
        failedCommitOwner = null
        return readCurrent(preferences, alarmId, generationToken)
    }

    @Synchronized
    fun current(context: Context, alarmId: Long, generationToken: Long): AlarmQuestStoreResult =
        runCatching { readCurrent(prefs(context), alarmId, generationToken) }
            .getOrElse { AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }

    fun isStopAllowed(context: Context, alarmId: Long, generationToken: Long): Boolean = runCatching {
        current(context, alarmId, generationToken).status in setOf(
            AlarmQuestStoreStatus.SOLVED,
            AlarmQuestStoreStatus.RECOVERY_CONFIRMED
        )
    }.getOrDefault(false)

    fun canDismissAlarm(context: Context, record: ActiveAlarmRecord): Boolean = runCatching {
        val active = ActiveAlarmStateStore.read(context)
        active.isRinging && ActiveAlarmStateStore.matchesOwner(active, record.alarmId, record.generationToken) &&
            active.questEnabled == record.questEnabled &&
            (!active.questEnabled || isStopAllowed(context, active.alarmId, active.generationToken))
    }.getOrDefault(false)

    @Synchronized
    fun submitAnswer(
        context: Context,
        alarmId: Long,
        generationToken: Long,
        input: String
    ): AlarmQuestStoreResult {
        // Wrong input returns READY with the stored prompt; the question is never regenerated per attempt.
        val active = runCatching { ActiveAlarmStateStore.read(context) }.getOrNull()
            ?: return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        if (!active.isRinging || !active.questEnabled ||
            !ActiveAlarmStateStore.matchesOwner(active, alarmId, generationToken)
        ) return AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        val preferences = runCatching { prefs(context) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
        val current = readCurrent(preferences, alarmId, generationToken)
        if (current.status != AlarmQuestStoreStatus.READY) return current
        val challenge = decode(preferences) ?: return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        if (!challenge.accepts(input)) return current
        if (!edit(preferences) { putBoolean(KEY_SOLVED, true) }) {
            failedCommitOwner = alarmId to generationToken
            return AlarmQuestStoreResult(AlarmQuestStoreStatus.PERSISTENCE_FAILED, current.prompt)
        }
        failedCommitOwner = null
        return AlarmQuestStoreResult(AlarmQuestStoreStatus.SOLVED, current.prompt)
    }

    /** Recovery requires two separate, generation-matched confirmations. */
    @Synchronized
    fun armRecovery(context: Context, alarmId: Long, generationToken: Long): AlarmQuestStoreResult {
        val preferences = runCatching { prefs(context) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
        val active = runCatching { ActiveAlarmStateStore.read(context) }.getOrNull()
            ?: return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        if (!active.isRinging || !active.questEnabled ||
            !ActiveAlarmStateStore.matchesOwner(active, alarmId, generationToken)
        ) return AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        val current = readCurrent(preferences, alarmId, generationToken)
        if (current.status in setOf(
                AlarmQuestStoreStatus.SOLVED,
                AlarmQuestStoreStatus.RECOVERY_CONFIRMED
            )
        ) return current
        val recoveryNonce = runCatching { SecureRandom().nextLong().ushr(1).coerceAtLeast(1L) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT, current.prompt) }
        if (!edit(preferences) {
                putLong(KEY_ALARM_ID, alarmId)
                putLong(KEY_GENERATION, generationToken)
                remove(KEY_DIFFICULTY)
                remove(KEY_LEFT)
                remove(KEY_OPERATION)
                remove(KEY_RIGHT)
                remove(KEY_ANSWER)
                putBoolean(KEY_SOLVED, false)
                putBoolean(KEY_RECOVERY_ARMED, true)
                putBoolean(KEY_RECOVERY_CONFIRMED, false)
                putLong(KEY_RECOVERY_NONCE, recoveryNonce)
            }
        ) {
            failedCommitOwner = alarmId to generationToken
            return AlarmQuestStoreResult(AlarmQuestStoreStatus.PERSISTENCE_FAILED, current.prompt)
        }
        failedCommitOwner = null
        return AlarmQuestStoreResult(AlarmQuestStoreStatus.RECOVERY_ARMED, current.prompt)
    }

    @Synchronized
    fun confirmRecovery(context: Context, alarmId: Long, generationToken: Long): AlarmQuestStoreResult {
        val preferences = runCatching { prefs(context) }
            .getOrElse { return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }
        val active = runCatching { ActiveAlarmStateStore.read(context) }.getOrNull()
            ?: return AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        if (!active.isRinging || !active.questEnabled ||
            !ActiveAlarmStateStore.matchesOwner(active, alarmId, generationToken)
        ) return AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        if (failedCommitOwner == (alarmId to generationToken)) {
            return AlarmQuestStoreResult(AlarmQuestStoreStatus.PERSISTENCE_FAILED)
        }
        val current = readCurrent(preferences, alarmId, generationToken)
        val recoveryArmedForGeneration = runCatching {
            preferences.getLong(KEY_ALARM_ID, -1L) == alarmId &&
                preferences.getLong(KEY_GENERATION, 0L) == generationToken &&
                preferences.getBoolean(KEY_RECOVERY_ARMED, false) &&
                preferences.getLong(KEY_RECOVERY_NONCE, 0L) > 0L
        }.getOrDefault(false)
        if (!recoveryArmedForGeneration) return current
        if (!edit(preferences) { putBoolean(KEY_RECOVERY_CONFIRMED, true) }) {
            failedCommitOwner = alarmId to generationToken
            return AlarmQuestStoreResult(AlarmQuestStoreStatus.PERSISTENCE_FAILED, current.prompt)
        }
        failedCommitOwner = null
        return AlarmQuestStoreResult(
            AlarmQuestStoreStatus.RECOVERY_CONFIRMED,
            current.prompt
        )
    }

    @Synchronized
    fun clearIfMatches(context: Context, alarmId: Long, generationToken: Long): Boolean {
        val preferences = runCatching { prefs(context) }.getOrNull() ?: return false
        val matches = runCatching {
            preferences.getLong(KEY_ALARM_ID, -1L) == alarmId &&
                preferences.getLong(KEY_GENERATION, 0L) == generationToken
        }.getOrDefault(false)
        if (!matches) return false
        val cleared = edit(preferences) { clear() }
        if (cleared && failedCommitOwner == (alarmId to generationToken)) failedCommitOwner = null
        return cleared
    }

    private fun readCurrent(
        preferences: SharedPreferences,
        alarmId: Long,
        generationToken: Long
    ): AlarmQuestStoreResult = runCatching {
        if (preferences.getLong(KEY_ALARM_ID, -1L) != alarmId ||
            preferences.getLong(KEY_GENERATION, 0L) != generationToken ||
            alarmId <= 0L || generationToken <= 0L
        ) return@runCatching AlarmQuestStoreResult(AlarmQuestStoreStatus.STALE)
        if (failedCommitOwner == (alarmId to generationToken)) {
            return@runCatching AlarmQuestStoreResult(AlarmQuestStoreStatus.PERSISTENCE_FAILED)
        }
        if (preferences.getBoolean(KEY_RECOVERY_CONFIRMED, false)) {
            return@runCatching AlarmQuestStoreResult(AlarmQuestStoreStatus.RECOVERY_CONFIRMED)
        }
        val recoveryArmed = preferences.getBoolean(KEY_RECOVERY_ARMED, false)
        if (recoveryArmed && preferences.getLong(KEY_RECOVERY_NONCE, 0L) <= 0L) {
            return@runCatching AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
        }
        val challenge = decode(preferences)
            ?: return@runCatching if (recoveryArmed) {
                AlarmQuestStoreResult(AlarmQuestStoreStatus.RECOVERY_ARMED)
            } else {
                AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT)
            }
        val prompt = AlarmQuestPrompt(
            alarmId, generationToken, challenge.difficulty,
            challenge.left, challenge.operation, challenge.right
        )
        when {
            preferences.getBoolean(KEY_SOLVED, false) -> AlarmQuestStoreResult(AlarmQuestStoreStatus.SOLVED, prompt)
            recoveryArmed ->
                AlarmQuestStoreResult(AlarmQuestStoreStatus.RECOVERY_ARMED, prompt)
            else -> AlarmQuestStoreResult(AlarmQuestStoreStatus.READY, prompt)
        }
    }.getOrElse { AlarmQuestStoreResult(AlarmQuestStoreStatus.CORRUPT) }

    private fun decode(preferences: SharedPreferences): AlarmQuestChallenge? = runCatching {
        val difficulty = AlarmQuestDifficulty.valueOf(checkNotNull(preferences.getString(KEY_DIFFICULTY, null)))
        val operation = AlarmQuestOperation.valueOf(checkNotNull(preferences.getString(KEY_OPERATION, null)))
        AlarmQuestChallenge(
            left = preferences.getInt(KEY_LEFT, -1),
            operation = operation,
            right = preferences.getInt(KEY_RIGHT, -1),
            answer = preferences.getInt(KEY_ANSWER, Int.MIN_VALUE),
            difficulty = difficulty
        ).takeIf { it.isValid() }
    }.getOrNull()

    private inline fun edit(preferences: SharedPreferences, block: SharedPreferences.Editor.() -> Unit): Boolean {
        if (forceCommitFailureForTest) return false
        return runCatching {
            val editor = preferences.edit().apply(block)
            if (forceApplyThenFailCommitForTest) {
                editor.apply()
                false
            } else editor.commit()
        }.getOrDefault(false)
    }
}
