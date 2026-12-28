package com.example

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DaylightDatabase
import com.example.data.local.DaylightLocalRepository
import com.example.data.local.WakeConfigEntity
import com.example.design.DaylightClockTheme
import com.example.domain.WakeUiState
import com.example.feature.wake.LogSleepSessionSheet
import com.example.feature.wake.WakeConfigSheet
import com.example.ui.state.DaylightClockViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SleepObservationConfirmationRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var viewModelStore: ViewModelStore? = null
    private var database: DaylightDatabase? = null

    @After
    fun tearDown() {
        viewModelStore?.clear()
        database?.close()
    }

    @Test
    fun sleepLogRequiresSeparateConfirmationForBedWakeAndDate() {
        val saved = mutableListOf<List<Any>>()
        composeRule.setContent {
            DaylightClockTheme {
                LogSleepSessionSheet { bed, wake, source, daysAgo ->
                    saved += listOf(bed, wake, source, daysAgo)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("log_sleep_save_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("sleep_log_confirm_bed").performScrollTo().performClick()
        composeRule.onNodeWithTag("log_sleep_save_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("sleep_log_confirm_wake").performScrollTo().performClick()
        composeRule.onNodeWithTag("log_sleep_save_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("sleep_log_confirm_date").performScrollTo().performClick()
        composeRule.onNodeWithTag("log_sleep_save_button").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, saved.size)
        assertEquals(listOf(23 * 60 + 10, 7 * 60 + 30, "manual_session", 1), saved.single())
    }

    @Test
    fun legacyEnabledLastActivityOffsetRequiresExplicitDialogConfirmation() {
        var config = WakeConfigEntity.createDefault().copy(
            lastActivityOffsetMin = 8,
            useLastActivityObservation = true
        )
        val persistedEnableStates = mutableListOf<Boolean>()
        composeRule.setContent {
            DaylightClockTheme {
                WakeConfigSheet(
                    wake = WakeUiState(
                        lastActivityOffsetMin = 8,
                        useLastActivityObservation = false
                    ),
                    onSetPhaseAnchor = { _, _ -> },
                    onClearPhaseAnchor = {},
                    onUpdateConfig = { transform ->
                        config = transform(config)
                        persistedEnableStates += config.useLastActivityObservation
                    },
                    onConfirmLocation = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("wake_cfg_last_activity_switch")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("wake_cfg_last_activity_confirm").assertIsDisplayed()
        assertTrue(config.useLastActivityObservation)
        assertTrue(persistedEnableStates.isEmpty())

        composeRule.onNodeWithTag("wake_cfg_last_activity_confirm").performClick()

        assertEquals(listOf(true), persistedEnableStates)
        assertTrue(config.useLastActivityObservation)
        assertEquals(8, config.lastActivityOffsetMin)
        assertTrue(config.lastActivityOffsetExplicitlyConfirmed)
    }

    @Test
    fun lastActivityOffsetDefaultIsUnsetAndViewModelRequiresConfirmedEnablement() {
        val defaultConfig = WakeConfigEntity.createDefault()
        assertEquals(0, defaultConfig.lastActivityOffsetMin)
        assertFalse(defaultConfig.useLastActivityObservation)
        assertEquals(0, WakeUiState().lastActivityOffsetMin)
        assertFalse(WakeUiState().useLastActivityObservation)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, DaylightDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        database = db
        val repository = DaylightLocalRepository(db)
        runBlocking {
            repository.ensureConfigurationInitialized()
            repository.saveWakeConfig(
                defaultConfig.copy(lastActivityOffsetMin = 8, useLastActivityObservation = true)
            )
        }
        assertEquals(10, db.openHelper.readableDatabase.version)
        val configColumns = db.openHelper.readableDatabase.query("PRAGMA table_info(wake_configs)")
        var confirmationColumnPresent = false
        while (configColumns.moveToNext()) {
            if (configColumns.getString(1) == "lastActivityOffsetExplicitlyConfirmed") {
                confirmationColumnPresent = true
            }
        }
        configColumns.close()
        assertFalse(confirmationColumnPresent)

        val viewModel = DaylightClockViewModel(
            wallClockProvider = { 1_766_000_000_000L },
            repository = repository
        )
        viewModelStore = ViewModelStore().also { it.put("wake-confirmation", viewModel) }
        // Robolectric pauses the main looper; execute viewModelScope's initial Room observers.
        shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.uiState.value.wake.lastActivityOffsetMin == 8
        }
        // A legacy Room flag cannot establish that the stored offset was reviewed.
        assertFalse(viewModel.uiState.value.wake.useLastActivityObservation)

        // A plain enabled flag is insufficient; only the dialog's transient confirmation marker activates it.
        viewModel.updateWakeConfigEntity { it.copy(useLastActivityObservation = true) }
        assertFalse(viewModel.uiState.value.wake.useLastActivityObservation)
        viewModel.updateWakeConfigEntity {
            it.copy(useLastActivityObservation = true).apply {
                lastActivityOffsetExplicitlyConfirmed = true
            }
        }
        assertTrue(viewModel.uiState.value.wake.useLastActivityObservation)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runBlocking { repository.getWakeConfig().useLastActivityObservation }
        }
        assertFalse(runBlocking { repository.getWakeConfig().lastActivityOffsetExplicitlyConfirmed })

        // A changed offset invalidates the confirmation until the user confirms again.
        viewModel.updateWakeConfigEntity { it.copy(lastActivityOffsetMin = 9) }
        assertFalse(viewModel.uiState.value.wake.useLastActivityObservation)
    }
}
