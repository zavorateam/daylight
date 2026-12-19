package com.example

import com.example.domain.wake.CycleDistribution
import com.example.domain.wake.DaylightGeometryModel
import com.example.domain.wake.DaylightRoomConfig
import com.example.domain.wake.LightEyeState
import com.example.domain.wake.LightSample
import com.example.domain.wake.ModelSleepSession
import com.example.domain.wake.ProcessCConfig
import com.example.domain.wake.StageEpochObservation
import com.example.domain.wake.WAKE_MODEL_VERSION
import com.example.domain.wake.WakeModelConfig
import com.example.domain.wake.WakeModelInputError
import com.example.domain.wake.WakeOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * Numerical parity tests comparing the pure-Kotlin Daylight Wake-up 0.3.1 port
 * against exact reference outputs generated from `wake_optimizer_85e03fec.py` v0.3.1.
 */
class WakeOptimizerParityTest {

    private fun utcMs(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int): Long {
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month1Based - 1, day, hour, minute, 0)
        }.timeInMillis
    }

    @Test
    fun version_matchesReference() {
        assertEquals("0.3.1", WAKE_MODEL_VERSION)
    }

    @Test
    fun updateProcessS_matchesPythonReference() {
        assertEquals(
            0.6471244411197212,
            WakeOptimizer.updateProcessS(0.15, 16.0, false, 18.2, 4.2),
            1e-12
        )
        assertEquals(
            0.09675775252216655,
            WakeOptimizer.updateProcessS(0.65, 8.0, true, 18.2, 4.2),
            1e-12
        )
    }

    @Test
    fun processSAtTime_multiIntervalMatchesPythonReference() {
        val t0 = utcMs(2026, 12, 17, 7, 0)
        val t1 = utcMs(2026, 12, 18, 7, 0)
        val sleep1 = utcMs(2026, 12, 17, 23, 0) to utcMs(2026, 12, 18, 6, 30)
        assertEquals(
            0.15636978570031113,
            WakeOptimizer.processSAtTime(t0, t1, 0.5, listOf(sleep1), 18.2, 4.2),
            1e-12
        )
    }

    @Test
    fun processCAlertness_matchesPythonReferenceAndNullWhenUnanchored() {
        assertNull(WakeOptimizer.processCAlertness(utcMs(2026, 12, 18, 6, 0), ProcessCConfig()))

        // 2026-12-18T00:00:00+03:00 == 2026-12-17T21:00:00Z
        val originUtc = utcMs(2026, 12, 17, 21, 0)
        val anchored = ProcessCConfig(phaseOriginAtEpochMs = originUtc, phaseOriginSource = "DLMO")
        assertEquals(
            0.6993353778670887,
            WakeOptimizer.processCAlertness(utcMs(2026, 12, 18, 6, 0), anchored)!!,
            1e-12
        )
        assertEquals(
            0.15104570100697134,
            WakeOptimizer.processCAlertness(utcMs(2026, 12, 18, 15, 0), anchored)!!,
            1e-12
        )
    }

    @Test
    fun cycleDistribution_logParametersMatchPythonReference() {
        val (mu, sigma) = CycleDistribution.logParameters(99.5, 0.293)
        assertEquals(4.558976559420954, mu, 1e-12)
        assertEquals(0.2869880999051783, sigma, 1e-12)
    }

    @Test
    fun prewakeMelanopicExposure_ignoresGapsExceedingMaxGap() {
        val samples = listOf(
            LightSample(utcMs(2026, 12, 18, 4, 0), 10.0, 2.0),
            LightSample(utcMs(2026, 12, 18, 4, 10), 50.0, 10.0),
            LightSample(utcMs(2026, 12, 18, 4, 30), 100.0, 20.0), // 20m gap ignored
            LightSample(utcMs(2026, 12, 18, 4, 40), 200.0, 40.0),
            LightSample(utcMs(2026, 12, 18, 4, 50), 200.0, 40.0),
            LightSample(utcMs(2026, 12, 18, 5, 0), 300.0, 60.0)
        )
        val cand = utcMs(2026, 12, 18, 5, 0)
        val closed = WakeOptimizer.prewakeMelanopicExposureMetrics(samples, cand, 60, LightEyeState.CLOSED, 10.0)
        assertEquals(31.5, closed.meanEdiLux!!, 1e-12)
        assertEquals(21.0, closed.exposureLuxHours!!, 1e-12)
        assertEquals(0.6666666666666666, closed.coverageFraction, 1e-12)

        val open = WakeOptimizer.prewakeMelanopicExposureMetrics(samples, cand, 60, LightEyeState.OPEN, 10.0)
        assertEquals(157.5, open.meanEdiLux!!, 1e-12)
        assertEquals(105.0, open.exposureLuxHours!!, 1e-12)
        assertEquals(0.6666666666666666, open.coverageFraction, 1e-12)
    }

    @Test
    fun recommendAlarm_matchesPythonReferenceStructureAndValues() {
        val cfg = WakeModelConfig() // exact defaults from wake_config_f08439cf.json
        // Moscow is UTC+3: 23:00+03 = 20:00Z, 23:08+03 = 20:08Z, 07:30+03 = 04:30Z, 08:30+03 = 05:30Z
        val cur = ModelSleepSession(
            bedEntryEpochMs = utcMs(2026, 12, 17, 20, 0),
            lastActivityEpochMs = utcMs(2026, 12, 17, 20, 8),
            source = "activity_inferred",
            nightId = "current"
        )
        val rec = WakeOptimizer.recommendAlarm(
            currentSession = cur,
            history = emptyList(),
            config = cfg,
            windowStartEpochMs = utcMs(2026, 12, 18, 4, 30),
            windowEndEpochMs = utcMs(2026, 12, 18, 5, 30)
        )

        // Exact truncated-normal P(onset <= 23:30) at 07:30 is 0.9054 (SE=0.0053 at n=3000),
        // so Java Random vs Python Mersenne Twister can differ by 1 edge minute (60 vs 61).
        assertTrue(
            "Expected 60..61 feasible candidates, got ${rec.allCandidatesChronological.size}",
            rec.allCandidatesChronological.size in 60..61
        )
        assertEquals("08:30", rec.best.localTimeText)
        assertEquals(0.96312, rec.best.scoreMean, 0.002)
        assertEquals(0.0576, rec.best.processSMean, 0.002)
        assertEquals("provisional_not_personalized", rec.meta.recommendationStatus)
        assertEquals(0, rec.meta.personalSignals.count)
        assertTrue(rec.meta.topCandidateAtWindowEdge)
        assertFalse(rec.meta.cycleAlignmentActive)
        assertEquals(
            listOf("process_s", "sleep_duration_constraints_and_target"),
            rec.meta.activeScoreComponents
        )
    }

    @Test(expected = WakeModelInputError::class)
    fun recommendAlarm_rejectsWindowWithoutMinimumSleep() {
        val cfg = WakeModelConfig()
        val cur = ModelSleepSession(bedEntryEpochMs = utcMs(2026, 12, 18, 2, 0))
        WakeOptimizer.recommendAlarm(
            currentSession = cur,
            history = emptyList(),
            config = cfg,
            windowStartEpochMs = utcMs(2026, 12, 18, 4, 0),
            windowEndEpochMs = utcMs(2026, 12, 18, 5, 0)
        )
    }

    @Test
    fun buildStageProfile_requiresMinimumThreePsgNightsAndSmoothsWithDirichlet() {
        val cfg = WakeModelConfig()
        val twoNights = listOf(
            StageEpochObservation("n1", 0.0, "N2", "PSG"),
            StageEpochObservation("n2", 0.0, "N3", "PSG")
        )
        assertNull(WakeOptimizer.buildStageProfile(twoNights, cfg))

        val threeNights = twoNights + StageEpochObservation("n3", 0.0, "N2", "PSG")
        val profile = WakeOptimizer.buildStageProfile(threeNights, cfg)
        assertNotNull(profile)
        assertEquals(3, profile!!.nights)
        // alpha=0.5 over 5 stages => total = 3 + 2.5 = 5.5; N2 = (2 + 0.5)/5.5
        val probs = WakeOptimizer.stageProbabilitiesAt(profile, 0L, 60_000L)!!
        assertEquals(2.5 / 5.5, probs["N2"]!!, 1e-12)
        assertEquals(1.5 / 5.5, probs["N3"]!!, 1e-12)
    }

    @Test
    fun daylightGeometryModel_producesDaytimeGreaterThanNighttime() {
        val roomCfg = DaylightRoomConfig()
        // Moscow summer solstice noon vs midnight
        val noonSamples = DaylightGeometryModel.estimatePrewakeLightSeries(
            roomCfg, utcMs(2026, 6, 21, 9, 0), utcMs(2026, 6, 21, 10, 0), 10
        )
        val nightSamples = DaylightGeometryModel.estimatePrewakeLightSeries(
            roomCfg, utcMs(2026, 12, 21, 0, 0), utcMs(2026, 12, 21, 1, 0), 10
        )
        assertTrue(noonSamples.last().eyeOpenLux!! > 20.0)
        assertTrue(noonSamples.last().eyeOpenLux!! > nightSamples.last().eyeOpenLux!! * 100.0)
        assertEquals("provisional_room_model", noonSamples.first().source)
    }
}
