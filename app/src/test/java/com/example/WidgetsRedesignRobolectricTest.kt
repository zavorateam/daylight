package com.example

import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.TextClock
import android.widget.TextView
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
import com.example.platform.widgets.WorldClockWidgetProvider
import com.example.platform.SystemTimeReceiver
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

        // Continuous polar night at 80°N (Dec 21); Tromso still has civil twilight.
        val winterSolstice = utcMillis(2026, 12, 21, 12, 0)
        val continuousPolarNight = SolarEventsCalculator.compute(
            instantMillis = winterSolstice,
            latitudeDeg = 80.0,
            longitudeDeg = 20.0,
            zoneId = "Arctic/Longyearbyen",
            locationConfirmed = true
        )
        assertEquals(SolarState.POLAR_NIGHT, continuousPolarNight.state)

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
        fun polarEvents(month: Int, day: Int, latitude: Double) = SolarEventsCalculator.compute(
            instantMillis = utcMillis(2026, month, day, 12, 0),
            latitudeDeg = latitude,
            longitudeDeg = 0.0,
            zoneId = "UTC",
            locationConfirmed = true
        )

        // At the exact pole, solar elevation is nearly constant through the day. Within civil twilight
        // but below apparent sunrise it is Dawn/Dusk, not a continuous polar night.
        // Phase, polar classification and event duration must use the same Meeus vector
        // as the globe; a mixed NOAA/Meeus model gave contradictory DAY + zero-day length.
        val northMarch19 = polarEvents(3, 19, 90.0)
        assertEquals(SolarState.POLAR_DAY, northMarch19.state)
        assertEquals(1440, northMarch19.dayLengthMinutes)
        assertTrue((northMarch19.sunElevationDeg ?: Double.NEGATIVE_INFINITY) >= -0.833)
        assertEquals(SolarState.POLAR_DAY, polarEvents(3, 20, 90.0).state)

        // In the southern hemisphere, March 22 remains above the apparent horizon;
        // March 23 falls into civil twilight and is therefore Dawn before solar noon.
        val southMarch22 = polarEvents(3, 22, -90.0)
        assertEquals(SolarState.POLAR_DAY, southMarch22.state)
        assertEquals(1440, southMarch22.dayLengthMinutes)
        val southMarch23 = polarEvents(3, 23, -90.0)
        assertEquals(SolarState.DAWN, southMarch23.state)
        assertEquals(0, southMarch23.dayLengthMinutes)
        assertTrue((southMarch23.sunElevationDeg ?: Double.POSITIVE_INFINITY) in -6.0..-0.833)
    }

    @Test
    fun solarCalculator_classifiesCivilTwilightAndApparentSunriseBoundaries() {
        val solarNoon = utcMillis(2026, 3, 20, 12, 0)
        assertEquals(
            SolarState.NIGHT,
            SolarEventsCalculator.classifyState(-6.000001, solarNoon - 1L, solarNoon)
        )
        assertEquals(
            SolarState.DAWN,
            SolarEventsCalculator.classifyState(-6.0, solarNoon - 1L, solarNoon)
        )
        assertEquals(
            SolarState.DAWN,
            SolarEventsCalculator.classifyState(-0.833001, solarNoon - 1L, solarNoon)
        )
        assertEquals(
            SolarState.DAY,
            SolarEventsCalculator.classifyState(-0.833, solarNoon - 1L, solarNoon)
        )
        assertEquals(
            SolarState.DUSK,
            SolarEventsCalculator.classifyState(-6.0, solarNoon + 1L, solarNoon)
        )
        assertEquals(
            SolarState.NIGHT,
            SolarEventsCalculator.classifyState(-6.000001, solarNoon + 1L, solarNoon)
        )
    }

    @Test
    fun solarCalculator_transitionsThroughDawnDayDuskAndNightAroundComputedSunEvents() {
        val noon = utcMillis(2026, 3, 21, 12, 0)
        val baseline = SolarEventsCalculator.compute(noon, 51.5074, -0.1278, "Europe/London", true)
        val sunrise = baseline.sunriseEpochMs!!
        val sunset = baseline.sunsetEpochMs!!
        fun phaseAt(epochMs: Long) = SolarEventsCalculator.compute(
            epochMs, 51.5074, -0.1278, "Europe/London", true
        ).state

        assertEquals(SolarState.DAWN, phaseAt(sunrise - 20L * 60_000L))
        assertEquals(SolarState.DAY, phaseAt(sunrise + 5L * 60_000L))
        assertEquals(SolarState.DAY, phaseAt(sunset - 5L * 60_000L))
        assertEquals(SolarState.DUSK, phaseAt(sunset + 20L * 60_000L))
        assertEquals(SolarState.NIGHT, phaseAt(sunset + 40L * 60_000L))
    }

    @Test
    fun solarCalculator_usesOnePhysicalInstantAcrossZonesAndLocalDatesAcrossDateLine() {
        val instant = utcMillis(2026, 6, 21, 12, 0)
        val londonUtc = SolarEventsCalculator.compute(
            instant, 51.5074, -0.1278, "UTC", true
        )
        val londonLocal = SolarEventsCalculator.compute(
            instant, 51.5074, -0.1278, "Europe/London", true
        )
        assertEquals(londonUtc.sunElevationDeg!!, londonLocal.sunElevationDeg!!, 1e-10)
        assertEquals(londonUtc.state, londonLocal.state)
        val moscowAtSameInstant = SolarEventsCalculator.compute(
            instant, 55.7558, 37.6173, "Europe/Moscow", true
        )
        assertTrue(kotlin.math.abs(londonUtc.sunElevationDeg!! - moscowAtSameInstant.sunElevationDeg!!) > 1.0)

        // The same UTC instant is already the next civil date east of the date line,
        // while it is still the previous date west of it. Event dates follow each zone.
        val dateLineInstant = utcMillis(2026, 1, 1, 11, 30)
        listOf(
            Triple("Pacific/Kiritimati", 1.8721, -157.4278),
            Triple("Pacific/Pago_Pago", -14.2756, -170.7020)
        ).forEach { (zone, lat, lon) ->
            val events = SolarEventsCalculator.compute(dateLineInstant, lat, lon, zone, true)
            assertNotNull(events.sunriseEpochMs)
            val expectedDate = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
                timeInMillis = dateLineInstant
            }
            val sunriseDate = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
                timeInMillis = events.sunriseEpochMs!!
            }
            val sunsetDate = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
                timeInMillis = events.sunsetEpochMs!!
            }
            val solarNoonDate = Calendar.getInstance(TimeZone.getTimeZone(zone)).apply {
                timeInMillis = events.solarNoonEpochMs!!
            }
            assertEquals(expectedDate.get(Calendar.YEAR), sunriseDate.get(Calendar.YEAR))
            assertEquals(expectedDate.get(Calendar.DAY_OF_YEAR), sunriseDate.get(Calendar.DAY_OF_YEAR))
            assertEquals(expectedDate.get(Calendar.YEAR), sunsetDate.get(Calendar.YEAR))
            assertEquals(expectedDate.get(Calendar.DAY_OF_YEAR), sunsetDate.get(Calendar.DAY_OF_YEAR))
            assertEquals(expectedDate.get(Calendar.YEAR), solarNoonDate.get(Calendar.YEAR))
            assertEquals(expectedDate.get(Calendar.DAY_OF_YEAR), solarNoonDate.get(Calendar.DAY_OF_YEAR))
            assertEquals(
                solarNoonDate.get(Calendar.HOUR_OF_DAY) * 60 + solarNoonDate.get(Calendar.MINUTE),
                events.solarNoonMinutesOfDay
            )
        }

        // London DST transition: solar event epochs stay tied to the local civil date
        // while the UTC offset changes before local noon.
        val londonDstInstant = utcMillis(2026, 3, 29, 12, 0)
        val londonDst = SolarEventsCalculator.compute(
            londonDstInstant, 51.5074, -0.1278, "Europe/London", true
        )
        val londonLocalDate = Calendar.getInstance(TimeZone.getTimeZone("Europe/London")).apply {
            timeInMillis = londonDstInstant
        }
        listOf(londonDst.sunriseEpochMs!!, londonDst.solarNoonEpochMs!!, londonDst.sunsetEpochMs!!).forEach { event ->
            val eventDate = Calendar.getInstance(TimeZone.getTimeZone("Europe/London")).apply {
                timeInMillis = event
            }
            assertEquals(londonLocalDate.get(Calendar.YEAR), eventDate.get(Calendar.YEAR))
            assertEquals(londonLocalDate.get(Calendar.DAY_OF_YEAR), eventDate.get(Calendar.DAY_OF_YEAR))
        }
    }

    @Test
    fun solarCalculator_keepsCivilTwilightWhenApparentSunNeverRises() {
        val beforeSolarNoon = SolarEventsCalculator.compute(
            utcMillis(2026, 12, 21, 10, 0),
            69.6492,
            18.9553,
            "Europe/Oslo",
            true
        )
        val afterSolarNoon = SolarEventsCalculator.compute(
            utcMillis(2026, 12, 21, 11, 0),
            69.6492,
            18.9553,
            "Europe/Oslo",
            true
        )
        assertEquals(SolarState.DAWN, beforeSolarNoon.state)
        assertEquals(SolarState.DUSK, afterSolarNoon.state)
        assertTrue(beforeSolarNoon.sunriseEpochMs == null)
        assertTrue(beforeSolarNoon.sunsetEpochMs == null)
    }

    @Test
    fun earthWidget_localizesFourPhasesMapsContinuousPolarStatesAndRefreshesOnClockChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetStateStore(context)
        assertEquals("Dawn", EarthWidgetProvider.solarStatusText(context, SolarState.DAWN))
        assertEquals("Day", EarthWidgetProvider.solarStatusText(context, SolarState.DAY))
        assertEquals("Dusk", EarthWidgetProvider.solarStatusText(context, SolarState.DUSK))
        assertEquals("Night", EarthWidgetProvider.solarStatusText(context, SolarState.NIGHT))
        assertEquals("Day", EarthWidgetProvider.solarStatusText(context, SolarState.POLAR_DAY))
        assertEquals("Night", EarthWidgetProvider.solarStatusText(context, SolarState.POLAR_NIGHT))

        assertTrue(SystemTimeReceiver.isSupportedAction(android.content.Intent.ACTION_TIME_CHANGED))
        assertTrue(SystemTimeReceiver.isSupportedAction(android.content.Intent.ACTION_DATE_CHANGED))
        assertTrue(SystemTimeReceiver.isSupportedAction(android.content.Intent.ACTION_TIMEZONE_CHANGED))

        store.saveSnapshot(WidgetSnapshot(homeCityName = "London", homeZoneId = "Europe/London"))
        store.saveRichContext(
            WidgetRichContext(
                observerLocationConfirmed = true,
                observerLat = 51.5074,
                observerLon = -0.1278,
                observerZoneId = "Europe/London",
                locationLabel = "London"
            )
        )
        val earthViews = EarthWidgetProvider.buildRemoteViews(
            context,
            widgetId = 990,
            instantMillis = utcMillis(2026, 6, 21, 12, 0)
        ).apply(context, null)
        assertEquals("Day", earthViews.findViewById<TextView>(R.id.widget_earth_status).text.toString())
        assertEquals("Europe/London", earthViews.findViewById<TextClock>(R.id.widget_earth_clock).timeZone)

        val fallbackSnapshot = WidgetSnapshot(
            homeZoneId = "Europe/London",
            homeZoneUsesSystemDefault = true
        )
        store.saveSnapshot(fallbackSnapshot)
        assertTrue(store.loadSnapshot().homeZoneUsesSystemDefault)
        store.saveSnapshot(WidgetSnapshot(homeCityName = "Europe/London", homeZoneId = "Europe/London"))
        context.getSharedPreferences("daylight_widgets", Context.MODE_PRIVATE)
            .edit().remove("world_zone_system_default").commit()
        assertTrue(store.loadSnapshot().homeZoneUsesSystemDefault)
        store.saveSnapshot(WidgetSnapshot(homeCityName = "London", homeZoneId = "Europe/London"))
        context.getSharedPreferences("daylight_widgets", Context.MODE_PRIVATE)
            .edit().remove("world_zone_system_default").commit()
        assertFalse(store.loadSnapshot().homeZoneUsesSystemDefault)
        store.saveSnapshot(fallbackSnapshot)
        val unconfirmedContext = WidgetRichContext(
            observerLocationConfirmed = false,
            observerZoneId = "Europe/London"
        )
        assertEquals(
            "Asia/Tokyo",
            com.example.platform.widgets.resolveWidgetObserverZone(
                fallbackSnapshot, unconfirmedContext, systemZoneId = "Asia/Tokyo"
            )
        )
        val confirmedContext = unconfirmedContext.copy(
            observerLocationConfirmed = true,
            observerZoneId = "Europe/Oslo"
        )
        assertEquals(
            "Europe/Oslo",
            com.example.platform.widgets.resolveWidgetObserverZone(
                fallbackSnapshot, confirmedContext, systemZoneId = "Asia/Tokyo"
            )
        )

        val previousDefault = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            store.saveRichContext(unconfirmedContext)
            val earthFallback = EarthWidgetProvider.buildRemoteViews(
                context,
                widgetId = 992,
                instantMillis = utcMillis(2026, 6, 21, 12, 0)
            ).apply(context, null)
            assertEquals("Asia/Tokyo", earthFallback.findViewById<TextClock>(R.id.widget_earth_clock).timeZone)
            assertEquals("Asia/Tokyo", earthFallback.findViewById<TextView>(R.id.widget_earth_city).text.toString())

            val worldClock = WorldClockWidgetProvider.buildRemoteViews(context, widgetId = 991)
                .apply(context, null)
            assertEquals("Asia/Tokyo", worldClock.findViewById<TextClock>(R.id.widget_world_clock).timeZone)
            assertEquals("Asia/Tokyo", worldClock.findViewById<TextView>(R.id.widget_world_city).text.toString())
        } finally {
            TimeZone.setDefault(previousDefault)
        }
    }

    @Test
    fun systemTimeReceiver_isManifestRegisteredForTimeDateAndTimezoneChanges() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        listOf(
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED
        ).forEach { action ->
            val receivers = context.packageManager.queryBroadcastReceivers(
                Intent(action),
                PackageManager.MATCH_ALL
            )
            assertTrue(
                "SystemTimeReceiver must be registered for $action",
                receivers.any {
                    it.activityInfo?.name == ComponentName(context, SystemTimeReceiver::class.java).className
                }
            )
        }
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
