package com.example

import android.content.Context
import android.content.res.Configuration
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.integrations.IntegrationState
import com.example.data.integrations.WeatherIntegrationRepository
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.domain.AppRoute
import com.example.domain.DownMenuRoute
import com.example.domain.PrimaryTab
import com.example.domain.UiText
import com.example.ui.state.DaylightClockViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ViewModelAndWeatherEdgeCasesRobolectricTest {

    @get:Rule
    val globalTimeout: Timeout = Timeout.seconds(30)

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var vmStore: ViewModelStore
    private lateinit var db: DaylightDatabase
    private lateinit var repo: DaylightLocalRepository
    private var fakeMono = 10_000L
    private var fakeWall = 1_766_000_000_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        vmStore = ViewModelStore()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, DaylightDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        repo = DaylightLocalRepository(db)
        fakeMono = 10_000L
        fakeWall = 1_766_000_000_000L
    }

    @After
    fun tearDown() {
        if (::vmStore.isInitialized) vmStore.clear()
        if (::db.isInitialized) db.close()
        Dispatchers.resetMain()
    }

    private fun newVm(withRepo: Boolean = false): DaylightClockViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                DaylightClockViewModel(
                    elapsedRealtimeProvider = { fakeMono },
                    wallClockProvider = { fakeWall },
                    repository = if (withRepo) repo else null
                ) as T
        }
        return ViewModelProvider(vmStore, factory).get(
            "vm_${withRepo}_${System.nanoTime()}",
            DaylightClockViewModel::class.java
        )
    }

    @Test
    fun toggleTabVisibility_enforcesMinimumTwoTabs() {
        val vm = newVm()
        vm.toggleTabVisibility(PrimaryTab.WORLD)
        vm.toggleTabVisibility(PrimaryTab.STOPWATCH)
        assertEquals(setOf(PrimaryTab.ALARMS, PrimaryTab.TIMERS), vm.uiState.value.preferences.visibleTabs)

        vm.toggleTabVisibility(PrimaryTab.ALARMS)
        vm.toggleTabVisibility(PrimaryTab.TIMERS)
        assertEquals(setOf(PrimaryTab.ALARMS, PrimaryTab.TIMERS), vm.uiState.value.preferences.visibleTabs)

        vm.toggleTabVisibility(PrimaryTab.WORLD)
        assertTrue(PrimaryTab.WORLD in vm.uiState.value.preferences.visibleTabs)
    }

    @Test
    fun addAndRemoveCities_handlesDuplicateHomeAndEmptyState() = runBlocking {
        val vm = newVm(withRepo = true)
        testDispatcher.scheduler.runCurrent()

        vm.addCity("moscow")
        testDispatcher.scheduler.runCurrent()
        vm.addCity("tokyo")
        testDispatcher.scheduler.runCurrent()

        // Duplicate add must NOT overwrite existing home city sortOrder / isHome flag
        vm.addCity("moscow")
        testDispatcher.scheduler.runCurrent()
        val stored = repo.observeSavedCities().first().associateBy { it.cityId }
        assertEquals(2, stored.size)
        assertTrue("Expected moscow to stay home after duplicate addCity", stored.getValue("moscow").isHome)
        assertEquals(0, stored.getValue("moscow").sortOrder)

        // Removing nonexistent city is a safe no-op
        vm.removeCity("nonexistent-city")
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("moscow", "tokyo"), vm.uiState.value.savedCityIds)

        // Removing home city promotes the next saved city
        vm.removeCity("moscow")
        testDispatcher.scheduler.runCurrent()
        assertEquals("tokyo", vm.uiState.value.homeCityId)
        assertEquals("tokyo", vm.uiState.value.selectedCityId)

        // Removing last city clears homeCityId and selectedCityId
        vm.removeCity("tokyo")
        testDispatcher.scheduler.runCurrent()
        assertTrue(vm.uiState.value.savedCityIds.isEmpty())
        assertEquals("", vm.uiState.value.homeCityId)
        assertEquals("", vm.uiState.value.selectedCityId)
    }

    @Test
    fun downMenuAndNavigateBack_handleEmptyAndNestedStacks() {
        val vm = newVm()
        vm.popDownMenu()
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())

        vm.openNewAlarmEditor()
        vm.pushDownMenu(DownMenuRoute.CityDetail("moscow"))
        assertEquals(2, vm.uiState.value.downMenuStack.size)
        vm.popDownMenu()
        assertEquals(1, vm.uiState.value.downMenuStack.size)
        assertTrue(vm.uiState.value.alarmDraft != null)

        vm.popDownMenu()
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
        assertNull(vm.uiState.value.alarmDraft)

        vm.navigate(AppRoute.SETTINGS)
        vm.navigate(AppRoute.WIDGETS)
        vm.navigateBackFromSecondary()
        assertEquals(AppRoute.SETTINGS, vm.uiState.value.route)

        vm.navigate(AppRoute.SLEEP)
        vm.navigateBackFromSecondary()
        assertEquals(AppRoute.WAKE, vm.uiState.value.route)
    }

    @Test
    fun timerAndStopwatch_handleExtremeAndPausedEdgeCases() {
        val vm = newVm()

        assertTrue(vm.createTimer("", 0))
        val tiny = vm.uiState.value.timers.last()
        assertEquals(10, tiny.totalSeconds)
        assertEquals("Timer", tiny.name)

        assertTrue(vm.createTimer("Long", 999_999))
        val huge = vm.uiState.value.timers.last()
        assertEquals(10_800, huge.totalSeconds)

        fakeMono += 5_000L
        vm.resetTimer(tiny.id)
        val afterReset = vm.uiState.value.timers.first { it.id == tiny.id }
        assertFalse(afterReset.running)
        assertEquals(10, afterReset.remainingSeconds)

        vm.deleteTimer(huge.id)
        assertFalse(vm.uiState.value.timers.any { it.id == huge.id })

        vm.recordStopwatchLap()
        assertTrue(vm.uiState.value.stopwatch.laps.isEmpty())
        vm.saveStopwatchSession()
        assertNull(vm.uiState.value.toast)

        vm.toggleStopwatch()
        fakeMono += 2_500L
        vm.recordStopwatchLap()
        assertEquals(1, vm.uiState.value.stopwatch.laps.size)
        assertEquals(2_500L, vm.uiState.value.stopwatch.laps.first().totalMs)

        vm.toggleStopwatch()
        fakeMono += 5_000L
        vm.recordStopwatchLap()
        assertEquals(1, vm.uiState.value.stopwatch.laps.size)

        vm.toggleStopwatch()
        fakeMono += 1_500L
        vm.recordStopwatchLap()
        assertEquals(2, vm.uiState.value.stopwatch.laps.size)
        assertEquals(4_000L, vm.uiState.value.stopwatch.laps.last().totalMs)
        assertEquals(1_500L, vm.uiState.value.stopwatch.laps.last().splitMs)

        vm.resetStopwatch()
        assertEquals(0L, vm.uiState.value.stopwatchDisplayMs)
        assertTrue(vm.uiState.value.stopwatch.laps.isEmpty())
    }

    @Test
    fun sleepSession_midnightCrossingNapAndDeleteNonexistent() {
        val vm = newVm()
        vm.logSleepSession(bedMinutesOfDay = 23 * 60 + 30, wakeMinutesOfDay = 7 * 60 + 15, source = "manual", daysAgo = -3)
        val night = vm.uiState.value.wake.loggedSessions.single()
        assertEquals(7L * 60 + 45, (night.wakeEpochMs!! - night.bedEntryEpochMs) / 60_000L)
        assertNull(night.lastActivityEpochMs)
        assertNull(night.sleepOnsetEpochMs)

        vm.logSleepSession(bedMinutesOfDay = 13 * 60, wakeMinutesOfDay = 14 * 60 + 30, source = "manual", daysAgo = 0)
        assertEquals(2, vm.uiState.value.wake.loggedSessions.size)
        val nap = vm.uiState.value.wake.loggedSessions.first { it.nightId != night.nightId }
        assertEquals(90L, (nap.wakeEpochMs!! - nap.bedEntryEpochMs) / 60_000L)

        vm.deleteSleepSession("missing-id")
        assertEquals(2, vm.uiState.value.wake.loggedSessions.size)
    }

    @Test
    fun buildExportJson_isValidAndExcludesSecrets() {
        val vm = newVm()
        vm.updatePreferences { it.copy(homeAssistantUrl = "https://ha.local:8123", homeAssistantOptIn = true) }
        val raw = vm.buildExportJson()
        val parsed = JSONObject(raw)
        assertEquals("Daylight Clock", parsed.getString("app"))
        assertTrue(parsed.has("preferences"))
        assertTrue(parsed.has("alarms"))
        assertTrue(parsed.has("timers"))
        val lower = raw.lowercase(Locale.ROOT)
        assertFalse(lower.contains("token"))
        assertFalse(lower.contains("password"))
        assertFalse(lower.contains("secret"))
        assertFalse(lower.contains("authorization"))
    }

    @Test
    fun weatherParser_rejectsMalformedAndOutOfRangePayloads() {
        val baseLat = 55.75
        val baseLon = 37.61
        val now = 1_766_000_000_000L

        val cases = listOf(
            "not json",
            "{}",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":120.0,"weather_code":1,"wind_speed_10m":5.0}}""",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":10.0,"weather_code":1,"wind_speed_10m":-1.0}}""",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":10.0},"hourly":{"time":[1766001600],"diffuse_radiation":[],"direct_radiation":[0],"direct_normal_irradiance":[0],"shortwave_radiation":[0]},"hourly_units":{"diffuse_radiation":"W/m²","direct_radiation":"W/m²","direct_normal_irradiance":"W/m²","shortwave_radiation":"W/m²"}}""",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":10.0},"hourly":{"time":[1766001600],"diffuse_radiation":[10],"direct_radiation":[0],"direct_normal_irradiance":[0],"shortwave_radiation":[10]},"hourly_units":{"diffuse_radiation":"lux","direct_radiation":"W/m²","direct_normal_irradiance":"W/m²","shortwave_radiation":"W/m²"}}""",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":10.0},"hourly":{"time":[1766001600],"diffuse_radiation":[-5],"direct_radiation":[0],"direct_normal_irradiance":[0],"shortwave_radiation":[0]},"hourly_units":{"diffuse_radiation":"W/m²","direct_radiation":"W/m²","direct_normal_irradiance":"W/m²","shortwave_radiation":"W/m²"}}""",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":10.0},"hourly":{"time":[1766001600,1766001600],"diffuse_radiation":[10,10],"direct_radiation":[0,0],"direct_normal_irradiance":[0,0],"shortwave_radiation":[10,10]},"hourly_units":{"diffuse_radiation":"W/m²","direct_radiation":"W/m²","direct_normal_irradiance":"W/m²","shortwave_radiation":"W/m²"}}""",
            """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":10.0},"hourly":{"time":[1766001600],"diffuse_radiation":[2500],"direct_radiation":[0],"direct_normal_irradiance":[0],"shortwave_radiation":[2500]},"hourly_units":{"diffuse_radiation":"W/m²","direct_radiation":"W/m²","direct_normal_irradiance":"W/m²","shortwave_radiation":"W/m²"}}"""
        )

        cases.forEachIndexed { idx, payload ->
            val result = WeatherIntegrationRepository.parseOpenMeteoResponse(payload, now, baseLat, baseLon)
            assertEquals("Case #$idx should return ERROR", IntegrationState.ERROR, result.state)
        }

        val validWithNulls = """{"latitude":55.75,"longitude":37.61,"current":{"temperature_2m":12.5,"weather_code":2,"wind_speed_10m":4.2},"hourly":{"time":[1766001600,1766005200],"diffuse_radiation":[null,150.0],"direct_radiation":[0,100.0],"direct_normal_irradiance":[0,200.0],"shortwave_radiation":[null,250.0]},"hourly_units":{"diffuse_radiation":"W/m²","direct_radiation":"W/m²","direct_normal_irradiance":"W/m²","shortwave_radiation":"W/m²"}}"""
        val ok = WeatherIntegrationRepository.parseOpenMeteoResponse(validWithNulls, now, baseLat, baseLon)
        assertEquals(IntegrationState.CONNECTED, ok.state)
        assertEquals(2, ok.radiationSamples.size)
        assertNull(ok.radiationSamples[0].diffuseHorizontalIrradianceWm2)
        assertEquals(150.0, ok.radiationSamples[1].diffuseHorizontalIrradianceWm2!!, 1e-6)
    }

    @Test
    fun uiTextAndLocaleStrings_resolveWithoutStaleAboutText() {
        val baseContext = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("hello", UiText.Dynamic("hello").resolve(baseContext))
        assertTrue(UiText.AlarmScheduled(true, 0, 0, 0, exact = true).resolve(baseContext).isNotBlank())
        assertTrue(UiText.AlarmScheduled(false, 1, 2, 3, exact = false).resolve(baseContext).isNotBlank())

        listOf("en", "ru", "es", "fr", "hi", "zh", "ar").forEach { tag ->
            val cfg = Configuration(baseContext.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            }
            val localized = baseContext.createConfigurationContext(cfg)
            val aboutPhase = localized.getString(R.string.setting_about_phase)
            val modelNote = localized.getString(R.string.setting_about_model_note)
            assertFalse("Stale Phase 03 in $tag", aboutPhase.contains("Phase 03", ignoreCase = true))
            assertFalse("Stale Фаза 03 in $tag", aboutPhase.contains("Фаза 03", ignoreCase = true))
            assertTrue("Empty model note in $tag", modelNote.isNotBlank())
        }
    }
}
