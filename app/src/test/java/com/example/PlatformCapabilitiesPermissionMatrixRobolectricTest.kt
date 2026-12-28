package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.example.platform.NotificationChannels
import com.example.platform.PlatformCapabilities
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

private const val OPSTR_USE_FULL_SCREEN_INTENT = "android:use_full_screen_intent"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [PlatformNotificationManagerShadow::class])
class PlatformCapabilitiesPermissionMatrixRobolectricTest {

    private lateinit var context: Context
    private lateinit var notificationManager: NotificationManager
    private lateinit var alarmManager: AlarmManager
    private lateinit var appOpsManager: AppOpsManager
    private lateinit var applicationShadow: org.robolectric.shadows.ShadowApplication
    private var originalNotificationsEnabled = true
    private var originalAlarmChannel: NotificationChannel? = null
    private var originalPostNotificationsGranted = false
    private var originalExactAlarmsAllowed = true
    private var originalFullScreenIntentMode = AppOpsManager.MODE_DEFAULT

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        notificationManager = context.getSystemService(NotificationManager::class.java)
        alarmManager = context.getSystemService(AlarmManager::class.java)
        appOpsManager = context.getSystemService(AppOpsManager::class.java)
        applicationShadow = shadowOf(context.applicationContext as android.app.Application)

        originalNotificationsEnabled = notificationManager.areNotificationsEnabled()
        originalAlarmChannel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.getNotificationChannel(NotificationChannels.CHANNEL_ALARMS)
        } else {
            null
        }
        originalPostNotificationsGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            originalExactAlarmsAllowed = alarmManager.canScheduleExactAlarms()
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            originalFullScreenIntentMode = readAppOpMode(OPSTR_USE_FULL_SCREEN_INTENT)
            setAppOpMode(OPSTR_USE_FULL_SCREEN_INTENT, AppOpsManager.MODE_ALLOWED)
        }
        shadowOf(notificationManager).setNotificationsEnabled(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @After
    fun tearDown() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notificationManager.deleteNotificationChannel(NotificationChannels.CHANNEL_ALARMS)
            originalAlarmChannel?.let(notificationManager::createNotificationChannel)
        }
        shadowOf(notificationManager).setNotificationsEnabled(originalNotificationsEnabled)
        if (originalPostNotificationsGranted) {
            applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ShadowAlarmManager.setCanScheduleExactAlarms(originalExactAlarmsAllowed)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            setAppOpMode(OPSTR_USE_FULL_SCREEN_INTENT, originalFullScreenIntentMode)
        }
    }

    @Test
    @Config(sdk = [33])
    fun api33_runtimeNotificationPermissionDeniedIsReported() {
        applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.notificationsGranted)
        assertTrue(status.needsNotificationPermissionRequest)
    }

    @Test
    @Config(sdk = [33])
    fun api33_runtimeNotificationPermissionGrantedIsReported() {
        applicationShadow.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val status = PlatformCapabilities.inspect(context)
        assertTrue(status.notificationsGranted)
        assertFalse(status.needsNotificationPermissionRequest)
    }

    @Test
    @Config(sdk = [32])
    fun preTiramisuDoesNotRequireRuntimeNotificationPermission() {
        // POST_NOTIFICATIONS is not a runtime permission before API 33. A shadow denial
        // must not change the pre-Tiramisu capability contract.
        applicationShadow.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val status = PlatformCapabilities.inspect(context)
        assertTrue(status.notificationsGranted)
        assertFalse(status.needsNotificationPermissionRequest)
    }

    @Test
    fun appLevelNotificationDisablementBlocksNotifications() {
        shadowOf(notificationManager).setNotificationsEnabled(false)
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.notificationsGranted)
        assertFalse(status.needsNotificationPermissionRequest)
    }

    @Test
    fun missingAlarmChannelDoesNotReportBlockedOrLowImportance() {
        replaceAlarmChannel(null)
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.alarmChannelBlocked)
        assertFalse(status.alarmChannelLowImportance)
    }

    @Test
    fun highImportanceAlarmChannelIsNotBlockedOrLow() {
        replaceAlarmChannel(NotificationManager.IMPORTANCE_HIGH)
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.alarmChannelBlocked)
        assertFalse(status.alarmChannelLowImportance)
    }

    @Test
    fun lowImportanceAlarmChannelIsReported() {
        replaceAlarmChannel(NotificationManager.IMPORTANCE_LOW)
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.alarmChannelBlocked)
        assertTrue(status.alarmChannelLowImportance)
    }

    @Test
    fun minimumImportanceAlarmChannelIsReportedAsLow() {
        replaceAlarmChannel(NotificationManager.IMPORTANCE_MIN)
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.alarmChannelBlocked)
        assertTrue(status.alarmChannelLowImportance)
    }

    @Test
    fun blockedAlarmChannelIsReported() {
        replaceAlarmChannel(NotificationManager.IMPORTANCE_NONE)
        val status = PlatformCapabilities.inspect(context)
        assertTrue(status.alarmChannelBlocked)
        assertFalse(status.alarmChannelLowImportance)
    }

    @Test
    @Config(sdk = [31])
    fun api31ExactAlarmAllowedIsReported() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val status = PlatformCapabilities.inspect(context)
        assertTrue(status.sdkSupportsExactAlarmSetting)
        assertTrue(status.exactAlarmsAllowed)
    }

    @Test
    @Config(sdk = [31])
    fun api31ExactAlarmDeniedIsReported() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val status = PlatformCapabilities.inspect(context)
        assertTrue(status.sdkSupportsExactAlarmSetting)
        assertFalse(status.exactAlarmsAllowed)
    }

    @Test
    @Config(sdk = [30])
    fun preSExactAlarmCapabilityDoesNotRequireSpecialSetting() {
        val status = PlatformCapabilities.inspect(context)
        assertFalse(status.sdkSupportsExactAlarmSetting)
        assertTrue(status.exactAlarmsAllowed)
    }

    @Test
    @Config(sdk = [34])
    fun api34FullScreenIntentAllowedIsReported() {
        setAppOpMode(OPSTR_USE_FULL_SCREEN_INTENT, AppOpsManager.MODE_ALLOWED)
        assertTrue(PlatformCapabilities.inspect(context).fullScreenIntentAllowed)
    }

    @Test
    @Config(sdk = [34])
    fun api34FullScreenIntentDeniedIsReported() {
        setAppOpMode(OPSTR_USE_FULL_SCREEN_INTENT, AppOpsManager.MODE_IGNORED)
        assertFalse(PlatformCapabilities.inspect(context).fullScreenIntentAllowed)
    }

    @Test
    @Config(sdk = [30])
    fun preSExactAlarmSettingsIntentIsUnavailable() {
        assertNull(PlatformCapabilities.exactAlarmSettingsIntent(context))
    }

    @Test
    @Config(sdk = [31])
    fun api31ExactAlarmSettingsIntentTargetsThisPackage() {
        val intent = PlatformCapabilities.exactAlarmSettingsIntent(context)
        assertNotNull(intent)
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, intent!!.action)
        assertEquals(Uri.parse("package:${context.packageName}"), intent.data)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    @Config(sdk = [25])
    fun preOreoNotificationSettingsUseApplicationDetailsFallback() {
        val intent = PlatformCapabilities.appNotificationSettingsIntent(context)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals(Uri.parse("package:${context.packageName}"), intent.data)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    @Config(sdk = [28])
    fun api28NotificationSettingsUseAppNotificationActionAndPackageExtra() {
        val intent = PlatformCapabilities.appNotificationSettingsIntent(context)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(context.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertNull(intent.data)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    @Config(sdk = [36])
    fun alarmChannelSettingsIntentTargetsExactAlarmChannel() {
        val intent = PlatformCapabilities.alarmChannelSettingsIntent(context)
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(context.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals(NotificationChannels.CHANNEL_ALARMS, intent.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    @Config(sdk = [36])
    fun alarmChannelSettingsFallsBackToAppNotificationSettingsWhenUnsupported() {
        val launched = mutableListOf<Intent>()
        val contextThatRejectsChannelSettings = object : ContextWrapper(context) {
            override fun startActivity(intent: Intent) {
                if (intent.action == Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS) {
                    throw ActivityNotFoundException("Channel settings are unavailable")
                }
                launched += intent
            }
        }

        assertTrue(PlatformCapabilities.openAlarmChannelSettings(contextThatRejectsChannelSettings))
        assertEquals(1, launched.size)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, launched.single().action)
        assertEquals(context.packageName, launched.single().getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    @Config(sdk = [25])
    fun preOreoAlarmChannelSettingsFallsBackToApplicationDetails() {
        val intent = PlatformCapabilities.alarmChannelSettingsIntent(context)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
        assertEquals(Uri.parse("package:${context.packageName}"), intent.data)
    }

    @Test
    @Config(sdk = [33])
    fun preUFullScreenSettingsIntentIsUnavailable() {
        assertNull(PlatformCapabilities.fullScreenIntentSettingsIntent(context))
    }

    @Test
    @Config(sdk = [34])
    fun api34FullScreenSettingsIntentTargetsThisPackage() {
        val intent = PlatformCapabilities.fullScreenIntentSettingsIntent(context)
        assertNotNull(intent)
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, intent!!.action)
        assertEquals(Uri.parse("package:${context.packageName}"), intent.data)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    private fun replaceAlarmChannel(importance: Int?) {
        notificationManager.deleteNotificationChannel(NotificationChannels.CHANNEL_ALARMS)
        if (importance != null) {
            notificationManager.createNotificationChannel(
                NotificationChannel(NotificationChannels.CHANNEL_ALARMS, "Permission matrix test", importance)
            )
        }
    }

    private fun readAppOpMode(operation: String): Int =
        appOpsManager.checkOpNoThrow(operation, Process.myUid(), context.packageName)

    private fun setAppOpMode(operation: String, mode: Int) {
        shadowOf(appOpsManager).setMode(operation, Process.myUid(), context.packageName, mode)
    }
}

@Implements(NotificationManager::class)
class PlatformNotificationManagerShadow : org.robolectric.shadows.ShadowNotificationManager() {
    @Implementation(minSdk = 34)
    fun canUseFullScreenIntent(): Boolean {
        val app = RuntimeEnvironment.getApplication()
        val appOps = app.getSystemService(AppOpsManager::class.java)
        return appOps.checkOpNoThrow(
            OPSTR_USE_FULL_SCREEN_INTENT,
            Process.myUid(),
            app.packageName
        ) == AppOpsManager.MODE_ALLOWED
    }
}
