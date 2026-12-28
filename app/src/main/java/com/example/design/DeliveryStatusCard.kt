package com.example.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.PlatformDeliveryStatus
import com.example.platform.PlatformCapabilities

/**
 * Concise, truthful Android delivery capability card for Settings → Alarms and Notifications.
 * Never claims exact delivery or notification visibility when system permissions are missing.
 */
@Composable
fun DeliveryStatusCard(
    status: PlatformDeliveryStatus,
    onRequestNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    showFullScreenIntentStatus: Boolean = true,
    onOpenFullScreenIntentSettings: (() -> Unit)? = null,
    onOpenAlarmChannelSettings: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val context = LocalContext.current
    val openFullScreenIntentSettings: () -> Unit = onOpenFullScreenIntentSettings
        ?: { PlatformCapabilities.openFullScreenIntentSettings(context) }
    val openAlarmChannelSettings: () -> Unit = onOpenAlarmChannelSettings
        ?: { PlatformCapabilities.openAlarmChannelSettings(context) }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.surface2,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.delivery_status_notif_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text
                    )
                    if (!status.notificationsGranted) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.delivery_notif_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted
                        )
                    }
                }
                if (status.notificationsGranted) {
                    StatusBadge(
                        text = stringResource(R.string.delivery_status_granted),
                        tone = BadgeTone.TEAL
                    )
                } else {
                    ActionButton(
                        text = stringResource(
                            if (status.needsNotificationPermissionRequest) {
                                R.string.delivery_status_grant_action
                            } else {
                                R.string.delivery_status_settings_action
                            }
                        ),
                        variant = ActionVariant.SECONDARY,
                        onClick = if (status.needsNotificationPermissionRequest) {
                            onRequestNotifications
                        } else {
                            onOpenNotificationSettings
                        },
                        testTag = "delivery_grant_notifications_button"
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.delivery_status_exact_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = c.text
                    )
                    if (!status.exactAlarmsAllowed) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.delivery_exact_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted
                        )
                    }
                }
                if (status.exactAlarmsAllowed) {
                    StatusBadge(
                        text = stringResource(R.string.delivery_status_granted),
                        tone = BadgeTone.TEAL
                    )
                } else {
                    ActionButton(
                        text = stringResource(R.string.delivery_status_settings_action),
                        variant = ActionVariant.SECONDARY,
                        onClick = onOpenExactAlarmSettings,
                        testTag = "delivery_open_exact_alarm_settings_button"
                    )
                }
            }

            if (status.alarmChannelBlocked || status.alarmChannelLowImportance) {
                val blocked = status.alarmChannelBlocked
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.notif_channel_alarms),
                            style = MaterialTheme.typography.titleSmall,
                            color = c.text
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = stringResource(
                                if (blocked) {
                                    R.string.delivery_alarm_channel_blocked_note
                                } else {
                                    R.string.delivery_alarm_channel_low_importance_note
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = c.muted
                        )
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StatusBadge(
                            text = stringResource(
                                if (blocked) {
                                    R.string.delivery_alarm_channel_blocked
                                } else {
                                    R.string.delivery_alarm_channel_low_importance
                                }
                            ),
                            tone = if (blocked) BadgeTone.DANGER else BadgeTone.WARNING
                        )
                        ActionButton(
                            text = stringResource(R.string.delivery_status_settings_action),
                            variant = ActionVariant.SECONDARY,
                            onClick = openAlarmChannelSettings,
                            testTag = "delivery_open_alarm_channel_settings_button"
                        )
                    }
                }
            }

            if (showFullScreenIntentStatus) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.delivery_status_full_screen_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = c.text
                        )
                        if (!status.fullScreenIntentAllowed) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = stringResource(R.string.delivery_full_screen_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.muted
                            )
                        }
                    }
                    if (status.fullScreenIntentAllowed) {
                        StatusBadge(
                            text = stringResource(R.string.delivery_status_granted),
                            tone = BadgeTone.TEAL
                        )
                    } else {
                        ActionButton(
                            text = stringResource(R.string.delivery_status_settings_action),
                            variant = ActionVariant.SECONDARY,
                            onClick = openFullScreenIntentSettings,
                            testTag = "delivery_open_full_screen_intent_settings_button"
                        )
                    }
                }
            }
        }
    }
}
