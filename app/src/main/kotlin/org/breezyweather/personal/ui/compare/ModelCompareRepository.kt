package org.breezyweather.personal.ui.compare

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.rx3.awaitFirst
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.NonFreeNetSource
import org.breezyweather.common.source.RemovedSource
import org.breezyweather.domain.weather.model.getIndex
import org.breezyweather.sources.SourceManager
import org.breezyweather.sources.personal.googleweather.GoogleMetNetService
import org.breezyweather.sources.personal.googleweather.GoogleWeatherNextService
import org.breezyweather.sources.personal.panahon.PanahonAtmoService
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Fetches and caches (15-minute TTL) normalized hourly forecasts across multiple weather sources
 * for the Multi-Model Compare screen.
 */
@Singleton
class ModelCompareRepository internal constructor(
    private val context: Context,
    private val sourceManager: SourceManager,
    private val nowProvider: () -> Long,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        sourceManager: SourceManager,
    ) : this(context, sourceManager, { System.currentTimeMillis() })

    private val cache = ConcurrentHashMap<String, CachedModelForecast>()

    fun getAvailableModels(location: Location): List<CompareModelOption> {
        val weatherSources = sourceManager.getWeatherSources()
        val options = mutableListOf<CompareModelOption>()

        for (source in weatherSources) {
            runCatching {
                if (source is RemovedSource) return@runCatching
                if (source.id == "debug" || source.id == "naturalearth") return@runCatching
                if (BuildConfig.FLAVOR == "freenet" && source is NonFreeNetSource) return@runCatching

                val supportsForecast = source.supportedFeatures.containsKey(SourceFeature.FORECAST) &&
                    source.isFeatureSupportedForLocation(location, SourceFeature.FORECAST)
                val supportsAqi = source.supportedFeatures.containsKey(SourceFeature.AIR_QUALITY) &&
                    source.isFeatureSupportedForLocation(location, SourceFeature.AIR_QUALITY)
                val supportsMetNetShortRange = source is GoogleMetNetService

                if (!supportsForecast && !supportsAqi && !supportsMetNetShortRange) return@runCatching

                val configured = (source !is ConfigurableSource) || source.isConfigured
                val displayName = when (source) {
                    is PanahonAtmoService -> source.getActiveModelDisplayName()
                    is GoogleWeatherNextService -> if (source.isUsingAifsFallback()) {
                        WEATHERNEXT_AIFS_FALLBACK_LABEL
                    } else {
                        source.name
                    }
                    is GoogleMetNetService -> if (source.isUsingKeylessFallback()) {
                        METNET_OPEN_METEO_FALLBACK_LABEL
                    } else {
                        source.name
                    }
                    else -> source.name
                }
                options += CompareModelOption(
                    compareId = source.id,
                    sourceId = source.id,
                    displayName = displayName,
                    isConfigured = configured,
                    supportsForecast = supportsForecast || supportsMetNetShortRange,
                    supportsAirQuality = supportsAqi
                )

                // Expose a dedicated ECMWF IFS virtual option backed by Open-Meteo when Open-Meteo is present.
                if (source.id == "openmeteo" && supportsForecast) {
                    options += CompareModelOption(
                        compareId = ECMWF_VIRTUAL_COMPARE_ID,
                        sourceId = "openmeteo",
                        displayName = "ECMWF IFS (Open-Meteo)",
                        isConfigured = configured,
                        supportsForecast = true,
                        supportsAirQuality = supportsAqi,
                        parameterOverrides = mapOf("weatherModels" to "ecmwf_ifs025")
                    )
                }
            }
        }

        return options.sortedWith(
            compareBy<CompareModelOption>(
                { option -> if (option.compareId == location.forecastSource) 0 else 1 },
                { option -> if (option.isConfigured) 0 else 1 },
                { option ->
                    val idx = PRIORITY_MODEL_ORDER.indexOf(option.compareId)
                    if (idx >= 0) idx else Int.MAX_VALUE
                },
                { option -> option.displayName.lowercase(Locale.ROOT) }
            )
        )
    }

    fun pickDefaultSelection(
        location: Location,
        options: List<CompareModelOption>,
    ): List<String> {
        val configuredForecast = options.filter { it.isConfigured && it.supportsForecast }
        val result = mutableListOf<String>()

        configuredForecast.firstOrNull { it.compareId == location.forecastSource }?.let {
            result += it.compareId
        }
        for (preferredId in DEFAULT_SECONDARY_CANDIDATES) {
            if (result.size >= 2) break
            val candidate = configuredForecast.firstOrNull {
                it.compareId == preferredId && it.compareId !in result
            }
            if (candidate != null) {
                result += candidate.compareId
            }
        }
        for (option in configuredForecast) {
            if (result.size >= 2) break
            if (option.compareId !in result) {
                result += option.compareId
            }
        }
        if (result.size < 2) {
            for (option in options) {
                if (result.size >= 2) break
                if (option.compareId !in result) {
                    result += option.compareId
                }
            }
        }
        return result
    }

    fun getCached(
        location: Location,
        compareId: String,
    ): CachedModelForecast? {
        val key = cacheKey(location, compareId)
        val entry = cache[key] ?: return null
        val ageMs = nowProvider() - entry.fetchedAtEpochMs
        return if (ageMs in 0L until CACHE_TTL_MS) {
            entry
        } else {
            cache.remove(key)
            null
        }
    }

    internal fun putCachedForTest(
        location: Location,
        forecast: CachedModelForecast,
    ) {
        cache[cacheKey(location, forecast.compareId)] = forecast
    }

    suspend fun fetchModel(
        location: Location,
        option: CompareModelOption,
        forceRefresh: Boolean = false,
    ): ModelFetchStatus {
        if (!forceRefresh) {
            getCached(location, option.compareId)?.let { cached ->
                return ModelFetchStatus.Loaded(cached, fromCache = true)
            }
        }

        val source = sourceManager.getWeatherSource(option.sourceId)
            ?: return ModelFetchStatus.Error(context.getString(R.string.personal_compare_error_generic))

        if (source is ConfigurableSource && !source.isConfigured) {
            return ModelFetchStatus.Error(
                message = context.getString(R.string.personal_compare_not_configured),
                needsConfig = true
            )
        }

        val requestedFeatures = buildList {
            if (option.supportsForecast) add(SourceFeature.FORECAST)
            if (option.supportsAirQuality) add(SourceFeature.AIR_QUALITY)
        }
        if (requestedFeatures.isEmpty()) {
            return ModelFetchStatus.Error(context.getString(R.string.personal_compare_error_generic))
        }

        val effectiveLocation = if (option.parameterOverrides.isEmpty()) {
            location
        } else {
            val updatedParams = location.parameters.toMutableMap()
            val existingSourceParams = updatedParams[option.sourceId]?.toMutableMap() ?: mutableMapOf()
            existingSourceParams.putAll(option.parameterOverrides)
            updatedParams[option.sourceId] = existingSourceParams
            location.copy(parameters = updatedParams)
        }

        return try {
            val wrapper = withContext(Dispatchers.IO) {
                withTimeout(FETCH_TIMEOUT_MS) {
                    if (source is GoogleMetNetService) {
                        source.requestShortRangePrecipitation(context, effectiveLocation).awaitFirst()
                    } else {
                        source.requestWeather(context, effectiveLocation, requestedFeatures).awaitFirst()
                    }
                }
            }
            val points = convertWrapperToRawPoints(wrapper)
            if (points.isEmpty()) {
                val firstError = wrapper.failedFeatures?.values?.firstOrNull()
                return ModelFetchStatus.Error(
                    firstError?.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: context.getString(R.string.personal_compare_error_generic)
                )
            }
            val cached = CachedModelForecast(
                compareId = option.compareId,
                fetchedAtEpochMs = nowProvider(),
                points = points
            )
            cache[cacheKey(location, option.compareId)] = cached
            ModelFetchStatus.Loaded(cached, fromCache = false)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            ModelFetchStatus.Error(
                t.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: context.getString(R.string.personal_compare_error_generic)
            )
        }
    }

    internal fun convertWrapperToRawPoints(wrapper: WeatherWrapper): List<RawModelHourlyPoint> {
        val weatherHourly = wrapper.hourlyForecast.orEmpty()
        val aqiMap = wrapper.airQuality?.hourlyForecast.orEmpty()

        val byTimestamp = LinkedHashMap<Long, RawModelHourlyPoint>()

        for (hourly in weatherHourly) {
            val ts = hourly.date.time
            val exactAqi = aqiMap[hourly.date]?.getIndex()?.toDouble()
            byTimestamp[ts] = RawModelHourlyPoint(
                timestampEpochMs = ts,
                temperatureC = hourly.temperature?.temperature?.inCelsius,
                precipitationMm = hourly.precipitation?.total?.inMillimeters,
                precipitationProbPct = hourly.precipitationProbability?.total?.inPercent,
                windSpeedMs = hourly.wind?.speed?.inMetersPerSecond,
                uvIndex = hourly.uV?.index,
                aqiIndex = exactAqi
            )
        }

        for ((date, airQuality) in aqiMap) {
            val aqiIndex = airQuality.getIndex()?.toDouble() ?: continue
            val ts = date.time
            val existing = byTimestamp[ts]
            if (existing != null) {
                if (existing.aqiIndex == null) {
                    byTimestamp[ts] = existing.copy(aqiIndex = aqiIndex)
                }
            } else {
                // Attach half-hour AQI timestamps (e.g. NASA GEOS-CF :30) to an adjacent weather point if present,
                // or retain as standalone AQI point for ModelCompareAlignment to snap to hourly slots.
                val nearbyKey = byTimestamp.keys.minByOrNull { abs(it - ts) }
                    ?.takeIf { abs(it - ts) <= ModelCompareAlignment.SNAP_TOLERANCE_MS }
                if (nearbyKey != null && byTimestamp[nearbyKey]?.aqiIndex == null) {
                    byTimestamp[nearbyKey] = byTimestamp[nearbyKey]!!.copy(aqiIndex = aqiIndex)
                } else {
                    byTimestamp[ts] = RawModelHourlyPoint(
                        timestampEpochMs = ts,
                        aqiIndex = aqiIndex
                    )
                }
            }
        }

        return byTimestamp.values.sortedBy { it.timestampEpochMs }
    }

    private fun cacheKey(location: Location, compareId: String): String {
        val modelSuffix = if (compareId == "panahon_atmo") {
            val active = (sourceManager.getSource(compareId) as? PanahonAtmoService)?.getActiveModelId().orEmpty()
            if (active.isNotEmpty()) "_$active" else ""
        } else {
            ""
        }
        return String.format(Locale.US, "%.2f_%.2f_%s%s", location.latitude, location.longitude, compareId, modelSuffix)
    }

    companion object {
        const val CACHE_TTL_MS: Long = 15L * 60L * 1000L
        private const val FETCH_TIMEOUT_MS: Long = 25_000L
        const val ECMWF_VIRTUAL_COMPARE_ID: String = "openmeteo_ecmwf_ifs"
        const val WEATHERNEXT_AIFS_FALLBACK_LABEL: String = "Google WeatherNext (AIFS fallback)"
        const val METNET_OPEN_METEO_FALLBACK_LABEL: String = "MetNet (Open-Meteo 15m)"

        private val PRIORITY_MODEL_ORDER = listOf(
            "panahon_atmo",
            "ecmwf_aifs_personal",
            GoogleWeatherNextService.SOURCE_ID,
            GoogleMetNetService.SOURCE_ID,
            "openmeteo_ensemble_personal",
            "openmeteo",
            ECMWF_VIRTUAL_COMPARE_ID,
            "fmi_silam_global_aqi",
            "nasa_geos_cf_aqi",
            "metno",
            "pagasa"
        )

        private val DEFAULT_SECONDARY_CANDIDATES = listOf(
            ECMWF_VIRTUAL_COMPARE_ID,
            "ecmwf_aifs_personal",
            "panahon_atmo",
            GoogleWeatherNextService.SOURCE_ID,
            "openmeteo_ensemble_personal",
            "openmeteo",
            "metno"
        )
    }
}
