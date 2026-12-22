package org.breezyweather.personal.alerts

import breezyweather.domain.weather.reference.WeatherCode
import kotlinx.serialization.Serializable

@Serializable
enum class ThresholdMetricType(val key: String) {
    RAIN("rain"),
    UV("uv"),
    AQI("aqi"),
}

@Serializable
enum class RainMatchMode(val key: String) {
    EITHER("either"),
    BOTH("both"),
}

@Serializable
enum class DualModelTriggerMode(val key: String) {
    EITHER("either"),
    BOTH("both"),
}

@Serializable
data class LocationAlertConfig(
    val locationId: String,
    val enabled: Boolean = false,
    val rainEnabled: Boolean = true,
    val rainMatchMode: RainMatchMode = RainMatchMode.EITHER,
    val rainProbThresholdPct: Int = 70,
    val rainIntensityThresholdMmH: Double = 5.0,
    val rainPrimaryModelId: String = DEFAULT_RAIN_PRIMARY_MODEL_ID,
    val rainSecondaryModelId: String = DEFAULT_RAIN_SECONDARY_MODEL_ID,
    val rainDualModelMode: DualModelTriggerMode = DualModelTriggerMode.EITHER,
    val rainMinAmountGuardMmH: Double = DEFAULT_RAIN_MIN_GUARD_MM_H,
    val uvEnabled: Boolean = true,
    val uvThreshold: Double = 8.0,
    val aqiEnabled: Boolean = true,
    val aqiThresholdUs: Int = 100,
    val includeLiveNearbyAqi: Boolean = true,
    val cooldownHours: Int = 6,
    val compactDailySummaryEnabled: Boolean = false,
) {
    companion object {
        const val DEFAULT_RAIN_PRIMARY_MODEL_ID = "panahon_atmo"
        const val DEFAULT_RAIN_SECONDARY_MODEL_ID = "google_metnet"
        const val RAIN_MODEL_NONE = "none"
        const val DEFAULT_RAIN_MIN_GUARD_MM_H = 0.5
    }
}

@Serializable
data class AlertCooldownRecord(
    val lastNotifiedEpochMs: Long,
    val lastPeakValue: Double,
    val lastSecondaryPeakValue: Double? = null,
    val lastEventWindowEpochMs: Long? = null,
)

data class HourlyAlertPoint(
    val timestampEpochMs: Long,
    val precipitationProbPct: Double? = null,
    val precipitationIntensityMmH: Double? = null,
    val uvIndex: Double? = null,
    val usAqi: Int? = null,
    val weatherCode: WeatherCode? = null,
)

data class RainModelSeries(
    val modelId: String,
    val modelName: String,
    val shortName: String,
    val hourlyPoints: List<HourlyAlertPoint>,
    val probSourceName: String? = null,
    val fetchFailed: Boolean = false,
)

data class RainModelPeakReading(
    val modelId: String,
    val modelName: String,
    val shortName: String,
    val peakIntensityMmH: Double? = null,
    val peakProbPct: Int? = null,
    val probSourceName: String? = null,
    val peakTimestampEpochMs: Long? = null,
    val triggered: Boolean = false,
    val fetchFailed: Boolean = false,
)

data class RainModelOption(
    val modelId: String,
    val displayName: String,
    val shortName: String,
    val isConfigured: Boolean = true,
)

data class ThresholdEvaluationInput(
    val locationId: String,
    val locationName: String,
    val forecastModelName: String,
    val aqiModelName: String,
    val timeZoneId: String,
    val nowEpochMs: Long,
    val currentUvIndex: Double? = null,
    val currentUsAqi: Int? = null,
    val liveNearbyUsAqi: Int? = null,
    val liveNearbyStationName: String? = null,
    val hourlyPoints: List<HourlyAlertPoint> = emptyList(),
    val rainPrimarySeries: RainModelSeries? = null,
    val rainSecondarySeries: RainModelSeries? = null,
    val rainProbFallbackSourceName: String? = null,
    val uvFallbackSourceName: String? = null,
)

data class ThresholdAlertTrigger(
    val locationId: String,
    val locationName: String,
    val metricType: ThresholdMetricType,
    val modelName: String,
    val peakValue: Double,
    val secondaryPeakValue: Double? = null,
    val peakTimestampEpochMs: Long,
    val isCurrent: Boolean,
    val isLiveAqiStation: Boolean = false,
    val suppressedByCooldown: Boolean = false,
    val severityJumpOverride: Boolean = false,
    val windowStartEpochMs: Long = peakTimestampEpochMs,
    val windowEndEpochMs: Long = peakTimestampEpochMs,
    val matchedRuleText: String = "",
    val rainPrimaryReading: RainModelPeakReading? = null,
    val rainSecondaryReading: RainModelPeakReading? = null,
    val dualModelMode: DualModelTriggerMode? = null,
    val postPeakHint: String? = null,
    val honestSourceAttribution: String = modelName,
)

@Serializable
data class AlertCheckStatus(
    val lastCheckedEpochMs: Long = 0L,
    val lastSummary: String = "",
)

data class Next12hPeakSnapshot(
    val maxRainMmH: Double? = null,
    val maxRainProbPct: Int? = null,
    val maxUv: Double? = null,
    val maxUsAqi: Int? = null,
    val forecastModelName: String = "",
    val aqiModelName: String = "",
    val hasWeatherData: Boolean = false,
    val primaryRainModelShortName: String = "",
    val secondaryRainModelShortName: String? = null,
    val secondaryMaxRainMmH: Double? = null,
    val secondaryMaxRainProbPct: Int? = null,
    val rainProbFallbackSource: String? = null,
)

data class LiveAlertCheckResult(
    val peaks: Next12hPeakSnapshot,
    val triggers: List<ThresholdAlertTrigger>,
    val postedCount: Int,
    val summary: String,
    val checkedAtEpochMs: Long,
    val permissionDenied: Boolean = false,
)
