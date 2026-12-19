package com.example.data

import android.content.Context
import com.example.R
import com.example.domain.AlarmItem
import com.example.domain.AppRoute
import com.example.domain.CityItem
import com.example.domain.ClockStyle
import com.example.domain.NotificationCategory
import com.example.domain.NotificationItem
import com.example.domain.SleepSession
import com.example.domain.TimerHistoryItem
import com.example.domain.TimerItem
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize

/**
 * Synthetic defaults & localized initial Room seed builder.
 * No network, Calendar Provider, health/PSG sensors, or Home Assistant connections.
 */
object SyntheticRepositories {

    data class LocalizedSeedData(
        val alarms: List<AlarmItem>,
        val timers: List<TimerItem>,
        val timerHistory: List<TimerHistoryItem>,
        val notifications: List<NotificationItem>
    )

    val weekdayResIds: List<Pair<Int, Int>> = listOf(
        1 to R.string.day_mon,
        2 to R.string.day_tue,
        3 to R.string.day_wed,
        4 to R.string.day_thu,
        5 to R.string.day_fri,
        6 to R.string.day_sat,
        7 to R.string.day_sun
    )

    val soundOptions: List<String> = listOf(
        "Aurora",
        "Soft rise",
        "Morning glass",
        "Sunrise",
        "Nocturne Bell"
    )

    val snoozeOptions: List<Int> = listOf(5, 8, 10, 15, 20)

    val autoStopOptions: List<Int> = listOf(5, 10, 15, 30, 60)

    val timerPresetsSeconds: List<Int> = listOf(60, 180, 300, 600)

    val cityCatalog: List<CityItem> get() = WorldCityCatalog.allCities

    val defaultSavedCityIds: List<String> = listOf(
        "moscow", "london", "new-york", "tokyo", "sydney"
    )

    val defaultAlarms: List<AlarmItem> = listOf(
        AlarmItem(
            id = 1L,
            hour24 = 10,
            minute = 30,
            label = "Weekdays",
            repeatDays = setOf(1, 2, 3, 4, 5),
            enabled = true,
            soundName = "Aurora",
            volume = 72,
            fadeIn = true,
            vibration = true,
            snoozeMinutes = 8,
            autoStopMinutes = 15,
            smartWake = false
        ),
        AlarmItem(
            id = 2L,
            hour24 = 7,
            minute = 20,
            label = "Weekend",
            repeatDays = setOf(6, 7),
            enabled = false,
            soundName = "Soft rise",
            volume = 62,
            fadeIn = true,
            vibration = true,
            snoozeMinutes = 10,
            autoStopMinutes = 15,
            smartWake = false
        ),
        AlarmItem(
            id = 3L,
            hour24 = 8,
            minute = 30,
            label = "Unrushed",
            repeatDays = emptySet(),
            enabled = false,
            soundName = "Morning glass",
            volume = 58,
            fadeIn = false,
            vibration = false,
            snoozeMinutes = 10,
            autoStopMinutes = 10,
            smartWake = false
        ),
        AlarmItem(
            id = 4L,
            hour24 = 7,
            minute = 0,
            label = "Daylight Wake-up",
            repeatDays = setOf(1, 3, 5),
            enabled = false,
            soundName = "Sunrise",
            volume = 68,
            fadeIn = true,
            vibration = true,
            snoozeMinutes = 5,
            autoStopMinutes = 15,
            smartWake = true
        )
    )

    val defaultTimers: List<TimerItem> = listOf(
        TimerItem(id = 1L, name = "Tea", totalSeconds = 300, remainingSeconds = 184, running = false),
        TimerItem(id = 2L, name = "Break", totalSeconds = 900, remainingSeconds = 624, running = false)
    )

    val defaultTimerHistory: List<TimerHistoryItem> = listOf(
        TimerHistoryItem(id = 101L, name = "Pomodoro", totalSeconds = 1500, completedLabel = "Yesterday · 16:40"),
        TimerHistoryItem(id = 102L, name = "Tea", totalSeconds = 300, completedLabel = "Yesterday · 09:12")
    )

    val defaultWidgets: List<WidgetInstanceConfig> = listOf(
        WidgetInstanceConfig("w-world", WidgetFamily.WORLD, "World Clock", WidgetSize.MEDIUM, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-alarm", WidgetFamily.ALARM, "Alarm", WidgetSize.MEDIUM, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-timer", WidgetFamily.TIMER, "Timer", WidgetSize.SMALL, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-sw", WidgetFamily.STOPWATCH, "Stopwatch", WidgetSize.SMALL, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-wake", WidgetFamily.WAKE, "Daylight Wake-up", WidgetSize.LARGE, ClockStyle.HYBRID)
    )

    val defaultNotifications: List<NotificationItem> = listOf(
        NotificationItem(
            id = 1L,
            title = "Wake-up: provisional",
            message = "No PSG calibration or melanopic EDI (< 80%)",
            timeLabel = "Today · 07:42",
            unread = true,
            category = NotificationCategory.WAKE,
            targetRoute = AppRoute.WAKE
        ),
        NotificationItem(
            id = 2L,
            title = "Alarm enabled",
            message = "Weekdays · 10:30 AM (demo)",
            timeLabel = "Today · 07:35",
            unread = true,
            category = NotificationCategory.ALARM,
            targetRoute = AppRoute.ALARMS
        ),
        NotificationItem(
            id = 3L,
            title = "Weather updated",
            message = "Demo data · 06:00",
            timeLabel = "Today · 06:01",
            unread = false,
            category = NotificationCategory.WEATHER,
            targetRoute = AppRoute.SETTINGS
        )
    )

    val demoSleepSessions: List<SleepSession> = listOf(
        SleepSession("s7", "18 Dec", "23:12", "06:48", "7h 36m", 0.78f, "Sun", "Demo · Est."),
        SleepSession("s6", "17 Dec", "22:55", "06:30", "7h 35m", 0.82f, "Sat", "Demo · Est."),
        SleepSession("s5", "16 Dec", "23:40", "07:05", "7h 25m", 0.70f, "Fri", "Demo · Est."),
        SleepSession("s4", "15 Dec", "23:05", "06:40", "7h 35m", 0.76f, "Thu", "Demo · Est."),
        SleepSession("s3", "14 Dec", "23:22", "06:44", "7h 22m", 0.74f, "Wed", "Demo · Est."),
        SleepSession("s2", "13 Dec", "23:10", "06:45", "7h 35m", 0.75f, "Tue", "Demo · Est."),
        SleepSession("s1", "12 Dec", "22:58", "06:36", "7h 38m", 0.76f, "Mon", "Demo · Est.")
    )

    fun localizedSeedData(context: Context): LocalizedSeedData {
        val weekdaysLabel = context.getString(R.string.alarm_repeat_weekdays)
        val weekendLabel = context.getString(R.string.alarm_repeat_weekends)
        val unrushedLabel = context.getString(R.string.seed_alarm_unrushed)
        val teaLabel = context.getString(R.string.seed_timer_tea)
        val breakLabel = context.getString(R.string.seed_timer_break)
        val pomodoroLabel = context.getString(R.string.seed_timer_pomodoro)

        return LocalizedSeedData(
            alarms = listOf(
                defaultAlarms[0].copy(label = weekdaysLabel),
                defaultAlarms[1].copy(label = weekendLabel),
                defaultAlarms[2].copy(label = unrushedLabel),
                defaultAlarms[3]
            ),
            timers = listOf(
                defaultTimers[0].copy(name = teaLabel),
                defaultTimers[1].copy(name = breakLabel)
            ),
            timerHistory = listOf(
                defaultTimerHistory[0].copy(
                    name = pomodoroLabel,
                    completedLabel = context.getString(R.string.seed_yesterday_time, "16:40")
                ),
                defaultTimerHistory[1].copy(
                    name = teaLabel,
                    completedLabel = context.getString(R.string.seed_yesterday_time, "09:12")
                )
            ),
            notifications = listOf(
                defaultNotifications[0].copy(
                    title = context.getString(R.string.seed_notif_wake_title),
                    message = context.getString(R.string.seed_notif_wake_msg),
                    timeLabel = context.getString(R.string.seed_today_time, "07:42")
                ),
                defaultNotifications[1].copy(
                    title = context.getString(R.string.seed_notif_alarm_title),
                    message = context.getString(R.string.seed_notif_alarm_msg, weekdaysLabel),
                    timeLabel = context.getString(R.string.seed_today_time, "07:35")
                ),
                defaultNotifications[2].copy(
                    title = context.getString(R.string.seed_notif_weather_title),
                    message = context.getString(R.string.seed_notif_weather_msg),
                    timeLabel = context.getString(R.string.seed_today_time, "06:01")
                )
            )
        )
    }
}
