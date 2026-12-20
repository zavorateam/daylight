package com.example

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import com.example.data.integrations.HaSleepSignalKind
import com.example.data.integrations.HomeAssistantEntitySummary
import com.example.data.integrations.IntegrationState
import com.example.design.DaylightClockTheme
import com.example.feature.settings.HaSleepSignalPickerSheet
import androidx.test.core.app.ApplicationProvider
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
        composeRule.onNodeWithTag(rowTag).assertHasClickAction().assertIsNotSelected()
        composeRule.onNodeWithTag(rowTag).performTouchInput { click() }
        composeRule.onNodeWithTag(rowTag).assertIsSelected()
        composeRule.runOnIdle { assertTrue("single tap must select the row", "sensor.sleep_confidence" in selectedIds.value) }

        composeRule.onNodeWithTag(rowTag).performTouchInput { click() }
        composeRule.onNodeWithTag(rowTag).assertIsNotSelected()
        composeRule.runOnIdle { assertTrue("second single tap must deselect the row", selectedIds.value.isEmpty()) }

        composeRule.onNodeWithTag(rowTag).performTouchInput { click() }
        composeRule.onNodeWithTag(rowTag).assertIsSelected()
        composeRule.onNodeWithTag("ha_sleep_signal_clear_confidence")
            .assertHasClickAction()
            .performTouchInput { click() }
        composeRule.onNodeWithTag(rowTag).assertIsNotSelected()
        composeRule.runOnIdle { assertTrue("clear action must remove all selections", selectedIds.value.isEmpty()) }
    }

    @Test
    fun connectedEmptyInventoryShowsSuccessfulEmptyStateWithoutRetry() {
        val emptyTag = "ha_sleep_signal_empty_inventory_confidence"
        composeRule.setContent {
            DaylightClockTheme {
                HaSleepSignalPickerSheet(
                    kind = HaSleepSignalKind.CONFIDENCE,
                    entities = emptyList(),
                    connectionState = IntegrationState.CONNECTED,
                    selectedEntityIds = emptySet(),
                    onToggle = {},
                    onClear = {},
                    onRefresh = {}
                )
            }
        }
        composeRule.onNodeWithTag(emptyTag).assertIsDisplayed()
        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<Context>().getString(R.string.ha_picker_connected_empty_inventory)
        ).assertIsDisplayed()
        composeRule.onAllNodesWithTag("ha_sleep_signal_refresh_confidence").assertCountEquals(0)
    }

    @Test
    fun incompatibleInventoryShowsNoCompatibleEntitiesState() {
        val incompatibleTag = "ha_sleep_signal_incompatible_inventory_confidence"
        val incompatibleEntity = HomeAssistantEntitySummary(
            entityId = "sensor.room_temperature",
            friendlyName = "Room temperature",
            domain = "sensor",
            state = "21",
            unit = "°C",
            deviceClass = "temperature"
        )
        composeRule.setContent {
            DaylightClockTheme {
                HaSleepSignalPickerSheet(
                    kind = HaSleepSignalKind.CONFIDENCE,
                    entities = listOf(incompatibleEntity),
                    connectionState = IntegrationState.CONNECTED,
                    selectedEntityIds = emptySet(),
                    onToggle = {},
                    onClear = {},
                    onRefresh = {}
                )
            }
        }
        composeRule.onNodeWithTag(incompatibleTag).assertIsDisplayed()
        composeRule.onNodeWithText(
            ApplicationProvider.getApplicationContext<Context>().getString(R.string.ha_picker_no_compatible_entities)
        ).assertIsDisplayed()
    }

    @Test
    fun errorWithEmptyInventoryShowsClickableRetryControl() {
        var refreshCount = 0
        composeRule.setContent {
            DaylightClockTheme {
                HaSleepSignalPickerSheet(
                    kind = HaSleepSignalKind.CONFIDENCE,
                    entities = emptyList(),
                    connectionState = IntegrationState.ERROR,
                    selectedEntityIds = emptySet(),
                    onToggle = {},
                    onClear = {},
                    onRefresh = { refreshCount++ }
                )
            }
        }

        composeRule.onNodeWithTag("ha_sleep_signal_refresh_confidence")
            .assertIsDisplayed()
            .assertHasClickAction()
            .performTouchInput { click() }
        composeRule.runOnIdle { assertTrue("retry action must invoke refresh", refreshCount == 1) }
    }
}
