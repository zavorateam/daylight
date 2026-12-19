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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.WakeConfigEntity
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTheme
import com.example.design.PillChip
import com.example.domain.WakeUiState
import java.util.Locale

@Composable
fun WakeConfigSheet(
    wake: WakeUiState,
    onUpdateConfig: ((WakeConfigEntity) -> WakeConfigEntity) -> Unit
) {
    val c = DaylightTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = stringResource(R.string.wake_model_section),
            style = MaterialTheme.typography.titleSmall,
            color = c.accent
        )

        SliderParam(
            label = stringResource(R.string.wake_cfg_tau_wake, wake.tauWakeHours),
            value = wake.tauWakeHours.toFloat(),
            range = 10f..30f,
            steps = 39,
            onChange = { v -> onUpdateConfig { it.copy(tauWakeHours = (v * 2f).toInt() / 2.0) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_tau_sleep, wake.tauSleepHours),
            value = wake.tauSleepHours.toFloat(),
            range = 1.0f..6.0f,
            steps = 49,
            onChange = { v -> onUpdateConfig { it.copy(tauSleepHours = (v * 10f).toInt() / 10.0) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_latency, wake.latencyMeanMinutes, wake.latencySdMinutes),
            value = wake.latencyMeanMinutes.toFloat(),
            range = 0f..45f,
            steps = 44,
            onChange = { v -> onUpdateConfig { it.copy(latencyMeanMinutes = v.toInt().toDouble()) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_mc_samples, wake.simulationSamples),
            value = wake.simulationSamples.toFloat(),
            range = 500f..5000f,
            steps = 8,
            onChange = { v -> onUpdateConfig { it.copy(simulationSamples = ((v / 500f).toInt() * 500).coerceIn(500, 5000)) } }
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

        HorizontalDivider(color = c.border)

        Text(
            text = stringResource(R.string.wake_room_section),
            style = MaterialTheme.typography.titleSmall,
            color = c.accent
        )
        Text(
            text = stringResource(R.string.wake_cfg_address_floor, wake.addressLabel, wake.floorIndex),
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_azimuth, wake.windowAzimuthDeg),
            value = wake.windowAzimuthDeg.toFloat(),
            range = 0f..355f,
            steps = 70,
            onChange = { v -> onUpdateConfig { it.copy(windowAzimuthDeg = (v / 5f).toInt() * 5.0) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_transmittance, wake.windowTransmittance * 100),
            value = wake.windowTransmittance.toFloat(),
            range = 0.1f..1.0f,
            steps = 17,
            onChange = { v -> onUpdateConfig { it.copy(windowTransmittance = (v * 20f).toInt() / 20.0) } }
        )
        SliderParam(
            label = stringResource(R.string.wake_cfg_bed_dist, wake.bedDistanceFromWindowM),
            value = wake.bedDistanceFromWindowM.toFloat(),
            range = 0.5f..8.0f,
            steps = 14,
            onChange = { v -> onUpdateConfig { it.copy(bedDistanceFromWindowM = (v * 2f).toInt() / 2.0) } }
        )
        Text(
            text = stringResource(
                R.string.wake_cfg_room_dims,
                wake.roomWidthM,
                wake.roomDepthM,
                wake.roomHeightM,
                wake.windowWidthM,
                wake.windowHeightM
            ),
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )
        Spacer(modifier = Modifier.height(8.dp))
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
            steps = steps,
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
            range = 0f..480f, // 20:00..04:00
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
