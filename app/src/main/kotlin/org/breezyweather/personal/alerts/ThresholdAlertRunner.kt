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
        if (!ThresholdAlertNotifier.hasNotificationPermission(context)) return

        for (location in updatedLocations) {
            val config = store.getConfig(location.formattedId)
            if (!config.enabled) continue

            val weather = location.weather ?: continue
            val forecastModelName = resolveSourceDisplayName(location.forecastSource)
            val aqiModelName = resolveSourceDisplayName(location.airQualitySource ?: location.forecastSource)

            val liveStation = if (config.aqiEnabled && config.includeLiveNearbyAqi && location.isUsable) {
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

            val input = ThresholdEvaluationInput(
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

            val triggers = ThresholdAlertEvaluator.evaluate(input, config) { metric ->
                store.getCooldownRecord(location.formattedId, metric)
            }

            for (trigger in triggers) {
                if (trigger.suppressedByCooldown) continue
                val posted = ThresholdAlertNotifier.notifyTrigger(context, location, trigger)
                if (posted) {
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
    }

    fun resolveSourceDisplayName(sourceId: String): String {
        return sourceManager.getSource(sourceId)?.name ?: sourceId
    }

    companion object {
        private const val LIVE_AQI_TIMEOUT_MS = 8_000L
    }
}
