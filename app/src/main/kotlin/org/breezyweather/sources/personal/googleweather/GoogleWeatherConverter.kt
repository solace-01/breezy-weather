package org.breezyweather.sources.personal.googleweather

import breezyweather.domain.weather.model.DailyCloudCover
import breezyweather.domain.weather.model.DailyRelativeHumidity
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.PrecipitationProbability
import breezyweather.domain.weather.model.UV
import breezyweather.domain.weather.model.Wind
import breezyweather.domain.weather.reference.WeatherCode
import breezyweather.domain.weather.wrappers.CurrentWrapper
import breezyweather.domain.weather.wrappers.DailyWrapper
import breezyweather.domain.weather.wrappers.HalfDayWrapper
import breezyweather.domain.weather.wrappers.HourlyWrapper
import breezyweather.domain.weather.wrappers.TemperatureWrapper
import org.breezyweather.common.utils.ISO8601Utils
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDisplayDate
import org.breezyweather.sources.personal.googleweather.json.GoogleForecastDay
import org.breezyweather.sources.personal.googleweather.json.GoogleForecastHour
import org.breezyweather.sources.personal.googleweather.json.GoogleHalfDayForecast
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GooglePrecipitation
import org.breezyweather.sources.personal.googleweather.json.GoogleQpf
import org.breezyweather.sources.personal.googleweather.json.GoogleTemperature
import org.breezyweather.sources.personal.googleweather.json.GoogleVisibility
import org.breezyweather.sources.personal.googleweather.json.GoogleWind
import org.breezyweather.sources.personal.googleweather.json.GoogleWindSpeed
import org.breezyweather.unit.distance.Distance
import org.breezyweather.unit.distance.Distance.Companion.kilometers
import org.breezyweather.unit.distance.Distance.Companion.meters
import org.breezyweather.unit.distance.Distance.Companion.miles
import org.breezyweather.unit.precipitation.Precipitation.Companion.inches
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.pressure.Pressure.Companion.hectopascals
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.speed.Speed
import org.breezyweather.unit.speed.Speed.Companion.kilometersPerHour
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.speed.Speed.Companion.milesPerHour
import org.breezyweather.unit.temperature.Temperature
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.breezyweather.unit.temperature.Temperature.Companion.fahrenheit
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

/**
 * Pure JVM converter for Google Maps Platform Weather API v1 responses.
 */
object GoogleWeatherConverter {

    fun convertCurrent(response: GoogleCurrentConditionsResponse?): CurrentWrapper? {
        if (response == null) return null
        val condition = response.weatherCondition
        return CurrentWrapper(
            weatherText = condition?.description?.text,
            weatherCode = mapWeatherCode(condition?.type),
            temperature = if (response.temperature?.degrees != null || response.feelsLikeTemperature?.degrees != null) {
                TemperatureWrapper(
                    temperature = toTemperature(response.temperature),
                    feelsLike = toTemperature(response.feelsLikeTemperature)
                )
            } else {
                null
            },
            wind = toWind(response.wind),
            uV = response.uvIndex?.let { UV(index = it) },
            relativeHumidity = response.relativeHumidity?.coerceIn(0.0, 100.0)?.percent,
            dewPoint = toTemperature(response.dewPoint),
            pressure = response.airPressure?.meanSeaLevelMillibars?.hectopascals,
            cloudCover = response.cloudCover?.coerceIn(0.0, 100.0)?.percent,
            visibility = toDistance(response.visibility)
        )
    }

    fun convertHourly(hours: List<GoogleForecastHour>?): List<HourlyWrapper> {
        if (hours.isNullOrEmpty()) return emptyList()
        return hours.mapNotNull { hour ->
            val date = parseIsoDate(hour.interval?.startTime) ?: return@mapNotNull null
            HourlyWrapper(
                date = date,
                isDaylight = hour.isDaytime,
                weatherText = hour.weatherCondition?.description?.text,
                weatherCode = mapWeatherCode(hour.weatherCondition?.type),
                temperature = if (hour.temperature?.degrees != null || hour.feelsLikeTemperature?.degrees != null) {
                    TemperatureWrapper(
                        temperature = toTemperature(hour.temperature),
                        feelsLike = toTemperature(hour.feelsLikeTemperature)
                    )
                } else {
                    null
                },
                precipitation = toPrecipitation(hour.precipitation),
                precipitationProbability = toPrecipitationProbability(
                    hour.precipitation,
                    hour.thunderstormProbability
                ),
                wind = toWind(hour.wind),
                uV = hour.uvIndex?.let { UV(index = it) },
                relativeHumidity = hour.relativeHumidity?.coerceIn(0.0, 100.0)?.percent,
                dewPoint = toTemperature(hour.dewPoint),
                pressure = hour.airPressure?.meanSeaLevelMillibars?.hectopascals,
                cloudCover = hour.cloudCover?.coerceIn(0.0, 100.0)?.percent,
                visibility = toDistance(hour.visibility)
            )
        }.sortedBy { it.date.time }
    }

    fun convertDaily(
        days: List<GoogleForecastDay>?,
        timeZone: TimeZone,
    ): List<DailyWrapper> {
        if (days.isNullOrEmpty()) return emptyList()
        return days.mapNotNull { day ->
            val date = resolveDisplayDate(day.displayDate, day.interval?.startTime, timeZone)
                ?: return@mapNotNull null

            val avgHumidity = listOfNotNull(
                day.daytimeForecast?.relativeHumidity,
                day.nighttimeForecast?.relativeHumidity
            ).takeIf { it.isNotEmpty() }?.average()

            val avgCloudCover = listOfNotNull(
                day.daytimeForecast?.cloudCover,
                day.nighttimeForecast?.cloudCover
            ).takeIf { it.isNotEmpty() }?.average()

            DailyWrapper(
                date = date,
                day = toHalfDay(
                    halfDay = day.daytimeForecast,
                    temp = day.maxTemperature,
                    feelsLike = day.maxFeelsLikeTemperature
                ),
                night = toHalfDay(
                    halfDay = day.nighttimeForecast,
                    temp = day.minTemperature,
                    feelsLike = day.minFeelsLikeTemperature
                ),
                uV = day.daytimeForecast?.uvIndex?.let { UV(index = it) },
                relativeHumidity = avgHumidity?.coerceIn(0.0, 100.0)?.let {
                    DailyRelativeHumidity(average = it.percent)
                },
                cloudCover = avgCloudCover?.coerceIn(0.0, 100.0)?.let {
                    DailyCloudCover(average = it.percent)
                }
            )
        }.sortedBy { it.date.time }
    }

    fun convertMinutely(response: GoogleMinutelyForecastResponse?): List<Minutely> {
        val raw = response?.forecastMinutes.orEmpty()
        if (raw.isEmpty()) return emptyList()

        val parsed = raw.mapNotNull { item ->
            val start = parseIsoDate(item.interval?.startTime) ?: return@mapNotNull null
            val end = parseIsoDate(item.interval?.endTime)
            val rate = toQpfUnit(item.precipitationRate ?: item.precipitation?.qpf)
            Triple(start, end, rate)
        }.sortedBy { it.first.time }

        if (parsed.isEmpty()) return emptyList()

        return parsed.mapIndexed { idx, (start, end, rate) ->
            val intervalMin = when {
                end != null && end.time > start.time -> {
                    ((end.time - start.time).toDouble() / 1.minutes.inWholeMilliseconds).roundToInt()
                        .coerceAtLeast(1)
                }
                idx < parsed.lastIndex -> {
                    ((parsed[idx + 1].first.time - start.time).toDouble() / 1.minutes.inWholeMilliseconds)
                        .roundToInt().coerceAtLeast(1)
                }
                idx > 0 -> {
                    ((start.time - parsed[idx - 1].first.time).toDouble() / 1.minutes.inWholeMilliseconds)
                        .roundToInt().coerceAtLeast(1)
                }
                else -> 5
            }
            Minutely(
                date = start,
                minuteInterval = intervalMin,
                precipitationIntensity = rate
            )
        }
    }

    private fun toHalfDay(
        halfDay: GoogleHalfDayForecast?,
        temp: GoogleTemperature?,
        feelsLike: GoogleTemperature?,
    ): HalfDayWrapper? {
        if (halfDay == null && temp?.degrees == null && feelsLike?.degrees == null) return null
        return HalfDayWrapper(
            weatherText = halfDay?.weatherCondition?.description?.text,
            weatherCode = mapWeatherCode(halfDay?.weatherCondition?.type),
            temperature = if (temp?.degrees != null || feelsLike?.degrees != null) {
                TemperatureWrapper(
                    temperature = toTemperature(temp),
                    feelsLike = toTemperature(feelsLike)
                )
            } else {
                null
            },
            precipitation = toPrecipitation(halfDay?.precipitation),
            precipitationProbability = toPrecipitationProbability(
                halfDay?.precipitation,
                halfDay?.thunderstormProbability
            ),
            wind = toWind(halfDay?.wind)
        )
    }

    private fun toPrecipitation(precip: GooglePrecipitation?): Precipitation? {
        val total = toQpfUnit(precip?.qpf)
        val snow = toQpfUnit(precip?.snowQpf)
        if (total == null && snow == null) return null
        val precipType = precip?.probability?.type?.uppercase(Locale.US)
        val rain = if (precipType == "RAIN" || precipType == "RAIN_AND_SNOW") total else null
        return Precipitation(
            total = total,
            rain = rain,
            snow = snow
        )
    }

    private fun toPrecipitationProbability(
        precip: GooglePrecipitation?,
        thunderstormProbability: Double?,
    ): PrecipitationProbability? {
        val totalPct = precip?.probability?.percent?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
        val thunderPct = thunderstormProbability?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
        if (totalPct == null && thunderPct == null) return null
        val type = precip?.probability?.type?.uppercase(Locale.US)
        return PrecipitationProbability(
            total = totalPct?.percent,
            thunderstorm = thunderPct?.percent,
            rain = if (type == "RAIN") totalPct?.percent else null,
            snow = if (type == "SNOW") totalPct?.percent else null,
            ice = if (type == "FREEZING_RAIN" || type == "SLEET") totalPct?.percent else null
        )
    }

    private fun toWind(wind: GoogleWind?): Wind? {
        val speed = toSpeed(wind?.speed)
        val gusts = toSpeed(wind?.gust)
        val degree = wind?.direction?.degrees?.takeIf { it.isFinite() }
        if (speed == null && gusts == null && degree == null) return null
        return Wind(
            degree = degree,
            speed = speed,
            gusts = gusts
        )
    }

    internal fun toTemperature(temp: GoogleTemperature?): Temperature? {
        val degrees = temp?.degrees?.takeIf { it.isFinite() } ?: return null
        return when (temp.unit?.uppercase(Locale.US)) {
            "FAHRENHEIT" -> degrees.fahrenheit
            else -> degrees.celsius
        }
    }

    internal fun toSpeed(speed: GoogleWindSpeed?): Speed? {
        val value = speed?.value?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        return when (speed.unit?.uppercase(Locale.US)) {
            "METERS_PER_SECOND" -> value.metersPerSecond
            "MILES_PER_HOUR" -> value.milesPerHour
            else -> value.kilometersPerHour
        }
    }

    internal fun toQpfUnit(qpf: GoogleQpf?): org.breezyweather.unit.precipitation.Precipitation? {
        val qty = qpf?.quantity?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        return when (qpf.unit?.uppercase(Locale.US)) {
            "INCHES" -> qty.inches
            else -> qty.millimeters
        }
    }

    internal fun toDistance(visibility: GoogleVisibility?): Distance? {
        val dist = visibility?.distance?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        return when (visibility.unit?.uppercase(Locale.US)) {
            "METERS" -> dist.meters
            "MILES" -> dist.miles
            else -> dist.kilometers
        }
    }

    private fun resolveDisplayDate(
        displayDate: GoogleDisplayDate?,
        fallbackIso: String?,
        timeZone: TimeZone,
    ): Date? {
        val year = displayDate?.year
        val month = displayDate?.month
        val day = displayDate?.day
        if (year != null && month != null && day != null) {
            return Calendar.getInstance(timeZone, Locale.US).apply {
                clear()
                set(year, month - 1, day, 0, 0, 0)
            }.time
        }
        return parseIsoDate(fallbackIso)
    }

    private fun parseIsoDate(raw: String?): Date? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { ISO8601Utils.parse(trimmed) }.getOrNull()
    }

    internal fun mapWeatherCode(type: String?): WeatherCode? {
        return when (type?.uppercase(Locale.US)) {
            "CLEAR", "MOSTLY_CLEAR" -> WeatherCode.CLEAR
            "PARTLY_CLOUDY" -> WeatherCode.PARTLY_CLOUDY
            "MOSTLY_CLOUDY", "CLOUDY" -> WeatherCode.CLOUDY
            "WINDY" -> WeatherCode.WIND
            "WIND_AND_RAIN",
            "LIGHT_RAIN_SHOWERS",
            "CHANCE_OF_SHOWERS",
            "SCATTERED_SHOWERS",
            "RAIN_SHOWERS",
            "HEAVY_RAIN_SHOWERS",
            "LIGHT_TO_MODERATE_RAIN",
            "MODERATE_TO_HEAVY_RAIN",
            "RAIN",
            "LIGHT_RAIN",
            "HEAVY_RAIN",
            "RAIN_PERIODICALLY_HEAVY",
            -> WeatherCode.RAIN
            "LIGHT_SNOW_SHOWERS",
            "CHANCE_OF_SNOW_SHOWERS",
            "SCATTERED_SNOW_SHOWERS",
            "SNOW_SHOWERS",
            "HEAVY_SNOW_SHOWERS",
            "LIGHT_TO_MODERATE_SNOW",
            "MODERATE_TO_HEAVY_SNOW",
            "SNOW",
            "LIGHT_SNOW",
            "HEAVY_SNOW",
            "SNOWSTORM",
            "SNOW_PERIODICALLY_HEAVY",
            "HEAVY_SNOW_STORM",
            "BLOWING_SNOW",
            -> WeatherCode.SNOW
            "RAIN_AND_SNOW" -> WeatherCode.SLEET
            "HAIL", "HAIL_SHOWERS" -> WeatherCode.HAIL
            "THUNDERSTORM",
            "THUNDERSHOWER",
            "LIGHT_THUNDERSTORM_RAIN",
            "SCATTERED_THUNDERSTORMS",
            "HEAVY_THUNDERSTORM",
            -> WeatherCode.THUNDERSTORM
            else -> null
        }
    }
}
