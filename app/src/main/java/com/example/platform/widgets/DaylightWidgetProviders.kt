package com.example.platform.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.domain.AppRoute
import com.example.domain.ClockStyle
import com.example.domain.SolarEventsCalculator
import com.example.domain.SolarState
import com.example.domain.WidgetFamily
import com.example.platform.AppLocaleManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sin

const val EXTRA_OPEN_ROUTE = "com.example.extra.OPEN_ROUTE"

data class InstalledWidgetInstance(
    val appWidgetId: Int,
    val family: WidgetFamily
)

object WidgetUpdateCoordinator {

    private val providers: List<Pair<WidgetFamily, Class<out AppWidgetProvider>>> = listOf(
        WidgetFamily.EARTH to EarthWidgetProvider::class.java,
        WidgetFamily.DAY_TIMELINE to DayTimelineWidgetProvider::class.java,
        WidgetFamily.WORLD to WorldClockWidgetProvider::class.java,
        WidgetFamily.ALARM to AlarmWidgetProvider::class.java,
        WidgetFamily.TIMER to TimerWidgetProvider::class.java,
        WidgetFamily.STOPWATCH to StopwatchWidgetProvider::class.java,
        WidgetFamily.WAKE to WakeWidgetProvider::class.java
    )

    fun refreshAll(context: Context) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return
        providers.forEach { (family, cls) ->
            updateFamily(appCtx, mgr, cls) { ctx, id ->
                buildRemoteViewsForFamily(ctx, family, id)
            }
        }
    }

    fun refreshInstance(context: Context, family: WidgetFamily, appWidgetId: Int) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return
        mgr.updateAppWidget(appWidgetId, buildRemoteViewsForFamily(appCtx, family, appWidgetId))
    }

    fun listInstalledInstances(context: Context): List<InstalledWidgetInstance> {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return emptyList()
        return providers.flatMap { (family, cls) ->
            runCatching { mgr.getAppWidgetIds(ComponentName(appCtx, cls)) }
                .getOrDefault(IntArray(0))
                .map { id -> InstalledWidgetInstance(id, family) }
        }
    }

    fun canRequestPin(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val mgr = AppWidgetManager.getInstance(context.applicationContext) ?: return false
        return mgr.isRequestPinAppWidgetSupported
    }

    fun requestPin(context: Context, family: WidgetFamily): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx) ?: return false
        if (!mgr.isRequestPinAppWidgetSupported) return false
        val cls = providers.firstOrNull { it.first == family }?.second ?: return false
        return runCatching {
            mgr.requestPinAppWidget(ComponentName(appCtx, cls), null, null)
        }.getOrDefault(false)
    }

    fun buildRemoteViewsForFamily(context: Context, family: WidgetFamily, widgetId: Int): RemoteViews {
        return when (family) {
            WidgetFamily.EARTH -> EarthWidgetProvider.buildRemoteViews(context, widgetId)
            WidgetFamily.DAY_TIMELINE -> DayTimelineWidgetProvider.buildRemoteViews(context, widgetId)
            WidgetFamily.WORLD -> WorldClockWidgetProvider.buildRemoteViews(context, widgetId)
            WidgetFamily.ALARM -> AlarmWidgetProvider.buildRemoteViews(context, widgetId)
            WidgetFamily.TIMER -> TimerWidgetProvider.buildRemoteViews(context, widgetId)
            WidgetFamily.STOPWATCH -> StopwatchWidgetProvider.buildRemoteViews(context, widgetId)
            WidgetFamily.WAKE -> WakeWidgetProvider.buildRemoteViews(context, widgetId)
        }
    }

    private fun updateFamily(
        context: Context,
        mgr: AppWidgetManager,
        cls: Class<out AppWidgetProvider>,
        builder: (Context, Int) -> RemoteViews
    ) {
        val ids = runCatching { mgr.getAppWidgetIds(ComponentName(context, cls)) }.getOrDefault(IntArray(0))
        if (ids.isEmpty()) return
        ids.forEach { id ->
            mgr.updateAppWidget(id, builder(context, id))
        }
    }

    internal fun launchRoutePendingIntent(context: Context, route: AppRoute, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_ROUTE, route.name)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getActivity(context, requestCode, intent, flags)
    }

    internal fun readMinWidthDp(context: Context, widgetId: Int, fallbackDp: Int = 220): Int {
        val mgr = AppWidgetManager.getInstance(context) ?: return fallbackDp
        val opts = runCatching { mgr.getAppWidgetOptions(widgetId) }.getOrNull() ?: return fallbackDp
        val w = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        return if (w > 0) w else fallbackDp
    }

    internal fun readMinHeightDp(context: Context, widgetId: Int, fallbackDp: Int = 110): Int {
        val mgr = AppWidgetManager.getInstance(context) ?: return fallbackDp
        val opts = runCatching { mgr.getAppWidgetOptions(widgetId) }.getOrNull() ?: return fallbackDp
        val h = opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        return if (h > 0) h else fallbackDp
    }

    internal fun renderAnalogDialBitmap(zoneId: String, sizePx: Int = 128, accentColor: Int = Color.rgb(255, 130, 150)): Bitmap {
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val r = sizePx * 0.45f

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(65, 255, 255, 255)
            style = Paint.Style.FILL
        }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 234, 247, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawCircle(cx, cy, r, bg)
        canvas.drawCircle(cx, cy, r, ring)

        val cal = Calendar.getInstance(TimeZone.getTimeZone(zoneId))
        val hour = cal.get(Calendar.HOUR)
        val minute = cal.get(Calendar.MINUTE)
        val hourAngle = Math.toRadians(((hour + minute / 60f) * 30f - 90f).toDouble())
        val minAngle = Math.toRadians((minute * 6f - 90f).toDouble())

        val hourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 5f
            strokeCap = Paint.Cap.ROUND
        }
        val minPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            strokeWidth = 3.5f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(
            cx,
            cy,
            (cx + cos(hourAngle) * r * 0.52).toFloat(),
            (cy + sin(hourAngle) * r * 0.52).toFloat(),
            hourPaint
        )
        canvas.drawLine(
            cx,
            cy,
            (cx + cos(minAngle) * r * 0.76).toFloat(),
            (cy + sin(minAngle) * r * 0.76).toFloat(),
            minPaint
        )
        return bmp
    }
}

class EarthWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        internal fun solarStatusText(context: Context, state: SolarState): String = when (state) {
            SolarState.DAWN -> context.getString(R.string.widget_solar_dawn)
            SolarState.DAY, SolarState.POLAR_DAY -> context.getString(R.string.widget_solar_day)
            SolarState.DUSK -> context.getString(R.string.widget_solar_dusk)
            SolarState.NIGHT, SolarState.POLAR_NIGHT -> context.getString(R.string.widget_solar_night)
            SolarState.UNAVAILABLE -> context.getString(R.string.widget_earth_title)
        }

        fun buildRemoteViews(
            context: Context,
            widgetId: Int,
            instantMillis: Long = System.currentTimeMillis()
        ): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val rich = store.loadRichContext()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.EARTH)
            val pal = WidgetPalettes.resolve(inst.paletteId)
            // One instant and one resolved observer zone drive solar phase, globe, and date.
            val now = instantMillis
            val zoneId = resolveWidgetObserverZone(snap, rich)
            val minW = WidgetUpdateCoordinator.readMinWidthDp(context, widgetId, 240)
            val earthSizePx = when {
                minW >= 320 -> 300
                minW >= 220 -> 240
                else -> 168
            }

            val solar = SolarEventsCalculator.compute(
                instantMillis = now,
                latitudeDeg = rich.observerLat,
                longitudeDeg = rich.observerLon,
                zoneId = zoneId,
                locationConfirmed = rich.observerLocationConfirmed
            )
            val bitmap = EarthWidgetBitmapRenderer.render(
                context = context,
                instantMillis = now,
                observerLatDeg = if (rich.observerLocationConfirmed) rich.observerLat else null,
                observerLonDeg = if (rich.observerLocationConfirmed) rich.observerLon else null,
                palette = pal,
                sizePx = earthSizePx
            )

            val views = RemoteViews(context.packageName, R.layout.widget_earth)
            views.setInt(R.id.widget_root, "setBackgroundResource", pal.backgroundRes)
            views.setImageViewBitmap(R.id.widget_earth_image, bitmap)
            views.setString(R.id.widget_earth_clock, "setTimeZone", zoneId)
            views.setTextColor(R.id.widget_earth_clock, pal.text)
            views.setTextColor(R.id.widget_earth_city, pal.text)
            views.setTextColor(R.id.widget_earth_status, pal.accent)
            views.setTextColor(R.id.widget_earth_date, pal.muted)

            val statusText = solarStatusText(locCtx, solar.state)
            views.setTextViewText(R.id.widget_earth_status, statusText)
            val cityLabel = if (!rich.observerLocationConfirmed && snap.homeZoneUsesSystemDefault) {
                zoneId
            } else {
                rich.locationLabel.ifBlank { snap.homeCityName.ifBlank { zoneId } }
            }
            views.setTextViewText(R.id.widget_earth_city, cityLabel)

            val dateFmt = SimpleDateFormat("EEE, d MMM", Locale.getDefault()).apply {
                timeZone = TimeZone.getTimeZone(zoneId)
            }
            views.setTextViewText(R.id.widget_earth_date, dateFmt.format(Date(now)))
            val showSub = inst.showSecondary && minW >= 180
            views.setViewVisibility(R.id.widget_earth_date, if (showSub) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_earth_city, if (minW >= 150) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.WORLD, 4501 + widgetId)
            )
            return views
        }
    }
}

class DayTimelineWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val rich = store.loadRichContext()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.DAY_TIMELINE)
            val pal = WidgetPalettes.resolve(inst.paletteId)
            val now = System.currentTimeMillis()
            val zoneId = resolveWidgetObserverZone(snap, rich)
            val minW = WidgetUpdateCoordinator.readMinWidthDp(context, widgetId, 280)
            val minH = WidgetUpdateCoordinator.readMinHeightDp(context, widgetId, 110)

            val solar = SolarEventsCalculator.compute(
                instantMillis = now,
                latitudeDeg = rich.observerLat,
                longitudeDeg = rich.observerLon,
                zoneId = zoneId,
                locationConfirmed = rich.observerLocationConfirmed
            )
            val bmpW = when {
                minW >= 340 -> 720
                minW >= 250 -> 580
                else -> 420
            }
            val bmpH = when {
                minH >= 150 -> 190
                else -> 150
            }
            val timelineBmp = DayTimelineWidgetBitmapRenderer.render(
                input = DayTimelineInput(
                    instantMillis = now,
                    zoneId = zoneId,
                    use24Hour = rich.use24Hour,
                    solarEvents = solar,
                    bedMinutesOfDay = if (rich.hasConfirmedSchedule) rich.scheduledBedMinutes else null,
                    wakeMinutesOfDay = if (rich.hasConfirmedSchedule) rich.scheduledWakeMinutes else null,
                    palette = pal,
                    sunriseLabel = locCtx.getString(R.string.widget_marker_sunrise),
                    sunsetLabel = locCtx.getString(R.string.widget_marker_sunset),
                    bedLabel = locCtx.getString(R.string.widget_marker_bed),
                    wakeLabel = locCtx.getString(R.string.widget_marker_wake),
                    unavailableLabel = locCtx.getString(R.string.widget_timeline_need_location),
                    polarDayLabel = locCtx.getString(R.string.widget_solar_polar_day),
                    polarNightLabel = locCtx.getString(R.string.widget_solar_polar_night)
                ),
                widthPx = bmpW,
                heightPx = bmpH
            )

            val views = RemoteViews(context.packageName, R.layout.widget_day_timeline)
            views.setInt(R.id.widget_root, "setBackgroundResource", pal.backgroundRes)
            views.setTextViewText(R.id.widget_timeline_title, locCtx.getString(R.string.widget_timeline_title))
            views.setTextColor(R.id.widget_timeline_title, pal.text)
            views.setTextColor(R.id.widget_timeline_status, pal.accent)
            views.setTextColor(R.id.widget_timeline_footer, pal.muted)
            views.setImageViewBitmap(R.id.widget_timeline_image, timelineBmp)

            val stale = WidgetTimeMath.isSnapshotStale(rich.updatedAtEpochMs, now)
            val statusStr = when {
                !rich.observerLocationConfirmed -> locCtx.getString(R.string.widget_timeline_location_unconfirmed)
                stale -> locCtx.getString(R.string.widget_state_stale)
                solar.state == SolarState.DAWN -> locCtx.getString(R.string.widget_solar_dawn)
                solar.state == SolarState.DAY -> locCtx.getString(R.string.widget_solar_day)
                solar.state == SolarState.DUSK -> locCtx.getString(R.string.widget_solar_dusk)
                solar.state == SolarState.NIGHT -> locCtx.getString(R.string.widget_solar_night)
                solar.state == SolarState.POLAR_DAY -> locCtx.getString(R.string.widget_solar_day)
                solar.state == SolarState.POLAR_NIGHT -> locCtx.getString(R.string.widget_solar_night)
                else -> ""
            }
            views.setTextViewText(R.id.widget_timeline_status, statusStr)

            val footerStr = when {
                !rich.observerLocationConfirmed && !rich.hasConfirmedSchedule ->
                    locCtx.getString(R.string.widget_timeline_empty_hint)
                !rich.hasConfirmedSchedule ->
                    locCtx.getString(R.string.widget_timeline_no_schedule)
                else -> {
                    val city = rich.locationLabel.ifBlank { snap.homeCityName.ifBlank { zoneId } }
                    val dayLen = solar.dayLengthMinutes?.let {
                        val h = it / 60
                        val m = it % 60
                        " · ${h}h ${m}m"
                    }.orEmpty()
                    city + dayLen
                }
            }
            views.setTextViewText(R.id.widget_timeline_footer, footerStr)
            views.setViewVisibility(R.id.widget_timeline_footer, if (inst.showSecondary) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.WAKE, 4601 + widgetId)
            )
            return views
        }
    }
}

class WorldClockWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.WORLD)
            val pal = WidgetPalettes.resolve(inst.paletteId)
            val now = System.currentTimeMillis()
            val homeZoneId = if (snap.homeZoneUsesSystemDefault) TimeZone.getDefault().id else snap.homeZoneId
            val homeCityLabel = if (snap.homeZoneUsesSystemDefault) homeZoneId else snap.homeCityName.ifBlank { homeZoneId }
            val offsetMinutes = TimeZone.getTimeZone(homeZoneId).getOffset(now) / 60_000
            val offsetHours = offsetMinutes / 60.0
            val offsetLabel = if (offsetHours % 1.0 == 0.0) {
                val hours = offsetHours.toInt()
                if (hours >= 0) "UTC+$hours" else "UTC$hours"
            } else {
                val sign = if (offsetHours >= 0) "+" else ""
                String.format(Locale.ROOT, "UTC%s%.1f", sign, offsetHours)
            }

            val views = RemoteViews(context.packageName, R.layout.widget_world_clock)
            views.setInt(R.id.widget_root, "setBackgroundResource", pal.backgroundRes)
            views.setTextColor(R.id.widget_world_city, pal.muted)
            views.setTextColor(R.id.widget_world_clock, pal.text)
            views.setTextColor(R.id.widget_world_subtitle, pal.muted)

            views.setTextViewText(R.id.widget_world_city, homeCityLabel)
            views.setString(R.id.widget_world_clock, "setTimeZone", homeZoneId)
            views.setTextViewText(R.id.widget_world_subtitle, offsetLabel)
            views.setViewVisibility(R.id.widget_world_subtitle, if (inst.showSecondary) View.VISIBLE else View.GONE)

            when (inst.style) {
                ClockStyle.ANALOG -> {
                    views.setViewVisibility(R.id.widget_world_clock, View.GONE)
                    views.setViewVisibility(R.id.widget_world_dial, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widget_world_dial,
                        WidgetUpdateCoordinator.renderAnalogDialBitmap(homeZoneId, accentColor = pal.accent)
                    )
                }
                ClockStyle.HYBRID -> {
                    views.setViewVisibility(R.id.widget_world_clock, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_world_dial, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widget_world_dial,
                        WidgetUpdateCoordinator.renderAnalogDialBitmap(homeZoneId, accentColor = pal.accent)
                    )
                }
                ClockStyle.DIGITAL -> {
                    views.setViewVisibility(R.id.widget_world_clock, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_world_dial, View.GONE)
                }
            }
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.WORLD, 4001 + widgetId)
            )
            return views
        }
    }
}

class AlarmWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.ALARM)
            val pal = WidgetPalettes.resolve(inst.paletteId)

            val views = RemoteViews(context.packageName, R.layout.widget_alarm)
            val hasAlarm = snap.nextAlarmEnabled && !snap.nextAlarmTime.isNullOrBlank()
            val bgRes = if (hasAlarm) pal.backgroundRes else WidgetPalettes.MIDNIGHT_PLUM.backgroundRes
            val activePal = if (hasAlarm) pal else WidgetPalettes.MIDNIGHT_PLUM
            views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)
            views.setTextColor(R.id.widget_alarm_label, activePal.muted)
            views.setTextColor(R.id.widget_alarm_time, activePal.text)
            views.setTextColor(R.id.widget_alarm_status, activePal.muted)

            views.setTextViewText(
                R.id.widget_alarm_label,
                snap.nextAlarmLabel ?: locCtx.getString(R.string.nav_alarms)
            )
            views.setTextViewText(
                R.id.widget_alarm_time,
                if (hasAlarm) snap.nextAlarmTime else locCtx.getString(R.string.widget_no_alarm_short)
            )
            views.setTextViewText(
                R.id.widget_alarm_status,
                locCtx.getString(if (hasAlarm) R.string.alarm_enabled else R.string.alarm_empty)
            )
            views.setViewVisibility(R.id.widget_alarm_status, if (inst.showSecondary) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.ALARMS, 4101 + widgetId)
            )
            return views
        }
    }
}

class TimerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.TIMER)
            val pal = WidgetPalettes.resolve(inst.paletteId)

            val views = RemoteViews(context.packageName, R.layout.widget_timer)
            views.setInt(R.id.widget_root, "setBackgroundResource", pal.backgroundRes)
            views.setTextColor(R.id.widget_timer_label, pal.muted)
            views.setTextColor(R.id.widget_timer_chronometer, pal.text)
            views.setTextColor(R.id.widget_timer_static, pal.text)
            views.setTextColor(R.id.widget_timer_state, pal.muted)

            views.setTextViewText(
                R.id.widget_timer_label,
                snap.timerName ?: locCtx.getString(R.string.nav_timers)
            )
            val deadline = snap.timerDeadlineEpochMs
            if (snap.timerRunning && deadline != null && deadline > System.currentTimeMillis()) {
                val base = WidgetTimeMath.timerChronometerBaseElapsed(
                    deadlineEpochMs = deadline,
                    nowWallEpochMs = System.currentTimeMillis(),
                    nowElapsedRealtimeMs = SystemClock.elapsedRealtime()
                )
                views.setViewVisibility(R.id.widget_timer_chronometer, View.VISIBLE)
                views.setViewVisibility(R.id.widget_timer_static, View.GONE)
                views.setChronometer(R.id.widget_timer_chronometer, base, null, true)
                views.setTextViewText(R.id.widget_timer_state, locCtx.getString(R.string.widget_state_running))
            } else {
                views.setViewVisibility(R.id.widget_timer_chronometer, View.GONE)
                views.setViewVisibility(R.id.widget_timer_static, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_timer_static,
                    WidgetTimeMath.formatDurationSeconds(snap.timerRemainingSec)
                )
                views.setTextViewText(
                    R.id.widget_timer_state,
                    locCtx.getString(
                        if (snap.timerRemainingSec > 0) R.string.widget_state_paused else R.string.widget_state_idle
                    )
                )
            }
            views.setViewVisibility(R.id.widget_timer_state, if (inst.showSecondary) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.TIMERS, 4201 + widgetId)
            )
            return views
        }
    }
}

class StopwatchWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.STOPWATCH)
            val pal = WidgetPalettes.resolve(inst.paletteId)

            val views = RemoteViews(context.packageName, R.layout.widget_stopwatch)
            views.setInt(R.id.widget_root, "setBackgroundResource", pal.backgroundRes)
            views.setTextColor(R.id.widget_sw_label, pal.muted)
            views.setTextColor(R.id.widget_sw_chronometer, pal.text)
            views.setTextColor(R.id.widget_sw_meta, pal.muted)

            views.setTextViewText(R.id.widget_sw_label, locCtx.getString(R.string.nav_stopwatch))
            val base = WidgetTimeMath.stopwatchChronometerBaseElapsed(
                running = snap.stopwatchRunning,
                accumulatedMs = snap.stopwatchAccumulatedMs,
                startElapsedMs = snap.stopwatchStartElapsedMs,
                nowElapsedRealtimeMs = SystemClock.elapsedRealtime()
            )
            views.setChronometer(R.id.widget_sw_chronometer, base, null, snap.stopwatchRunning)
            views.setTextViewText(
                R.id.widget_sw_meta,
                locCtx.getString(R.string.sw_laps_title, snap.stopwatchLapCount)
            )
            views.setViewVisibility(R.id.widget_sw_meta, if (inst.showSecondary) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.STOPWATCH, 4301 + widgetId)
            )
            return views
        }
    }
}

class WakeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        appWidgetManager.updateAppWidget(appWidgetId, buildRemoteViews(context, appWidgetId))
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val store = WidgetStateStore(context)
        appWidgetIds.forEach { store.deleteInstanceConfig(it) }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val inst = store.loadInstanceConfig(widgetId, WidgetFamily.WAKE)
            val pal = WidgetPalettes.resolve(inst.paletteId)

            val views = RemoteViews(context.packageName, R.layout.widget_wake)
            views.setInt(R.id.widget_root, "setBackgroundResource", pal.backgroundRes)
            views.setTextColor(R.id.widget_wake_title, pal.muted)
            views.setTextColor(R.id.widget_wake_time, pal.text)
            views.setTextColor(R.id.widget_wake_window, pal.muted)
            views.setTextColor(R.id.widget_wake_status, pal.accent)

            views.setTextViewText(R.id.widget_wake_title, locCtx.getString(R.string.nav_wake))
            views.setTextViewText(R.id.widget_wake_time, snap.wakeRecommendedTime)
            views.setTextViewText(R.id.widget_wake_window, snap.wakeWindowLabel)
            val localizedStatus = when (snap.wakeStatusLabel) {
                "high_personalization_requires_external_validation" -> locCtx.getString(R.string.wake_status_high)
                "partially_personalized" -> locCtx.getString(R.string.wake_status_partial)
                "provisional_not_personalized" -> locCtx.getString(R.string.wake_status_provisional)
                else -> ""
            }
            views.setTextViewText(R.id.widget_wake_status, localizedStatus)
            views.setViewVisibility(
                R.id.widget_wake_status,
                if (inst.showSecondary && localizedStatus.isNotBlank()) View.VISIBLE else View.GONE
            )
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.WAKE, 4401 + widgetId)
            )
            return views
        }
    }
}
