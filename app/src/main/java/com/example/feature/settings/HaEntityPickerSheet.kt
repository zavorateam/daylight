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
import com.example.data.integrations.HaEntityRole
import com.example.data.integrations.HomeAssistantEntitySummary
import com.example.design.ActionButton
import com.example.design.ActionVariant
import com.example.design.DaylightTextField
import com.example.design.DaylightTheme
import com.example.design.SheetOptionRow

@Composable
fun HaEntityPickerSheet(
    role: HaEntityRole,
    entities: List<HomeAssistantEntitySummary>,
    selectedEntityId: String?,
    onSelect: (String?) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = DaylightTheme.colors
    var query by remember { mutableStateOf("") }
    val eligibleEntities = remember(entities, role) {
        entities.filter(role::accepts)
    }
    val selectedEntityIsEligible = selectedEntityId != null &&
        eligibleEntities.any { it.entityId == selectedEntityId }

    val filtered = remember(eligibleEntities, query) {
        val q = query.trim().lowercase()
        eligibleEntities.asSequence()
            .filter { e ->
                q.isEmpty() ||
                    e.friendlyName.lowercase().contains(q) ||
                    e.entityId.lowercase().contains(q) ||
                    e.deviceClass?.lowercase()?.contains(q) == true
            }
            .sortedWith(
                compareByDescending<HomeAssistantEntitySummary> { it.entityId == selectedEntityId }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.friendlyName }
            )
            .toList()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        DaylightTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = stringResource(R.string.ha_picker_search_hint),
            modifier = Modifier.testTag("ha_entity_search_input")
        )

        if (selectedEntityId != null && !selectedEntityIsEligible) {
            Text(
                text = stringResource(R.string.ha_picker_stale_entity, selectedEntityId),
                style = MaterialTheme.typography.bodySmall,
                color = c.muted,
                modifier = Modifier.testTag("ha_entity_stale_binding_hint")
            )
        }

        SheetOptionRow(
            title = stringResource(R.string.ha_not_selected),
            selected = selectedEntityId == null,
            onClick = { onSelect(null) },
            testTag = "ha_entity_none_option"
        )

        if (entities.isEmpty()) {
            Text(
                text = stringResource(R.string.ha_picker_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted,
                modifier = Modifier.padding(vertical = 18.dp)
            )
            ActionButton(
                text = stringResource(R.string.integration_test_connection),
                variant = ActionVariant.SECONDARY,
                onClick = onRefresh,
                modifier = Modifier.fillMaxWidth(),
                testTag = "ha_entity_refresh_button"
            )
        } else if (eligibleEntities.isEmpty()) {
            Text(
                text = stringResource(R.string.ha_picker_no_compatible_entities),
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted,
                modifier = Modifier
                    .padding(vertical = 18.dp)
                    .testTag("ha_picker_no_compatible_entities_hint")
            )
        } else if (filtered.isEmpty()) {
            Text(
                text = stringResource(R.string.ha_picker_no_matches),
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted,
                modifier = Modifier.padding(vertical = 18.dp)
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { it.entityId }) { entity ->
                    val isSelected = entity.entityId == selectedEntityId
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
                        selected = isSelected,
                        onClick = { onSelect(entity.entityId) },
                        testTag = "ha_entity_row_${entity.entityId}"
                    )
                }
            }
        }
    }
}
