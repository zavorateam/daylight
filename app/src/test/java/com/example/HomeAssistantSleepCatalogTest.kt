package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.integrations.HaSleepSignalCatalog
import com.example.data.integrations.HaSleepSignalKind
import com.example.data.integrations.HomeAssistantBindings
import com.example.data.integrations.HomeAssistantBindingsStore
import com.example.data.integrations.HomeAssistantEntitySummary
import com.example.data.integrations.HomeAssistantIntegrationRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeAssistantSleepCatalogTest {

    @Test
    fun parsesSafeSleepMetadataAndPreservesRawState() {
        val entities = HomeAssistantIntegrationRepository.parseEntitiesJson(
            """[
              {"entity_id":"sensor.rmx3710_sleep_confidence","state":"87.5","last_changed":"2026-12-19T10:00:00Z","attributes":{"friendly_name":"RMX3710 Sleep confidence","unit_of_measurement":"%","device_class":"","state_class":"measurement","confidence":87.5,"confidence_scale":"percent","sleep_stage":"REM"}},
              {"entity_id":"sensor.rmx3710_sleep_duration","state":"432","attributes":{"friendly_name":"RMX3710 Sleep duration","unit_of_measurement":"min","device_class":"duration","state_class":"total_increasing"}},
              {"entity_id":"sensor.rmx3710_sleep_segment","state":"259200000.0","attributes":{"friendly_name":"RMX3710 Sleep segment","unit_of_measurement":"ms","state_class":"measurement"}}
            ]""".trimIndent()
        )

        val confidence = entities.single { it.entityId == "sensor.rmx3710_sleep_confidence" }
        assertEquals("87.5", confidence.state)
        assertEquals("measurement", confidence.stateClass)
        assertEquals(87.5, confidence.confidenceValue!!, 0.0)
        assertEquals("percent", confidence.confidenceScale)
        assertEquals(0.875, confidence.normalizedConfidenceOrNull!!, 0.000001)
        assertEquals("2026-12-19T10:00:00Z", confidence.lastChanged)

        val duration = entities.single { it.entityId == "sensor.rmx3710_sleep_duration" }
        assertEquals(25_920.0, duration.durationSecondsOrNull!!, 0.0)
        assertEquals(HaSleepSignalKind.CONFIDENCE, HaSleepSignalCatalog.classify(confidence))
        assertEquals(HaSleepSignalKind.DURATION, HaSleepSignalCatalog.classify(duration))
        assertEquals(HaSleepSignalKind.SEGMENT, HaSleepSignalCatalog.classify(entities.single { it.entityId.endsWith("sleep_segment") }))
        assertEquals(
            HaSleepSignalKind.DURATION,
            HaSleepSignalCatalog.classify(
                HomeAssistantEntitySummary(
                    entityId = "sensor.rmx3771_sleep_duration",
                    friendlyName = "RMX3771 Sleep duration",
                    domain = "sensor",
                    state = "unknown",
                    unit = "min",
                    deviceClass = "duration"
                )
            )
        )
    }

    @Test
    fun rejectsSemanticCollisionsAndInvalidUnits() {
        fun entity(
            id: String,
            name: String,
            state: String,
            unit: String? = null,
            deviceClass: String? = null,
            confidenceScale: String? = null,
            stageValue: String? = null,
            segmentValue: String? = null,
            confidenceValue: Double? = null
        ) = HomeAssistantEntitySummary(
            entityId = id,
            friendlyName = name,
            domain = id.substringBefore('.'),
            state = state,
            unit = unit,
            deviceClass = deviceClass,
            confidenceScale = confidenceScale,
            stageValue = stageValue,
            segmentValue = segmentValue,
            confidenceValue = confidenceValue
        )

        assertNull(HaSleepSignalCatalog.classify(entity("sensor.rmx3710_sleep_confidence", "RMX Sleep confidence", "87", unit = "°C")))
        assertNull(HaSleepSignalCatalog.classify(entity("sensor.rmx3710_sleep_duration", "RMX Sleep duration", "8", unit = "km")))
        assertNull(HaSleepSignalCatalog.classify(entity("sensor.rmx3710_sleep_confidence", "RMX Sleep confidence", "2", confidenceScale = "0-1")))
        assertNull(HaSleepSignalCatalog.classify(entity("sensor.bedroom_temperature", "Bedroom temperature", "21", unit = "°C", deviceClass = "temperature")))
        assertNull(HaSleepSignalCatalog.classify(entity("binary_sensor.bedroom_motion", "Bedroom motion", "on", deviceClass = "motion")))
        assertEquals(
            HaSleepSignalKind.CONFIDENCE,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_stage_confidence", "Sleep stage confidence", "0.9", confidenceScale = "ratio"))
        )
        val percentageUnit = entity(
            "sensor.sleep_confidence",
            "Sleep confidence",
            "87",
            unit = " percentage "
        )
        assertEquals(0.87, percentageUnit.normalizedConfidenceOrNull!!, 0.000001)
        assertEquals(HaSleepSignalKind.CONFIDENCE, HaSleepSignalCatalog.classify(percentageUnit))
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.sleep_confidence", "Sleep confidence", "50", unit = "lux")
            )
        )
        val paddedScale = entity(
            "sensor.sleep_confidence",
            "Sleep confidence",
            "87",
            confidenceScale = " percent "
        )
        assertEquals(0.87, paddedScale.normalizedConfidenceOrNull!!, 0.000001)
        assertEquals(
            HaSleepSignalKind.STAGE,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_stage", "Sleep stage", "REM", stageValue = "REM"))
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.sleep_stage", "Sleep stage", "REM", stageValue = "temperature")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.sleep_stage", "Sleep stage", "light", unit = "lux", stageValue = "light")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.sleep_segment", "Sleep segment", "1", unit = "lx", segmentValue = "1")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("binary_sensor.bedroom_occupancy", "Bedroom occupancy", "on", deviceClass = "occupancy")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.exercise_onset", "Exercise onset", "2026-12-19T22:15:00Z")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.wake_alarm_time", "Wake alarm time", "2026-12-20T07:00:00Z")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.heart_rate", "Heart rate", "58", unit = "bpm")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.spo2", "SpO2", "97", unit = "%")
            )
        )
        assertNull(
            HaSleepSignalCatalog.classify(
                entity("sensor.respiratory_rate", "Respiratory rate", "14", unit = "breaths/min")
            )
        )
        assertEquals(
            HaSleepSignalKind.SLEEP_STATE_OCCUPANCY,
            HaSleepSignalCatalog.classify(entity("binary_sensor.bed_occupancy", "Bed occupancy", "on", deviceClass = "occupancy"))
        )
        assertEquals(
            HaSleepSignalKind.SLEEP_STATE_OCCUPANCY,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_state", "Sleep state", "asleep"))
        )
        assertEquals(
            HaSleepSignalKind.ONSET,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_onset", "Sleep onset", "2026-12-19T22:15:00Z"))
        )
        assertEquals(
            HaSleepSignalKind.WAKE_TIME,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_wake_time", "Sleep wake time", "2026-12-20T07:00:00Z"))
        )
        assertEquals(
            HaSleepSignalKind.HEART_RATE,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_heart_rate", "Sleep heart rate", "58", unit = "bpm"))
        )
        assertEquals(
            HaSleepSignalKind.SPO2,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_spo2", "Sleep SpO2", "97", unit = "%"))
        )
        assertEquals(
            HaSleepSignalKind.RESPIRATORY_RATE,
            HaSleepSignalCatalog.classify(entity("sensor.sleep_respiratory_rate", "Sleep respiratory rate", "14", unit = "breaths/min"))
        )
    }

    @Test
    fun typedBindingsSupportMultipleSignalsExplicitClearAndLegacyMigration() {
        val entities = listOf(
            HomeAssistantEntitySummary(
                entityId = "sensor.rmx3710_sleep_duration",
                friendlyName = "RMX3710 Sleep duration",
                domain = "sensor",
                state = "432",
                unit = "min",
                deviceClass = "duration"
            ),
            HomeAssistantEntitySummary(
                entityId = "sensor.rmx3710_sleep_confidence",
                friendlyName = "RMX3710 Sleep confidence",
                domain = "sensor",
                state = "87.5",
                unit = "%"
            )
        )
        val legacy = HomeAssistantBindings(sleepSensorEntityId = "sensor.rmx3710_sleep_duration")
        val migrated = legacy.migrateLegacySleepBinding(entities)
        assertNull(migrated.sleepSensorEntityId)
        assertEquals("sensor.rmx3710_sleep_duration", migrated.get(HaSleepSignalKind.DURATION))
        assertEquals("sensor.rmx3710_sleep_duration", migrated.get(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR))

        val multi = migrated.withSleepSignal(HaSleepSignalKind.CONFIDENCE, "sensor.rmx3710_sleep_confidence")
            .addSleepSignal(HaSleepSignalKind.DURATION, "sensor.other_sleep_duration")
        assertEquals(2, multi.sleepSignalEntityIds.size)
        assertEquals(setOf("sensor.rmx3710_sleep_duration", "sensor.other_sleep_duration"), multi.getAll(HaSleepSignalKind.DURATION))
        val cleared = multi.withSleepSignal(HaSleepSignalKind.DURATION, null)
        assertNull(cleared.get(HaSleepSignalKind.DURATION))
        assertEquals("sensor.rmx3710_sleep_confidence", cleared.get(HaSleepSignalKind.CONFIDENCE))
        assertFalse(cleared.sleepSignalEntityIds.containsKey(HaSleepSignalKind.DURATION))
        val fullyCleared = cleared.withRole(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR, null)
        assertNull(fullyCleared.get(com.example.data.integrations.HaEntityRole.SLEEP_SENSOR))
        assertTrue(fullyCleared.sleepSignalEntityIds.isEmpty())
    }

    @Test
    fun sharedPreferencesRoundTripsTypedSignalsAndLegacySlot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("daylight_ha_bindings", Context.MODE_PRIVATE).edit().clear().apply()
        val store = HomeAssistantBindingsStore(context)
        val bindings = HomeAssistantBindings(sleepSensorEntityId = "sensor.legacy_sleep")
            .withSleepSignal(HaSleepSignalKind.CONFIDENCE, "sensor.rmx3710_sleep_confidence")
            .withSleepSignal(HaSleepSignalKind.DURATION, "sensor.rmx3710_sleep_duration")
            .addSleepSignal(HaSleepSignalKind.DURATION, "sensor.other_sleep_duration")
        store.save(bindings)
        val loaded = store.load()
        assertEquals("sensor.legacy_sleep", loaded.sleepSensorEntityId)
        assertEquals("sensor.rmx3710_sleep_confidence", loaded.get(HaSleepSignalKind.CONFIDENCE))
        assertEquals("sensor.rmx3710_sleep_duration", loaded.get(HaSleepSignalKind.DURATION))
        assertEquals(setOf("sensor.rmx3710_sleep_duration", "sensor.other_sleep_duration"), loaded.getAll(HaSleepSignalKind.DURATION))
    }
}
