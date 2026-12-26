package com.example

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.view.WindowManager
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmRecord
import com.example.platform.AlarmReceiver
import com.example.platform.AlarmWindowPresentation
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmWindowPresentationRobolectricTest {

    private lateinit var activity: Activity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    }

    @After
    fun tearDown() {
        activity.finish()
    }

    @Test
    fun matchingActiveGeneration_enablesKeyguardAndScreenOnPresentation() {
        val active = activeAlarm()

        assertTrue(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = active.generationToken),
                active,
                fullScreenPresentationAllowed = true
            )
        )
        assertPresentationFlagsEnabled()
    }

    @Test
    fun staleGeneration_isRejectedAndDoesNotLeaveWindowFlagsEnabled() {
        val active = activeAlarm()
        assertTrue(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = active.generationToken),
                active,
                fullScreenPresentationAllowed = true
            )
        )

        assertFalse(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = active.generationToken - 1L),
                active,
                fullScreenPresentationAllowed = true
            )
        )
        assertPresentationFlagsDisabled()
    }

    @Test
    fun missingGenerationToken_isRejected() {
        val active = activeAlarm()

        assertFalse(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = null),
                active,
                fullScreenPresentationAllowed = true
            )
        )
        assertPresentationFlagsDisabled()
    }

    @Test
    fun deniedFullScreenIntentCapability_keepsWindowBehindKeyguard() {
        val active = activeAlarm()

        assertFalse(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = active.generationToken),
                active,
                fullScreenPresentationAllowed = false
            )
        )
        assertPresentationFlagsDisabled()
    }

    @Test
    fun terminalActiveAlarm_clearsPreviouslyAppliedPresentation() {
        val active = activeAlarm()
        val intent = launchIntent(alarmId = active.alarmId, token = active.generationToken)
        assertTrue(AlarmWindowPresentation.apply(activity, intent, active, fullScreenPresentationAllowed = true))

        assertFalse(
            AlarmWindowPresentation.apply(
                activity,
                intent,
                active.copy(phase = ActiveAlarmPhase.DISMISSED),
                fullScreenPresentationAllowed = true
            )
        )
        assertPresentationFlagsDisabled()
    }

    @Test
    fun clearingPresentation_removesShowWhenLockedAndTurnScreenOnFlags() {
        val active = activeAlarm()
        assertTrue(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = active.generationToken),
                active,
                fullScreenPresentationAllowed = true
            )
        )

        AlarmWindowPresentation.clear(activity)

        assertPresentationFlagsDisabled()
    }

    @Test
    @Config(sdk = [26])
    fun api26_usesLegacyWindowFlagsForMatchingGeneration() {
        val active = activeAlarm()

        assertTrue(
            AlarmWindowPresentation.apply(
                activity,
                launchIntent(alarmId = active.alarmId, token = active.generationToken),
                active,
                fullScreenPresentationAllowed = true
            )
        )
        assertPresentationFlagsEnabled()

        AlarmWindowPresentation.clear(activity)
        assertPresentationFlagsDisabled()
    }

    private fun activeAlarm() = ActiveAlarmRecord(
        alarmId = 42L,
        generationToken = 9001L,
        phase = ActiveAlarmPhase.RINGING
    )

    private fun launchIntent(alarmId: Long, token: Long?) = Intent().apply {
        putExtra(AlarmReceiver.EXTRA_OPEN_ALARM_ID, alarmId)
        token?.let { putExtra(AlarmReceiver.EXTRA_GENERATION_TOKEN, it) }
    }

    private fun assertPresentationFlagsEnabled() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val shadowActivity = shadowOf(activity)
            assertTrue(shadowActivity.getShowWhenLocked())
            assertTrue(shadowActivity.getTurnScreenOn())
        } else {
            val flags = activity.window.attributes.flags
            assertTrue(flags and WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED != 0)
            assertTrue(flags and WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON != 0)
        }
    }

    private fun assertPresentationFlagsDisabled() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val shadowActivity = shadowOf(activity)
            assertFalse(shadowActivity.getShowWhenLocked())
            assertFalse(shadowActivity.getTurnScreenOn())
        } else {
            val flags = activity.window.attributes.flags
            assertFalse(flags and WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED != 0)
            assertFalse(flags and WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON != 0)
        }
    }
}
