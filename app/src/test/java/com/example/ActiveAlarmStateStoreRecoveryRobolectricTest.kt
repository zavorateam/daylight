package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.example.platform.ActiveAlarmAudioStatus
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmStateStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ActiveAlarmStateStoreRecoveryRobolectricTest {
    private lateinit var context: Context
    private lateinit var backing: SharedPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        backing = context.getSharedPreferences("daylight_active_alarm_state", Context.MODE_PRIVATE)
        backing.edit().clear().commit()
        ActiveAlarmStateStore.sharedPreferencesForTest = backing
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
    }

    @After
    fun tearDown() {
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.sharedPreferencesForTest = null
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
    }

    @Test
    fun wrongTypedAlarmIdFailsClosedAndPersistsNormalizedIdleRecord() {
        backing.edit()
            .putString("alarm_id", "73")
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("generation_token", 73L)
            .commit()

        val recovered = ActiveAlarmStateStore.read(context)

        assertEquals(ActiveAlarmPhase.IDLE, recovered.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, recovered.audioStatus)
        assertEquals(-1L, recovered.alarmId)
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertEquals(ActiveAlarmPhase.IDLE.name, backing.getString("phase", null))
    }

    @Test
    fun unknownEnumAndOutOfRangePersistedValuesCannotRestoreRingingOwner() {
        backing.edit()
            .putLong("alarm_id", 74L)
            .putString("phase", "RINGING_FROM_FUTURE")
            .putString("audio_status", "PLAYING_FAST")
            .putLong("generation_token", 74L)
            .commit()
        assertEquals(ActiveAlarmPhase.IDLE, ActiveAlarmStateStore.read(context).phase)
        assertNull(ActiveAlarmStateStore.readActive(context))

        backing.edit()
            .putLong("alarm_id", 75L)
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putString("audio_status", ActiveAlarmAudioStatus.PLAYING.name)
            .putLong("generation_token", 75L)
            .putInt("volume", 101)
            .commit()
        val invalidRange = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.IDLE, invalidRange.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, invalidRange.audioStatus)
        assertNull(ActiveAlarmStateStore.readActive(context))
    }

    @Test
    fun failedNormalizationKeepsOnlySafeInProcessTombstone() {
        backing.edit()
            .putString("alarm_id", "not-a-long")
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("generation_token", 76L)
            .commit()
        ActiveAlarmStateStore.forceCommitFailureForTest = true

        val recovered = ActiveAlarmStateStore.read(context)

        assertEquals(ActiveAlarmPhase.IDLE, recovered.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, recovered.audioStatus)
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertEquals("not-a-long", backing.getString("alarm_id", null))
        assertFalse(ActiveAlarmStateStore.state.value.isRinging)
    }
}
