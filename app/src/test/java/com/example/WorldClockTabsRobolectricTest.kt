package com.example

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.design.DaylightClockTheme
import com.example.domain.AnalogDial
import com.example.domain.ClockFormat
import com.example.domain.ClockStyle
import com.example.domain.WindowWidthClass
import com.example.domain.WorldMode
import com.example.feature.worldclock.WorldClockScreen
import com.example.feature.worldclock.WorldClockTabs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldClockTabsRobolectricTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dragSelectsPlanetCombinedAndListDestinations() {
        var selected by mutableStateOf(WorldMode.LIST)
        composeRule.setContent {
            DaylightClockTheme {
                WorldClockTabs(selectedMode = selected, onSelectMode = { selected = it })
            }
        }
        composeRule.waitForIdle()

        fun drag(start: WorldMode, destination: WorldMode, destinationFraction: Float) {
            composeRule.runOnIdle { selected = start }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_tabs_drag_surface").performTouchInput {
                val startFraction = when (start) {
                    WorldMode.GLOBE -> 0.16f
                    WorldMode.COMBINED -> 0.5f
                    WorldMode.LIST -> 0.84f
                }
                down(Offset(width * startFraction, height / 2f))
                moveTo(Offset(width * destinationFraction, height / 2f), delayMillis = 180)
                up()
            }
            composeRule.waitForIdle()
            assertEquals(destination, selected)
        }

        drag(WorldMode.LIST, WorldMode.GLOBE, 0.16f)
        drag(WorldMode.GLOBE, WorldMode.COMBINED, 0.5f)
        drag(WorldMode.COMBINED, WorldMode.LIST, 0.84f)
    }

    @Test
    fun tapSelectsTabAndKeepsTabAccessibilityState() {
        var selected by mutableStateOf(WorldMode.GLOBE)
        setTabs(selected, reduceMotion = false) { selected = it }

        composeRule.onNodeWithTag("world_tab_list").performClick()

        assertEquals(WorldMode.LIST, selected)
        composeRule.onNodeWithTag("world_tab_list").assertIsSelected()
        composeRule.onNodeWithTag("world_tab_globe").assertIsNotSelected()
    }

    @Test
    fun dragOutsideAndCancelledGestureDoNotNavigate() {
        var selections = 0
        setTabs(WorldMode.COMBINED, reduceMotion = false) { selections++ }
        val tabs = composeRule.onNodeWithTag("world_tabs_drag_surface")
        tabs.performTouchInput {
            down(Offset(width * 0.16f, height / 2f))
            moveTo(Offset(width + 28f, height / 2f), delayMillis = 180)
            up()
        }
        tabs.performTouchInput {
            down(Offset(width * 0.5f, height / 2f))
            moveTo(Offset(width * 0.84f, height / 2f), delayMillis = 180)
            cancel()
        }
        assertEquals(0, selections)
        composeRule.onNodeWithTag("world_tab_combined").assertIsSelected()
    }

    @Test
    fun verticalMovementWithinTabBoundsCancelsWithoutNavigation() {
        var selections = 0
        setTabs(WorldMode.GLOBE, reduceMotion = false) { selections++ }
        composeRule.onNodeWithTag("world_tabs_drag_surface").performTouchInput {
            val startY = height / 2f
            val verticalY = height * 0.9f
            assertTrue(verticalY < height.toFloat())
            down(Offset(width * 0.5f, startY))
            moveTo(Offset(width * 0.5f, verticalY), delayMillis = 180)
            up()
        }
        assertEquals(0, selections)
        composeRule.onNodeWithTag("world_tab_globe").assertIsSelected()
    }

    @Test
    fun secondPointerDownAfterDragSlopCancelsWithoutSelecting() {
        var selections = 0
        setTabs(WorldMode.COMBINED, reduceMotion = false) { selections++ }
        composeRule.onNodeWithTag("world_tabs_drag_surface").performTouchInput {
            down(0, Offset(width * 0.16f, height / 2f))
            moveTo(0, Offset(width * 0.84f, height / 2f), delayMillis = 180)
            down(1, Offset(width * 0.16f, height / 2f))
            up(0)
            up(1)
        }
        assertEquals(0, selections)
        composeRule.onNodeWithTag("world_tab_combined").assertIsSelected()
    }

    @Test
    fun reduceMotionDisablesDragButKeepsStaticTapSelection() {
        var selected by mutableStateOf(WorldMode.GLOBE)
        setTabs(selected, reduceMotion = true) { selected = it }
        composeRule.onNodeWithTag("world_tabs_drag_surface").performTouchInput {
            down(Offset(width * 0.16f, height / 2f))
            moveTo(Offset(width * 0.84f, height / 2f), delayMillis = 180)
            up()
        }
        assertEquals(WorldMode.GLOBE, selected)

        composeRule.onNodeWithTag("world_tab_list").performClick()
        assertEquals(WorldMode.LIST, selected)
    }

    @Test
    fun subSlopMovementDoesNotStartDragAndEdgeHitSelectsLastTab() {
        var selected = WorldMode.COMBINED
        setTabs(selected, reduceMotion = false) { selected = it }
        val tabs = composeRule.onNodeWithTag("world_tabs_drag_surface")
        tabs.performTouchInput {
            down(Offset(width * 0.5f, height / 2f))
            moveTo(Offset(width * 0.5f + 2f, height / 2f), delayMillis = 40)
            cancel()
        }
        assertEquals(WorldMode.COMBINED, selected)
        tabs.performTouchInput {
            down(Offset(1f, height / 2f))
            moveTo(Offset(width - 1f, height / 2f), delayMillis = 180)
            up()
        }
        assertEquals(WorldMode.LIST, selected)
    }

    @Test
    fun pagerSwipeUpdatesSelectedTabAndTabTapMovesPager() {
        var mode by mutableStateOf(WorldMode.LIST)
        setWorldScreen(reduceMotion = false, currentMode = { mode }, onSelectMode = { mode = it })
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_mode_pager").performTouchInput {
            // LIST is the last page; swipe right to move back to COMBINED.
            down(Offset(width * 0.2f, height / 2f))
            moveTo(Offset(width * 0.35f, height / 2f), delayMillis = 80)
            moveTo(Offset(width * 0.8f, height / 2f), delayMillis = 400)
            up()
        }
        composeRule.waitUntil(5_000) { mode == WorldMode.COMBINED }
        composeRule.onNodeWithTag("world_tab_combined").assertIsSelected()
        composeRule.onNodeWithTag("world_mode_page_combined").assertIsDisplayed()

        composeRule.onNodeWithTag("world_tab_globe").performClick()
        composeRule.waitForIdle()
        assertEquals(WorldMode.GLOBE, mode)
        composeRule.onNodeWithTag("world_tab_globe").assertIsSelected()
        composeRule.onNodeWithTag("world_mode_page_globe").assertIsDisplayed()
        composeRule.onNodeWithTag("world_tab_combined").performKeyInput { pressKey(Key.Enter) }
        composeRule.waitUntil(5_000) { mode == WorldMode.COMBINED }
        assertEquals(WorldMode.COMBINED, mode)
        composeRule.onNodeWithTag("world_mode_page_combined").assertIsDisplayed()
    }

    @Test
    fun pagerSwipeRemainsAvailableWithReduceMotionEnabled() {
        var mode by mutableStateOf(WorldMode.LIST)
        setWorldScreen(reduceMotion = true, currentMode = { mode }, onSelectMode = { mode = it })
        composeRule.onNodeWithTag("world_mode_pager").performTouchInput {
            // Reduce Motion affects animation, not the pager's user-scroll capability.
            down(Offset(width * 0.2f, height / 2f))
            moveTo(Offset(width * 0.35f, height / 2f), delayMillis = 80)
            moveTo(Offset(width * 0.8f, height / 2f), delayMillis = 400)
            up()
        }
        composeRule.waitUntil(5_000) { mode == WorldMode.COMBINED }
        composeRule.onNodeWithTag("world_tab_combined").assertIsSelected()
        composeRule.onNodeWithTag("world_mode_page_combined").assertIsDisplayed()
        composeRule.onNodeWithTag("world_tab_globe").performClick()
        composeRule.waitForIdle()
        assertEquals(WorldMode.GLOBE, mode)
        composeRule.onNodeWithTag("world_mode_page_globe").assertIsDisplayed()
    }

    private fun setTabs(
        selected: WorldMode,
        reduceMotion: Boolean,
        onSelect: (WorldMode) -> Unit
    ) {
        composeRule.setContent {
            DaylightClockTheme(reduceMotion = reduceMotion) {
                var currentSelection by remember { mutableStateOf(selected) }
                WorldClockTabs(
                    selectedMode = currentSelection,
                    onSelectMode = {
                        currentSelection = it
                        onSelect(it)
                    }
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun setWorldScreen(
        reduceMotion: Boolean,
        currentMode: () -> WorldMode,
        onSelectMode: (WorldMode) -> Unit
    ) {
        composeRule.setContent {
            DaylightClockTheme(reduceMotion = reduceMotion) {
                WorldClockScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    mode = currentMode(),
                    cities = emptyList(),
                    homeCityId = "",
                    selectedCityId = "",
                    cityClockOverrides = emptyMap(),
                    globalClockStyle = ClockStyle.DIGITAL,
                    clockFormat = ClockFormat.H24,
                    showSeconds = false,
                    analogDial = AnalogDial.CLASSIC,
                    rotX = 0f,
                    rotY = 0f,
                    zoom = 1f,
                    globeTimeOffsetMin = 0,
                    nowEpochMs = 1_766_000_000_000L,
                    onSelectMode = onSelectMode,
                    onTransformGlobe = { _, _, _ -> },
                    onOffsetChange = {},
                    onResetGlobe = {},
                    onSelectCity = {},
                    onAddCity = {},
                    modifier = Modifier.fillMaxSize().testTag("world_screen")
                )
            }
        }
        composeRule.waitForIdle()
    }
}
