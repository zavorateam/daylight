package com.example

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.design.DaylightClockTheme
import com.example.design.DaylightPalettes
import com.example.domain.AlarmItem
import com.example.domain.AlarmDraft
import com.example.domain.AnalogDial
import com.example.domain.CityItem
import com.example.domain.ClockFormat
import com.example.domain.ClockStyle
import com.example.domain.WidgetFamily
import com.example.domain.WindowWidthClass
import com.example.domain.WorldMode
import com.example.domain.wake.ModelSleepSession
import com.example.feature.alarms.AlarmCard
import com.example.feature.alarms.AlarmEditorSheet
import com.example.feature.alarms.AlarmSwitch
import com.example.feature.wake.SleepHistoryScreen
import com.example.feature.stopwatch.StopwatchReadout
import com.example.feature.settings.ShapeControl
import com.example.feature.settings.ThemePalettePicker
import com.example.feature.widgets.WidgetConfiguratorSheet
import com.example.feature.worldclock.WorldClockScreen
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class AccessibilityP3ScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun widgetConfiguratorPaletteOptionsExposeSelectedRadioStateAndFortyEightDpTargets() {
        val selectedPalette = mutableStateOf(com.example.domain.WidgetPaletteId.OCEAN)
        val showSecondary = mutableStateOf(true)
        composeRule.setContent {
            DaylightClockTheme {
                WidgetConfiguratorSheet(
                    family = WidgetFamily.EARTH,
                    style = ClockStyle.DIGITAL,
                    paletteId = selectedPalette.value,
                    showSecondary = showSecondary.value,
                    onChangeStyle = {},
                    onChangePalette = { selectedPalette.value = it },
                    onChangeSecondary = { showSecondary.value = it }
                )
            }
        }

        composeRule.onNodeWithTag("widget_palette_ocean")
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertHasClickAction()
        composeRule.onNodeWithTag("widget_palette_graphite").assertHasClickAction().performClick()
        composeRule.runOnIdle {
            org.junit.Assert.assertEquals(com.example.domain.WidgetPaletteId.GRAPHITE, selectedPalette.value)
        }
        composeRule.onNodeWithTag("widget_palette_graphite").assertIsSelected()
    }

    @Test
    fun stopwatchReadoutIsExposedAsOneCompleteTimeValue() {
        composeRule.setContent {
            DaylightClockTheme {
                StopwatchReadout(displayMs = 12_345L)
            }
        }

        composeRule.onNodeWithTag("stopwatch_readout")
            .assert(hasContentDescription("00:12.34"))
    }

    @Test
    fun sleepChartBarsExposeDayAndDurationToTalkBack() {
        val bedTime = Instant.parse("2026-01-05T00:00:00Z").toEpochMilli()
        composeRule.setContent {
            DaylightClockTheme {
                SleepHistoryScreen(
                    sessions = listOf(
                        ModelSleepSession(
                            bedEntryEpochMs = bedTime,
                            wakeEpochMs = bedTime + 7L * 60L * 60_000L + 30L * 60_000L,
                            source = "manual_session",
                            nightId = "night-1"
                        )
                    ),
                    timezone = "UTC",
                    historyCoverageDays = 1.0,
                    onAddSession = {},
                    onDeleteSession = {},
                    onBackToWake = {}
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<Context>()
        val wake = bedTime + 7L * 60L * 60_000L + 30L * 60_000L
        val day = SimpleDateFormat("EE", context.resources.configuration.locales[0] ?: Locale.getDefault())
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(wake))
        val duration = context.getString(R.string.sleep_duration_hm, 7, "30")
        composeRule.onNode(hasContentDescription("$day, $duration")).assertIsDisplayed()
        val dateLabel = SimpleDateFormat("d MMM", context.resources.configuration.locales[0] ?: Locale.getDefault())
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(wake))
        composeRule.onNodeWithTag("sleep_delete_night-1")
            .assert(hasContentDescription(context.getString(R.string.sleep_delete_named_cd, dateLabel)))
    }

    @Test
    fun favoriteCityStateIsIncludedInItsAccessibleRow() {
        composeRule.setContent {
            DaylightClockTheme {
                WorldClockScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    mode = WorldMode.LIST,
                    cities = listOf(
                        CityItem(
                            id = "london",
                            city = "London",
                            country = "United Kingdom",
                            zoneId = "Europe/London",
                            lat = 51.5072,
                            lon = -0.1276,
                            isFavorite = true
                        )
                    ),
                    homeCityId = "london",
                    selectedCityId = "london",
                    cityClockOverrides = emptyMap(),
                    globalClockStyle = ClockStyle.DIGITAL,
                    clockFormat = ClockFormat.H24,
                    showSeconds = false,
                    analogDial = AnalogDial.CLASSIC,
                    rotX = 0f,
                    rotY = 0f,
                    zoom = 1f,
                    globeTimeOffsetMin = 0,
                    nowEpochMs = Instant.parse("2026-01-05T12:00:00Z").toEpochMilli(),
                    onSelectMode = {},
                    onTransformGlobe = { _, _, _ -> },
                    onOffsetChange = {},
                    onResetGlobe = {},
                    onSelectCity = {},
                    onAddCity = {}
                )
            }
        }

        composeRule.onNodeWithTag("city_row_london")
            .assert(hasStateDescription(ApplicationProvider.getApplicationContext<Context>().getString(R.string.world_favorite)))
            .assertHasClickAction()
    }

    @Test
    fun alarmSwitchExposesCheckedStateAndToggles() {
        val checked = mutableStateOf(true)
        composeRule.setContent {
            DaylightClockTheme {
                AlarmSwitch(
                    checked = checked.value,
                    onCheckedChange = { checked.value = it },
                    contentDescription = "Enable alarm",
                    testTag = "alarm_accessibility_switch"
                )
            }
        }

        val alarmSwitch = composeRule.onNodeWithTag("alarm_accessibility_switch")
        alarmSwitch.assertIsOn().assertHeightIsAtLeast(48.dp).assertHasClickAction()
        alarmSwitch.performClick()
        composeRule.runOnIdle { assertFalse(checked.value) }
        alarmSwitch.assertIsOff()
    }

    @Test
    fun alarmRepeatDayOptionsExposeCheckboxStateAndFortyEightDpTargets() {
        val draft = mutableStateOf(AlarmDraft())
        composeRule.setContent {
            DaylightClockTheme {
                AlarmEditorSheet(
                    draft = draft.value,
                    onUpdateDraft = { update -> draft.value = update(draft.value) },
                    onOpenSoundPicker = {},
                    onOpenSnoozePicker = {},
                    onOpenAutoStopPicker = {}
                )
            }
        }

        val monday = composeRule.onNodeWithTag("alarm_day_chip_1")
        monday.assertIsOn().assertHeightIsAtLeast(48.dp).assertHasClickAction()
        monday.performClick()
        composeRule.runOnIdle { assertFalse(1 in draft.value.repeatDays) }
        monday.assertIsOff()
        composeRule.onNode(hasContentDescription(ApplicationProvider.getApplicationContext<Context>().getString(R.string.alarm_field_volume)))
            .assertIsDisplayed()
    }

    @Test
    fun paletteAndShapeSliderExposeSelectionAndAccessibleLabel() {
        val selectedPalette = DaylightPalettes.pairs.first().id
        composeRule.setContent {
            DaylightClockTheme {
                androidx.compose.foundation.layout.Column {
                    ThemePalettePicker(selectedPalette = selectedPalette, onSelect = {})
                    ShapeControl(
                        label = "Corner radius 24",
                        value = 24f,
                        valueRange = 0f..48f,
                        onValueChange = {},
                        testTag = "shape_control_accessibility"
                    )
                }
            }
        }

        composeRule.onNodeWithTag("palette_${selectedPalette.name.lowercase()}").assertIsSelected()
        composeRule.onNodeWithTag("shape_control_accessibility")
            .assert(hasContentDescription("Corner radius 24"))
    }

    @Test
    fun alarmCardDescriptionOmitsFieldsHiddenFromTheVisualCard() {
        composeRule.setContent {
            DaylightClockTheme {
                AlarmCard(
                    alarm = AlarmItem(
                        id = 7L,
                        hour24 = 7,
                        minute = 30,
                        label = "Private label",
                        repeatDays = setOf(1, 2, 3, 4, 5, 6, 7),
                        enabled = true,
                        soundName = "system_default",
                        volume = 70,
                        fadeIn = true,
                        vibration = true,
                        snoozeMinutes = 8,
                        autoStopMinutes = 15,
                        smartWake = false
                    ),
                    clockFormat = ClockFormat.H24,
                    cardHeight = 220.dp,
                    showLabel = false,
                    showRepeatDays = false,
                    onToggle = {},
                    onEdit = {},
                    onOpenMenu = {}
                )
            }
        }

        composeRule.onNodeWithTag("alarm_card_7")
            .assert(
                hasContentDescription(
                    "07:30, ${ApplicationProvider.getApplicationContext<Context>().getString(R.string.alarm_enabled)}"
                )
            )
        composeRule.onNodeWithTag("alarm_time_display")
            .assertHasClickAction()
    }
}
