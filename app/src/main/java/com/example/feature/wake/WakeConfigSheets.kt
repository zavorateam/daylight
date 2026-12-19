package com.example.feature.wake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.WakeConfigEntity
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.DaylightTimePickerDialog
import com.example.design.PillChip
import com.example.domain.ClockFormat
import com.example.domain.WakeUiState
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.round

@Composable
fun WakeConfigSheet(
    wake: WakeUiState,
    clockFormat: ClockFormat = ClockFormat.H24,
    onSetPhaseAnchor: (hour24: Int, minute: Int) -> Unit,
    onClearPhaseAnchor: () -> Unit,
    onUpdateConfig: ((WakeConfigEntity) -> WakeConfigEntity) -> Unit
) {
    val c = DaylightTheme.colors
    var showAnchorPicker by remember { mutableStateOf(false) }

    if (showAnchorPicker) {
        val initMin = wake.phaseOriginAtEpochMs?.let { ms ->
            val cal = Calendar.getInstance(TimeZone.getTimeZone(wake.timezone)).apply { timeInMillis = ms }
            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        } ?: 22 * 60
        DaylightTimePickerDialog(
            title = stringResource(R.string.wake_process_c_title),
            initialHour24 = initMin / 60,
            initialMinute = initMin % 60,
            is24Hour = clockFormat == ClockFormat.H24,
            onDismiss = { showAnchorPicker = false },
            onConfirm = { h, m ->
                onSetPhaseAnchor(h, m)
                showAnchorPicker = false
            }
        )
    }

    val bedMaxDist = wake.roomDepthM.coerceAtLeast(1.0).toFloat()
    val bedDistSteps = (((bedMaxDist - 0.3f) / 0.1f).toInt() - 1).coerceIn(0, 99)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // ===== Room, window, bed & location geometry =====
        Text(
            text = stringResource(R.string.wake_room_section),
            style = MaterialTheme.typography.titleSmall,
            color = c.accent
        )

        var addressDraft by remember { mutableStateOf(wake.addressLabel) }
        LaunchedEffect(wake.addressLabel) {
            if (addressDraft != wake.addressLabel) addressDraft = wake.addressLabel
        }
        DaylightTextField(
            value = addressDraft,
            onValueChange = { next ->
                addressDraft = next
                onUpdateConfig { it.copy(addressLabel = next) }
            },
            label = stringResource(R.string.wake_cfg_address_label),
            modifier = Modifier.testTag("wake_cfg_address_input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DecimalParamField(
                label = stringResource(R.string.integration_lat_label),
                value = wake.latitudeDeg,
                range = -90.0..90.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_lat_input",
                onValidValue = { v -> onUpdateConfig { it.copy(latitudeDeg = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.integration_lon_label),
                value = wake.longitudeDeg,
                range = -180.0..180.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_lon_input",
                onValidValue = { v -> onUpdateConfig { it.copy(longitudeDeg = v) } }
            )
            IntParamField(
                label = stringResource(R.string.wake_cfg_floor_label),
                value = wake.floorIndex,
                range = -2..150,
                modifier = Modifier.weight(0.7f),
                testTag = "wake_cfg_floor_input",
                onValidValue = { v -> onUpdateConfig { it.copy(floorIndex = v) } }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_room_width_label),
                value = wake.roomWidthM,
                range = 1.0..25.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_room_width_input",
                onValidValue = { v -> onUpdateConfig { it.copy(roomWidthM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_room_depth_label),
                value = wake.roomDepthM,
                range = 1.0..25.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_room_depth_input",
                onValidValue = { v ->
                    onUpdateConfig {
                        it.copy(
                            roomDepthM = v,
                            bedDistanceFromWindowM = it.bedDistanceFromWindowM.coerceAtMost(v)
                        )
                    }
                }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_room_height_label),
                value = wake.roomHeightM,
                range = 1.8..8.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_room_height_input",
                onValidValue = { v -> onUpdateConfig { it.copy(roomHeightM = v) } }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_window_width_label),
                value = wake.windowWidthM,
                range = 0.2..12.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_width_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowWidthM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_window_height_label),
                value = wake.windowHeightM,
                range = 0.2..6.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_height_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowHeightM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_window_sill_label),
                value = wake.windowSillHeightM,
                range = 0.0..3.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_sill_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowSillHeightM = v) } }
            )
        }

        DecimalParamField(
            label = stringResource(R.string.wake_cfg_bed_dist, wake.bedDistanceFromWindowM),
            value = wake.bedDistanceFromWindowM,
            range = 0.3..wake.roomDepthM.coerceAtLeast(1.0),
            testTag = "wake_cfg_bed_dist_input",
            onValidValue = { v -> onUpdateConfig { it.copy(bedDistanceFromWindowM = v) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_bed_dist_slider, wake.roomDepthM),
            value = wake.bedDistanceFromWindowM.toFloat().coerceIn(0.3f, bedMaxDist),
            range = 0.3f..bedMaxDist,
            steps = bedDistSteps,
            onChange = { v -> onUpdateConfig { it.copy(bedDistanceFromWindowM = round(v * 10.0) / 10.0) } }
        )

        SliderParam(
            label = stringResource(R.string.wake_cfg_azimuth, wake.windowAzimuthDeg),
            value = wake.windowAzimuthDeg.toFloat(),
            range = 0f..355f,
            steps = 70,
            onChange = { v -> onUpdateConfig { it.copy(windowAzimuthDeg = (round(v / 5f) * 5.0).coerceIn(0.0, 355.0)) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_transmittance, wake.windowTransmittance * 100),
            value = wake.windowTransmittance.toFloat(),
            range = 0.1f..1.0f,
            steps = 17,
            onChange = { v -> onUpdateConfig { it.copy(windowTransmittance = round(v * 20.0) / 20.0) } }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(stringResource(R.string.wake_cfg_room_light_title), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(stringResource(R.string.wake_cfg_room_light_desc), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Switch(
                checked = wake.useModelledRoomLight,
                onCheckedChange = { checked -> onUpdateConfig { it.copy(useModelledRoomLight = checked) } }
            )
        }

        HorizontalDivider(color = c.border)

        // ===== Physiological wake model parameters =====
        Text(
            text = stringResource(R.string.wake_model_section),
            style = MaterialTheme.typography.titleSmall,
            color = c.accent
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DecimalParamField(
                label = stringResource(R.string.wake_min_sleep_label),
                value = wake.minSleepHours,
                range = 3.0..wake.targetSleepHours.coerceAtLeast(3.0),
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_min_sleep_input",
                onValidValue = { v -> onUpdateConfig { it.copy(minSleepHours = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_target_sleep_label),
                value = wake.targetSleepHours,
                range = 4.0..12.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_target_sleep_input",
                onValidValue = { v ->
                    onUpdateConfig {
                        it.copy(
                            targetSleepHours = v,
                            minSleepHours = it.minSleepHours.coerceAtMost(v)
                        )
                    }
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_latency_mean_label),
                value = wake.latencyMeanMinutes,
                range = 0.0..90.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_latency_mean_input",
                onValidValue = { v -> onUpdateConfig { it.copy(latencyMeanMinutes = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_latency_sd_label),
                value = wake.latencySdMinutes,
                range = 0.0..45.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_latency_sd_input",
                onValidValue = { v -> onUpdateConfig { it.copy(latencySdMinutes = v) } }
            )
            IntParamField(
                label = stringResource(R.string.wake_cfg_last_act_label),
                value = wake.lastActivityOffsetMin,
                range = 0..120,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_last_act_input",
                onValidValue = { v -> onUpdateConfig { it.copy(lastActivityOffsetMin = v) } }
            )
        }

        SliderParam(
            label = stringResource(R.string.wake_cfg_tau_wake, wake.tauWakeHours),
            value = wake.tauWakeHours.toFloat(),
            range = 10f..30f,
            steps = 39,
            onChange = { v -> onUpdateConfig { it.copy(tauWakeHours = round(v * 2.0) / 2.0) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_tau_sleep, wake.tauSleepHours),
            value = wake.tauSleepHours.toFloat(),
            range = 1.0f..6.0f,
            steps = 49,
            onChange = { v -> onUpdateConfig { it.copy(tauSleepHours = round(v * 10.0) / 10.0) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_mc_samples, wake.simulationSamples),
            value = wake.simulationSamples.toFloat(),
            range = 500f..5000f,
            steps = 8,
            onChange = { v -> onUpdateConfig { it.copy(simulationSamples = ((round(v / 500f) * 500).toInt()).coerceIn(500, 5000)) } }
        )

        // Manual Process C biological phase anchor
        val anchorLabel = wake.phaseOriginAtEpochMs?.let { ms ->
            val cal = Calendar.getInstance(TimeZone.getTimeZone(wake.timezone)).apply { timeInMillis = ms }
            stringResource(
                R.string.wake_process_c_anchor_time,
                String.format(Locale.ROOT, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
            )
        } ?: stringResource(R.string.wake_process_c_off)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wake_process_c_title), style = MaterialTheme.typography.bodyMedium, color = c.text)
            Text(anchorLabel, style = MaterialTheme.typography.bodySmall, color = c.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    text = stringResource(R.string.wake_cfg_set_anchor),
                    variant = ActionVariant.SECONDARY,
                    onClick = { showAnchorPicker = true },
                    modifier = Modifier.weight(1f),
                    testTag = "wake_cfg_set_anchor_button"
                )
                if (wake.hasPhaseAnchor) {
                    ActionButton(
                        text = stringResource(R.string.ha_picker_clear),
                        variant = ActionVariant.GHOST,
                        onClick = onClearPhaseAnchor,
                        testTag = "wake_cfg_clear_anchor_button"
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(stringResource(R.string.wake_cfg_pop_prior_title), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(stringResource(R.string.wake_cfg_pop_prior_desc), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Switch(
                checked = wake.allowPopulationPriorAlignment,
                onCheckedChange = { checked -> onUpdateConfig { it.copy(allowPopulationPriorAlignment = checked) } }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun DecimalParamField(
    label: String,
    value: Double,
    range: ClosedFloatingPointRange<Double>,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    onValidValue: (Double) -> Unit
) {
    val formatted = remember(value) { formatDecimal(value) }
    var draft by remember { mutableStateOf(formatted) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(formatted) {
        val currentParsed = draft.replace(',', '.').toDoubleOrNull()
        if (currentParsed == null || kotlin.math.abs(currentParsed - value) > 0.0005) {
            draft = formatted
            isError = false
        }
    }

    DaylightTextField(
        value = draft,
        onValueChange = { next ->
            draft = next
            val parsed = next.trim().replace(',', '.').toDoubleOrNull()
            if (parsed != null && parsed in range) {
                isError = false
                onValidValue(parsed)
            } else {
                isError = next.isNotBlank()
            }
        },
        label = label,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = if (testTag != null) modifier.testTag(testTag) else modifier
    )
}

@Composable
private fun IntParamField(
    label: String,
    value: Int,
    range: IntRange,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    onValidValue: (Int) -> Unit
) {
    var draft by remember { mutableStateOf(value.toString()) }
    var isError by remember { mutableStateOf(false) }

    LaunchedEffect(value) {
        if (draft.toIntOrNull() != value) {
            draft = value.toString()
            isError = false
        }
    }

    DaylightTextField(
        value = draft,
        onValueChange = { next ->
            draft = next
            val parsed = next.trim().toIntOrNull()
            if (parsed != null && parsed in range) {
                isError = false
                onValidValue(parsed)
            } else {
                isError = next.isNotBlank()
            }
        },
        label = label,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = if (testTag != null) modifier.testTag(testTag) else modifier
    )
}

private fun formatDecimal(value: Double): String {
    val rounded = round(value * 100.0) / 100.0
    return if (rounded % 1.0 == 0.0) {
        String.format(Locale.ROOT, "%.1f", rounded)
    } else {
        String.format(Locale.ROOT, "%.2f", rounded).trimEnd('0')
    }
}

@Composable
private fun SliderParam(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit
) {
    val c = DaylightTheme.colors
    Column {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = c.text)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps.coerceAtLeast(0),
            colors = SliderDefaults.colors(
                thumbColor = c.accent,
                activeTrackColor = c.accent,
                inactiveTrackColor = c.surface3
            )
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogSleepSessionSheet(
    onSave: (bedMinutesOfDay: Int, wakeMinutesOfDay: Int, source: String, daysAgo: Int) -> Unit
) {
    val c = DaylightTheme.colors
    var bedMin by remember { mutableIntStateOf(23 * 60 + 10) }
    var wakeMin by remember { mutableIntStateOf(7 * 60 + 30) }
    var daysAgo by remember { mutableIntStateOf(1) }
    var source by remember { mutableStateOf("activity_inferred") }

    fun fmtMin(m: Int): String {
        val norm = ((m % 1440) + 1440) % 1440
        return String.format(Locale.ROOT, "%02d:%02d", norm / 60, norm % 60)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SliderParam(
            label = stringResource(R.string.sleep_log_bed, fmtMin(bedMin)),
            value = ((bedMin - 20 * 60 + 1440) % 1440).toFloat(),
            range = 0f..480f,
            steps = 31,
            onChange = { offset -> bedMin = (20 * 60 + (offset / 15f).toInt() * 15) % 1440 }
        )
        SliderParam(
            label = stringResource(R.string.sleep_log_wake, fmtMin(wakeMin)),
            value = wakeMin.toFloat(),
            range = (4 * 60).toFloat()..(12 * 60).toFloat(),
            steps = 31,
            onChange = { m -> wakeMin = (m / 15f).toInt() * 15 }
        )
        SliderParam(
            label = if (daysAgo == 0) {
                stringResource(R.string.sleep_log_date_today)
            } else {
                stringResource(R.string.sleep_log_date_days_ago, daysAgo)
            },
            value = daysAgo.toFloat(),
            range = 0f..14f,
            steps = 13,
            onChange = { daysAgo = it.toInt() }
        )
        Text(stringResource(R.string.sleep_log_source_title), style = MaterialTheme.typography.bodyMedium, color = c.text)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "activity_inferred" to stringResource(R.string.sleep_source_activity),
                "manual_sleep_onset" to stringResource(R.string.sleep_source_manual),
                "PSG" to "PSG"
            ).forEach { (id, label) ->
                PillChip(
                    label = label,
                    selected = source == id,
                    onClick = { source = id }
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        ActionButton(
            text = stringResource(R.string.action_save),
            variant = ActionVariant.PRIMARY,
            onClick = { onSave(bedMin, wakeMin, source, daysAgo) },
            testTag = "log_sleep_save_button"
        )
    }
}
