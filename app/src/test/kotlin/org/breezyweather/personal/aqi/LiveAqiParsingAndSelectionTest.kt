package org.breezyweather.personal.aqi

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.shouldBeBetween
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import okhttp3.OkHttpClient
import org.breezyweather.common.utils.ISO8601Utils
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class LiveAqiParsingAndSelectionTest {

    private val targetLat = 14.11
    private val targetLon = 121.14

    private fun readFixture(name: String): String {
        return requireNotNull(javaClass.getResourceAsStream("/personal/fixtures/$name")) {
            "Missing fixture: $name"
        }.bufferedReader().use { it.readText() }
    }

    @Test
    fun `computes accurate haversine distance and bounding box`() {
        // Sto. Tomas (14.11, 121.14) to Calamba (~11.6 km)
        val distance = AqiGeoAndScaleUtils.haversineKm(14.11, 121.14, 14.2117, 121.1653)
        distance.shouldBeBetween(10.0, 13.5, 0.01)

        val bbox = AqiGeoAndScaleUtils.boundingBox(14.11, 121.14, 50.0)
        (bbox.maxLat > 14.5 && bbox.minLat < 13.7) shouldBe true
        (bbox.maxLon > 121.5 && bbox.minLon < 120.7) shouldBe true
    }

    @Test
    fun `parses Sensor Community outdoor sensors and ignores indoor sensors`() {
        val readings = LiveAqiProviderParsers.parseSensorCommunity(
            jsonBody = readFixture("live_aqi_sensor_community.json"),
            targetLat = targetLat,
            targetLon = targetLon
        )

        readings shouldHaveSize 1
        val station = readings.single()
        station.provider shouldBe LiveAqiProvider.SENSOR_COMMUNITY
        station.stationId shouldBe "54321"
        station.pm25UgM3.shouldNotBeNull() shouldBe (12.0 plusOrMinus 0.05)
        station.pm10UgM3.shouldNotBeNull() shouldBe (25.0 plusOrMinus 0.05)
        station.observedAtEpochMs shouldBe ISO8601Utils.parse("2026-12-11T14:25:00Z").time
        (station.breezyAqi > 0) shouldBe true
    }

    @Test
    fun `parses WAQI feed and bounds responses and ignores offline dash stations`() {
        val feed = LiveAqiProviderParsers.parseWaqiFeed(
            jsonBody = readFixture("live_aqi_waqi_feed.json"),
            targetLat = targetLat,
            targetLon = targetLon
        ).shouldNotBeNull()
        feed.provider shouldBe LiveAqiProvider.WAQI
        feed.stationName shouldBe "Calamba, Laguna, Philippines"
        feed.usEpaAqi shouldBe 58
        // US EPA 2024 PM2.5 AQI 58 inverts to ~12.86 ug/m3
        feed.pm25UgM3.shouldNotBeNull() shouldBe (12.86 plusOrMinus 0.5)
        feed.distanceKm.shouldBeBetween(10.0, 14.0, 0.01)

        val bounds = LiveAqiProviderParsers.parseWaqiBounds(
            jsonBody = readFixture("live_aqi_waqi_bounds.json"),
            targetLat = targetLat,
            targetLon = targetLon
        )
        bounds shouldHaveSize 1
        bounds.single().stationName shouldBe "Santa Rosa, Laguna"
        bounds.single().usEpaAqi shouldBe 46
    }

    @Test
    fun `parses OpenAQ v3 locations and latest measurements with unit conversions`() {
        val locations = LiveAqiProviderParsers.parseOpenAqLocations(
            jsonBody = readFixture("live_aqi_openaq_locations.json"),
            targetLat = targetLat,
            targetLon = targetLon
        )
        locations shouldHaveSize 1
        val meta = locations.single()
        meta.name shouldBe "Makati AirGradient Node"

        val reading = LiveAqiProviderParsers.parseOpenAqLatest(
            locationMeta = meta,
            jsonBody = readFixture("live_aqi_openaq_latest.json")
        ).shouldNotBeNull()

        reading.provider shouldBe LiveAqiProvider.OPENAQ
        reading.pm25UgM3.shouldNotBeNull() shouldBe (19.4 plusOrMinus 0.05)
        // O3 40 ppb -> 40 * (48.0 / 24.45) = 78.53 ug/m3
        reading.o3UgM3.shouldNotBeNull() shouldBe (78.53 plusOrMinus 0.5)
        // CO 1.5 ppm -> 1.5 * (28.01 / 24.45) = 1.72 mg/m3
        reading.coMgM3.shouldNotBeNull() shouldBe (1.72 plusOrMinus 0.05)
        (reading.distanceKm in 45.0..60.0) shouldBe true
    }

    @Test
    fun `parses IQAir nearest city with GeoJSON lon-lat coordinate order`() {
        val reading = LiveAqiProviderParsers.parseIqAirNearestCity(
            jsonBody = readFixture("live_aqi_iqair_nearest.json"),
            targetLat = targetLat,
            targetLon = targetLon
        ).shouldNotBeNull()

        reading.provider shouldBe LiveAqiProvider.IQAIR
        reading.stationName shouldBe "Lipa, Calabarzon"
        reading.latitude shouldBe (13.9411 plusOrMinus 0.0001)
        reading.longitude shouldBe (121.1631 plusOrMinus 0.0001)
        reading.usEpaAqi shouldBe 64
        reading.dominantPollutant shouldBe "PM2.5"
        // Lipa is ~19 km south of Sto. Tomas
        reading.distanceKm.shouldBeBetween(17.0, 21.0, 0.01)
    }

    @Test
    fun `selectNearestStations prefers 50 km radius, falls back to 100 km, deduplicates, and filters stale`() {
        val nowMs = ISO8601Utils.parse("2026-12-11T15:00:00Z").time
        val candidates = listOf(
            LiveAqiStationReading(
                provider = LiveAqiProvider.WAQI,
                stationId = "calamba",
                stationName = "Calamba Old",
                latitude = 14.21,
                longitude = 121.16,
                distanceKm = 12.0,
                observedAtEpochMs = nowMs - 2L * 3600_000L,
                breezyAqi = 30
            ),
            LiveAqiStationReading(
                provider = LiveAqiProvider.WAQI,
                stationId = "calamba",
                stationName = "Calamba Fresh",
                latitude = 14.21,
                longitude = 121.16,
                distanceKm = 12.0,
                observedAtEpochMs = nowMs - 10L * 60_000L,
                breezyAqi = 34
            ),
            LiveAqiStationReading(
                provider = LiveAqiProvider.OPENAQ,
                stationId = "manila",
                stationName = "Manila 65km",
                latitude = 14.6,
                longitude = 121.0,
                distanceKm = 65.0,
                observedAtEpochMs = nowMs - 15L * 60_000L,
                breezyAqi = 45
            ),
            LiveAqiStationReading(
                provider = LiveAqiProvider.SENSOR_COMMUNITY,
                stationId = "stale",
                stationName = "Stale Sensor",
                latitude = 14.12,
                longitude = 121.14,
                distanceKm = 2.0,
                observedAtEpochMs = nowMs - 4L * 3600_000L, // > 3h stale
                breezyAqi = 20
            )
        )

        val (primaryRadius, primaryStations) = AqiGeoAndScaleUtils.selectNearestStations(
            candidates = candidates,
            primaryRadiusKm = 50,
            fallbackRadiusKm = 100,
            nowEpochMs = nowMs
        )
        primaryRadius shouldBe 50
        primaryStations shouldHaveSize 1
        primaryStations.single().stationName shouldBe "Calamba Fresh"

        // When no stations exist <= 50 km, fall back to 100 km and ignore > 100 km
        val outerOnly = listOf(
            candidates[2], // 65 km
            candidates[2].copy(stationId = "far", stationName = "Too Far 120km", distanceKm = 120.0)
        )
        val (fallbackRadius, fallbackStations) = AqiGeoAndScaleUtils.selectNearestStations(
            candidates = outerOnly,
            primaryRadiusKm = 50,
            fallbackRadiusKm = 100,
            nowEpochMs = nowMs
        )
        fallbackRadius shouldBe 100
        fallbackStations shouldHaveSize 1
        fallbackStations.single().stationName shouldBe "Manila 65km"

        // All beyond 100 km -> empty
        val (_, emptyStations) = AqiGeoAndScaleUtils.selectNearestStations(
            candidates = listOf(outerOnly[1]),
            primaryRadiusKm = 50,
            fallbackRadiusKm = 100,
            nowEpochMs = nowMs
        )
        emptyStations.shouldBeEmpty()
    }

    @Test
    fun `parses AirGradient public monitors, skips offline and far stations, and extracts IQAir and WAQI errors`() {
        val airGradientJson = """
            [
              {
                "locationId": 194334,
                "locationName": "Pinya Farm",
                "publicLocationName": "Pinya Farm",
                "latitude": 14.2305,
                "longitude": 121.0372,
                "offline": false,
                "pm02": 12.5,
                "pm10": 16.0,
                "timestamp": "2026-12-11T17:43:23.000Z"
              },
              {
                "locationId": 999999,
                "publicLocationName": "Offline Monitor",
                "latitude": 14.12,
                "longitude": 121.14,
                "offline": true,
                "pm02": 50.0,
                "timestamp": "2026-12-11T17:43:23.000Z"
              },
              {
                "locationId": 888888,
                "publicLocationName": "Too Far Chiang Mai",
                "latitude": 18.96,
                "longitude": 98.91,
                "offline": false,
                "pm02": 32.3,
                "timestamp": "2026-12-11T17:43:57.000Z"
              }
            ]
        """.trimIndent()

        val agReadings = LiveAqiProviderParsers.parseAirGradient(
            jsonBody = airGradientJson,
            targetLat = targetLat,
            targetLon = targetLon,
            maxRadiusKm = 100.0
        )
        agReadings shouldHaveSize 1
        agReadings.single().provider shouldBe LiveAqiProvider.AIRGRADIENT
        agReadings.single().stationName shouldBe "Pinya Farm"
        agReadings.single().pm25UgM3.shouldNotBeNull() shouldBe (12.5 plusOrMinus 0.05)
        agReadings.single().distanceKm.shouldBeBetween(15.0, 20.0, 0.01)

        LiveAqiProviderParsers.extractIqAirError(
            """{"status":"fail","data":{"message":"incorrect_api_key"}}"""
        ) shouldBe "incorrect_api_key"
        LiveAqiProviderParsers.extractIqAirError(
            """{"status":"success","data":{}}"""
        ) shouldBe null

        LiveAqiProviderParsers.extractWaqiError(
            """{"status":"error","data":"Invalid key"}"""
        ) shouldBe "Invalid key"
        LiveAqiProviderParsers.extractWaqiError(
            """{"status":"ok","data":{}}"""
        ) shouldBe null
    }

    @Test
    fun `IQAir fetches nearest_city and gracefully falls back from nearest_station 403`() {
        val repo = LiveAqiRepository(
            okHttpClient = OkHttpClient(),
            configSource = mockk(relaxed = true),
            cacheStore = mockk(relaxed = true)
        )
        val nearestCityPayload = readFixture("live_aqi_iqair_nearest.json")
        val nearestStationPayload = """
            {
              "status": "success",
              "data": {
                "name": "Sto. Tomas Municipal Hall",
                "city": "Sto. Tomas",
                "state": "Calabarzon",
                "location": { "coordinates": [121.141, 14.111] },
                "current": { "pollution": { "ts": "2026-12-12T06:00:00.000Z", "aqius": 52, "mainus": "p2" } }
              }
            }
        """.trimIndent()

        // Default community mode calls nearest_city directly
        val requestedUrls = mutableListOf<String>()
        val directReadings = repo.fetchIqAirWithFallback(
            fetchUrl = { url ->
                requestedUrls.add(url)
                nearestCityPayload
            },
            latitude = targetLat,
            longitude = targetLon,
            apiKey = "free-key",
            tryNearestStationFirst = false
        )
        directReadings shouldHaveSize 1
        requestedUrls.single().contains("/v2/nearest_city") shouldBe true
        directReadings.single().stationName shouldBe "Lipa, Calabarzon"

        // Fallback mode: nearest_station returns 403/permission_denied -> falls back to nearest_city
        val fallbackUrls = mutableListOf<String>()
        val fallbackReadings = repo.fetchIqAirWithFallback(
            fetchUrl = { url ->
                fallbackUrls.add(url)
                if ("/v2/nearest_station" in url) {
                    throw IOException("permission_denied")
                }
                nearestCityPayload
            },
            latitude = targetLat,
            longitude = targetLon,
            apiKey = "free-key",
            tryNearestStationFirst = true
        )
        fallbackUrls shouldHaveSize 2
        fallbackUrls[0].contains("/v2/nearest_station") shouldBe true
        fallbackUrls[1].contains("/v2/nearest_city") shouldBe true
        fallbackReadings shouldHaveSize 1
        fallbackReadings.single().usEpaAqi shouldBe 64

        // Station mode succeeds when authorized and preserves station name
        val stationReading = LiveAqiProviderParsers.parseIqAirNearestCity(
            nearestStationPayload,
            targetLat,
            targetLon
        ).shouldNotBeNull()
        stationReading.stationName shouldBe "Sto. Tomas Municipal Hall"
        stationReading.usEpaAqi shouldBe 52
    }

    @Test
    fun `deprioritizes suspected zero-reading outdoor sensors when valid nearby stations exist`() {
        val nowMs = 1_765_432_100_000L
        val zeroSensor = LiveAqiStationReading(
            provider = LiveAqiProvider.AIRGRADIENT,
            stationId = "pinya-0",
            stationName = "Pinya Farm",
            latitude = 14.12,
            longitude = 121.14,
            distanceKm = 2.0,
            observedAtEpochMs = nowMs,
            breezyAqi = 0,
            pm25UgM3 = 0.0
        )
        val validSensor = LiveAqiStationReading(
            provider = LiveAqiProvider.AIRGRADIENT,
            stationId = "dlsu-laguna",
            stationName = "DLSU Laguna",
            latitude = 14.26,
            longitude = 121.04,
            distanceKm = 18.0,
            observedAtEpochMs = nowMs,
            breezyAqi = 9,
            pm25UgM3 = 2.2
        )

        val (_, ordered) = AqiGeoAndScaleUtils.selectNearestStations(
            candidates = listOf(zeroSensor, validSensor),
            primaryRadiusKm = 50,
            fallbackRadiusKm = 100,
            nowEpochMs = nowMs
        )
        ordered shouldHaveSize 2
        ordered[0].stationId shouldBe "dlsu-laguna"
        ordered[1].stationId shouldBe "pinya-0"
        ordered[1].isSuspectedZeroSensor shouldBe true

        val snapshot = LiveAqiSnapshot(
            locationKey = "test",
            fetchedAtEpochMs = nowMs,
            usedRadiusKm = 50,
            stations = listOf(zeroSensor, validSensor),
            queriedProviders = listOf(LiveAqiProvider.AIRGRADIENT)
        )
        snapshot.nearestStation?.stationId shouldBe "dlsu-laguna"

        val onlyZeroSnapshot = snapshot.copy(stations = listOf(zeroSensor))
        onlyZeroSnapshot.nearestStation shouldBe null

        // When primary radius only has a faulty 0.0 sensor, expand to fallback radius for healthy station
        val (_, expanded) = AqiGeoAndScaleUtils.selectNearestStations(
            candidates = listOf(
                zeroSensor.copy(distanceKm = 5.0),
                validSensor.copy(distanceKm = 65.0)
            ),
            primaryRadiusKm = 50,
            fallbackRadiusKm = 100,
            nowEpochMs = nowMs
        )
        expanded shouldHaveSize 2
        expanded[0].stationId shouldBe "dlsu-laguna"
    }

    @Test
    fun `uses 2024 EPA 9_0 ug_m3 Good cutoff and writes LiveAqiCacheStore atomically`(@TempDir tempDir: File) {
        AqiGeoAndScaleUtils.usEpaPm25AqiToUgM3(50.0).shouldNotBeNull() shouldBe (9.0 plusOrMinus 0.01)

        val store = LiveAqiCacheStore(tempDir)
        val snap = LiveAqiSnapshot(
            locationKey = "14.11_121.14",
            fetchedAtEpochMs = 1_797_000_000_000L,
            usedRadiusKm = 50,
            stations = emptyList(),
            queriedProviders = listOf(LiveAqiProvider.AIRGRADIENT)
        )
        store.put("14.11_121.14", snap)
        store.getStale("14.11_121.14")?.locationKey shouldBe "14.11_121.14"
        tempDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") } shouldBe true
    }
}
