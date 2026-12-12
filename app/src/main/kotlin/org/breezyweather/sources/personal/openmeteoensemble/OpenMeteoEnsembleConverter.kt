package org.breezyweather.sources.personal.openmeteoensemble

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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import org.breezyweather.common.utils.ISO8601Utils
import org.breezyweather.personal.ensemble.EnsembleForecastCacheEntry
import org.breezyweather.personal.ensemble.EnsembleHourlyPoint
import org.breezyweather.personal.ensemble.EnsembleStatistics
import org.breezyweather.personal.ensemble.PercentileStats
import org.breezyweather.sources.personal.openmeteoensemble.json.OpenMeteoEnsembleResponse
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
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Result bundle pairing the native Breezy [WeatherWrapper] with the personal [EnsembleForecastCacheEntry].
 */
data class EnsembleConversionResult(
    val weatherWrapper: WeatherWrapper,
    val cacheEntry: EnsembleForecastCacheEntry,
)

/**
 * Pure JVM converter for Open-Meteo Ensemble JSON responses.
 */
object OpenMeteoEnsembleConverter {

    private val HAS_TZ_REGEX = Regex(".*([Zz]|[+-]\\d{2}:?\\d{2})$")

    fun convert(
        response: OpenMeteoEnsembleResponse,
        locationKey: String,
        modelId: String,
        headlineStat: String,
        timeZone: TimeZone,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): EnsembleConversionResult {
        val hourlyJson = response.hourly
        if (hourlyJson == null) {
            return EnsembleConversionResult(
                weatherWrapper = WeatherWrapper(
                    dailyForecast = emptyList(),
                    hourlyForecast = emptyList(),
                    current = null
                ),
                cacheEntry = EnsembleForecastCacheEntry(
                    locationKey = locationKey,
                    modelId = modelId,
                    fetchedAtEpochMs = nowEpochMs,
                    memberCount = 0,
                    hourly = emptyList()
                )
            )
        }

        val timestampsMs = parseTimeArray(hourlyJson["time"] as? JsonArray)
        val tempSeries = collectMemberSeries(hourlyJson, "temperature_2m")
        val precipSeries = collectMemberSeries(hourlyJson, "precipitation")
        val windSpeedSeries = collectMemberSeries(hourlyJson, "wind_speed_10m")
        val windDirSeries = collectMemberSeries(hourlyJson, "wind_direction_10m")
        val humiditySeries = collectMemberSeries(hourlyJson, "relative_humidity_2m")
        val pressureSeries = collectMemberSeries(hourlyJson, "pressure_msl")
        val wmoSeries = collectMemberSeries(hourlyJson, "weather_code")

        val ensemblePoints = mutableListOf<EnsembleHourlyPoint>()
        val hourlyWrappers = mutableListOf<HourlyWrapper>()
        var maxMembers = 0

        for (i in timestampsMs.indices) {
            val epochMs = timestampsMs[i] ?: continue
            val tempStats = EnsembleStatistics.computeStats(tempSeries.map { it.getOrNull(i) })
            val precipStats = EnsembleStatistics.computeStats(precipSeries.map { it.getOrNull(i) })
            val precipProbPct = EnsembleStatistics.precipitationProbabilityPct(precipSeries.map { it.getOrNull(i) })
            val windSpeedStats = EnsembleStatistics.computeStats(windSpeedSeries.map { it.getOrNull(i) })
            val windDirDeg = EnsembleStatistics.circularMeanDegrees(windDirSeries.map { it.getOrNull(i) })
            val humidityStats = EnsembleStatistics.computeStats(humiditySeries.map { it.getOrNull(i) })
                ?.let { clampStats(it, 0.0, 100.0) }
            val pressureStats = EnsembleStatistics.computeStats(pressureSeries.map { it.getOrNull(i) })
            val humidityPct = humidityStats?.mean?.coerceIn(0.0, 100.0)
            val wmoCode = EnsembleStatistics.modeInt(wmoSeries.map { it.getOrNull(i)?.roundToInt() })

            val pointMembers = maxOf(
                tempStats?.memberCount ?: 0,
                precipStats?.memberCount ?: 0,
                windSpeedStats?.memberCount ?: 0,
                humidityStats?.memberCount ?: 0,
                pressureStats?.memberCount ?: 0
            )
            if (pointMembers > maxMembers) {
                maxMembers = pointMembers
            }

            ensemblePoints += EnsembleHourlyPoint(
                timestampEpochMs = epochMs,
                temperatureC = tempStats,
                precipitationMm = precipStats,
                precipitationProbabilityPct = precipProbPct,
                windSpeedMs = windSpeedStats,
                windDirectionDeg = windDirDeg,
                relativeHumidityPct = humidityPct,
                relativeHumidityStatsPct = humidityStats,
                pressureMslHpa = pressureStats,
                weatherCodeWmo = wmoCode
            )

            val headlineTemp = selectStat(tempStats, headlineStat)
            val headlinePrecip = selectStat(precipStats, headlineStat)?.coerceAtLeast(0.0)
            val headlineWindSpeed = selectStat(windSpeedStats, headlineStat)?.coerceAtLeast(0.0)
            val headlineHumidity = selectStat(humidityStats, headlineStat)?.coerceIn(0.0, 100.0)
            val headlinePressure = selectStat(pressureStats, headlineStat)?.takeIf { it > 0.0 }
            val weatherCode = mapWmoWeatherCode(wmoCode)

            hourlyWrappers += HourlyWrapper(
                date = Date(epochMs),
                weatherCode = weatherCode,
                weatherText = weatherTextFromCode(weatherCode),
                temperature = headlineTemp?.let { TemperatureWrapper(temperature = it.celsius) },
                precipitation = headlinePrecip?.let {
                    Precipitation(total = it.millimeters, rain = it.millimeters)
                },
                precipitationProbability = precipProbPct?.let {
                    PrecipitationProbability(total = it.coerceIn(0.0, 100.0).percent)
                },
                wind = if (headlineWindSpeed != null || windDirDeg != null) {
                    Wind(
                        degree = windDirDeg,
                        speed = headlineWindSpeed?.metersPerSecond
                    )
                } else {
                    null
                },
                relativeHumidity = headlineHumidity?.percent,
                pressure = headlinePressure?.hectopascals
            )
        }

        val sortedHourly = hourlyWrappers.sortedBy { it.date.time }
        val sortedPoints = ensemblePoints.sortedBy { it.timestampEpochMs }

        return EnsembleConversionResult(
            weatherWrapper = WeatherWrapper(
                dailyForecast = buildDailyList(sortedHourly, timeZone),
                hourlyForecast = sortedHourly,
                current = buildCurrent(sortedHourly, nowEpochMs)
            ),
            cacheEntry = EnsembleForecastCacheEntry(
                locationKey = locationKey,
                modelId = modelId,
                fetchedAtEpochMs = nowEpochMs,
                memberCount = maxMembers,
                hourly = sortedPoints
            )
        )
    }

    internal fun collectMemberSeries(
        hourly: JsonObject,
        baseVar: String,
    ): List<List<Double?>> {
        val matchingKeys = hourly.keys.filter { key ->
            key == baseVar ||
                key.startsWith("${baseVar}_member") ||
                (
                    key.startsWith("${baseVar}_") &&
                        (
                            key.endsWith("_ensemble") ||
                                key.removePrefix("${baseVar}_").let { suffix ->
                                    suffix.startsWith("ecmwf") ||
                                        suffix.startsWith("gfs") ||
                                        suffix.startsWith("icon")
                                }
                            )
                    )
        }.sorted()

        return matchingKeys.mapNotNull { key ->
            val arr = runCatching { hourly[key]?.jsonArray }.getOrNull() ?: return@mapNotNull null
            arr.map { element ->
                (element as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }
            }
        }
    }

    internal fun parseTimeArray(timeArray: JsonArray?): List<Long?> {
        if (timeArray == null) return emptyList()
        return timeArray.map { element ->
            val primitive = element as? JsonPrimitive ?: return@map null
            val asLong = primitive.longOrNull
            if (asLong != null) {
                return@map asLong * 1000L
            }
            val rawStr = primitive.content.trim().takeIf { it.isNotEmpty() } ?: return@map null
            val normalized = if (HAS_TZ_REGEX.matches(rawStr)) rawStr else "${rawStr}Z"
            runCatching { ISO8601Utils.parse(normalized).time }.getOrNull()
        }
    }

    private fun clampStats(stats: PercentileStats, min: Double, max: Double): PercentileStats {
        return stats.copy(
            mean = stats.mean.coerceIn(min, max),
            p10 = stats.p10.coerceIn(min, max),
            p25 = stats.p25.coerceIn(min, max),
            p50 = stats.p50.coerceIn(min, max),
            p75 = stats.p75.coerceIn(min, max),
            p90 = stats.p90.coerceIn(min, max)
        )
    }

    private fun selectStat(stats: PercentileStats?, headlineStat: String): Double? {
        if (stats == null) return null
        return when (headlineStat.lowercase(Locale.US)) {
            "p50", "median" -> stats.p50
            else -> stats.mean
        }
    }

    private fun buildCurrent(
        hourlyList: List<HourlyWrapper>,
        nowEpochMs: Long,
    ): CurrentWrapper? {
        if (hourlyList.isEmpty()) return null
        val nearest = hourlyList.minByOrNull { abs(it.date.time - nowEpochMs) } ?: return null
        val selected = if (abs(nearest.date.time - nowEpochMs) <= 90L * 60L * 1000L) {
            nearest
        } else {
            hourlyList.first()
        }
        return CurrentWrapper(
            weatherText = selected.weatherText,
            weatherCode = selected.weatherCode,
            temperature = selected.temperature,
            wind = selected.wind,
            relativeHumidity = selected.relativeHumidity,
            pressure = selected.pressure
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
            val maxProb = hours.mapNotNull { it.precipitationProbability?.total?.inPercent }.maxOrNull()

            val dayMaxWind = dayHours.mapNotNull { it.wind }.maxByOrNull { it.speed?.inMetersPerSecond ?: -1.0 }
            val nightMaxWind = nightHours.mapNotNull { it.wind }.maxByOrNull { it.speed?.inMetersPerSecond ?: -1.0 }

            val dayCode = dominantCode(dayHours)
            val nightCode = dominantCode(nightHours)
            val avgHumidity = hours.mapNotNull { it.relativeHumidity?.inPercent }
                .takeIf { it.isNotEmpty() }
                ?.average()
            val avgPressureHpa = hours.mapNotNull { it.pressure?.inHectopascals }
                .takeIf { it.isNotEmpty() }
                ?.average()

            DailyWrapper(
                date = dayDate,
                day = HalfDayWrapper(
                    weatherText = weatherTextFromCode(dayCode),
                    weatherCode = dayCode,
                    temperature = maxTemp?.let { TemperatureWrapper(temperature = it.celsius) },
                    precipitation = totalRainMm?.let {
                        Precipitation(total = it.millimeters, rain = it.millimeters)
                    },
                    precipitationProbability = maxProb?.let {
                        PrecipitationProbability(total = it.percent)
                    },
                    wind = dayMaxWind
                ),
                night = HalfDayWrapper(
                    weatherText = weatherTextFromCode(nightCode),
                    weatherCode = nightCode,
                    temperature = minTemp?.let { TemperatureWrapper(temperature = it.celsius) },
                    wind = nightMaxWind
                ),
                relativeHumidity = avgHumidity?.let { DailyRelativeHumidity(average = it.percent) },
                pressure = avgPressureHpa?.let { DailyPressure(average = it.hectopascals) }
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
        return cal.get(Calendar.HOUR_OF_DAY) in 6..17
    }

    private fun dominantCode(hours: List<HourlyWrapper>): WeatherCode? {
        return hours.mapNotNull { it.weatherCode }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
    }

    internal fun mapWmoWeatherCode(code: Int?): WeatherCode? {
        return when (code) {
            0 -> WeatherCode.CLEAR
            1, 2 -> WeatherCode.PARTLY_CLOUDY
            3 -> WeatherCode.CLOUDY
            45, 48 -> WeatherCode.FOG
            51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> WeatherCode.RAIN
            71, 73, 75, 77, 85, 86 -> WeatherCode.SNOW
            95, 96, 99 -> WeatherCode.THUNDERSTORM
            else -> null
        }
    }

    private fun weatherTextFromCode(code: WeatherCode?): String? {
        return when (code) {
            WeatherCode.CLEAR -> "Clear"
            WeatherCode.PARTLY_CLOUDY -> "Partly cloudy"
            WeatherCode.CLOUDY -> "Cloudy"
            WeatherCode.FOG -> "Fog"
            WeatherCode.RAIN -> "Rain"
            WeatherCode.SNOW -> "Snow"
            WeatherCode.THUNDERSTORM -> "Thunderstorm"
            WeatherCode.HAIL -> "Hail"
            WeatherCode.SLEET -> "Sleet"
            WeatherCode.HAZE -> "Haze"
            WeatherCode.WIND -> "Windy"
            WeatherCode.THUNDER -> "Thunder"
            null -> null
        }
    }
}
