package com.example

import android.Manifest
import android.app.AppOpsManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import android.os.ParcelFileDescriptor
import com.example.data.local.DaylightDatabase
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmStateStore
import com.example.platform.AlarmReceiver
import com.example.platform.AlarmRingPlayer
import com.example.platform.AndroidAlarmScheduler
import com.example.platform.NotificationChannels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Exercises the real Activity, Room persistence, alarm receiver and fullscreen alarm UI. */
class AlarmFlowInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private var createdAlarmId: Long? = null
    private var originalPostNotificationsGranted: Boolean? = null
    private var originalExactAlarmAppOpMode: Int? = null

    @Before
    fun grantNotificationPermissionForAlarmActions() {
        // Capture every state before changing either permission or app-op.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            originalPostNotificationsGranted =
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val appOps = context.getSystemService(AppOpsManager::class.java)
            originalExactAlarmAppOpMode = appOps.checkOpNoThrow(
                SCHEDULE_EXACT_ALARM_OP,
                context.applicationInfo.uid,
                context.packageName
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // API 36 emulator images do not necessarily pre-grant exact-alarm access.
            executeShellCommand("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
            assertTrue(
                "test requires exact-alarm capability",
                context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
            )
        }
        // MainActivity refreshes delivery capabilities from onResume.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            composeRule.activityRule.scenario.recreate()
            composeRule.waitForIdle()
        }
    }

    @After
    fun cleanUpAlarmDeliveryState() {
        try {
            val database = runCatching { DaylightDatabase.getInstance(context) }.getOrNull()
            val matchingRows = database?.let { db ->
                runCatching {
                    runBlocking {
                        withContext(Dispatchers.IO) {
                            db.alarmDao().getAll().filter { it.label == TEST_ALARM_LABEL }
                        }
                    }
                }.getOrDefault(emptyList())
            }.orEmpty()
            val scheduler = runCatching { AndroidAlarmScheduler(context) }.getOrNull()
            val active = runCatching { ActiveAlarmStateStore.read(context) }.getOrNull()
            val alarmIds = (
                matchingRows.map { it.id } +
                    listOfNotNull(createdAlarmId) +
                    listOfNotNull(active?.takeIf { it.label == TEST_ALARM_LABEL }?.alarmId)
                ).toSet()

            // Each cleanup action is isolated so one platform/Room failure cannot skip
            // the remaining cleanup or replace the test's original assertion failure.
            active?.takeIf { it.alarmId in alarmIds }?.let { owned ->
                runCatching {
                    context.getSystemService(NotificationManager::class.java)?.cancel(
                        AlarmReceiver.notificationTag(owned.alarmId, owned.generationToken),
                        NotificationChannels.ALARM_NOTIFICATION_BASE_ID
                    )
                }
                if (owned.generationToken > 0L) {
                    runCatching { AlarmRingPlayer.stop(context, owned.alarmId, owned.generationToken) }
                    runCatching { scheduler?.cancelAlarmAutoStop(owned.alarmId, owned.generationToken) }
                }
                runCatching { ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.DISMISSED) }
                runCatching {
                    ActiveAlarmStateStore.runIfNoRingingOwner(context) {
                        context.getSystemService(NotificationManager::class.java)
                            ?.cancel(NotificationChannels.ALARM_NOTIFICATION_BASE_ID)
                    }
                }
                runCatching { InstrumentationRegistry.getInstrumentation().waitForIdleSync() }
            }
            alarmIds.forEach { id ->
                runCatching { scheduler?.cancelAlarm(id) }
                runCatching { scheduler?.cancelSnooze(id) }
                runCatching {
                    database?.let { db ->
                        runBlocking { withContext(Dispatchers.IO) { db.alarmDao().deleteById(id) } }
                    }
                }
            }
        } finally {
            // Restore test-environment state even if setup or alarm cleanup failed.
            val restorationFailures = mutableListOf<Throwable>()
            originalPostNotificationsGranted?.let { wasGranted ->
                runCatching {
                    val uiAutomation = InstrumentationRegistry.getInstrumentation().uiAutomation
                    if (wasGranted) {
                        uiAutomation.grantRuntimePermission(
                            context.packageName,
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    } else {
                        uiAutomation.revokeRuntimePermission(
                            context.packageName,
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }
                }.onFailure { restorationFailures += AssertionError("Failed to restore POST_NOTIFICATIONS", it) }
                runCatching {
                    val isGranted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                    assertEquals("POST_NOTIFICATIONS grant state was not restored", wasGranted, isGranted)
                }.onFailure { restorationFailures += it }
            }
            originalExactAlarmAppOpMode?.let { mode ->
                runCatching {
                    val modeName = when (mode) {
                        AppOpsManager.MODE_ALLOWED -> "allow"
                        AppOpsManager.MODE_IGNORED -> "ignore"
                        AppOpsManager.MODE_ERRORED -> "deny"
                        AppOpsManager.MODE_DEFAULT -> "default"
                        AppOpsManager.MODE_FOREGROUND -> "foreground"
                        else -> error("Unsupported SCHEDULE_EXACT_ALARM app-op mode: $mode")
                    }
                    executeShellCommand(
                        "appops set ${context.packageName} SCHEDULE_EXACT_ALARM $modeName"
                    )
                }.onFailure { restorationFailures += AssertionError("Failed to restore SCHEDULE_EXACT_ALARM app-op", it) }
                runCatching {
                    val restoredMode = context.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
                        SCHEDULE_EXACT_ALARM_OP,
                        context.applicationInfo.uid,
                        context.packageName
                    )
                    assertEquals("SCHEDULE_EXACT_ALARM app-op mode was not restored", mode, restoredMode)
                }.onFailure { restorationFailures += it }
            }
            if (restorationFailures.isNotEmpty()) {
                throw AssertionError("Failed to restore the test's original platform permission state").apply {
                    restorationFailures.forEach(::addSuppressed)
                }
            }
        }
    }

    @Test
    fun oneShotAlarmCanBeSavedToggledRungSnoozedAndStopped() {
        // Create through the production editor and leave all weekday chips off.
        composeRule.onNodeWithTag("alarm_add_button").performClick()
        composeRule.onNodeWithTag("alarm_editor_label_input").performTextReplacement(TEST_ALARM_LABEL)
        (1..5).forEach { day -> composeRule.onNodeWithTag("alarm_day_chip_$day").performClick() }
        composeRule.onNodeWithTag("alarm_save_button").performClick()

        val saved = awaitAlarm { it.label == TEST_ALARM_LABEL }
        createdAlarmId = saved.id
        assertTrue("one-shot alarm should have no repeat days", saved.repeatDaysCsv.isBlank())
        assertTrue("new alarm should be enabled", saved.enabled)
        assertNotNull("enabled alarm should have a persisted next trigger", saved.nextTriggerEpochMs)
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("alarm_card_${saved.id}").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("alarm_card_${saved.id}").assertIsDisplayed()

        // Exercise both directions of the persisted card switch.
        composeRule.onNodeWithTag("alarm_switch_${saved.id}").performClick()
        awaitAlarm { it.id == saved.id && !it.enabled }
        composeRule.onNodeWithTag("alarm_switch_${saved.id}").performClick()
        val enabledAgain = awaitAlarm { it.id == saved.id && it.enabled && it.nextTriggerEpochMs != null }

        // The ringing overlay contains an infinite transition. Freeze the Compose
        // test clock before it is first composed so semantics queries can become idle.
        composeRule.waitForIdle()
        composeRule.mainClock.autoAdvance = false

        // Deliver the exact persisted occurrence directly to the production receiver.
        // The trigger may be in the future: the receiver validates persisted identity,
        // while the explicit test broadcast avoids waiting for wall-clock time.
        context.sendBroadcast(fireIntent(saved.id, enabledAgain.nextTriggerEpochMs!!, isSnooze = false))
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ActiveAlarmStateStore.read(context).phase == ActiveAlarmPhase.RINGING
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("ringing_overlay_normal").assertIsDisplayed()
        awaitAlarm { it.id == saved.id && !it.enabled && it.nextTriggerEpochMs == null }
        composeRule.onNodeWithTag("ringing_alarm_label").assertIsDisplayed()
        assertEquals(ActiveAlarmPhase.RINGING, ActiveAlarmStateStore.read(context).phase)

        // Snooze persists the same generation and an explicit deadline.
        composeRule.onNodeWithTag("ringing_snooze_button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ActiveAlarmStateStore.read(context).phase == ActiveAlarmPhase.SNOOZED
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        val snoozed = ActiveAlarmStateStore.read(context)
        assertEquals(saved.id, snoozed.alarmId)
        assertTrue("snooze must persist a positive trigger", snoozed.snoozeTriggerEpochMs > 0L)
        composeRule.onAllNodesWithTag("ringing_overlay_normal").assertCountEquals(0)

        // Resume the same persisted snooze occurrence through the real receiver,
        // then stop from the fullscreen UI and verify the terminal state.
        context.sendBroadcast(
            fireIntent(saved.id, snoozed.snoozeTriggerEpochMs, isSnooze = true, token = snoozed.generationToken)
        )
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ActiveAlarmStateStore.read(context).phase == ActiveAlarmPhase.RINGING
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("ringing_overlay_normal").assertIsDisplayed()
        composeRule.onNodeWithTag("ringing_stop_button").performClick()
        composeRule.waitUntil(timeoutMillis = 10_000) {
            ActiveAlarmStateStore.read(context).phase == ActiveAlarmPhase.DISMISSED
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onAllNodesWithTag("ringing_overlay_normal").assertCountEquals(0)
        assertEquals(ActiveAlarmPhase.DISMISSED, ActiveAlarmStateStore.read(context).phase)
    }

    private fun fireIntent(
        alarmId: Long,
        triggerEpochMs: Long,
        isSnooze: Boolean,
        token: Long = 0L
    ): Intent = Intent(context, AlarmReceiver::class.java).apply {
        action = AlarmReceiver.ACTION_FIRE_ALARM
        data = Uri.parse("daylight://alarm/$alarmId/${if (isSnooze) "snooze" else "fire"}")
        putExtra(AlarmReceiver.EXTRA_ALARM_ID, alarmId)
        putExtra(AlarmReceiver.EXTRA_TRIGGER_EPOCH_MS, triggerEpochMs)
        putExtra(AlarmReceiver.EXTRA_IS_SNOOZE, isSnooze)
        putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, token)
    }

    private fun awaitAlarm(predicate: (com.example.data.local.AlarmEntity) -> Boolean): com.example.data.local.AlarmEntity {
        var result: com.example.data.local.AlarmEntity? = null
        composeRule.waitUntil(timeoutMillis = 10_000) {
            result = runBlocking {
                withContext(Dispatchers.IO) {
                    DaylightDatabase.getInstance(context).alarmDao().getAll().firstOrNull(predicate)
                }
            }
            result != null
        }
        return requireNotNull(result)
    }

    private fun executeShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor =
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private companion object {
        const val SCHEDULE_EXACT_ALARM_OP = "android:schedule_exact_alarm"
        const val TEST_ALARM_LABEL = "Instrumented one-shot"
    }
}
