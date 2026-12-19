package com.example

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.example.data.integrations.HaSleepSignalKind
import com.example.data.integrations.HomeAssistantEntitySummary
import com.example.data.integrations.IntegrationState
import com.example.design.DaylightClockTheme
import com.example.feature.settings.HaSleepSignalPickerSheet
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HaSleepSignalPickerInteractionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun oneOrdinaryTapTogglesSelectionAndClearWorks() {
        val selectedIds = mutableStateOf(emptySet<String>())
        val entity = HomeAssistantEntitySummary(
            entityId = "sensor.sleep_confidence",
            friendlyName = "Sleep confidence",
            domain = "sensor",
            state = "87",
            unit = "%"
        )

        composeRule.setContent {
            DaylightClockTheme {
                HaSleepSignalPickerSheet(
                    kind = HaSleepSignalKind.CONFIDENCE,
                    entities = listOf(entity),
                    connectionState = IntegrationState.CONNECTED,
                    selectedEntityIds = selectedIds.value,
                    onToggle = { id ->
                        selectedIds.value = if (id in selectedIds.value) selectedIds.value - id
                        else selectedIds.value + id
                    },
                    onClear = { selectedIds.value = emptySet() },
                    onRefresh = {}
                )
            }
        }

        val rowTag = "ha_sleep_signal_row_confidence_sensor.sleep_confidence"
        composeRule.onNodeWithTag(rowTag).performTouchInput { click() }
        composeRule.runOnIdle { assertTrue("single tap must select the row", "sensor.sleep_confidence" in selectedIds.value) }

        composeRule.onNodeWithTag(rowTag).performTouchInput { click() }
        composeRule.runOnIdle { assertTrue("second single tap must deselect the row", selectedIds.value.isEmpty()) }

        composeRule.onNodeWithTag(rowTag).performTouchInput { click() }
        composeRule.onNodeWithTag("ha_sleep_signal_clear_confidence").performTouchInput { click() }
        composeRule.runOnIdle { assertTrue("clear action must remove all selections", selectedIds.value.isEmpty()) }
    }
}
