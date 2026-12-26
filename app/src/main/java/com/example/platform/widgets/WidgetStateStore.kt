package com.example.platform.widgets

import android.content.Context
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetPaletteId
import com.example.domain.WidgetSize

data class WidgetSnapshot(
    val homeCityName: String = "",
    val homeZoneId: String = java.util.TimeZone.getDefault().id,
    val homeZoneUsesSystemDefault: Boolean = false,
    val homeOffsetLabel: String = "",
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
    val wakeRecommendedTime: String = "",
    val wakeWindowLabel: String = "",
    val wakeStatusLabel: String = "",
    val wakeShowSecondary: Boolean = true,
    val updatedAtEpochMs: Long = 0L
)

/**
 * Rich widget context stored separately from [WidgetSnapshot] to keep existing
 * snapshot constructor/equality contracts stable while enabling Earth, Day Timeline,
 * palette sync, and honest location/schedule state rendering (DL-080).
 */
data class WidgetRichContext(
    val observerLocationConfirmed: Boolean = false,
    val observerLat: Double = Double.NaN,
    val observerLon: Double = Double.NaN,
    val observerZoneId: String = java.util.TimeZone.getDefault().id,
    val locationLabel: String = "",
    val scheduledBedMinutes: Int? = null,
    val scheduledWakeMinutes: Int? = null,
    val hasConfirmedSchedule: Boolean = false,
    val activeRingingAlarmLabel: String? = null,
    val defaultPaletteId: WidgetPaletteId = WidgetPaletteId.MIDNIGHT_PLUM,
    val use24Hour: Boolean = true,
    val earthPaletteId: WidgetPaletteId = WidgetPaletteId.OCEAN,
    val earthShowSecondary: Boolean = true,
    val timelinePaletteId: WidgetPaletteId = WidgetPaletteId.MIDNIGHT_PLUM,
    val timelineShowSecondary: Boolean = true,
    val updatedAtEpochMs: Long = 0L
)

data class WidgetPerInstanceConfig(
    val appWidgetId: Int,
    val paletteId: WidgetPaletteId,
    val style: ClockStyle = ClockStyle.DIGITAL,
    val showSecondary: Boolean = true
)

internal fun resolveWidgetObserverZone(
    snapshot: WidgetSnapshot,
    richContext: WidgetRichContext,
    systemZoneId: String = java.util.TimeZone.getDefault().id
): String = if (!richContext.observerLocationConfirmed && snapshot.homeZoneUsesSystemDefault) {
    systemZoneId
} else {
    richContext.observerZoneId.ifBlank {
        if (snapshot.homeZoneUsesSystemDefault) systemZoneId else snapshot.homeZoneId
    }
}

/**
 * Pure time-math helpers for Android AppWidget Chronometer rendering.
 * Never relies on background second-by-second polling.
 */
object WidgetTimeMath {

    fun timerChronometerBaseElapsed(
        deadlineEpochMs: Long,
        nowWallEpochMs: Long,
        nowElapsedRealtimeMs: Long
    ): Long {
        val remainingMs = (deadlineEpochMs - nowWallEpochMs).coerceAtLeast(0L)
        return nowElapsedRealtimeMs + remainingMs
    }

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

    fun isSnapshotStale(
        updatedAtEpochMs: Long,
        nowEpochMs: Long,
        maxAgeMs: Long = STALE_THRESHOLD_MS
    ): Boolean {
        if (updatedAtEpochMs <= 0L) return true
        return (nowEpochMs - updatedAtEpochMs) > maxAgeMs
    }

    const val STALE_THRESHOLD_MS: Long = 6L * 60L * 60L * 1000L // 6 hours
}

/**
 * Persists lightweight widget snapshots, rich Earth/Timeline context, per-family defaults,
 * and per-appWidgetId instance preferences so OS-triggered AppWidget updates stay fast,
 * deterministic, and independent of UI lifecycle.
 */
class WidgetStateStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun saveSnapshot(snapshot: WidgetSnapshot) {
        prefs.edit()
            .putString(KEY_WORLD_CITY, snapshot.homeCityName)
            .putString(KEY_WORLD_ZONE, snapshot.homeZoneId)
            .putBoolean(KEY_WORLD_ZONE_SYSTEM_DEFAULT, snapshot.homeZoneUsesSystemDefault)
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
        val homeCityName = prefs.getString(KEY_WORLD_CITY, "") ?: ""
        val homeZoneId = prefs.getString(KEY_WORLD_ZONE, java.util.TimeZone.getDefault().id)
            ?: java.util.TimeZone.getDefault().id
        return WidgetSnapshot(
            homeCityName = homeCityName,
            homeZoneId = homeZoneId,
            // Older snapshots predate this flag. The ViewModel stored the zone ID itself
            // as the city label only when no explicit home city was selected.
            homeZoneUsesSystemDefault = prefs.getBoolean(
                KEY_WORLD_ZONE_SYSTEM_DEFAULT,
                homeCityName.isBlank() || homeCityName == homeZoneId
            ),
            homeOffsetLabel = prefs.getString(KEY_WORLD_OFFSET, "") ?: "",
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
            wakeRecommendedTime = prefs.getString(KEY_WAKE_TIME, "") ?: "",
            wakeWindowLabel = prefs.getString(KEY_WAKE_WINDOW, "") ?: "",
            wakeStatusLabel = prefs.getString(KEY_WAKE_STATUS, "") ?: "",
            wakeShowSecondary = prefs.getBoolean(KEY_WAKE_SECONDARY, true),
            updatedAtEpochMs = prefs.getLong(KEY_UPDATED_AT, 0L)
        )
    }

    fun saveRichContext(ctx: WidgetRichContext) {
        prefs.edit()
            .putBoolean(KEY_RICH_LOC_CONFIRMED, ctx.observerLocationConfirmed)
            .putString(KEY_RICH_LAT, if (ctx.observerLat.isFinite()) ctx.observerLat.toString() else null)
            .putString(KEY_RICH_LON, if (ctx.observerLon.isFinite()) ctx.observerLon.toString() else null)
            .putString(KEY_RICH_ZONE, ctx.observerZoneId)
            .putString(KEY_RICH_LOC_LABEL, ctx.locationLabel)
            .putInt(KEY_RICH_BED_MIN, ctx.scheduledBedMinutes ?: -1)
            .putInt(KEY_RICH_WAKE_MIN, ctx.scheduledWakeMinutes ?: -1)
            .putBoolean(KEY_RICH_HAS_SCHEDULE, ctx.hasConfirmedSchedule)
            .putString(KEY_RICH_RINGING_LABEL, ctx.activeRingingAlarmLabel)
            .putString(KEY_RICH_DEFAULT_PALETTE, ctx.defaultPaletteId.name)
            .putBoolean(KEY_RICH_USE_24H, ctx.use24Hour)
            .putString(KEY_RICH_EARTH_PALETTE, ctx.earthPaletteId.name)
            .putBoolean(KEY_RICH_EARTH_SECONDARY, ctx.earthShowSecondary)
            .putString(KEY_RICH_TIMELINE_PALETTE, ctx.timelinePaletteId.name)
            .putBoolean(KEY_RICH_TIMELINE_SECONDARY, ctx.timelineShowSecondary)
            .putLong(KEY_RICH_UPDATED_AT, ctx.updatedAtEpochMs)
            .apply()
    }

    fun loadRichContext(): WidgetRichContext {
        val lat = prefs.getString(KEY_RICH_LAT, null)?.toDoubleOrNull() ?: Double.NaN
        val lon = prefs.getString(KEY_RICH_LON, null)?.toDoubleOrNull() ?: Double.NaN
        val bed = prefs.getInt(KEY_RICH_BED_MIN, -1).takeIf { it in 0..1439 }
        val wake = prefs.getInt(KEY_RICH_WAKE_MIN, -1).takeIf { it in 0..1439 }
        val defaultPal = parsePalette(prefs.getString(KEY_RICH_DEFAULT_PALETTE, null), WidgetPaletteId.MIDNIGHT_PLUM)
        val earthPal = parsePalette(prefs.getString(KEY_RICH_EARTH_PALETTE, null), WidgetPaletteId.OCEAN)
        val timelinePal = parsePalette(prefs.getString(KEY_RICH_TIMELINE_PALETTE, null), defaultPal)
        return WidgetRichContext(
            observerLocationConfirmed = prefs.getBoolean(KEY_RICH_LOC_CONFIRMED, false),
            observerLat = lat,
            observerLon = lon,
            observerZoneId = prefs.getString(KEY_RICH_ZONE, java.util.TimeZone.getDefault().id)
                ?: java.util.TimeZone.getDefault().id,
            locationLabel = prefs.getString(KEY_RICH_LOC_LABEL, "") ?: "",
            scheduledBedMinutes = bed,
            scheduledWakeMinutes = wake,
            hasConfirmedSchedule = prefs.getBoolean(KEY_RICH_HAS_SCHEDULE, false),
            activeRingingAlarmLabel = prefs.getString(KEY_RICH_RINGING_LABEL, null),
            defaultPaletteId = defaultPal,
            use24Hour = prefs.getBoolean(KEY_RICH_USE_24H, true),
            earthPaletteId = earthPal,
            earthShowSecondary = prefs.getBoolean(KEY_RICH_EARTH_SECONDARY, true),
            timelinePaletteId = timelinePal,
            timelineShowSecondary = prefs.getBoolean(KEY_RICH_TIMELINE_SECONDARY, true),
            updatedAtEpochMs = prefs.getLong(KEY_RICH_UPDATED_AT, 0L)
        )
    }

    fun saveFamilyConfig(config: WidgetInstanceConfig) {
        val prefix = "cfg_${config.family.name.lowercase()}_"
        prefs.edit()
            .putString("${prefix}size", config.size.name)
            .putString("${prefix}style", config.style.name)
            .putInt("${prefix}opacity", config.opacityPercent)
            .putBoolean("${prefix}secondary", config.showSecondaryField)
            .putString("${prefix}palette", config.paletteId.name)
            .apply()
    }

    fun applyFamilyConfigOverrides(defaults: List<WidgetInstanceConfig>): List<WidgetInstanceConfig> {
        return defaults.map { base ->
            val prefix = "cfg_${base.family.name.lowercase()}_"
            if (!prefs.contains("${prefix}style") && !prefs.contains("${prefix}palette")) return@map base
            val sz = runCatching { WidgetSize.valueOf(prefs.getString("${prefix}size", base.size.name)!!) }
                .getOrDefault(base.size)
            val st = runCatching { ClockStyle.valueOf(prefs.getString("${prefix}style", base.style.name)!!) }
                .getOrDefault(base.style)
            val op = prefs.getInt("${prefix}opacity", base.opacityPercent).coerceIn(45, 100)
            val sec = prefs.getBoolean("${prefix}secondary", base.showSecondaryField)
            val pal = parsePalette(prefs.getString("${prefix}palette", base.paletteId.name), base.paletteId)
            base.copy(size = sz, style = st, opacityPercent = op, showSecondaryField = sec, paletteId = pal)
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

    fun getFamilyPalette(family: WidgetFamily, fallback: WidgetPaletteId = defaultPaletteFor(family)): WidgetPaletteId {
        return parsePalette(prefs.getString("cfg_${family.name.lowercase()}_palette", null), fallback)
    }

    fun saveInstanceConfig(config: WidgetPerInstanceConfig) {
        val prefix = "inst_${config.appWidgetId}_"
        prefs.edit()
            .putString("${prefix}palette", config.paletteId.name)
            .putString("${prefix}style", config.style.name)
            .putBoolean("${prefix}secondary", config.showSecondary)
            .apply()
    }

    fun loadInstanceConfig(appWidgetId: Int, family: WidgetFamily): WidgetPerInstanceConfig {
        val prefix = "inst_${appWidgetId}_"
        val familyPalette = getFamilyPalette(family, defaultPaletteFor(family))
        val familyStyle = getFamilyStyle(family)
        val familySec = isSecondaryVisible(family)
        return WidgetPerInstanceConfig(
            appWidgetId = appWidgetId,
            paletteId = parsePalette(prefs.getString("${prefix}palette", null), familyPalette),
            style = runCatching {
                ClockStyle.valueOf(prefs.getString("${prefix}style", familyStyle.name) ?: familyStyle.name)
            }.getOrDefault(familyStyle),
            showSecondary = prefs.getBoolean("${prefix}secondary", familySec)
        )
    }

    fun deleteInstanceConfig(appWidgetId: Int) {
        val prefix = "inst_${appWidgetId}_"
        prefs.edit()
            .remove("${prefix}palette")
            .remove("${prefix}style")
            .remove("${prefix}secondary")
            .apply()
    }

    private fun parsePalette(raw: String?, fallback: WidgetPaletteId): WidgetPaletteId {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { WidgetPaletteId.valueOf(raw) }.getOrDefault(fallback)
    }

    private fun defaultPaletteFor(family: WidgetFamily): WidgetPaletteId = when (family) {
        WidgetFamily.EARTH, WidgetFamily.WORLD -> WidgetPaletteId.OCEAN
        WidgetFamily.ALARM -> WidgetPaletteId.CORAL
        else -> WidgetPaletteId.MIDNIGHT_PLUM
    }

    companion object {
        private const val PREFS_NAME = "daylight_widgets"
        private const val KEY_WORLD_CITY = "world_city"
        private const val KEY_WORLD_ZONE = "world_zone"
        private const val KEY_WORLD_ZONE_SYSTEM_DEFAULT = "world_zone_system_default"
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

        private const val KEY_RICH_LOC_CONFIRMED = "rich_loc_confirmed"
        private const val KEY_RICH_LAT = "rich_lat"
        private const val KEY_RICH_LON = "rich_lon"
        private const val KEY_RICH_ZONE = "rich_zone"
        private const val KEY_RICH_LOC_LABEL = "rich_loc_label"
        private const val KEY_RICH_BED_MIN = "rich_bed_min"
        private const val KEY_RICH_WAKE_MIN = "rich_wake_min"
        private const val KEY_RICH_HAS_SCHEDULE = "rich_has_schedule"
        private const val KEY_RICH_RINGING_LABEL = "rich_ringing_label"
        private const val KEY_RICH_DEFAULT_PALETTE = "rich_default_palette"
        private const val KEY_RICH_USE_24H = "rich_use_24h"
        private const val KEY_RICH_EARTH_PALETTE = "rich_earth_palette"
        private const val KEY_RICH_EARTH_SECONDARY = "rich_earth_secondary"
        private const val KEY_RICH_TIMELINE_PALETTE = "rich_timeline_palette"
        private const val KEY_RICH_TIMELINE_SECONDARY = "rich_timeline_secondary"
        private const val KEY_RICH_UPDATED_AT = "rich_updated_at"
    }
}
