package com.example

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.AlarmQuestChallenge
import com.example.domain.AlarmQuestDifficulty
import com.example.domain.AlarmQuestOperation
import com.example.domain.AlarmItem
import com.example.domain.SYSTEM_DEFAULT_ALARM_SOUND
import com.example.data.local.AlarmEntity
import com.example.platform.AlarmQuestStateStore
import com.example.platform.AlarmQuestStoreStatus
import com.example.platform.ActiveAlarmRecord
import com.example.platform.ActiveAlarmPhase
import com.example.platform.ActiveAlarmClearResult
import com.example.platform.ActiveAlarmStateStore
import com.example.ui.state.DaylightClockViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AlarmQuestRobolectricTest {
    private lateinit var preferences: SharedPreferences
    private lateinit var activePreferences: SharedPreferences

    @Before
    fun setUp() {
        preferences = RuntimeEnvironment.getApplication()
            .getSharedPreferences("quest-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        AlarmQuestStateStore.preferencesForTest = preferences
        AlarmQuestStateStore.forceCommitFailureForTest = false
        AlarmQuestStateStore.forceApplyThenFailCommitForTest = false
        AlarmQuestStateStore.resetForTest()
        activePreferences = RuntimeEnvironment.getApplication()
            .getSharedPreferences("quest-active-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        ActiveAlarmStateStore.sharedPreferencesForTest = activePreferences
        ActiveAlarmStateStore.forceCommitFailureForTest = false
    }

    @After
    fun tearDown() {
        AlarmQuestStateStore.preferencesForTest = null
        AlarmQuestStateStore.forceCommitFailureForTest = false
        AlarmQuestStateStore.forceApplyThenFailCommitForTest = false
        AlarmQuestStateStore.resetForTest()
        ActiveAlarmStateStore.forceCommitFailureForTest = false
        ActiveAlarmStateStore.clearAll(RuntimeEnvironment.getApplication(), ActiveAlarmPhase.IDLE)
        ActiveAlarmStateStore.sharedPreferencesForTest = null
    }

    @Test
    fun generatedChallengesStayInsideDifficultyBoundaries() {
        for (difficulty in AlarmQuestDifficulty.entries) {
            repeat(500) { seed ->
                val challenge = AlarmQuestChallenge.generate(difficulty, Random(seed))
                assertTrue("$difficulty: $challenge", challenge.isValid())
                assertEquals("arithmetic", challenge.type)
                assertTrue(challenge.accepts("  ${challenge.answer}  "))
                assertFalse(challenge.accepts("${challenge.answer + 1}"))
                assertFalse(challenge.accepts("not a number"))
            }
        }
        assertTrue(AlarmQuestChallenge(1, AlarmQuestOperation.ADD, 20, 21, AlarmQuestDifficulty.EASY).isValid())
        assertFalse(AlarmQuestChallenge(21, AlarmQuestOperation.ADD, 1, 22, AlarmQuestDifficulty.EASY).isValid())
        assertTrue(AlarmQuestChallenge(12, AlarmQuestOperation.MULTIPLY, 12, 144, AlarmQuestDifficulty.MEDIUM).isValid())
        assertFalse(AlarmQuestChallenge(13, AlarmQuestOperation.MULTIPLY, 12, 156, AlarmQuestDifficulty.MEDIUM).isValid())
        assertTrue(AlarmQuestChallenge(25, AlarmQuestOperation.MULTIPLY, 25, 625, AlarmQuestDifficulty.HARD).isValid())
        assertTrue(AlarmQuestChallenge(300, AlarmQuestOperation.DIVIDE, 12, 25, AlarmQuestDifficulty.HARD).isValid())
        assertFalse(AlarmQuestChallenge(301, AlarmQuestOperation.DIVIDE, 12, 25, AlarmQuestDifficulty.HARD).isValid())
        assertTrue(AlarmQuestChallenge(4, AlarmQuestOperation.ADD, 5, 9, AlarmQuestDifficulty.EASY).accepts("  ٩  "))
    }

    @Test
    fun alarmQuestConfigurationRoundTripsThroughRoomEntityAndViewModelDraft() {
        val alarm = AlarmItem(
            id = 31L, hour24 = 8, minute = 5, label = "Quest", repeatDays = setOf(1, 3),
            enabled = true, soundName = SYSTEM_DEFAULT_ALARM_SOUND, volume = 70, fadeIn = true,
            vibration = true, snoozeMinutes = 10, autoStopMinutes = 15, smartWake = false,
            questEnabled = true, questDifficulty = AlarmQuestDifficulty.HARD
        )
        val entity = AlarmEntity.fromDomain(alarm)
        assertTrue(entity.questEnabled)
        assertEquals("HARD", entity.questDifficulty)
        assertEquals(alarm, entity.toDomain())
        assertEquals(AlarmQuestDifficulty.EASY, entity.copy(questDifficulty = "UNKNOWN").toDomain().questDifficulty)

        val viewModel = DaylightClockViewModel()
        viewModel.openNewAlarmEditor()
        viewModel.updateAlarmDraft { it.copy(questEnabled = true, questDifficulty = AlarmQuestDifficulty.HARD) }
        viewModel.saveAlarmDraft()
        val created = viewModel.uiState.value.alarms.first()
        assertTrue(created.questEnabled)
        assertEquals(AlarmQuestDifficulty.HARD, created.questDifficulty)
        viewModel.openEditAlarmEditor(created.id)
        assertTrue(viewModel.uiState.value.alarmDraft!!.questEnabled)
        assertEquals(AlarmQuestDifficulty.HARD, viewModel.uiState.value.alarmDraft!!.questDifficulty)
        viewModel.updateAlarmDraft { it.copy(questDifficulty = AlarmQuestDifficulty.MEDIUM) }
        viewModel.saveAlarmDraft()
        assertEquals(AlarmQuestDifficulty.MEDIUM, viewModel.uiState.value.alarms.first().questDifficulty)
        viewModel.duplicateAlarm(created.id)
        assertTrue(viewModel.uiState.value.alarms.last().questEnabled)
        assertEquals(AlarmQuestDifficulty.MEDIUM, viewModel.uiState.value.alarms.last().questDifficulty)
    }

    @Test
    fun challengeIsBoundToGenerationAndWrongAnswersKeepSameQuestion() {
        claimQuestActive(7L, 100L)
        val first = AlarmQuestStateStore.ensureChallenge(
            RuntimeEnvironment.getApplication(), 7L, 100L, AlarmQuestDifficulty.MEDIUM, Random(1)
        )
        assertEquals(AlarmQuestStoreStatus.READY, first.status)
        val prompt = checkNotNull(first.prompt)
        assertEquals(AlarmQuestStoreStatus.READY, AlarmQuestStateStore.submitAnswer(
            RuntimeEnvironment.getApplication(), 7L, 100L, "wrong"
        ).status)
        assertEquals(prompt, AlarmQuestStateStore.current(RuntimeEnvironment.getApplication(), 7L, 100L).prompt)
        assertEquals(AlarmQuestStoreStatus.READY, AlarmQuestStateStore.ensureChallenge(
            RuntimeEnvironment.getApplication(), 7L, 100L, AlarmQuestDifficulty.HARD, Random(999)
        ).status)
        assertEquals(prompt, AlarmQuestStateStore.current(RuntimeEnvironment.getApplication(), 7L, 100L).prompt)

        assertTrue(ActiveAlarmStateStore.clearIfMatches(
            RuntimeEnvironment.getApplication(), 7L, 100L, ActiveAlarmPhase.AUTO_STOPPED
        ))
        claimQuestActive(7L, 101L)
        val next = AlarmQuestStateStore.ensureChallenge(
            RuntimeEnvironment.getApplication(), 7L, 101L, AlarmQuestDifficulty.HARD, Random(2)
        )
        assertEquals(AlarmQuestStoreStatus.READY, next.status)
        assertEquals(101L, checkNotNull(next.prompt).generationToken)
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.current(
            RuntimeEnvironment.getApplication(), 7L, 100L
        ).status)
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.submitAnswer(
            RuntimeEnvironment.getApplication(), 7L, 100L, prompt.left.toString()
        ).status)
        assertFalse(AlarmQuestStateStore.clearIfMatches(RuntimeEnvironment.getApplication(), 7L, 100L))
        assertEquals(checkNotNull(next.prompt), AlarmQuestStateStore.current(
            RuntimeEnvironment.getApplication(), 7L, 101L
        ).prompt)
    }

    @Test
    fun challengeSurvivesStoreRecreationUsingDurablePreferences() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(70L, 700L)
        AlarmQuestStateStore.preferencesForTest = context.getSharedPreferences(
            "daylight_alarm_quest", Context.MODE_PRIVATE
        )
        val before = AlarmQuestStateStore.ensureChallenge(
            context, 70L, 700L, AlarmQuestDifficulty.HARD, Random(77)
        )
        val persistedPrompt = checkNotNull(before.prompt)
        AlarmQuestStateStore.preferencesForTest = null
        val after = AlarmQuestStateStore.current(context, 70L, 700L)
        assertEquals(AlarmQuestStoreStatus.READY, after.status)
        assertEquals(persistedPrompt, after.prompt)
        context.getSharedPreferences("daylight_alarm_quest", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun correctAnswerUnlocksExactlyOnceAndDuplicateSubmissionIsIdempotent() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(8L, 200L)
        val ready = AlarmQuestStateStore.ensureChallenge(context, 8L, 200L, AlarmQuestDifficulty.EASY, Random(3))
        val storedAnswer = preferences.getInt("answer", Int.MIN_VALUE)
        assertNotNull(ready.prompt)
        assertTrue(AlarmQuestStateStore.submitAnswer(context, 8L, 200L, " $storedAnswer ").status == AlarmQuestStoreStatus.SOLVED)
        assertTrue(AlarmQuestStateStore.isStopAllowed(context, 8L, 200L))
        assertEquals(AlarmQuestStoreStatus.SOLVED, AlarmQuestStateStore.submitAnswer(
            context, 8L, 200L, storedAnswer.toString()
        ).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 8L, 201L))
    }

    @Test
    fun recoveryRequiresTwoExplicitConfirmationsAndHandlesCorruptState() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(9L, 300L)
        AlarmQuestStateStore.ensureChallenge(context, 9L, 300L, AlarmQuestDifficulty.HARD, Random(4))
        preferences.edit().putInt("answer", Int.MIN_VALUE).commit()
        assertEquals(AlarmQuestStoreStatus.CORRUPT, AlarmQuestStateStore.current(context, 9L, 300L).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 9L, 300L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 9L, 300L).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 9L, 300L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 9L, 300L).status)
        assertTrue(AlarmQuestStateStore.isStopAllowed(context, 9L, 300L))
    }

    @Test
    fun malformedGenerationMetadataIsCorruptAndNeverSilentlyRegenerated() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(91L, 910L)
        val first = AlarmQuestStateStore.ensureChallenge(
            context, 91L, 910L, AlarmQuestDifficulty.MEDIUM, Random(91)
        )
        val originalPrompt = checkNotNull(first.prompt)
        preferences.edit().putString("generation", "invalid-type").commit()
        assertEquals(AlarmQuestStoreStatus.CORRUPT, AlarmQuestStateStore.current(context, 91L, 910L).status)
        assertEquals(AlarmQuestStoreStatus.CORRUPT, AlarmQuestStateStore.ensureChallenge(
            context, 91L, 910L, AlarmQuestDifficulty.HARD, Random(92)
        ).status)
        assertEquals("invalid-type", preferences.getString("generation", null))
        assertNotNull(originalPrompt)
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 91L, 910L).status)
        assertEquals(910L, preferences.getLong("generation", 0L))
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 91L, 910L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 91L, 910L).status)
    }

    @Test
    fun partiallyMissingGenerationMetadataIsCorruptUntilExplicitRecovery() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(911L, 9110L)
        val original = checkNotNull(AlarmQuestStateStore.ensureChallenge(
            context, 911L, 9110L, AlarmQuestDifficulty.MEDIUM, Random(911)
        ).prompt)
        preferences.edit().remove("generation").commit()
        assertEquals(AlarmQuestStoreStatus.CORRUPT, AlarmQuestStateStore.ensureChallenge(
            context, 911L, 9110L, AlarmQuestDifficulty.HARD, Random(912)
        ).status)
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 911L, 9110L).status)
        assertEquals(9110L, preferences.getLong("generation", 0L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 911L, 9110L).status)
        assertEquals(911L, original.alarmId)
    }

    @Test
    fun missingChallengeCanUseTwoStepRecoveryForTrustedActiveGeneration() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(92L, 920L)
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.current(context, 92L, 920L).status)
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 92L, 920L).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 92L, 920L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 92L, 920L).status)
        assertTrue(AlarmQuestStateStore.isStopAllowed(context, 92L, 920L))
    }

    @Test
    fun autoStopEndsRingingWithoutMarkingQuestSolved() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(94L, 940L)
        AlarmQuestStateStore.ensureChallenge(context, 94L, 940L, AlarmQuestDifficulty.MEDIUM, Random(94))
        assertTrue(ActiveAlarmStateStore.clearIfMatches(
            context, 94L, 940L, ActiveAlarmPhase.AUTO_STOPPED
        ))
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 94L, 940L))
        assertEquals(AlarmQuestStoreStatus.READY, AlarmQuestStateStore.current(context, 94L, 940L).status)
        claimQuestActive(94L, 941L)
        val nextGeneration = AlarmQuestStateStore.ensureChallenge(
            context, 94L, 941L, AlarmQuestDifficulty.MEDIUM, Random(95)
        )
        assertEquals(941L, checkNotNull(nextGeneration.prompt).generationToken)
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.current(context, 94L, 940L).status)
    }

    @Test
    fun bootInvalidationLeavesOldQuestUnsolvedAndNextFiringGetsFreshChallenge() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(96L, 960L)
        val oldPrompt = checkNotNull(AlarmQuestStateStore.ensureChallenge(
            context, 96L, 960L, AlarmQuestDifficulty.HARD, Random(960)
        ).prompt)
        // SystemTimeReceiver terminates pre-boot RINGING records as AUTO_STOPPED.
        assertTrue(ActiveAlarmStateStore.clearIfMatches(
            context, 96L, 960L, ActiveAlarmPhase.AUTO_STOPPED
        ))
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 96L, 960L))

        claimQuestActive(96L, 961L)
        val newPrompt = checkNotNull(AlarmQuestStateStore.ensureChallenge(
            context, 96L, 961L, AlarmQuestDifficulty.HARD, Random(961)
        ).prompt)
        assertEquals(960L, oldPrompt.generationToken)
        assertEquals(961L, newPrompt.generationToken)
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.current(context, 96L, 960L).status)
    }

    @Test
    fun snoozeAndItsDeliveryResumePreserveTheSameChallengeAndGeneration() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(95L, 950L)
        val original = checkNotNull(AlarmQuestStateStore.ensureChallenge(
            context, 95L, 950L, AlarmQuestDifficulty.MEDIUM, Random(95)
        ).prompt)
        val snoozeAt = System.currentTimeMillis() + 10 * 60_000L
        assertEquals(ActiveAlarmClearResult.PERSISTED, ActiveAlarmStateStore.snoozeIfMatches(
            context, 95L, 950L, snoozeAt, scheduleSnooze = { true }, cancelSnooze = {}
        ))
        val snoozed = ActiveAlarmStateStore.read(context)
        assertEquals(ActiveAlarmPhase.SNOOZED, snoozed.phase)
        assertTrue(snoozed.questEnabled)
        assertEquals(950L, snoozed.generationToken)

        val resumed = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 95L,
                label = "Quest fixture",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = snoozeAt,
                generationToken = 951L,
                questEnabled = false,
                isSnooze = true
            )
        )
        assertEquals(com.example.platform.ActiveAlarmClaimStatus.CLAIMED, resumed.status)
        val resumedRecord = checkNotNull(resumed.record)
        assertEquals("snooze keeps the original generation token", 950L, resumedRecord.generationToken)
        assertTrue("snooze preserves the original Quest opt-in", resumedRecord.questEnabled)
        assertEquals(original, AlarmQuestStateStore.ensureChallenge(
            context, 95L, 950L, AlarmQuestDifficulty.HARD, Random(96)
        ).prompt)
    }

    @Test
    fun normalAlarmSnoozeKeepsItsExistingGenerationBehavior() {
        val context = RuntimeEnvironment.getApplication()
        val initial = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 951L,
                label = "Normal alarm",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                generationToken = 9510L,
                questEnabled = false
            )
        )
        assertEquals(com.example.platform.ActiveAlarmClaimStatus.CLAIMED, initial.status)
        val snoozeAt = System.currentTimeMillis() + 5 * 60_000L
        assertEquals(ActiveAlarmClearResult.PERSISTED, ActiveAlarmStateStore.snoozeIfMatches(
            context, 951L, 9510L, snoozeAt, scheduleSnooze = { true }, cancelSnooze = {}
        ))
        val resumed = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 951L,
                label = "Normal alarm",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                triggerEpochMs = snoozeAt,
                generationToken = 9511L,
                questEnabled = false,
                isSnooze = true
            )
        )
        assertEquals(com.example.platform.ActiveAlarmClaimStatus.CLAIMED, resumed.status)
        val resumedRecord = checkNotNull(resumed.record)
        assertEquals(9511L, resumedRecord.generationToken)
        assertFalse(resumedRecord.questEnabled)
    }

    @Test
    fun persistenceFailureNeverUnlocksStopAndStaleRecoveryCannotUnlockNextGeneration() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(10L, 400L)
        AlarmQuestStateStore.forceCommitFailureForTest = true
        assertEquals(AlarmQuestStoreStatus.PERSISTENCE_FAILED, AlarmQuestStateStore.ensureChallenge(
            context, 10L, 400L, AlarmQuestDifficulty.EASY, Random(5)
        ).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 10L, 400L))
        AlarmQuestStateStore.forceCommitFailureForTest = false
        AlarmQuestStateStore.ensureChallenge(context, 10L, 400L, AlarmQuestDifficulty.EASY, Random(5))
        AlarmQuestStateStore.armRecovery(context, 10L, 400L)
        assertTrue(ActiveAlarmStateStore.clearIfMatches(
            context, 10L, 400L, ActiveAlarmPhase.AUTO_STOPPED
        ))
        claimQuestActive(10L, 401L)
        AlarmQuestStateStore.ensureChallenge(context, 10L, 401L, AlarmQuestDifficulty.EASY, Random(6))
        assertEquals(AlarmQuestStoreStatus.STALE, AlarmQuestStateStore.confirmRecovery(context, 10L, 400L).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 10L, 401L))
    }

    @Test
    fun failedCommitCannotUnlockFromSharedPreferencesInMemoryMutation() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(97L, 970L)
        val owner = ActiveAlarmStateStore.read(context)
        AlarmQuestStateStore.ensureChallenge(context, 97L, 970L, AlarmQuestDifficulty.EASY, Random(97))
        val answer = preferences.getInt("answer", Int.MIN_VALUE)
        AlarmQuestStateStore.forceApplyThenFailCommitForTest = true
        assertEquals(AlarmQuestStoreStatus.PERSISTENCE_FAILED, AlarmQuestStateStore.submitAnswer(
            context, 97L, 970L, answer.toString()
        ).status)
        assertTrue("fixture simulates SharedPreferences updating memory before a failed disk commit", preferences.getBoolean("solved", false))
        assertEquals(AlarmQuestStoreStatus.PERSISTENCE_FAILED, AlarmQuestStateStore.current(context, 97L, 970L).status)
        assertFalse(AlarmQuestStateStore.canDismissAlarm(context, owner))

        AlarmQuestStateStore.forceApplyThenFailCommitForTest = false
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 97L, 970L).status)
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 97L, 970L).status)
        assertTrue(AlarmQuestStateStore.canDismissAlarm(context, owner))
    }

    @Test
    fun failedFirstRecoveryConfirmationCannotBeCountedBySecondStep() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(98L, 980L)
        AlarmQuestStateStore.ensureChallenge(context, 98L, 980L, AlarmQuestDifficulty.EASY, Random(98))
        AlarmQuestStateStore.forceApplyThenFailCommitForTest = true
        assertEquals(AlarmQuestStoreStatus.PERSISTENCE_FAILED, AlarmQuestStateStore.armRecovery(context, 98L, 980L).status)
        AlarmQuestStateStore.forceApplyThenFailCommitForTest = false
        assertEquals(AlarmQuestStoreStatus.PERSISTENCE_FAILED, AlarmQuestStateStore.confirmRecovery(context, 98L, 980L).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 98L, 980L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 98L, 980L).status)
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 98L, 980L).status)
    }

    @Test
    fun corruptedRecoveryArmedFlagWithoutNonceCannotBecomeOneTapBypass() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(99L, 990L)
        AlarmQuestStateStore.ensureChallenge(context, 99L, 990L, AlarmQuestDifficulty.EASY, Random(99))
        preferences.edit().putBoolean("recovery_armed", true).remove("recovery_nonce").commit()
        assertEquals(AlarmQuestStoreStatus.CORRUPT, AlarmQuestStateStore.current(context, 99L, 990L).status)
        assertEquals(AlarmQuestStoreStatus.CORRUPT, AlarmQuestStateStore.confirmRecovery(context, 99L, 990L).status)
        assertFalse(AlarmQuestStateStore.isStopAllowed(context, 99L, 990L))
        assertEquals(AlarmQuestStoreStatus.RECOVERY_ARMED, AlarmQuestStateStore.armRecovery(context, 99L, 990L).status)
        assertTrue(preferences.getLong("recovery_nonce", 0L) > 0L)
        assertEquals(AlarmQuestStoreStatus.RECOVERY_CONFIRMED, AlarmQuestStateStore.confirmRecovery(context, 99L, 990L).status)
    }

    @Test
    fun promptNeverContainsAnswerField() {
        claimQuestActive(11L, 500L)
        val challenge = AlarmQuestChallenge.generate(AlarmQuestDifficulty.EASY, Random(7))
        assertFalse(challenge.toString().contains("answer="))
        val prompt = checkNotNull(AlarmQuestStateStore.ensureChallenge(
            RuntimeEnvironment.getApplication(), 11L, 500L, AlarmQuestDifficulty.EASY, Random(7)
        ).prompt)
        assertNull(prompt::class.java.declaredFields.firstOrNull { it.name.contains("answer", ignoreCase = true) })
    }

    @Test
    fun activeAlarmPersistsQuestFlagAndDismissalGateHonorsExactGeneration() {
        val context = RuntimeEnvironment.getApplication()
        val claimed = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = 12L,
                label = "Quest",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                generationToken = 600L,
                questEnabled = true
            )
        )
        assertEquals(com.example.platform.ActiveAlarmClaimStatus.CLAIMED, claimed.status)
        val persisted = ActiveAlarmStateStore.read(context)
        assertTrue(persisted.questEnabled)
        assertFalse(AlarmQuestStateStore.canDismissAlarm(context, persisted))

        val challenge = AlarmQuestStateStore.ensureChallenge(
            context, 12L, 600L, AlarmQuestDifficulty.EASY, Random(8)
        )
        val answer = preferences.getInt("answer", Int.MIN_VALUE)
        assertEquals(AlarmQuestStoreStatus.READY, challenge.status)
        assertEquals(AlarmQuestStoreStatus.SOLVED, AlarmQuestStateStore.submitAnswer(
            context, 12L, 600L, answer.toString()
        ).status)
        assertTrue(AlarmQuestStateStore.canDismissAlarm(context, ActiveAlarmStateStore.read(context)))
        assertFalse(AlarmQuestStateStore.canDismissAlarm(context, persisted.copy(generationToken = 601L)))
    }

    @Test
    fun viewModelStopAndAlarmDisableRemainBlockedUntilDurableCorrectAnswer() {
        val context = RuntimeEnvironment.getApplication()
        claimQuestActive(93L, 930L)
        val active = ActiveAlarmStateStore.read(context)
        AlarmQuestStateStore.ensureChallenge(context, 93L, 930L, AlarmQuestDifficulty.EASY, Random(93))
        var audioStopCount = 0
        val viewModel = DaylightClockViewModel(
            onStopRingAudio = { alarmId, _ -> if (alarmId != null) audioStopCount++ },
            onClearActiveAlarm = { alarmId, token, phase, snooze ->
                ActiveAlarmStateStore.clearIfMatches(context, alarmId, token, phase, snooze)
            },
            onReadQuestState = { alarmId, token -> AlarmQuestStateStore.current(context, alarmId, token) },
            onSubmitQuestAnswer = { alarmId, token, answer ->
                AlarmQuestStateStore.submitAnswer(context, alarmId, token, answer)
            },
            onCanDismissQuest = { alarmId, token, expectedQuestEnabled ->
                val current = ActiveAlarmStateStore.read(context)
                current.questEnabled == expectedQuestEnabled &&
                    ActiveAlarmStateStore.matchesOwner(current, alarmId, token) &&
                    AlarmQuestStateStore.canDismissAlarm(context, current)
            },
            onCanCancelAlarmOwner = { alarmId ->
                val current = ActiveAlarmStateStore.read(context)
                !current.isRinging || current.alarmId != alarmId ||
                    AlarmQuestStateStore.canDismissAlarm(context, current)
            },
            onClearQuestState = { alarmId, token ->
                AlarmQuestStateStore.clearIfMatches(context, alarmId, token)
            }
        )
        viewModel.reconcileActiveAlarmState(active)
        assertTrue(viewModel.uiState.value.ringingAlarm?.questEnabled == true)
        val firstPrompt = viewModel.uiState.value.ringingQuestPrompt
        val recreatedViewModel = DaylightClockViewModel(
            onReadQuestState = { alarmId, token -> AlarmQuestStateStore.current(context, alarmId, token) }
        )
        recreatedViewModel.reconcileActiveAlarmState(ActiveAlarmStateStore.read(context))
        assertEquals(firstPrompt, recreatedViewModel.uiState.value.ringingQuestPrompt)
        viewModel.stopRinging()
        viewModel.toggleAlarm(93L, false)
        assertTrue(ActiveAlarmStateStore.read(context).isRinging)
        assertEquals(0, audioStopCount)

        val originalPrompt = viewModel.uiState.value.ringingQuestPrompt
        viewModel.submitQuestAnswer(93L, 930L, "incorrect")
        assertEquals(AlarmQuestStoreStatus.READY, viewModel.uiState.value.ringingQuestStatus)
        assertEquals(originalPrompt, viewModel.uiState.value.ringingQuestPrompt)
        assertEquals(com.example.R.string.alarm_quest_wrong, viewModel.uiState.value.ringingQuestFeedbackResId)
        viewModel.stopRinging()
        assertTrue(ActiveAlarmStateStore.read(context).isRinging)
        assertEquals(0, audioStopCount)

        val answer = preferences.getInt("answer", Int.MIN_VALUE)
        viewModel.submitQuestAnswer(93L, 929L, answer.toString())
        viewModel.stopRinging(93L, 929L)
        viewModel.snoozeRinging(93L, 929L)
        assertEquals(AlarmQuestStoreStatus.READY, viewModel.uiState.value.ringingQuestStatus)
        assertTrue(ActiveAlarmStateStore.read(context).isRinging)
        viewModel.submitQuestAnswer(93L, 930L, answer.toString())
        assertEquals(AlarmQuestStoreStatus.SOLVED, viewModel.uiState.value.ringingQuestStatus)
        viewModel.stopRinging()
        assertFalse(ActiveAlarmStateStore.read(context).isRinging)
        assertEquals(1, audioStopCount)
        viewModel.stopRinging()
        assertEquals(1, audioStopCount)
    }

    private fun claimQuestActive(alarmId: Long, token: Long) {
        val context = RuntimeEnvironment.getApplication()
        val result = ActiveAlarmStateStore.claimRinging(
            context,
            ActiveAlarmRecord(
                alarmId = alarmId,
                label = "Quest fixture",
                startedAtEpochMs = System.currentTimeMillis(),
                startedAtElapsedMs = android.os.SystemClock.elapsedRealtime(),
                generationToken = token,
                questEnabled = true
            )
        )
        assertEquals(com.example.platform.ActiveAlarmClaimStatus.CLAIMED, result.status)
    }
}
