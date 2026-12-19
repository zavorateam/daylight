package com.example.domain.wake

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin port of Daylight Wake-up Optimizer v0.3.1 (`wake_optimizer_85e03fec.py`).
 *
 * Uses epoch milliseconds (`Long`) and `java.util.TimeZone` for full API 24+ compatibility.
 * Preserves all scientific constraints and honesty flags:
 * - No fixed 90-minute sleep cycle.
 * - Population cycle prior alignment is disabled unless explicitly opted in AND anchored by PSG first-N2.
 * - Process C is excluded unless an explicit phase anchor timestamp is configured.
 * - Melanopic EDI uses trapezoidal integration with strict gap enforcement (no gap filling).
 */
object WakeOptimizer {

    private const val MS_PER_MINUTE = 60_000.0
    private const val MS_PER_HOUR = 3_600_000.0
    private const val MS_PER_DAY = 86_400_000.0

    fun durationHours(startEpochMs: Long, endEpochMs: Long): Double =
        (endEpochMs - startEpochMs).toDouble() / MS_PER_HOUR

    fun formatLocalTime(epochMs: Long, timezoneName: String): String {
        val tz = TimeZone.getTimeZone(timezoneName)
        val sdf = SimpleDateFormat("HH:mm", Locale.ROOT)
        sdf.timeZone = tz
        return sdf.format(Date(epochMs))
    }

    fun formatLocalIso(epochMs: Long, timezoneName: String): String {
        val tz = TimeZone.getTimeZone(timezoneName)
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT)
        sdf.timeZone = tz
        return sdf.format(Date(epochMs))
    }

    /** Linear-interpolated quantile matching Python `_quantile`. */
    fun quantile(values: List<Double>, p: Double): Double {
        if (values.isEmpty()) throw WakeModelInputError("Cannot compute quantile of an empty sample")
        val xs = values.sorted()
        if (xs.size == 1) return xs[0]
        val pos = (xs.size - 1) * p
        val lo = floor(pos).toInt()
        val hi = ceil(pos).toInt()
        if (lo == hi) return xs[lo]
        val frac = pos - lo
        return xs[lo] * (1.0 - frac) + xs[hi] * frac
    }

    private fun mean(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        var sum = 0.0
        for (v in values) sum += v
        return sum / values.size
    }

    private fun sampleStdDev(values: List<Double>): Double {
        if (values.size <= 1) return 0.0
        val m = mean(values)
        var acc = 0.0
        for (v in values) {
            val d = v - m
            acc += d * d
        }
        return sqrt(acc / (values.size - 1))
    }

    fun boundedNormalSamples(
        meanEpochMs: Long,
        sdMinutes: Double,
        lowerEpochMs: Long,
        upperEpochMs: Long,
        n: Int,
        rng: Random
    ): LongArray {
        if (sdMinutes < 0.0 || n < 1) {
            throw WakeModelInputError("Sleep-onset SD must be >= 0 and sample count > 0")
        }
        if (upperEpochMs < lowerEpochMs) {
            throw WakeModelInputError("Sleep-onset upper bound precedes lower bound")
        }
        val lo = lowerEpochMs.toDouble()
        val hi = upperEpochMs.toDouble()
        val m = meanEpochMs.toDouble()
        val sdMs = sdMinutes * MS_PER_MINUTE
        val out = LongArray(n)
        if (sdMs == 0.0) {
            val fixed = min(max(m, lo), hi).toLong()
            out.fill(fixed)
            return out
        }
        var count = 0
        var attempts = 0
        val maxAttempts = max(100, n * 100)
        while (count < n && attempts < maxAttempts) {
            attempts++
            val v = m + rng.nextGaussian() * sdMs
            if (v in lo..hi) {
                out[count++] = v.toLong()
            }
        }
        while (count < n) {
            val v = min(max(m + rng.nextGaussian() * sdMs, lo), hi)
            out[count++] = v.toLong()
        }
        return out
    }

    fun estimateSleepOnset(
        session: ModelSleepSession,
        config: WakeModelConfig,
        empiricalLatencyMinutes: List<Double> = emptyList()
    ): SleepOnsetEstimate {
        val onsetCfg = config.sleepOnset
        val manualSd = onsetCfg.manualSleepOnsetSdMinutes
        val bed = session.bedEntryEpochMs
        if (session.sleepOnsetEpochMs != null) {
            val onset = session.sleepOnsetEpochMs
            if (onset < bed) {
                throw WakeModelInputError("Observed sleep onset cannot precede bed entry")
            }
            val lower = max(bed, onset - (3.0 * manualSd * MS_PER_MINUTE).toLong())
            val upper = onset + (3.0 * manualSd * MS_PER_MINUTE).toLong()
            return SleepOnsetEstimate(
                meanEpochMs = onset,
                sdMinutes = manualSd,
                lowerEpochMs = lower,
                upperEpochMs = upper,
                source = session.source.ifBlank { "manual_or_psg" },
                notes = listOf("Used explicit sleep onset time; uncertainty comes from manual_sleep_onset_sd_minutes.")
            )
        }

        val epochMs = (onsetCfg.activityEpochMinutes * MS_PER_MINUTE).toLong()
        val notes = mutableListOf<String>()
        val quietStart = if (session.lastActivityEpochMs != null) {
            val candidate = if (onsetCfg.lastActivitySemantics == LastActivitySemantics.LAST_MOVEMENT) {
                session.lastActivityEpochMs + epochMs
            } else {
                session.lastActivityEpochMs
            }
            notes += "Last activity timestamp marks start of inferred rest period, not proven sleep onset."
            max(bed, candidate)
        } else {
            notes += "Last activity timestamp missing; estimation relies on bedtime and prior latency."
            bed
        }

        if (empiricalLatencyMinutes.isNotEmpty()) {
            if (empiricalLatencyMinutes.any { it < 0.0 }) {
                throw WakeModelInputError("Empirical sleep-onset latency cannot be negative")
            }
            val meanLat = mean(empiricalLatencyMinutes)
            val sdLat = sampleStdDev(empiricalLatencyMinutes)
            val minLat = empiricalLatencyMinutes.minOrNull() ?: 0.0
            val maxLat = empiricalLatencyMinutes.maxOrNull() ?: 0.0
            notes += "Using personal empirical latency bootstrap across ${empiricalLatencyMinutes.size} paired PSG observations."
            return SleepOnsetEstimate(
                meanEpochMs = quietStart + (meanLat * MS_PER_MINUTE).toLong(),
                sdMinutes = sdLat,
                lowerEpochMs = quietStart + (minLat * MS_PER_MINUTE).toLong(),
                upperEpochMs = quietStart + (maxLat * MS_PER_MINUTE).toLong(),
                source = "personal_PSG_empirical_latency_bootstrap",
                notes = notes,
                empiricalLatencyMinutes = empiricalLatencyMinutes
            )
        }

        val meanLat = onsetCfg.latencyMeanMinutes
        val sdLat = onsetCfg.latencySdMinutes
        val maxLat = onsetCfg.latencyMaxMinutes
        if (meanLat < 0.0 || sdLat < 0.0 || maxLat <= 0.0) {
            throw WakeModelInputError("Invalid sleep-onset latency distribution")
        }
        notes += "Sleep onset modelled via truncated normal latency distribution after quiescence."
        return SleepOnsetEstimate(
            meanEpochMs = quietStart + (meanLat * MS_PER_MINUTE).toLong(),
            sdMinutes = sdLat,
            lowerEpochMs = quietStart,
            upperEpochMs = quietStart + (maxLat * MS_PER_MINUTE).toLong(),
            source = "bedtime_plus_inactivity_prior",
            notes = notes
        )
    }

    fun fitSleepOnsetLatency(
        history: List<ModelSleepSession>,
        config: WakeModelConfig
    ): SleepOnsetCalibrationResult {
        val onsetCfg = config.sleepOnset
        val accepted = onsetCfg.acceptedCalibrationSources.map { it.uppercase(Locale.ROOT) }.toSet()
        val epochMs = (onsetCfg.activityEpochMinutes * MS_PER_MINUTE).toLong()
        val latencies = mutableListOf<Double>()
        val nights = mutableSetOf<String>()

        for (session in history) {
            val source = session.source.uppercase(Locale.ROOT)
            if (source !in accepted || session.lastActivityEpochMs == null || session.sleepOnsetEpochMs == null) {
                continue
            }
            val quietStart = if (onsetCfg.lastActivitySemantics == LastActivitySemantics.LAST_MOVEMENT) {
                max(session.bedEntryEpochMs, session.lastActivityEpochMs + epochMs)
            } else {
                max(session.bedEntryEpochMs, session.lastActivityEpochMs)
            }
            val latencyMin = (session.sleepOnsetEpochMs - quietStart).toDouble() / MS_PER_MINUTE
            if (latencyMin in 0.0..onsetCfg.calibrationMaxLatencyMinutes) {
                latencies += latencyMin
                nights += session.nightId.ifBlank { session.bedEntryEpochMs.toString() }
            }
        }

        if (latencies.size < onsetCfg.minPersonalObservations || nights.size < onsetCfg.minPersonalNights) {
            return SleepOnsetCalibrationResult(
                fitted = false,
                source = "configured_latency_prior",
                observations = latencies.size,
                nights = nights.size,
                warning = "Insufficient paired PSG sleep-onset and activity data; configured latency prior remains active."
            )
        }
        return SleepOnsetCalibrationResult(
            fitted = true,
            source = "personal_PSG_empirical_bootstrap",
            observations = latencies.size,
            nights = nights.size,
            meanLatencyMinutes = mean(latencies),
            medianLatencyMinutes = quantile(latencies, 0.5),
            sdLatencyMinutes = sampleStdDev(latencies),
            latencySamplesMinutes = latencies,
            warning = "Empirical calibration only; validate against held-out PSG nights."
        )
    }

    /** Exact closed-form Borbély Process S update. */
    fun updateProcessS(
        state: Double,
        durationHours: Double,
        asleep: Boolean,
        tauWakeH: Double,
        tauSleepH: Double
    ): Double {
        if (state !in 0.0..1.0) throw WakeModelInputError("Process S must be in [0, 1]")
        if (durationHours < 0.0) throw WakeModelInputError("Duration cannot be negative")
        if (tauWakeH <= 0.0 || tauSleepH <= 0.0) throw WakeModelInputError("Process S time constants must be positive")
        return if (asleep) {
            state * exp(-durationHours / tauSleepH)
        } else {
            1.0 - (1.0 - state) * exp(-durationHours / tauWakeH)
        }
    }

    /** Integrate Process S exactly over sorted asleep intervals; otherwise awake. */
    fun processSAtTime(
        startEpochMs: Long,
        endEpochMs: Long,
        initialState: Double,
        sleepIntervals: List<Pair<Long, Long>>,
        tauWakeH: Double,
        tauSleepH: Double
    ): Double {
        if (endEpochMs < startEpochMs) throw WakeModelInputError("Process S end precedes start")
        val ordered = sleepIntervals
            .filter { it.second > it.first }
            .sortedBy { it.first }
        var cursor = startEpochMs
        var state = initialState
        for ((sleepStart, sleepEnd) in ordered) {
            if (sleepEnd <= cursor || sleepStart >= endEpochMs) continue
            if (sleepStart > cursor) {
                val awakeEnd = min(sleepStart, endEpochMs)
                state = updateProcessS(state, durationHours(cursor, awakeEnd), false, tauWakeH, tauSleepH)
                cursor = awakeEnd
            }
            if (cursor >= endEpochMs) break
            val actualStart = max(cursor, sleepStart)
            val actualEnd = min(endEpochMs, sleepEnd)
            if (actualEnd > actualStart) {
                state = updateProcessS(state, durationHours(actualStart, actualEnd), true, tauWakeH, tauSleepH)
                cursor = actualEnd
            }
        }
        if (cursor < endEpochMs) {
            state = updateProcessS(state, durationHours(cursor, endEpochMs), false, tauWakeH, tauSleepH)
        }
        return state
    }

    /** Five-harmonic circadian alertness waveform normalized to [0, 1]. Returns null if unanchored. */
    fun processCAlertness(atEpochMs: Long, config: ProcessCConfig): Double? {
        val origin = config.phaseOriginAtEpochMs ?: return null
        if (config.periodHours <= 0.0) throw WakeModelInputError("Circadian period_hours must be positive")
        if (config.harmonics.isEmpty() || config.harmonics.any { it < 0.0 }) {
            throw WakeModelInputError("Circadian harmonics must be non-negative coefficients")
        }
        val elapsedH = durationHours(origin, atEpochMs)
        val phase = 2.0 * PI * elapsedH / config.periodHours
        var raw = 0.0
        var norm = 0.0
        config.harmonics.forEachIndexed { idx, coeff ->
            raw += coeff * sin((idx + 1) * phase)
            norm += abs(coeff)
        }
        return if (norm > 0.0) 0.5 + 0.5 * raw / norm else 0.5
    }

    private fun mergeIntervals(intervals: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val ordered = intervals.filter { it.second > it.first }.sortedBy { it.first }
        if (ordered.isEmpty()) return emptyList()
        val merged = mutableListOf<Pair<Long, Long>>()
        for (item in ordered) {
            if (merged.isEmpty() || item.first > merged.last().second) {
                merged += item
            } else {
                val last = merged.last()
                merged[merged.lastIndex] = last.first to max(last.second, item.second)
            }
        }
        return merged
    }

    fun historicalProcessSAtBed(
        bedEntryEpochMs: Long,
        history: List<ModelSleepSession>,
        config: WakeModelConfig,
        empiricalLatencyMinutes: List<Double> = emptyList()
    ): Pair<Double, List<String>> {
        val pCfg = config.processS
        val prior = history.filter { it.wakeEpochMs != null && it.bedEntryEpochMs < bedEntryEpochMs }
        if (prior.isEmpty()) {
            return pCfg.initialState to listOf(
                "No completed sleep history: Process S initialized to ${pCfg.initialState}."
            )
        }
        val intervals = mutableListOf<Pair<Long, Long>>()
        for (session in prior) {
            val est = estimateSleepOnset(session, config, empiricalLatencyMinutes)
            val onset = est.meanEpochMs
            val wake = session.wakeEpochMs ?: continue
            if (onset < wake && onset < bedEntryEpochMs) {
                intervals += onset to min(wake, bedEntryEpochMs)
            }
        }
        val start = prior.minOf { it.bedEntryEpochMs }
        if (start >= bedEntryEpochMs) {
            return pCfg.initialState to listOf("Sleep history does not cover period before current bedtime.")
        }
        val state = processSAtTime(
            startEpochMs = start,
            endEpochMs = bedEntryEpochMs,
            initialState = pCfg.initialState,
            sleepIntervals = mergeIntervals(intervals),
            tauWakeH = pCfg.tauWakeHours,
            tauSleepH = pCfg.tauSleepHours
        )
        val historyDays = (bedEntryEpochMs - start).toDouble() / MS_PER_DAY
        val notes = if (historyDays < pCfg.recommendedHistoryDays) {
            listOf(
                String.format(
                    Locale.ROOT,
                    "Process S history covers %.1f days; initial state still influences estimate.",
                    historyDays
                )
            )
        } else {
            emptyList()
        }
        return state to notes
    }

    fun fitCycleDistribution(
        config: WakeModelConfig,
        observations: List<CycleObservation> = emptyList()
    ): CycleDistribution {
        val accepted = config.cycle.acceptedMethods.map { it.uppercase(Locale.ROOT) }.toSet()
        val values = mutableListOf<Double>()
        val byIndexRaw = mutableMapOf<Int, MutableList<Double>>()
        val firstN2ByNight = mutableMapOf<String, Double>()
        val methods = mutableSetOf<String>()

        for (obs in observations) {
            val method = obs.method.uppercase(Locale.ROOT).ifBlank { "UNKNOWN" }
            methods += method
            val offset = obs.firstN2OffsetMinutes
            if (obs.nightId.isNotBlank() && offset != null && offset in 0.0..180.0) {
                firstN2ByNight[obs.nightId] = offset
            }
            if (obs.durationMinutes in 30.0..240.0) {
                values += obs.durationMinutes
                val idx = obs.cycleIndex.coerceAtLeast(1)
                byIndexRaw.getOrPut(idx) { mutableListOf() }.add(obs.durationMinutes)
            }
        }

        val minObs = config.cycle.minPersonalObservations
        if (values.isNotEmpty() && methods.isNotEmpty() && accepted.containsAll(methods) && values.size >= minObs) {
            val m = mean(values)
            val sd = sampleStdDev(values)
            val cv = if (m > 0.0) max(sd / m, 0.05) else 0.05
            val minIndexObs = config.cycle.minObservationsPerCycleIndex
            val perIndex = mutableMapOf<Int, Triple<Double, Double, Int>>()
            val empiricalPerIndex = mutableMapOf<Int, List<Double>>()
            for ((idx, list) in byIndexRaw) {
                if (list.size >= minIndexObs) {
                    val im = mean(list)
                    val isd = sampleStdDev(list)
                    val icv = if (im > 0.0) max(isd / im, 0.05) else cv
                    perIndex[idx] = Triple(im, icv, list.size)
                    empiricalPerIndex[idx] = list.toList()
                }
            }
            return CycleDistribution(
                meanMinutes = m,
                cv = cv,
                source = "personal_empirical_bootstrap_" + methods.sorted().joinToString("+"),
                observations = values.size,
                byCycleIndex = perIndex,
                empiricalValues = values.toList(),
                empiricalByCycleIndex = empiricalPerIndex,
                firstN2OffsetsMinutes = firstN2ByNight.values.toList()
            )
        }

        val cCfg = config.cycle
        if (cCfg.meanMinutes <= 0.0 || cCfg.coefficientOfVariation <= 0.0) {
            throw WakeModelInputError("Cycle mean and coefficient_of_variation must be positive")
        }
        val source = if (observations.isNotEmpty()) {
            "configured_prior_fallback_insufficient_or_unaccepted_observations"
        } else {
            cCfg.source
        }
        return CycleDistribution(
            meanMinutes = cCfg.meanMinutes,
            cv = cCfg.coefficientOfVariation,
            source = source,
            observations = 0
        )
    }

    private fun sampleCycleDuration(dist: CycleDistribution, rng: Random, cycleIndex: Int): Double {
        val empIdx = dist.empiricalByCycleIndex[cycleIndex]
        if (!empIdx.isNullOrEmpty()) return empIdx[rng.nextInt(empIdx.size)]
        if (dist.empiricalValues.isNotEmpty()) return dist.empiricalValues[rng.nextInt(dist.empiricalValues.size)]
        val params = dist.byCycleIndex[cycleIndex]
        val (mu, sigma) = if (params != null) {
            CycleDistribution.logParameters(params.first, params.second)
        } else {
            CycleDistribution.logParameters(dist.meanMinutes, dist.cv)
        }
        return exp(mu + sigma * rng.nextGaussian())
    }

    fun buildStageProfile(
        observations: List<StageEpochObservation>,
        config: WakeModelConfig
    ): StageProfile? {
        if (observations.isEmpty()) return null
        val accepted = config.stages.acceptedMethods.map { it.uppercase(Locale.ROOT) }.toSet()
        val binMinutes = config.stages.binMinutes
        if (binMinutes <= 0) throw WakeModelInputError("Stage-profile bin_minutes must be positive")
        val validStages = setOf("W", "N1", "N2", "N3", "REM")
        val grouped = mutableMapOf<Int, MutableMap<String, Int>>()
        val nights = mutableSetOf<String>()
        val firstN2ByNight = mutableMapOf<String, Int>()
        val methods = mutableSetOf<String>()
        var epochs = 0

        for (obs in observations) {
            val method = obs.method.uppercase(Locale.ROOT)
            if (method !in accepted) continue
            val stage = obs.stage.uppercase(Locale.ROOT)
            if (stage !in validStages) continue
            val minute = obs.minuteFromOnset.toInt()
            if (minute < 0) continue
            val nightId = obs.nightId.trim()
            if (stage == "N2") {
                val prev = firstN2ByNight[nightId]
                firstN2ByNight[nightId] = if (prev == null) minute else min(prev, minute)
            }
            val bucket = (minute / binMinutes) * binMinutes
            val counts = grouped.getOrPut(bucket) { mutableMapOf() }
            counts[stage] = (counts[stage] ?: 0) + 1
            nights += nightId
            methods += method
            epochs++
        }

        if (grouped.isEmpty() || nights.size < config.stages.minimumNights) return null
        val alpha = config.stages.dirichletAlpha
        val stageNames = listOf("W", "N1", "N2", "N3", "REM")
        val probs = grouped.mapValues { (_, counts) ->
            val total = counts.values.sum() + alpha * stageNames.size
            stageNames.associateWith { stage -> ((counts[stage] ?: 0) + alpha) / total }
        }
        return StageProfile(
            probabilitiesByBin = probs,
            binMinutes = binMinutes,
            source = methods.sorted().joinToString("+"),
            epochs = epochs,
            nights = nights.size,
            firstN2OffsetsMinutes = firstN2ByNight.values.map { it.toDouble() }
        )
    }

    fun stageProbabilitiesAt(
        stageProfile: StageProfile?,
        onsetEpochMs: Long,
        candidateEpochMs: Long
    ): Map<String, Double>? {
        if (stageProfile == null || candidateEpochMs <= onsetEpochMs) return null
        val data = stageProfile.probabilitiesByBin
        if (data.isEmpty()) return null
        val elapsedMin = max(0, (durationHours(onsetEpochMs, candidateEpochMs) * 60.0).toInt())
        val binMin = (elapsedMin / stageProfile.binMinutes) * stageProfile.binMinutes
        data[binMin]?.let { return it }
        val nearest = data.keys.minByOrNull { abs(it - binMin) } ?: return null
        return data[nearest]
    }

    fun linearFitSse(xValues: List<Double>, yValues: List<Double>): LinearFitResult {
        if (xValues.size != yValues.size || xValues.size < 2) {
            throw WakeModelInputError("At least two paired observations are required for linear fit")
        }
        val xMean = mean(xValues)
        val yMean = mean(yValues)
        var variance = 0.0
        var cov = 0.0
        for (i in xValues.indices) {
            val dx = xValues[i] - xMean
            variance += dx * dx
            cov += dx * (yValues[i] - yMean)
        }
        val slope = if (variance > 1e-12) cov / variance else 0.0
        val intercept = yMean - slope * xMean
        var sse = 0.0
        var sst = 0.0
        for (i in xValues.indices) {
            val r = yValues[i] - (intercept + slope * xValues[i])
            sse += r * r
            val dy = yValues[i] - yMean
            sst += dy * dy
        }
        val r2 = if (sst > 1e-12) 1.0 - sse / sst else 0.0
        return LinearFitResult(intercept, slope, sse, r2)
    }

    data class LinearFitResult(
        val intercept: Double,
        val slope: Double,
        val sse: Double,
        val rSquared: Double
    )

    fun fitProcessSFromSwa(
        history: List<ModelSleepSession>,
        observations: List<SwaObservation>,
        config: WakeModelConfig
    ): ProcessSCalibrationResult {
        val cal = config.calibration
        val sessions = history
            .filter { it.wakeEpochMs != null && it.sleepOnsetEpochMs != null && it.source.uppercase(Locale.ROOT).contains("PSG") }
            .associateBy { it.nightId }
        val paired = observations.filter { it.nightId in sessions && it.method.uppercase(Locale.ROOT) == "PSG" && it.swa.isFinite() }
        val nightCount = paired.map { it.nightId }.toSet().size
        if (paired.size < cal.swaMinPoints || nightCount < cal.swaMinNights) {
            return ProcessSCalibrationResult(
                fitted = false,
                source = "configured_classic_parameters",
                observations = paired.size,
                nights = nightCount,
                warning = "Need at least ${cal.swaMinPoints} PSG SWA points across ${cal.swaMinNights} PSG nights."
            )
        }
        val intervals = mergeIntervals(
            sessions.values.map { it.sleepOnsetEpochMs!! to it.wakeEpochMs!! }
        )
        val start = sessions.values.minOf { it.sleepOnsetEpochMs!! }
        val initial = config.processS.initialState
        val timestamps = paired.map { it.timestampEpochMs }
        val yValues = paired.map { it.swa }

        fun gridValues(minVal: Double, maxVal: Double, step: Double): List<Double> {
            if (step <= 0.0 || maxVal < minVal) throw WakeModelInputError("Invalid calibration grid")
            val count = floor((maxVal - minVal) / step + 1e-9).toInt()
            return (0..count).map { minVal + it * step }
        }

        val tauWakeVals = gridValues(cal.tauWakeHoursMin, cal.tauWakeHoursMax, cal.tauWakeHoursStep)
        val tauSleepVals = gridValues(cal.tauSleepHoursMin, cal.tauSleepHoursMax, cal.tauSleepHoursStep)

        var bestTauW = tauWakeVals.first()
        var bestTauS = tauSleepVals.first()
        var bestFit: LinearFitResult? = null
        for (tw in tauWakeVals) {
            for (ts in tauSleepVals) {
                val xValues = timestamps.map { t -> processSAtTime(start, t, initial, intervals, tw, ts) }
                val fit = linearFitSse(xValues, yValues)
                if (bestFit == null || fit.sse < bestFit.sse) {
                    bestFit = fit
                    bestTauW = tw
                    bestTauS = ts
                }
            }
        }
        val fit = bestFit!!
        return ProcessSCalibrationResult(
            fitted = true,
            source = "PSG_SWA_grid_fit",
            observations = paired.size,
            nights = nightCount,
            tauWakeHours = bestTauW,
            tauSleepHours = bestTauS,
            swaIntercept = fit.intercept,
            swaScale = fit.slope,
            rmseSwaUnits = sqrt(fit.sse / paired.size),
            rSquaredInSample = fit.rSquared,
            warning = "In-sample calibration only; validate on held-out PSG nights."
        )
    }

    /** Exact trapezoidal integration of melanopic EDI with strict gap rejection (no filling). */
    fun prewakeMelanopicExposureMetrics(
        samples: List<LightSample>,
        candidateEpochMs: Long,
        lookbackMinutes: Int,
        eyeState: LightEyeState = LightEyeState.CLOSED,
        maxGapMinutes: Double = 10.0
    ): LightExposureMetrics {
        if (samples.isEmpty() || lookbackMinutes <= 0 || maxGapMinutes <= 0.0) {
            return LightExposureMetrics(null, null, 0.0)
        }
        val start = candidateEpochMs - (lookbackMinutes * MS_PER_MINUTE).toLong()
        val end = candidateEpochMs
        val valid = samples
            .mapNotNull { s ->
                val v = if (eyeState == LightEyeState.CLOSED) s.eyeClosedLux else s.eyeOpenLux
                if (v != null && v >= 0.0) s.timestampEpochMs to v else null
            }
            .sortedBy { it.first }
        var areaLuxSeconds = 0.0
        var coveredSeconds = 0.0
        val maxGapSeconds = maxGapMinutes * 60.0
        for (i in 0 until valid.size - 1) {
            val (t0, e0) = valid[i]
            val (t1, e1) = valid[i + 1]
            val fullSec = (t1 - t0) / 1000.0
            if (fullSec <= 0.0 || fullSec > maxGapSeconds) continue
            val a = max(t0, start)
            val b = min(t1, end)
            if (b <= a) continue
            val fa = ((a - t0) / 1000.0) / fullSec
            val fb = ((b - t0) / 1000.0) / fullSec
            val ea = e0 + (e1 - e0) * fa
            val eb = e0 + (e1 - e0) * fb
            val covered = (b - a) / 1000.0
            areaLuxSeconds += (ea + eb) * 0.5 * covered
            coveredSeconds += covered
        }
        if (coveredSeconds <= 0.0) return LightExposureMetrics(null, null, 0.0)
        val windowSeconds = lookbackMinutes * 60.0
        return LightExposureMetrics(
            meanEdiLux = areaLuxSeconds / coveredSeconds,
            exposureLuxHours = areaLuxSeconds / 3600.0,
            coverageFraction = min(1.0, coveredSeconds / windowSeconds)
        )
    }

    fun candidateScore(
        readinessS: Double,
        circadian: Double?,
        cycleKernel: Double?,
        n3Probability: Double?,
        sleepAdequacy: Double,
        lightScore: Double?,
        weights: ScoreWeightsConfig
    ): Double {
        var weightedSum = readinessS * weights.homeostatic
        var totalWeight = weights.homeostatic
        if (circadian != null) {
            weightedSum += circadian * weights.circadian
            totalWeight += weights.circadian
        }
        if (cycleKernel != null) {
            weightedSum += cycleKernel * weights.cycle
            totalWeight += weights.cycle
        }
        weightedSum += sleepAdequacy * weights.sleepAdequacy
        totalWeight += weights.sleepAdequacy
        if (lightScore != null) {
            weightedSum += lightScore * weights.light
            totalWeight += weights.light
        }
        if (n3Probability != null) {
            weightedSum += (1.0 - n3Probability) * weights.stage
            totalWeight += weights.stage
        }
        if (totalWeight <= 0.0) throw WakeModelInputError("At least one wake-score weight must be positive")
        return weightedSum / totalWeight
    }

    private fun cycleBoundaryForTrack(
        elapsedMinutes: Double,
        endpoints: List<Double>,
        toleranceMin: Double
    ): Pair<Double, Double> {
        if (endpoints.isEmpty()) return 0.0 to 0.0
        var minDist = Double.POSITIVE_INFINITY
        for (ep in endpoints) {
            val d = abs(elapsedMinutes - ep)
            if (d < minDist) minDist = d
        }
        val sigma = max(toleranceMin, 1e-6)
        val aligned = if (minDist <= toleranceMin) 1.0 else 0.0
        val kernel = exp(-0.5 * (minDist / sigma) * (minDist / sigma))
        return aligned to kernel
    }

    fun recommendAlarm(
        currentSession: ModelSleepSession,
        history: List<ModelSleepSession>,
        config: WakeModelConfig,
        windowStartEpochMs: Long,
        windowEndEpochMs: Long,
        cycleDistribution: CycleDistribution = fitCycleDistribution(config),
        stageProfile: StageProfile? = null,
        lightSamples: List<LightSample> = emptyList(),
        lightSourceNote: String = "none",
        processSCalibration: ProcessSCalibrationResult? = null,
        sleepOnsetCalibration: SleepOnsetCalibrationResult? = null
    ): WakeRecommendation {
        if (windowEndEpochMs <= windowStartEpochMs) {
            throw WakeModelInputError(
                "Wake window end must be after start",
                WakeErrorCode.WINDOW_END_BEFORE_START
            )
        }
        if (currentSession.bedEntryEpochMs >= windowEndEpochMs) {
            throw WakeModelInputError(
                "Bedtime must be before wake window end",
                WakeErrorCode.BED_AFTER_WINDOW_END
            )
        }

        val alarmCfg = config.alarm
        if (alarmCfg.candidateStepMinutes <= 0 || alarmCfg.minimumSleepHours < 0.0 || alarmCfg.targetSleepHours < alarmCfg.minimumSleepHours) {
            throw WakeModelInputError(
                "Invalid sleep window parameters",
                WakeErrorCode.INVALID_SLEEP_WINDOW
            )
        }

        val empiricalLatencies = sleepOnsetCalibration?.latencySamplesMinutes.orEmpty()
        val onsetEst = estimateSleepOnset(currentSession, config, empiricalLatencies)
        val nSim = config.simulation.samples.coerceAtLeast(100)
        val seed = config.simulation.randomSeed
        val rng = Random(seed)

        val onsetSamples: LongArray = if (onsetEst.empiricalLatencyMinutes.isNotEmpty()) {
            val minLat = onsetEst.empiricalLatencyMinutes.minOrNull() ?: 0.0
            LongArray(nSim) {
                val chosen = onsetEst.empiricalLatencyMinutes[rng.nextInt(onsetEst.empiricalLatencyMinutes.size)]
                onsetEst.lowerEpochMs + ((chosen - minLat) * MS_PER_MINUTE).toLong()
            }
        } else {
            boundedNormalSamples(
                onsetEst.meanEpochMs,
                onsetEst.sdMinutes,
                onsetEst.lowerEpochMs,
                onsetEst.upperEpochMs,
                nSim,
                rng
            )
        }

        val (sAtBed, historyNotes) = historicalProcessSAtBed(
            currentSession.bedEntryEpochMs, history, config, empiricalLatencies
        )
        val tauW = config.processS.tauWakeHours
        val tauS = config.processS.tauSleepHours

        val firstN2Offsets: List<Double>
        val cycleOriginSource: String?
        if (cycleDistribution.firstN2OffsetsMinutes.isNotEmpty()) {
            firstN2Offsets = cycleDistribution.firstN2OffsetsMinutes
            cycleOriginSource = "cycle_observations:first_n2_offset_minutes"
        } else if (stageProfile != null && stageProfile.firstN2OffsetsMinutes.isNotEmpty()) {
            firstN2Offsets = stageProfile.firstN2OffsetsMinutes
            cycleOriginSource = "sleep_stages:PSG_first_N2_epoch"
        } else {
            firstN2Offsets = emptyList()
            cycleOriginSource = null
        }

        val personalCycleAvailable = cycleDistribution.observations > 0
        val usePopPrior = config.cycle.allowPopulationPriorAlignment
        val cyclePhaseAvailable = firstN2Offsets.isNotEmpty() && (personalCycleAvailable || usePopPrior)

        val cycleTracks: List<List<Double>> = if (cyclePhaseAvailable) {
            val maxElapsedMin = durationHours(onsetEst.lowerEpochMs, windowEndEpochMs) * 60.0
            val trackRng = Random(seed + 1L)
            List(nSim) {
                val endpoints = mutableListOf<Double>()
                var elapsed = firstN2Offsets[trackRng.nextInt(firstN2Offsets.size)]
                var cycleIndex = 1
                while (elapsed < maxElapsedMin + 240.0) {
                    elapsed += sampleCycleDuration(cycleDistribution, trackRng, cycleIndex)
                    endpoints += elapsed
                    cycleIndex++
                }
                endpoints
            }
        } else {
            emptyList()
        }

        val stepMs = alarmCfg.candidateStepMinutes * 60_000L
        val cycleTolerance = config.cycle.boundaryToleranceMinutes
        val lightCfg = config.light
        val weights = config.scoreWeights

        val chronological = mutableListOf<WakeCandidateResult>()
        val sValues = DoubleArray(nSim)
        val elapsedMin = DoubleArray(nSim)
        val adequacy = DoubleArray(nSim)
        val scores = DoubleArray(nSim)
        val bedMs = currentSession.bedEntryEpochMs

        var candidate = windowStartEpochMs
        while (candidate <= windowEndEpochMs) {
            var minSleepCount = 0
            val circadian = processCAlertness(candidate, config.processC)
            val stageN3Values = if (stageProfile != null) DoubleArray(nSim) else null
            var hasAnyStage = false

            for (i in 0 until nSim) {
                val onset = onsetSamples[i]
                val sleepH = durationHours(onset, candidate)
                elapsedMin[i] = sleepH * 60.0
                adequacy[i] = min(1.0, max(0.0, sleepH / alarmCfg.targetSleepHours))
                if (sleepH >= alarmCfg.minimumSleepHours) minSleepCount++

                val bedToOnsetH = durationHours(bedMs, onset)
                if (bedToOnsetH < 0.0) throw WakeModelInputError("Inferred sleep onset precedes bed entry")
                val sNow = if (candidate < onset) {
                    updateProcessS(sAtBed, durationHours(bedMs, candidate), false, tauW, tauS)
                } else {
                    val sOnset = updateProcessS(sAtBed, bedToOnsetH, false, tauW, tauS)
                    updateProcessS(sOnset, sleepH, true, tauW, tauS)
                }
                sValues[i] = sNow

                if (stageN3Values != null) {
                    val stage = stageProbabilitiesAt(stageProfile, onset, candidate)
                    if (stage != null) {
                        stageN3Values[i] = stage["N3"] ?: 0.0
                        hasAnyStage = true
                    } else {
                        stageN3Values[i] = Double.NaN
                    }
                }
            }

            val pMinSleep = minSleepCount.toDouble() / nSim
            if (pMinSleep >= alarmCfg.minimumSleepProbability) {
                val validElapsed = elapsedMin.filter { it >= 0.0 }
                val medianSleepH = if (validElapsed.isNotEmpty()) quantile(validElapsed, 0.5) / 60.0 else 0.0

                var cycleBinarySum = 0.0
                val lightMetrics = prewakeMelanopicExposureMetrics(
                    lightSamples,
                    candidate,
                    lightCfg.prewakeLookbackMinutes,
                    lightCfg.eyeState,
                    lightCfg.maxGapMinutes
                )
                val lightScore: Double? = if (
                    lightMetrics.exposureLuxHours != null &&
                    lightMetrics.coverageFraction >= lightCfg.minimumCoverageFraction &&
                    lightCfg.doseScaleLuxHours > 0.0
                ) {
                    1.0 - exp(-lightMetrics.exposureLuxHours / lightCfg.doseScaleLuxHours)
                } else {
                    null
                }

                var sSum = 0.0
                var adeqSum = 0.0
                var n3Sum = 0.0
                var n3Count = 0
                var scoreSum = 0.0
                for (i in 0 until nSim) {
                    val sNow = sValues[i]
                    sSum += sNow
                    adeqSum += adequacy[i]
                    var cycleKernel: Double? = null
                    if (cyclePhaseAvailable) {
                        val (b, k) = cycleBoundaryForTrack(max(0.0, elapsedMin[i]), cycleTracks[i], cycleTolerance)
                        cycleBinarySum += b
                        cycleKernel = k
                    }
                    val n3 = if (stageN3Values != null && hasAnyStage && !stageN3Values[i].isNaN()) {
                        n3Sum += stageN3Values[i]
                        n3Count++
                        stageN3Values[i]
                    } else null

                    val sc = candidateScore(1.0 - sNow, circadian, cycleKernel, n3, adequacy[i], lightScore, weights)
                    scores[i] = sc
                    scoreSum += sc
                }

                val sList = sValues.toList()
                val scoreList = scores.toList()
                chronological += WakeCandidateResult(
                    epochMs = candidate,
                    localTimeText = formatLocalTime(candidate, config.timezone),
                    unixPosixS = candidate / 1000.0,
                    sleepDurationMedianH = medianSleepH,
                    sleepTargetAdequacy = adeqSum / nSim,
                    probabilityMinSleepMet = pMinSleep,
                    processSMean = sSum / nSim,
                    processSQ05 = quantile(sList, 0.05),
                    processSQ95 = quantile(sList, 0.95),
                    processCAlertness = circadian,
                    cycleBoundaryProbability = if (cyclePhaseAvailable) cycleBinarySum / nSim else null,
                    stageN3Probability = if (n3Count > 0) n3Sum / n3Count else null,
                    prewakeMelanopicEdiMean = lightMetrics.meanEdiLux,
                    prewakeMelanopicExposureLuxHours = lightMetrics.exposureLuxHours,
                    prewakeLightCoverageFraction = if (lightSamples.isNotEmpty()) lightMetrics.coverageFraction else null,
                    lightReadinessScore = lightScore,
                    scoreMean = scoreSum / nSim,
                    scoreQ05 = quantile(scoreList, 0.05),
                    scoreQ95 = quantile(scoreList, 0.95)
                )
            }
            candidate += stepMs
        }

        if (chronological.isEmpty()) {
            val minHours = String.format(Locale.ROOT, "%.1f", alarmCfg.minimumSleepHours)
            val minProbPct = String.format(Locale.ROOT, "%.0f", alarmCfg.minimumSleepProbability * 100)
            throw WakeModelInputError(
                message = "No candidate in the window meets minimum $minHours h sleep with $minProbPct% probability.",
                errorCode = WakeErrorCode.NO_CANDIDATE_MEETS_MIN_SLEEP,
                errorArgs = listOf(alarmCfg.minimumSleepHours, (alarmCfg.minimumSleepProbability * 100).toInt())
            )
        }

        val ranked = chronological.sortedWith(
            compareByDescending<WakeCandidateResult> { it.scoreMean }
                .thenByDescending { it.probabilityMinSleepMet }
        )
        val best = ranked.first()
        val historyCoverage = if (history.isNotEmpty()) {
            max(0.0, durationHours(history.minOf { it.bedEntryEpochMs }, currentSession.bedEntryEpochMs) / 24.0)
        } else 0.0

        val flags = mutableListOf<String>()
        if (onsetEst.source == "bedtime_plus_inactivity_prior") {
            flags += "sleep_onset_is_inferred_from_immobility"
        }
        if (sleepOnsetCalibration?.fitted != true) {
            flags += "personal_sleep_onset_latency_not_calibrated_from_PSG"
        }
        if (cycleDistribution.observations == 0) {
            flags += "cycle_duration_uses_population_prior"
        }
        if (!cyclePhaseAvailable) {
            if (firstN2Offsets.isEmpty()) {
                flags += "no_PSG_first_N2_cycle_origin"
            } else if (!personalCycleAvailable && !usePopPrior) {
                flags += "adult_population_prior_alignment_disabled"
            }
        }
        val circadianActive = processCAlertness(windowStartEpochMs, config.processC) != null
        if (!circadianActive) {
            flags += "circadian_phase_not_anchored"
        }
        if (stageProfile == null) {
            flags += "no_PSG_stage_profile"
        }
        if (historyCoverage < config.processS.recommendedHistoryDays) {
            flags += "sleep_history_shorter_than_recommended_warmup"
        }
        val lightActive = chronological.any { it.lightReadinessScore != null }
        if (lightSamples.isEmpty()) {
            flags += "no_measured_melanopic_EDI_series"
        } else if (!lightActive) {
            flags += "melanopic_EDI_insufficient_coverage"
        } else {
            flags += "light_score_is_exposure_heuristic"
        }

        val personalSignals = WakePersonalSignals(
            sleepOnsetLatencyFromPersonalPsg = sleepOnsetCalibration?.fitted == true,
            processSFromPersonalPsgSwa = processSCalibration?.fitted == true,
            circadianPhaseFromBiologicalAnchor = config.processC.phaseOriginAtEpochMs != null &&
                config.processC.phaseOriginSource.lowercase(Locale.ROOT) !in setOf("", "unanchored", "unknown", "estimated_without_marker"),
            personalPsgCycleDistributionAndPhase = personalCycleAvailable && cyclePhaseAvailable,
            personalPsgSleepStageProfile = stageProfile != null && stageProfile.source == "PSG"
        )

        val status = when {
            personalSignals.count == personalSignals.total -> "high_personalization_requires_external_validation"
            personalSignals.count >= 2 -> "partially_personalized"
            else -> "provisional_not_personalized"
        }

        val activeComponents = mutableListOf("process_s")
        if (circadianActive) activeComponents += "process_c"
        if (cyclePhaseAvailable) activeComponents += "variable_cycle_alignment"
        if (stageProfile != null) activeComponents += "PSG_stage_profile"
        if (lightActive) activeComponents += "prewake_melanopic_EDI_heuristic"
        activeComponents += "sleep_duration_constraints_and_target"

        val atEdge = abs(best.epochMs - windowEndEpochMs) < 500L || abs(best.epochMs - windowStartEpochMs) < 500L
        if (atEdge && !personalSignals.circadianPhaseFromBiologicalAnchor) {
            flags += "top_candidate_at_alarm_window_edge"
        }
        flags += "score_is_relative_model_ranking"

        val onsetDoubles = onsetSamples.map { it.toDouble() }
        val meta = WakeRecommendationMeta(
            modelVersion = WAKE_MODEL_VERSION,
            recommendationStatus = status,
            personalSignals = personalSignals,
            activeScoreComponents = activeComponents,
            topCandidateAtWindowEdge = atEdge,
            timezone = config.timezone,
            sleepOnsetMeanEpochMs = onsetEst.meanEpochMs,
            sleepOnsetQ05EpochMs = quantile(onsetDoubles, 0.05).toLong(),
            sleepOnsetQ50EpochMs = quantile(onsetDoubles, 0.50).toLong(),
            sleepOnsetQ95EpochMs = quantile(onsetDoubles, 0.95).toLong(),
            sleepOnsetSource = onsetEst.source,
            processSAtBed = sAtBed,
            processSHistoryNotes = historyNotes,
            cycleDistribution = cycleDistribution,
            cycleAlignmentActive = cyclePhaseAvailable,
            cycleOriginSource = cycleOriginSource,
            historyCoverageDays = historyCoverage,
            simulationSamples = nSim,
            confidenceFlags = flags,
            lightSourceNote = lightSourceNote
        )

        return WakeRecommendation(
            best = best,
            alternatives = ranked.drop(1).take(5),
            allCandidatesChronological = chronological,
            meta = meta
        )
    }
}
