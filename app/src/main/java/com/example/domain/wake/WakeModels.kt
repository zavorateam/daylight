package com.example.domain.wake

import androidx.compose.runtime.Immutable
import kotlin.math.ln
import kotlin.math.sqrt

const val WAKE_MODEL_VERSION = "0.3.1"

enum class WakeErrorCode {
    WINDOW_END_BEFORE_START,
    BED_AFTER_WINDOW_END,
    INVALID_SLEEP_WINDOW,
    NO_CANDIDATE_MEETS_MIN_SLEEP
}

class WakeModelInputError(
    message: String,
    val errorCode: WakeErrorCode? = null,
    val errorArgs: List<Any> = emptyList()
) : IllegalArgumentException(message)

enum class LastActivitySemantics {
    LAST_MOVEMENT,
    FIRST_INACTIVE_EPOCH
}

enum class LightEyeState {
    CLOSED,
    OPEN
}

@Immutable
data class SleepOnsetConfig(
    val lastActivitySemantics: LastActivitySemantics = LastActivitySemantics.LAST_MOVEMENT,
    val activityEpochMinutes: Double = 1.0,
    val latencyMeanMinutes: Double = 10.0,
    val latencySdMinutes: Double = 8.0,
    val latencyMaxMinutes: Double = 60.0,
    val manualSleepOnsetSdMinutes: Double = 1.0,
    val acceptedCalibrationSources: Set<String> = setOf("PSG"),
    val minPersonalObservations: Int = 5,
    val minPersonalNights: Int = 3,
    val calibrationMaxLatencyMinutes: Double = 120.0
)

@Immutable
data class ProcessSConfig(
    val tauWakeHours: Double = 18.2,
    val tauSleepHours: Double = 4.2,
    val initialState: Double = 0.5,
    val recommendedHistoryDays: Double = 7.0
)

@Immutable
data class ProcessCConfig(
    val periodHours: Double = 24.0,
    val phaseOriginAtEpochMs: Long? = null,
    val phaseOriginSource: String = "unanchored",
    val harmonics: List<Double> = listOf(0.97, 0.22, 0.07, 0.03, 0.001)
)

@Immutable
data class CycleConfig(
    val meanMinutes: Double = 99.5,
    val coefficientOfVariation: Double = 0.293,
    val source: String = "population_prior_2023_PSG_cycle_study",
    val boundaryToleranceMinutes: Double = 8.0,
    val minPersonalObservations: Int = 5,
    val minObservationsPerCycleIndex: Int = 3,
    val allowPopulationPriorAlignment: Boolean = false,
    val acceptedMethods: Set<String> = setOf("PSG")
)

@Immutable
data class StagesConfig(
    val acceptedMethods: Set<String> = setOf("PSG"),
    val minimumNights: Int = 3,
    val binMinutes: Int = 5,
    val dirichletAlpha: Double = 0.5
)

@Immutable
data class AlarmWindowConfig(
    val minimumSleepHours: Double = 8.0,
    val targetSleepHours: Double = 9.0,
    val minimumSleepProbability: Double = 0.90,
    val candidateStepMinutes: Int = 1
)

@Immutable
data class ScoreWeightsConfig(
    val homeostatic: Double = 0.35,
    val circadian: Double = 0.20,
    val cycle: Double = 0.10,
    val stage: Double = 0.15,
    val sleepAdequacy: Double = 0.20,
    val light: Double = 0.05
)

@Immutable
data class SimulationConfig(
    val samples: Int = 3000,
    val randomSeed: Long = 20261218L
)

@Immutable
data class CalibrationConfig(
    val swaMinPoints: Int = 20,
    val swaMinNights: Int = 5,
    val tauWakeHoursMin: Double = 10.0,
    val tauWakeHoursMax: Double = 30.0,
    val tauWakeHoursStep: Double = 0.5,
    val tauSleepHoursMin: Double = 1.0,
    val tauSleepHoursMax: Double = 6.0,
    val tauSleepHoursStep: Double = 0.1
)

@Immutable
data class LightConfig(
    val eyeState: LightEyeState = LightEyeState.CLOSED,
    val prewakeLookbackMinutes: Int = 60,
    val maxGapMinutes: Double = 10.0,
    val minimumCoverageFraction: Double = 0.80,
    val doseScaleLuxHours: Double = 30.0
)

/** Mirrors wake_config_f08439cf.json defaults verbatim. */
@Immutable
data class WakeModelConfig(
    val timezone: String = "Europe/Moscow",
    val sleepOnset: SleepOnsetConfig = SleepOnsetConfig(),
    val processS: ProcessSConfig = ProcessSConfig(),
    val processC: ProcessCConfig = ProcessCConfig(),
    val cycle: CycleConfig = CycleConfig(),
    val stages: StagesConfig = StagesConfig(),
    val alarm: AlarmWindowConfig = AlarmWindowConfig(),
    val scoreWeights: ScoreWeightsConfig = ScoreWeightsConfig(),
    val simulation: SimulationConfig = SimulationConfig(),
    val calibration: CalibrationConfig = CalibrationConfig(),
    val light: LightConfig = LightConfig()
)

/** Mirrors daylight_config_b761add1.json defaults verbatim. */
@Immutable
data class DaylightLocationConfig(
    val address: String = DEFAULT_ADDRESS,
    val latitudeDeg: Double = 55.684391,
    val longitudeDeg: Double = 37.678478,
    val timezone: String = "Europe/Moscow",
    val observerGroundElevationM: Double = 0.0,
    val floorIndex: Int = 7,
    val floorToFloorM: Double = 2.65,
    val windowHeightAboveGroundM: Double = 17.5,
    val windowOffsetEastM: Double = 0.0,
    val windowOffsetNorthM: Double = 0.0,
    val geometryStatus: String = "provisional; verify with floor plan or measurement"
) {
    companion object {
        const val DEFAULT_ADDRESS = "Судостроительная улица, 27к3, Москва, Россия"
    }
}

@Immutable
data class DaylightRoomDimensions(
    val widthM: Double = 4.5,
    val depthM: Double = 8.2,
    val heightM: Double = 2.65,
    val reflectanceWalls: Double = 0.6,
    val reflectanceFloor: Double = 0.25,
    val reflectanceCeiling: Double = 0.8,
    val reflectanceWindowWall: Double = 0.6
)

@Immutable
data class DaylightWindowConfig(
    val azimuthDeg: Double = 315.0,
    val widthM: Double = 1.8,
    val heightM: Double = 1.4,
    val sillHeightM: Double = 0.9,
    val visibleTransmittance: Double = 0.65,
    val openAreaFraction: Double = 1.0
)

@Immutable
data class DaylightBedConfig(
    val distanceFromWindowM: Double = 7.0,
    val lateralOffsetM: Double = 0.0,
    val rotationDeg: Double = 0.0,
    val headOffsetFromCenterM: Double = 0.65,
    val headEndSign: Double = 1.0,
    val eyeHeightAboveFloorM: Double = 0.75,
    val eyePlaneAzimuthDeg: Double? = null,
    val eyePlaneElevationDeg: Double = 90.0
)

@Immutable
data class DaylightRoomConfig(
    val location: DaylightLocationConfig = DaylightLocationConfig(),
    val room: DaylightRoomDimensions = DaylightRoomDimensions(),
    val window: DaylightWindowConfig = DaylightWindowConfig(),
    val bed: DaylightBedConfig = DaylightBedConfig(),
    val cieSkyType: Int = 16
)

@Immutable
data class ModelSleepSession(
    val bedEntryEpochMs: Long,
    val lastActivityEpochMs: Long? = null,
    val wakeEpochMs: Long? = null,
    val sleepOnsetEpochMs: Long? = null,
    val source: String = "activity_inferred",
    val nightId: String = ""
)

@Immutable
data class CycleObservation(
    val nightId: String,
    val cycleIndex: Int = 1,
    val durationMinutes: Double,
    val firstN2OffsetMinutes: Double? = null,
    val method: String = "PSG"
)

@Immutable
data class StageEpochObservation(
    val nightId: String,
    val minuteFromOnset: Double,
    val stage: String,
    val method: String = "PSG"
)

@Immutable
data class SwaObservation(
    val nightId: String,
    val timestampEpochMs: Long,
    val swa: Double,
    val method: String = "PSG"
)

@Immutable
data class LightSample(
    val timestampEpochMs: Long,
    val eyeOpenLux: Double?,
    val eyeClosedLux: Double?,
    val source: String = "measured"
)

@Immutable
data class SleepOnsetEstimate(
    val meanEpochMs: Long,
    val sdMinutes: Double,
    val lowerEpochMs: Long,
    val upperEpochMs: Long,
    val source: String,
    val notes: List<String>,
    val empiricalLatencyMinutes: List<Double> = emptyList()
)

@Immutable
data class CycleDistribution(
    val meanMinutes: Double,
    val cv: Double,
    val source: String,
    val observations: Int,
    val byCycleIndex: Map<Int, Triple<Double, Double, Int>> = emptyMap(),
    val empiricalValues: List<Double> = emptyList(),
    val empiricalByCycleIndex: Map<Int, List<Double>> = emptyMap(),
    val firstN2OffsetsMinutes: List<Double> = emptyList()
) {
    val logMu: Double
        get() = logParameters(meanMinutes, cv).first

    val logSigma: Double
        get() = logParameters(meanMinutes, cv).second

    companion object {
        fun logParameters(meanMinutes: Double, cv: Double): Pair<Double, Double> {
            val sigma2 = ln(1.0 + cv * cv)
            return Pair(ln(meanMinutes) - 0.5 * sigma2, sqrt(sigma2))
        }
    }
}

@Immutable
data class StageProfile(
    val probabilitiesByBin: Map<Int, Map<String, Double>>,
    val binMinutes: Int,
    val source: String,
    val epochs: Int,
    val nights: Int,
    val firstN2OffsetsMinutes: List<Double> = emptyList()
)

@Immutable
data class SleepOnsetCalibrationResult(
    val fitted: Boolean,
    val source: String,
    val observations: Int,
    val nights: Int,
    val meanLatencyMinutes: Double? = null,
    val medianLatencyMinutes: Double? = null,
    val sdLatencyMinutes: Double? = null,
    val latencySamplesMinutes: List<Double> = emptyList(),
    val warning: String = ""
)

@Immutable
data class ProcessSCalibrationResult(
    val fitted: Boolean,
    val source: String,
    val observations: Int,
    val nights: Int,
    val tauWakeHours: Double? = null,
    val tauSleepHours: Double? = null,
    val swaIntercept: Double? = null,
    val swaScale: Double? = null,
    val rmseSwaUnits: Double? = null,
    val rSquaredInSample: Double? = null,
    val warning: String = ""
)

@Immutable
data class LightExposureMetrics(
    val meanEdiLux: Double?,
    val exposureLuxHours: Double?,
    val coverageFraction: Double
)

@Immutable
data class WakeCandidateResult(
    val epochMs: Long,
    val localTimeText: String,
    val unixPosixS: Double,
    val sleepDurationMedianH: Double,
    val sleepTargetAdequacy: Double,
    val probabilityMinSleepMet: Double,
    val processSMean: Double,
    val processSQ05: Double,
    val processSQ95: Double,
    val processCAlertness: Double?,
    val cycleBoundaryProbability: Double?,
    val stageN3Probability: Double?,
    val prewakeMelanopicEdiMean: Double?,
    val prewakeMelanopicExposureLuxHours: Double?,
    val prewakeLightCoverageFraction: Double?,
    val lightReadinessScore: Double?,
    val scoreMean: Double,
    val scoreQ05: Double,
    val scoreQ95: Double
)

@Immutable
data class WakePersonalSignals(
    val sleepOnsetLatencyFromPersonalPsg: Boolean,
    val processSFromPersonalPsgSwa: Boolean,
    val circadianPhaseFromBiologicalAnchor: Boolean,
    val personalPsgCycleDistributionAndPhase: Boolean,
    val personalPsgSleepStageProfile: Boolean
) {
    val count: Int
        get() = listOf(
            sleepOnsetLatencyFromPersonalPsg,
            processSFromPersonalPsgSwa,
            circadianPhaseFromBiologicalAnchor,
            personalPsgCycleDistributionAndPhase,
            personalPsgSleepStageProfile
        ).count { it }

    val total: Int = 5
}

@Immutable
data class WakeRecommendationMeta(
    val modelVersion: String = WAKE_MODEL_VERSION,
    val recommendationStatus: String,
    val personalSignals: WakePersonalSignals,
    val activeScoreComponents: List<String>,
    val topCandidateAtWindowEdge: Boolean,
    val timezone: String,
    val sleepOnsetMeanEpochMs: Long,
    val sleepOnsetQ05EpochMs: Long,
    val sleepOnsetQ50EpochMs: Long,
    val sleepOnsetQ95EpochMs: Long,
    val sleepOnsetSource: String,
    val processSAtBed: Double,
    val processSHistoryNotes: List<String>,
    val cycleDistribution: CycleDistribution,
    val cycleAlignmentActive: Boolean,
    val cycleOriginSource: String?,
    val historyCoverageDays: Double,
    val simulationSamples: Int,
    val confidenceFlags: List<String>,
    val lightSourceNote: String
)

@Immutable
data class WakeRecommendation(
    val best: WakeCandidateResult,
    val alternatives: List<WakeCandidateResult>,
    val allCandidatesChronological: List<WakeCandidateResult>,
    val meta: WakeRecommendationMeta
)
