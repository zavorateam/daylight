package com.example.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.example.design.PillChip
import com.example.design.SelectionCheckIcon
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
    val availableDomains = remember(entities) {
        entities.map { it.domain }.distinct().sorted()
    }
    var selectedDomain by remember(role, availableDomains) {
        val preferred = role.preferredDomains.firstOrNull { it in availableDomains }
        mutableStateOf(preferred ?: "all")
    }
    val filterDomains = remember(role, availableDomains) {
        val ordered = mutableListOf("all")
        role.preferredDomains.filter { it in availableDomains }.forEach { ordered.add(it) }
        availableDomains.filter { it !in ordered }.forEach { ordered.add(it) }
        ordered
    }

    val filtered = remember(entities, query, selectedDomain, role) {
        val q = query.trim().lowercase()
        entities.asSequence()
            .filter { e ->
                (selectedDomain == "all" || e.domain == selectedDomain) &&
                    (q.isEmpty() ||
                        e.friendlyName.lowercase().contains(q) ||
                        e.entityId.lowercase().contains(q) ||
                        e.deviceClass?.lowercase()?.contains(q) == true)
            }
            .sortedWith(
                compareByDescending<HomeAssistantEntitySummary> { it.entityId == selectedEntityId }
                    .thenByDescending {
                        role == HaEntityRole.LIGHT_SENSOR && it.deviceClass.equals("illuminance", ignoreCase = true)
                    }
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

        if (filterDomains.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp)
            ) {
                items(filterDomains, key = { it }) { domain ->
                    PillChip(
                        label = if (domain == "all") stringResource(R.string.notif_filter_all) else domain,
                        selected = selectedDomain == domain,
                        onClick = { selectedDomain = domain },
                        testTag = "ha_domain_chip_$domain"
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.ha_picker_result_count, filtered.size, entities.size),
                style = MaterialTheme.typography.bodySmall,
                color = c.muted
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selectedEntityId != null) {
                    ActionButton(
                        text = stringResource(R.string.ha_picker_clear),
                        variant = ActionVariant.GHOST,
                        onClick = { onSelect(null) },
                        testTag = "ha_entity_clear_button"
                    )
                }
                if (entities.isEmpty()) {
                    ActionButton(
                        text = stringResource(R.string.integration_test_connection),
                        variant = ActionVariant.SECONDARY,
                        onClick = onRefresh,
                        testTag = "ha_entity_refresh_button"
                    )
                }
            }
        }

        if (entities.isEmpty()) {
            Text(
                text = stringResource(R.string.ha_picker_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = c.muted,
                modifier = Modifier.padding(vertical = 18.dp)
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
                    .heightIn(min = 180.dp, max = 420.dp),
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
                        trailing = { SelectionCheckIcon(selected = isSelected) },
                        testTag = "ha_entity_row_${entity.entityId}"
                    )
                }
            }
        }
    }
}
