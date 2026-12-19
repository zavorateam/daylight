package com.example

import com.example.data.integrations.HomeAssistantIntegrationRepository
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
}
