package org.breezyweather.sources.personal.ecmwfaifs.json

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class EcmwfAifsResponse(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val current: EcmwfAifsCurrent? = null,
    val hourly: EcmwfAifsHourly? = null,
    val daily: EcmwfAifsDaily? = null,
)

@Serializable
data class EcmwfAifsCurrent(
    val time: Long? = null,
    @SerialName("temperature_2m") val temperature2m: Double? = null,
    @SerialName("apparent_temperature") val apparentTemperature: Double? = null,
    @SerialName("relative_humidity_2m") val relativeHumidity2m: Double? = null,
    @SerialName("dew_point_2m") val dewPoint2m: Double? = null,
    @SerialName("weather_code") val weatherCode: Int? = null,
    @SerialName("wind_speed_10m") val windSpeed10m: Double? = null,
    @SerialName("wind_direction_10m") val windDirection10m: Double? = null,
    @SerialName("cloud_cover") val cloudCover: Double? = null,
    @SerialName("pressure_msl") val pressureMsl: Double? = null,
)

@Serializable
data class EcmwfAifsHourly(
    val time: List<Long>? = null,
    @SerialName("temperature_2m") val temperature2m: List<Double?>? = null,
    @SerialName("apparent_temperature") val apparentTemperature: List<Double?>? = null,
    @SerialName("relative_humidity_2m") val relativeHumidity2m: List<Double?>? = null,
    @SerialName("dew_point_2m") val dewPoint2m: List<Double?>? = null,
    val precipitation: List<Double?>? = null,
    @SerialName("precipitation_probability") val precipitationProbability: List<Double?>? = null,
    @SerialName("weather_code") val weatherCode: List<Int?>? = null,
    @SerialName("wind_speed_10m") val windSpeed10m: List<Double?>? = null,
    @SerialName("wind_direction_10m") val windDirection10m: List<Double?>? = null,
    @SerialName("cloud_cover") val cloudCover: List<Double?>? = null,
    @SerialName("pressure_msl") val pressureMsl: List<Double?>? = null,
    @SerialName("is_day") val isDay: List<Int?>? = null,
)

@Serializable
data class EcmwfAifsDaily(
    val time: List<Long>? = null,
    @SerialName("weather_code") val weatherCode: List<Int?>? = null,
    @SerialName("temperature_2m_max") val temperature2mMax: List<Double?>? = null,
    @SerialName("temperature_2m_min") val temperature2mMin: List<Double?>? = null,
    @SerialName("apparent_temperature_max") val apparentTemperatureMax: List<Double?>? = null,
    @SerialName("apparent_temperature_min") val apparentTemperatureMin: List<Double?>? = null,
    @SerialName("precipitation_sum") val precipitationSum: List<Double?>? = null,
)
