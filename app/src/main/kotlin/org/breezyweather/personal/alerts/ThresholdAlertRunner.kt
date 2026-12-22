package org.breezyweather.personal.alerts

import android.content.Context
import breezyweather.data.location.LocationRepository
import breezyweather.data.weather.WeatherRepository
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Weather
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.personal.aqi.LiveAqiRepository
import org.breezyweather.personal.fallback.FallbackMetric
import org.breezyweather.personal.fallback.WeatherFallbackStore
import org.breezyweather.personal.ui.compare.ModelCompareRepository
import org.breezyweather.personal.ui.compare.ModelFetchStatus
import org.breezyweather.sources.SourceManager
import org.breezyweather.sources.personal.googleweather.GoogleMetNetService
import org.breezyweather.sources.personal.panahon.PanahonAtmoService
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges Breezy Weather's WorkManager refresh pipeline with the pure-JVM 12-hour
 * threshold alert evaluator, dual-model precipitation fetching, truthful fallback source
 * tracking, live nearby AQI fallback, and Google-style notification delivery.
 */
@Singleton
class ThresholdAlertRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ThresholdAlertStore,
    private val sourceManager: SourceManager,
    private val liveAqiRepository: LiveAqiRepository,
    private val locationRepository: LocationRepository,
    private val weatherRepository: WeatherRepository,
    private val modelCompareRepository: ModelCompareRepository? = null,
    private val weatherFallbackStore: WeatherFallbackStore? = null,
) {
    /**
     * Ensures secondary locations that have 12-hour threshold alerts enabled are refreshed
     * alongside the primary location during background WorkManager updates.
     */
    suspend fun includeAlertEnabledLocations(queuedLocations: List<Location>): List<Location> {
        val enabledIds = store.getEnabledLocationIds()
        if (enabledIds.isEmpty()) return queuedLocations

        val queuedIds = queuedLocations.map { it.formattedId }.toSet()
        val missingEnabledIds = enabledIds - queuedIds
        if (missingEnabledIds.isEmpty()) return queuedLocations

        val extras = locationRepository.getAllLocations()
            .filter { it.formattedId in missingEnabledIds }
            .map { loc ->
                loc.copy(weather = weatherRepository.getWeatherByLocationId(loc.formattedId))
            }

        return queuedLocations + extras
    }

    suspend fun evaluateAndNotify(
        updatedLocations: List<Location>,
        nowEpochMs: Long = System.currentTimeMillis(),
    ) {
        val enabledPairs = updatedLocations.mapNotNull { location ->
            val config = store.getConfig(location.formattedId)
            if (config.enabled) location to config else null
        }
        if (enabledPairs.isEmpty()) return

        if (!ThresholdAlertNotifier.hasNotificationPermission(context)) {
            store.saveLastCheckStatus(nowEpochMs, "Skipped: notification permission needed")
            return
        }

        var checkedLocations = 0
        var postedCount = 0
        var suppressedCount = 0

        for ((location, config) in enabledPairs) {
            val weather = location.weather
                ?: weatherRepository.getWeatherByLocationId(location.formattedId)
                ?: continue
            val input = buildEvaluationInput(
                location = location,
                weather = weather,
                config = config,
                includeLiveAqi = config.aqiEnabled && config.includeLiveNearbyAqi,
                nowEpochMs = nowEpochMs
            )

            checkedLocations++
            val triggers = ThresholdAlertEvaluator.evaluate(input, config) { metric ->
                store.getCooldownRecord(location.formattedId, metric)
            }

            for (trigger in triggers) {
                if (trigger.suppressedByCooldown) {
                    suppressedCount++
                    continue
                }
                val posted = ThresholdAlertNotifier.notifyTrigger(context, location, trigger)
                if (posted) {
                    postedCount++
                    store.saveCooldownRecord(
                        locationId = location.formattedId,
                        metric = trigger.metricType,
                        record = AlertCooldownRecord(
                            lastNotifiedEpochMs = nowEpochMs,
                            lastPeakValue = trigger.peakValue,
                            lastSecondaryPeakValue = trigger.secondaryPeakValue,
                            lastEventWindowEpochMs = trigger.peakTimestampEpochMs
                        )
                    )
                }
            }

            if (config.compactDailySummaryEnabled) {
                val lastSummaryTs = store.getLastDailySummaryEpochMs(location.formattedId)
                if (nowEpochMs - lastSummaryTs >= COMPACT_DAILY_SUMMARY_INTERVAL_MS) {
                    if (ThresholdAlertNotifier.notifyCompactDailySummary(context, location, weather, nowEpochMs)) {
                        store.saveLastDailySummaryEpochMs(location.formattedId, nowEpochMs)
                    }
                }
            }
        }

        if (checkedLocations > 0) {
            val summary = when {
                postedCount > 0 -> "Checked $checkedLocations location(s) · $postedCount alert(s) sent"
                suppressedCount > 0 -> "Checked $checkedLocations location(s) · $suppressedCount in cooldown"
                else -> "Checked $checkedLocations location(s) · All clear"
            }
            store.saveLastCheckStatus(nowEpochMs, summary)
        }
    }

    suspend fun loadNext12hPeaks(
        location: Location,
        includeLiveAqi: Boolean = true,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Next12hPeakSnapshot {
        val config = store.getConfig(location.formattedId)
        val weather = location.weather
            ?: weatherRepository.getWeatherByLocationId(location.formattedId)
        return if (weather != null) {
            val input = buildEvaluationInput(
                location = location,
                weather = weather,
                config = config,
                includeLiveAqi = includeLiveAqi,
                nowEpochMs = nowEpochMs
            )
            ThresholdAlertEvaluator.computeNext12hPeaks(input)
        } else {
            Next12hPeakSnapshot(
                forecastModelName = resolveSourceDisplayName(location.forecastSource),
                aqiModelName = resolveAqiSourceDisplayName(location),
                hasWeatherData = false
            )
        }
    }

    suspend fun runLiveCheckNow(
        location: Location,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): LiveAlertCheckResult {
        val config = store.getConfig(location.formattedId)
        val weather = location.weather
            ?: weatherRepository.getWeatherByLocationId(location.formattedId)
        if (weather == null) {
            val emptyPeaks = Next12hPeakSnapshot(
                forecastModelName = resolveSourceDisplayName(location.forecastSource),
                aqiModelName = resolveAqiSourceDisplayName(location),
                hasWeatherData = false
            )
            val summary = "No cached weather data yet — refresh home screen first"
            store.saveLastCheckStatus(nowEpochMs, summary)
            return LiveAlertCheckResult(
                peaks = emptyPeaks,
                triggers = emptyList(),
                postedCount = 0,
                summary = summary,
                checkedAtEpochMs = nowEpochMs
            )
        }

        val input = buildEvaluationInput(
            location = location,
            weather = weather,
            config = config,
            includeLiveAqi = config.aqiEnabled && config.includeLiveNearbyAqi,
            nowEpochMs = nowEpochMs
        )
        val peaks = ThresholdAlertEvaluator.computeNext12hPeaks(input)
        if (!ThresholdAlertNotifier.hasNotificationPermission(context)) {
            val summary = "Notification permission needed to post alerts"
            store.saveLastCheckStatus(nowEpochMs, summary)
            return LiveAlertCheckResult(
                peaks = peaks,
                triggers = emptyList(),
                postedCount = 0,
                summary = summary,
                checkedAtEpochMs = nowEpochMs,
                permissionDenied = true
            )
        }

        // Evaluate the user's configured thresholds even if master switch is currently off or in cooldown
        val triggers = ThresholdAlertEvaluator.evaluate(
            input = input,
            config = config.copy(enabled = true),
            cooldownLookup = { null }
        )

        var postedCount = 0
        for (trigger in triggers) {
            if (ThresholdAlertNotifier.notifyTrigger(context, location, trigger)) {
                postedCount++
            }
        }

        val summary = if (postedCount > 0) {
            "Live check: $postedCount alert(s) triggered for ${input.locationName}"
        } else {
            "Live check: all clear for ${input.locationName} (next 12h)"
        }
        store.saveLastCheckStatus(nowEpochMs, summary)

        return LiveAlertCheckResult(
            peaks = peaks,
            triggers = triggers,
            postedCount = postedCount,
            summary = summary,
            checkedAtEpochMs = nowEpochMs
        )
    }

    fun getSelectableRainModels(location: Location): List<RainModelOption> {
        val repo = modelCompareRepository
        if (repo != null) {
            val compareOptions = repo.getAvailableModels(location)
                .filter { it.supportsForecast && it.isConfigured }
            if (compareOptions.isNotEmpty()) {
                return compareOptions.map { opt ->
                    val displayName = resolveRainModelDisplayName(opt.compareId, opt.displayName)
                    RainModelOption(
                        modelId = opt.compareId,
                        displayName = displayName,
                        shortName = ThresholdAlertEvaluator.shortModelLabel(displayName),
                        isConfigured = opt.isConfigured
                    )
                }
            }
        }
        val activeName = resolveSourceDisplayName(location.forecastSource)
        return listOf(
            RainModelOption(
                modelId = location.forecastSource,
                displayName = activeName,
                shortName = ThresholdAlertEvaluator.shortModelLabel(activeName),
                isConfigured = true
            )
        )
    }

    private suspend fun buildEvaluationInput(
        location: Location,
        weather: Weather,
        config: LocationAlertConfig,
        includeLiveAqi: Boolean,
        nowEpochMs: Long,
    ): ThresholdEvaluationInput = coroutineScope {
        val forecastModelName = resolveSourceDisplayName(location.forecastSource)
        val aqiModelName = resolveAqiSourceDisplayName(location)
        val fallbackMetrics = weatherFallbackStore?.getFallbackMetrics(
            locationId = location.formattedId,
            forecastSourceId = location.forecastSource
        ).orEmpty()
        val rainProbFallbackName = if (FallbackMetric.PRECIPITATION_PROBABILITY in fallbackMetrics) {
            OPEN_METEO_FALLBACK_LABEL
        } else {
            null
        }
        val uvFallbackName = if (FallbackMetric.UV_INDEX in fallbackMetrics) {
            OPEN_METEO_FALLBACK_LABEL
        } else {
            null
        }

        val cachedHourlyPoints = weather.hourlyForecast.map { hourly ->
            HourlyAlertPoint(
                timestampEpochMs = hourly.date.time,
                precipitationProbPct = hourly.precipitationProbability?.total?.inPercent,
                precipitationIntensityMmH = hourly.precipitation?.total?.inMillimeters,
                uvIndex = hourly.uV?.index,
                usAqi = hourly.airQuality?.let { UsAqiCalculator.computeUsAqi(it) },
                weatherCode = hourly.weatherCode
            )
        }

        val liveAqiDeferred = async {
            if (includeLiveAqi && location.isUsable) {
                withTimeoutOrNull(LIVE_AQI_TIMEOUT_MS) {
                    runCatching {
                        liveAqiRepository.getLiveAqi(
                            latitude = location.latitude,
                            longitude = location.longitude,
                            forceRefresh = false
                        ).nearestStation
                    }.getOrNull()
                }
            } else {
                null
            }
        }

        val primaryId = config.rainPrimaryModelId.ifBlank { location.forecastSource }
        val secondaryId = config.rainSecondaryModelId
            .takeIf { it.isNotBlank() && it != LocationAlertConfig.RAIN_MODEL_NONE && it != primaryId }

        val primaryRainDeferred = async {
            resolveRainSeriesForModel(
                location = location,
                modelId = primaryId,
                cachedHourlyPoints = cachedHourlyPoints,
                cachedForecastModelName = forecastModelName,
                cachedRainProbFallbackName = rainProbFallbackName
            )
        }

        val secondaryRainDeferred = async {
            secondaryId?.let { secId ->
                resolveRainSeriesForModel(
                    location = location,
                    modelId = secId,
                    cachedHourlyPoints = cachedHourlyPoints,
                    cachedForecastModelName = forecastModelName,
                    cachedRainProbFallbackName = rainProbFallbackName
                )
            }
        }

        val liveStation = liveAqiDeferred.await()
        val primaryRainSeries = primaryRainDeferred.await()
        val secondaryRainSeries = secondaryRainDeferred.await()

        ThresholdEvaluationInput(
            locationId = location.formattedId,
            locationName = location.getPlace(context),
            forecastModelName = forecastModelName,
            aqiModelName = aqiModelName,
            timeZoneId = location.timeZone.id,
            nowEpochMs = nowEpochMs,
            currentUvIndex = weather.current?.uV?.index,
            currentUsAqi = weather.current?.airQuality?.let { UsAqiCalculator.computeUsAqi(it) },
            liveNearbyUsAqi = liveStation?.let { UsAqiCalculator.fromLiveStation(it) },
            liveNearbyStationName = liveStation?.stationName,
            hourlyPoints = cachedHourlyPoints,
            rainPrimarySeries = primaryRainSeries,
            rainSecondarySeries = secondaryRainSeries,
            rainProbFallbackSourceName = rainProbFallbackName,
            uvFallbackSourceName = uvFallbackName
        )
    }

    private suspend fun resolveRainSeriesForModel(
        location: Location,
        modelId: String,
        cachedHourlyPoints: List<HourlyAlertPoint>,
        cachedForecastModelName: String,
        cachedRainProbFallbackName: String?,
    ): RainModelSeries {
        if (modelId == location.forecastSource) {
            return RainModelSeries(
                modelId = modelId,
                modelName = cachedForecastModelName,
                shortName = ThresholdAlertEvaluator.shortModelLabel(cachedForecastModelName),
                hourlyPoints = cachedHourlyPoints,
                probSourceName = cachedRainProbFallbackName,
                fetchFailed = false
            )
        }

        val repo = modelCompareRepository
        if (repo == null) {
            val fallbackName = resolveRainModelDisplayName(modelId, resolveSourceDisplayName(modelId))
            return RainModelSeries(
                modelId = modelId,
                modelName = fallbackName,
                shortName = ThresholdAlertEvaluator.shortModelLabel(fallbackName),
                hourlyPoints = emptyList(),
                fetchFailed = true
            )
        }

        val option = repo.getAvailableModels(location).firstOrNull { it.compareId == modelId }
        if (option == null) {
            val fallbackName = resolveRainModelDisplayName(modelId, resolveSourceDisplayName(modelId))
            return RainModelSeries(
                modelId = modelId,
                modelName = fallbackName,
                shortName = ThresholdAlertEvaluator.shortModelLabel(fallbackName),
                hourlyPoints = emptyList(),
                fetchFailed = true
            )
        }

        val displayName = resolveRainModelDisplayName(option.compareId, option.displayName)
        val shortName = ThresholdAlertEvaluator.shortModelLabel(displayName)
        val status = withTimeoutOrNull(DUAL_MODEL_FETCH_TIMEOUT_MS) {
            repo.fetchModel(location, option, forceRefresh = false)
        }
        return when (status) {
            is ModelFetchStatus.Loaded -> {
                val points = status.forecast.points.map { raw ->
                    HourlyAlertPoint(
                        timestampEpochMs = raw.timestampEpochMs,
                        precipitationProbPct = raw.precipitationProbPct,
                        precipitationIntensityMmH = raw.precipitationMm
                    )
                }
                RainModelSeries(
                    modelId = option.compareId,
                    modelName = displayName,
                    shortName = shortName,
                    hourlyPoints = points,
                    probSourceName = null,
                    fetchFailed = points.isEmpty()
                )
            }
            else -> RainModelSeries(
                modelId = option.compareId,
                modelName = displayName,
                shortName = shortName,
                hourlyPoints = emptyList(),
                fetchFailed = true
            )
        }
    }

    fun resolveRainModelDisplayName(modelId: String, fallbackName: String? = null): String {
        if (modelId == LocationAlertConfig.RAIN_MODEL_NONE) return "None (Single model)"
        if (modelId == ModelCompareRepository.ECMWF_VIRTUAL_COMPARE_ID) return "ECMWF IFS (Open-Meteo)"
        return when (val src = sourceManager.getSource(modelId)) {
            is PanahonAtmoService -> src.getActiveModelDisplayName()
            is GoogleMetNetService -> if (src.isUsingKeylessFallback()) {
                "Open-Meteo 15m (MetNet keyless)"
            } else {
                "Google MetNet Global"
            }
            else -> fallbackName?.takeIf { it.isNotBlank() } ?: src?.name ?: modelId
        }
    }

    fun resolveSourceDisplayName(sourceId: String): String {
        return when (val src = sourceManager.getSource(sourceId)) {
            is PanahonAtmoService -> src.getActiveModelDisplayName()
            else -> src?.name ?: sourceId
        }
    }

    fun resolveAqiSourceDisplayName(location: Location): String {
        val effectiveId = location.airQualitySource?.takeIf { it.isNotBlank() } ?: location.forecastSource
        return resolveSourceDisplayName(effectiveId)
    }

    companion object {
        private const val LIVE_AQI_TIMEOUT_MS = 8_000L
        private const val DUAL_MODEL_FETCH_TIMEOUT_MS = 12_000L
        private const val COMPACT_DAILY_SUMMARY_INTERVAL_MS = 12L * 3_600_000L
        const val OPEN_METEO_FALLBACK_LABEL = "Open-Meteo (Fallback)"
    }
}
