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
        ActiveAlarmStateStore.resetProcessStateForTest()
        ActiveAlarmStateStore.sharedPreferencesForTest = backing
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.clearAll(context, ActiveAlarmPhase.IDLE)
    }

    @After
    fun tearDown() {
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.resetProcessStateForTest()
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
    fun wrongTypedValuesForEverySharedPreferencesGetterFamilyFailClosed() {
        val malformedFields: List<Pair<String, () -> Unit>> = listOf(
            "Long getter" to { backing.edit().putString("started_epoch_ms", "1700000000000").commit() },
            "Int getter" to { backing.edit().putString("volume", "72").commit() },
            "Boolean getter" to { backing.edit().putString("vibration", "true").commit() },
            "String getter" to { backing.edit().putInt("label", 123).commit() }
        )

        malformedFields.forEachIndexed { index, (getter, corruptField) ->
            backing.edit().clear().commit()
            ActiveAlarmStateStore.resetProcessStateForTest()
            writeCompleteRingingRecord(77L + index)
            corruptField()

            val recovered = ActiveAlarmStateStore.read(context)

            assertEquals(getter, ActiveAlarmPhase.IDLE, recovered.phase)
            assertEquals(getter, ActiveAlarmAudioStatus.ERROR, recovered.audioStatus)
            assertNull(getter, ActiveAlarmStateStore.readActive(context))
            assertEquals(getter, ActiveAlarmPhase.IDLE.name, backing.getString("phase", null))
        }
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

        // Simulate process death: the transient tombstone disappears, but the
        // still-corrupt durable snapshot must be normalized safely on next read.
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.resetProcessStateForTest()
        val afterRestart = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.IDLE, afterRestart.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, afterRestart.audioStatus)
        assertNull(ActiveAlarmStateStore.readActive(context))
        assertEquals(ActiveAlarmPhase.IDLE.name, backing.getString("phase", null))
        ActiveAlarmStateStore.resetProcessStateForTest()
        assertEquals(ActiveAlarmPhase.IDLE, ActiveAlarmStateStore.read(context).phase)
    }

    @Test
    fun ringingRecordMissingAnyRequiredStartTimestampIsNormalizedToIdle() {
        val requiredTimestamps = listOf(
            "started_epoch_ms",
            "started_elapsed_ms",
            "trigger_epoch_ms"
        )

        requiredTimestamps.forEachIndexed { index, missingKey ->
            backing.edit().clear().commit()
            ActiveAlarmStateStore.resetProcessStateForTest()
            val editor = backing.edit()
                .putLong("alarm_id", 80L + index)
                .putString("phase", ActiveAlarmPhase.RINGING.name)
                .putLong("started_epoch_ms", 1_700_000_000_000L)
                .putLong("started_elapsed_ms", 12_000L)
                .putLong("trigger_epoch_ms", 1_700_000_000_000L)
                .putLong("generation_token", 80L + index)
            editor.remove(missingKey).commit()

            val recovered = ActiveAlarmStateStore.read(context)

            assertEquals("missing $missingKey", ActiveAlarmPhase.IDLE, recovered.phase)
            assertEquals("missing $missingKey", ActiveAlarmAudioStatus.ERROR, recovered.audioStatus)
            assertNull("missing $missingKey", ActiveAlarmStateStore.readActive(context))
            assertEquals("missing $missingKey", ActiveAlarmPhase.IDLE.name, backing.getString("phase", null))
        }
    }

    @Test
    fun ringingRecordWithNonPositiveRequiredTimestampCannotBecomeOwner() {
        val requiredTimestamps = listOf(
            "started_epoch_ms",
            "started_elapsed_ms",
            "trigger_epoch_ms"
        )
        requiredTimestamps.forEachIndexed { index, invalidKey ->
            listOf(0L, -1L).forEach { invalidValue ->
                backing.edit().clear().commit()
                ActiveAlarmStateStore.resetProcessStateForTest()
                writeCompleteRingingRecord(90L + index)
                backing.edit().putLong(invalidKey, invalidValue).commit()

                val recovered = ActiveAlarmStateStore.read(context)

                assertEquals("invalid $invalidKey=$invalidValue", ActiveAlarmPhase.IDLE, recovered.phase)
                assertNull("invalid $invalidKey=$invalidValue", ActiveAlarmStateStore.readActive(context))
            }
        }
    }

    @Test
    fun snoozedRecordMissingRingingTimestampsCannotBecomeOwner() {
        backing.edit().clear().commit()
        backing.edit()
            .putLong("alarm_id", 94L)
            .putString("phase", ActiveAlarmPhase.SNOOZED.name)
            .putLong("snooze_trigger_epoch_ms", 1_700_000_060_000L)
            .putLong("generation_token", 94L)
            .commit()

        val recovered = ActiveAlarmStateStore.read(context)

        assertEquals(ActiveAlarmPhase.IDLE, recovered.phase)
        assertEquals(ActiveAlarmAudioStatus.ERROR, recovered.audioStatus)
        assertNull(ActiveAlarmStateStore.readActive(context))
    }

    @Test
    fun completeLegacyRingingRecordWithoutGenerationTokenIsUpgraded() {
        backing.edit()
            .putLong("alarm_id", 941L)
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("started_epoch_ms", 1_700_000_000_000L)
            .putLong("started_elapsed_ms", 12_000L)
            .putLong("trigger_epoch_ms", 1_700_000_000_000L)
            .remove("generation_token")
            .commit()

        val restored = ActiveAlarmStateStore.read(context)

        assertEquals(ActiveAlarmPhase.RINGING, restored.phase)
        assertTrue(restored.generationToken > 0L)
        assertEquals(restored.generationToken, backing.getLong("generation_token", 0L))
        assertEquals(restored.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun legacyGenerationUpgradeDoesNotUsePersistedWallClockAsToken() {
        val extremeButInRangeTimestamp = Long.MAX_VALUE - 120L * 60_000L
        backing.edit()
            .putLong("alarm_id", 942L)
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("started_epoch_ms", extremeButInRangeTimestamp)
            .putLong("started_elapsed_ms", 12_000L)
            .putLong("trigger_epoch_ms", extremeButInRangeTimestamp)
            .remove("generation_token")
            .commit()

        val restored = ActiveAlarmStateStore.read(context)

        assertEquals(ActiveAlarmPhase.RINGING, restored.phase)
        assertTrue(restored.generationToken > 0L)
        assertTrue("persisted wall-clock data must not exhaust generation IDs", restored.generationToken < 1_000_000_000_000_000L)
        assertEquals(restored.generationToken, ActiveAlarmStateStore.readActive(context)?.generationToken)
    }

    @Test
    fun malformedLongMaxGenerationTokenCannotPoisonNextToken() {
        backing.edit()
            .putLong("alarm_id", 95L)
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("started_epoch_ms", 1_700_000_000_000L)
            .putLong("started_elapsed_ms", 12_000L)
            .putLong("trigger_epoch_ms", 1_700_000_000_000L)
            .putLong("generation_token", Long.MAX_VALUE)
            // Force snapshot decoding to fail after the token has been read.
            .putString("volume", "not-an-int")
            .commit()

        val recovered = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.IDLE, recovered.phase)
        assertNull(ActiveAlarmStateStore.readActive(context))

        val next = ActiveAlarmStateStore.nextToken(nowEpochMs = 1L)
        assertTrue("next token must remain positive", next > 0L)
        assertTrue("next token must stay below the reserved Long.MAX_VALUE sentinel", next < Long.MAX_VALUE)
    }

    @Test
    fun otherwiseInRangeTokenFromPartialRecordDoesNotAdvanceCounter() {
        backing.edit()
            .putLong("alarm_id", 98L)
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("started_elapsed_ms", 12_000L)
            .putLong("trigger_epoch_ms", 1_700_000_000_000L)
            .putLong("generation_token", Long.MAX_VALUE - 1L)
            .commit()

        val recovered = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.IDLE, recovered.phase)
        assertNull(ActiveAlarmStateStore.readActive(context))

        val next = ActiveAlarmStateStore.nextToken(nowEpochMs = 1L)
        assertTrue("partial record must not advance token counter", next > 0L)
        assertTrue("partial record token must not exhaust the counter", next < Long.MAX_VALUE - 1L)
    }

    @Test(expected = IllegalStateException::class)
    fun nextTokenFailsClosedAtMaximumSupportedGeneration() {
        writeCompleteRingingRecord(96L, generationToken = Long.MAX_VALUE - 1L)

        val restored = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.RINGING, restored.phase)
        assertEquals(Long.MAX_VALUE - 1L, restored.generationToken)

        ActiveAlarmStateStore.nextToken(nowEpochMs = 1L)
    }

    private fun writeCompleteRingingRecord(
        alarmId: Long,
        generationToken: Long = alarmId
    ) {
        backing.edit()
            .putLong("alarm_id", alarmId)
            .putString("phase", ActiveAlarmPhase.RINGING.name)
            .putLong("started_epoch_ms", 1_700_000_000_000L)
            .putLong("started_elapsed_ms", 12_000L)
            .putLong("trigger_epoch_ms", 1_700_000_000_000L)
            .putLong("generation_token", generationToken)
            .commit()
    }
}
