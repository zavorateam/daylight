package com.example.platform.widgets

import android.content.Context
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize

data class WidgetSnapshot(
    val homeCityName: String = "Moscow",
    val homeZoneId: String = "Europe/Moscow",
    val homeOffsetLabel: String = "UTC+3",
    val worldStyle: ClockStyle = ClockStyle.DIGITAL,
    val worldShowSecondary: Boolean = true,
    val nextAlarmTime: String? = null,
    val nextAlarmLabel: String? = null,
    val nextAlarmEnabled: Boolean = false,
    val alarmShowSecondary: Boolean = true,
    val timerName: String? = null,
    val timerRunning: Boolean = false,
    val timerDeadlineEpochMs: Long? = null,
    val timerRemainingSec: Int = 0,
    val timerShowSecondary: Boolean = true,
    val stopwatchRunning: Boolean = false,
    val stopwatchAccumulatedMs: Long = 0L,
    val stopwatchStartElapsedMs: Long = 0L,
    val stopwatchLapCount: Int = 0,
    val stopwatchShowSecondary: Boolean = true,
    val wakeRecommendedTime: String = "08:30",
    val wakeWindowLabel: String = "07:30–08:30",
    val wakeStatusLabel: String = "provisional_not_personalized",
    val wakeShowSecondary: Boolean = true,
    val updatedAtEpochMs: Long = 0L
)

/**
 * Pure time-math helpers for Android AppWidget Chronometer rendering.
 * Never relies on background second-by-second polling.
 */
object WidgetTimeMath {

    /**
     * Converts an absolute wall-clock timer deadline into a [SystemClock.elapsedRealtime] base
     * suitable for [android.widget.Chronometer] with `countDown = true`.
     */
    fun timerChronometerBaseElapsed(
        deadlineEpochMs: Long,
        nowWallEpochMs: Long,
        nowElapsedRealtimeMs: Long
    ): Long {
        val remainingMs = (deadlineEpochMs - nowWallEpochMs).coerceAtLeast(0L)
        return nowElapsedRealtimeMs + remainingMs
    }

    /**
     * Computes a [SystemClock.elapsedRealtime] base for a count-up stopwatch Chronometer.
     */
    fun stopwatchChronometerBaseElapsed(
        running: Boolean,
        accumulatedMs: Long,
        startElapsedMs: Long,
        nowElapsedRealtimeMs: Long
    ): Long {
        val elapsed = if (running && startElapsedMs > 0L) {
            accumulatedMs + (nowElapsedRealtimeMs - startElapsedMs).coerceAtLeast(0L)
        } else {
            accumulatedMs.coerceAtLeast(0L)
        }
        return nowElapsedRealtimeMs - elapsed
    }

    fun formatDurationSeconds(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) {
            String.format(java.util.Locale.ROOT, "%d:%02d:%02d", h, m, sec)
        } else {
            String.format(java.util.Locale.ROOT, "%02d:%02d", m, sec)
        }
    }
}

/**
 * Persists lightweight widget snapshots and per-family instance preferences
 * so OS-triggered AppWidget updates stay fast, deterministic, and independent of UI lifecycle.
 */
class WidgetStateStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSnapshot(snapshot: WidgetSnapshot) {
        prefs.edit()
            .putString(KEY_WORLD_CITY, snapshot.homeCityName)
            .putString(KEY_WORLD_ZONE, snapshot.homeZoneId)
            .putString(KEY_WORLD_OFFSET, snapshot.homeOffsetLabel)
            .putString(KEY_WORLD_STYLE, snapshot.worldStyle.name)
            .putBoolean(KEY_WORLD_SECONDARY, snapshot.worldShowSecondary)
            .putString(KEY_ALARM_TIME, snapshot.nextAlarmTime)
            .putString(KEY_ALARM_LABEL, snapshot.nextAlarmLabel)
            .putBoolean(KEY_ALARM_ENABLED, snapshot.nextAlarmEnabled)
            .putBoolean(KEY_ALARM_SECONDARY, snapshot.alarmShowSecondary)
            .putString(KEY_TIMER_NAME, snapshot.timerName)
            .putBoolean(KEY_TIMER_RUNNING, snapshot.timerRunning)
            .putLong(KEY_TIMER_DEADLINE, snapshot.timerDeadlineEpochMs ?: -1L)
            .putInt(KEY_TIMER_REMAINING, snapshot.timerRemainingSec)
            .putBoolean(KEY_TIMER_SECONDARY, snapshot.timerShowSecondary)
            .putBoolean(KEY_SW_RUNNING, snapshot.stopwatchRunning)
            .putLong(KEY_SW_ACCUM, snapshot.stopwatchAccumulatedMs)
            .putLong(KEY_SW_START, snapshot.stopwatchStartElapsedMs)
            .putInt(KEY_SW_LAPS, snapshot.stopwatchLapCount)
            .putBoolean(KEY_SW_SECONDARY, snapshot.stopwatchShowSecondary)
            .putString(KEY_WAKE_TIME, snapshot.wakeRecommendedTime)
            .putString(KEY_WAKE_WINDOW, snapshot.wakeWindowLabel)
            .putString(KEY_WAKE_STATUS, snapshot.wakeStatusLabel)
            .putBoolean(KEY_WAKE_SECONDARY, snapshot.wakeShowSecondary)
            .putLong(KEY_UPDATED_AT, snapshot.updatedAtEpochMs)
            .apply()
    }

    fun loadSnapshot(): WidgetSnapshot {
        val rawDeadline = prefs.getLong(KEY_TIMER_DEADLINE, -1L)
        val rawStyle = prefs.getString(KEY_WORLD_STYLE, ClockStyle.DIGITAL.name)
        val style = runCatching { ClockStyle.valueOf(rawStyle ?: ClockStyle.DIGITAL.name) }
            .getOrDefault(ClockStyle.DIGITAL)
        return WidgetSnapshot(
            homeCityName = prefs.getString(KEY_WORLD_CITY, "Moscow") ?: "Moscow",
            homeZoneId = prefs.getString(KEY_WORLD_ZONE, "Europe/Moscow") ?: "Europe/Moscow",
            homeOffsetLabel = prefs.getString(KEY_WORLD_OFFSET, "UTC+3") ?: "UTC+3",
            worldStyle = style,
            worldShowSecondary = prefs.getBoolean(KEY_WORLD_SECONDARY, true),
            nextAlarmTime = prefs.getString(KEY_ALARM_TIME, null),
            nextAlarmLabel = prefs.getString(KEY_ALARM_LABEL, null),
            nextAlarmEnabled = prefs.getBoolean(KEY_ALARM_ENABLED, false),
            alarmShowSecondary = prefs.getBoolean(KEY_ALARM_SECONDARY, true),
            timerName = prefs.getString(KEY_TIMER_NAME, null),
            timerRunning = prefs.getBoolean(KEY_TIMER_RUNNING, false),
            timerDeadlineEpochMs = rawDeadline.takeIf { it > 0L },
            timerRemainingSec = prefs.getInt(KEY_TIMER_REMAINING, 0),
            timerShowSecondary = prefs.getBoolean(KEY_TIMER_SECONDARY, true),
            stopwatchRunning = prefs.getBoolean(KEY_SW_RUNNING, false),
            stopwatchAccumulatedMs = prefs.getLong(KEY_SW_ACCUM, 0L),
            stopwatchStartElapsedMs = prefs.getLong(KEY_SW_START, 0L),
            stopwatchLapCount = prefs.getInt(KEY_SW_LAPS, 0),
            stopwatchShowSecondary = prefs.getBoolean(KEY_SW_SECONDARY, true),
            wakeRecommendedTime = prefs.getString(KEY_WAKE_TIME, "08:30") ?: "08:30",
            wakeWindowLabel = prefs.getString(KEY_WAKE_WINDOW, "07:30–08:30") ?: "07:30–08:30",
            wakeStatusLabel = prefs.getString(KEY_WAKE_STATUS, "provisional_not_personalized")
                ?: "provisional_not_personalized",
            wakeShowSecondary = prefs.getBoolean(KEY_WAKE_SECONDARY, true),
            updatedAtEpochMs = prefs.getLong(KEY_UPDATED_AT, 0L)
        )
    }

    fun saveFamilyConfig(config: WidgetInstanceConfig) {
        val prefix = "cfg_${config.family.name.lowercase()}_"
        prefs.edit()
            .putString("${prefix}size", config.size.name)
            .putString("${prefix}style", config.style.name)
            .putInt("${prefix}opacity", config.opacityPercent)
            .putBoolean("${prefix}secondary", config.showSecondaryField)
            .apply()
    }

    fun applyFamilyConfigOverrides(defaults: List<WidgetInstanceConfig>): List<WidgetInstanceConfig> {
        return defaults.map { base ->
            val prefix = "cfg_${base.family.name.lowercase()}_"
            if (!prefs.contains("${prefix}style")) return@map base
            val sz = runCatching { WidgetSize.valueOf(prefs.getString("${prefix}size", base.size.name)!!) }
                .getOrDefault(base.size)
            val st = runCatching { ClockStyle.valueOf(prefs.getString("${prefix}style", base.style.name)!!) }
                .getOrDefault(base.style)
            val op = prefs.getInt("${prefix}opacity", base.opacityPercent).coerceIn(45, 100)
            val sec = prefs.getBoolean("${prefix}secondary", base.showSecondaryField)
            base.copy(size = sz, style = st, opacityPercent = op, showSecondaryField = sec)
        }
    }

    fun isSecondaryVisible(family: WidgetFamily): Boolean {
        return prefs.getBoolean("cfg_${family.name.lowercase()}_secondary", true)
    }

    fun getFamilyStyle(family: WidgetFamily): ClockStyle {
        val raw = prefs.getString("cfg_${family.name.lowercase()}_style", ClockStyle.DIGITAL.name)
        return runCatching { ClockStyle.valueOf(raw ?: ClockStyle.DIGITAL.name) }
            .getOrDefault(ClockStyle.DIGITAL)
    }

    companion object {
        private const val PREFS_NAME = "daylight_widgets"
        private const val KEY_WORLD_CITY = "world_city"
        private const val KEY_WORLD_ZONE = "world_zone"
        private const val KEY_WORLD_OFFSET = "world_offset"
        private const val KEY_WORLD_STYLE = "world_style"
        private const val KEY_WORLD_SECONDARY = "world_secondary"
        private const val KEY_ALARM_TIME = "alarm_time"
        private const val KEY_ALARM_LABEL = "alarm_label"
        private const val KEY_ALARM_ENABLED = "alarm_enabled"
        private const val KEY_ALARM_SECONDARY = "alarm_secondary"
        private const val KEY_TIMER_NAME = "timer_name"
        private const val KEY_TIMER_RUNNING = "timer_running"
        private const val KEY_TIMER_DEADLINE = "timer_deadline"
        private const val KEY_TIMER_REMAINING = "timer_remaining"
        private const val KEY_TIMER_SECONDARY = "timer_secondary"
        private const val KEY_SW_RUNNING = "sw_running"
        private const val KEY_SW_ACCUM = "sw_accum"
        private const val KEY_SW_START = "sw_start"
        private const val KEY_SW_LAPS = "sw_laps"
        private const val KEY_SW_SECONDARY = "sw_secondary"
        private const val KEY_WAKE_TIME = "wake_time"
        private const val KEY_WAKE_WINDOW = "wake_window"
        private const val KEY_WAKE_STATUS = "wake_status"
        private const val KEY_WAKE_SECONDARY = "wake_secondary"
        private const val KEY_UPDATED_AT = "updated_at"
    }
}
