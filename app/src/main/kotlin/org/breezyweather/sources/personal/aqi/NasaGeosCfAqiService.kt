package org.breezyweather.sources.personal.aqi

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.AirQualityWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.OkHttpClient
import okhttp3.Request
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.common.utils.helpers.LogHelper
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * NASA GMAO GEOS-CF v2 global air quality forecast source (0.25 deg, zero API key).
 * Probes the latest OPeNDAP run start timestamp to request a fast 48-hour slice centered on today,
 * and falls back transparently to Open-Meteo CAMS global AQI if NASA OPeNDAP times out or errors.
 */
@Singleton
class NasaGeosCfAqiService @Inject constructor(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
) : HttpSource(), WeatherSource {

    override val id = "nasa_geos_cf_aqi"
    override val name = "NASA GEOS-CF v2"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://www.nasa.gov/privacy/"

    override val supportedFeatures = mapOf(
        SourceFeature.AIR_QUALITY to "NASA GMAO GEOS-CF v2 (Public Domain)"
    )

    override val attributionLinks = mapOf(
        "NASA GMAO GEOS-CF v2" to "https://gmao.gsfc.nasa.gov/weather_prediction/GEOS-CF/"
    )

    override val testingLocations: List<Location> = listOf(
        Location(
            city = "Sto. Tomas",
            latitude = 14.11,
            longitude = 121.14,
            timeZone = TimeZone.getTimeZone("Asia/Manila"),
            countryCode = "PH",
            airQualitySource = id
        )
    )

    private val probeClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(14, TimeUnit.SECONDS)
            .build()
    }

    private data class CachedAqi(
        val wrapper: AirQualityWrapper,
        val fetchedAtMs: Long,
    )

    private data class CachedProbe(
        val probeStartMs: Long,
        val fetchedAtMs: Long,
    )

    @Volatile
    private var cachedProbe: CachedProbe? = null
    private val resultCache = ConcurrentHashMap<String, CachedAqi>()
    private val inFlightRequests = ConcurrentHashMap<String, CompletableFuture<AirQualityWrapper>>()

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        if (SourceFeature.AIR_QUALITY !in requestedFeatures) {
            return Observable.just(WeatherWrapper())
        }

        return Observable.fromCallable {
            val airQuality = fetchCoalescedAirQuality(location.latitude, location.longitude)
            WeatherWrapper(airQuality = airQuality)
        }.subscribeOn(Schedulers.io()).onErrorResumeNext { error ->
            Observable.just(
                WeatherWrapper(
                    failedFeatures = mapOf(SourceFeature.AIR_QUALITY to error)
                )
            )
        }
    }

    private fun fetchCoalescedAirQuality(latitude: Double, longitude: Double): AirQualityWrapper {
        val cacheKey = String.format(Locale.US, "%.2f_%.2f", latitude, longitude)
        val now = System.currentTimeMillis()
        resultCache[cacheKey]?.let { cached ->
            if (now - cached.fetchedAtMs in 0L until RESULT_CACHE_TTL_MS) {
                return cached.wrapper
            }
        }

        val mine = CompletableFuture<AirQualityWrapper>()
        val existing = inFlightRequests.putIfAbsent(cacheKey, mine)
        if (existing != null) {
            return try {
                existing.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
        }

        return try {
            val fresh = try {
                fetchNasaGeosCfSlice(latitude, longitude)
            } catch (nasaError: Throwable) {
                LogHelper.log(
                    msg = "NASA GEOS-CF fallback to Open-Meteo CAMS: ${nasaError.message}"
                )
                fetchOpenMeteoCamsFallback(latitude, longitude)
            }
            resultCache[cacheKey] = CachedAqi(fresh, System.currentTimeMillis())
            mine.complete(fresh)
            fresh
        } catch (t: Throwable) {
            mine.completeExceptionally(t)
            throw t
        } finally {
            inFlightRequests.remove(cacheKey, mine)
        }
    }

    private fun fetchNasaGeosCfSlice(latitude: Double, longitude: Double): AirQualityWrapper {
        val nowMs = System.currentTimeMillis()
        val cachedStart = cachedProbe?.takeIf { nowMs - it.fetchedAtMs in 0L until PROBE_CACHE_TTL_MS }?.probeStartMs
        val probeStartMs = cachedStart ?: runCatching {
            val probeUrl = NasaGeosCfAsciiParser.buildTimeProbeUrl(latitude, longitude)
            executeGet(probeClient, probeUrl, "text/plain, */*").let { body ->
                NasaGeosCfAsciiParser.parseProbeStartEpochMs(body)
            }
        }.getOrNull()?.also { startMs ->
            cachedProbe = CachedProbe(startMs, nowMs)
        }

        val startIdx = if (probeStartMs != null) {
            (((nowMs - probeStartMs) / 3_600_000L).toInt() - 12).coerceIn(0, 71)
        } else {
            0
        }
        val endIdx = (startIdx + SLICE_HOURS - 1).coerceAtMost(119)

        val requestUrl = NasaGeosCfAsciiParser.buildAsciiUrl(
            latitude = latitude,
            longitude = longitude,
            startStep = startIdx,
            endStep = endIdx
        )
        val body = executeGet(boundedClient, requestUrl, "text/plain, */*")
        val airQuality = NasaGeosCfAsciiParser.parse(body, nowEpochMs = nowMs)
        if (airQuality.hourlyForecast.isNullOrEmpty() || airQuality.current == null) {
            throw IOException("NASA GEOS-CF OPeNDAP returned empty air quality forecast")
        }
        return airQuality
    }

    private fun fetchOpenMeteoCamsFallback(latitude: Double, longitude: Double): AirQualityWrapper {
        val url = String.format(
            Locale.US,
            "https://air-quality-api.open-meteo.com/v1/air-quality" +
                "?latitude=%.4f&longitude=%.4f" +
                "&hourly=pm10,pm2_5,carbon_monoxide,nitrogen_dioxide,sulphur_dioxide,ozone" +
                "&current=pm10,pm2_5,carbon_monoxide,nitrogen_dioxide,sulphur_dioxide,ozone" +
                "&forecast_days=5&timeformat=unixtime&timezone=GMT",
            latitude,
            longitude
        )
        val body = executeGet(probeClient, url, "application/json")
        val fallback = NasaGeosCfAsciiParser.parseOpenMeteoAirQualityFallback(body)
        if (fallback.hourlyForecast.isNullOrEmpty() && fallback.current == null) {
            throw IOException("Open-Meteo CAMS fallback returned empty air quality data")
        }
        return fallback
    }

    private fun executeGet(client: OkHttpClient, url: String, accept: String): String {
        val request = Request.Builder()
            .url(url)
            .header("Accept", accept)
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} for $url")
            }
            return response.body.string()
        }
    }

    companion object {
        private const val SLICE_HOURS = 48
        private const val RESULT_CACHE_TTL_MS = 60_000L
        private const val PROBE_CACHE_TTL_MS = 60L * 60L * 1000L
    }
}
