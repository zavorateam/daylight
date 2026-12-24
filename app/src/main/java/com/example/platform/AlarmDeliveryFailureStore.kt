package com.example.platform

import android.content.Context
import android.content.SharedPreferences

/** Durable evidence that a scheduled occurrence could not be verified against Room. */
internal object AlarmDeliveryFailureStore {
    private const val PREFS = "alarm_delivery_failures"
    private const val KEY_ALARM_ID = "alarm_id"
    private const val KEY_TRIGGER = "trigger_epoch_ms"
    private const val KEY_FAILED_AT = "failed_at_epoch_ms"
    private const val KEY_REASON = "reason"

    data class Failure(
        val alarmId: Long,
        val triggerEpochMs: Long,
        val failedAtEpochMs: Long,
        val reason: String
    )

    @Volatile
    internal var preferencesForTest: SharedPreferences? = null

    fun read(context: Context): Failure? {
        return runCatching {
            val prefs = preferencesForTest ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val alarmId = prefs.getLong(KEY_ALARM_ID, -1L)
            val trigger = prefs.getLong(KEY_TRIGGER, -1L)
            val failedAt = prefs.getLong(KEY_FAILED_AT, -1L)
            if (alarmId <= 0L || trigger <= 0L || failedAt <= 0L) return null
            Failure(alarmId, trigger, failedAt, prefs.getString(KEY_REASON, "") ?: "")
        }.getOrNull()
    }

    fun record(context: Context, alarmId: Long, triggerEpochMs: Long, error: Exception): Boolean {
        if (alarmId <= 0L || triggerEpochMs <= 0L) return false
        val prefs = preferencesForTest ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.edit()
            .putLong(KEY_ALARM_ID, alarmId)
            .putLong(KEY_TRIGGER, triggerEpochMs)
            .putLong(KEY_FAILED_AT, System.currentTimeMillis())
            .putString(KEY_REASON, error.javaClass.simpleName)
            .commit()
    }

    /** Clear only the exact occurrence whose Room read has now succeeded. */
    fun clearIfMatches(context: Context, alarmId: Long, triggerEpochMs: Long): Boolean {
        return runCatching {
            val prefs = preferencesForTest ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getLong(KEY_ALARM_ID, -1L) != alarmId ||
                prefs.getLong(KEY_TRIGGER, -1L) != triggerEpochMs
            ) return false
            prefs.edit().clear().commit()
        }.getOrDefault(false)
    }

    internal fun clearForTest(context: Context) {
        (preferencesForTest ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).edit().clear().commit()
    }
}
