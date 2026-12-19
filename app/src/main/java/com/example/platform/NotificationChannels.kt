package com.example.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import com.example.R

object NotificationChannels {
    const val CHANNEL_ALARMS = "daylight_alarms"
    const val CHANNEL_TIMERS = "daylight_timers"
    const val CHANNEL_EVENTS = "daylight_events"

    const val ALARM_NOTIFICATION_BASE_ID = 41000
    const val TIMER_NOTIFICATION_BASE_ID = 51000

    fun ensureCreated(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val locContext = AppLocaleManager.localizedContext(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val alarmAudio = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val alarmsChannel = NotificationChannel(
            CHANNEL_ALARMS,
            locContext.getString(R.string.notif_channel_alarms),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = locContext.getString(R.string.notif_channel_alarms_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 500, 300, 500)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(alarmSound, alarmAudio)
            setBypassDnd(true)
        }

        val timersChannel = NotificationChannel(
            CHANNEL_TIMERS,
            locContext.getString(R.string.notif_channel_timers),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = locContext.getString(R.string.notif_channel_timers_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 350, 200, 350)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(alarmSound, alarmAudio)
        }

        val eventsChannel = NotificationChannel(
            CHANNEL_EVENTS,
            locContext.getString(R.string.notif_channel_events),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = locContext.getString(R.string.notif_channel_events_desc)
        }

        manager.createNotificationChannels(listOf(alarmsChannel, timersChannel, eventsChannel))
    }
}
