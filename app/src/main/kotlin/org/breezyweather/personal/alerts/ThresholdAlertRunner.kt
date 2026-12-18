package org.breezyweather.personal.alerts

import android.content.Context
import breezyweather.data.location.LocationRepository
import breezyweather.data.weather.WeatherRepository
import breezyweather.domain.location.model.Location
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.withTimeoutOrNull
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.personal.aqi.LiveAqiRepository
import org.breezyweather.sources.SourceManager
import org.breezyweather.sources.personal.panahon.PanahonAtmoService
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges Breezy Weather's WorkManager refresh pipeline with the pure-JVM 12-hour
 * threshold alert evaluator, live nearby AQI fallback, and notification delivery.
 */
@Singleton
class ThresholdAlertRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ThresholdAlertStore,
    private val sourceManager: SourceManager,
    private val liveAqiRepository: LiveAqiRepository,
    private val locationRepository: LocationRepository,
    private val weatherRepository: WeatherRepository,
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

            val input = buildEvaluationInput(
                location = location,
                includeLiveAqi = config.aqiEnabled && config.includeLiveNearbyAqi,
                nowEpochMs = nowEpochMs
            ) ?: continue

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
        val input = buildEvaluationInput(
            location = location,
            includeLiveAqi = includeLiveAqi,
            nowEpochMs = nowEpochMs
        )
        return if (input != null) {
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
        val input = buildEvaluationInput(
            location = location,
            includeLiveAqi = config.aqiEnabled && config.includeLiveNearbyAqi,
            nowEpochMs = nowEpochMs
        )
        if (input == null) {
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

    private suspend fun buildEvaluationInput(
        location: Location,
        includeLiveAqi: Boolean,
        nowEpochMs: Long,
    ): ThresholdEvaluationInput? {
        val weather = location.weather
            ?: weatherRepository.getWeatherByLocationId(location.formattedId)
            ?: return null
        val forecastModelName = resolveSourceDisplayName(location.forecastSource)
        val aqiModelName = resolveAqiSourceDisplayName(location)

        val liveStation = if (includeLiveAqi && location.isUsable) {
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

        return ThresholdEvaluationInput(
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
            hourlyPoints = weather.hourlyForecast.map { hourly ->
                HourlyAlertPoint(
                    timestampEpochMs = hourly.date.time,
                    precipitationProbPct = hourly.precipitationProbability?.total?.inPercent,
                    precipitationIntensityMmH = hourly.precipitation?.total?.inMillimeters,
                    uvIndex = hourly.uV?.index,
                    usAqi = hourly.airQuality?.let { UsAqiCalculator.computeUsAqi(it) }
                )
            }
        )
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
    }
}
