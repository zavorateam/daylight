package com.example

import com.example.data.WorldCityCatalog
import com.example.domain.CityItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldCityCatalogFavoritesTest {

    @Test
    fun everyCuratedAndRuntimeCatalogCityIsNotFavoriteByDefault() {
        val moscow = WorldCityCatalog.manualCities.single { it.id == "moscow" }
        assertFalse("Moscow must not be pre-favorited", moscow.isFavorite)
        assertTrue(
            "Every curated city must start without a favorite flag",
            WorldCityCatalog.manualCities.none { it.isFavorite }
        )
        assertTrue(
            "Every runtime catalog city must start without a favorite flag",
            WorldCityCatalog.allCities.none { it.isFavorite }
        )
    }

    @Test
    fun fullCatalogKeepsCuratedOrderAndImportsAdditionalZonesWithoutFavorites() {
        val importedZone = "Pacific/Custom_Test_Atoll"
        val catalog = WorldCityCatalog.buildFullCatalog(
            availableZoneIds = arrayOf("Europe/Moscow", importedZone, "America/New_York"),
            defaultZoneId = importedZone
        )

        assertEquals(
            WorldCityCatalog.manualCities.map { it.id },
            catalog.take(WorldCityCatalog.manualCities.size).map { it.id }
        )
        assertNotNull(catalog.singleOrNull { it.zoneId == importedZone })
        assertTrue(catalog.none { it.isFavorite })
    }

    @Test
    fun searchStillMatchesLocalizedAndCanonicalCityNamesCountriesAndZones() {
        val localizedMoscow = CityItem(
            id = "moscow",
            city = "Москва",
            country = "Россия",
            zoneId = "Europe/Moscow",
            lat = 55.7558,
            lon = 37.6173
        )

        assertTrue(WorldCityCatalog.matchesSearch(localizedMoscow, "моск"))
        assertTrue(WorldCityCatalog.matchesSearch(localizedMoscow, "росс"))
        assertTrue(WorldCityCatalog.matchesSearch(localizedMoscow, "europe/moscow"))
        assertTrue(WorldCityCatalog.matchesSearch(localizedMoscow, "moscow"))
        assertTrue(WorldCityCatalog.matchesSearch(localizedMoscow, "russia"))
        assertFalse(WorldCityCatalog.matchesSearch(localizedMoscow, "tokyo"))
    }
}
