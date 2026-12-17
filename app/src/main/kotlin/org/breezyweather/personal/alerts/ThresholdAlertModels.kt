package org.breezyweather.personal.alerts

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
data class LocationAlertConfig(
    val locationId: String,
    val enabled: Boolean = false,
    val rainEnabled: Boolean = true,
    val rainMatchMode: RainMatchMode = RainMatchMode.EITHER,
    val rainProbThresholdPct: Int = 70,
    val rainIntensityThresholdMmH: Double = 5.0,
    val uvEnabled: Boolean = true,
    val uvThreshold: Double = 8.0,
    val aqiEnabled: Boolean = true,
    val aqiThresholdUs: Int = 100,
    val includeLiveNearbyAqi: Boolean = true,
    val cooldownHours: Int = 6,
)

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
)

data class LiveAlertCheckResult(
    val peaks: Next12hPeakSnapshot,
    val triggers: List<ThresholdAlertTrigger>,
    val postedCount: Int,
    val summary: String,
    val checkedAtEpochMs: Long,
    val permissionDenied: Boolean = false,
)
