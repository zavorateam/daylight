package com.example.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.PrimaryKey
import com.example.domain.AlarmItem
import com.example.domain.AlarmQuestDifficulty
import com.example.domain.AnalogDial
import com.example.domain.AppPreferences
import com.example.domain.AppRoute
import com.example.domain.ClockFormat
import com.example.domain.ClockStyle
import com.example.domain.NotificationCategory
import com.example.domain.NotificationItem
import com.example.domain.PrimaryTab
import com.example.domain.StopwatchSessionRecord
import com.example.domain.ThemeMode
import com.example.domain.ThemePaletteId
import com.example.domain.TimerHistoryItem
import com.example.domain.TimerItem
import com.example.domain.WorldMode

@Entity(tableName = "alarms")
data class AlarmEntity(
    @PrimaryKey val id: Long,
    val hour24: Int,
    val minute: Int,
    val label: String,
    val repeatDaysCsv: String,
    val enabled: Boolean,
    val soundName: String,
    val volume: Int,
    val fadeIn: Boolean,
    val vibration: Boolean,
    val snoozeMinutes: Int,
    val autoStopMinutes: Int,
    val smartWake: Boolean,
    @ColumnInfo(defaultValue = "0") val dawnMode: Boolean = false,
    val nextTriggerEpochMs: Long? = null,
    @ColumnInfo(defaultValue = "0") val questEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "'EASY'") val questDifficulty: String = AlarmQuestDifficulty.EASY.name
) {
    fun toDomain(): AlarmItem = AlarmItem(
        id = id,
        hour24 = hour24,
        minute = minute,
        label = label,
        repeatDays = repeatDaysCsv
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }
            .toSet(),
        enabled = enabled,
        soundName = soundName,
        volume = volume,
        fadeIn = fadeIn,
        vibration = vibration,
        snoozeMinutes = snoozeMinutes,
        autoStopMinutes = autoStopMinutes,
        smartWake = smartWake,
        dawnMode = dawnMode,
        nextTriggerEpochMs = nextTriggerEpochMs,
        questEnabled = questEnabled,
        questDifficulty = runCatching { AlarmQuestDifficulty.valueOf(questDifficulty) }
            .getOrDefault(AlarmQuestDifficulty.EASY)
    )

    companion object {
        fun fromDomain(item: AlarmItem, nextTriggerEpochMs: Long? = item.nextTriggerEpochMs): AlarmEntity = AlarmEntity(
            id = item.id,
            hour24 = item.hour24,
            minute = item.minute,
            label = item.label,
            repeatDaysCsv = item.repeatDays.sorted().joinToString(","),
            enabled = item.enabled,
            soundName = item.soundName,
            volume = item.volume,
            fadeIn = item.fadeIn,
            vibration = item.vibration,
            snoozeMinutes = item.snoozeMinutes,
            autoStopMinutes = item.autoStopMinutes,
            smartWake = item.smartWake,
            dawnMode = item.dawnMode,
            nextTriggerEpochMs = nextTriggerEpochMs,
            questEnabled = item.questEnabled,
            questDifficulty = item.questDifficulty.name
        )
    }
}

@Entity(tableName = "timers")
data class TimerEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val totalSeconds: Int,
    val remainingSeconds: Int,
    val running: Boolean,
    val deadlineEpochMs: Long? = null,
    val firedDeadlineEpochMs: Long? = null
) {
    fun toDomain(): TimerItem = TimerItem(
        id = id,
        name = name,
        totalSeconds = totalSeconds,
        remainingSeconds = remainingSeconds,
        running = running,
        endElapsedMs = null,
        deadlineEpochMs = deadlineEpochMs,
        firedDeadlineEpochMs = firedDeadlineEpochMs
    )

    companion object {
        fun fromDomain(item: TimerItem): TimerEntity = TimerEntity(
            id = item.id,
            name = item.name,
            totalSeconds = item.totalSeconds,
            remainingSeconds = item.remainingSeconds,
            running = item.running,
            deadlineEpochMs = item.deadlineEpochMs,
            firedDeadlineEpochMs = item.firedDeadlineEpochMs
        )
    }
}

@Entity(tableName = "timer_history")
data class TimerHistoryEntity(
    @PrimaryKey val id: Long,
    val name: String,
    val totalSeconds: Int,
    val completedLabel: String,
    val completedAtEpochMs: Long
) {
    fun toDomain(): TimerHistoryItem = TimerHistoryItem(
        id = id,
        name = name,
        totalSeconds = totalSeconds,
        completedLabel = completedLabel
    )
}

@Entity(tableName = "stopwatch_sessions")
data class StopwatchSessionEntity(
    @PrimaryKey val id: Long,
    val totalMs: Long,
    val lapCount: Int,
    val savedAtEpochMs: Long,
    val label: String
) {
    fun toDomain(): StopwatchSessionRecord = StopwatchSessionRecord(
        id = id,
        totalMs = totalMs,
        lapCount = lapCount,
        savedAtEpochMs = savedAtEpochMs,
        label = label
    )
}

@Entity(tableName = "saved_cities")
data class SavedCityEntity(
    @PrimaryKey val cityId: String,
    val sortOrder: Int,
    val isHome: Boolean,
    val isFavorite: Boolean,
    val styleOverride: String? = null
)

@Entity(tableName = "notifications")
data class NotificationEntity(
    @PrimaryKey val id: Long,
    val title: String,
    val message: String,
    val timeLabel: String,
    val unread: Boolean,
    val categoryName: String,
    val targetRouteName: String,
    val createdAtEpochMs: Long
) {
    fun toDomain(): NotificationItem = NotificationItem(
        id = id,
        title = title,
        message = message,
        timeLabel = timeLabel,
        unread = unread,
        category = runCatching { NotificationCategory.valueOf(categoryName) }
            .getOrDefault(NotificationCategory.SYSTEM),
        targetRoute = runCatching { AppRoute.valueOf(targetRouteName) }
            .getOrDefault(AppRoute.ALARMS)
    )

    companion object {
        fun fromDomain(item: NotificationItem, createdAtEpochMs: Long): NotificationEntity =
            NotificationEntity(
                id = item.id,
                title = item.title,
                message = item.message,
                timeLabel = item.timeLabel,
                unread = item.unread,
                categoryName = item.category.name,
                targetRouteName = item.targetRoute.name,
                createdAtEpochMs = createdAtEpochMs
            )
    }
}

@Entity(tableName = "preferences")
data class PreferenceEntity(
    @PrimaryKey val id: Int = 1,
    val paletteId: String,
    val themeMode: String,
    val dynamicColor: Boolean,
    val screenCornerRadiusDp: Int,
    val cardScale: Float,
    val timeScale: Float,
    val surfaceOpacityPercent: Int,
    val reduceMotion: Boolean,
    val hapticsEnabled: Boolean,
    val clockFormat: String,
    val showSeconds: Boolean,
    val showDate: Boolean,
    val globalClockStyle: String,
    val analogDial: String,
    val smoothSecondHand: Boolean,
    val firstWeekdayMonday: Boolean,
    val showNavLabels: Boolean,
    val homeScreenTab: String = PrimaryTab.ALARMS.name,
    val worldClockDefaultMode: String = WorldMode.COMBINED.name,
    val visibleTabsCsv: String,
    val appOfflineMode: Boolean,
    val dataSaver: Boolean,
    val weatherSourceEnabled: Boolean,
    val calendarOptIn: Boolean,
    val homeAssistantOptIn: Boolean,
    val homeAssistantUrl: String,
    val locationOptIn: Boolean,
    val defaultAlarmSound: String,
    val defaultSnoozeMinutes: Int,
    val defaultAutoStopMinutes: Int,
    val defaultAlarmFade: Boolean,
    val defaultAlarmVibration: Boolean,
    val timerKeepScreenOn: Boolean,
    val timerSoundName: String,
    val showAlarmLabel: Boolean = true,
    val showAlarmRepeatDays: Boolean = true,
    @ColumnInfo(defaultValue = "0") val legacyDemoPolicyVersion: Int = 0
) {
    fun toDomain(): AppPreferences = AppPreferences(
        paletteId = runCatching { ThemePaletteId.valueOf(paletteId) }.getOrDefault(ThemePaletteId.MIDNIGHT_PLUM),
        themeMode = runCatching { ThemeMode.valueOf(themeMode) }.getOrDefault(ThemeMode.DARK),
        dynamicColor = dynamicColor,
        screenCornerRadiusDp = screenCornerRadiusDp,
        cardScale = cardScale,
        timeScale = timeScale,
        surfaceOpacityPercent = surfaceOpacityPercent,
        reduceMotion = reduceMotion,
        hapticsEnabled = hapticsEnabled,
        clockFormat = runCatching { ClockFormat.valueOf(clockFormat) }.getOrDefault(ClockFormat.H12),
        showSeconds = showSeconds,
        showDate = showDate,
        globalClockStyle = runCatching { ClockStyle.valueOf(globalClockStyle) }.getOrDefault(ClockStyle.DIGITAL),
        analogDial = runCatching { AnalogDial.valueOf(analogDial) }.getOrDefault(AnalogDial.CLASSIC),
        smoothSecondHand = smoothSecondHand,
        firstWeekdayMonday = firstWeekdayMonday,
        showNavLabels = showNavLabels,
        homeScreenTab = runCatching { PrimaryTab.valueOf(homeScreenTab) }.getOrDefault(PrimaryTab.ALARMS),
        worldClockDefaultMode = runCatching { WorldMode.valueOf(worldClockDefaultMode) }.getOrDefault(WorldMode.COMBINED),
        visibleTabs = visibleTabsCsv
            .split(',')
            .mapNotNull { name -> runCatching { PrimaryTab.valueOf(name.trim()) }.getOrNull() }
            .toSet()
            .ifEmpty { PrimaryTab.entries.toSet() },
        appOfflineMode = appOfflineMode,
        dataSaver = dataSaver,
        weatherSourceEnabled = weatherSourceEnabled,
        calendarOptIn = calendarOptIn,
        homeAssistantOptIn = homeAssistantOptIn,
        homeAssistantUrl = homeAssistantUrl,
        locationOptIn = locationOptIn,
        defaultAlarmSound = defaultAlarmSound,
        defaultSnoozeMinutes = defaultSnoozeMinutes,
        defaultAutoStopMinutes = defaultAutoStopMinutes,
        defaultAlarmFade = defaultAlarmFade,
        defaultAlarmVibration = defaultAlarmVibration,
        timerKeepScreenOn = timerKeepScreenOn,
        timerSoundName = timerSoundName,
        showAlarmLabel = showAlarmLabel,
        showAlarmRepeatDays = showAlarmRepeatDays
    )

    companion object {
        fun fromDomain(p: AppPreferences): PreferenceEntity = PreferenceEntity(
            id = 1,
            paletteId = p.paletteId.name,
            themeMode = p.themeMode.name,
            dynamicColor = p.dynamicColor,
            screenCornerRadiusDp = p.screenCornerRadiusDp,
            cardScale = p.cardScale,
            timeScale = p.timeScale,
            surfaceOpacityPercent = p.surfaceOpacityPercent,
            reduceMotion = p.reduceMotion,
            hapticsEnabled = p.hapticsEnabled,
            clockFormat = p.clockFormat.name,
            showSeconds = p.showSeconds,
            showDate = p.showDate,
            globalClockStyle = p.globalClockStyle.name,
            analogDial = p.analogDial.name,
            smoothSecondHand = p.smoothSecondHand,
            firstWeekdayMonday = p.firstWeekdayMonday,
            showNavLabels = p.showNavLabels,
            homeScreenTab = p.homeScreenTab.name,
            worldClockDefaultMode = p.worldClockDefaultMode.name,
            visibleTabsCsv = p.visibleTabs.joinToString(",") { it.name },
            appOfflineMode = p.appOfflineMode,
            dataSaver = p.dataSaver,
            weatherSourceEnabled = p.weatherSourceEnabled,
            calendarOptIn = p.calendarOptIn,
            homeAssistantOptIn = p.homeAssistantOptIn,
            homeAssistantUrl = p.homeAssistantUrl,
            locationOptIn = p.locationOptIn,
            defaultAlarmSound = p.defaultAlarmSound,
            defaultSnoozeMinutes = p.defaultSnoozeMinutes,
            defaultAutoStopMinutes = p.defaultAutoStopMinutes,
            defaultAlarmFade = p.defaultAlarmFade,
            defaultAlarmVibration = p.defaultAlarmVibration,
            timerKeepScreenOn = p.timerKeepScreenOn,
            timerSoundName = p.timerSoundName,
            showAlarmLabel = p.showAlarmLabel,
            showAlarmRepeatDays = p.showAlarmRepeatDays
        )
    }
}
