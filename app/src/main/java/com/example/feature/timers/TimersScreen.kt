package com.example.feature.timers

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.AppReferenceData
import com.example.design.BadgeTone
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.StatusBadge
import com.example.design.TimeDisplay
import com.example.design.UiBodyFontFamily
import com.example.domain.TimeFormatting
import com.example.domain.TimerItem
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun TimersScreen(
    timers: List<TimerItem>,
    onToggleTimer: (Long) -> Unit,
    onResetTimer: (Long) -> Unit,
    onDeleteTimer: (Long) -> Unit,
    onOpenEditor: () -> Unit,
    onAddPreset: (Int) -> Unit,
    isAddingTimer: Boolean = false,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TimerGrid(
            timers = timers,
            onToggleTimer = onToggleTimer,
            onResetTimer = onResetTimer,
            onDeleteTimer = onDeleteTimer,
            onOpenEditor = onOpenEditor,
            modifier = Modifier.widthIn(max = 1400.dp).fillMaxWidth()
        )

        // Quick preset buttons
        Row(
            modifier = Modifier.widthIn(max = 1400.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppReferenceData.timerPresetsSeconds.forEach { sec ->
                Surface(
                    onClick = { onAddPreset(sec) },
                    enabled = !isAddingTimer,
                    shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
                    color = c.surface2,
                    border = BorderStroke(1.dp, c.border),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("timer_preset_$sec")
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.timer_preset_label, sec / 60),
                            fontFamily = UiBodyFontFamily,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.timer_quick_start),
                            style = MaterialTheme.typography.labelSmall,
                            color = c.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
fun TimerGrid(
    timers: List<TimerItem>,
    onToggleTimer: (Long) -> Unit,
    onResetTimer: (Long) -> Unit,
    onDeleteTimer: (Long) -> Unit,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = 12.dp
        val columns = when {
            maxWidth >= 960.dp -> 4
            maxWidth >= 640.dp -> 3
            maxWidth >= 300.dp -> 2
            else -> 1
        }
        // Build list of slots: timers + add tile
        val totalSlots = timers.size + 1
        val rows = (totalSlots + columns - 1) / columns

        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap)
                ) {
                    for (col in 0 until columns) {
                        val idx = r * columns + col
                        when {
                            idx < timers.size -> {
                                val t = timers[idx]
                                TimerCard(
                                    timer = t,
                                    onToggle = { onToggleTimer(t.id) },
                                    onReset = { onResetTimer(t.id) },
                                    onDelete = { onDeleteTimer(t.id) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            idx == timers.size -> {
                                TimerAddTile(
                                    onClick = onOpenEditor,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            else -> Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TimerCard(
    timer: TimerItem,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    var showDeleteConfirmation by remember(timer.id) { mutableStateOf(false) }
    val progress = if (timer.totalSeconds > 0) {
        (timer.remainingSeconds.toFloat() / timer.totalSeconds.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.surface,
        border = BorderStroke(1.dp, if (timer.running) c.accent.copy(alpha = 0.65f) else c.border),
        modifier = modifier
            .height(232.dp)
            .testTag("timer_card_${timer.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = timer.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { showDeleteConfirmation = true },
                    modifier = Modifier.testTag("timer_delete_${timer.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.timer_delete_cd, timer.name),
                        tint = c.muted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            TimerTimeDisplay(
                remainingSeconds = timer.remainingSeconds,
                color = if (timer.running) c.accent else c.text
            )

            TimerProgress(
                progress = progress,
                running = timer.running
            )

            TimerControls(
                totalLabel = TimeFormatting.formatDuration(timer.totalSeconds),
                running = timer.running,
                timerName = timer.name,
                timerId = timer.id,
                onReset = onReset,
                onToggle = onToggle
            )
        }
    }

    if (showDeleteConfirmation) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmation = false },
            title = { Text(stringResource(R.string.timer_delete_confirm_title)) },
            text = { Text(stringResource(R.string.timer_delete_confirm_message, timer.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmation = false
                        onDelete()
                    },
                    modifier = Modifier.testTag("timer_delete_confirm_button")
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
fun TimerTimeDisplay(
    remainingSeconds: Int,
    color: Color,
    modifier: Modifier = Modifier
) {
    val text = TimeFormatting.formatDuration(remainingSeconds)
    val fontSize = if (text.length > 5) 38.sp else 50.sp
    TimeDisplay(
        text = text,
        fontSize = fontSize,
        color = color,
        horizontalScale = 0.88f,
        letterSpacing = (-1.5).sp,
        modifier = modifier
    )
}

@Composable
fun TimerProgress(
    progress: Float,
    running: Boolean,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = if (reduceMotion) tween(0) else tween(220),
        label = "timer_progress"
    )
    val targetAmplitude = if (running && animatedProgress > 0.005f) 1f else 0f
    val amplitudeFactor by animateFloatAsState(
        targetValue = targetAmplitude,
        animationSpec = if (reduceMotion) tween(0) else tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "timer_wave_amplitude"
    )
    val phase = if (amplitudeFactor > 0.001f && !reduceMotion) {
        val transition = rememberInfiniteTransition(label = "timer_wave")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "timer_wave_phase"
        )
        value
    } else 0f

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp)
    ) {
        val strokePx = 4.dp.toPx()
        val halfStroke = strokePx * 0.5f
        val startX = halfStroke
        val endX = (size.width - halfStroke).coerceAtLeast(startX + 1f)
        val spanX = (endX - startX).coerceAtLeast(1f)
        val midY = size.height * 0.5f
        val fillEndX = startX + spanX * animatedProgress.coerceIn(0f, 1f)
        val ampPx = 2.8.dp.toPx() * amplitudeFactor
        val wavelengthPx = 22.dp.toPx().coerceAtLeast(8f)
        val gapPx = 5.dp.toPx()

        if (animatedProgress <= 0.002f) {
            drawLine(
                color = c.surface3,
                start = Offset(startX, midY),
                end = Offset(endX, midY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
            return@Canvas
        }

        val trackStartX = (fillEndX + gapPx).coerceAtMost(endX)
        if (trackStartX < endX - 1f) {
            drawLine(
                color = c.surface3,
                start = Offset(trackStartX, midY),
                end = Offset(endX, midY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        if (ampPx < 0.08f) {
            drawLine(
                color = c.accent,
                start = Offset(startX, midY),
                end = Offset(fillEndX, midY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        } else {
            val stepPx = 2.dp.toPx().coerceAtLeast(1.5f)
            val twoPiOverWave = (2.0 * PI / wavelengthPx).toFloat()
            val path = Path()
            var x = startX
            var first = true
            while (x < fillEndX) {
                val y = midY + sin((x - startX) * twoPiOverWave - phase) * ampPx
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += stepPx
            }
            val endY = midY + sin((fillEndX - startX) * twoPiOverWave - phase) * ampPx
            if (first) {
                path.moveTo(fillEndX, endY)
            } else {
                path.lineTo(fillEndX, endY)
            }
            drawPath(
                path = path,
                color = c.accent,
                style = Stroke(
                    width = strokePx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

@Composable
fun TimerControls(
    totalLabel: String,
    running: Boolean,
    timerName: String,
    timerId: Long,
    onReset: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = totalLabel,
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onReset,
                modifier = Modifier.testTag("timer_reset_$timerId")
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(c.surface2)
                        .border(1.dp, c.border, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.timer_reset_cd, timerName),
                        tint = c.text,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            IconButton(
                onClick = onToggle,
                modifier = Modifier.testTag("timer_toggle_$timerId")
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(c.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (running) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(
                            if (running) R.string.timer_pause_named_cd else R.string.timer_start_named_cd,
                            timerName
                        ),
                        tint = c.accentText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TimerAddTile(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(DaylightTheme.shapes.cardRadius),
        color = c.accent.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
        modifier = modifier
            .height(232.dp)
            .testTag("timer_add_tile")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.timer_add),
                style = MaterialTheme.typography.titleSmall,
                color = c.accent
            )
        }
    }
}

@Composable
fun TimerEditorSheet(
    name: String,
    minutesText: String,
    onNameChange: (String) -> Unit,
    onMinutesChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DaylightTextField(
            value = name,
            onValueChange = onNameChange,
            label = stringResource(R.string.timer_field_name),
            modifier = Modifier.testTag("timer_name_input")
        )
        DaylightTextField(
            value = minutesText,
            onValueChange = { raw -> onMinutesChange(raw.filter { it.isDigit() }) },
            label = stringResource(R.string.timer_field_minutes),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.testTag("timer_minutes_input")
        )
    }
}

@Composable
fun TimerCompletionOverlay(
    timer: TimerItem,
    onRepeat: () -> Unit,
    onDismiss: () -> Unit
) {
    val reduceMotion = DaylightTheme.scale.reduceMotion
    val pulseScale = if (reduceMotion) 1f else {
        val t = rememberInfiniteTransition(label = "timer_done")
        t.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
            label = "timer_done_scale"
        ).value
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF4B2D50), Color(0xFF211527), Color(0xFF0F0C16)),
                    radius = 1200f
                )
            )
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(320.dp)
                .graphicsLayer { scaleX = pulseScale; scaleY = pulseScale }
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(Color(0x38FF8296), Color.Transparent)))
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            StatusBadge(text = stringResource(R.string.timer_finished_badge), tone = BadgeTone.WARNING)
            Spacer(modifier = Modifier.height(18.dp))
            TimeDisplay(
                text = "00:00",
                fontSize = 112.sp,
                color = Color(0xFFFFF3FA),
                transformOrigin = TransformOrigin(0.5f, 0.5f)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = timer.name,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFFFFF3FA)
            )
            Spacer(modifier = Modifier.height(38.dp))
            Row(
                modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedButton(
                    onClick = onRepeat,
                    shape = RoundedCornerShape(22.dp),
                    border = BorderStroke(1.dp, Color(0x38FFFFFF)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0x24FFFFFF),
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(1f).height(60.dp).testTag("timer_done_repeat")
                ) {
                    Text(stringResource(R.string.action_repeat), fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(22.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFFF8296),
                        contentColor = Color(0xFF451020)
                    ),
                    modifier = Modifier.weight(1f).height(60.dp).testTag("timer_done_dismiss")
                ) {
                    Text(stringResource(R.string.action_done), fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
