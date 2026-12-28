package com.example.feature.alarms

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.design.BadgeTone
import com.example.design.DaylightTheme
import com.example.design.StatusBadge
import com.example.design.TimeDisplay
import com.example.domain.AlarmItem
import com.example.platform.AlarmQuestPrompt
import com.example.domain.ClockFormat
import com.example.domain.TimeFormatting
import com.example.platform.ActiveAlarmAudioStatus
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure monotonic visual state calculator for AlarmRingingOverlay (DL-081).
 * Bounded digit stretch/drift stays crisp on every device size and locale without jitter.
 */
object AlarmRingingMotion {
    // Keep the visual Dawn progression synchronized with AlarmRingPlayer's 45 s fade.
    const val DAWN_RAMP_DURATION_MS: Long = 45_000L

    private val beatEasing = CubicBezierEasing(0.22f, 0.0f, 0.25f, 1.0f)

    data class Frame(
        val elapsedSecondsWhole: Long,
        val dawnProgress: Float,
        val digitScaleY: Float,
        val digitOffsetYPx: Float,
        val glowAlpha: Float,
        val glowScale: Float
    )

    fun compute(
        elapsedMs: Long,
        dawnMode: Boolean,
        reduceMotion: Boolean
    ): Frame {
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        val wholeSec = safeElapsed / 1_000L
        val dawnProgress = if (dawnMode) {
            (safeElapsed.toFloat() / DAWN_RAMP_DURATION_MS.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

        if (reduceMotion) {
            return Frame(
                elapsedSecondsWhole = wholeSec,
                dawnProgress = dawnProgress,
                digitScaleY = 1.0f,
                digitOffsetYPx = 0.0f,
                glowAlpha = if (dawnMode) 0.28f + 0.34f * dawnProgress else 0.24f,
                glowScale = 1.0f
            )
        }

        // Bounded vertical spread grows one second at a time over a four-second
        // expansion, then relaxes over four seconds. This avoids the old two-second
        // direction flip that looked like jitter instead of gradual expansion.
        val spreadPhase = (safeElapsed % 8_000L).toFloat() / 8_000f
        val spreadProgress = if (spreadPhase <= 0.5f) {
            spreadPhase * 2f
        } else {
            (1f - spreadPhase) * 2f
        }
        val easedSpread = beatEasing.transform(spreadProgress.coerceIn(0f, 1f))
        val breathing = 0.5f + 0.5f * sin((safeElapsed / 1_000.0) * PI).toFloat()

        val stretchRange = if (dawnMode) 0.055f else 0.075f
        val digitScaleY = (1.0f + easedSpread * stretchRange).coerceIn(1.0f, 1.10f)
        val digitOffsetYPx = (easedSpread * if (dawnMode) 8f else 10f).coerceIn(0f, 12f)
        val glowAlpha = if (dawnMode) {
            (0.24f + 0.44f * dawnProgress + 0.06f * breathing).coerceIn(0.18f, 0.78f)
        } else {
            (0.20f + 0.12f * breathing).coerceIn(0.16f, 0.38f)
        }
        val glowScale = (0.92f + 0.18f * breathing + if (dawnMode) 0.16f * dawnProgress else 0f)
            .coerceIn(0.88f, 1.32f)

        return Frame(
            elapsedSecondsWhole = wholeSec,
            dawnProgress = dawnProgress,
            digitScaleY = digitScaleY,
            digitOffsetYPx = digitOffsetYPx,
            glowAlpha = glowAlpha,
            glowScale = glowScale
        )
    }

    data class Palette(
        val topCenter: Color,
        val mid: Color,
        val outer: Color,
        val halo: Color,
        val primaryText: Color,
        val secondaryText: Color,
        val stopContainer: Color,
        val stopContent: Color,
        val snoozeBorder: Color,
        val snoozeContainer: Color,
        val snoozeContent: Color
    )

    private val nightCenter = Color(0xFF1A1026)
    private val nightMid = Color(0xFF120B1C)
    private val nightOuter = Color(0xFF09060E)

    private val roseCenter = Color(0xFF8E3B56)
    private val roseMid = Color(0xFF421C35)
    private val roseOuter = Color(0xFF180C1C)

    private val amberCenter = Color(0xFFE07D5C)
    private val amberMid = Color(0xFF7D3341)
    private val amberOuter = Color(0xFF28121E)

    private val warmCenter = Color(0xFFF6C9A5)
    private val warmMid = Color(0xFFC56D5C)
    private val warmOuter = Color(0xFF482026)

    fun resolvePalette(dawnMode: Boolean, dawnProgress: Float): Palette {
        if (!dawnMode) {
            return Palette(
                topCenter = Color(0xFF4B2D50),
                mid = Color(0xFF211527),
                outer = Color(0xFF0F0C16),
                halo = Color(0xFFFF8296),
                primaryText = Color(0xFFFFF3FA),
                secondaryText = Color(0xFFD8C4D8),
                stopContainer = Color(0xFFFF8296),
                stopContent = Color(0xFF451020),
                snoozeBorder = Color(0x45FFFFFF),
                snoozeContainer = Color(0x28FFFFFF),
                snoozeContent = Color.White
            )
        }
        val p = dawnProgress.coerceIn(0f, 1f)
        val (center, mid, outer) = when {
            p < 0.35f -> {
                val t = p / 0.35f
                Triple(lerp(nightCenter, roseCenter, t), lerp(nightMid, roseMid, t), lerp(nightOuter, roseOuter, t))
            }
            p < 0.72f -> {
                val t = (p - 0.35f) / 0.37f
                Triple(lerp(roseCenter, amberCenter, t), lerp(roseMid, amberMid, t), lerp(roseOuter, amberOuter, t))
            }
            else -> {
                val t = (p - 0.72f) / 0.28f
                Triple(lerp(amberCenter, warmCenter, t), lerp(amberMid, warmMid, t), lerp(amberOuter, warmOuter, t))
            }
        }
        val halo = lerp(Color(0xFFFF7F8D), Color(0xFFFFDFB0), p)
        // High-contrast light ink throughout; shift slightly warmer dark ink on button when background brightens
        val primaryText = lerp(Color(0xFFFFF5FA), Color(0xFF2B1218), (p - 0.65f).coerceAtLeast(0f) / 0.35f * 0.85f)
        val secondaryText = lerp(Color(0xFFE7CEDB), Color(0xFF4A2029), (p - 0.65f).coerceAtLeast(0f) / 0.35f * 0.85f)
        val stopBg = lerp(Color(0xFFFF8A7A), Color(0xFF3E161E), (p - 0.65f).coerceAtLeast(0f) / 0.35f)
        val stopFg = lerp(Color(0xFF3E0F18), Color(0xFFFFF2EA), (p - 0.65f).coerceAtLeast(0f) / 0.35f)
        val snoozeBg = lerp(Color(0x28FFFFFF), Color(0x382B1218), (p - 0.65f).coerceAtLeast(0f) / 0.35f)
        val snoozeBorder = lerp(Color(0x48FFFFFF), Color(0x663E161E), (p - 0.65f).coerceAtLeast(0f) / 0.35f)
        val snoozeFg = lerp(Color.White, Color(0xFFFFF2EA), (p - 0.65f).coerceAtLeast(0f) / 0.35f)
        return Palette(
            topCenter = center,
            mid = mid,
            outer = outer,
            halo = halo,
            primaryText = primaryText,
            secondaryText = secondaryText,
            stopContainer = stopBg,
            stopContent = stopFg,
            snoozeBorder = snoozeBorder,
            snoozeContainer = snoozeBg,
            snoozeContent = snoozeFg
        )
    }
}

@Composable
fun AlarmRingingOverlay(
    alarm: AlarmItem,
    clockFormat: ClockFormat,
    startedAtElapsedMs: Long = 0L,
    audioStatus: ActiveAlarmAudioStatus = ActiveAlarmAudioStatus.PLAYING,
    notificationPosted: Boolean = true,
    questPrompt: AlarmQuestPrompt? = null,
    questGenerationToken: Long = questPrompt?.generationToken ?: 0L,
    questSolved: Boolean = false,
    questRecoveryArmed: Boolean = false,
    questFeedback: String? = null,
    onQuestSubmit: (Long, Long, String) -> Unit = { _, _, _ -> },
    onArmQuestRecovery: (Long, Long) -> Unit = { _, _ -> },
    onConfirmQuestRecovery: (Long, Long) -> Unit = { _, _ -> },
    onSnoozeForGeneration: ((Long, Long) -> Unit)? = null,
    onStopForGeneration: ((Long, Long) -> Unit)? = null,
    onSnooze: () -> Unit,
    onStop: () -> Unit,
    elapsedOverrideMsForTest: Long? = null
) {
    val reduceMotion = DaylightTheme.scale.reduceMotion
    var frameElapsedMs by remember(alarm.id, startedAtElapsedMs) {
        mutableLongStateOf(elapsedOverrideMsForTest ?: 0L)
    }

    if (elapsedOverrideMsForTest == null) {
        LaunchedEffect(alarm.id, startedAtElapsedMs, reduceMotion, alarm.dawnMode) {
            val originMs = if (startedAtElapsedMs > 0L) startedAtElapsedMs else android.os.SystemClock.elapsedRealtime()
            while (true) {
                val now = android.os.SystemClock.elapsedRealtime()
                frameElapsedMs = (now - originMs).coerceAtLeast(0L)
                if (reduceMotion && !alarm.dawnMode) {
                    kotlinx.coroutines.delay(1_000L)
                } else {
                    withFrameMillis { }
                }
            }
        }
    } else {
        frameElapsedMs = elapsedOverrideMsForTest
    }

    val motion = remember(frameElapsedMs, alarm.dawnMode, reduceMotion) {
        AlarmRingingMotion.compute(
            elapsedMs = frameElapsedMs,
            dawnMode = alarm.dawnMode,
            reduceMotion = reduceMotion
        )
    }
    val palette = remember(alarm.dawnMode, motion.dawnProgress) {
        AlarmRingingMotion.resolvePalette(alarm.dawnMode, motion.dawnProgress)
    }

    val secondaryPulse = if (reduceMotion) 1f else {
        val transition = rememberInfiniteTransition(label = "ring_secondary_glow")
        transition.animateFloat(
            initialValue = 0.94f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200),
                repeatMode = RepeatMode.Reverse
            ),
            label = "ring_secondary_glow_scale"
        ).value
    }

    val parts = remember(alarm.hour24, alarm.minute, clockFormat) {
        TimeFormatting.formatAlarmDisplay(alarm.hour24, alarm.minute, clockFormat)
    }
    val displayLabel = alarm.label.ifBlank { stringResource(R.string.alarm_default_label) }
    var questAnswer by remember(alarm.id, questPrompt?.generationToken) { mutableStateOf("") }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(palette.topCenter, palette.mid, palette.outer),
                    radius = 1400f
                )
            )
            .testTag(if (alarm.dawnMode) "ringing_overlay_dawn" else "ringing_overlay_normal"),
        contentAlignment = Alignment.Center
    ) {
        val compactHeight = maxHeight < 560.dp
        val haloSize = (minOf(maxWidth, maxHeight) * 0.85f).coerceIn(220.dp, 420.dp)

        // Atmospheric breathing halo
        Box(
            modifier = Modifier
                .size(haloSize)
                .graphicsLayer {
                    scaleX = motion.glowScale * secondaryPulse
                    scaleY = motion.glowScale * secondaryPulse
                    alpha = motion.glowAlpha
                }
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(palette.halo, Color.Transparent)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = if (compactHeight) 18.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusBadge(
                    text = stringResource(
                        when {
                            audioStatus == ActiveAlarmAudioStatus.ERROR -> R.string.alarm_ringing_delivery_failed_badge
                            alarm.dawnMode -> R.string.alarm_dawn_ringing_badge
                            else -> R.string.notif_alarm_ringing_now
                        }
                    ),
                    tone = BadgeTone.ACCENT
                )
                if (audioStatus == ActiveAlarmAudioStatus.VIBRATING_ONLY ||
                    audioStatus == ActiveAlarmAudioStatus.ERROR ||
                    !notificationPosted
                ) {
                    Text(
                        text = when {
                            !notificationPosted -> stringResource(R.string.alarm_ringing_no_notif_hint)
                            audioStatus == ActiveAlarmAudioStatus.VIBRATING_ONLY -> stringResource(R.string.alarm_ringing_vibrate_fallback)
                            else -> stringResource(R.string.alarm_ringing_audio_error_hint)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.secondaryText,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("ringing_delivery_warning")
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    val baseSp = (maxWidth.value * if (compactHeight) 0.22f else 0.27f)
                        .coerceIn(52f, 122f)
                    TimeDisplay(
                        text = parts.numerals,
                        fontSize = baseSp.sp,
                        color = palette.primaryText,
                        accessibilityLabel = parts.accessibilityText,
                        horizontalScale = 0.84f,
                        letterSpacing = (-baseSp * 0.03f).sp,
                        transformOrigin = TransformOrigin(0.5f, 0.5f),
                        modifier = Modifier
                            .graphicsLayer {
                                scaleY = motion.digitScaleY
                                translationY = motion.digitOffsetYPx
                            }
                            .testTag("ringing_time_display")
                    )
                }
                if (parts.period.isNotBlank()) {
                    Text(
                        text = parts.period,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.secondaryText,
                        letterSpacing = 1.5.sp,
                        modifier = Modifier.testTag("ringing_period_label")
                    )
                }
                Spacer(modifier = Modifier.height(if (compactHeight) 8.dp else 14.dp))
                Text(
                    text = displayLabel,
                    fontSize = if (compactHeight) 17.sp else 21.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.primaryText,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .padding(horizontal = 8.dp)
                        .testTag("ringing_alarm_label")
                )
                if (alarm.questEnabled) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.alarm_quest_prompt),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.primaryText,
                        textAlign = TextAlign.Center
                    )
                    if (questPrompt != null) {
                        Text(
                            text = stringResource(R.string.alarm_quest_difficulty) + ": " + stringResource(
                                when (questPrompt.difficulty) {
                                    com.example.domain.AlarmQuestDifficulty.EASY -> R.string.alarm_quest_easy
                                    com.example.domain.AlarmQuestDifficulty.MEDIUM -> R.string.alarm_quest_medium
                                    com.example.domain.AlarmQuestDifficulty.HARD -> R.string.alarm_quest_hard
                                }
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.secondaryText,
                            modifier = Modifier.testTag("ringing_quest_difficulty")
                        )
                        Text(
                            text = questPrompt.expression,
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = palette.primaryText,
                            modifier = Modifier.testTag("ringing_quest_expression")
                        )
                        OutlinedTextField(
                            value = questAnswer,
                            onValueChange = { value ->
                                if (value.length <= 8 && value.all { it.isDigit() || it == '-' || it.isWhitespace() }) {
                                    questAnswer = value
                                }
                            },
                            label = { Text(stringResource(R.string.alarm_quest_answer)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ringing_quest_answer")
                        )
                        Button(
                            onClick = { onQuestSubmit(questPrompt.alarmId, questPrompt.generationToken, questAnswer) },
                            enabled = questAnswer.isNotBlank() && !questSolved,
                            modifier = Modifier.testTag("ringing_quest_submit")
                        ) { Text(stringResource(R.string.alarm_quest_submit)) }
                        questFeedback?.let { feedback ->
                            Text(
                                text = feedback,
                                color = palette.secondaryText,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.testTag("ringing_quest_feedback")
                            )
                        }
                    } else {
                        Text(
                            text = questFeedback ?: stringResource(R.string.alarm_quest_corrupt),
                            color = palette.secondaryText,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("ringing_quest_unavailable")
                        )
                    }
                    if (!questSolved) {
                        Text(
                            text = stringResource(R.string.alarm_quest_recovery),
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.secondaryText
                        )
                        Text(
                            text = stringResource(R.string.alarm_quest_recovery_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText,
                            textAlign = TextAlign.Center
                        )
                        OutlinedButton(
                            onClick = {
                                if (questRecoveryArmed) onConfirmQuestRecovery(alarm.id, questGenerationToken)
                                else onArmQuestRecovery(alarm.id, questGenerationToken)
                            },
                            modifier = Modifier.testTag(
                                if (questRecoveryArmed) "ringing_quest_recovery_confirm" else "ringing_quest_recovery_arm"
                            )
                        ) {
                            Text(stringResource(
                                if (questRecoveryArmed) R.string.alarm_quest_recovery_confirm
                                else R.string.alarm_quest_recovery_arm
                            ))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onSnoozeForGeneration?.invoke(alarm.id, questGenerationToken) ?: onSnooze()
                    },
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, palette.snoozeBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = palette.snoozeContainer,
                        contentColor = palette.snoozeContent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .testTag("ringing_snooze_button")
                ) {
                    Text(
                        text = stringResource(R.string.alarm_snooze_button, alarm.snoozeMinutes),
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = {
                        onStopForGeneration?.invoke(alarm.id, questGenerationToken) ?: onStop()
                    },
                    enabled = !alarm.questEnabled || questSolved,
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.stopContainer,
                        contentColor = palette.stopContent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(64.dp)
                        .testTag("ringing_stop_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_stop),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
