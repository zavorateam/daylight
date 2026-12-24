package com.example

import com.example.domain.ClockFormat
import com.example.domain.DownMenuRoute
import com.example.domain.PrimaryTab
import com.example.domain.TimeFormatting
import com.example.domain.AlarmItem
import com.example.domain.TimerItem
import com.example.domain.WorldMode
import com.example.platform.AlarmTimerScheduler
import com.example.platform.NoOpAlarmTimerScheduler
import com.example.platform.TimerScheduleFailureReason
import com.example.platform.TimerSchedulePrecision
import com.example.platform.TimerScheduleResult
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
        val target = createTestAlarm(vm, enabled = false)
        vm.openEditAlarmEditor(target.id)
        vm.updateAlarmDraft { it.copy(label = "Тренировка") }

        vm.pushDownMenu(DownMenuRoute.SoundPicker)
        vm.updateAlarmDraft { it.copy(soundName = "system_default") }
        vm.popDownMenu()

        vm.pushDownMenu(DownMenuRoute.SnoozePicker)
        vm.updateAlarmDraft { it.copy(snoozeMinutes = 15) }
        vm.popDownMenu()

        val draft = vm.uiState.value.alarmDraft
        assertNotNull(draft)
        assertEquals("Тренировка", draft!!.label)
        assertEquals("system_default", draft.soundName)
        assertEquals(15, draft.snoozeMinutes)

        vm.saveAlarmDraft()
        val updated = vm.uiState.value.alarms.first { it.id == target.id }
        assertEquals("Тренировка", updated.label)
        assertEquals("system_default", updated.soundName)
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
        vm.createTimer("Test timer", 300)
        val first = vm.uiState.value.timers.first()
        val initialRem = first.remainingSeconds
        fakeMono += 3_000L
        vm.toggleTimer(first.id) // pause after 3s

        val paused = vm.uiState.value.timers.first { it.id == first.id }
        assertFalse(paused.running)
        assertEquals(initialRem - 3, paused.remainingSeconds)
    }

    @Test
    fun timerCreationGuardRejectsReentrantDuplicateSubmission() {
        lateinit var vm: DaylightClockViewModel
        var duplicateAccepted = true
        val scheduler = object : AlarmTimerScheduler {
            override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? = null
            override fun cancelAlarm(alarmId: Long) = Unit
            override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long) = true
            override fun cancelSnooze(alarmId: Long) = Unit
            override fun scheduleTimer(timer: TimerItem): TimerScheduleResult {
                if (timer.name == "first") duplicateAccepted = vm.createTimer("second", 300)
                return TimerScheduleResult.Scheduled(TimerSchedulePrecision.IN_PROCESS)
            }
            override fun cancelTimer(timerId: Long) = Unit
        }
        vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 0L },
            wallClockProvider = { 0L },
            scheduler = scheduler
        )

        assertTrue(vm.createTimer("first", 300))
        assertFalse(duplicateAccepted)
        assertEquals(listOf("first"), vm.uiState.value.timers.map { it.name })
    }

    @Test
    fun timerScheduleFailureDoesNotPublishRunningTimerAndCompletesSubmission() {
        val cancelledIds = mutableListOf<Long>()
        val scheduler = object : AlarmTimerScheduler {
            override fun scheduleAlarm(alarm: AlarmItem, nowEpochMs: Long): Long? = null
            override fun cancelAlarm(alarmId: Long) = Unit
            override fun scheduleSnooze(alarm: AlarmItem, triggerEpochMs: Long) = true
            override fun cancelSnooze(alarmId: Long) = Unit
            override fun scheduleTimer(timer: TimerItem): TimerScheduleResult {
                throw IllegalStateException("schedule failed")
            }
            override fun cancelTimer(timerId: Long) {
                cancelledIds += timerId
            }
        }
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 0L },
            wallClockProvider = { 0L },
            scheduler = scheduler
        )
        var completionCalls = 0

        assertFalse(vm.createTimer("failed", 300) { completionCalls++ })

        assertTrue(vm.uiState.value.timers.isEmpty())
        assertTrue(cancelledIds.isEmpty())
        assertNotNull(vm.uiState.value.toast)
        assertEquals(1, completionCalls)
    }

    @Test
    fun timerCreationFailureResultRollsBackOptimisticTimer() {
        val scheduler = object : AlarmTimerScheduler by NoOpAlarmTimerScheduler {
            override fun scheduleTimer(timer: TimerItem) =
                TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)
        }
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 0L },
            wallClockProvider = { 0L },
            scheduler = scheduler
        )

        assertFalse(vm.createTimer("rejected", 300))

        assertTrue(vm.uiState.value.timers.isEmpty())
        assertNotNull(vm.uiState.value.toast)
    }

    @Test
    fun timerResumeFailureLeavesTimerPausedAndShowsRecoverableError() {
        var scheduleResult: TimerScheduleResult = TimerScheduleResult.Scheduled(TimerSchedulePrecision.IN_PROCESS)
        val scheduler = object : AlarmTimerScheduler by NoOpAlarmTimerScheduler {
            override fun scheduleTimer(timer: TimerItem) = scheduleResult
        }
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 0L },
            wallClockProvider = { 10_000L },
            scheduler = scheduler
        )
        assertTrue(vm.createTimer("resume", 300))
        val id = vm.uiState.value.timers.single().id
        vm.toggleTimer(id)
        scheduleResult = TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)

        vm.toggleTimer(id)

        assertFalse(vm.uiState.value.timers.single().running)
        assertNotNull(vm.uiState.value.toast)
    }

    @Test
    fun timerRepeatFailureKeepsCompletedTimerPausedAndRetryable() {
        var scheduleResult: TimerScheduleResult = TimerScheduleResult.Scheduled(TimerSchedulePrecision.IN_PROCESS)
        val scheduler = object : AlarmTimerScheduler by NoOpAlarmTimerScheduler {
            override fun scheduleTimer(timer: TimerItem) = scheduleResult
        }
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 0L },
            wallClockProvider = { 10_000L },
            scheduler = scheduler
        )
        assertTrue(vm.createTimer("repeat", 300))
        val id = vm.uiState.value.timers.single().id
        vm.toggleTimer(id)
        vm.openTimerFromIntent(id)
        scheduleResult = TimerScheduleResult.Failed(TimerScheduleFailureReason.SCHEDULING_REJECTED)

        vm.repeatFinishedTimer()

        assertFalse(vm.uiState.value.timers.single().running)
        assertNotNull(vm.uiState.value.finishedTimer)
        assertNotNull(vm.uiState.value.toast)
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
        val importedZone = merged.first { it.zoneId == "Pacific/Custom_Test_Atoll" }
        assertFalse("Imported IANA zones must not invent geographic coordinates", importedZone.hasVerifiedCoordinates)
        assertEquals(0.0, importedZone.lat, 0.0)
        assertEquals(0.0, importedZone.lon, 0.0)
        assertEquals("Pacific/Custom_Test_Atoll", importedZone.displayName)
        assertTrue("Curated city coordinates remain available", merged.first { it.id == "london" }.hasVerifiedCoordinates)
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
        assertEquals(
            "Europe/London",
            vm.uiState.value.cities.first { it.id == vm.uiState.value.homeCityId }.zoneId
        )
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
    }

    @Test
    fun freshWorldClockHasNoSavedDemoCitiesAndCanReturnToEmpty() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )

        assertTrue(vm.uiState.value.savedCityIds.isEmpty())
        assertEquals("", vm.uiState.value.homeCityId)

        vm.addCity("london")
        assertEquals(listOf("london"), vm.uiState.value.savedCityIds)
        assertEquals("london", vm.uiState.value.homeCityId)

        vm.removeCity("london")
        assertTrue(vm.uiState.value.savedCityIds.isEmpty())
        assertEquals("", vm.uiState.value.homeCityId)
        assertEquals("", vm.uiState.value.selectedCityId)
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

    @Test
    fun navigate_closesOpenSheetsAndDiscardsTheirDrafts() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        val alarm = createTestAlarm(vm)
        vm.openEditAlarmEditor(alarm.id)
        vm.updateAlarmDraft { it.copy(label = "Unsaved") }
        vm.pushDownMenu(DownMenuRoute.SoundPicker)

        vm.navigate(com.example.domain.AppRoute.SETTINGS)

        assertEquals(com.example.domain.AppRoute.SETTINGS, vm.uiState.value.route)
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
        assertNull(vm.uiState.value.alarmDraft)
    }

    @Test
    fun openAlarmFromIntent_closesOpenSheetsAndDiscardsTheirDrafts() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        val alarm = createTestAlarm(vm)
        vm.openEditAlarmEditor(alarm.id)
        vm.updateAlarmDraft { it.copy(label = "Unsaved") }
        vm.pushDownMenu(DownMenuRoute.SoundPicker)

        vm.openAlarmFromIntent(alarm.id, generationToken = 12L)

        assertEquals(com.example.domain.AppRoute.ALARMS, vm.uiState.value.route)
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
        assertNull(vm.uiState.value.alarmDraft)
        assertEquals(alarm.id, vm.uiState.value.ringingAlarm?.id)
    }

    @Test
    fun openAlarmFromIntent_rejectsTokenlessShowPendingIntentAsRingingState() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        val alarm = createTestAlarm(vm)
        vm.openAlarmFromIntent(alarm.id)
        assertEquals(com.example.domain.AppRoute.ALARMS, vm.uiState.value.route)
        assertNull(vm.uiState.value.ringingAlarm)
    }

    @Test
    fun openTimerFromIntent_closesOpenSheetsAndDiscardsAlarmDraft() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )
        val alarm = createTestAlarm(vm)
        vm.createTimer("Test timer", 300)
        val timer = vm.uiState.value.timers.first()
        vm.openEditAlarmEditor(alarm.id)
        vm.pushDownMenu(DownMenuRoute.SoundPicker)

        vm.openTimerFromIntent(timer.id)

        assertEquals(com.example.domain.AppRoute.TIMERS, vm.uiState.value.route)
        assertTrue(vm.uiState.value.downMenuStack.isEmpty())
        assertNull(vm.uiState.value.alarmDraft)
        assertEquals(timer.id, vm.uiState.value.finishedTimer?.id)
    }

    @Test
    fun logSleepSession_doesNotInventOnsetOrActivityTimestamps() {
        val vm = DaylightClockViewModel(
            elapsedRealtimeProvider = { 1000L },
            wallClockProvider = { 1_734_519_600_000L }
        )

        vm.logSleepSession(
            bedMinutesOfDay = 23 * 60 + 10,
            wakeMinutesOfDay = 7 * 60 + 30,
            source = "manual_session",
            daysAgo = 1
        )

        val logged = vm.uiState.value.wake.loggedSessions.single()
        assertEquals("manual_session", logged.source)
        assertNull(logged.sleepOnsetEpochMs)
        assertNull(logged.lastActivityEpochMs)
        assertTrue(logged.wakeEpochMs!! > logged.bedEntryEpochMs)
    }

    private fun createTestAlarm(
        vm: DaylightClockViewModel,
        enabled: Boolean = false,
        smartWake: Boolean = false
    ) = vm.run {
        openNewAlarmEditor()
        updateAlarmDraft {
            it.copy(
                label = if (smartWake) "Daylight Wake-up" else "Test alarm",
                enabled = enabled,
                smartWake = smartWake,
                repeatDays = if (enabled) setOf(1, 2, 3, 4, 5) else emptySet()
            )
        }
        saveAlarmDraft()
        uiState.value.alarms.last()
    }
}
