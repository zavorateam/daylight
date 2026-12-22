package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppReferenceData
import com.example.design.DaylightClockTheme
import com.example.domain.ClockStyle
import com.example.domain.SolarEventsCalculator
import com.example.domain.SolarState
import com.example.domain.WidgetFamily
import com.example.domain.WidgetPaletteId
import com.example.domain.WindowWidthClass
import com.example.feature.widgets.WidgetsScreen
import com.example.feature.worldclock.GlobeGeometry
import com.example.platform.widgets.DayTimelineInput
import com.example.platform.widgets.DayTimelineWidgetBitmapRenderer
import com.example.platform.widgets.DayTimelineWidgetProvider
import com.example.platform.widgets.EarthWidgetBitmapRenderer
import com.example.platform.widgets.EarthWidgetProvider
import com.example.platform.widgets.InstalledWidgetInstance
import com.example.platform.widgets.WidgetPalettes
import com.example.platform.widgets.WidgetPerInstanceConfig
import com.example.platform.widgets.WidgetRichContext
import com.example.platform.widgets.WidgetSnapshot
import com.example.platform.widgets.WidgetStateStore
import com.example.platform.widgets.WidgetTimeMath
import com.example.ui.state.DaylightClockViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetsRedesignRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, min: Int): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, hour, min, 0)
        }.timeInMillis
    }

    @Test
    fun solarCalculator_computesReasonableEquinoxAndHandlesPolarAndMissing() {
        val equinoxNoon = utcMillis(2026, 3, 21, 12, 0)
        val london = SolarEventsCalculator.compute(
            instantMillis = equinoxNoon,
            latitudeDeg = 51.5074,
            longitudeDeg = -0.1278,
            zoneId = "Europe/London",
            locationConfirmed = true
        )
        assertEquals(SolarState.DAY, london.state)
        assertNotNull(london.sunriseMinutesOfDay)
        assertNotNull(london.sunsetMinutesOfDay)
        assertTrue(london.dayLengthMinutes!! in 690..750)

        // Polar day in Tromso (June 21)
        val summerSolstice = utcMillis(2026, 6, 21, 12, 0)
        val tromsoSummer = SolarEventsCalculator.compute(
            instantMillis = summerSolstice,
            latitudeDeg = 69.6492,
            longitudeDeg = 18.9553,
            zoneId = "Europe/Oslo",
            locationConfirmed = true
        )
        assertEquals(SolarState.POLAR_DAY, tromsoSummer.state)

        // Polar night in Tromso (Dec 21)
        val winterSolstice = utcMillis(2026, 12, 21, 12, 0)
        val tromsoWinter = SolarEventsCalculator.compute(
            instantMillis = winterSolstice,
            latitudeDeg = 69.6492,
            longitudeDeg = 18.9553,
            zoneId = "Europe/Oslo",
            locationConfirmed = true
        )
        assertEquals(SolarState.POLAR_NIGHT, tromsoWinter.state)

        // Unconfirmed or NaN coordinates must report UNAVAILABLE
        val unconfirmed = SolarEventsCalculator.compute(
            instantMillis = equinoxNoon,
            latitudeDeg = 55.75,
            longitudeDeg = 37.61,
            zoneId = "Europe/Moscow",
            locationConfirmed = false
        )
        assertEquals(SolarState.UNAVAILABLE, unconfirmed.state)

        val invalid = SolarEventsCalculator.compute(
            instantMillis = equinoxNoon,
            latitudeDeg = Double.NaN,
            longitudeDeg = 37.61,
            zoneId = "UTC",
            locationConfirmed = true
        )
        assertEquals(SolarState.UNAVAILABLE, invalid.state)

        val invalidZone = SolarEventsCalculator.compute(
            instantMillis = equinoxNoon,
            latitudeDeg = 51.5074,
            longitudeDeg = -0.1278,
            zoneId = "Not/A_Real_Zone",
            locationConfirmed = true
        )
        assertEquals(SolarState.UNAVAILABLE, invalidZone.state)
        assertEquals(null, SolarEventsCalculator.currentMinutesOfDay(equinoxNoon, "Not/A_Real_Zone"))
    }

    @Test
    fun solarCalculator_exactPolesRespectApparentHorizonRefractionBand() {
        fun polarState(month: Int, day: Int, latitude: Double) = SolarEventsCalculator.compute(
            instantMillis = utcMillis(2026, month, day, 12, 0),
            latitudeDeg = latitude,
            longitudeDeg = 0.0,
            zoneId = "UTC",
            locationConfirmed = true
        ).state

        // NOAA declination crosses the apparent -0.833° horizon between these dates.
        assertEquals(SolarState.POLAR_NIGHT, polarState(3, 19, 90.0))
        assertEquals(SolarState.POLAR_DAY, polarState(3, 20, 90.0))
        // In the southern hemisphere, +0.723° declination still leaves the sun
        // above the apparent horizon; +1.118° moves it below that threshold.
        assertEquals(SolarState.POLAR_DAY, polarState(3, 23, -90.0))
        assertEquals(SolarState.POLAR_NIGHT, polarState(3, 24, -90.0))
    }

    @Test
    fun earthObserverCameraCentersTheActualObserverAtPolesAndAntimeridian() {
        val latitudes = listOf(-90.0, -89.9, -75.0, 0.0, 75.0, 89.9, 90.0)
        val longitudes = listOf(-180.0, -90.0, 0.0, 90.0, 180.0)
        latitudes.forEach { latitude ->
            longitudes.forEach { longitude ->
                val (rotX, rotY) = EarthWidgetBitmapRenderer.observerCameraRotation(latitude, longitude)
                val projected = GlobeGeometry.projectLatLon(latitude, longitude, rotX, rotY, zoom = 1f)
                assertEquals("observer x at $latitude,$longitude", 0f, projected.x, 0.00001f)
                assertEquals("observer y at $latitude,$longitude", 0f, projected.y, 0.00001f)
                assertEquals("observer z at $latitude,$longitude", 1f, projected.z, 0.00001f)
            }
        }
    }

    @Test
    fun wakeConfigEditsRefreshEarthAndTimelineRichWidgetContextImmediately() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetStateStore(context)
        var refreshCount = 0
        val viewModel = DaylightClockViewModel(
            wallClockProvider = { utcMillis(2026, 6, 15, 10, 0) },
            widgetStateStore = store,
            onRefreshWidgets = { refreshCount += 1 }
        )

        viewModel.updateWakeConfigEntity { it.copy(bedMinutesOfDay = 22 * 60 + 30) }

        assertEquals(22 * 60 + 30, store.loadRichContext().scheduledBedMinutes)
        assertEquals(1, refreshCount)
    }

    @Test
    fun renderers_produceBoundedBitmapsAndFourDistinctTimelineMarkers() {
        val now = utcMillis(2026, 6, 15, 10, 0)
        val earthBmp = EarthWidgetBitmapRenderer.render(
            context = null,
            instantMillis = now,
            observerLatDeg = 55.75,
            observerLonDeg = 37.61,
            palette = WidgetPalettes.OCEAN,
            sizePx = 1024 // should clamp to MAX_SIZE_PX (320)
        )
        assertEquals(EarthWidgetBitmapRenderer.MAX_SIZE_PX, earthBmp.width)
        assertEquals(EarthWidgetBitmapRenderer.MAX_SIZE_PX, earthBmp.height)
        earthBmp.recycle()

        val solar = SolarEventsCalculator.compute(
            instantMillis = now,
            latitudeDeg = 55.75,
            longitudeDeg = 37.61,
            zoneId = "Europe/Moscow",
            locationConfirmed = true
        )
        val input = DayTimelineInput(
            instantMillis = now,
            zoneId = "Europe/Moscow",
            use24Hour = true,
            solarEvents = solar,
            bedMinutesOfDay = 23 * 60,
            wakeMinutesOfDay = 7 * 60 + 15,
            palette = WidgetPalettes.MIDNIGHT_PLUM
        )
        val markers = DayTimelineWidgetBitmapRenderer.computeMarkerPositions(input)
        assertEquals(4, markers.size)
        assertEquals(setOf("bed", "wake", "sunrise", "sunset"), markers.map { it.key }.toSet())

        val timelineBmp = DayTimelineWidgetBitmapRenderer.render(input, widthPx = 600, heightPx = 160)
        assertEquals(600, timelineBmp.width)
        assertEquals(160, timelineBmp.height)
        timelineBmp.recycle()
    }

    @Test
    fun widgetStateStore_isolatesPerInstanceConfigsAndDetectsStaleness() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetStateStore(context)
        store.saveInstanceConfig(
            WidgetPerInstanceConfig(appWidgetId = 10, paletteId = WidgetPaletteId.OCEAN, style = ClockStyle.ANALOG, showSecondary = false)
        )
        store.saveInstanceConfig(
            WidgetPerInstanceConfig(appWidgetId = 20, paletteId = WidgetPaletteId.CORAL, style = ClockStyle.DIGITAL, showSecondary = true)
        )
        val c10 = store.loadInstanceConfig(10, WidgetFamily.WORLD)
        val c20 = store.loadInstanceConfig(20, WidgetFamily.WORLD)
        assertEquals(WidgetPaletteId.OCEAN, c10.paletteId)
        assertEquals(WidgetPaletteId.CORAL, c20.paletteId)
        assertFalse(c10.showSecondary)
        assertTrue(c20.showSecondary)

        store.deleteInstanceConfig(10)
        assertTrue(WidgetTimeMath.isSnapshotStale(0L, 1_000_000L))
        assertTrue(WidgetTimeMath.isSnapshotStale(1_000L, 1_000L + WidgetTimeMath.STALE_THRESHOLD_MS + 10L))
        assertFalse(WidgetTimeMath.isSnapshotStale(1_000L, 1_000L + 60_000L))
    }

    @Test
    fun providers_buildRemoteViewsForEarthAndDayTimelineWithoutCrash() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetStateStore(context)
        store.saveSnapshot(
            WidgetSnapshot(
                homeCityName = "Berlin",
                homeZoneId = "Europe/Berlin",
                nextAlarmTime = "07:15",
                nextAlarmEnabled = true,
                updatedAtEpochMs = System.currentTimeMillis()
            )
        )
        store.saveRichContext(
            WidgetRichContext(
                observerLocationConfirmed = true,
                observerLat = 52.52,
                observerLon = 13.405,
                observerZoneId = "Europe/Berlin",
                locationLabel = "Berlin",
                scheduledBedMinutes = 23 * 60,
                scheduledWakeMinutes = 7 * 60 + 15,
                hasConfirmedSchedule = true,
                updatedAtEpochMs = System.currentTimeMillis()
            )
        )
        val earthViews = EarthWidgetProvider.buildRemoteViews(context, widgetId = 77)
        val timelineViews = DayTimelineWidgetProvider.buildRemoteViews(context, widgetId = 88)
        assertNotNull(earthViews)
        assertNotNull(timelineViews)
    }

    @Test
    fun widgetsScreen_showsInstalledInstancesAndCatalogWithoutFakeSizeSelector() {
        composeRule.setContent {
            DaylightClockTheme {
                WidgetsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    widgets = AppReferenceData.widgetFamilies,
                    showSettingsNav = false,
                    onSelectSettingsSection = {},
                    onOpenConfigurator = {},
                    onBack = {},
                    installedInstancesOverrideForTest = listOf(
                        InstalledWidgetInstance(appWidgetId = 501, family = WidgetFamily.EARTH)
                    ),
                    canPinOverrideForTest = true
                )
            }
        }
        composeRule.onNodeWithTag("installed_widget_501").assertIsDisplayed()
        composeRule.onNodeWithTag("widget_card_w-earth").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithTag("widget_size_w-earth_small").assertCountEquals(0)
    }
}
