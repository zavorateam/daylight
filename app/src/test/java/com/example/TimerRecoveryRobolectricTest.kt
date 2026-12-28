package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.domain.NotificationItem
import com.example.domain.TimerItem
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.NotificationChannels
import com.example.platform.SystemTimeReceiver
import com.example.platform.TimerReceiver
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimerRecoveryRobolectricTest {
    private lateinit var context: Context
    private lateinit var repository: DaylightLocalRepository
    private lateinit var notificationManager: NotificationManager
    private lateinit var applicationShadow: org.robolectric.shadows.ShadowApplication
    private var originalNotificationPermission = false
    private var originalExactAlarmPermission = true
    private var originalTimerFinishedHook: () -> Unit = {}
    private var originalSystemTimeFinishedHook: () -> Unit = {}

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        repository = DaylightLocalRepository(DaylightDatabase.getInstance(context))
        notificationManager = context.getSystemService(NotificationManager::class.java)
        applicationShadow = shadowOf(context.applicationContext as Application)
        originalNotificationPermission = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        originalExactAlarmPermission = context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        originalTimerFinishedHook = TimerReceiver.onReceiverFinishedForTest
        originalSystemTimeFinishedHook = SystemTimeReceiver.onReceiverFinishedForTest
        TimerReceiver.onReceiverFinishedForTest = {}
        SystemTimeReceiver.onReceiverFinishedForTest = {}
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
        repository.deleteTimer(TIMER_ID)
        repository.clearTimerHistory()
        repository.clearNotifications()
        notificationManager.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt())
        NotificationChannels.ensureCreated(context)
        applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun tearDown() = runBlocking {
        runCatching { repository.deleteTimer(TIMER_ID) }
        runCatching { repository.clearTimerHistory() }
        runCatching { repository.clearNotifications() }
        runCatching { AndroidAlarmScheduler(context).cancelTimer(TIMER_ID) }
        runCatching { notificationManager.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()) }
        TimerReceiver.onReceiverFinishedForTest = originalTimerFinishedHook
        SystemTimeReceiver.onReceiverFinishedForTest = originalSystemTimeFinishedHook
        if (originalNotificationPermission) {
            applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        ShadowAlarmManager.setCanScheduleExactAlarms(originalExactAlarmPermission)
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
    }

    @Test
    fun systemTimeRecoveryCompletesOverdueTimerAndPostsNotificationWhenAllowed() = runBlocking {
        val timer = overdueTimer()
        repository.upsertTimer(timer)

        awaitSystemTimeReceiver(Intent(Intent.ACTION_TIME_CHANGED))

        val stored = repository.getTimer(TIMER_ID)
        assertNotNull(stored)
        assertFalse(stored!!.running)
        assertEquals(timer.deadlineEpochMs, stored.firedDeadlineEpochMs)
        assertEquals(1, repository.observeTimerHistory().first().size)
        assertEquals(1, repository.observeNotifications().first().size)
        assertTrue(notificationManager.activeNotifications.any {
            it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
        })
    }

    @Test
    fun systemTimeRecoveryRetainsOnlyInAppRecordsWhenNotificationPermissionIsDenied() = runBlocking {
        applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        repository.upsertTimer(overdueTimer())

        awaitSystemTimeReceiver(Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(1, repository.observeTimerHistory().first().size)
        assertEquals(1, repository.observeNotifications().first().size)
        assertFalse(notificationManager.activeNotifications.any {
            it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
        })
    }

    @Test
    fun timerCompletionNotificationIsNotPostedWhenChannelIsUnavailable() {
        notificationManager.deleteNotificationChannel(NotificationChannels.CHANNEL_TIMERS)
        val item = NotificationItem(
            id = 1L,
            title = "Timer finished",
            message = "Completed",
            timeLabel = "10:00",
            unread = true,
            category = NotificationCategory.SYSTEM,
            targetRoute = AppRoute.TIMERS
        )

        val posted = TimerReceiver().postTimerNotification(context, notificationManager, TIMER_ID, item)

        assertFalse(posted)
        assertFalse(notificationManager.activeNotifications.any {
            it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
        })
    }

    @Test
    fun duplicateTimerReceiverDeliveryClaimsCompletionAndNotifiesOnlyOnce() = runBlocking {
        val timer = overdueTimer()
        repository.upsertTimer(timer)
        val fireIntent = Intent(context, TimerReceiver::class.java).apply {
            action = TimerReceiver.ACTION_FIRE_TIMER
            putExtra(TimerReceiver.EXTRA_TIMER_ID, TIMER_ID)
            putExtra(TimerReceiver.EXTRA_DEADLINE_MS, checkNotNull(timer.deadlineEpochMs))
        }

        awaitTimerReceiver(fireIntent)
        awaitTimerReceiver(fireIntent)

        assertEquals(1, repository.observeTimerHistory().first().size)
        assertEquals(1, repository.observeNotifications().first().size)
        assertEquals(1, notificationManager.activeNotifications.count {
            it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
        })
    }

    @Test
    @Config(shadows = [RejectingTimerAlarmShadow::class])
    fun systemTimeRescheduleFailurePersistsPausedTimerAndShowsRecoverableNotification() = runBlocking {
        val timer = overdueTimer().copy(
            running = true,
            remainingSeconds = 60,
            deadlineEpochMs = System.currentTimeMillis() + 60_000L,
            firedDeadlineEpochMs = null
        )
        repository.upsertTimer(timer)

        awaitSystemTimeReceiver(Intent(Intent.ACTION_TIME_CHANGED))

        val stored = repository.getTimer(TIMER_ID)
        assertNotNull(stored)
        assertFalse(stored!!.running)
        assertEquals(null, stored.deadlineEpochMs)
        assertTrue(stored.remainingSeconds in 1..60)
        assertEquals(1, repository.observeNotifications().first().size)
        assertTrue(notificationManager.activeNotifications.any {
            it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
        })
    }

    @Test
    @Config(shadows = [RejectingTimerAlarmShadow::class])
    fun timerRepeatSchedulingFailureLeavesCompletionAndRepeatNotificationRetryable() = runBlocking {
        val source = overdueTimer()
        val completed = source.copy(
            running = false,
            remainingSeconds = 0,
            firedDeadlineEpochMs = source.deadlineEpochMs
        )
        repository.upsertTimer(completed)
        val existingNotification = NotificationItem(
            id = 2L,
            title = "Timer finished",
            message = "Time is up",
            timeLabel = "10:00",
            unread = true,
            category = NotificationCategory.SYSTEM,
            targetRoute = AppRoute.TIMERS
        )
        assertTrue(TimerReceiver().postTimerNotification(context, notificationManager, TIMER_ID, existingNotification))

        awaitTimerReceiver(Intent(context, TimerReceiver::class.java).apply {
            action = TimerReceiver.ACTION_REPEAT_TIMER
            putExtra(TimerReceiver.EXTRA_TIMER_ID, TIMER_ID)
        })

        assertFalse(repository.getTimer(TIMER_ID)!!.running)
        assertEquals(1, repository.observeNotifications().first().size)
        assertTrue(notificationManager.activeNotifications.any {
            it.id == NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()
        })
    }

    private fun overdueTimer(): TimerItem {
        val deadline = System.currentTimeMillis() - 5_000L
        return TimerItem(
            id = TIMER_ID,
            name = "Recovery timer",
            totalSeconds = 60,
            remainingSeconds = 0,
            running = true,
            deadlineEpochMs = deadline,
            firedDeadlineEpochMs = null
        )
    }

    private fun awaitTimerReceiver(intent: Intent) {
        val latch = CountDownLatch(1)
        TimerReceiver.onReceiverFinishedForTest = { latch.countDown() }
        TimerReceiver().onReceive(context, intent)
        assertTrue("TimerReceiver did not finish", latch.await(5, TimeUnit.SECONDS))
        TimerReceiver.onReceiverFinishedForTest = {}
    }

    private fun awaitSystemTimeReceiver(intent: Intent) {
        val latch = CountDownLatch(1)
        SystemTimeReceiver.onReceiverFinishedForTest = { latch.countDown() }
        SystemTimeReceiver().onReceive(context, intent)
        assertTrue("SystemTimeReceiver did not finish", latch.await(5, TimeUnit.SECONDS))
        SystemTimeReceiver.onReceiverFinishedForTest = {}
    }

    companion object {
        private const val TIMER_ID = 889_123L
    }
}

@Implements(AlarmManager::class)
class RejectingTimerAlarmShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: android.app.PendingIntent) {
        throw SecurityException("Simulated timer exact rejection")
    }

    @Implementation
    override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: android.app.PendingIntent) {
        throw SecurityException("Simulated timer inexact rejection")
    }

    @Implementation
    override fun cancel(operation: android.app.PendingIntent) {
        throw SecurityException("Simulated timer cancellation failure")
    }
}
