package com.example.feature.update

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal object UpdateBackgroundChecks {
    const val ACTION_CHECK_UPDATES = "com.example.action.CHECK_APP_UPDATES"
    private const val REQUEST_CODE = 7022
    internal const val WEEKLY_INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L
    private const val PREFERENCES = "app_updates"
    private const val KEY_NEXT_CHECK_ELAPSED = "background_next_check_elapsed"

    fun ensureScheduledForAppLaunch(context: Context, forceReschedule: Boolean = false) {
        val appContext = context.applicationContext
        runCatching {
            if (UpdateRepository(appContext).distributionChannel() == UpdateDistributionChannel.GITHUB_SIDELOAD) {
                ensureScheduled(appContext, forceReschedule)
            } else {
                cancel(appContext)
            }
        }
    }

    fun ensureScheduled(context: Context, forceReschedule: Boolean = false) {
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val preferences = appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val existing = pendingIntent(appContext, create = false)
        val nextCheck = runCatching { preferences.getLong(KEY_NEXT_CHECK_ELAPSED, 0L) }.getOrDefault(0L)
        if (!forceReschedule && existing != null && nextCheck > now) return

        val operation = existing ?: pendingIntent(appContext, create = true) ?: return
        val triggerAt = now + WEEKLY_INTERVAL_MS
        manager.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            triggerAt,
            operation
        )
        preferences.edit().putLong(KEY_NEXT_CHECK_ELAPSED, triggerAt).apply()
    }

    fun cancel(context: Context) {
        val appContext = context.applicationContext
        val operation = pendingIntent(appContext, create = false)
        if (operation != null) {
            appContext.getSystemService(AlarmManager::class.java)?.cancel(operation)
            operation.cancel()
        }
        appContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().remove(KEY_NEXT_CHECK_ELAPSED).apply()
    }

    private fun pendingIntent(context: Context, create: Boolean): PendingIntent? = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, UpdateCheckReceiver::class.java).setAction(ACTION_CHECK_UPDATES),
        PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
    )
}

internal class UpdateCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching {
                val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val installedVersionCode = if (Build.VERSION.SDK_INT >= 28) {
                    packageInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION") packageInfo.versionCode.toLong()
                }
                UpdateInstallationStateStore.confirmPackageReplaced(context.applicationContext, installedVersionCode)
            }
            UpdateBackgroundChecks.ensureScheduledForAppLaunch(context.applicationContext, forceReschedule = true)
            return
        }
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            UpdateBackgroundChecks.ensureScheduledForAppLaunch(context.applicationContext, forceReschedule = true)
            return
        }
        if (intent?.action != UpdateBackgroundChecks.ACTION_CHECK_UPDATES) return
        if (UpdateRepository(context.applicationContext).distributionChannel() == UpdateDistributionChannel.GOOGLE_PLAY) {
            UpdateBackgroundChecks.cancel(context.applicationContext)
            return
        }
        runCatching { UpdateBackgroundChecks.ensureScheduled(context.applicationContext) }
        val pending = goAsync()
        try {
            executor.execute {
                try {
                    UpdateRepository(context.applicationContext).check()
                } finally {
                    pending.finish()
                }
            }
        } catch (_: RuntimeException) {
            pending.finish()
        }
    }

    companion object {
        // At most one check runs and one waits; repeated broadcasts cannot grow an unbounded queue.
        private val executor = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(1),
            { task -> Thread(task, "daylight-update-check").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy()
        )
    }
}
