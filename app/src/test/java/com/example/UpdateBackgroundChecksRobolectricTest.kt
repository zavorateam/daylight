package com.example

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.example.feature.update.UpdateBackgroundChecks
import com.example.feature.update.UpdateCheckReceiver
import com.example.feature.update.UpdateInstallationStateStore
import com.example.feature.update.UpdateNotifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpdateBackgroundChecksRobolectricTest {
    private lateinit var context: Context
    private lateinit var alarmManager: AlarmManager
    private var originalNotificationsEnabled = false

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        alarmManager = context.getSystemService(AlarmManager::class.java)
        UpdateBackgroundChecks.cancel(context)
        originalNotificationsEnabled = UpdateNotifier.notificationsEnabled(context)
        UpdateNotifier.setNotificationsEnabled(context, false)
    }

    @After
    fun tearDown() {
        UpdateBackgroundChecks.cancel(context)
        UpdateNotifier.setNotificationsEnabled(context, originalNotificationsEnabled)
    }

    @Test
    fun firstAppLaunch_armsWeeklyCheckEvenWhenNotificationsAreDisabled() {
        assertFalse(UpdateNotifier.notificationsEnabled(context))

        UpdateBackgroundChecks.ensureScheduledForAppLaunch(context)

        val scheduled = scheduledAlarms()
        assertEquals(1, scheduled.size)
        assertEquals(AlarmManager.ELAPSED_REALTIME_WAKEUP, scheduled.single().type)
        assertEquals(
            UpdateBackgroundChecks.WEEKLY_INTERVAL_MS,
            scheduled.single().triggerAtTime - SystemClock.elapsedRealtime()
        )
        assertNotNull(existingPendingIntent())
        assertFalse("background scheduling must not opt notifications in", UpdateNotifier.notificationsEnabled(context))
    }

    @Test
    fun repeatedEnsureScheduled_keepsOnePendingIntentAndDoesNotResetWeeklyDeadline() {
        UpdateBackgroundChecks.ensureScheduledForAppLaunch(context)
        val first = scheduledAlarms().single().triggerAtTime
        val firstOperation = existingPendingIntent()
        assertNotNull(firstOperation)

        ShadowSystemClock.advanceBy(Duration.ofHours(1))
        UpdateBackgroundChecks.ensureScheduledForAppLaunch(context)

        val scheduled = scheduledAlarms()
        assertEquals(1, scheduled.size)
        assertEquals(first, scheduled.single().triggerAtTime)
        assertEquals(firstOperation, scheduled.single().operation)
        assertEquals(firstOperation, existingPendingIntent())
    }

    @Test
    fun corruptPersistedDeadlineIsReplacedWithFreshWeeklySchedule() {
        context.getSharedPreferences("app_updates", Context.MODE_PRIVATE).edit()
            .putString("background_next_check_elapsed", "not-a-long")
            .commit()

        UpdateBackgroundChecks.ensureScheduledForAppLaunch(context)

        assertEquals(1, scheduledAlarms().size)
        assertEquals(
            UpdateBackgroundChecks.WEEKLY_INTERVAL_MS,
            scheduledAlarms().single().triggerAtTime - SystemClock.elapsedRealtime()
        )
    }

    @Test
    fun bootCompleted_restoresWeeklyCheck() {
        UpdateCheckReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(1, scheduledAlarms().size)
        assertNotNull(existingPendingIntent())
    }

    @Test
    fun packageReplaced_restoresWeeklyCheck() {
        UpdateCheckReceiver().onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))

        assertEquals(1, scheduledAlarms().size)
        assertNotNull(existingPendingIntent())
    }

    @Test
    fun packageReplacedConfirmsInstalledVersionAndCleansObsoleteApk() {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val installedVersionCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION") packageInfo.versionCode.toLong()
        }
        val tag = "v0.912.2026"
        val pendingApk = java.io.File(context.filesDir, "updates/$tag.apk").apply {
            parentFile?.mkdirs()
            writeText("installed APK")
        }
        assertTrue(UpdateInstallationStateStore.recordPending(context, tag, installedVersionCode))

        try {
            UpdateCheckReceiver().onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))

            val installed = UpdateInstallationStateStore.consumeInstalled(context)
            assertNotNull(installed)
            assertEquals(installedVersionCode, installed!!.versionCode)
            assertEquals(tag, installed.tag)
            assertFalse(pendingApk.exists())
            assertEquals(1, scheduledAlarms().size)
        } finally {
            UpdateInstallationStateStore.clearPending(context, tag, installedVersionCode)
            UpdateInstallationStateStore.consumeInstalled(context)
            pendingApk.parentFile?.deleteRecursively()
        }
    }

    private fun scheduledAlarms() = shadowOf(alarmManager).scheduledAlarms.filter {
        it.operation == existingPendingIntent()
    }

    private fun existingPendingIntent(): PendingIntent? = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, UpdateCheckReceiver::class.java)
            .setAction(UpdateBackgroundChecks.ACTION_CHECK_UPDATES),
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
    )

    companion object {
        private const val REQUEST_CODE = 7022
    }
}
