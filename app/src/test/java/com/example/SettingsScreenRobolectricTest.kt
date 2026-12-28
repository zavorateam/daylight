package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.design.DaylightClockTheme
import com.example.domain.AppPreferences
import com.example.domain.PlatformDeliveryStatus
import com.example.domain.PrimaryTab
import com.example.domain.SettingsSection
import com.example.domain.ThemeMode
import com.example.domain.WindowWidthClass
import com.example.domain.wake.WAKE_MODEL_VERSION
import com.example.feature.settings.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsScreenRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun renderSettings(
        section: SettingsSection,
        initialPrefs: AppPreferences = AppPreferences(),
        onPrefsChanged: (AppPreferences) -> Unit = {}
    ) {
        var prefs by mutableStateOf(initialPrefs)
        composeRule.setContent {
            DaylightClockTheme(
                paletteId = prefs.paletteId,
                themeMode = prefs.themeMode,
                dynamicColor = prefs.dynamicColor
            ) {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = section,
                    preferences = prefs,
                    deliveryStatus = PlatformDeliveryStatus(
                        notificationsGranted = true,
                        exactAlarmsAllowed = true
                    ),
                    onRequestNotifications = {},
                    onOpenNotificationSettings = {},
                    onOpenExactAlarmSettings = {},
                    onRequestCalendarPermission = {},
                    onRefreshCalendar = {},
                    onRequestLocationPermission = {},
                    onRefreshLocation = {},
                    onSetManualLocation = { _, _ -> },
                    onRefreshWeather = {},
                    onSaveHomeAssistantToken = { true },
                    onClearHomeAssistantToken = { true },
                    onTestHomeAssistant = {},
                    onOpenHaSleepSignalPicker = {},
                    onSelectSection = {},
                    onUpdatePreferences = { transform ->
                        prefs = transform(prefs)
                        onPrefsChanged(prefs)
                    },
                    onToggleTabVisibility = {},
                    onExportData = {},
                    onClearHistory = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun appearance_showsPaletteWhenDynamicColorOff_andUsesFlatThemeModeChips() {
        var latest = AppPreferences(dynamicColor = false, themeMode = ThemeMode.DARK)
        renderSettings(
            section = SettingsSection.APPEARANCE,
            initialPrefs = latest,
            onPrefsChanged = { latest = it }
        )

        composeRule.onNodeWithTag("palette_midnight_plum").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_light").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(ThemeMode.LIGHT, latest.themeMode)

        composeRule.onNodeWithTag("theme_mode_system").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_scheduled").assertIsDisplayed()

        // Misleading language subtitle was removed
        composeRule.onAllNodesWithText("Independent of device system language", substring = true)
            .assertCountEquals(0)
    }

    @Test
    fun appearance_hidesPaletteCardsWhenDynamicColorOnApi36() {
        renderSettings(
            section = SettingsSection.APPEARANCE,
            initialPrefs = AppPreferences(dynamicColor = true)
        )
        composeRule.onAllNodesWithTag("palette_midnight_plum").assertCountEquals(0)
    }

    @Test
    @Config(sdk = [30])
    fun appearance_keepsPaletteCardsVisibleWhenDynamicColorOnPreApi31() {
        renderSettings(
            section = SettingsSection.APPEARANCE,
            initialPrefs = AppPreferences(dynamicColor = true)
        )
        composeRule.onNodeWithTag("palette_midnight_plum").assertIsDisplayed()
    }

    @Test
    fun navigation_usesFlatStartScreenChipsAndUpdatesHomeTab() {
        var latest = AppPreferences(homeScreenTab = PrimaryTab.WORLD)
        renderSettings(
            section = SettingsSection.NAVIGATION,
            initialPrefs = latest,
            onPrefsChanged = { latest = it }
        )

        composeRule.onNodeWithTag("settings_home_tab_world").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_world_default_mode_list").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_home_tab_alarms").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_home_tab_timers").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(PrimaryTab.TIMERS, latest.homeScreenTab)
    }

    @Test
    fun alarmsSectionDoesNotAddWakeCardSettingOutsideWidgetsFreeze() {
        renderSettings(section = SettingsSection.ALARMS)
        composeRule.onAllNodesWithTag("settings_alarm_show_wake_card").assertCountEquals(0)
    }

    @Test
    fun connectivity_omitsRemovedWeatherLicenseAndTermsLinks() {
        renderSettings(
            section = SettingsSection.CONNECTIVITY,
            initialPrefs = AppPreferences(weatherSourceEnabled = true)
        )

        composeRule.onAllNodesWithText("CC-BY-4.0", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("open-meteo.com/en/terms", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("non-commercial", substring = true).assertCountEquals(0)
    }

    @Test
    fun about_displaysCurrentBuildAndWakeModelVersionsWithoutStalePhase03() {
        renderSettings(section = SettingsSection.ABOUT)

        composeRule.onNodeWithText("v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            .assertIsDisplayed()
        composeRule.onNodeWithText("$WAKE_MODEL_VERSION (Kotlin)")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Room v8", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("7 widget families", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(BuildConfig.APPLICATION_ID)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Unverified build")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("about_check_github_release")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onAllNodesWithText("Phase 03", substring = true).assertCountEquals(0)
    }

    @Test
    fun allSections_renderWithoutNestedScrollCrash() {
        var section by mutableStateOf(SettingsSection.APPEARANCE)
        composeRule.setContent {
            DaylightClockTheme {
                SettingsScreen(
                    windowClass = WindowWidthClass.COMPACT,
                    selectedSection = section,
                    preferences = AppPreferences(),
                    deliveryStatus = PlatformDeliveryStatus(
                        notificationsGranted = true,
                        exactAlarmsAllowed = true
                    ),
                    onRequestNotifications = {},
                    onOpenNotificationSettings = {},
                    onOpenExactAlarmSettings = {},
                    onRequestCalendarPermission = {},
                    onRefreshCalendar = {},
                    onRequestLocationPermission = {},
                    onRefreshLocation = {},
                    onSetManualLocation = { _, _ -> },
                    onRefreshWeather = {},
                    onSaveHomeAssistantToken = { true },
                    onClearHomeAssistantToken = { true },
                    onTestHomeAssistant = {},
                    onOpenHaSleepSignalPicker = {},
                    onSelectSection = { section = it },
                    onUpdatePreferences = {},
                    onToggleTabVisibility = {},
                    onExportData = {},
                    onClearHistory = {},
                    onBack = {}
                )
            }
        }
        SettingsSection.entries.forEach { target ->
            section = target
            composeRule.waitForIdle()
        }
    }

    @Test
    fun alarmsSectionShowsFullScreenIntentStatusWithoutExtraSettingsScreenWiring() {
        renderSettings(SettingsSection.ALARMS)

        composeRule.onNodeWithText(
            androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
                .getString(R.string.delivery_status_full_screen_title)
        ).performScrollTo().assertIsDisplayed()
    }
}

