package com.example

import com.example.domain.ClockFormat
import com.example.domain.DownMenuRoute
import com.example.domain.PrimaryTab
import com.example.domain.TimeFormatting
import com.example.domain.WorldMode
import com.example.ui.state.DaylightClockViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class DaylightClockUnitTest {

    @Test
    fun formatAlarmDisplay_12hAnd24h() {
        val am = TimeFormatting.formatAlarmDisplay(0, 5, ClockFormat.H12)
        assertEquals("12:05", am.numerals)
        assertEquals("AM", am.period)

        val pm = TimeFormatting.formatAlarmDisplay(13, 30, ClockFormat.H12)
        assertEquals("1:30", pm.numerals)
        assertEquals("PM", pm.period)

        val h24 = TimeFormatting.formatAlarmDisplay(7, 20, ClockFormat.H24)
        assertEquals("07:20", h24.numerals)
        assertEquals("", h24.period)
    }

    @Test
    fun formatDuration_andStopwatch() {
        assertEquals("03:04", TimeFormatting.formatDuration(184))
        assertEquals("1:01:05", TimeFormatting.formatDuration(3665))
        val sw = TimeFormatting.formatStopwatch(65_430L)
        assertEquals("01:05", sw.main)
        assertEquals(".43", sw.centiseconds)
    }

    @Test
    fun computeSunDirection_isUnitVector() {
        val v = TimeFormatting.computeSunDirection(1_766_060_392_000L)
        val norm = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        assertTrue("Expected unit vector, got $norm", abs(norm - 1.0) < 1e-6)
    }

    @Test
    fun parseTimeInput_validatesBounds() {
        assertEquals(7 to 30, TimeFormatting.parseTimeInput("07:30"))
        assertNull(TimeFormatting.parseTimeInput("25:00"))
        assertNull(TimeFormatting.parseTimeInput("12:60"))
        assertNull(TimeFormatting.parseTimeInput("bad"))
    }

    @Test
    fun computeCityTimeData_resolvesIanaOffset() {
        val data = TimeFormatting.computeCityTimeData(
            zoneId = "Europe/Moscow",
            homeZoneId = "Europe/Moscow",
            instantMillis = 1_734_519_600_000L, // Dec 2024
            clockFormat = ClockFormat.H24,
            showSeconds = false
        )
        assertEquals("UTC+3", data.utcOffsetLabel)
        assertEquals(0, data.offsetFromHomeMinutes)
    }

    @Test
    fun alarmEditor_preservesDraftAcrossNestedDownMenuAndEnabledState() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        val target = vm.uiState.value.alarms.first { !it.enabled }
        vm.openEditAlarmEditor(target.id)
        vm.updateAlarmDraft { it.copy(label = "Тренировка") }

        vm.pushDownMenu(DownMenuRoute.SoundPicker)
        vm.updateAlarmDraft { it.copy(soundName = "Sunrise") }
        vm.popDownMenu()

        vm.pushDownMenu(DownMenuRoute.SnoozePicker)
        vm.updateAlarmDraft { it.copy(snoozeMinutes = 15) }
        vm.popDownMenu()

        val draft = vm.uiState.value.alarmDraft
        assertNotNull(draft)
        assertEquals("Тренировка", draft!!.label)
        assertEquals("Sunrise", draft.soundName)
        assertEquals(15, draft.snoozeMinutes)

        vm.saveAlarmDraft()
        val updated = vm.uiState.value.alarms.first { it.id == target.id }
        assertEquals("Тренировка", updated.label)
        assertEquals("Sunrise", updated.soundName)
        assertEquals(15, updated.snoozeMinutes)
        assertFalse("Editing must not alter enabled state", updated.enabled)
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
    }

    @Test
    fun stopwatch_usesMonotonicElapsedClock() {
        var fakeMono = 10_000L
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { fakeMono },
            wallClockProvider = { 0L }
        )
        vm.toggleStopwatch()
        fakeMono += 2_500L
        vm.recordStopwatchLap()
        fakeMono += 1_500L
        vm.toggleStopwatch()

        val sw = vm.uiState.value.stopwatch
        assertFalse(sw.running)
        assertEquals(4_000L, sw.accumulatedMs)
        assertEquals(1, sw.laps.size)
        assertEquals(2_500L, sw.laps.first().splitMs)
    }

    @Test
    fun timer_tracksDeadlineCorrectly() {
        var fakeMono = 5_000L
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { fakeMono },
            wallClockProvider = { 0L }
        )
        val first = vm.uiState.value.timers.first()
        val initialRem = first.remainingSeconds
        vm.toggleTimer(first.id)
        fakeMono += 3_000L
        vm.toggleTimer(first.id) // pause after 3s

        val paused = vm.uiState.value.timers.first { it.id == first.id }
        assertFalse(paused.running)
        assertEquals(initialRem - 3, paused.remainingSeconds)
    }

    @Test
    fun wakeStatus_preservesExactModelKeys() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 0L },
            wallClockProvider = { 0L }
        )
        assertEquals("PROVISIONAL_NOT_PERSONALIZED", vm.uiState.value.wake.statusKey.name)
        assertFalse(vm.uiState.value.wake.hasPhaseAnchor)
        vm.setPhaseAnchor(22, 0)
        assertTrue(vm.uiState.value.wake.hasPhaseAnchor)
        // With real v0.3.1 model rules, 1/5 personal signals remains provisional (not partial).
        assertEquals("PROVISIONAL_NOT_PERSONALIZED", vm.uiState.value.wake.statusKey.name)
        vm.clearPhaseAnchor()
        assertFalse(vm.uiState.value.wake.hasPhaseAnchor)
    }

    @Test
    fun palettes_haveFourOrthogonalLightDarkPairs() {
        val pairs = com.example.design.DaylightPalettes.pairs
        assertEquals(4, pairs.size)
        pairs.forEach { pair ->
            assertTrue("${pair.displayName} dark variant must be dark", pair.dark.isDark)
            assertFalse("${pair.displayName} light variant must be light", pair.light.isDark)
            assertEquals(pair.dark, com.example.design.DaylightPalettes.byId(pair.id, useDark = true))
            assertEquals(pair.light, com.example.design.DaylightPalettes.byId(pair.id, useDark = false))
        }
        assertEquals(
            com.example.domain.ThemePaletteId.MIDNIGHT_PLUM,
            com.example.design.DaylightPalettes.normalizeId(com.example.domain.ThemePaletteId.SUNRISE)
        )
        assertEquals(
            com.example.domain.ThemePaletteId.GRAPHITE,
            com.example.design.DaylightPalettes.normalizeId(com.example.domain.ThemePaletteId.AMOLED_BLACK)
        )
    }

    @Test
    fun worldCityCatalog_containsAllManualZonesAndImportsSystemZones() {
        val merged = com.example.data.WorldCityCatalog.buildFullCatalog(
            availableZoneIds = arrayOf("Europe/Moscow", "Pacific/Custom_Test_Atoll", "Etc/GMT+5", "America/New_York"),
            defaultZoneId = "Pacific/Custom_Test_Atoll"
        )
        assertTrue("Manual catalog must have >= 100 entries", com.example.data.WorldCityCatalog.manualCities.size >= 100)
        assertTrue(merged.any { it.zoneId == "Pacific/Custom_Test_Atoll" })
        assertTrue(merged.any { it.zoneId == "Asia/Kamchatka" })
        assertTrue(merged.any { it.zoneId == "Asia/Kolkata" })
        assertTrue(merged.any { it.zoneId == "Asia/Kathmandu" })
        assertTrue(merged.any { it.zoneId == "Pacific/Kiritimati" })
        assertFalse("Should skip Etc/* alias when not default", merged.any { it.zoneId == "Etc/GMT+5" })
    }

    @Test
    fun homeScreenPreference_andWorldClockSubmode() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        vm.updatePreferences { it.copy(homeScreenTab = PrimaryTab.WORLD, worldClockDefaultMode = WorldMode.GLOBE) }
        assertEquals(PrimaryTab.WORLD, vm.uiState.value.preferences.homeScreenTab)
        assertEquals(WorldMode.GLOBE, vm.uiState.value.preferences.worldClockDefaultMode)
        assertEquals(WorldMode.GLOBE, vm.uiState.value.worldMode)

        vm.updatePreferences { it.copy(showNavLabels = false) }
        assertFalse(vm.uiState.value.preferences.showNavLabels)
    }

    @Test
    fun setHomeCity_updatesHomeSelectionAndClosesSheetImmediately() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        vm.openCityDetail("london")
        assertTrue(vm.uiState.value.downMenuStack.isNotEmpty())
        vm.setHomeCity("london")
        assertEquals("london", vm.uiState.value.homeCityId)
        assertEquals("london", vm.uiState.value.selectedCityId)
        assertEquals("Europe/London", vm.uiState.value.homeCity.zoneId)
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
    }

    @Test
    fun settingsSection_widgetsOpensWidgetsFromSettingsAndSwitchesBack() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        vm.navigate(com.example.domain.AppRoute.SETTINGS)
        assertEquals(com.example.domain.AppRoute.SETTINGS, vm.uiState.value.route)

        vm.setSettingsSection(com.example.domain.SettingsSection.WIDGETS)
        assertEquals(com.example.domain.AppRoute.WIDGETS, vm.uiState.value.route)
        assertEquals(com.example.domain.AppRoute.SETTINGS, vm.uiState.value.previousRoute)

        vm.setSettingsSection(com.example.domain.SettingsSection.CLOCK)
        assertEquals(com.example.domain.AppRoute.SETTINGS, vm.uiState.value.route)
        assertEquals(com.example.domain.SettingsSection.CLOCK, vm.uiState.value.settingsSection)
    }
}
