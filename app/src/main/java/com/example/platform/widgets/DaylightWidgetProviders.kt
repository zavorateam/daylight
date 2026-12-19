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
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R
import com.example.domain.AppRoute
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.platform.AppLocaleManager
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.sin

const val EXTRA_OPEN_ROUTE = "com.example.extra.OPEN_ROUTE"

object WidgetUpdateCoordinator {

    fun refreshAll(context: Context) {
        val appCtx = context.applicationContext
        val mgr = AppWidgetManager.getInstance(appCtx)
        updateFamily(appCtx, mgr, WorldClockWidgetProvider::class.java) { ctx, id ->
            WorldClockWidgetProvider.buildRemoteViews(ctx, id)
        }
        updateFamily(appCtx, mgr, AlarmWidgetProvider::class.java) { ctx, id ->
            AlarmWidgetProvider.buildRemoteViews(ctx, id)
        }
        updateFamily(appCtx, mgr, TimerWidgetProvider::class.java) { ctx, id ->
            TimerWidgetProvider.buildRemoteViews(ctx, id)
        }
        updateFamily(appCtx, mgr, StopwatchWidgetProvider::class.java) { ctx, id ->
            StopwatchWidgetProvider.buildRemoteViews(ctx, id)
        }
        updateFamily(appCtx, mgr, WakeWidgetProvider::class.java) { ctx, id ->
            WakeWidgetProvider.buildRemoteViews(ctx, id)
        }
    }

    private fun updateFamily(
        context: Context,
        mgr: AppWidgetManager,
        cls: Class<out AppWidgetProvider>,
        builder: (Context, Int) -> RemoteViews
    ) {
        val ids = mgr.getAppWidgetIds(ComponentName(context, cls))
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

    internal fun renderAnalogDialBitmap(zoneId: String, sizePx: Int = 128): Bitmap {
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
            color = Color.rgb(255, 138, 128)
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

class WorldClockWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            appWidgetManager.updateAppWidget(id, buildRemoteViews(context, id))
        }
    }

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val style = store.getFamilyStyle(WidgetFamily.WORLD)
            val showSub = store.isSecondaryVisible(WidgetFamily.WORLD)

            val views = RemoteViews(context.packageName, R.layout.widget_world_clock)
            views.setTextViewText(R.id.widget_world_city, snap.homeCityName)
            views.setString(R.id.widget_world_clock, "setTimeZone", snap.homeZoneId)
            views.setTextViewText(R.id.widget_world_subtitle, snap.homeOffsetLabel)
            views.setViewVisibility(R.id.widget_world_subtitle, if (showSub) View.VISIBLE else View.GONE)

            when (style) {
                ClockStyle.ANALOG -> {
                    views.setViewVisibility(R.id.widget_world_clock, View.GONE)
                    views.setViewVisibility(R.id.widget_world_dial, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widget_world_dial,
                        WidgetUpdateCoordinator.renderAnalogDialBitmap(snap.homeZoneId)
                    )
                }
                ClockStyle.HYBRID -> {
                    views.setViewVisibility(R.id.widget_world_clock, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_world_dial, View.VISIBLE)
                    views.setImageViewBitmap(
                        R.id.widget_world_dial,
                        WidgetUpdateCoordinator.renderAnalogDialBitmap(snap.homeZoneId)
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

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val showSub = store.isSecondaryVisible(WidgetFamily.ALARM)

            val views = RemoteViews(context.packageName, R.layout.widget_alarm)
            val hasAlarm = snap.nextAlarmEnabled && !snap.nextAlarmTime.isNullOrBlank()
            views.setInt(
                R.id.widget_root,
                "setBackgroundResource",
                if (hasAlarm) R.drawable.widget_bg_coral else R.drawable.widget_bg_plum
            )
            val fg = if (hasAlarm) Color.parseColor("#FF1A1014") else Color.parseColor("#FFF5EFF7")
            val mutedFg = if (hasAlarm) Color.parseColor("#B81A1014") else Color.parseColor("#B8B8A9C9")
            views.setTextColor(R.id.widget_alarm_label, mutedFg)
            views.setTextColor(R.id.widget_alarm_time, fg)
            views.setTextColor(R.id.widget_alarm_status, mutedFg)

            views.setTextViewText(
                R.id.widget_alarm_label,
                snap.nextAlarmLabel ?: locCtx.getString(R.string.nav_alarms)
            )
            views.setTextViewText(
                R.id.widget_alarm_time,
                if (hasAlarm) snap.nextAlarmTime else "--:--"
            )
            views.setTextViewText(
                R.id.widget_alarm_status,
                locCtx.getString(if (hasAlarm) R.string.alarm_enabled else R.string.alarm_empty)
            )
            views.setViewVisibility(R.id.widget_alarm_status, if (showSub) View.VISIBLE else View.GONE)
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

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val showSub = store.isSecondaryVisible(WidgetFamily.TIMER)

            val views = RemoteViews(context.packageName, R.layout.widget_timer)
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
                views.setTextViewText(R.id.widget_timer_state, locCtx.getString(R.string.widget_state_paused))
            }
            views.setViewVisibility(R.id.widget_timer_state, if (showSub) View.VISIBLE else View.GONE)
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

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val showSub = store.isSecondaryVisible(WidgetFamily.STOPWATCH)

            val views = RemoteViews(context.packageName, R.layout.widget_stopwatch)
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
            views.setViewVisibility(R.id.widget_sw_meta, if (showSub) View.VISIBLE else View.GONE)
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

    companion object {
        fun buildRemoteViews(context: Context, widgetId: Int): RemoteViews {
            val locCtx = AppLocaleManager.localizedContext(context)
            val store = WidgetStateStore(context)
            val snap = store.loadSnapshot()
            val showSub = store.isSecondaryVisible(WidgetFamily.WAKE)

            val views = RemoteViews(context.packageName, R.layout.widget_wake)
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
                if (showSub && localizedStatus.isNotBlank()) View.VISIBLE else View.GONE
            )
            views.setOnClickPendingIntent(
                R.id.widget_root,
                WidgetUpdateCoordinator.launchRoutePendingIntent(locCtx, AppRoute.WAKE, 4401 + widgetId)
            )
            return views
        }
    }
}
