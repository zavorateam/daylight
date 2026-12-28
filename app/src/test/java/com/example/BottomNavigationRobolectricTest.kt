package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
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
                    val startX = width * (sourceIndex + 0.5f) / PrimaryTab.entries.size
                    val endX = width * (targetIndex + 0.5f) / PrimaryTab.entries.size
                    val centerY = height / 2f
                    down(Offset(startX, centerY))
                    moveTo(Offset(endX, centerY), delayMillis = 180)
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
        composeRule.onNodeWithTag("nav_tab_world")
            .performSemanticsAction(SemanticsActions.RequestFocus) { it() }
            .performKeyInput { pressKey(Key.Enter) }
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
            down(Offset(width * 0.625f, height / 2f))
            moveTo(Offset(-24f, height / 2f), delayMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.TIMERS, route)

        composeRule.onNodeWithTag("nav_drag_surface").performTouchInput {
            down(Offset(width * 0.375f, height / 2f))
            moveTo(Offset(width * 0.9f, height / 2f), delayMillis = 180)
            cancel()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.TIMERS, route)
    }

    @Test
    fun verticalMovementWithinTabBoundsCancelsDrag() {
        var route by mutableStateOf(AppRoute.ALARMS)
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
            val centerY = height / 2f
            val endY = height - 1f
            check(endY > centerY && endY < height)
            down(Offset(width * 0.625f, centerY))
            moveTo(Offset(width * 0.625f, endY), delayMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.ALARMS, route)
    }

    @Test
    fun secondPointerDownAfterHorizontalSlopCancelsTabSelection() {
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
            val firstStart = Offset(width * 0.375f, height / 2f)
            val firstEnd = Offset(width * 0.875f, height / 2f)
            down(pointerId = 0, position = firstStart)
            moveTo(pointerId = 0, position = firstEnd, delayMillis = 180)
            down(pointerId = 1, position = Offset(width * 0.125f, height / 2f))
            up(pointerId = 0)
            up(pointerId = 1)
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
            down(Offset(4f, height / 2f))
            moveTo(Offset(width - 4f, height / 2f), delayMillis = 180)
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
            down(Offset(width * 0.125f, height / 2f))
            moveTo(Offset(width * 0.875f, height / 2f), delayMillis = 180)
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
            down(Offset(width * 0.125f, height / 2f))
            moveTo(Offset(width * 0.875f, height / 2f), delayMillis = 180)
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
            down(Offset(width * 0.875f, height / 2f))
            moveTo(Offset(width * 0.125f, height / 2f), delayMillis = 180)
            up()
        }
        composeRule.waitForIdle()
        assertEquals(AppRoute.WORLD, route)
    }
}
