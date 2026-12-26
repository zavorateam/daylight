package com.example.feature.notifications

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTheme
import com.example.design.DeliveryStatusCard
import com.example.design.SegmentedControl
import com.example.domain.NotificationCategory
import com.example.domain.NotificationFilter
import com.example.domain.NotificationItem
import com.example.domain.PlatformDeliveryStatus

@Composable
fun NotificationsScreen(
    totalCount: Int,
    items: List<NotificationItem>,
    filter: NotificationFilter,
    deliveryStatus: PlatformDeliveryStatus,
    onRequestNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenFullScreenIntentSettings: () -> Unit,
    onOpenAlarmChannelSettings: () -> Unit = {},
    onSelectFilter: (NotificationFilter) -> Unit,
    onMarkAllRead: () -> Unit,
    onClearAll: () -> Unit,
    onOpenItem: (Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    val c = DaylightTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            NotificationFilters(
                totalCount = totalCount,
                filter = filter,
                onSelectFilter = onSelectFilter
            )
            NotificationActions(
                onMarkAllRead = onMarkAllRead,
                onClearAll = onClearAll,
                hasItems = totalCount > 0
            )
            Text(
                text = stringResource(R.string.notif_history_note),
                style = MaterialTheme.typography.bodySmall,
                color = c.muted
            )
            DeliveryStatusCard(
                status = deliveryStatus,
                onRequestNotifications = onRequestNotifications,
                onOpenNotificationSettings = onOpenNotificationSettings,
                onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                showFullScreenIntentStatus = true,
                onOpenFullScreenIntentSettings = onOpenFullScreenIntentSettings,
                onOpenAlarmChannelSettings = onOpenAlarmChannelSettings
            )

            if (items.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.notif_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.muted
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { n ->
                        NotificationItemCard(
                            item = n,
                            onClick = { onOpenItem(n.id) }
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
fun NotificationFilters(
    totalCount: Int,
    filter: NotificationFilter,
    onSelectFilter: (NotificationFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    SegmentedControl(
        options = listOf(
            NotificationFilter.ALL to stringResource(R.string.notif_filter_all, totalCount),
            NotificationFilter.UNREAD to stringResource(R.string.notif_filter_unread),
            NotificationFilter.ALARMS to stringResource(R.string.notif_filter_alarms),
            NotificationFilter.WAKE to stringResource(R.string.notif_filter_wake),
            NotificationFilter.SYSTEM to stringResource(R.string.notif_filter_system)
        ),
        selected = filter,
        onSelect = onSelectFilter,
        scrollable = true,
        testTagPrefix = "notif_filter",
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun NotificationActions(
    onMarkAllRead: () -> Unit,
    onClearAll: () -> Unit,
    hasItems: Boolean,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ActionButton(
            text = stringResource(R.string.notif_mark_all_read),
            variant = ActionVariant.GHOST,
            enabled = hasItems,
            onClick = onMarkAllRead,
            testTag = "notif_mark_all_read"
        )
        ActionButton(
            text = stringResource(R.string.notif_clear_all),
            variant = ActionVariant.GHOST,
            enabled = hasItems,
            onClick = onClearAll,
            testTag = "notif_clear_all"
        )
    }
}

@Composable
fun NotificationItemCard(
    item: NotificationItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val icon = when (item.category) {
        NotificationCategory.ALARM -> Icons.Outlined.Alarm
        NotificationCategory.WAKE -> Icons.Outlined.WbSunny
        else -> Icons.Outlined.Notifications
    }
    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = if (item.unread) c.accent.copy(alpha = 0.08f) else c.surface,
        border = BorderStroke(1.dp, if (item.unread) c.accent.copy(alpha = 0.42f) else c.border),
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("notif_item_${item.id}")
    ) {
        Row(
            modifier = Modifier.padding(13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (item.unread) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(34.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(c.accent)
                )
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.surface2),
                contentAlignment = Alignment.Center
            ) {
                if (item.category == NotificationCategory.ALARM || item.category == NotificationCategory.WAKE) {
                    Icon(icon, contentDescription = null, tint = c.secondary, modifier = Modifier.size(18.dp))
                } else {
                    Icon(painterResource(R.drawable.ic_bell), contentDescription = null, tint = c.secondary, modifier = Modifier.size(18.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, color = c.text)
                Spacer(modifier = Modifier.height(2.dp))
                Text(item.message, style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Text(
                text = item.timeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = c.muted
            )
        }
    }
}
