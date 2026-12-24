package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.TimerItem
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.NotificationChannels
import com.example.platform.SystemTimeReceiver
import com.example.platform.TimerReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimerSystemTimeReceiverRobolectricTest {
    private lateinit var context: Context
    private lateinit var database: DaylightDatabase
    private lateinit var repository: DaylightLocalRepository
    private lateinit var notificationManager: NotificationManager
    private lateinit var applicationShadow: org.robolectric.shadows.ShadowApplication
    private var originalNotificationPermission = false
    private var originalExactAlarmPermission = true
    private var originalTimerFinishedHook: () -> Unit = {}
    private var originalSystemTimeFinishedHook: () -> Unit = {}
    private var databaseClosedForFailureTest = false

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        database = DaylightDatabase.getInstance(context)
        repository = DaylightLocalRepository(database)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        applicationShadow = shadowOf(context.applicationContext as Application)
        originalNotificationPermission = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        originalExactAlarmPermission = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        originalTimerFinishedHook = TimerReceiver.onReceiverFinishedForTest
        originalSystemTimeFinishedHook = SystemTimeReceiver.onReceiverFinishedForTest
        TimerReceiver.onReceiverFinishedForTest = {}
        SystemTimeReceiver.onReceiverFinishedForTest = {}
        repository.deleteTimer(TIMER_ID)
        repository.clearTimerHistory()
        repository.clearNotifications()
        AndroidAlarmScheduler(context).cancelTimer(TIMER_ID)
        notificationManager.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt())
        NotificationChannels.ensureCreated(context)
        applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() = runBlocking {
        TimerReceiver.onReceiverFinishedForTest = originalTimerFinishedHook
        SystemTimeReceiver.onReceiverFinishedForTest = originalSystemTimeFinishedHook
        if (databaseClosedForFailureTest) {
            resetDatabaseSingleton()
            database = DaylightDatabase.getInstance(context)
            repository = DaylightLocalRepository(database)
        }
        runCatching { repository.deleteTimer(TIMER_ID) }
        runCatching { repository.clearTimerHistory() }
        runCatching { repository.clearNotifications() }
        runCatching { AndroidAlarmScheduler(context).cancelTimer(TIMER_ID) }
        runCatching { notificationManager.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()) }
        if (originalNotificationPermission) {
            applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        ShadowAlarmManager.setCanScheduleExactAlarms(originalExactAlarmPermission)
    }

    @Test
    fun missingAlarmManagerInvalidatesStaleTimerPendingIntent() {
        val timerId = TIMER_ID + 1L
        val staleIntent = timerFireIntent(timerId, System.currentTimeMillis() + 60_000L)
        val stalePendingIntent = PendingIntent.getBroadcast(
            context,
            timerRequestCode(timerId),
            staleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        assertNotNull(stalePendingIntent)

        val contextWithoutAlarmManager = object : ContextWrapper(context) {
            override fun getSystemService(name: String): Any? =
                if (name == Context.ALARM_SERVICE) null else super.getSystemService(name)
        }
        val result = AndroidAlarmScheduler(contextWithoutAlarmManager).scheduleTimer(
            timer(timerId, System.currentTimeMillis() + 60_000L)
        )

        assertEquals(
            com.example.platform.TimerScheduleResult.Failed(
                com.example.platform.TimerScheduleFailureReason.ALARM_MANAGER_UNAVAILABLE
            ),
            result
        )
        assertNull(
            "the old timer PendingIntent must be cancelled even without AlarmManager",
            PendingIntent.getBroadcast(
                context,
                timerRequestCode(timerId),
                staleIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
        )
    }

    @Test
    @Config(shadows = [RejectingTimerAlarmShadow::class])
    fun systemTimeRescheduleFailurePausesTimerAndPersistsRecoverableNotice() = runBlocking {
        val futureTimer = timer(TIMER_ID, System.currentTimeMillis() + 60_000L)
        repository.upsertTimer(futureTimer)

        awaitSystemTimeReceiver(Intent(Intent.ACTION_TIME_CHANGED))

        val persisted = repository.getTimer(TIMER_ID)
        assertNotNull(persisted)
        assertFalse(persisted!!.running)
        assertNull(persisted.deadlineEpochMs)
        assertTrue(persisted.remainingSeconds in 1..60)
        assertEquals(1, repository.observeNotifications().first().size)
        assertTrue(
            notificationManager.activeNotifications.any {
                it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
            }
        )
    }

    @Test
    fun overdueSystemTimeRecoveryAndDuplicateTimerDeliveryCompleteOnlyOnce() = runBlocking {
        val overdue = timer(TIMER_ID, System.currentTimeMillis() - 5_000L)
        repository.upsertTimer(overdue)

        awaitSystemTimeReceiver(Intent(Intent.ACTION_TIME_CHANGED))
        awaitSystemTimeReceiver(Intent(Intent.ACTION_TIME_CHANGED))
        awaitTimerReceiver(timerFireIntent(TIMER_ID, checkNotNull(overdue.deadlineEpochMs)))
        awaitTimerReceiver(timerFireIntent(TIMER_ID, checkNotNull(overdue.deadlineEpochMs)))

        val persisted = repository.getTimer(TIMER_ID)
        assertNotNull(persisted)
        assertFalse(persisted!!.running)
        assertEquals(overdue.deadlineEpochMs, persisted.firedDeadlineEpochMs)
        assertEquals("one completion history row", 1, repository.observeTimerHistory().first().size)
        assertEquals("one in-app completion notification", 1, repository.observeNotifications().first().size)
        assertEquals(
            "one OS notification for this timer",
            1,
            notificationManager.activeNotifications.count {
                it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
            }
        )
    }

    @Test
    fun roomFailureStillFinishesSystemTimeReceiverAsyncWork() {
        database.close()
        databaseClosedForFailureTest = true
        val failures = LinkedBlockingQueue<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> failures.offer(error) }
        val finished = CountDownLatch(1)
        SystemTimeReceiver.onReceiverFinishedForTest = { finished.countDown() }

        try {
            SystemTimeReceiver().onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))
            assertTrue("Room failure must not bypass goAsync().finish()", finished.await(5, TimeUnit.SECONDS))
            assertNotNull("the receiver must surface the closed-DB failure", failures.poll(2, TimeUnit.SECONDS))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    @Test
    fun setupExceptionStillFinishesBothReceiversAsyncWork() {
        val failures = LinkedBlockingQueue<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> failures.offer(error) }
        val timerFinished = CountDownLatch(1)
        val systemFinished = CountDownLatch(1)
        TimerReceiver.onReceiverFinishedForTest = { timerFinished.countDown() }
        SystemTimeReceiver.onReceiverFinishedForTest = { systemFinished.countDown() }
        val failingContext = FailingLocalePreferencesContext(context)

        try {
            TimerReceiver().onReceive(failingContext, timerFireIntent(TIMER_ID, System.currentTimeMillis()))
            SystemTimeReceiver().onReceive(failingContext, Intent(Intent.ACTION_TIME_CHANGED))
            assertTrue("TimerReceiver must finish after locale setup throws", timerFinished.await(5, TimeUnit.SECONDS))
            assertTrue("SystemTimeReceiver must finish after locale setup throws", systemFinished.await(5, TimeUnit.SECONDS))
            assertNotNull("TimerReceiver setup failure should be observable", failures.poll(2, TimeUnit.SECONDS))
            assertNotNull("SystemTimeReceiver setup failure should be observable", failures.poll(2, TimeUnit.SECONDS))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
    }

    @Test
    fun systemTimeActionAllowlistMatchesManifestAndRejectsUnknownBroadcasts() {
        val supported = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
        supported.forEach { action -> assertTrue("allowlist must include $action", SystemTimeReceiver.isSupportedAction(action)) }
        assertFalse(SystemTimeReceiver.isSupportedAction("com.example.action.UNTRUSTED_TIMER_RESET"))

        val receiverInfo = context.packageManager.getReceiverInfo(
            ComponentName(context, SystemTimeReceiver::class.java),
            PackageManager.MATCH_DISABLED_COMPONENTS
        )
        assertTrue("system time receiver must be exported for platform broadcasts", receiverInfo.exported)
        val timerReceiverInfo = context.packageManager.getReceiverInfo(
            ComponentName(context, TimerReceiver::class.java),
            PackageManager.MATCH_DISABLED_COMPONENTS
        )
        assertFalse("timer PendingIntents target a private receiver", timerReceiverInfo.exported)
        supported.forEach { action ->
            val matches = context.packageManager.queryBroadcastReceivers(
                Intent(action).setPackage(context.packageName),
                PackageManager.MATCH_DISABLED_COMPONENTS
            )
            assertTrue(
                "manifest must register $action on SystemTimeReceiver",
                matches.any { it.activityInfo?.name == SystemTimeReceiver::class.java.name }
            )
        }
        val unknownMatches = context.packageManager.queryBroadcastReceivers(
            Intent("com.example.action.UNTRUSTED_TIMER_RESET").setPackage(context.packageName),
            PackageManager.MATCH_DISABLED_COMPONENTS
        )
        assertFalse(unknownMatches.any { it.activityInfo?.name == SystemTimeReceiver::class.java.name })
    }

    private fun awaitTimerReceiver(intent: Intent) {
        val finished = CountDownLatch(1)
        TimerReceiver.onReceiverFinishedForTest = { finished.countDown() }
        try {
            TimerReceiver().onReceive(context, intent)
            assertTrue("TimerReceiver did not finish", finished.await(5, TimeUnit.SECONDS))
        } finally {
            TimerReceiver.onReceiverFinishedForTest = {}
        }
    }

    private fun awaitSystemTimeReceiver(intent: Intent) {
        val finished = CountDownLatch(1)
        SystemTimeReceiver.onReceiverFinishedForTest = { finished.countDown() }
        try {
            SystemTimeReceiver().onReceive(context, intent)
            assertTrue("SystemTimeReceiver did not finish", finished.await(5, TimeUnit.SECONDS))
        } finally {
            SystemTimeReceiver.onReceiverFinishedForTest = {}
        }
    }

    private fun timer(id: Long, deadline: Long) = TimerItem(
        id = id,
        name = "Receiver regression timer",
        totalSeconds = 60,
        remainingSeconds = 0,
        running = true,
        deadlineEpochMs = deadline,
        firedDeadlineEpochMs = null
    )

    private fun timerFireIntent(id: Long, deadline: Long) = Intent(context, TimerReceiver::class.java).apply {
        action = TimerReceiver.ACTION_FIRE_TIMER
        data = android.net.Uri.parse("daylight://timer/$id/fire")
        putExtra(TimerReceiver.EXTRA_TIMER_ID, id)
        putExtra(TimerReceiver.EXTRA_DEADLINE_MS, deadline)
    }

    private fun timerRequestCode(id: Long) = 30_000 + (id % 9_000L).toInt()

    private fun resetDatabaseSingleton() {
        val instanceField = DaylightDatabase.Companion::class.java.getDeclaredField("INSTANCE")
        instanceField.isAccessible = true
        instanceField.set(DaylightDatabase.Companion, null)
    }

    private class FailingLocalePreferencesContext(base: Context) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            throw IllegalStateException("Simulated locale setup preferences failure")
        }
    }

    companion object {
        private const val TIMER_ID = 889_124L
    }
}
