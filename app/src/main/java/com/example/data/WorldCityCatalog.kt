package com.example.data

import android.content.Context
import android.icu.text.TimeZoneNames
import android.icu.util.ULocale
import android.os.Build
import androidx.annotation.StringRes
import com.example.R
import com.example.domain.CityItem
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Global timezone catalog combining:
 * 1. Curated cities covering all continents, all 11 Russian zones, and every UTC offset
 *    from UTC-12 to UTC+14 (including :30 and :45 offsets) with localized city & country names.
 * 2. Automatic runtime import of canonical system IANA timezones from [TimeZone.getAvailableIDs]
 *    and guaranteed recognition of [TimeZone.getDefault].
 */
object WorldCityCatalog {

    val manualCities: List<CityItem> = listOf(
        // Russia (all 11 time zones)
        CityItem("kaliningrad", "Kaliningrad", "Russia", "Europe/Kaliningrad", 54.7104, 20.4522),
        CityItem("moscow", "Moscow", "Russia", "Europe/Moscow", 55.7558, 37.6173, isFavorite = true),
        CityItem("st-petersburg", "Saint Petersburg", "Russia", "Europe/Moscow", 59.9343, 30.3351),
        CityItem("samara", "Samara", "Russia", "Europe/Samara", 53.1959, 50.1002),
        CityItem("yekaterinburg", "Yekaterinburg", "Russia", "Asia/Yekaterinburg", 56.8389, 60.6057),
        CityItem("omsk", "Omsk", "Russia", "Asia/Omsk", 54.9885, 73.3242),
        CityItem("novosibirsk", "Novosibirsk", "Russia", "Asia/Novosibirsk", 55.0084, 82.9357),
        CityItem("krasnoyarsk", "Krasnoyarsk", "Russia", "Asia/Krasnoyarsk", 56.0153, 92.8932),
        CityItem("irkutsk", "Irkutsk", "Russia", "Asia/Irkutsk", 52.2870, 104.3050),
        CityItem("yakutsk", "Yakutsk", "Russia", "Asia/Yakutsk", 62.0355, 129.6755),
        CityItem("vladivostok", "Vladivostok", "Russia", "Asia/Vladivostok", 43.1155, 131.8855),
        CityItem("magadan", "Magadan", "Russia", "Asia/Magadan", 59.5612, 150.8301),
        CityItem("kamchatka", "Petropavlovsk-Kamchatsky", "Russia", "Asia/Kamchatka", 53.0245, 158.6435),

        // Europe & Atlantic
        CityItem("reykjavik", "Reykjavik", "Iceland", "Atlantic/Reykjavik", 64.1466, -21.9426),
        CityItem("azores", "Ponta Delgada", "Azores", "Atlantic/Azores", 37.7412, -25.6756),
        CityItem("lisbon", "Lisbon", "Portugal", "Europe/Lisbon", 38.7223, -9.1393),
        CityItem("london", "London", "United Kingdom", "Europe/London", 51.5072, -0.1276),
        CityItem("dublin", "Dublin", "Ireland", "Europe/Dublin", 53.3498, -6.2603),
        CityItem("madrid", "Madrid", "Spain", "Europe/Madrid", 40.4168, -3.7038),
        CityItem("paris", "Paris", "France", "Europe/Paris", 48.8566, 2.3522),
        CityItem("amsterdam", "Amsterdam", "Netherlands", "Europe/Amsterdam", 52.3676, 4.9041),
        CityItem("brussels", "Brussels", "Belgium", "Europe/Brussels", 50.8503, 4.3517),
        CityItem("berlin", "Berlin", "Germany", "Europe/Berlin", 52.5200, 13.4050),
        CityItem("zurich", "Zurich", "Switzerland", "Europe/Zurich", 47.3769, 8.5417),
        CityItem("rome", "Rome", "Italy", "Europe/Rome", 41.9028, 12.4964),
        CityItem("vienna", "Vienna", "Austria", "Europe/Vienna", 48.2082, 16.3738),
        CityItem("prague", "Prague", "Czechia", "Europe/Prague", 50.0755, 14.4378),
        CityItem("warsaw", "Warsaw", "Poland", "Europe/Warsaw", 52.2297, 21.0122),
        CityItem("stockholm", "Stockholm", "Sweden", "Europe/Stockholm", 59.3293, 18.0686),
        CityItem("oslo", "Oslo", "Norway", "Europe/Oslo", 59.9139, 10.7522),
        CityItem("copenhagen", "Copenhagen", "Denmark", "Europe/Copenhagen", 55.6761, 12.5683),
        CityItem("helsinki", "Helsinki", "Finland", "Europe/Helsinki", 60.1699, 24.9384),
        CityItem("athens", "Athens", "Greece", "Europe/Athens", 37.9838, 23.7275),
        CityItem("kyiv", "Kyiv", "Ukraine", "Europe/Kyiv", 50.4501, 30.5234),
        CityItem("minsk", "Minsk", "Belarus", "Europe/Minsk", 53.9006, 27.5590),
        CityItem("istanbul", "Istanbul", "Turkey", "Europe/Istanbul", 41.0082, 28.9784),
        CityItem("belgrade", "Belgrade", "Serbia", "Europe/Belgrade", 44.7866, 20.4489),
        CityItem("bucharest", "Bucharest", "Romania", "Europe/Bucharest", 44.4268, 26.1025),
        CityItem("sofia", "Sofia", "Bulgaria", "Europe/Sofia", 42.6977, 23.3219),
        CityItem("chisinau", "Chisinau", "Moldova", "Europe/Chisinau", 47.0105, 28.8638),

        // Middle East, Caucasus & Central Asia
        CityItem("tbilisi", "Tbilisi", "Georgia", "Asia/Tbilisi", 41.7151, 44.8271),
        CityItem("yerevan", "Yerevan", "Armenia", "Asia/Yerevan", 40.1792, 44.4991),
        CityItem("baku", "Baku", "Azerbaijan", "Asia/Baku", 40.4093, 49.8671),
        CityItem("jerusalem", "Jerusalem", "Israel", "Asia/Jerusalem", 31.7683, 35.2137),
        CityItem("riyadh", "Riyadh", "Saudi Arabia", "Asia/Riyadh", 24.7136, 46.6753),
        CityItem("doha", "Doha", "Qatar", "Asia/Qatar", 25.2854, 51.5310),
        CityItem("dubai", "Dubai", "United Arab Emirates", "Asia/Dubai", 25.2048, 55.2708),
        CityItem("tehran", "Tehran", "Iran", "Asia/Tehran", 35.6892, 51.3890),
        CityItem("kabul", "Kabul", "Afghanistan", "Asia/Kabul", 34.5553, 69.2075),
        CityItem("tashkent", "Tashkent", "Uzbekistan", "Asia/Tashkent", 41.2995, 69.2401),
        CityItem("almaty", "Almaty", "Kazakhstan", "Asia/Almaty", 43.2220, 76.8512),
        CityItem("bishkek", "Bishkek", "Kyrgyzstan", "Asia/Bishkek", 42.8746, 74.5698),
        CityItem("dushanbe", "Dushanbe", "Tajikistan", "Asia/Dushanbe", 38.5598, 68.7870),

        // South, East & Southeast Asia
        CityItem("karachi", "Karachi", "Pakistan", "Asia/Karachi", 24.8607, 67.0011),
        CityItem("delhi", "New Delhi", "India", "Asia/Kolkata", 28.6139, 77.2090),
        CityItem("mumbai", "Mumbai", "India", "Asia/Kolkata", 19.0760, 72.8777),
        CityItem("colombo", "Colombo", "Sri Lanka", "Asia/Colombo", 6.9271, 79.8612),
        CityItem("kathmandu", "Kathmandu", "Nepal", "Asia/Kathmandu", 27.7172, 85.3240),
        CityItem("dhaka", "Dhaka", "Bangladesh", "Asia/Dhaka", 23.8103, 90.4125),
        CityItem("yangon", "Yangon", "Myanmar", "Asia/Yangon", 16.8409, 96.1735),
        CityItem("bangkok", "Bangkok", "Thailand", "Asia/Bangkok", 13.7563, 100.5018),
        CityItem("hanoi", "Hanoi", "Vietnam", "Asia/Ho_Chi_Minh", 21.0278, 105.8342),
        CityItem("jakarta", "Jakarta", "Indonesia", "Asia/Jakarta", -6.2088, 106.8456),
        CityItem("kuala-lumpur", "Kuala Lumpur", "Malaysia", "Asia/Kuala_Lumpur", 3.1390, 101.6869),
        CityItem("singapore", "Singapore", "Singapore", "Asia/Singapore", 1.3521, 103.8198),
        CityItem("beijing", "Beijing", "China", "Asia/Shanghai", 39.9042, 116.4074),
        CityItem("shanghai", "Shanghai", "China", "Asia/Shanghai", 31.2304, 121.4737),
        CityItem("hong-kong", "Hong Kong", "China", "Asia/Hong_Kong", 22.3193, 114.1694),
        CityItem("taipei", "Taipei", "Taiwan", "Asia/Taipei", 25.0330, 121.5654),
        CityItem("manila", "Manila", "Philippines", "Asia/Manila", 14.5995, 120.9842),
        CityItem("makassar", "Makassar", "Indonesia", "Asia/Makassar", -5.1477, 119.4327),
        CityItem("jayapura", "Jayapura", "Indonesia", "Asia/Jayapura", -2.5916, 140.6690),
        CityItem("seoul", "Seoul", "South Korea", "Asia/Seoul", 37.5665, 126.9780),
        CityItem("tokyo", "Tokyo", "Japan", "Asia/Tokyo", 35.6762, 139.6503),
        CityItem("ulaanbaatar", "Ulaanbaatar", "Mongolia", "Asia/Ulaanbaatar", 47.8864, 106.9057),

        // Africa
        CityItem("casablanca", "Casablanca", "Morocco", "Africa/Casablanca", 33.5731, -7.5898),
        CityItem("lagos", "Lagos", "Nigeria", "Africa/Lagos", 6.5244, 3.3792),
        CityItem("cairo", "Cairo", "Egypt", "Africa/Cairo", 30.0444, 31.2357),
        CityItem("nairobi", "Nairobi", "Kenya", "Africa/Nairobi", -1.2921, 36.8219),
        CityItem("addis-ababa", "Addis Ababa", "Ethiopia", "Africa/Addis_Ababa", 9.0054, 38.7636),
        CityItem("johannesburg", "Johannesburg", "South Africa", "Africa/Johannesburg", -26.2041, 28.0473),
        CityItem("cape-town", "Cape Town", "South Africa", "Africa/Johannesburg", -33.9249, 18.4241),
        CityItem("accra", "Accra", "Ghana", "Africa/Accra", 5.6037, -0.1870),
        CityItem("cape-verde", "Praia", "Cape Verde", "Atlantic/Cape_Verde", 14.9330, -23.5133),

        // Australia & Pacific (all unique offsets up to UTC+14)
        CityItem("perth", "Perth", "Australia", "Australia/Perth", -31.9505, 115.8605),
        CityItem("eucla", "Eucla", "Australia", "Australia/Eucla", -31.6780, 128.8825),
        CityItem("darwin", "Darwin", "Australia", "Australia/Darwin", -12.4634, 130.8456),
        CityItem("adelaide", "Adelaide", "Australia", "Australia/Adelaide", -34.9285, 138.6007),
        CityItem("brisbane", "Brisbane", "Australia", "Australia/Brisbane", -27.4698, 153.0251),
        CityItem("sydney", "Sydney", "Australia", "Australia/Sydney", -33.8688, 151.2093),
        CityItem("lord-howe", "Lord Howe Island", "Australia", "Australia/Lord_Howe", -31.5553, 159.0821),
        CityItem("guam", "Hagatna", "Guam", "Pacific/Guam", 13.4757, 144.7489),
        CityItem("noumea", "Noumea", "New Caledonia", "Pacific/Noumea", -22.2758, 166.4580),
        CityItem("auckland", "Auckland", "New Zealand", "Pacific/Auckland", -36.8509, 174.7645),
        CityItem("fiji", "Suva", "Fiji", "Pacific/Fiji", -18.1416, 178.4419),
        CityItem("chatham", "Chatham Islands", "New Zealand", "Pacific/Chatham", -43.9535, -176.5597),
        CityItem("apia", "Apia", "Samoa", "Pacific/Apia", -13.8507, -171.7514),
        CityItem("kiritimati", "Kiritimati", "Kiribati", "Pacific/Kiritimati", 1.8721, -157.4278),
        CityItem("honolulu", "Honolulu", "United States", "Pacific/Honolulu", 21.3069, -157.8583),
        CityItem("pago-pago", "Pago Pago", "American Samoa", "Pacific/Pago_Pago", -14.2756, -170.7020),
        CityItem("niue", "Alofi", "Niue", "Pacific/Niue", -19.0554, -169.9187),
        CityItem("baker", "Baker Island (UTC-12)", "Pacific", "Etc/GMT+12", 0.1936, -176.4769),
        CityItem("utc", "UTC", "Coordinated Universal Time", "UTC", 51.4769, 0.0),

        // North & Central America
        CityItem("anchorage", "Anchorage", "United States", "America/Anchorage", 61.2181, -149.9003),
        CityItem("adak", "Adak", "United States", "America/Adak", 51.8800, -176.6581),
        CityItem("vancouver", "Vancouver", "Canada", "America/Vancouver", 49.2827, -123.1207),
        CityItem("los-angeles", "Los Angeles", "United States", "America/Los_Angeles", 34.0522, -118.2437),
        CityItem("san-francisco", "San Francisco", "United States", "America/Los_Angeles", 37.7749, -122.4194),
        CityItem("denver", "Denver", "United States", "America/Denver", 39.7392, -104.9903),
        CityItem("phoenix", "Phoenix", "United States", "America/Phoenix", 33.4484, -112.0740),
        CityItem("mexico-city", "Mexico City", "Mexico", "America/Mexico_City", 19.4326, -99.1332),
        CityItem("chicago", "Chicago", "United States", "America/Chicago", 41.8781, -87.6298),
        CityItem("new-york", "New York", "United States", "America/New_York", 40.7128, -74.0060),
        CityItem("toronto", "Toronto", "Canada", "America/Toronto", 43.6532, -79.3832),
        CityItem("miami", "Miami", "United States", "America/New_York", 25.7617, -80.1918),
        CityItem("havana", "Havana", "Cuba", "America/Havana", 23.1136, -82.3666),
        CityItem("panama", "Panama City", "Panama", "America/Panama", 8.9824, -79.5199),
        CityItem("halifax", "Halifax", "Canada", "America/Halifax", 44.6488, -63.5752),
        CityItem("st-johns", "St. John's", "Canada", "America/St_Johns", 47.5615, -52.7126),
        CityItem("nuuk", "Nuuk", "Greenland", "America/Nuuk", 64.1814, -51.6941),
        CityItem("noronha", "Fernando de Noronha", "Brazil", "America/Noronha", -3.8549, -32.4233),

        // South America
        CityItem("bogota", "Bogota", "Colombia", "America/Bogota", 4.7110, -74.0721),
        CityItem("lima", "Lima", "Peru", "America/Lima", -12.0464, -77.0428),
        CityItem("caracas", "Caracas", "Venezuela", "America/Caracas", 10.4806, -66.9036),
        CityItem("santiago", "Santiago", "Chile", "America/Santiago", -33.4489, -70.6693),
        CityItem("buenos-aires", "Buenos Aires", "Argentina", "America/Argentina/Buenos_Aires", -34.6037, -58.3816),
        CityItem("sao-paulo", "Sao Paulo", "Brazil", "America/Sao_Paulo", -23.5505, -46.6333),
        CityItem("rio", "Rio de Janeiro", "Brazil", "America/Sao_Paulo", -22.9068, -43.1729),
        CityItem("montevideo", "Montevideo", "Uruguay", "America/Montevideo", -34.9011, -56.1645),
        CityItem("la-paz", "La Paz", "Bolivia", "America/La_Paz", -16.4897, -68.1193),
        CityItem("manaus", "Manaus", "Brazil", "America/Manaus", -3.1190, -60.0217)
    )

    private val manualCityById: Map<String, CityItem> = manualCities.associateBy { it.id }

    private val cityNameResById: Map<String, Int> = mapOf(
        "kaliningrad" to R.string.city_kaliningrad,
        "moscow" to R.string.city_moscow,
        "st-petersburg" to R.string.city_st_petersburg,
        "samara" to R.string.city_samara,
        "yekaterinburg" to R.string.city_yekaterinburg,
        "omsk" to R.string.city_omsk,
        "novosibirsk" to R.string.city_novosibirsk,
        "krasnoyarsk" to R.string.city_krasnoyarsk,
        "irkutsk" to R.string.city_irkutsk,
        "yakutsk" to R.string.city_yakutsk,
        "vladivostok" to R.string.city_vladivostok,
        "magadan" to R.string.city_magadan,
        "kamchatka" to R.string.city_kamchatka,
        "reykjavik" to R.string.city_reykjavik,
        "azores" to R.string.city_azores,
        "lisbon" to R.string.city_lisbon,
        "london" to R.string.city_london,
        "dublin" to R.string.city_dublin,
        "madrid" to R.string.city_madrid,
        "paris" to R.string.city_paris,
        "amsterdam" to R.string.city_amsterdam,
        "brussels" to R.string.city_brussels,
        "berlin" to R.string.city_berlin,
        "zurich" to R.string.city_zurich,
        "rome" to R.string.city_rome,
        "vienna" to R.string.city_vienna,
        "prague" to R.string.city_prague,
        "warsaw" to R.string.city_warsaw,
        "stockholm" to R.string.city_stockholm,
        "oslo" to R.string.city_oslo,
        "copenhagen" to R.string.city_copenhagen,
        "helsinki" to R.string.city_helsinki,
        "athens" to R.string.city_athens,
        "kyiv" to R.string.city_kyiv,
        "minsk" to R.string.city_minsk,
        "istanbul" to R.string.city_istanbul,
        "belgrade" to R.string.city_belgrade,
        "bucharest" to R.string.city_bucharest,
        "sofia" to R.string.city_sofia,
        "chisinau" to R.string.city_chisinau,
        "tbilisi" to R.string.city_tbilisi,
        "yerevan" to R.string.city_yerevan,
        "baku" to R.string.city_baku,
        "jerusalem" to R.string.city_jerusalem,
        "riyadh" to R.string.city_riyadh,
        "doha" to R.string.city_doha,
        "dubai" to R.string.city_dubai,
        "tehran" to R.string.city_tehran,
        "kabul" to R.string.city_kabul,
        "tashkent" to R.string.city_tashkent,
        "almaty" to R.string.city_almaty,
        "bishkek" to R.string.city_bishkek,
        "dushanbe" to R.string.city_dushanbe,
        "karachi" to R.string.city_karachi,
        "delhi" to R.string.city_delhi,
        "mumbai" to R.string.city_mumbai,
        "colombo" to R.string.city_colombo,
        "kathmandu" to R.string.city_kathmandu,
        "dhaka" to R.string.city_dhaka,
        "yangon" to R.string.city_yangon,
        "bangkok" to R.string.city_bangkok,
        "hanoi" to R.string.city_hanoi,
        "jakarta" to R.string.city_jakarta,
        "kuala-lumpur" to R.string.city_kuala_lumpur,
        "singapore" to R.string.city_singapore,
        "beijing" to R.string.city_beijing,
        "shanghai" to R.string.city_shanghai,
        "hong-kong" to R.string.city_hong_kong,
        "taipei" to R.string.city_taipei,
        "manila" to R.string.city_manila,
        "makassar" to R.string.city_makassar,
        "jayapura" to R.string.city_jayapura,
        "seoul" to R.string.city_seoul,
        "tokyo" to R.string.city_tokyo,
        "ulaanbaatar" to R.string.city_ulaanbaatar,
        "casablanca" to R.string.city_casablanca,
        "lagos" to R.string.city_lagos,
        "cairo" to R.string.city_cairo,
        "nairobi" to R.string.city_nairobi,
        "addis-ababa" to R.string.city_addis_ababa,
        "johannesburg" to R.string.city_johannesburg,
        "cape-town" to R.string.city_cape_town,
        "accra" to R.string.city_accra,
        "cape-verde" to R.string.city_cape_verde,
        "perth" to R.string.city_perth,
        "eucla" to R.string.city_eucla,
        "darwin" to R.string.city_darwin,
        "adelaide" to R.string.city_adelaide,
        "brisbane" to R.string.city_brisbane,
        "sydney" to R.string.city_sydney,
        "lord-howe" to R.string.city_lord_howe,
        "guam" to R.string.city_guam,
        "noumea" to R.string.city_noumea,
        "auckland" to R.string.city_auckland,
        "fiji" to R.string.city_fiji,
        "chatham" to R.string.city_chatham,
        "apia" to R.string.city_apia,
        "kiritimati" to R.string.city_kiritimati,
        "honolulu" to R.string.city_honolulu,
        "pago-pago" to R.string.city_pago_pago,
        "niue" to R.string.city_niue,
        "baker" to R.string.city_baker,
        "utc" to R.string.city_utc,
        "anchorage" to R.string.city_anchorage,
        "adak" to R.string.city_adak,
        "vancouver" to R.string.city_vancouver,
        "los-angeles" to R.string.city_los_angeles,
        "san-francisco" to R.string.city_san_francisco,
        "denver" to R.string.city_denver,
        "phoenix" to R.string.city_phoenix,
        "mexico-city" to R.string.city_mexico_city,
        "chicago" to R.string.city_chicago,
        "new-york" to R.string.city_new_york,
        "toronto" to R.string.city_toronto,
        "miami" to R.string.city_miami,
        "havana" to R.string.city_havana,
        "panama" to R.string.city_panama,
        "halifax" to R.string.city_halifax,
        "st-johns" to R.string.city_st_johns,
        "nuuk" to R.string.city_nuuk,
        "noronha" to R.string.city_noronha,
        "bogota" to R.string.city_bogota,
        "lima" to R.string.city_lima,
        "caracas" to R.string.city_caracas,
        "santiago" to R.string.city_santiago,
        "buenos-aires" to R.string.city_buenos_aires,
        "sao-paulo" to R.string.city_sao_paulo,
        "rio" to R.string.city_rio,
        "montevideo" to R.string.city_montevideo,
        "la-paz" to R.string.city_la_paz,
        "manaus" to R.string.city_manaus
    )

    private val countryIsoByCityId: Map<String, String> = mapOf(
        "kaliningrad" to "RU", "moscow" to "RU", "st-petersburg" to "RU", "samara" to "RU",
        "yekaterinburg" to "RU", "omsk" to "RU", "novosibirsk" to "RU", "krasnoyarsk" to "RU",
        "irkutsk" to "RU", "yakutsk" to "RU", "vladivostok" to "RU", "magadan" to "RU", "kamchatka" to "RU",
        "reykjavik" to "IS", "lisbon" to "PT", "london" to "GB", "dublin" to "IE",
        "madrid" to "ES", "paris" to "FR", "amsterdam" to "NL", "brussels" to "BE",
        "berlin" to "DE", "zurich" to "CH", "rome" to "IT", "vienna" to "AT",
        "prague" to "CZ", "warsaw" to "PL", "stockholm" to "SE", "oslo" to "NO",
        "copenhagen" to "DK", "helsinki" to "FI", "athens" to "GR", "kyiv" to "UA",
        "minsk" to "BY", "istanbul" to "TR", "belgrade" to "RS", "bucharest" to "RO",
        "sofia" to "BG", "chisinau" to "MD",
        "tbilisi" to "GE", "yerevan" to "AM", "baku" to "AZ", "jerusalem" to "IL",
        "riyadh" to "SA", "doha" to "QA", "dubai" to "AE", "tehran" to "IR",
        "kabul" to "AF", "tashkent" to "UZ", "almaty" to "KZ", "bishkek" to "KG", "dushanbe" to "TJ",
        "karachi" to "PK", "delhi" to "IN", "mumbai" to "IN", "colombo" to "LK",
        "kathmandu" to "NP", "dhaka" to "BD", "yangon" to "MM", "bangkok" to "TH",
        "hanoi" to "VN", "jakarta" to "ID", "kuala-lumpur" to "MY", "singapore" to "SG",
        "beijing" to "CN", "shanghai" to "CN", "hong-kong" to "HK", "taipei" to "TW",
        "manila" to "PH", "makassar" to "ID", "jayapura" to "ID", "seoul" to "KR",
        "tokyo" to "JP", "ulaanbaatar" to "MN",
        "casablanca" to "MA", "lagos" to "NG", "cairo" to "EG", "nairobi" to "KE",
        "addis-ababa" to "ET", "johannesburg" to "ZA", "cape-town" to "ZA",
        "accra" to "GH", "cape-verde" to "CV",
        "perth" to "AU", "eucla" to "AU", "darwin" to "AU", "adelaide" to "AU",
        "brisbane" to "AU", "sydney" to "AU", "lord-howe" to "AU",
        "guam" to "GU", "noumea" to "NC", "auckland" to "NZ", "fiji" to "FJ",
        "chatham" to "NZ", "apia" to "WS", "kiritimati" to "KI", "honolulu" to "US",
        "pago-pago" to "AS", "niue" to "NU",
        "anchorage" to "US", "adak" to "US", "vancouver" to "CA",
        "los-angeles" to "US", "san-francisco" to "US", "denver" to "US",
        "phoenix" to "US", "mexico-city" to "MX", "chicago" to "US",
        "new-york" to "US", "toronto" to "CA", "miami" to "US",
        "havana" to "CU", "panama" to "PA", "halifax" to "CA", "st-johns" to "CA",
        "nuuk" to "GL", "noronha" to "BR",
        "bogota" to "CO", "lima" to "PE", "caracas" to "VE", "santiago" to "CL",
        "buenos-aires" to "AR", "sao-paulo" to "BR", "rio" to "BR",
        "montevideo" to "UY", "la-paz" to "BO", "manaus" to "BR"
    )

    private val allowedPrefixes = setOf(
        "Africa/", "America/", "Antarctica/", "Arctic/", "Asia/",
        "Atlantic/", "Australia/", "Europe/", "Indian/", "Pacific/"
    )

    @get:StringRes
    private val regionResMap: Map<String, Int> = mapOf(
        "Africa" to R.string.region_africa,
        "America" to R.string.region_america,
        "Antarctica" to R.string.region_antarctica,
        "Arctic" to R.string.region_arctic,
        "Asia" to R.string.region_asia,
        "Atlantic" to R.string.region_atlantic,
        "Australia" to R.string.region_australia,
        "Europe" to R.string.region_europe,
        "Indian" to R.string.region_indian,
        "Pacific" to R.string.region_pacific
    )

    private val regionLatBias = mapOf(
        "Africa" to 4.0,
        "America" to 18.0,
        "Antarctica" to -74.0,
        "Arctic" to 78.0,
        "Asia" to 32.0,
        "Atlantic" to 26.0,
        "Australia" to -25.0,
        "Europe" to 49.0,
        "Indian" to -16.0,
        "Pacific" to -6.0
    )

    /**
     * Full catalog: all manually curated cities first, followed by every additional canonical
     * IANA timezone automatically imported from the Android system runtime.
     */
    val allCities: List<CityItem> by lazy {
        buildFullCatalog(TimeZone.getAvailableIDs(), TimeZone.getDefault().id)
    }

    fun buildFullCatalog(
        availableZoneIds: Array<String>,
        defaultZoneId: String
    ): List<CityItem> {
        val byId = LinkedHashMap<String, CityItem>()
        val coveredZones = HashSet<String>()

        manualCities.forEach { city ->
            byId[city.id] = city
            coveredZones.add(city.zoneId)
        }

        val now = System.currentTimeMillis()
        val extra = ArrayList<CityItem>()

        // Always import the device's default timezone if missing
        val candidates = (listOf(defaultZoneId) + availableZoneIds.sorted()).distinct()
        for (zoneId in candidates) {
            if (zoneId in coveredZones) continue
            val isDefault = zoneId == defaultZoneId
            val isCanonical = allowedPrefixes.any { zoneId.startsWith(it) }
            if (!isDefault && !isCanonical) continue
            if (zoneId.startsWith("Etc/") && !isDefault) continue

            val parts = zoneId.split("/")
            val regionKey = parts.firstOrNull().orEmpty()
            val cityRaw = parts.lastOrNull()?.replace('_', ' ').orEmpty().ifBlank { zoneId }
            val countryLabel = regionKey.ifBlank { "System" }
            val tz = TimeZone.getTimeZone(zoneId)
            val offsetHours = tz.rawOffset / 3_600_000.0
            val estLon = (offsetHours * 15.0).coerceIn(-179.0, 179.0)
            val estLat = regionLatBias[regionKey] ?: 20.0
            val safeId = "tz-" + zoneId.lowercase(Locale.US).replace(Regex("[^a-z0-9]+"), "-")

            extra.add(
                CityItem(
                    id = safeId,
                    city = cityRaw,
                    country = countryLabel,
                    zoneId = zoneId,
                    lat = estLat,
                    lon = estLon,
                    isFavorite = false
                )
            )
            coveredZones.add(zoneId)
        }

        // Keep imported zones sorted cleanly by UTC offset then city name
        extra.sortWith(
            compareBy<CityItem>(
                { TimeZone.getTimeZone(it.zoneId).getOffset(now) },
                { it.city }
            )
        )
        extra.forEach { byId[it.id] = it }
        return byId.values.toList()
    }

    fun localizeCatalog(
        catalog: List<CityItem>,
        context: Context,
        locale: Locale
    ): List<CityItem> {
        val tzNames = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { TimeZoneNames.getInstance(ULocale.forLocale(locale)) }.getOrNull()
        } else {
            null
        }
        return catalog.map { city ->
            val localizedCity = cityNameResById[city.id]?.let { resId ->
                context.getString(resId)
            } ?: run {
                val icuLoc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching { tzNames?.getExemplarLocationName(city.zoneId) }.getOrNull()
                } else {
                    null
                }
                icuLoc?.takeIf { it.isNotBlank() } ?: city.city
            }

            val localizedCountry = when (city.id) {
                "azores" -> context.getString(R.string.region_azores)
                "baker" -> context.getString(R.string.region_pacific)
                "utc" -> context.getString(R.string.region_utc)
                else -> {
                    val iso = countryIsoByCityId[city.id]
                    if (iso != null) {
                        Locale("", iso).getDisplayCountry(locale).ifBlank { city.country }
                    } else {
                        val regionKey = city.zoneId.substringBefore('/', "")
                        regionResMap[regionKey]?.let { context.getString(it) }
                            ?: context.getString(R.string.region_system)
                    }
                }
            }

            city.copy(city = localizedCity, country = localizedCountry)
        }
    }

    /** Matches query against localized city/country/zoneId AND canonical English names. */
    fun matchesSearch(city: CityItem, queryLower: String): Boolean {
        if (city.city.lowercase().contains(queryLower) ||
            city.country.lowercase().contains(queryLower) ||
            city.zoneId.lowercase().contains(queryLower)
        ) {
            return true
        }
        val canonical = manualCityById[city.id] ?: return false
        return canonical.city.lowercase().contains(queryLower) ||
            canonical.country.lowercase().contains(queryLower)
    }

    /** Returns the catalog city ID best matching the current system default timezone. */
    fun findBestCityIdForZone(
        zoneId: String = TimeZone.getDefault().id,
        catalog: List<CityItem> = allCities
    ): String {
        catalog.firstOrNull { it.zoneId == zoneId }?.let { return it.id }
        val targetOffset = TimeZone.getTimeZone(zoneId).rawOffset
        return catalog.minByOrNull { abs(TimeZone.getTimeZone(it.zoneId).rawOffset - targetOffset) }?.id
            ?: "moscow"
    }
}
