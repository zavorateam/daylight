package com.example.data

import com.example.R
import com.example.domain.CityItem
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WidgetInstanceConfig
import com.example.domain.WidgetSize
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND

/** Static reference catalogs and editor options. Never seeds user-owned observations. */
object AppReferenceData {

    val weekdayResIds: List<Pair<Int, Int>> = listOf(
        1 to R.string.day_mon,
        2 to R.string.day_tue,
        3 to R.string.day_wed,
        4 to R.string.day_thu,
        5 to R.string.day_fri,
        6 to R.string.day_sat,
        7 to R.string.day_sun
    )

    val soundOptions: List<String> = listOf(SYSTEM_DEFAULT_ALARM_SOUND)

    val snoozeOptions: List<Int> = listOf(5, 8, 10, 15, 20)

    val autoStopOptions: List<Int> = listOf(5, 10, 15, 30, 60)

    val timerPresetsSeconds: List<Int> = listOf(60, 180, 300, 600)

    /** Available widget-family catalog, not installed instances or seeded user data. */
    val widgetFamilies: List<WidgetInstanceConfig> = listOf(
        WidgetInstanceConfig("w-earth", WidgetFamily.EARTH, "Earth · Day/Night", WidgetSize.LARGE, ClockStyle.HYBRID),
        WidgetInstanceConfig("w-timeline", WidgetFamily.DAY_TIMELINE, "Day Timeline", WidgetSize.LARGE, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-world", WidgetFamily.WORLD, "World Clock", WidgetSize.MEDIUM, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-alarm", WidgetFamily.ALARM, "Alarm", WidgetSize.MEDIUM, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-timer", WidgetFamily.TIMER, "Timer", WidgetSize.SMALL, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-sw", WidgetFamily.STOPWATCH, "Stopwatch", WidgetSize.SMALL, ClockStyle.DIGITAL),
        WidgetInstanceConfig("w-wake", WidgetFamily.WAKE, "Daylight Wake-up", WidgetSize.LARGE, ClockStyle.HYBRID)
    )

    val cityCatalog: List<CityItem> get() = WorldCityCatalog.allCities

}
