package com.example.feature.wake

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.integrations.HealthSleepSession
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.BadgeTone
import com.example.design.DaylightTheme
import com.example.design.StatusBadge
import com.example.design.TimeDisplay
import com.example.domain.wake.ModelSleepSession
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

@Composable
fun SleepHistoryScreen(
    sessions: List<ModelSleepSession>,
    healthConnectSessions: List<HealthSleepSession> = emptyList(),
    timezone: String,
    historyCoverageDays: Double,
    onAddSession: () -> Unit,
    onDeleteSession: (String) -> Unit,
    onBackToWake: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBackToWake)
    var pendingDeleteNightId by remember { mutableStateOf<String?>(null) }
    val c = DaylightTheme.colors
    val tz = TimeZone.getTimeZone(timezone)
    val completed = sessions.filter { it.wakeEpochMs != null && it.wakeEpochMs > it.bedEntryEpochMs }

    val avgDurationText = if (completed.isNotEmpty()) {
        val avgMin = completed.map { ((it.wakeEpochMs!! - it.bedEntryEpochMs) / 60_000L).toInt() }.average().roundToInt()
        stringResource(R.string.sleep_duration_hm, avgMin / 60, String.format(Locale.ROOT, "%02d", avgMin % 60))
    } else "—"

    val avgBedText = if (completed.isNotEmpty()) {
        val avgMinWrapped = completed.map { s ->
            val cal = Calendar.getInstance(tz).apply { timeInMillis = s.bedEntryEpochMs }
            val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
            if (m < 12 * 60) m + 1440 else m
        }.average().roundToInt() % 1440
        String.format(Locale.ROOT, "%02d:%02d", avgMinWrapped / 60, avgMinWrapped % 60)
    } else "—"

    val coverageText = stringResource(R.string.sleep_coverage_days, historyCoverageDays.coerceAtMost(7.0))

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActionButton(
                text = stringResource(R.string.nav_wake),
                variant = ActionVariant.GHOST,
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                onClick = onBackToWake,
                testTag = "sleep_back_to_wake"
            )
            StatusBadge(
                text = stringResource(R.string.sleep_history_count, completed.size),
                tone = if (completed.isEmpty()) BadgeTone.NEUTRAL else BadgeTone.TEAL
            )
        }

        BoxWithConstraints(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
            val compactMetrics = maxWidth < 480.dp
            if (compactMetrics) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SleepMetricCard(avgDurationText, stringResource(R.string.sleep_avg_duration), Modifier.fillMaxWidth())
                    SleepMetricCard(avgBedText, stringResource(R.string.sleep_avg_onset), Modifier.fillMaxWidth())
                    SleepMetricCard(coverageText, stringResource(R.string.sleep_edi_coverage), Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SleepMetricCard(avgDurationText, stringResource(R.string.sleep_avg_duration), Modifier.weight(1f))
                    SleepMetricCard(avgBedText, stringResource(R.string.sleep_avg_onset), Modifier.weight(1f))
                    SleepMetricCard(coverageText, stringResource(R.string.sleep_edi_coverage), Modifier.weight(1f))
                }
            }
        }

        Row(
            modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ActionButton(
                text = stringResource(R.string.wake_log_sleep_action),
                variant = ActionVariant.PRIMARY,
                icon = Icons.Rounded.Add,
                onClick = onAddSession,
                testTag = "sleep_add_session_button"
            )
        }

        if (completed.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                color = c.surface,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.wake_sleep_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.muted,
                    modifier = Modifier.padding(18.dp)
                )
            }
        } else {
            SleepChart(
                sessions = completed.take(7),
                tz = tz,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
            )

            Surface(
                shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                color = c.surface,
                border = BorderStroke(1.dp, c.border),
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    completed.forEachIndexed { idx, s ->
                        SleepSessionRow(
                            session = s,
                            tz = tz,
                            showDivider = idx < completed.lastIndex,
                            onDelete = { pendingDeleteNightId = s.nightId }
                        )
                    }
                }
            }
        }

        if (healthConnectSessions.isNotEmpty()) {
            Column(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.health_connect_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text
                )
                Text(
                    text = stringResource(R.string.health_connect_read_only_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted
                )
                healthConnectSessions.sortedByDescending { it.start }.forEach { session ->
                    val formatter = SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).apply {
                        timeZone = TimeZone.getDefault()
                    }
                    val startMs = session.start.toEpochMilli()
                    val endMs = session.end.toEpochMilli()
                    val durationMinutes = ((endMs - startMs) / 60_000L).coerceAtLeast(0L)
                    Surface(
                        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                        color = c.surface,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = session.title?.takeIf { it.isNotBlank() }
                                    ?: formatter.format(Date(startMs)),
                                style = MaterialTheme.typography.titleSmall,
                                color = c.text
                            )
                            Text(
                                text = "${formatter.format(Date(startMs))} – ${formatter.format(Date(endMs))} · " +
                                    stringResource(
                                        R.string.sleep_duration_hm,
                                        (durationMinutes / 60L).toInt(),
                                        String.format(Locale.ROOT, "%02d", durationMinutes % 60L)
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.muted
                            )
                            Text(
                                text = stringResource(
                                    R.string.health_connect_data_summary,
                                    1,
                                    session.stages.size,
                                    session.heartRate.size,
                                    session.oxygenSaturation.size,
                                    session.respiratoryRate.size
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = c.text
                            )
                            Text(
                                text = session.dataOrigin,
                                style = MaterialTheme.typography.labelSmall,
                                color = c.muted
                            )
                        }
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(12.dp))
    }

    pendingDeleteNightId?.let { nightId ->
        AlertDialog(
            onDismissRequest = { pendingDeleteNightId = null },
            title = { Text(stringResource(R.string.sleep_delete_confirm_title)) },
            text = { Text(stringResource(R.string.sleep_delete_confirm_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteNightId = null
                        onDeleteSession(nightId)
                    },
                    modifier = Modifier.testTag("sleep_delete_confirm_button")
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteNightId = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun SleepMetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            TimeDisplay(
                text = value,
                fontSize = 22.sp,
                color = c.text,
                horizontalScale = 0.9f,
                letterSpacing = (-0.5).sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = label, style = MaterialTheme.typography.labelSmall, color = c.muted, maxLines = 2)
        }
    }
}

@Composable
private fun SleepChart(
    sessions: List<ModelSleepSession>,
    tz: TimeZone,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val activeLocale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
        ?: Locale.getDefault()
    val dayFmt = SimpleDateFormat("EE", activeLocale).apply { timeZone = tz }
    val maxHours = sessions.maxOfOrNull { (it.wakeEpochMs!! - it.bedEntryEpochMs) / 3_600_000.0 }?.coerceAtLeast(8.0) ?: 9.0

    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, c.border),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(156.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            sessions.asReversed().forEach { s ->
                val hours = (s.wakeEpochMs!! - s.bedEntryEpochMs) / 3_600_000.0
                val frac = (hours / maxHours).toFloat().coerceIn(0.15f, 1f)
                val wakeMs = requireNotNull(s.wakeEpochMs)
                val dayLabel = dayFmt.format(Date(wakeMs))
                val durationMinutes = ((wakeMs - s.bedEntryEpochMs) / 60_000L).coerceAtLeast(0L)
                val durationLabel = stringResource(
                    R.string.sleep_duration_hm,
                    (durationMinutes / 60L).toInt(),
                    String.format(Locale.ROOT, "%02d", durationMinutes % 60L)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) {
                            contentDescription = "$dayLabel, $durationLabel"
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.72f)
                                .fillMaxHeight(frac)
                                .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                                .background(
                                    Brush.verticalGradient(
                                        listOf(c.secondary, c.secondary.copy(alpha = 0.35f))
                                    )
                                )
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = dayLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = c.muted
                    )
                }
            }
        }
    }
}

@Composable
private fun SleepSessionRow(
    session: ModelSleepSession,
    tz: TimeZone,
    showDivider: Boolean,
    onDelete: () -> Unit
) {
    val c = DaylightTheme.colors
    val activeLocale = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]
        ?: Locale.getDefault()
    val dateFmt = SimpleDateFormat("d MMM", activeLocale).apply { timeZone = tz }
    val timeFmt = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = tz }
    val wakeMs = session.wakeEpochMs ?: session.bedEntryEpochMs
    val durMin = ((wakeMs - session.bedEntryEpochMs) / 60_000L).toInt().coerceAtLeast(0)
    val badgeTone = when {
        session.source.equals("PSG", ignoreCase = true) -> BadgeTone.TEAL
        session.source.equals("manual_sleep_onset", ignoreCase = true) ||
            session.source.equals("manual_session", ignoreCase = true) ||
            session.source.equals("health_connect", ignoreCase = true) -> BadgeTone.ACCENT
        else -> BadgeTone.WARNING
    }
    val sourceLabel = when (session.source) {
        "PSG" -> "PSG"
        "manual_sleep_onset", "manual_session" -> stringResource(R.string.sleep_source_manual)
        "health_connect" -> stringResource(R.string.sleep_source_health_connect)
        else -> stringResource(R.string.sleep_source_estimate)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = dateFmt.format(Date(wakeMs)),
                    style = MaterialTheme.typography.titleSmall,
                    color = c.text
                )
                Text(
                    text = "${timeFmt.format(Date(session.bedEntryEpochMs))} – ${timeFmt.format(Date(wakeMs))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.muted
                )
            }
            Text(
                text = stringResource(R.string.sleep_duration_hm, durMin / 60, String.format(Locale.ROOT, "%02d", durMin % 60)),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = c.text
            )
            StatusBadge(text = sourceLabel, tone = badgeTone)
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("sleep_delete_${session.nightId}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = stringResource(
                        R.string.sleep_delete_named_cd,
                        dateFmt.format(Date(wakeMs))
                    ),
                    tint = c.muted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (showDivider) {
            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(c.border.copy(alpha = 0.65f)))
        }
    }
}
