package org.breezyweather.sources.personal.googleweather.json

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
data class GoogleTimeZone(
    val id: String? = null,
)

@Serializable
data class GoogleInterval(
    val startTime: String? = null,
    val endTime: String? = null,
)

@Serializable
data class GoogleDisplayDate(
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null,
)

@Serializable
data class GoogleLocalizedText(
    val text: String? = null,
    val languageCode: String? = null,
)

@Serializable
data class GoogleWeatherCondition(
    val iconBaseUri: String? = null,
    val description: GoogleLocalizedText? = null,
    val type: String? = null,
)

@Serializable
data class GoogleTemperature(
    val degrees: Double? = null,
    val unit: String? = null,
)

@Serializable
data class GooglePrecipitationProbability(
    val percent: Double? = null,
    val type: String? = null,
)

@Serializable
data class GoogleQpf(
    val quantity: Double? = null,
    val unit: String? = null,
)

@Serializable
data class GooglePrecipitation(
    val probability: GooglePrecipitationProbability? = null,
    val qpf: GoogleQpf? = null,
    val snowQpf: GoogleQpf? = null,
)

@Serializable
data class GoogleWindDirection(
    val degrees: Double? = null,
    val cardinal: String? = null,
)

@Serializable
data class GoogleWindSpeed(
    val value: Double? = null,
    val unit: String? = null,
)

@Serializable
data class GoogleWind(
    val direction: GoogleWindDirection? = null,
    val speed: GoogleWindSpeed? = null,
    val gust: GoogleWindSpeed? = null,
)

@Serializable
data class GoogleAirPressure(
    val meanSeaLevelMillibars: Double? = null,
)

@Serializable
data class GoogleVisibility(
    val distance: Double? = null,
    val unit: String? = null,
)

@Serializable
data class GoogleIceThickness(
    val thickness: Double? = null,
    val unit: String? = null,
)

@Serializable
data class GoogleSunEvents(
    @JsonNames("sunriseTime", "sunRiseTime")
    val sunriseTime: String? = null,
    @JsonNames("sunsetTime", "sunSetTime")
    val sunsetTime: String? = null,
)

@Serializable
data class GoogleCurrentConditionsResponse(
    val currentTime: String? = null,
    val timeZone: GoogleTimeZone? = null,
    val isDaytime: Boolean? = null,
    val weatherCondition: GoogleWeatherCondition? = null,
    val temperature: GoogleTemperature? = null,
    val feelsLikeTemperature: GoogleTemperature? = null,
    val dewPoint: GoogleTemperature? = null,
    val heatIndex: GoogleTemperature? = null,
    val windChill: GoogleTemperature? = null,
    val wetBulbTemperature: GoogleTemperature? = null,
    val relativeHumidity: Double? = null,
    val uvIndex: Double? = null,
    val precipitation: GooglePrecipitation? = null,
    val iceThickness: GoogleIceThickness? = null,
    val thunderstormProbability: Double? = null,
    val airPressure: GoogleAirPressure? = null,
    val wind: GoogleWind? = null,
    val visibility: GoogleVisibility? = null,
    val cloudCover: Double? = null,
)

@Serializable
data class GoogleHourlyForecastResponse(
    val forecastHours: List<GoogleForecastHour>? = null,
    val nextPageToken: String? = null,
    val timeZone: GoogleTimeZone? = null,
)

@Serializable
data class GoogleForecastHour(
    val interval: GoogleInterval? = null,
    val isDaytime: Boolean? = null,
    val weatherCondition: GoogleWeatherCondition? = null,
    val temperature: GoogleTemperature? = null,
    val feelsLikeTemperature: GoogleTemperature? = null,
    val dewPoint: GoogleTemperature? = null,
    val heatIndex: GoogleTemperature? = null,
    val windChill: GoogleTemperature? = null,
    val wetBulbTemperature: GoogleTemperature? = null,
    val relativeHumidity: Double? = null,
    val uvIndex: Double? = null,
    val precipitation: GooglePrecipitation? = null,
    val iceThickness: GoogleIceThickness? = null,
    val thunderstormProbability: Double? = null,
    val airPressure: GoogleAirPressure? = null,
    val wind: GoogleWind? = null,
    val visibility: GoogleVisibility? = null,
    val cloudCover: Double? = null,
)

@Serializable
data class GoogleDailyForecastResponse(
    val forecastDays: List<GoogleForecastDay>? = null,
    val timeZone: GoogleTimeZone? = null,
)

@Serializable
data class GoogleHalfDayForecast(
    val weatherCondition: GoogleWeatherCondition? = null,
    val relativeHumidity: Double? = null,
    val uvIndex: Double? = null,
    val precipitation: GooglePrecipitation? = null,
    val iceThickness: GoogleIceThickness? = null,
    val thunderstormProbability: Double? = null,
    val wind: GoogleWind? = null,
    val cloudCover: Double? = null,
)

@Serializable
data class GoogleForecastDay(
    val interval: GoogleInterval? = null,
    val displayDate: GoogleDisplayDate? = null,
    val daytimeForecast: GoogleHalfDayForecast? = null,
    val nighttimeForecast: GoogleHalfDayForecast? = null,
    val fullDayForecast: GoogleHalfDayForecast? = null,
    val maxTemperature: GoogleTemperature? = null,
    val minTemperature: GoogleTemperature? = null,
    @JsonNames("maxFeelsLikeTemperature", "feelsLikeMaxTemperature")
    val maxFeelsLikeTemperature: GoogleTemperature? = null,
    @JsonNames("minFeelsLikeTemperature", "feelsLikeMinTemperature")
    val minFeelsLikeTemperature: GoogleTemperature? = null,
    val maxHeatIndex: GoogleTemperature? = null,
    val sunEvents: GoogleSunEvents? = null,
)

@Serializable
data class GoogleMinutelyForecastResponse(
    @JsonNames("forecastMinutes", "intervals", "minutelyForecast")
    val forecastMinutes: List<GoogleForecastMinute>? = null,
)

@Serializable
data class GoogleForecastMinute(
    val interval: GoogleInterval? = null,
    val precipitation: GooglePrecipitation? = null,
    @JsonNames("precipitationRate", "precipitationIntensity")
    val precipitationRate: GoogleQpf? = null,
    val precipitationQuantity: GoogleQpf? = null,
)

@Serializable
data class GoogleAlertDataSource(
    val name: String? = null,
    val authority: String? = null,
)

@Serializable
data class GooglePublicAlert(
    val alertId: String? = null,
    val alertTitle: GoogleLocalizedText? = null,
    val eventType: String? = null,
    val areaName: String? = null,
    val severity: String? = null,
    val urgency: String? = null,
    val certainty: String? = null,
    val startTime: String? = null,
    val expirationTime: String? = null,
    val description: String? = null,
    val instruction: String? = null,
    val publisher: String? = null,
    val dataSource: GoogleAlertDataSource? = null,
)

@Serializable
data class GooglePublicAlertsResponse(
    val weatherAlerts: List<GooglePublicAlert>? = null,
    val nextPageToken: String? = null,
    val regionCode: String? = null,
)
