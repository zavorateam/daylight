package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.PrimaryKey
import com.example.domain.wake.DaylightBedConfig
import com.example.domain.wake.DaylightLocationConfig
import com.example.domain.wake.DaylightRoomConfig
import com.example.domain.wake.DaylightRoomDimensions
import com.example.domain.wake.DaylightWindowConfig
import com.example.domain.wake.ModelSleepSession
import com.example.domain.wake.WakeModelConfig
import java.util.TimeZone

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
    val bedDistanceFromWindowM: Double,
    @ColumnInfo(defaultValue = "0.0") val observerGroundElevationM: Double = 0.0,
    @ColumnInfo(defaultValue = "2.65") val floorToFloorM: Double = 2.65,
    @ColumnInfo(defaultValue = "17.5") val windowHeightAboveGroundM: Double = 17.5,
    @ColumnInfo(defaultValue = "0.0") val windowOffsetEastM: Double = 0.0,
    @ColumnInfo(defaultValue = "0.0") val windowOffsetNorthM: Double = 0.0,
    @ColumnInfo(defaultValue = "0.6") val reflectanceWalls: Double = 0.6,
    @ColumnInfo(defaultValue = "0.25") val reflectanceFloor: Double = 0.25,
    @ColumnInfo(defaultValue = "0.8") val reflectanceCeiling: Double = 0.8,
    @ColumnInfo(defaultValue = "0.6") val reflectanceWindowWall: Double = 0.6,
    @ColumnInfo(defaultValue = "1.0") val windowOpenAreaFraction: Double = 1.0,
    @ColumnInfo(defaultValue = "0.0") val bedLateralOffsetM: Double = 0.0,
    @ColumnInfo(defaultValue = "0.0") val bedRotationDeg: Double = 0.0,
    @ColumnInfo(defaultValue = "0.65") val headOffsetFromCenterM: Double = 0.65,
    @ColumnInfo(defaultValue = "1.0") val headEndSign: Double = 1.0,
    @ColumnInfo(defaultValue = "0.75") val eyeHeightAboveFloorM: Double = 0.75,
    val eyePlaneAzimuthDeg: Double? = null,
    @ColumnInfo(defaultValue = "90.0") val eyePlaneElevationDeg: Double = 90.0,
    @ColumnInfo(defaultValue = "16") val cieSkyType: Int = 16,
    @ColumnInfo(defaultValue = "0") val useLastActivityObservation: Boolean = false,
    @ColumnInfo(defaultValue = "0") val observerLocationConfirmed: Boolean = false
) {
    // UI-to-ViewModel handoff only. Room deliberately excludes this process-local
    // confirmation marker; it must never become a schema column or persisted flag.
    @Ignore
    var lastActivityOffsetExplicitlyConfirmed: Boolean = false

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
            floorIndex = floorIndex,
            observerGroundElevationM = observerGroundElevationM,
            floorToFloorM = floorToFloorM,
            windowHeightAboveGroundM = windowHeightAboveGroundM,
            windowOffsetEastM = windowOffsetEastM,
            windowOffsetNorthM = windowOffsetNorthM
        ),
        room = DaylightRoomDimensions(
            widthM = roomWidthM,
            depthM = roomDepthM,
            heightM = roomHeightM,
            reflectanceWalls = reflectanceWalls,
            reflectanceFloor = reflectanceFloor,
            reflectanceCeiling = reflectanceCeiling,
            reflectanceWindowWall = reflectanceWindowWall
        ),
        window = DaylightWindowConfig(
            azimuthDeg = windowAzimuthDeg,
            widthM = windowWidthM,
            heightM = windowHeightM,
            sillHeightM = windowSillHeightM,
            visibleTransmittance = windowTransmittance,
            openAreaFraction = windowOpenAreaFraction
        ),
        bed = DaylightBedConfig(
            distanceFromWindowM = bedDistanceFromWindowM,
            lateralOffsetM = bedLateralOffsetM,
            rotationDeg = bedRotationDeg,
            headOffsetFromCenterM = headOffsetFromCenterM,
            headEndSign = headEndSign,
            eyeHeightAboveFloorM = eyeHeightAboveFloorM,
            eyePlaneAzimuthDeg = eyePlaneAzimuthDeg,
            eyePlaneElevationDeg = eyePlaneElevationDeg
        ),
        cieSkyType = cieSkyType
    )

    companion object {
        fun createDefault(): WakeConfigEntity {
            val w = WakeModelConfig()
            val r = DaylightRoomConfig()
            return WakeConfigEntity(
                id = 1,
                timezone = TimeZone.getDefault().id,
                bedMinutesOfDay = 23 * 60,
                // A zero placeholder is not an observation; activation requires explicit confirmation.
                lastActivityOffsetMin = 0,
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
                addressLabel = "",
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
                bedDistanceFromWindowM = r.bed.distanceFromWindowM,
                observerGroundElevationM = r.location.observerGroundElevationM,
                floorToFloorM = r.location.floorToFloorM,
                windowHeightAboveGroundM = r.location.windowHeightAboveGroundM,
                windowOffsetEastM = r.location.windowOffsetEastM,
                windowOffsetNorthM = r.location.windowOffsetNorthM,
                reflectanceWalls = r.room.reflectanceWalls,
                reflectanceFloor = r.room.reflectanceFloor,
                reflectanceCeiling = r.room.reflectanceCeiling,
                reflectanceWindowWall = r.room.reflectanceWindowWall,
                windowOpenAreaFraction = r.window.openAreaFraction,
                bedLateralOffsetM = r.bed.lateralOffsetM,
                bedRotationDeg = r.bed.rotationDeg,
                headOffsetFromCenterM = r.bed.headOffsetFromCenterM,
                headEndSign = r.bed.headEndSign,
                eyeHeightAboveFloorM = r.bed.eyeHeightAboveFloorM,
                eyePlaneAzimuthDeg = r.bed.eyePlaneAzimuthDeg,
                eyePlaneElevationDeg = r.bed.eyePlaneElevationDeg,
                cieSkyType = r.cieSkyType,
                useLastActivityObservation = false
            )
        }
    }
}
