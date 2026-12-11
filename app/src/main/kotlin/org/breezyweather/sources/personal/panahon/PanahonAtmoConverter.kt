package org.breezyweather.sources.personal.panahon

import breezyweather.domain.weather.model.DailyCloudCover
import breezyweather.domain.weather.model.DailyDewPoint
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
import org.breezyweather.common.utils.ISO8601Utils
import org.breezyweather.sources.personal.panahon.json.PanahonAtmoHourly
import org.breezyweather.sources.personal.panahon.json.PanahonAtmoResponse
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Pure JVM converter mapping PAGASA PANaHON (Atmo AI) JSON into Breezy Weather domain wrappers.
 */
object PanahonAtmoConverter {

    private val HAS_TZ_REGEX = Regex(".*([Zz]|[+-]\\d{2}:?\\d{2})$")

    fun convert(
        response: PanahonAtmoResponse,
        timeZone: TimeZone,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): WeatherWrapper {
        val rawItems = response.hourly ?: response.data.orEmpty()
        val hourlyList = rawItems
            .mapNotNull { toHourlyWrapper(it) }
            .sortedBy { it.date.time }

        return WeatherWrapper(
            dailyForecast = buildDailyList(hourlyList, timeZone),
            hourlyForecast = hourlyList,
            current = buildCurrent(hourlyList, nowEpochMs)
        )
    }

    internal fun parseIsoToDate(raw: String?): Date? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = if (HAS_TZ_REGEX.matches(trimmed)) trimmed else "${trimmed}Z"
        return runCatching { ISO8601Utils.parse(normalized) }.getOrNull()
    }

    private fun toHourlyWrapper(item: PanahonAtmoHourly): HourlyWrapper? {
        val date = parseIsoToDate(item.timeIso) ?: return null
        val dewPointC = resolveDewPointC(item)
        val wind = resolveWind(item)
        val rainMm = item.rainMm?.takeIf { it.isFinite() }?.coerceAtLeast(0.0)
        val rainProbPct = item.rainProbPct?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
        val rhPct = item.rhPct?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
        val weatherCode = mapWeatherCode(item.icon, item.conditionText, rainMm)
        val weatherText = item.conditionText?.takeIf { it.isNotBlank() }
            ?: defaultTextFromIcon(item.icon)

        return HourlyWrapper(
            date = date,
            weatherText = weatherText,
            weatherCode = weatherCode,
            temperature = item.tempC?.takeIf { it.isFinite() }?.let {
                TemperatureWrapper(temperature = it.celsius)
            },
            precipitation = rainMm?.let {
                Precipitation(
                    total = it.millimeters,
                    rain = it.millimeters
                )
            },
            precipitationProbability = rainProbPct?.let {
                PrecipitationProbability(total = it.percent)
            },
            wind = wind,
            relativeHumidity = rhPct?.percent,
            dewPoint = dewPointC?.celsius
        )
    }

    private fun resolveDewPointC(item: PanahonAtmoHourly): Double? {
        item.dewPointC?.takeIf { it.isFinite() }?.let { return it }
        val rawDpt = item.dpt?.takeIf { it.isFinite() } ?: return null
        // Raw beta.*.js returns dewpoint in Kelvin; convert values > 150 K to Celsius.
        return if (rawDpt > 150.0) rawDpt - 273.15 else rawDpt
    }

    private fun resolveWind(item: PanahonAtmoHourly): Wind? {
        val directSpeed = item.windSpeedMs?.takeIf { it.isFinite() && it >= 0.0 }
        val directDir = item.windDirDeg?.takeIf { it.isFinite() }?.let { ((it % 360.0) + 360.0) % 360.0 }
        val u = item.ugrd?.takeIf { it.isFinite() }
        val v = item.vgrd?.takeIf { it.isFinite() }

        val speed = directSpeed ?: if (u != null && v != null) hypot(u, v) else null
        val direction = directDir ?: if (u != null && v != null) {
            if (hypot(u, v) < 1e-6) {
                0.0
            } else {
                // Meteorological wind direction (where wind blows FROM).
                ((atan2(-u, -v) * 180.0 / PI) + 360.0) % 360.0
            }
        } else {
            null
        }

        if (speed == null && direction == null) return null
        return Wind(
            degree = direction,
            speed = speed?.metersPerSecond
        )
    }

    private fun buildCurrent(
        hourlyList: List<HourlyWrapper>,
        nowEpochMs: Long,
    ): CurrentWrapper? {
        if (hourlyList.isEmpty()) return null
        val nearest = hourlyList.minByOrNull { abs(it.date.time - nowEpochMs) } ?: return null
        val within90Min = abs(nearest.date.time - nowEpochMs) <= 90L * 60L * 1000L
        val selected = if (within90Min) nearest else hourlyList.first()

        return CurrentWrapper(
            weatherText = selected.weatherText,
            weatherCode = selected.weatherCode,
            temperature = selected.temperature,
            wind = selected.wind,
            relativeHumidity = selected.relativeHumidity,
            dewPoint = selected.dewPoint
        )
    }

    private fun buildDailyList(
        hourlyList: List<HourlyWrapper>,
        timeZone: TimeZone,
    ): List<DailyWrapper> {
        if (hourlyList.isEmpty()) return emptyList()
        val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            this.timeZone = timeZone
        }
        val grouped = hourlyList.groupBy { dayFormat.format(it.date) }

        return grouped.entries.mapNotNull { (dayKey, hours) ->
            val dayDate = parseLocalMidnight(dayKey, timeZone) ?: return@mapNotNull null
            val dayHours = hours.filter { isDaytimeHour(it.date, timeZone) }.ifEmpty { hours }
            val nightHours = hours.filter { !isDaytimeHour(it.date, timeZone) }.ifEmpty { hours }

            val temps = hours.mapNotNull { it.temperature?.temperature?.inCelsius }
            val maxTemp = temps.maxOrNull()
            val minTemp = temps.minOrNull()

            val totalRainMm = hours.mapNotNull { it.precipitation?.total?.inMillimeters }
                .takeIf { it.isNotEmpty() }
                ?.sum()
            val maxRainProb = hours.mapNotNull { it.precipitationProbability?.total?.inPercent }
                .maxOrNull()

            val dayMaxWind = dayHours.mapNotNull { it.wind }
                .maxByOrNull { it.speed?.inMetersPerSecond ?: -1.0 }
            val nightMaxWind = nightHours.mapNotNull { it.wind }
                .maxByOrNull { it.speed?.inMetersPerSecond ?: -1.0 }

            val dayDominantCode = dominantWeatherCode(dayHours)
            val nightDominantCode = dominantWeatherCode(nightHours)
            val dayText = dayHours.firstOrNull { it.weatherCode == dayDominantCode }?.weatherText
                ?: dayHours.firstOrNull()?.weatherText
            val nightText = nightHours.firstOrNull { it.weatherCode == nightDominantCode }?.weatherText
                ?: nightHours.firstOrNull()?.weatherText

            val avgHumidity = hours.mapNotNull { it.relativeHumidity?.inPercent }
                .takeIf { it.isNotEmpty() }
                ?.average()
            val avgDewPoint = hours.mapNotNull { it.dewPoint?.inCelsius }
                .takeIf { it.isNotEmpty() }
                ?.average()

            DailyWrapper(
                date = dayDate,
                day = HalfDayWrapper(
                    weatherText = dayText,
                    weatherCode = dayDominantCode,
                    temperature = maxTemp?.let { TemperatureWrapper(temperature = it.celsius) },
                    precipitation = totalRainMm?.let {
                        Precipitation(total = it.millimeters, rain = it.millimeters)
                    },
                    precipitationProbability = maxRainProb?.let {
                        PrecipitationProbability(total = it.percent)
                    },
                    wind = dayMaxWind
                ),
                night = HalfDayWrapper(
                    weatherText = nightText,
                    weatherCode = nightDominantCode,
                    temperature = minTemp?.let { TemperatureWrapper(temperature = it.celsius) },
                    precipitation = null,
                    precipitationProbability = null,
                    wind = nightMaxWind
                ),
                relativeHumidity = avgHumidity?.let { DailyRelativeHumidity(average = it.percent) },
                dewPoint = avgDewPoint?.let { DailyDewPoint(average = it.celsius) },
                cloudCover = DailyCloudCover()
            )
        }
    }

    private fun parseLocalMidnight(dayKey: String, timeZone: TimeZone): Date? {
        val parts = dayKey.split("-")
        if (parts.size != 3) return null
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val day = parts[2].toIntOrNull() ?: return null

        return Calendar.getInstance(timeZone, Locale.US).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }.time
    }

    private fun isDaytimeHour(date: Date, timeZone: TimeZone): Boolean {
        val cal = Calendar.getInstance(timeZone, Locale.US).apply { time = date }
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        return hour in 6..17
    }

    private fun dominantWeatherCode(hours: List<HourlyWrapper>): WeatherCode? {
        return hours.mapNotNull { it.weatherCode }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
    }

    internal fun mapWeatherCode(
        icon: String?,
        conditionText: String?,
        rainMm: Double?,
    ): WeatherCode? {
        val normalized = listOfNotNull(icon, conditionText)
            .joinToString(" ")
            .lowercase(Locale.US)

        if (normalized.isNotBlank()) {
            return when {
                "thunder" in normalized || "storm" in normalized || "tstorm" in normalized ->
                    WeatherCode.THUNDERSTORM
                "hail" in normalized -> WeatherCode.HAIL
                "sleet" in normalized -> WeatherCode.SLEET
                "snow" in normalized -> WeatherCode.SNOW
                "rain" in normalized || "shower" in normalized || "drizzle" in normalized ->
                    WeatherCode.RAIN
                "fog" in normalized || "mist" in normalized -> WeatherCode.FOG
                "haze" in normalized -> WeatherCode.HAZE
                "wind" in normalized -> WeatherCode.WIND
                "partly" in normalized || "scattered" in normalized || "fair" in normalized ->
                    WeatherCode.PARTLY_CLOUDY
                "overcast" in normalized || "cloud" in normalized -> WeatherCode.CLOUDY
                "clear" in normalized || "sun" in normalized -> WeatherCode.CLEAR
                else -> inferCodeFromRain(rainMm)
            }
        }
        return inferCodeFromRain(rainMm)
    }

    private fun inferCodeFromRain(rainMm: Double?): WeatherCode? {
        if (rainMm == null || !rainMm.isFinite()) return null
        return if (rainMm >= 0.1) WeatherCode.RAIN else WeatherCode.PARTLY_CLOUDY
    }

    private fun defaultTextFromIcon(icon: String?): String? {
        val cleaned = icon?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return cleaned
            .replace('_', ' ')
            .replace('-', ' ')
            .replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
    }
}
