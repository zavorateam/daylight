package com.example.platform

import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

internal fun canPostTimerNotification(context: Context, notificationManager: NotificationManager?): Boolean {
    if (notificationManager == null) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val permissionGranted = try {
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } catch (_: RuntimeException) {
            false
        }
        if (!permissionGranted) return false
    }
    if (!runCatching { notificationManager.areNotificationsEnabled() }.getOrDefault(false)) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = runCatching {
            notificationManager.getNotificationChannel(NotificationChannels.CHANNEL_TIMERS)
        }.getOrNull() ?: return false
        if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    }
    return true
}
