package com.example.feature.update

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.util.concurrent.Executors

internal object UpdateBackgroundChecks {
    const val ACTION_CHECK_UPDATES = "com.example.action.CHECK_APP_UPDATES"
    private const val REQUEST_CODE = 7022
    private const val INTERVAL_MS = 7L * 24L * 60L * 60L * 1000L

    fun ensureScheduled(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = pendingIntent(context)
        manager.setAndAllowWhileIdle(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + INTERVAL_MS,
            pendingIntent
        )
    }

    fun cancel(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        manager.cancel(pendingIntent(context))
    }

    private fun pendingIntent(context: Context) = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, UpdateCheckReceiver::class.java).setAction(ACTION_CHECK_UPDATES),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

internal class UpdateCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED || intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            runCatching {
                if (UpdateRepository(context.applicationContext).distributionChannel() == UpdateDistributionChannel.GITHUB_SIDELOAD) {
                    UpdateBackgroundChecks.ensureScheduled(context.applicationContext)
                } else {
                    UpdateBackgroundChecks.cancel(context.applicationContext)
                }
            }
            return
        }
        if (intent?.action != UpdateBackgroundChecks.ACTION_CHECK_UPDATES) return
        if (UpdateRepository(context.applicationContext).distributionChannel() == UpdateDistributionChannel.GOOGLE_PLAY) {
            UpdateBackgroundChecks.cancel(context.applicationContext)
            return
        }
        runCatching { UpdateBackgroundChecks.ensureScheduled(context.applicationContext) }
        val pending = goAsync()
        executor.execute {
            try {
                UpdateRepository(context.applicationContext).check()
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor()
    }
}
