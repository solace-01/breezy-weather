package org.breezyweather.personal.aqi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-provider aggregator for real-time nearby AQI stations:
 * - AirGradient (always enabled, keyless global open monitors)
 * - Sensor.Community (always enabled, keyless)
 * - WAQI / AQICN (optional token)
 * - OpenAQ v3 (optional API key)
 * - IQAir AirVisual (optional API key, uses `/v2/nearest_city` compatible with free Community keys)
 */
@Singleton
class LiveAqiRepository @Inject constructor(
    okHttpClient: OkHttpClient,
    private val configSource: LiveAqiConfigSource,
    private val cacheStore: LiveAqiCacheStore,
) {
    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var airGradientCache: Pair<Long, String>? = null
    private val airGradientLock = Any()

    suspend fun getLiveAqi(
        latitude: Double,
        longitude: Double,
        forceRefresh: Boolean = false,
    ): LiveAqiSnapshot = withContext(Dispatchers.IO) {
        val primaryRadiusKm = configSource.getPrimaryRadiusKm()
        val fallbackRadiusKm = configSource.getFallbackRadiusKm()
        val key = cacheStore.cacheKey(latitude, longitude, configSource.configFingerprint())

        if (!forceRefresh) {
            cacheStore.getFresh(key)?.let { return@withContext it }
        }

        val waqiToken = configSource.getWaqiTokenOrDefault()
        val openAqKey = configSource.getOpenAqKeyOrDefault()
        val iqAirKey = configSource.getIqAirKeyOrDefault()

        val queriedProviders = buildList {
            add(LiveAqiProvider.AIRGRADIENT)
            add(LiveAqiProvider.SENSOR_COMMUNITY)
            if (waqiToken.isNotBlank()) add(LiveAqiProvider.WAQI)
            if (openAqKey.isNotBlank()) add(LiveAqiProvider.OPENAQ)
            if (iqAirKey.isNotBlank()) add(LiveAqiProvider.IQAIR)
        }

        val results: List<Pair<LiveAqiProvider, Result<List<LiveAqiStationReading>>>> = coroutineScope {
            val jobs = buildList {
                add(
                    async {
                        LiveAqiProvider.AIRGRADIENT to runCatching {
                            fetchAirGradient(latitude, longitude, fallbackRadiusKm, forceRefresh)
                        }
                    }
                )
                add(
                    async {
                        LiveAqiProvider.SENSOR_COMMUNITY to runCatching {
                            fetchSensorCommunity(latitude, longitude, primaryRadiusKm, fallbackRadiusKm)
                        }
                    }
                )
                if (waqiToken.isNotBlank()) {
                    add(
                        async {
                            LiveAqiProvider.WAQI to runCatching {
                                fetchWaqi(latitude, longitude, fallbackRadiusKm, waqiToken)
                            }
                        }
                    )
                }
                if (openAqKey.isNotBlank()) {
                    add(
                        async {
                            LiveAqiProvider.OPENAQ to runCatching {
                                fetchOpenAq(latitude, longitude, fallbackRadiusKm, openAqKey)
                            }
                        }
                    )
                }
                if (iqAirKey.isNotBlank()) {
                    add(
                        async {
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
        val providerErrors = linkedMapOf<LiveAqiProvider, String>()
        results.forEach { (provider, result) ->
            result.onSuccess { allCandidates.addAll(it) }
                .onFailure { err ->
                    failedProviders.add(provider)
                    providerErrors[provider] = err.message?.takeIf { it.isNotBlank() } ?: "Request failed"
                }
        }

        if (failedProviders.size == queriedProviders.size) {
            cacheStore.getStale(key)?.let { return@withContext it }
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
            failedProviders = failedProviders,
            providerErrors = providerErrors
        )

        if (selectedStations.isNotEmpty() || failedProviders.size < queriedProviders.size) {
            cacheStore.put(key, snapshot)
        }

        snapshot
    }

    private fun fetchAirGradient(
        latitude: Double,
        longitude: Double,
        fallbackRadiusKm: Int,
        forceRefresh: Boolean,
    ): List<LiveAqiStationReading> {
        val now = System.currentTimeMillis()
        val cached = airGradientCache
        val ttl = if (forceRefresh) AIRGRADIENT_FORCE_MIN_AGE_MS else AIRGRADIENT_CACHE_TTL_MS
        val body = if (cached != null && now - cached.first in 0L until ttl) {
            cached.second
        } else {
            synchronized(airGradientLock) {
                val again = airGradientCache
                val innerNow = System.currentTimeMillis()
                if (again != null && innerNow - again.first in 0L until ttl) {
                    again.second
                } else {
                    val fresh = executeGet(AIRGRADIENT_CURRENT_URL)
                    airGradientCache = innerNow to fresh
                    fresh
                }
            }
        }

        return LiveAqiProviderParsers.parseAirGradient(
            jsonBody = body,
            targetLat = latitude,
            targetLon = longitude,
            maxRadiusKm = fallbackRadiusKm.toDouble()
        )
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
        val encodedToken = URLEncoder.encode(token, "UTF-8")
        var lastApiError: String? = null
        var lastThrowable: Throwable? = null

        val feedUrl = String.format(
            Locale.US,
            "https://api.waqi.info/feed/geo:%.4f;%.4f/?token=%s",
            latitude,
            longitude,
            encodedToken
        )
        runCatching { executeGet(feedUrl) }
            .onSuccess { body ->
                LiveAqiProviderParsers.parseWaqiFeed(body, latitude, longitude)?.let { readings.add(it) }
                    ?: LiveAqiProviderParsers.extractWaqiError(body)?.let { lastApiError = it }
            }
            .onFailure { lastThrowable = it }

        val bbox = AqiGeoAndScaleUtils.boundingBox(latitude, longitude, fallbackRadiusKm.toDouble())
        val boundsUrl = String.format(
            Locale.US,
            "https://api.waqi.info/v2/map/bounds?latlng=%.4f,%.4f,%.4f,%.4f&networks=all&token=%s",
            bbox.minLat,
            bbox.minLon,
            bbox.maxLat,
            bbox.maxLon,
            encodedToken
        )
        runCatching { executeGet(boundsUrl) }
            .onSuccess { body ->
                val parsed = LiveAqiProviderParsers.parseWaqiBounds(body, latitude, longitude)
                if (parsed.isNotEmpty()) {
                    readings.addAll(parsed)
                } else if (lastApiError == null) {
                    LiveAqiProviderParsers.extractWaqiError(body)?.let { lastApiError = it }
                }
            }
            .onFailure { if (lastThrowable == null) lastThrowable = it }

        if (readings.isEmpty()) {
            if (!lastApiError.isNullOrBlank()) {
                throw IOException(lastApiError)
            }
            if (lastThrowable != null) {
                throw lastThrowable!!
            }
        }

        return readings
    }

    private suspend fun fetchOpenAq(
        latitude: Double,
        longitude: Double,
        fallbackRadiusKm: Int,
        apiKey: String,
    ): List<LiveAqiStationReading> = coroutineScope {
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

        if (nearestMeta.isEmpty()) return@coroutineScope emptyList()

        nearestMeta.map { meta ->
            async {
                val latestUrl = "https://api.openaq.org/v3/locations/${meta.id}/latest"
                runCatching { executeGet(latestUrl, headers) }
                    .getOrNull()
                    ?.let { latestBody -> LiveAqiProviderParsers.parseOpenAqLatest(meta, latestBody) }
            }
        }.awaitAll().filterNotNull()
    }

    private fun fetchIqAir(
        latitude: Double,
        longitude: Double,
        apiKey: String,
    ): List<LiveAqiStationReading> {
        return fetchIqAirWithFallback(
            fetchUrl = { url -> executeGet(url) },
            latitude = latitude,
            longitude = longitude,
            apiKey = apiKey,
            tryNearestStationFirst = false
        )
    }

    /**
     * Fetches IQAir AirVisual live reading via `/v2/nearest_city` (supported by free Community
     * API keys without a credit card). When [tryNearestStationFirst] is enabled, probes
     * `/v2/nearest_station` and gracefully falls back to `/v2/nearest_city` on 403 / permission errors.
     */
    internal fun fetchIqAirWithFallback(
        fetchUrl: (String) -> String,
        latitude: Double,
        longitude: Double,
        apiKey: String,
        tryNearestStationFirst: Boolean = false,
    ): List<LiveAqiStationReading> {
        if (tryNearestStationFirst) {
            val stationUrl = buildIqAirUrl("https://api.airvisual.com/v2/nearest_station", latitude, longitude, apiKey)
            val stationAttempt = runCatching { fetchUrl(stationUrl) }
            val stationBody = stationAttempt.getOrNull()
            if (stationBody != null) {
                val parsedStation = LiveAqiProviderParsers.parseIqAirNearestCity(stationBody, latitude, longitude)
                if (parsedStation != null) {
                    return listOf(parsedStation)
                }
                val err = LiveAqiProviderParsers.extractIqAirError(stationBody)
                if (err != null && !isIqAirPermissionError(err)) {
                    throw IOException(err)
                }
            } else {
                val msg = stationAttempt.exceptionOrNull()?.message.orEmpty()
                if (!isIqAirPermissionError(msg)) {
                    throw (stationAttempt.exceptionOrNull() ?: IOException("IQAir nearest_station failed"))
                }
            }
        }

        val cityUrl = buildIqAirUrl("https://api.airvisual.com/v2/nearest_city", latitude, longitude, apiKey)
        val body = fetchUrl(cityUrl)
        val reading = LiveAqiProviderParsers.parseIqAirNearestCity(
            body,
            latitude,
            longitude
        )
        if (reading == null) {
            LiveAqiProviderParsers.extractIqAirError(body)?.let { apiErr ->
                throw IOException(apiErr)
            }
        }
        return listOfNotNull(reading)
    }

    private fun buildIqAirUrl(
        baseUrl: String,
        latitude: Double,
        longitude: Double,
        apiKey: String,
    ): String {
        return baseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("lat", String.format(Locale.US, "%.4f", latitude))
            .addQueryParameter("lon", String.format(Locale.US, "%.4f", longitude))
            .addQueryParameter("key", apiKey)
            .build()
            .toString()
    }

    private fun isIqAirPermissionError(message: String): Boolean {
        val lower = message.lowercase(Locale.US)
        return "403" in lower ||
            "permission" in lower ||
            "feature_not_available" in lower ||
            "forbidden" in lower ||
            "unauthorized" in lower
    }

    private fun executeGet(url: String, headers: Map<String, String> = emptyMap()): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
        headers.forEach { (k, v) -> builder.header(k, v) }

        boundedClient.newCall(builder.build()).execute().use { response ->
            val bodyStr = response.body.string()
            if (!response.isSuccessful) {
                val iqErr = LiveAqiProviderParsers.extractIqAirError(bodyStr)
                val waqiErr = LiveAqiProviderParsers.extractWaqiError(bodyStr)
                val detail = iqErr ?: waqiErr ?: "HTTP ${response.code}"
                throw IOException(detail)
            }
            return bodyStr
        }
    }

    companion object {
        private const val USER_AGENT = "BreezySolace/1.0"
        private const val MAX_OPENAQ_LOCATIONS_TO_QUERY = 4
        private const val AIRGRADIENT_CURRENT_URL =
            "https://api.airgradient.com/public/api/v1/world/locations/measures/current"
        private const val AIRGRADIENT_CACHE_TTL_MS = 10L * 60_000L
        private const val AIRGRADIENT_FORCE_MIN_AGE_MS = 60_000L
    }
}
