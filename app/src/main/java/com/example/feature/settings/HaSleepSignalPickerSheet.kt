package com.example.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.integrations.HaSleepSignalCatalog
import com.example.data.integrations.HaSleepSignalKind
import com.example.data.integrations.IntegrationState
import com.example.data.integrations.HomeAssistantEntitySummary
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.SheetOptionRow

@Composable
fun HaSleepSignalPickerSheet(
    kind: HaSleepSignalKind,
    entities: List<HomeAssistantEntitySummary>,
    connectionState: IntegrationState,
    selectedEntityIds: Set<String>,
    onToggle: (String) -> Unit,
    onClear: () -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = DaylightTheme.colors
    var query by remember(kind) { mutableStateOf("") }
    val eligible = remember(entities, kind) {
        entities.filter { HaSleepSignalCatalog.classify(it) == kind }
    }
    val eligibleIds = remember(eligible) { eligible.mapTo(mutableSetOf()) { it.entityId } }
    val staleIds = selectedEntityIds - eligibleIds
    val filtered = remember(eligible, query, selectedEntityIds) {
        val needle = query.trim().lowercase(java.util.Locale.ROOT)
        eligible.asSequence()
            .filter { entity ->
                needle.isEmpty() || entity.friendlyName.lowercase(java.util.Locale.ROOT).contains(needle) ||
                    entity.entityId.lowercase(java.util.Locale.ROOT).contains(needle) ||
                    entity.deviceClass?.lowercase(java.util.Locale.ROOT)?.contains(needle) == true
            }
            .sortedWith(
                compareByDescending<HomeAssistantEntitySummary> { it.entityId in selectedEntityIds }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.friendlyName }
            )
            .toList()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.ha_sleep_signal_picker_explanation),
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted
        )
        DaylightTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.ha_picker_search_hint),
            modifier = Modifier.testTag("ha_sleep_signal_search_${kind.name.lowercase()}")
        )

        if (staleIds.isNotEmpty()) {
            Text(
                text = stringResource(R.string.ha_sleep_signal_stale, staleIds.sorted().joinToString()),
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                modifier = Modifier.testTag("ha_sleep_signal_stale_${kind.name.lowercase()}")
            )
        }

        if (selectedEntityIds.isNotEmpty()) {
            ActionButton(
                text = stringResource(R.string.ha_sleep_signal_clear_selection),
                variant = ActionVariant.GHOST,
                onClick = onClear,
                modifier = Modifier.fillMaxWidth(),
                testTag = "ha_sleep_signal_clear_${kind.name.lowercase()}"
            )
        }

        if (connectionState == IntegrationState.CONNECTING) {
            Text(
                text = stringResource(R.string.integration_status_connecting),
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted
            )
        }

        when {
            entities.isEmpty() && connectionState == IntegrationState.ERROR -> {
                Text(
                    text = stringResource(R.string.ha_picker_load_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.muted,
                    modifier = Modifier.padding(vertical = 14.dp)
                )
                ActionButton(
                    text = stringResource(R.string.integration_test_connection),
                    variant = ActionVariant.SECONDARY,
                    onClick = onRefresh,
                    enabled = connectionState != IntegrationState.CONNECTING,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "ha_sleep_signal_refresh_${kind.name.lowercase()}"
                )
            }
            entities.isEmpty() && connectionState == IntegrationState.CONNECTING -> Unit
            entities.isEmpty() && connectionState != IntegrationState.CONNECTED -> {
                Text(
                    text = stringResource(R.string.ha_picker_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.muted,
                    modifier = Modifier.padding(vertical = 14.dp)
                )
                ActionButton(
                    text = stringResource(R.string.integration_test_connection),
                    variant = ActionVariant.SECONDARY,
                    onClick = onRefresh,
                    enabled = connectionState != IntegrationState.CONNECTING,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "ha_sleep_signal_refresh_${kind.name.lowercase()}"
                )
            }
            entities.isEmpty() -> Text(
                text = stringResource(R.string.ha_picker_connected_empty_inventory),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                modifier = Modifier
                    .padding(vertical = 14.dp)
                    .testTag("ha_sleep_signal_empty_inventory_${kind.name.lowercase()}")
            )
            eligible.isEmpty() -> Text(
                text = stringResource(R.string.ha_picker_no_compatible_entities),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                modifier = Modifier
                    .padding(vertical = 14.dp)
                    .testTag("ha_sleep_signal_incompatible_inventory_${kind.name.lowercase()}")
            )
            filtered.isEmpty() -> Text(
                text = stringResource(R.string.ha_picker_no_matches),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.muted,
                modifier = Modifier.padding(vertical = 14.dp)
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.entityId }) { entity ->
                    val selected = entity.entityId in selectedEntityIds
                    val meta = buildString {
                        append(entity.entityId)
                        if (entity.formattedState.isNotBlank()) {
                            append(" · ")
                            append(entity.formattedState)
                        }
                    }
                    SheetOptionRow(
                        title = entity.friendlyName,
                        subtitle = meta,
                        selected = selected,
                        onClick = { onToggle(entity.entityId) },
                        testTag = "ha_sleep_signal_row_${kind.name.lowercase()}_${entity.entityId}"
                    )
                }
            }
        }
    }
}
