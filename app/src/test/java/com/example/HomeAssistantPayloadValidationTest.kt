package com.example

import com.example.data.integrations.HomeAssistantIntegrationRepository
import com.example.data.integrations.HaSleepSignalCatalog
import com.example.data.integrations.HaSleepSignalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeAssistantPayloadValidationTest {

    @Test
    fun validEmptyArrayIsAnEmptyInventory() {
        assertEquals(emptyList<com.example.data.integrations.HomeAssistantEntitySummary>(),
            HomeAssistantIntegrationRepository.parseEntitiesJson("[]"))
    }

    @Test
    fun blankOrMalformedPayloadIsNotAnEmptyInventory() {
        assertThrows(IllegalArgumentException::class.java) {
            HomeAssistantIntegrationRepository.parseEntitiesJson("")
        }
        assertThrows(org.json.JSONException::class.java) {
            HomeAssistantIntegrationRepository.parseEntitiesJson("not-json")
        }
    }

    @Test
    fun malformedEntriesAreRejectedInsteadOfSilentlySkipped() {
        assertThrows(IllegalArgumentException::class.java) {
            HomeAssistantIntegrationRepository.parseEntitiesJson("[null]")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HomeAssistantIntegrationRepository.parseEntitiesJson("[{\"entity_id\":\"sensor.sleep\"}]")
        }
        assertThrows(IllegalArgumentException::class.java) {
            HomeAssistantIntegrationRepository.parseEntitiesJson("[{\"entity_id\":\"not-an-entity\",\"state\":\"on\"}]")
        }
    }

    @Test
    fun parsedPaddedConfidenceUnitsNormalizeAndIlluminanceMetadataIsRejected() {
        val entities = HomeAssistantIntegrationRepository.parseEntitiesJson(
            """[
              {"entity_id":"sensor.sleep_confidence","state":"87.5","attributes":{"friendly_name":"Sleep confidence","unit_of_measurement":" % ","confidence_scale":" percentage "}},
              {"entity_id":"sensor.sleep_stage","state":"REM","attributes":{"friendly_name":"Sleep stage","sleep_stage":"REM","segment":"lux"}},
              {"entity_id":"sensor.sleep_segment","state":"1","attributes":{"friendly_name":"Sleep segment","sleep_segment":"1","stage":"illuminance"}}
            ]""".trimIndent()
        )

        val confidence = entities.single { it.entityId == "sensor.sleep_confidence" }
        assertEquals(0.875, confidence.normalizedConfidenceOrNull!!, 0.000001)
        assertEquals(HaSleepSignalKind.CONFIDENCE, HaSleepSignalCatalog.classify(confidence))
        assertEquals(null, HaSleepSignalCatalog.classify(entities.single { it.entityId == "sensor.sleep_stage" }))
        assertEquals(null, HaSleepSignalCatalog.classify(entities.single { it.entityId == "sensor.sleep_segment" }))
    }
}
