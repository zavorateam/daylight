package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.design.DaylightClockTheme
import com.example.domain.AppRoute
import com.example.domain.PrimaryTab
import com.example.ui.shell.BottomNavigation
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BottomNavigationRobolectricTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dragSelectsEverySourceAndDestinationPair() {
        var route by mutableStateOf(AppRoute.WORLD)
        composeRule.setContent {
            DaylightClockTheme {
                BottomNavigation(
                    visibleTabs = PrimaryTab.entries,
                    currentRoute = route,
                    showLabels = true,
                    reduceMotion = false,
                    onSelectRoute = { route = it }
                )
            }
        }
        composeRule.waitForIdle()

        PrimaryTab.entries.forEachIndexed { sourceIndex, source ->
            PrimaryTab.entries.forEachIndexed { targetIndex, target ->
                composeRule.runOnIdle { route = source.route }
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
                    val startX = size.width * (sourceIndex + 0.5f) / PrimaryTab.entries.size
                    val endX = size.width * (targetIndex + 0.5f) / PrimaryTab.entries.size
                    val centerY = size.height / 2f
                    down(Offset(startX, centerY))
                    moveTo(Offset(endX, centerY), durationMillis = 180)
                    up()
                }
                composeRule.waitForIdle()
                assertEquals("$source -> $target", target.route, route)
            }
        }
    }

    @Test
    fun tapAndSelectedSemanticsRemainAvailable() {
        var route by mutableStateOf(AppRoute.ALARMS)
        composeRule.setContent {
            DaylightClockTheme {
                BottomNavigation(
                    visibleTabs = PrimaryTab.entries,
                    currentRoute = route,
                    showLabels = false,
                    reduceMotion = false,
                    onSelectRoute = { route = it }
                )
            }
        }
        composeRule.onNodeWithTag("nav_tab_alarms").assertIsSelected()
        composeRule.onNodeWithTag("nav_tab_stopwatch").performClick()
        composeRule.waitForIdle()
        assertEquals(AppRoute.STOPWATCH, route)
        composeRule.onNodeWithTag("nav_tab_stopwatch").assertIsSelected()
        composeRule.onNodeWithTag("nav_tab_world").performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(AppRoute.WORLD, route)
    }

    @Test
    fun releasingOutsideOrCancelingDragRestoresPreviousSelection() {
        var route by mutableStateOf(AppRoute.TIMERS)
        composeRule.setContent {
            DaylightClockTheme {
                BottomNavigation(
                    visibleTabs = PrimaryTab.entries,
                    currentRoute = route,
                    showLabels = true,
                    reduceMotion = false,
                    onSelectRoute = { route = it }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(size.width * 0.625f, size.height / 2f))
            moveTo(Offset(-24f, size.height / 2f), durationMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.TIMERS, route)

        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(size.width * 0.625f, size.height / 2f))
            moveTo(Offset(size.width * 0.625f, -24f), durationMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.TIMERS, route)

        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(size.width * 0.375f, size.height / 2f))
            moveTo(Offset(size.width * 0.9f, size.height / 2f), durationMillis = 180)
            cancel()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.TIMERS, route)
    }

    @Test
    fun horizontalEdgeSlotsAndVisibleSubsetAreHitTested() {
        var route by mutableStateOf(AppRoute.ALARMS)
        val tabs = listOf(PrimaryTab.ALARMS, PrimaryTab.STOPWATCH)
        composeRule.setContent {
            DaylightClockTheme {
                BottomNavigation(
                    visibleTabs = tabs,
                    currentRoute = route,
                    showLabels = false,
                    reduceMotion = false,
                    onSelectRoute = { route = it }
                )
            }
        }
        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(4f, size.height / 2f))
            moveTo(Offset(size.width - 4f, size.height / 2f), durationMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.STOPWATCH, route)
    }

    @Test
    fun secondaryRouteHasNoFalsePrimarySelectionButCanReturnToPrimaryTab() {
        var route by mutableStateOf(AppRoute.SETTINGS)
        composeRule.setContent {
            DaylightClockTheme {
                BottomNavigation(
                    visibleTabs = PrimaryTab.entries,
                    currentRoute = route,
                    showLabels = false,
                    reduceMotion = false,
                    onSelectRoute = { route = it }
                )
            }
        }
        composeRule.onNodeWithTag("nav_tab_world").assertIsNotSelected()
        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(size.width * 0.125f, size.height / 2f))
            moveTo(Offset(size.width * 0.875f, size.height / 2f), durationMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.STOPWATCH, route)
    }

    @Test
    fun reduceMotionDisablesDragButKeepsTapAndUpdatesDynamically() {
        var route by mutableStateOf(AppRoute.WORLD)
        var reduceMotion by mutableStateOf(true)
        composeRule.setContent {
            DaylightClockTheme(reduceMotion = reduceMotion) {
                BottomNavigation(
                    visibleTabs = PrimaryTab.entries,
                    currentRoute = route,
                    showLabels = true,
                    reduceMotion = reduceMotion,
                    onSelectRoute = { route = it }
                )
            }
        }
        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(size.width * 0.125f, size.height / 2f))
            moveTo(Offset(size.width * 0.875f, size.height / 2f), durationMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.WORLD, route)

        composeRule.onNodeWithTag("nav_tab_stopwatch").performClick()
        composeRule.waitForIdle()
        assertEquals(AppRoute.STOPWATCH, route)

        reduceMotion = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(size.width * 0.875f, size.height / 2f))
            moveTo(Offset(size.width * 0.125f, size.height / 2f), durationMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.WORLD, route)
    }
}
