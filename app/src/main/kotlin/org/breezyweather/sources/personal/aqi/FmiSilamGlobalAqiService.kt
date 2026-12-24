package org.breezyweather.sources.personal.aqi

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.AirQualityWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.OkHttpClient
import okhttp3.Request
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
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
 * FMI SILAM Global v6.1 air quality forecast source (`0.20°` / ~20 km keyless THREDDS NCSS CSV,
 * CC BY 4.0). Snaps inland over Batangas/Laguna (`14.20°N, 121.20°E`) and provides hourly global
 * PM2.5, PM10, O3, NO2, SO2, and CO forecasts with zero API key required.
 */
@Singleton
class FmiSilamGlobalAqiService @Inject constructor(
    okHttpClient: OkHttpClient,
) : HttpSource(), WeatherSource {

    override val id = SOURCE_ID
    override val name = "FMI SILAM Global v6.1"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://en.ilmatieteenlaitos.fi/privacy-notice"

    override val supportedFeatures = mapOf(
        SourceFeature.AIR_QUALITY to "FMI SILAM Global v6.1 (0.20°, CC BY 4.0)"
    )

    override val attributionLinks = mapOf(
        "FMI SILAM Air Quality" to "https://silam.fmi.fi/",
        "FMI SILAM THREDDS" to "https://thredds.silam.fmi.fi/"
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

    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private data class CachedAqi(
        val wrapper: AirQualityWrapper,
        val fetchedAtMs: Long,
    )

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
            val fresh = fetchSilamCsv(latitude, longitude, now)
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

    private fun fetchSilamCsv(
        latitude: Double,
        longitude: Double,
        nowEpochMs: Long,
    ): AirQualityWrapper {
        val url = FmiSilamCsvParser.buildCsvUrl(
            latitude = latitude,
            longitude = longitude,
            nowEpochMs = nowEpochMs
        )
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/csv, text/plain, */*")
            .get()
            .build()
        val body = boundedClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("FMI SILAM THREDDS HTTP ${response.code}")
            }
            response.body.string()
        }
        val parsed = FmiSilamCsvParser.parseCsv(body, nowEpochMs = nowEpochMs)
        if (parsed.hourlyForecast.isNullOrEmpty() || parsed.current == null) {
            throw IOException("FMI SILAM Global v6.1 returned empty air quality forecast")
        }
        return parsed
    }

    companion object {
        const val SOURCE_ID = "fmi_silam_global_aqi"
        private const val RESULT_CACHE_TTL_MS = 60_000L
    }
}
