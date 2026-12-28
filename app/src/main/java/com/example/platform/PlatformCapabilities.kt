package com.example.platform

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.domain.PlatformDeliveryStatus

object PlatformCapabilities {

    fun inspect(context: Context): PlatformDeliveryStatus {
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val runtimeGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val appNotificationsEnabled = notifManager?.areNotificationsEnabled() ?: true
        val notificationsGranted = runtimeGranted && appNotificationsEnabled

        val alarmChannel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notifManager?.getNotificationChannel(NotificationChannels.CHANNEL_ALARMS)
        } else {
            null
        }
        val alarmChannelBlocked = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && alarmChannel != null) {
            alarmChannel.importance == NotificationManager.IMPORTANCE_NONE
        } else {
            false
        }
        val alarmChannelLowImportance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && alarmChannel != null) {
            alarmChannel.importance in NotificationManager.IMPORTANCE_MIN..NotificationManager.IMPORTANCE_LOW
        } else {
            false
        }

        val fullScreenIntentAllowed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            notifManager?.canUseFullScreenIntent() == true
        } else {
            true
        }

        val sdkSupportsExact = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val exactAllowed = if (sdkSupportsExact) {
            val am = context.getSystemService(AlarmManager::class.java)
            am?.canScheduleExactAlarms() == true
        } else {
            true
        }

        return PlatformDeliveryStatus(
            notificationsGranted = notificationsGranted,
            needsNotificationPermissionRequest = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !runtimeGranted,
            exactAlarmsAllowed = exactAllowed,
            sdkSupportsExactAlarmSetting = sdkSupportsExact,
            fullScreenIntentAllowed = fullScreenIntentAllowed,
            alarmChannelBlocked = alarmChannelBlocked,
            alarmChannelLowImportance = alarmChannelLowImportance
        )
    }

    fun exactAlarmSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun appNotificationSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    /** Opens the app's alarm channel settings, falling back to app-wide notification settings. */
    fun alarmChannelSettingsIntent(context: Context): Intent {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return appNotificationSettingsIntent(context)
        }
        return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, NotificationChannels.CHANNEL_ALARMS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openAlarmChannelSettings(context: Context): Boolean {
        val channelIntent = alarmChannelSettingsIntent(context)
        return try {
            context.startActivity(channelIntent)
            true
        } catch (_: ActivityNotFoundException) {
            if (channelIntent.action == Settings.ACTION_APP_NOTIFICATION_SETTINGS ||
                channelIntent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            ) {
                false
            } else {
                runCatching { context.startActivity(appNotificationSettingsIntent(context)) }.isSuccess
            }
        } catch (_: SecurityException) {
            if (channelIntent.action == Settings.ACTION_APP_NOTIFICATION_SETTINGS ||
                channelIntent.action == Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            ) {
                false
            } else {
                runCatching { context.startActivity(appNotificationSettingsIntent(context)) }.isSuccess
            }
        }
    }

    fun openFullScreenIntentSettings(context: Context): Boolean {
        val intent = fullScreenIntentSettingsIntent(context) ?: appNotificationSettingsIntent(context)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            runCatching { context.startActivity(appNotificationSettingsIntent(context)) }.isSuccess
        } catch (_: SecurityException) {
            runCatching { context.startActivity(appNotificationSettingsIntent(context)) }.isSuccess
        }
    }

    fun fullScreenIntentSettingsIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
