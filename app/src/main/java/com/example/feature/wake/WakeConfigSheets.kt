package com.example.feature.wake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.WakeConfigEntity
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.DaylightTimePickerDialog
import com.example.domain.ClockFormat
import com.example.domain.WakeUiState
import com.example.domain.wake.WakeConfigGeometryValidation
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

@Composable
fun WakeConfigSheet(
    wake: WakeUiState,
    clockFormat: ClockFormat = ClockFormat.H24,
    onSetPhaseAnchor: (hour24: Int, minute: Int) -> Unit,
    onClearPhaseAnchor: () -> Unit,
    onUpdateConfig: ((WakeConfigEntity) -> WakeConfigEntity) -> Unit,
    onConfirmLocation: () -> Unit
) {
    val c = DaylightTheme.colors
    var showAnchorPicker by remember { mutableStateOf(false) }
    var showLastActivityConfirmation by remember { mutableStateOf(false) }
    var lastActivityOffsetDraft by remember(wake.lastActivityOffsetMin) {
        mutableIntStateOf(wake.lastActivityOffsetMin.coerceIn(0, 120))
    }

    if (showLastActivityConfirmation) {
        AlertDialog(
            onDismissRequest = { showLastActivityConfirmation = false },
            title = { Text(stringResource(R.string.wake_cfg_last_activity_observed)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.wake_cfg_last_activity_observed_note))
                    SliderParam(
                        label = "${stringResource(R.string.wake_cfg_last_act_label)} $lastActivityOffsetDraft",
                        value = lastActivityOffsetDraft.toFloat(),
                        range = 0f..120f,
                        steps = 119,
                        onChange = { lastActivityOffsetDraft = it.toInt().coerceIn(0, 120) }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag("wake_cfg_last_activity_confirm"),
                    onClick = {
                        onUpdateConfig {
                            it.copy(
                                lastActivityOffsetMin = lastActivityOffsetDraft,
                                useLastActivityObservation = true
                            ).apply { lastActivityOffsetExplicitlyConfirmed = true }
                        }
                        showLastActivityConfirmation = false
                    }
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showLastActivityConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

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
        WakeConfigGeometryValidation.errorFeedbackText(
            localizedError = wake.errorUiText?.asString(),
            fallbackError = wake.errorMessage
        )?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = c.warning,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wake_cfg_geometry_error")
            )
        }

        var addressDraft by remember { mutableStateOf(wake.addressLabel) }
        var latitudeEdited by remember { mutableStateOf(false) }
        var longitudeEdited by remember { mutableStateOf(false) }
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

        Text(
            text = stringResource(
                if (wake.observerLocationConfirmed) R.string.wake_location_confirmed
                else R.string.wake_location_provisional
            ),
            style = MaterialTheme.typography.bodySmall,
            color = if (wake.observerLocationConfirmed) c.accent else c.warning
        )
        if (!wake.observerLocationConfirmed) {
            Text(
                text = stringResource(R.string.wake_location_provisional_note),
                style = MaterialTheme.typography.bodySmall,
                color = c.muted
            )
        }
        ActionButton(
            text = stringResource(R.string.wake_confirm_coordinates),
            variant = ActionVariant.SECONDARY,
            onClick = onConfirmLocation,
            enabled = (wake.observerLocationConfirmed || (latitudeEdited && longitudeEdited)) &&
                wake.latitudeDeg.isFinite() && wake.longitudeDeg.isFinite() &&
                wake.latitudeDeg in -90.0..90.0 && wake.longitudeDeg in -180.0..180.0,
            modifier = Modifier.fillMaxWidth()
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
                onValidValue = { v ->
                    latitudeEdited = true
                    onUpdateConfig { it.copy(latitudeDeg = v) }
                }
            )
            DecimalParamField(
                label = stringResource(R.string.integration_lon_label),
                value = wake.longitudeDeg,
                range = -180.0..180.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_lon_input",
                onValidValue = { v ->
                    longitudeEdited = true
                    onUpdateConfig { it.copy(longitudeDeg = v) }
                }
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
                onValidValue = { v -> onUpdateConfig { it.copy(roomWidthM = v, windowWidthM = it.windowWidthM.coerceAtMost(v)) } }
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
                range = WakeConfigGeometryValidation.minimumRoomHeightM(
                    wake.windowSillHeightM,
                    wake.windowHeightM
                ).coerceIn(1.8, 8.0)..8.0,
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
                range = 0.2..wake.roomWidthM.coerceIn(0.2, 12.0),
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_width_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowWidthM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_window_height_label),
                value = wake.windowHeightM,
                range = 0.2..WakeConfigGeometryValidation.maxWindowHeightM(
                    wake.roomHeightM,
                    wake.windowSillHeightM
                ).coerceIn(0.2, 6.0),
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_height_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowHeightM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_cfg_window_sill_label),
                value = wake.windowSillHeightM,
                range = 0.0..WakeConfigGeometryValidation.maxWindowSillHeightM(
                    wake.roomHeightM,
                    wake.windowHeightM
                ).coerceIn(0.0, 3.0),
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

        HorizontalDivider(color = c.border)
        Text(stringResource(R.string.wake_geo_section_title), style = MaterialTheme.typography.titleSmall, color = c.accent)
        Text(
            stringResource(R.string.wake_geo_reference_values_note),
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DecimalParamField(
                label = stringResource(R.string.wake_geo_floor_to_floor),
                value = wake.floorToFloorM,
                range = 1.5..6.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_floor_to_floor_input",
                onValidValue = { v -> onUpdateConfig { it.copy(floorToFloorM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_geo_window_height_above_ground),
                value = wake.windowHeightAboveGroundM,
                range = 0.0..1000.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_height_ground_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowHeightAboveGroundM = v) } }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DecimalParamField(
                label = stringResource(R.string.wake_geo_observer_elevation),
                value = wake.observerGroundElevationM,
                range = -500.0..9000.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_observer_elevation_input",
                onValidValue = { v -> onUpdateConfig { it.copy(observerGroundElevationM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_geo_window_east_offset),
                value = wake.windowOffsetEastM,
                range = -1000.0..1000.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_east_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowOffsetEastM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_geo_window_north_offset),
                value = wake.windowOffsetNorthM,
                range = -1000.0..1000.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_window_north_input",
                onValidValue = { v -> onUpdateConfig { it.copy(windowOffsetNorthM = v) } }
            )
        }

        HorizontalDivider(color = c.border)
        Text(stringResource(R.string.wake_geo_bed_eye_section), style = MaterialTheme.typography.titleSmall, color = c.accent)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DecimalParamField(
                label = stringResource(R.string.wake_geo_bed_lateral_offset),
                value = wake.bedLateralOffsetM,
                range = (-wake.roomWidthM / 2.0)..(wake.roomWidthM / 2.0),
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_bed_lateral_input",
                onValidValue = { v -> onUpdateConfig { it.copy(bedLateralOffsetM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_geo_bed_rotation),
                value = wake.bedRotationDeg,
                range = 0.0..359.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_bed_rotation_input",
                onValidValue = { v -> onUpdateConfig { it.copy(bedRotationDeg = v) } }
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DecimalParamField(
                label = stringResource(R.string.wake_geo_head_offset),
                value = wake.headOffsetFromCenterM,
                range = 0.0..3.0,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_head_offset_input",
                onValidValue = { v -> onUpdateConfig { it.copy(headOffsetFromCenterM = v) } }
            )
            DecimalParamField(
                label = stringResource(R.string.wake_geo_eye_height),
                value = wake.eyeHeightAboveFloorM,
                range = 0.0..wake.roomHeightM,
                modifier = Modifier.weight(1f),
                testTag = "wake_cfg_eye_height_input",
                onValidValue = { v -> onUpdateConfig { it.copy(eyeHeightAboveFloorM = v) } }
            )
        }
        SliderParam(
            label = stringResource(
                R.string.wake_geo_head_end_direction,
                stringResource(if (wake.headEndSign >= 0.0) R.string.wake_geo_positive_direction else R.string.wake_geo_negative_direction)
            ),
            value = if (wake.headEndSign >= 0.0) 1f else 0f,
            range = 0f..1f,
            steps = 1,
            onChange = { v -> onUpdateConfig { it.copy(headEndSign = if (v >= 0.5f) 1.0 else -1.0) } }
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(stringResource(R.string.wake_geo_manual_eye_azimuth), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(stringResource(R.string.wake_geo_eye_azimuth_auto), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Switch(
                checked = wake.eyePlaneAzimuthDeg != null,
                onCheckedChange = { enabled ->
                    onUpdateConfig { it.copy(eyePlaneAzimuthDeg = if (enabled) wake.windowAzimuthDeg else null) }
                }
            )
        }
        if (wake.eyePlaneAzimuthDeg != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                DecimalParamField(
                    label = stringResource(R.string.wake_geo_eye_azimuth),
                    value = wake.eyePlaneAzimuthDeg,
                    range = 0.0..360.0,
                    modifier = Modifier.weight(1f),
                    testTag = "wake_cfg_eye_azimuth_input",
                    onValidValue = { v -> onUpdateConfig { it.copy(eyePlaneAzimuthDeg = v) } }
                )
                DecimalParamField(
                    label = stringResource(R.string.wake_geo_eye_elevation),
                    value = wake.eyePlaneElevationDeg,
                    range = -90.0..90.0,
                    modifier = Modifier.weight(1f),
                    testTag = "wake_cfg_eye_elevation_input",
                    onValidValue = { v -> onUpdateConfig { it.copy(eyePlaneElevationDeg = v) } }
                )
            }
        } else {
            DecimalParamField(
                label = stringResource(R.string.wake_geo_eye_elevation),
                value = wake.eyePlaneElevationDeg,
                range = -90.0..90.0,
                testTag = "wake_cfg_eye_elevation_input",
                onValidValue = { v -> onUpdateConfig { it.copy(eyePlaneElevationDeg = v) } }
            )
        }

        HorizontalDivider(color = c.border)
        Text(stringResource(R.string.wake_geo_reflectance_section), style = MaterialTheme.typography.titleSmall, color = c.accent)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DecimalParamField(stringResource(R.string.wake_geo_reflectance_walls), wake.reflectanceWalls, 0.0..0.99, Modifier.weight(1f), "wake_cfg_reflect_walls") {
                v -> onUpdateConfig { it.copy(reflectanceWalls = v) }
            }
            DecimalParamField(stringResource(R.string.wake_geo_reflectance_floor), wake.reflectanceFloor, 0.0..0.99, Modifier.weight(1f), "wake_cfg_reflect_floor") {
                v -> onUpdateConfig { it.copy(reflectanceFloor = v) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            DecimalParamField(stringResource(R.string.wake_geo_reflectance_ceiling), wake.reflectanceCeiling, 0.0..0.99, Modifier.weight(1f), "wake_cfg_reflect_ceiling") {
                v -> onUpdateConfig { it.copy(reflectanceCeiling = v) }
            }
            DecimalParamField(stringResource(R.string.wake_geo_reflectance_window_wall), wake.reflectanceWindowWall, 0.0..0.99, Modifier.weight(1f), "wake_cfg_reflect_window_wall") {
                v -> onUpdateConfig { it.copy(reflectanceWindowWall = v) }
            }
            DecimalParamField(stringResource(R.string.wake_geo_window_open_fraction), wake.windowOpenAreaFraction, 0.01..1.0, Modifier.weight(1f), "wake_cfg_window_open_area") {
                v -> onUpdateConfig { it.copy(windowOpenAreaFraction = v) }
            }
        }
        IntParamField(
            label = stringResource(R.string.wake_geo_cie_sky_type),
            value = wake.cieSkyType,
            range = 1..16,
            testTag = "wake_cfg_cie_sky_type",
            onValidValue = { v -> onUpdateConfig { it.copy(cieSkyType = v) } }
        )

        Text(stringResource(R.string.wake_geo_diagram_title), style = MaterialTheme.typography.bodyMedium, color = c.text)
        RoomGeometryPreview(wake = wake)
        Text(stringResource(R.string.wake_geo_diagram_note), style = MaterialTheme.typography.bodySmall, color = c.muted)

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
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(stringResource(R.string.wake_cfg_last_activity_observed), style = MaterialTheme.typography.bodyMedium, color = c.text)
                Text(stringResource(R.string.wake_cfg_last_activity_observed_note), style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Switch(
                checked = wake.useLastActivityObservation,
                modifier = Modifier.testTag("wake_cfg_last_activity_switch"),
                onCheckedChange = { enabled ->
                    if (enabled) {
                        lastActivityOffsetDraft = wake.lastActivityOffsetMin.coerceIn(0, 120)
                        showLastActivityConfirmation = true
                    } else {
                        onUpdateConfig { it.copy(useLastActivityObservation = false) }
                    }
                }
            )
        }
        if (wake.useLastActivityObservation) {
            Text(
                "${stringResource(R.string.wake_cfg_last_act_label)} ${wake.lastActivityOffsetMin}",
                style = MaterialTheme.typography.bodySmall,
                color = c.muted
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
private fun RoomGeometryPreview(wake: WakeUiState) {
    val c = DaylightTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.wake_geo_plan_top), style = MaterialTheme.typography.labelSmall, color = c.muted)
            Text(stringResource(R.string.wake_geo_vertical_section), style = MaterialTheme.typography.labelSmall, color = c.muted)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(148.dp)) {
            val pad = 12.dp.toPx()
            val planLeft = pad
            val planTop = pad
            val planWidth = size.width * 0.39f
            val planHeight = size.height - 2f * pad

            drawRect(
                color = c.border,
                topLeft = Offset(planLeft, planTop),
                size = Size(planWidth, planHeight),
                style = Stroke(width = 2.dp.toPx())
            )
            // Window is represented on the near wall; bed position follows the saved distance/lateral offset.
            drawLine(
                color = c.accent,
                start = Offset(planLeft, planTop + planHeight * 0.22f),
                end = Offset(planLeft, planTop + planHeight * 0.78f),
                strokeWidth = 6.dp.toPx()
            )
            val distanceFraction = (wake.bedDistanceFromWindowM / wake.roomDepthM.coerceAtLeast(0.1))
                .coerceIn(0.0, 1.0).toFloat()
            val lateralFraction = (wake.bedLateralOffsetM / wake.roomWidthM.coerceAtLeast(0.1))
                .coerceIn(-0.45, 0.45).toFloat()
            val bedCenter = Offset(
                x = planLeft + planWidth * distanceFraction,
                y = planTop + planHeight * (0.5f - lateralFraction)
            )
            drawLine(
                color = c.accent.copy(alpha = 0.55f),
                start = Offset(planLeft + 4.dp.toPx(), bedCenter.y),
                end = Offset(bedCenter.x, bedCenter.y),
                strokeWidth = 1.5.dp.toPx()
            )
            drawCircle(color = c.accent, radius = 6.dp.toPx(), center = bedCenter)
            val bedAngle = Math.toRadians(wake.bedRotationDeg)
            val bedDirection = if (wake.headEndSign >= 0.0) 1.0 else -1.0
            drawLine(
                color = c.accent,
                start = bedCenter,
                end = Offset(
                    x = bedCenter.x + (cos(bedAngle) * bedDirection * 15.dp.toPx()).toFloat(),
                    y = bedCenter.y + (sin(bedAngle) * bedDirection * 15.dp.toPx()).toFloat()
                ),
                strokeWidth = 2.dp.toPx()
            )

            val sectionLeft = size.width * 0.57f
            val sectionWidth = size.width * 0.31f
            val sectionTop = planTop
            val sectionHeight = planHeight
            val sectionBottom = sectionTop + sectionHeight
            drawRect(
                color = c.border,
                topLeft = Offset(sectionLeft, sectionTop),
                size = Size(sectionWidth, sectionHeight),
                style = Stroke(width = 2.dp.toPx())
            )
            val roomHeight = wake.roomHeightM.coerceAtLeast(0.1)
            val sillFraction = (wake.windowSillHeightM / roomHeight).coerceIn(0.0, 1.0).toFloat()
            val windowTopFraction = ((wake.windowSillHeightM + wake.windowHeightM) / roomHeight)
                .coerceIn(0.0, 1.0).toFloat()
            val windowTop = sectionBottom - sectionHeight * windowTopFraction
            val windowBottom = sectionBottom - sectionHeight * sillFraction
            drawRect(
                color = c.accent.copy(alpha = 0.22f),
                topLeft = Offset(sectionLeft + sectionWidth * 0.18f, windowTop),
                size = Size(sectionWidth * 0.24f, (windowBottom - windowTop).coerceAtLeast(2.dp.toPx()))
            )
            drawRect(
                color = c.accent,
                topLeft = Offset(sectionLeft + sectionWidth * 0.18f, windowTop),
                size = Size(sectionWidth * 0.24f, (windowBottom - windowTop).coerceAtLeast(2.dp.toPx())),
                style = Stroke(width = 1.5.dp.toPx())
            )
            val bedX = sectionLeft + sectionWidth * distanceFraction
            drawLine(
                color = c.accent.copy(alpha = 0.55f),
                start = Offset(sectionLeft + 2.dp.toPx(), sectionBottom - 4.dp.toPx()),
                end = Offset(bedX, sectionBottom - 4.dp.toPx()),
                strokeWidth = 1.5.dp.toPx()
            )
            drawCircle(
                color = c.accent,
                radius = 5.dp.toPx(),
                center = Offset(bedX, sectionBottom - 4.dp.toPx())
            )
            val heightMarkerX = sectionLeft + sectionWidth + 5.dp.toPx()
            drawLine(
                color = c.muted,
                start = Offset(heightMarkerX, sectionTop),
                end = Offset(heightMarkerX, sectionBottom),
                strokeWidth = 1.dp.toPx()
            )
        }
        Text(
            stringResource(
                R.string.wake_geo_summary,
                formatDecimal(wake.roomWidthM),
                formatDecimal(wake.roomDepthM),
                formatDecimal(wake.roomHeightM),
                formatDecimal(wake.windowSillHeightM),
                formatDecimal(wake.windowSillHeightM + wake.windowHeightM),
                formatDecimal(wake.bedDistanceFromWindowM)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = c.muted
        )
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

@Composable
fun LogSleepSessionSheet(
    onSave: (bedMinutesOfDay: Int, wakeMinutesOfDay: Int, source: String, daysAgo: Int) -> Unit
) {
    var bedMin by remember { mutableIntStateOf(23 * 60 + 10) }
    var wakeMin by remember { mutableIntStateOf(7 * 60 + 30) }
    var daysAgo by remember { mutableIntStateOf(1) }
    var bedConfirmed by remember { mutableStateOf(false) }
    var wakeConfirmed by remember { mutableStateOf(false) }
    var dateConfirmed by remember { mutableStateOf(false) }
    var saveInFlight by remember { mutableStateOf(false) }

    fun fmtMin(m: Int): String {
        val norm = ((m % 1440) + 1440) % 1440
        return String.format(Locale.ROOT, "%02d:%02d", norm / 60, norm % 60)
    }
    val bedConfirmationDescription = stringResource(R.string.sleep_log_bed, fmtMin(bedMin))
    val wakeConfirmationDescription = stringResource(R.string.sleep_log_wake, fmtMin(wakeMin))
    val dateConfirmationDescription = if (daysAgo == 0) {
        stringResource(R.string.sleep_log_date_today)
    } else {
        stringResource(R.string.sleep_log_date_days_ago, daysAgo)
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
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Checkbox(
                checked = bedConfirmed,
                onCheckedChange = { bedConfirmed = it },
                modifier = Modifier
                    .testTag("sleep_log_confirm_bed")
                    .semantics { contentDescription = bedConfirmationDescription }
            )
            Text(stringResource(R.string.sleep_log_bed, fmtMin(bedMin)), style = MaterialTheme.typography.bodySmall)
        }
        SliderParam(
            label = stringResource(R.string.sleep_log_wake, fmtMin(wakeMin)),
            value = wakeMin.toFloat(),
            range = (4 * 60).toFloat()..(12 * 60).toFloat(),
            steps = 31,
            onChange = { m -> wakeMin = (m / 15f).toInt() * 15 }
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Checkbox(
                checked = wakeConfirmed,
                onCheckedChange = { wakeConfirmed = it },
                modifier = Modifier
                    .testTag("sleep_log_confirm_wake")
                    .semantics { contentDescription = wakeConfirmationDescription }
            )
            Text(stringResource(R.string.sleep_log_wake, fmtMin(wakeMin)), style = MaterialTheme.typography.bodySmall)
        }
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
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Checkbox(
                checked = dateConfirmed,
                onCheckedChange = { dateConfirmed = it },
                modifier = Modifier
                    .testTag("sleep_log_confirm_date")
                    .semantics { contentDescription = dateConfirmationDescription }
            )
            Text(
                if (daysAgo == 0) stringResource(R.string.sleep_log_date_today)
                else stringResource(R.string.sleep_log_date_days_ago, daysAgo),
                style = MaterialTheme.typography.bodySmall
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        ActionButton(
            text = stringResource(R.string.action_save),
            variant = ActionVariant.PRIMARY,
            // Values entered in this form are manual observations, never activity-derived or PSG.
            onClick = {
                if (!saveInFlight) {
                    saveInFlight = true
                    onSave(bedMin, wakeMin, "manual_session", daysAgo)
                }
            },
            enabled = !saveInFlight && bedConfirmed && wakeConfirmed && dateConfirmed,
            testTag = "log_sleep_save_button"
        )
    }
}
