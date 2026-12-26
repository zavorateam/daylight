package com.example.feature.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.design.DaylightClockTheme
import com.example.domain.AppRoute
import com.example.domain.NotificationCategory
import com.example.domain.NotificationFilter
import com.example.domain.NotificationItem
import com.example.domain.PlatformDeliveryStatus
import com.example.platform.NotificationChannels
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationsScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emptyListShowsEmptyStateAndDisablesBulkActions() {
        var markReadCalls = 0
        var clearCalls = 0
        render(
            items = emptyList(),
            totalCount = 0,
            onMarkAllRead = { markReadCalls++ },
            onClearAll = { clearCalls++ }
        )

        composeRule.onNodeWithTag("notif_mark_all_read").assertIsNotEnabled()
        composeRule.onNodeWithTag("notif_clear_all").assertIsNotEnabled()
        composeRule.onNodeWithTag("notif_item_11").assertDoesNotExist()
        composeRule.onNodeWithTag("notif_item_12").assertDoesNotExist()
        composeRule.onNodeWithTag("notif_item_13").assertDoesNotExist()
        composeRule.onNodeWithTag("notif_filter_all").assertIsDisplayed()
        val emptyMessage = ApplicationProvider.getApplicationContext<Context>().getString(R.string.notif_empty)
        composeRule.onNodeWithText(emptyMessage).assertIsDisplayed()
        assertEquals(0, markReadCalls)
        assertEquals(0, clearCalls)
    }

    @Test
    fun populatedListRendersItemsAndBulkActionsDispatch() {
        var markReadCalls = 0
        var clearCalls = 0
        render(
            items = sampleItems(),
            totalCount = 3,
            onMarkAllRead = { markReadCalls++ },
            onClearAll = { clearCalls++ }
        )

        composeRule.onNodeWithTag("notif_item_11").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("notif_item_12").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("notif_item_13").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("notif_mark_all_read").performScrollTo().performClick()
        composeRule.onNodeWithTag("notif_clear_all").performScrollTo().performClick()
        assertEquals(1, markReadCalls)
        assertEquals(1, clearCalls)
    }

    @Test
    fun filtersExposeAllCategoriesAndDispatchSelectedFilter() {
        val selected = mutableListOf<NotificationFilter>()
        render(onSelectFilter = selected::add)

        listOf("all", "unread", "alarms", "wake", "system").forEach { suffix ->
            composeRule.onNodeWithTag("notif_filter_$suffix").assertIsDisplayed()
        }
        composeRule.onNodeWithTag("notif_filter_unread").performClick()
        composeRule.onNodeWithTag("notif_filter_unread").assertIsSelected()
        composeRule.onNodeWithTag("notif_filter_all").assertIsNotSelected()
        composeRule.onNodeWithTag("notif_filter_alarms").performClick()
        composeRule.onNodeWithTag("notif_filter_alarms").assertIsSelected()
        composeRule.onNodeWithTag("notif_filter_wake").performClick()
        composeRule.onNodeWithTag("notif_filter_wake").assertIsSelected()
        composeRule.onNodeWithTag("notif_filter_system").performClick()
        composeRule.onNodeWithTag("notif_filter_system").assertIsSelected()

        assertEquals(
            listOf(
                NotificationFilter.UNREAD,
                NotificationFilter.ALARMS,
                NotificationFilter.WAKE,
                NotificationFilter.SYSTEM
            ),
            selected
        )
    }

    @Test
    fun notificationItemDispatchesItsStableId() {
        var openedId: Long? = null
        render(items = sampleItems(), totalCount = 3, onOpenItem = { openedId = it })

        composeRule.onNodeWithTag("notif_item_12").performScrollTo().performClick()

        assertEquals(12L, openedId)
    }

    @Test
    fun deniedPlatformCapabilitiesExposeCorrectRecoveryActions() {
        var permissionRequests = 0
        var notificationSettings = 0
        var exactSettings = 0
        var fullScreenSettings = 0
        render(
            deliveryStatus = PlatformDeliveryStatus(
                notificationsGranted = false,
                needsNotificationPermissionRequest = true,
                exactAlarmsAllowed = false,
                fullScreenIntentAllowed = false,
                alarmChannelBlocked = true,
                alarmChannelLowImportance = true
            ),
            onRequestNotifications = { permissionRequests++ },
            onOpenNotificationSettings = { notificationSettings++ },
            onOpenExactAlarmSettings = { exactSettings++ },
            onOpenFullScreenIntentSettings = { fullScreenSettings++ }
        )

        composeRule.onNodeWithTag("delivery_grant_notifications_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("delivery_open_exact_alarm_settings_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("delivery_open_full_screen_intent_settings_button").performScrollTo().performClick()

        assertEquals(1, permissionRequests)
        assertEquals(0, notificationSettings)
        assertEquals(1, exactSettings)
        assertEquals(1, fullScreenSettings)
    }

    @Test
    fun appLevelNotificationDisablementRoutesToSettingsInsteadOfPermissionRequest() {
        var permissionRequests = 0
        var settingsRequests = 0
        render(
            deliveryStatus = PlatformDeliveryStatus(
                notificationsGranted = false,
                needsNotificationPermissionRequest = false
            ),
            onRequestNotifications = { permissionRequests++ },
            onOpenNotificationSettings = { settingsRequests++ }
        )

        composeRule.onNodeWithTag("delivery_grant_notifications_button").performScrollTo().performClick()

        assertEquals(0, permissionRequests)
        assertEquals(1, settingsRequests)
    }

    @Test
    @Config(sdk = [36], shadows = [ThrowingNotificationManagerShadow::class])
    fun notificationChannelProviderFailureIsPropagatedRatherThanReportedAsCreated() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var failed = false

        try {
            NotificationChannels.ensureCreated(context)
        } catch (_: SecurityException) {
            failed = true
        }

        assertTrue(failed)
    }

    private fun render(
        items: List<NotificationItem> = sampleItems(),
        totalCount: Int = items.size,
        deliveryStatus: PlatformDeliveryStatus = PlatformDeliveryStatus(),
        onRequestNotifications: () -> Unit = {},
        onOpenNotificationSettings: () -> Unit = {},
        onOpenExactAlarmSettings: () -> Unit = {},
        onOpenFullScreenIntentSettings: () -> Unit = {},
        onSelectFilter: (NotificationFilter) -> Unit = {},
        onMarkAllRead: () -> Unit = {},
        onClearAll: () -> Unit = {},
        onOpenItem: (Long) -> Unit = {},
        onBack: () -> Unit = {}
    ) {
        var selectedFilter by mutableStateOf(NotificationFilter.ALL)
        composeRule.setContent {
            DaylightClockTheme {
                NotificationsScreen(
                    totalCount = totalCount,
                    items = items,
                    filter = selectedFilter,
                    deliveryStatus = deliveryStatus,
                    onRequestNotifications = onRequestNotifications,
                    onOpenNotificationSettings = onOpenNotificationSettings,
                    onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                    onOpenFullScreenIntentSettings = onOpenFullScreenIntentSettings,
                    onSelectFilter = {
                        selectedFilter = it
                        onSelectFilter(it)
                    },
                    onMarkAllRead = onMarkAllRead,
                    onClearAll = onClearAll,
                    onOpenItem = onOpenItem,
                    onBack = onBack
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun sampleItems() = listOf(
        NotificationItem(11L, "Alarm", "Morning alarm", "07:00", true, NotificationCategory.ALARM, AppRoute.ALARMS),
        NotificationItem(12L, "Wake", "Wake window", "07:10", false, NotificationCategory.WAKE, AppRoute.WAKE),
        NotificationItem(13L, "System", "Sync complete", "07:15", true, NotificationCategory.SYNC, AppRoute.SETTINGS)
    )
}

@Implements(NotificationManager::class)
class ThrowingNotificationManagerShadow : ShadowNotificationManager() {
    @Implementation
    override fun createNotificationChannels(channels: List<NotificationChannel>) {
        throw SecurityException("simulated notification channel provider failure")
    }
}
