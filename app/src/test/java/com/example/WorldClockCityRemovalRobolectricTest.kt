package com.example

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import com.example.R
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

        composeRule.onNodeWithTag("globe_add_city_button").assertDoesNotExist()
        val addCity = composeRule.onNodeWithTag("city_list_add_button")
        addCity.assertIsDisplayed()
        assertAddCityCardHeight(addCity, 136f)
        addCity.performClick()
        assertTrue(added)
    }

    @Test
    fun worldClockScreen_combinedModeRetainsFullSizeCityStripAddCard() {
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
        composeRule.onNodeWithTag("globe_add_city_button").assertDoesNotExist()
        val addCity = composeRule.onNodeWithTag("city_strip_add_button")
        addCity.assertIsDisplayed()
        assertAddCityCardHeight(addCity, 92f)
        addCity.performClick()
        assertTrue(addClicks == 1)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun worldClockScreen_planetOnlyUsesCompactAccessibleAddControl() {
        var addClicks = 0
        setWorldScreen(WorldMode.GLOBE) { addClicks++ }

        val addCity = composeRule.onNodeWithTag("globe_add_city_button")
        addCity
            .assertIsDisplayed()
            .assertHasClickAction()
        val addCityDescription = addCity.fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(addCityDescription.contains(context.getString(R.string.world_add_city)))
        assertCompactAddCityControlFitsWithoutOverlappingGlobe(320f, 640f)
        composeRule.onNodeWithTag("city_strip_add_button").assertDoesNotExist()
        composeRule.onNodeWithTag("city_list_add_button").assertDoesNotExist()

        addCity.performClick()
        assertTrue(addClicks == 1)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w360dp-h400dp")
    fun worldClockScreen_planetOnlyControlFitsShortCompactViewport() {
        setWorldScreen(WorldMode.GLOBE)
        assertCompactAddCityControlFitsWithoutOverlappingGlobe(360f, 400f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w840dp-h480dp")
    fun worldClockScreen_planetOnlyControlFitsWideLandscapeViewport() {
        setWorldScreen(WorldMode.GLOBE)
        assertCompactAddCityControlFitsWithoutOverlappingGlobe(840f, 480f)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w840dp-h480dp")
    fun worldClockScreen_combinedWideLayoutKeepsItsFullSizeListAddControl() {
        var added = false
        setWorldScreen(WorldMode.COMBINED, WindowWidthClass.EXPANDED) { added = true }

        composeRule.onNodeWithTag("globe_add_city_button").assertDoesNotExist()
        val addCity = composeRule.onNodeWithTag("city_list_add_button")
        addCity.assertIsDisplayed()
        assertAddCityCardHeight(addCity, 136f)
        addCity.performClick()
        assertTrue(added)
    }

    private fun setWorldScreen(
        mode: WorldMode,
        windowClass: WindowWidthClass = WindowWidthClass.COMPACT,
        onAddCity: () -> Unit = {}
    ) {
        composeRule.setContent {
            DaylightClockTheme {
                WorldClockScreen(
                    windowClass = windowClass,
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
                    onSelectMode = {},
                    onTransformGlobe = { _, _, _ -> },
                    onOffsetChange = {},
                    onResetGlobe = {},
                    onSelectCity = {},
                    onAddCity = onAddCity,
                    modifier = Modifier.fillMaxSize().testTag("world_screen_root")
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertCompactAddCityControlFitsWithoutOverlappingGlobe(
        expectedWidthDp: Float,
        expectedHeightDp: Float
    ) {
        val density = ApplicationProvider.getApplicationContext<Context>().resources.displayMetrics.density
        val root = composeRule.onNodeWithTag("world_screen_root").fetchSemanticsNode().boundsInRoot
        val add = composeRule.onNodeWithTag("globe_add_city_button").fetchSemanticsNode().boundsInRoot
        val globe = composeRule.onNodeWithTag("globe_viewport_sphere").fetchSemanticsNode().boundsInRoot

        assertTrue("screen width should match the constrained fixture", kotlin.math.abs(root.width / density - expectedWidthDp) < 1f)
        assertTrue("screen height should match the constrained fixture", kotlin.math.abs(root.height / density - expectedHeightDp) < 1f)
        assertTrue("Add city touch target must be at least 48dp wide", add.width / density >= 48f)
        assertTrue("Add city touch target must be at least 48dp high", add.height / density >= 48f)
        assertTrue(
            "Add city control must stay visually compact",
            add.width / density <= 56f && add.height / density <= 56f
        )
        assertTrue(
            "Add city control must remain inside the screen",
            add.left >= root.left && add.top >= root.top && add.right <= root.right && add.bottom <= root.bottom
        )
        assertTrue("Add city control must sit above, not over, the planet", add.bottom <= globe.top)
    }

    private fun assertAddCityCardHeight(
        node: androidx.compose.ui.test.SemanticsNodeInteraction,
        expectedHeightDp: Float
    ) {
        val density = ApplicationProvider.getApplicationContext<Context>().resources.displayMetrics.density
        val heightDp = node.fetchSemanticsNode().boundsInRoot.height / density
        assertTrue(
            "unaffected Add city card should retain its $expectedHeightDp dp height (was $heightDp dp)",
            kotlin.math.abs(heightDp - expectedHeightDp) < 1f
        )
    }
}
