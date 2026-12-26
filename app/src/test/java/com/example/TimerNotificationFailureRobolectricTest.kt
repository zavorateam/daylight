package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.domain.NotificationItem
import com.example.domain.TimerItem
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [TimerNotificationManagerShadow::class])
class TimerNotificationFailureRobolectricTest {
    private lateinit var context: Context
    private lateinit var repository: DaylightLocalRepository
    private lateinit var notificationManager: NotificationManager
    private var originalNotificationPermission = false
    private var originalFinishedHook: () -> Unit = {}

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        repository = DaylightLocalRepository(DaylightDatabase.getInstance(context))
        notificationManager = context.getSystemService(NotificationManager::class.java)
        originalNotificationPermission = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        originalFinishedHook = SystemTimeReceiver.onReceiverFinishedForTest
        SystemTimeReceiver.onReceiverFinishedForTest = {}
        repository.deleteTimer(TIMER_ID)
        repository.clearNotifications()
        repository.clearTimerHistory()
        notificationManager.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt())
        notificationManager.deleteNotificationChannel(NotificationChannels.CHANNEL_TIMERS)
        NotificationChannels.ensureCreated(context)
        shadowOfApplication().grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        TimerNotificationManagerShadow.mode = TimerNotificationManagerShadow.Mode.NORMAL
        TimerNotificationManagerShadow.notifyCalls = 0
    }

    @After
    fun tearDown() = runBlocking {
        SystemTimeReceiver.onReceiverFinishedForTest = originalFinishedHook
        runCatching { repository.deleteTimer(TIMER_ID) }
        runCatching { repository.clearNotifications() }
        runCatching { repository.clearTimerHistory() }
        runCatching { notificationManager.cancel(NotificationChannels.TIMER_NOTIFICATION_BASE_ID + TIMER_ID.toInt()) }
        notificationManager.deleteNotificationChannel(NotificationChannels.CHANNEL_TIMERS)
        NotificationChannels.ensureCreated(context)
        if (originalNotificationPermission) {
            shadowOfApplication().grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            shadowOfApplication().denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        TimerNotificationManagerShadow.mode = TimerNotificationManagerShadow.Mode.NORMAL
        TimerNotificationManagerShadow.notifyCalls = 0
    }

    @Test
    fun nullNotificationManagerDoesNotPublishTimerNotification() {
        assertFalse(TimerReceiver().postTimerNotification(context, null, TIMER_ID, notificationItem()))
        assertEquals(0, TimerNotificationManagerShadow.notifyCalls)
    }

    @Test
    fun notificationManagerNotifyExceptionReturnsFalse() {
        TimerNotificationManagerShadow.mode = TimerNotificationManagerShadow.Mode.NOTIFY_THROWS

        assertFalse(TimerReceiver().postTimerNotification(context, notificationManager, TIMER_ID, notificationItem()))
        assertEquals(1, TimerNotificationManagerShadow.notifyCalls)
    }

    @Test
    fun notificationPermissionCheckExceptionFailsClosed() {
        val throwingPermissionContext = object : ContextWrapper(context) {
            override fun checkSelfPermission(permission: String): Int =
                throw SecurityException("simulated notification permission query failure")

            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                throw SecurityException("simulated notification permission query failure")
        }

        assertFalse(
            TimerReceiver().postTimerNotification(
                throwingPermissionContext,
                notificationManager,
                TIMER_ID,
                notificationItem()
            )
        )
        assertEquals(0, TimerNotificationManagerShadow.notifyCalls)
    }

    @Test
    fun notificationEnabledQueryExceptionFailsClosed() {
        TimerNotificationManagerShadow.mode = TimerNotificationManagerShadow.Mode.ENABLED_QUERY_THROWS

        assertFalse(TimerReceiver().postTimerNotification(context, notificationManager, TIMER_ID, notificationItem()))
        assertEquals(0, TimerNotificationManagerShadow.notifyCalls)
    }

    @Test
    fun notificationChannelQueryExceptionFailsClosed() {
        TimerNotificationManagerShadow.mode = TimerNotificationManagerShadow.Mode.CHANNEL_QUERY_THROWS

        assertFalse(TimerReceiver().postTimerNotification(context, notificationManager, TIMER_ID, notificationItem()))
        assertEquals(0, TimerNotificationManagerShadow.notifyCalls)
    }

    @Test
    fun disabledTimerChannelFailsClosed() {
        notificationManager.deleteNotificationChannel(NotificationChannels.CHANNEL_TIMERS)
        notificationManager.createNotificationChannel(
            NotificationChannel(
                NotificationChannels.CHANNEL_TIMERS,
                "Disabled timer notifications",
                NotificationManager.IMPORTANCE_NONE
            )
        )

        assertFalse(TimerReceiver().postTimerNotification(context, notificationManager, TIMER_ID, notificationItem()))
        assertEquals(0, TimerNotificationManagerShadow.notifyCalls)
    }

    @Test
    @Config(shadows = [TimerNotificationManagerShadow::class, TimerNotificationRejectingAlarmShadow::class])
    fun failureNoticePublicationExceptionDoesNotAbortSystemTimeRecovery() = runBlocking {
        val timer = TimerItem(
            id = TIMER_ID,
            name = "Failure notice timer",
            totalSeconds = 120,
            remainingSeconds = 120,
            running = true,
            deadlineEpochMs = System.currentTimeMillis() + 60_000L,
            firedDeadlineEpochMs = null
        )
        repository.upsertTimer(timer)
        TimerNotificationManagerShadow.mode = TimerNotificationManagerShadow.Mode.NOTIFY_THROWS
        val finished = CountDownLatch(1)
        SystemTimeReceiver.onReceiverFinishedForTest = { finished.countDown() }

        SystemTimeReceiver().onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))

        assertTrue("SystemTimeReceiver must finish after the failure notice cannot be published", finished.await(5, TimeUnit.SECONDS))
        assertEquals(1, TimerNotificationManagerShadow.notifyCalls)
        assertFalse(repository.getTimer(TIMER_ID)!!.running)
        assertEquals(1, repository.observeNotifications().first().size)
    }

    private fun notificationItem() = NotificationItem(
        id = 1L,
        title = "Timer finished",
        message = "Completed",
        timeLabel = "10:00",
        unread = true,
        category = NotificationCategory.SYSTEM,
        targetRoute = AppRoute.TIMERS
    )

    private fun shadowOfApplication() = org.robolectric.Shadows.shadowOf(context.applicationContext as Application)

    private companion object {
        const val TIMER_ID = 889_127L
    }
}

@Implements(NotificationManager::class)
class TimerNotificationManagerShadow : ShadowNotificationManager() {
    enum class Mode { NORMAL, ENABLED_QUERY_THROWS, CHANNEL_QUERY_THROWS, NOTIFY_THROWS }

    companion object {
        @Volatile var mode = Mode.NORMAL
        @Volatile var notifyCalls = 0
    }

    @Implementation
    override fun areNotificationsEnabled(): Boolean = when (mode) {
        Mode.ENABLED_QUERY_THROWS -> throw SecurityException("simulated notification enabled query failure")
        else -> true
    }

    @Implementation
    override fun getNotificationChannel(channelId: String): NotificationChannel? {
        if (mode == Mode.CHANNEL_QUERY_THROWS) {
            throw SecurityException("simulated notification channel query failure")
        }
        return super.getNotificationChannel(channelId)
    }

    @Implementation
    override fun notify(id: Int, notification: Notification) {
        notifyCalls += 1
        if (mode == Mode.NOTIFY_THROWS) throw SecurityException("simulated notification publication failure")
        super.notify(id, notification)
    }
}

@Implements(AlarmManager::class)
class TimerNotificationRejectingAlarmShadow : ShadowAlarmManager() {
    @Implementation
    override fun setExactAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("simulated timer exact scheduling rejection")
    }

    @Implementation
    override fun setAndAllowWhileIdle(type: Int, triggerAtMs: Long, operation: PendingIntent) {
        throw SecurityException("simulated timer fallback scheduling rejection")
    }
}
