package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.design.DaylightClockTheme
import com.example.domain.AnalogDial
import com.example.domain.CityItem
import com.example.domain.ClockFormat
import com.example.domain.ClockStyle
import com.example.domain.WindowWidthClass
import com.example.domain.WorldMode
import com.example.feature.worldclock.CityDetailSheet
import com.example.feature.worldclock.WorldClockScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorldClockCityRemovalRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun cityDetailSheet_allowsRemovingSingleHomeCity() {
        var removed = false
        val moscow = CityItem("moscow", "Moscow", "Russia", "Europe/Moscow", 55.7558, 37.6173)

        composeRule.setContent {
            DaylightClockTheme {
                CityDetailSheet(
                    city = moscow,
                    isHome = true,
                    homeZoneId = "Europe/Moscow",
                    simInstantMs = 1_766_000_000_000L,
                    overrideStyle = null,
                    globalClockStyle = ClockStyle.DIGITAL,
                    clockFormat = ClockFormat.H24,
                    showSeconds = false,
                    analogDial = AnalogDial.CLASSIC,
                    onSetStyleOverride = {},
                    onSetHome = {},
                    onToggleFavorite = {},
                    onRemove = { removed = true },
                    canRemove = true
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("city_set_home_button").assertDoesNotExist()
        composeRule.onNodeWithTag("city_remove_button").assertIsDisplayed().performClick()
        assertTrue(removed)
    }

    @Test
    fun worldClockScreen_listEmptyShowsTimerStyleAddCityCard() {
        var added = false
        composeRule.setContent {
            DaylightClockTheme {
                WorldClockScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    mode = WorldMode.LIST,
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
                    onSelectMode = {},
                    onTransformGlobe = { _, _, _ -> },
                    onOffsetChange = {},
                    onResetGlobe = {},
                    onSelectCity = {},
                    onAddCity = { added = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("city_list_add_button").assertIsDisplayed().performClick()
        assertTrue(added)
    }

    @Test
    fun worldClockScreen_globeAndCombinedShowTimerStyleAddCardsWhenEmpty() {
        var mode = WorldMode.COMBINED
        var addClicks = 0
        composeRule.setContent {
            DaylightClockTheme {
                WorldClockScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    mode = mode,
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
                    onSelectMode = { mode = it },
                    onTransformGlobe = { _, _, _ -> },
                    onOffsetChange = {},
                    onResetGlobe = {},
                    onSelectCity = {},
                    onAddCity = { addClicks++ }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("city_strip_add_button").assertIsDisplayed().performClick()
        assertTrue(addClicks == 1)
    }

    @Test
    fun worldClockScreen_globeModeShowsTimerStyleAddCityCardBelowGlobe() {
        var added = false
        composeRule.setContent {
            DaylightClockTheme {
                WorldClockScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    mode = WorldMode.GLOBE,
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
                    onSelectMode = {},
                    onTransformGlobe = { _, _, _ -> },
                    onOffsetChange = {},
                    onResetGlobe = {},
                    onSelectCity = {},
                    onAddCity = { added = true }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("globe_add_city_button").assertIsDisplayed().performClick()
        assertTrue(added)
    }
}
