package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.wake.DaylightBedConfig
import com.example.domain.wake.DaylightLocationConfig
import com.example.domain.wake.DaylightRoomConfig
import com.example.domain.wake.DaylightRoomDimensions
import com.example.domain.wake.DaylightWindowConfig
import com.example.domain.wake.ModelSleepSession
import com.example.domain.wake.WakeModelConfig

@Entity(tableName = "wake_sleep_sessions")
data class WakeSleepSessionEntity(
    @PrimaryKey val nightId: String,
    val bedEntryEpochMs: Long,
    val lastActivityEpochMs: Long?,
    val sleepOnsetEpochMs: Long?,
    val wakeEpochMs: Long?,
    val source: String
) {
    fun toDomain(): ModelSleepSession = ModelSleepSession(
        nightId = nightId,
        bedEntryEpochMs = bedEntryEpochMs,
        lastActivityEpochMs = lastActivityEpochMs,
        sleepOnsetEpochMs = sleepOnsetEpochMs,
        wakeEpochMs = wakeEpochMs,
        source = source
    )

    companion object {
        fun fromDomain(s: ModelSleepSession): WakeSleepSessionEntity = WakeSleepSessionEntity(
            nightId = s.nightId,
            bedEntryEpochMs = s.bedEntryEpochMs,
            lastActivityEpochMs = s.lastActivityEpochMs,
            sleepOnsetEpochMs = s.sleepOnsetEpochMs,
            wakeEpochMs = s.wakeEpochMs,
            source = s.source
        )
    }
}

@Entity(tableName = "wake_configs")
data class WakeConfigEntity(
    @PrimaryKey val id: Int = 1,
    val timezone: String,
    val bedMinutesOfDay: Int,
    val lastActivityOffsetMin: Int,
    val windowStartMinutesOfDay: Int,
    val windowEndMinutesOfDay: Int,
    val minSleepHours: Double,
    val targetSleepHours: Double,
    val minSleepProbability: Double,
    val tauWakeHours: Double,
    val tauSleepHours: Double,
    val latencyMeanMinutes: Double,
    val latencySdMinutes: Double,
    val simulationSamples: Int,
    val allowPopulationPriorAlignment: Boolean,
    val phaseOriginAtEpochMs: Long?,
    val phaseOriginSource: String,
    val useModelledRoomLight: Boolean,
    val addressLabel: String,
    val latitudeDeg: Double,
    val longitudeDeg: Double,
    val floorIndex: Int,
    val roomWidthM: Double,
    val roomDepthM: Double,
    val roomHeightM: Double,
    val windowAzimuthDeg: Double,
    val windowWidthM: Double,
    val windowHeightM: Double,
    val windowSillHeightM: Double,
    val windowTransmittance: Double,
    val bedDistanceFromWindowM: Double
) {
    fun toWakeModelConfig(base: WakeModelConfig = WakeModelConfig()): WakeModelConfig = base.copy(
        timezone = timezone,
        sleepOnset = base.sleepOnset.copy(
            latencyMeanMinutes = latencyMeanMinutes,
            latencySdMinutes = latencySdMinutes
        ),
        processS = base.processS.copy(
            tauWakeHours = tauWakeHours,
            tauSleepHours = tauSleepHours
        ),
        processC = base.processC.copy(
            phaseOriginAtEpochMs = phaseOriginAtEpochMs,
            phaseOriginSource = phaseOriginSource
        ),
        cycle = base.cycle.copy(
            allowPopulationPriorAlignment = allowPopulationPriorAlignment
        ),
        alarm = base.alarm.copy(
            minimumSleepHours = minSleepHours,
            targetSleepHours = targetSleepHours,
            minimumSleepProbability = minSleepProbability
        ),
        simulation = base.simulation.copy(
            samples = simulationSamples
        )
    )

    fun toDaylightRoomConfig(): DaylightRoomConfig = DaylightRoomConfig(
        location = DaylightLocationConfig(
            address = addressLabel,
            latitudeDeg = latitudeDeg,
            longitudeDeg = longitudeDeg,
            timezone = timezone,
            floorIndex = floorIndex
        ),
        room = DaylightRoomDimensions(
            widthM = roomWidthM,
            depthM = roomDepthM,
            heightM = roomHeightM
        ),
        window = DaylightWindowConfig(
            azimuthDeg = windowAzimuthDeg,
            widthM = windowWidthM,
            heightM = windowHeightM,
            sillHeightM = windowSillHeightM,
            visibleTransmittance = windowTransmittance
        ),
        bed = DaylightBedConfig(
            distanceFromWindowM = bedDistanceFromWindowM
        )
    )

    companion object {
        fun createDefault(): WakeConfigEntity {
            val w = WakeModelConfig()
            val r = DaylightRoomConfig()
            return WakeConfigEntity(
                id = 1,
                timezone = w.timezone,
                bedMinutesOfDay = 23 * 60,
                lastActivityOffsetMin = 8,
                windowStartMinutesOfDay = 7 * 60 + 30,
                windowEndMinutesOfDay = 8 * 60 + 30,
                minSleepHours = w.alarm.minimumSleepHours,
                targetSleepHours = w.alarm.targetSleepHours,
                minSleepProbability = w.alarm.minimumSleepProbability,
                tauWakeHours = w.processS.tauWakeHours,
                tauSleepHours = w.processS.tauSleepHours,
                latencyMeanMinutes = w.sleepOnset.latencyMeanMinutes,
                latencySdMinutes = w.sleepOnset.latencySdMinutes,
                simulationSamples = w.simulation.samples,
                allowPopulationPriorAlignment = w.cycle.allowPopulationPriorAlignment,
                phaseOriginAtEpochMs = w.processC.phaseOriginAtEpochMs,
                phaseOriginSource = w.processC.phaseOriginSource,
                useModelledRoomLight = false,
                addressLabel = r.location.address,
                latitudeDeg = r.location.latitudeDeg,
                longitudeDeg = r.location.longitudeDeg,
                floorIndex = r.location.floorIndex,
                roomWidthM = r.room.widthM,
                roomDepthM = r.room.depthM,
                roomHeightM = r.room.heightM,
                windowAzimuthDeg = r.window.azimuthDeg,
                windowWidthM = r.window.widthM,
                windowHeightM = r.window.heightM,
                windowSillHeightM = r.window.sillHeightM,
                windowTransmittance = r.window.visibleTransmittance,
                bedDistanceFromWindowM = r.bed.distanceFromWindowM
            )
        }
    }
}
