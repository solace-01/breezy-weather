package org.breezyweather.sources.personal.googleweather

import breezyweather.domain.weather.model.Alert
import breezyweather.domain.weather.model.DailyCloudCover
import breezyweather.domain.weather.model.DailyRelativeHumidity
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.PrecipitationProbability
import breezyweather.domain.weather.model.UV
import breezyweather.domain.weather.model.Wind
import breezyweather.domain.weather.reference.AlertSeverity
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
import org.breezyweather.sources.personal.googleweather.json.GoogleIceThickness
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GooglePrecipitation
import org.breezyweather.sources.personal.googleweather.json.GooglePublicAlert
import org.breezyweather.sources.personal.googleweather.json.GooglePublicAlertsResponse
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
        val weatherText = condition?.description?.text
        val weatherCode = mapWeatherCode(condition?.type)
        val temp = toTemperature(response.temperature)
        val feelsLike = toTemperature(
            response.feelsLikeTemperature ?: response.heatIndex ?: response.windChill
        )
        val temperature = if (temp != null || feelsLike != null) {
            TemperatureWrapper(
                temperature = temp,
                feelsLike = feelsLike
            )
        } else {
            null
        }
        val wind = toWind(response.wind)
        val uV = response.uvIndex?.takeIf { it.isFinite() && it >= 0.0 }?.let { UV(index = it) }
        val relativeHumidity = response.relativeHumidity?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.percent
        val dewPoint = toTemperature(response.dewPoint)
        val pressure = response.airPressure?.meanSeaLevelMillibars
            ?.takeIf { it.isFinite() && it > 0.0 }
            ?.hectopascals
        val cloudCover = response.cloudCover?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.percent
        val visibility = toDistance(response.visibility)

        if (weatherText == null &&
            weatherCode == null &&
            temperature == null &&
            wind == null &&
            uV == null &&
            relativeHumidity == null &&
            dewPoint == null &&
            pressure == null &&
            cloudCover == null &&
            visibility == null
        ) {
            return null
        }

        return CurrentWrapper(
            weatherText = weatherText,
            weatherCode = weatherCode,
            temperature = temperature,
            wind = wind,
            uV = uV,
            relativeHumidity = relativeHumidity,
            dewPoint = dewPoint,
            pressure = pressure,
            cloudCover = cloudCover,
            visibility = visibility
        )
    }

    fun convertHourly(hours: List<GoogleForecastHour>?): List<HourlyWrapper> {
        if (hours.isNullOrEmpty()) return emptyList()
        return hours.mapNotNull { hour ->
            val date = parseIsoDate(hour.interval?.startTime) ?: return@mapNotNull null
            val temp = toTemperature(hour.temperature)
            val feelsLike = toTemperature(
                hour.feelsLikeTemperature ?: hour.heatIndex ?: hour.windChill
            )
            HourlyWrapper(
                date = date,
                isDaylight = hour.isDaytime,
                weatherText = hour.weatherCondition?.description?.text,
                weatherCode = mapWeatherCode(hour.weatherCondition?.type),
                temperature = if (temp != null || feelsLike != null) {
                    TemperatureWrapper(
                        temperature = temp,
                        feelsLike = feelsLike
                    )
                } else {
                    null
                },
                precipitation = toPrecipitation(hour.precipitation, hour.iceThickness),
                precipitationProbability = toPrecipitationProbability(
                    hour.precipitation,
                    hour.thunderstormProbability
                ),
                wind = toWind(hour.wind),
                uV = hour.uvIndex?.takeIf { it.isFinite() && it >= 0.0 }?.let { UV(index = it) },
                relativeHumidity = hour.relativeHumidity?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.percent,
                dewPoint = toTemperature(hour.dewPoint),
                pressure = hour.airPressure?.meanSeaLevelMillibars
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.hectopascals,
                cloudCover = hour.cloudCover?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.percent,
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

            val dayHalf = day.daytimeForecast ?: day.fullDayForecast
            val nightHalf = day.nighttimeForecast

            val avgHumidity = listOfNotNull(
                dayHalf?.relativeHumidity,
                nightHalf?.relativeHumidity
            ).filter { it.isFinite() }.takeIf { it.isNotEmpty() }?.average()

            val avgCloudCover = listOfNotNull(
                dayHalf?.cloudCover,
                nightHalf?.cloudCover
            ).filter { it.isFinite() }.takeIf { it.isNotEmpty() }?.average()

            val maxUv = listOfNotNull(
                day.daytimeForecast?.uvIndex,
                day.nighttimeForecast?.uvIndex,
                day.fullDayForecast?.uvIndex
            ).filter { it.isFinite() && it >= 0.0 }.maxOrNull()

            DailyWrapper(
                date = date,
                day = toHalfDay(
                    halfDay = dayHalf,
                    temp = day.maxTemperature,
                    feelsLike = day.maxFeelsLikeTemperature ?: day.maxHeatIndex
                ),
                night = toHalfDay(
                    halfDay = nightHalf,
                    temp = day.minTemperature,
                    feelsLike = day.minFeelsLikeTemperature
                ),
                uV = maxUv?.let { UV(index = it) },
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
            val rate = toQpfUnit(
                item.precipitationRate ?: item.precipitationQuantity ?: item.precipitation?.qpf
            )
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

    fun convertHourlyToShortRangeMinutely(hours: List<GoogleForecastHour>?): List<Minutely> {
        if (hours.isNullOrEmpty()) return emptyList()
        return hours
            .take(12)
            .mapNotNull { hour ->
                val start = parseIsoDate(hour.interval?.startTime) ?: return@mapNotNull null
                val precip = toPrecipitation(hour.precipitation, hour.iceThickness)?.total
                    ?: return@mapNotNull null
                Minutely(
                    date = start,
                    minuteInterval = 60,
                    precipitationIntensity = precip
                )
            }
            .sortedBy { it.date.time }
    }

    fun convertAlerts(response: GooglePublicAlertsResponse?): List<Alert> {
        val raw = response?.weatherAlerts.orEmpty()
        if (raw.isEmpty()) return emptyList()

        return raw.mapNotNull { alert ->
            val headline = alert.alertTitle?.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: formatEventType(alert.eventType)
            val description = alert.description?.trim()?.takeIf { it.isNotEmpty() }
            if (headline == null && description == null) return@mapNotNull null

            val severity = mapAlertSeverity(alert.severity)
            val alertId = alert.alertId?.trim()?.takeIf { it.isNotEmpty() }
                ?: "${headline.orEmpty()}_${alert.eventType.orEmpty()}_${alert.startTime.orEmpty()}".hashCode().toString()
            val source = alert.dataSource?.name?.trim()?.takeIf { it.isNotEmpty() }
                ?: alert.dataSource?.authority?.trim()?.takeIf { it.isNotEmpty() }
                ?: alert.publisher?.trim()?.takeIf { it.isNotEmpty() }

            Alert(
                alertId = alertId,
                startDate = parseIsoDate(alert.startTime),
                endDate = parseIsoDate(alert.expirationTime),
                headline = headline,
                description = description,
                instruction = alert.instruction?.trim()?.takeIf { it.isNotEmpty() },
                source = source,
                severity = severity,
                color = Alert.colorFromSeverity(severity)
            )
        }
    }

    private fun mapAlertSeverity(raw: String?): AlertSeverity {
        return when (raw?.trim()?.uppercase(Locale.US)) {
            "EXTREME" -> AlertSeverity.EXTREME
            "SEVERE" -> AlertSeverity.SEVERE
            "MODERATE" -> AlertSeverity.MODERATE
            "MINOR" -> AlertSeverity.MINOR
            else -> AlertSeverity.UNKNOWN
        }
    }

    private fun formatEventType(eventType: String?): String? {
        val cleaned = eventType?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return cleaned
            .lowercase(Locale.US)
            .replace('_', ' ')
            .replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
    }

    private fun toHalfDay(
        halfDay: GoogleHalfDayForecast?,
        temp: GoogleTemperature?,
        feelsLike: GoogleTemperature?,
    ): HalfDayWrapper? {
        val mappedTemp = toTemperature(temp)
        val mappedFeelsLike = toTemperature(feelsLike)
        if (halfDay == null && mappedTemp == null && mappedFeelsLike == null) return null
        return HalfDayWrapper(
            weatherText = halfDay?.weatherCondition?.description?.text,
            weatherCode = mapWeatherCode(halfDay?.weatherCondition?.type),
            temperature = if (mappedTemp != null || mappedFeelsLike != null) {
                TemperatureWrapper(
                    temperature = mappedTemp,
                    feelsLike = mappedFeelsLike
                )
            } else {
                null
            },
            precipitation = toPrecipitation(halfDay?.precipitation, halfDay?.iceThickness),
            precipitationProbability = toPrecipitationProbability(
                halfDay?.precipitation,
                halfDay?.thunderstormProbability
            ),
            wind = toWind(halfDay?.wind)
        )
    }

    private fun toPrecipitation(
        precip: GooglePrecipitation?,
        iceThickness: GoogleIceThickness? = null,
    ): Precipitation? {
        val total = toQpfUnit(precip?.qpf)
        val snow = toQpfUnit(precip?.snowQpf)
        val iceFromThickness = toIceUnit(iceThickness)
        val precipType = precip?.probability?.type?.uppercase(Locale.US)
        val rain = when (precipType) {
            "RAIN", "LIGHT_RAIN", "HEAVY_RAIN", "RAIN_AND_SNOW" -> total
            else -> null
        }
        val ice = iceFromThickness ?: when (precipType) {
            "FREEZING_RAIN", "SLEET", "PRECIPITATION_TYPE_HAIL", "HAIL" -> total
            else -> null
        }
        if (total == null && rain == null && snow == null && ice == null) return null
        return Precipitation(
            total = total ?: snow ?: ice,
            rain = rain,
            snow = snow,
            ice = ice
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
            rain = if (type in setOf("RAIN", "LIGHT_RAIN", "HEAVY_RAIN", "RAIN_AND_SNOW")) {
                totalPct?.percent
            } else {
                null
            },
            snow = if (type == "SNOW" || type == "RAIN_AND_SNOW") totalPct?.percent else null,
            ice = if (type in setOf("FREEZING_RAIN", "SLEET", "PRECIPITATION_TYPE_HAIL", "HAIL")) {
                totalPct?.percent
            } else {
                null
            }
        )
    }

    internal fun toIceUnit(ice: GoogleIceThickness?): org.breezyweather.unit.precipitation.Precipitation? {
        val thickness = ice?.thickness?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        return when (ice.unit?.uppercase(Locale.US)) {
            "INCHES" -> thickness.inches
            else -> thickness.millimeters
        }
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
        val normalized = type?.trim()?.uppercase(Locale.US) ?: return null
        return when (normalized) {
            "CLEAR", "MOSTLY_CLEAR" -> WeatherCode.CLEAR
            "PARTLY_CLOUDY" -> WeatherCode.PARTLY_CLOUDY
            "MOSTLY_CLOUDY", "CLOUDY" -> WeatherCode.CLOUDY
            "WINDY", "SQUALLS" -> WeatherCode.WIND
            "FOG", "MIST" -> WeatherCode.FOG
            "HAZE", "SMOKE", "DUST" -> WeatherCode.HAZE
            "WIND_AND_RAIN",
            "DRIZZLE",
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
            "RAIN_AND_SNOW", "FREEZING_RAIN", "SLEET" -> WeatherCode.SLEET
            "HAIL", "HAIL_SHOWERS" -> WeatherCode.HAIL
            "THUNDERSTORM",
            "THUNDERSHOWER",
            "ISOLATED_THUNDERSTORMS",
            "CHANCE_OF_THUNDERSTORM",
            "LIGHT_THUNDERSTORM_RAIN",
            "SCATTERED_THUNDERSTORMS",
            "HEAVY_THUNDERSTORM",
            "THUNDERSTORM_WITH_HAIL",
            "TROPICAL_STORM",
            "HURRICANE",
            "TORNADO",
            -> WeatherCode.THUNDERSTORM
            else -> when {
                "THUNDER" in normalized || "TROPICAL_STORM" in normalized || "HURRICANE" in normalized ->
                    WeatherCode.THUNDERSTORM
                "HAIL" in normalized -> WeatherCode.HAIL
                "SLEET" in normalized || "FREEZING_RAIN" in normalized || "RAIN_AND_SNOW" in normalized ->
                    WeatherCode.SLEET
                "SNOW" in normalized -> WeatherCode.SNOW
                "RAIN" in normalized || "SHOWER" in normalized || "DRIZZLE" in normalized ->
                    WeatherCode.RAIN
                "FOG" in normalized || "MIST" in normalized -> WeatherCode.FOG
                "HAZE" in normalized || "SMOKE" in normalized || "DUST" in normalized -> WeatherCode.HAZE
                "WIND" in normalized -> WeatherCode.WIND
                "PARTLY_CLOUDY" in normalized -> WeatherCode.PARTLY_CLOUDY
                "CLOUD" in normalized -> WeatherCode.CLOUDY
                "CLEAR" in normalized -> WeatherCode.CLEAR
                else -> null
            }
        }
    }
}
