package org.breezyweather.sources.personal.ecmwfaifs

import breezyweather.domain.weather.model.DailyCloudCover
import breezyweather.domain.weather.model.DailyDewPoint
import breezyweather.domain.weather.model.DailyPressure
import breezyweather.domain.weather.model.DailyRelativeHumidity
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.PrecipitationProbability
import breezyweather.domain.weather.model.Wind
import breezyweather.domain.weather.reference.WeatherCode
import breezyweather.domain.weather.wrappers.CurrentWrapper
import breezyweather.domain.weather.wrappers.DailyWrapper
import breezyweather.domain.weather.wrappers.HalfDayWrapper
import breezyweather.domain.weather.wrappers.HourlyWrapper
import breezyweather.domain.weather.wrappers.TemperatureWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import org.breezyweather.sources.personal.ecmwfaifs.json.EcmwfAifsCurrent
import org.breezyweather.sources.personal.ecmwfaifs.json.EcmwfAifsResponse
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.pressure.Pressure.Companion.hectopascals
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Pure JVM converter mapping Open-Meteo `ecmwf_aifs025_single` JSON into Breezy Weather wrappers.
 */
object EcmwfAifsConverter {

    fun convert(
        response: EcmwfAifsResponse,
        timeZone: TimeZone,
    ): WeatherWrapper {
        val hourlyList = convertHourly(response)
        val dailyList = convertDaily(response, hourlyList, timeZone)
        val current = convertCurrent(response.current, hourlyList)
        return WeatherWrapper(
            dailyForecast = dailyList,
            hourlyForecast = hourlyList,
            current = current
        )
    }

    private fun convertHourly(response: EcmwfAifsResponse): List<HourlyWrapper> {
        val h = response.hourly ?: return emptyList()
        val times = h.time ?: return emptyList()

        return times.mapIndexedNotNull { idx, unixSec ->
            if (unixSec <= 0L) return@mapIndexedNotNull null
            val tempC = h.temperature2m?.getOrNull(idx)?.takeIf { it.isFinite() }
            val apparentC = h.apparentTemperature?.getOrNull(idx)?.takeIf { it.isFinite() }
            val rhPct = h.relativeHumidity2m?.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
            val dewC = h.dewPoint2m?.getOrNull(idx)?.takeIf { it.isFinite() }
            val precipMm = h.precipitation?.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceAtLeast(0.0)
            val precipProb = h.precipitationProbability?.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
            val wmoCode = h.weatherCode?.getOrNull(idx)
            val windSpeed = h.windSpeed10m?.getOrNull(idx)?.takeIf { it.isFinite() && it >= 0.0 }
            val windDir = h.windDirection10m?.getOrNull(idx)?.takeIf { it.isFinite() }
                ?.let { ((it % 360.0) + 360.0) % 360.0 }
            val cloudCover = h.cloudCover?.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
            val pressure = h.pressureMsl?.getOrNull(idx)?.takeIf { it.isFinite() && it > 0.0 }
            val isDaylight = h.isDay?.getOrNull(idx)?.let { it != 0 }

            HourlyWrapper(
                date = Date(unixSec * 1000L),
                isDaylight = isDaylight,
                weatherText = mapWmoText(wmoCode),
                weatherCode = mapWmoCode(wmoCode),
                temperature = if (tempC != null || apparentC != null) {
                    TemperatureWrapper(
                        temperature = tempC?.celsius,
                        feelsLike = apparentC?.celsius
                    )
                } else {
                    null
                },
                precipitation = precipMm?.let {
                    Precipitation(
                        total = it.millimeters,
                        rain = it.millimeters
                    )
                },
                precipitationProbability = precipProb?.let {
                    PrecipitationProbability(total = it.percent)
                },
                wind = if (windSpeed != null || windDir != null) {
                    Wind(
                        degree = windDir,
                        speed = windSpeed?.metersPerSecond
                    )
                } else {
                    null
                },
                relativeHumidity = rhPct?.percent,
                dewPoint = dewC?.celsius,
                pressure = pressure?.hectopascals,
                cloudCover = cloudCover?.percent
            )
        }.sortedBy { it.date.time }
    }

    private fun convertDaily(
        response: EcmwfAifsResponse,
        hourlyList: List<HourlyWrapper>,
        timeZone: TimeZone,
    ): List<DailyWrapper> {
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            this.timeZone = timeZone
        }
        val hoursByDay = hourlyList.groupBy { dayFormat.format(it.date) }

        val dailyTimes = response.daily?.time.orEmpty()
        if (dailyTimes.isNotEmpty()) {
            val d = response.daily!!
            return dailyTimes.mapIndexedNotNull { idx, unixSec ->
                if (unixSec <= 0L) return@mapIndexedNotNull null
                val rawDate = Date(unixSec * 1000L)
                val dayKey = dayFormat.format(rawDate)
                val dayHours = hoursByDay[dayKey].orEmpty()
                val daytimeHours = dayHours.filter { isDaytimeHour(it.date, timeZone) }.ifEmpty { dayHours }
                val nighttimeHours = dayHours.filter { !isDaytimeHour(it.date, timeZone) }.ifEmpty { dayHours }

                val wmoCode = d.weatherCode?.getOrNull(idx)
                val maxTemp = d.temperature2mMax?.getOrNull(idx)?.takeIf { it.isFinite() }
                    ?: dayHours.mapNotNull { it.temperature?.temperature?.inCelsius }.maxOrNull()
                val minTemp = d.temperature2mMin?.getOrNull(idx)?.takeIf { it.isFinite() }
                    ?: dayHours.mapNotNull { it.temperature?.temperature?.inCelsius }.minOrNull()
                val maxApparent = d.apparentTemperatureMax?.getOrNull(idx)?.takeIf { it.isFinite() }
                val minApparent = d.apparentTemperatureMin?.getOrNull(idx)?.takeIf { it.isFinite() }
                val precipSum = d.precipitationSum?.getOrNull(idx)?.takeIf { it.isFinite() }?.coerceAtLeast(0.0)
                    ?: dayHours.mapNotNull { it.precipitation?.total?.inMillimeters }.takeIf { it.isNotEmpty() }?.sum()
                val maxProb = dayHours.mapNotNull { it.precipitationProbability?.total?.inPercent }.maxOrNull()

                val dayCode = dominantCode(daytimeHours) ?: mapWmoCode(wmoCode)
                val nightCode = dominantCode(nighttimeHours) ?: mapWmoCode(wmoCode)

                DailyWrapper(
                    date = parseLocalMidnight(dayKey, timeZone) ?: rawDate,
                    day = HalfDayWrapper(
                        weatherText = mapWmoText(wmoCode) ?: daytimeHours.firstOrNull { it.weatherCode == dayCode }?.weatherText,
                        weatherCode = dayCode,
                        temperature = if (maxTemp != null || maxApparent != null) {
                            TemperatureWrapper(
                                temperature = maxTemp?.celsius,
                                feelsLike = maxApparent?.celsius
                            )
                        } else {
                            null
                        },
                        precipitation = precipSum?.let {
                            Precipitation(total = it.millimeters, rain = it.millimeters)
                        },
                        precipitationProbability = maxProb?.let {
                            PrecipitationProbability(total = it.percent)
                        },
                        wind = daytimeHours.mapNotNull { it.wind }.maxByOrNull { it.speed?.inMetersPerSecond ?: -1.0 }
                    ),
                    night = HalfDayWrapper(
                        weatherText = nighttimeHours.firstOrNull { it.weatherCode == nightCode }?.weatherText
                            ?: mapWmoText(wmoCode),
                        weatherCode = nightCode,
                        temperature = if (minTemp != null || minApparent != null) {
                            TemperatureWrapper(
                                temperature = minTemp?.celsius,
                                feelsLike = minApparent?.celsius
                            )
                        } else {
                            null
                        },
                        wind = nighttimeHours.mapNotNull { it.wind }.maxByOrNull { it.speed?.inMetersPerSecond ?: -1.0 }
                    ),
                    relativeHumidity = dayHours.mapNotNull { it.relativeHumidity?.inPercent }
                        .takeIf { it.isNotEmpty() }
                        ?.let { DailyRelativeHumidity(average = it.average().percent) },
                    dewPoint = dayHours.mapNotNull { it.dewPoint?.inCelsius }
                        .takeIf { it.isNotEmpty() }
                        ?.let { DailyDewPoint(average = it.average().celsius) },
                    pressure = dayHours.mapNotNull { it.pressure?.inHectopascals }
                        .takeIf { it.isNotEmpty() }
                        ?.let { DailyPressure(average = it.average().hectopascals) },
                    cloudCover = dayHours.mapNotNull { it.cloudCover?.inPercent }
                        .takeIf { it.isNotEmpty() }
                        ?.let { DailyCloudCover(average = it.average().percent) }
                        ?: DailyCloudCover()
                )
            }
        }

        // Fallback if daily block is absent: group directly from hourly
        return hoursByDay.entries.mapNotNull { (dayKey, dayHours) ->
            val dayDate = parseLocalMidnight(dayKey, timeZone) ?: return@mapNotNull null
            val daytimeHours = dayHours.filter { isDaytimeHour(it.date, timeZone) }.ifEmpty { dayHours }
            val nighttimeHours = dayHours.filter { !isDaytimeHour(it.date, timeZone) }.ifEmpty { dayHours }
            val maxTemp = dayHours.mapNotNull { it.temperature?.temperature?.inCelsius }.maxOrNull()
            val minTemp = dayHours.mapNotNull { it.temperature?.temperature?.inCelsius }.minOrNull()
            val precipSum = dayHours.mapNotNull { it.precipitation?.total?.inMillimeters }
                .takeIf { it.isNotEmpty() }?.sum()
            val dayCode = dominantCode(daytimeHours)
            val nightCode = dominantCode(nighttimeHours)
            DailyWrapper(
                date = dayDate,
                day = HalfDayWrapper(
                    weatherCode = dayCode,
                    weatherText = daytimeHours.firstOrNull { it.weatherCode == dayCode }?.weatherText,
                    temperature = maxTemp?.let { TemperatureWrapper(temperature = it.celsius) },
                    precipitation = precipSum?.let { Precipitation(total = it.millimeters, rain = it.millimeters) }
                ),
                night = HalfDayWrapper(
                    weatherCode = nightCode,
                    weatherText = nighttimeHours.firstOrNull { it.weatherCode == nightCode }?.weatherText,
                    temperature = minTemp?.let { TemperatureWrapper(temperature = it.celsius) }
                )
            )
        }
    }

    private fun convertCurrent(
        current: EcmwfAifsCurrent?,
        hourlyList: List<HourlyWrapper>,
    ): CurrentWrapper? {
        if (current != null) {
            val tempC = current.temperature2m?.takeIf { it.isFinite() }
            val apparentC = current.apparentTemperature?.takeIf { it.isFinite() }
            val windSpeed = current.windSpeed10m?.takeIf { it.isFinite() && it >= 0.0 }
            val windDir = current.windDirection10m?.takeIf { it.isFinite() }
                ?.let { ((it % 360.0) + 360.0) % 360.0 }
            return CurrentWrapper(
                weatherText = mapWmoText(current.weatherCode),
                weatherCode = mapWmoCode(current.weatherCode),
                temperature = if (tempC != null || apparentC != null) {
                    TemperatureWrapper(
                        temperature = tempC?.celsius,
                        feelsLike = apparentC?.celsius
                    )
                } else {
                    null
                },
                wind = if (windSpeed != null || windDir != null) {
                    Wind(degree = windDir, speed = windSpeed?.metersPerSecond)
                } else {
                    null
                },
                relativeHumidity = current.relativeHumidity2m?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.percent,
                dewPoint = current.dewPoint2m?.takeIf { it.isFinite() }?.celsius,
                pressure = current.pressureMsl?.takeIf { it.isFinite() && it > 0.0 }?.hectopascals,
                cloudCover = current.cloudCover?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)?.percent
            )
        }

        val first = hourlyList.firstOrNull() ?: return null
        return CurrentWrapper(
            weatherText = first.weatherText,
            weatherCode = first.weatherCode,
            temperature = first.temperature,
            wind = first.wind,
            relativeHumidity = first.relativeHumidity,
            dewPoint = first.dewPoint,
            pressure = first.pressure,
            cloudCover = first.cloudCover
        )
    }

    internal fun mapWmoCode(code: Int?): WeatherCode? = when (code) {
        null -> null
        0, 1 -> WeatherCode.CLEAR
        2 -> WeatherCode.PARTLY_CLOUDY
        3 -> WeatherCode.CLOUDY
        45, 48 -> WeatherCode.FOG
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherCode.RAIN
        71, 73, 75, 85, 86 -> WeatherCode.SNOW
        77 -> WeatherCode.SLEET
        95, 96, 99 -> WeatherCode.THUNDERSTORM
        else -> null
    }

    internal fun mapWmoText(code: Int?): String? = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        63 -> "Moderate rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95, 96, 99 -> "Thunderstorm"
        else -> null
    }

    private fun dominantCode(hours: List<HourlyWrapper>): WeatherCode? {
        return hours.mapNotNull { it.weatherCode }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
    }

    private fun isDaytimeHour(date: Date, timeZone: TimeZone): Boolean {
        val cal = Calendar.getInstance(timeZone, Locale.US).apply { time = date }
        return cal.get(Calendar.HOUR_OF_DAY) in 6..17
    }

    private fun parseLocalMidnight(dayKey: String, timeZone: TimeZone): Date? {
        val parts = dayKey.split("-")
        if (parts.size != 3) return null
        val y = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val d = parts[2].toIntOrNull() ?: return null
        return Calendar.getInstance(timeZone, Locale.US).apply {
            clear()
            set(y, m - 1, d, 0, 0, 0)
        }.time
    }
}
