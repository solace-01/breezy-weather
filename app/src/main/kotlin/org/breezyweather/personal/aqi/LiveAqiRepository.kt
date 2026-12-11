package org.breezyweather.personal.aqi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-provider aggregator for real-time nearby AQI stations:
 * - Sensor.Community (always enabled, keyless)
 * - WAQI / AQICN (optional token)
 * - OpenAQ v3 (optional API key)
 * - IQAir AirVisual (optional API key)
 */
@Singleton
class LiveAqiRepository @Inject constructor(
    okHttpClient: OkHttpClient,
    private val configSource: LiveAqiConfigSource,
    private val cacheStore: LiveAqiCacheStore,
) {
    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun getLiveAqi(
        latitude: Double,
        longitude: Double,
        forceRefresh: Boolean = false,
    ): LiveAqiSnapshot {
        val primaryRadiusKm = configSource.getPrimaryRadiusKm()
        val fallbackRadiusKm = configSource.getFallbackRadiusKm()
        val key = cacheStore.cacheKey(latitude, longitude, configSource.configFingerprint())

        if (!forceRefresh) {
            cacheStore.getFresh(key)?.let { return it }
        }

        val waqiToken = configSource.getWaqiTokenOrDefault()
        val openAqKey = configSource.getOpenAqKeyOrDefault()
        val iqAirKey = configSource.getIqAirKeyOrDefault()

        val queriedProviders = buildList {
            add(LiveAqiProvider.SENSOR_COMMUNITY)
            if (waqiToken.isNotBlank()) add(LiveAqiProvider.WAQI)
            if (openAqKey.isNotBlank()) add(LiveAqiProvider.OPENAQ)
            if (iqAirKey.isNotBlank()) add(LiveAqiProvider.IQAIR)
        }

        val results: List<Pair<LiveAqiProvider, Result<List<LiveAqiStationReading>>>> = coroutineScope {
            val jobs = buildList {
                add(
                    async(Dispatchers.IO) {
                        LiveAqiProvider.SENSOR_COMMUNITY to runCatching {
                            fetchSensorCommunity(latitude, longitude, primaryRadiusKm, fallbackRadiusKm)
                        }
                    }
                )
                if (waqiToken.isNotBlank()) {
                    add(
                        async(Dispatchers.IO) {
                            LiveAqiProvider.WAQI to runCatching {
                                fetchWaqi(latitude, longitude, fallbackRadiusKm, waqiToken)
                            }
                        }
                    )
                }
                if (openAqKey.isNotBlank()) {
                    add(
                        async(Dispatchers.IO) {
                            LiveAqiProvider.OPENAQ to runCatching {
                                fetchOpenAq(latitude, longitude, fallbackRadiusKm, openAqKey)
                            }
                        }
                    )
                }
                if (iqAirKey.isNotBlank()) {
                    add(
                        async(Dispatchers.IO) {
                            LiveAqiProvider.IQAIR to runCatching {
                                fetchIqAir(latitude, longitude, iqAirKey)
                            }
                        }
                    )
                }
            }
            jobs.awaitAll()
        }

        val allCandidates = mutableListOf<LiveAqiStationReading>()
        val failedProviders = mutableListOf<LiveAqiProvider>()
        results.forEach { (provider, result) ->
            result.onSuccess { allCandidates.addAll(it) }
                .onFailure { failedProviders.add(provider) }
        }

        if (failedProviders.size == queriedProviders.size) {
            cacheStore.getStale(key)?.let { return it }
        }

        val nowMs = System.currentTimeMillis()
        val (usedRadiusKm, selectedStations) = AqiGeoAndScaleUtils.selectNearestStations(
            candidates = allCandidates,
            primaryRadiusKm = primaryRadiusKm,
            fallbackRadiusKm = fallbackRadiusKm,
            nowEpochMs = nowMs
        )

        val snapshot = LiveAqiSnapshot(
            locationKey = key,
            fetchedAtEpochMs = nowMs,
            usedRadiusKm = usedRadiusKm,
            stations = selectedStations,
            queriedProviders = queriedProviders,
            failedProviders = failedProviders
        )

        if (selectedStations.isNotEmpty() || failedProviders.size < queriedProviders.size) {
            cacheStore.put(key, snapshot)
        }

        return snapshot
    }

    private fun fetchSensorCommunity(
        latitude: Double,
        longitude: Double,
        primaryRadiusKm: Int,
        fallbackRadiusKm: Int,
    ): List<LiveAqiStationReading> {
        val primaryUrl = String.format(
            Locale.US,
            "https://data.sensor.community/airrohr/v1/filter/area=%.4f,%.4f,%d",
            latitude,
            longitude,
            primaryRadiusKm
        )
        val primaryReadings = LiveAqiProviderParsers.parseSensorCommunity(
            executeGet(primaryUrl),
            latitude,
            longitude
        )
        if (primaryReadings.isNotEmpty() || fallbackRadiusKm <= primaryRadiusKm) {
            return primaryReadings
        }

        val fallbackUrl = String.format(
            Locale.US,
            "https://data.sensor.community/airrohr/v1/filter/area=%.4f,%.4f,%d",
            latitude,
            longitude,
            fallbackRadiusKm
        )
        return LiveAqiProviderParsers.parseSensorCommunity(
            executeGet(fallbackUrl),
            latitude,
            longitude
        )
    }

    private fun fetchWaqi(
        latitude: Double,
        longitude: Double,
        fallbackRadiusKm: Int,
        token: String,
    ): List<LiveAqiStationReading> {
        val readings = mutableListOf<LiveAqiStationReading>()

        val feedUrl = String.format(
            Locale.US,
            "https://api.waqi.info/feed/geo:%.4f;%.4f/?token=%s",
            latitude,
            longitude,
            token
        )
        runCatching { executeGet(feedUrl) }.getOrNull()?.let { body ->
            LiveAqiProviderParsers.parseWaqiFeed(body, latitude, longitude)?.let { readings.add(it) }
        }

        val bbox = AqiGeoAndScaleUtils.boundingBox(latitude, longitude, fallbackRadiusKm.toDouble())
        val boundsUrl = String.format(
            Locale.US,
            "https://api.waqi.info/v2/map/bounds?latlng=%.4f,%.4f,%.4f,%.4f&networks=all&token=%s",
            bbox.minLat,
            bbox.minLon,
            bbox.maxLat,
            bbox.maxLon,
            token
        )
        runCatching { executeGet(boundsUrl) }.getOrNull()?.let { body ->
            readings.addAll(LiveAqiProviderParsers.parseWaqiBounds(body, latitude, longitude))
        }

        if (readings.isEmpty()) {
            // Re-verify feed directly if both failed due to network error so failure is tracked
            val body = executeGet(feedUrl)
            LiveAqiProviderParsers.parseWaqiFeed(body, latitude, longitude)?.let { readings.add(it) }
        }

        return readings
    }

    private fun fetchOpenAq(
        latitude: Double,
        longitude: Double,
        fallbackRadiusKm: Int,
        apiKey: String,
    ): List<LiveAqiStationReading> {
        val bbox = AqiGeoAndScaleUtils.boundingBox(latitude, longitude, fallbackRadiusKm.toDouble())
        val locationsUrl = String.format(
            Locale.US,
            "https://api.openaq.org/v3/locations?bbox=%.4f,%.4f,%.4f,%.4f&limit=50",
            bbox.minLon,
            bbox.minLat,
            bbox.maxLon,
            bbox.maxLat
        )
        val headers = mapOf("X-API-Key" to apiKey)
        val locationsBody = executeGet(locationsUrl, headers)
        val nearestMeta = LiveAqiProviderParsers
            .parseOpenAqLocations(locationsBody, latitude, longitude)
            .filter { it.distanceKm <= fallbackRadiusKm }
            .take(MAX_OPENAQ_LOCATIONS_TO_QUERY)

        if (nearestMeta.isEmpty()) return emptyList()

        return nearestMeta.mapNotNull { meta ->
            val latestUrl = "https://api.openaq.org/v3/locations/${meta.id}/latest"
            runCatching { executeGet(latestUrl, headers) }
                .getOrNull()
                ?.let { latestBody -> LiveAqiProviderParsers.parseOpenAqLatest(meta, latestBody) }
        }
    }

    private fun fetchIqAir(
        latitude: Double,
        longitude: Double,
        apiKey: String,
    ): List<LiveAqiStationReading> {
        val url = String.format(
            Locale.US,
            "https://api.airvisual.com/v2/nearest_city?lat=%.4f&lon=%.4f&key=%s",
            latitude,
            longitude,
            apiKey
        )
        val reading = LiveAqiProviderParsers.parseIqAirNearestCity(
            executeGet(url),
            latitude,
            longitude
        )
        return listOfNotNull(reading)
    }

    private fun executeGet(url: String, headers: Map<String, String> = emptyMap()): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
        headers.forEach { (k, v) -> builder.header(k, v) }

        boundedClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} for $url")
            }
            return response.body.string()
        }
    }

    companion object {
        private const val USER_AGENT = "BreezySolace/1.0"
        private const val MAX_OPENAQ_LOCATIONS_TO_QUERY = 4
    }
}
