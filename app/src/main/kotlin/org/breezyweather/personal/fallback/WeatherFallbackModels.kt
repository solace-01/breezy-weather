package org.breezyweather.personal.fallback

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Core weather metrics that can be auto-filled from keyless Open-Meteo when completely absent
 * (`null`) in the primary forecast model.
 */
enum class FallbackMetric(val shortLabel: String) {
    AIR_TEMPERATURE("Air temp"),
    UV_INDEX("UV"),
    PRESSURE("Pressure"),
    PRECIPITATION_PROBABILITY("Rain %"),
    HUMIDITY("Humidity"),
    DEW_POINT("Dew Point"),
    CLOUD_COVER("Cloud cover"),
    VISIBILITY("Visibility"),
}

@Serializable
data class OpenMeteoFallbackResponse(
    val hourly: OpenMeteoFallbackHourly? = null,
    val daily: OpenMeteoFallbackDaily? = null,
    val current: OpenMeteoFallbackCurrent? = null,
)

@Serializable
data class OpenMeteoFallbackHourly(
    val time: List<Long>? = null,
    @SerialName("temperature_2m") val temperature2m: List<Double?>? = null,
    @SerialName("uv_index") val uvIndex: List<Double?>? = null,
    @SerialName("pressure_msl") val pressureMsl: List<Double?>? = null,
    @SerialName("precipitation_probability") val precipitationProbability: List<Double?>? = null,
    @SerialName("relative_humidity_2m") val relativeHumidity2m: List<Double?>? = null,
    @SerialName("dew_point_2m") val dewPoint2m: List<Double?>? = null,
    @SerialName("cloud_cover") val cloudCover: List<Double?>? = null,
    val visibility: List<Double?>? = null,
)

@Serializable
data class OpenMeteoFallbackDaily(
    val time: List<Long>? = null,
    @SerialName("temperature_2m_max") val temperature2mMax: List<Double?>? = null,
    @SerialName("temperature_2m_min") val temperature2mMin: List<Double?>? = null,
    @SerialName("uv_index_max") val uvIndexMax: List<Double?>? = null,
    @SerialName("precipitation_probability_max") val precipitationProbabilityMax: List<Double?>? = null,
)

@Serializable
data class OpenMeteoFallbackCurrent(
    val time: Long? = null,
    @SerialName("temperature_2m") val temperature2m: Double? = null,
    @SerialName("uv_index") val uvIndex: Double? = null,
    @SerialName("pressure_msl") val pressureMsl: Double? = null,
    @SerialName("relative_humidity_2m") val relativeHumidity2m: Double? = null,
    @SerialName("dew_point_2m") val dewPoint2m: Double? = null,
    @SerialName("cloud_cover") val cloudCover: Double? = null,
    val visibility: Double? = null,
)
