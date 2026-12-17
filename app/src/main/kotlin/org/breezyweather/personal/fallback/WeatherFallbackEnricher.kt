package org.breezyweather.personal.fallback

import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.DailyCloudCover
import breezyweather.domain.weather.model.DailyDewPoint
import breezyweather.domain.weather.model.DailyPressure
import breezyweather.domain.weather.model.DailyRelativeHumidity
import breezyweather.domain.weather.model.DailyVisibility
import breezyweather.domain.weather.model.PrecipitationProbability
import breezyweather.domain.weather.model.UV
import breezyweather.domain.weather.wrappers.CurrentWrapper
import breezyweather.domain.weather.wrappers.DailyWrapper
import breezyweather.domain.weather.wrappers.HalfDayWrapper
import breezyweather.domain.weather.wrappers.HourlyWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.breezyweather.unit.distance.Distance.Companion.meters
import org.breezyweather.unit.pressure.Pressure.Companion.hectopascals
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Automatically fills completely missing (`null`) core weather metrics (UV Index, Pressure,
 * Precipitation Probability %, Humidity, Dew Point, Cloud Cover, Visibility) using a single
 * tiny (~3-7 KB) keyless Open-Meteo request requesting ONLY the missing variables.
 *
 * Never overwrites non-null primary model values and performs zero network requests when all
 * metrics are already present.
 */
@Singleton
class WeatherFallbackEnricher internal constructor(
    private val store: WeatherFallbackStore,
    private val fetcher: suspend (String) -> String,
) {
    @Inject
    constructor(
        okHttpClient: OkHttpClient,
        store: WeatherFallbackStore,
    ) : this(
        store = store,
        fetcher = { url ->
            val boundedClient = okHttpClient.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(12, TimeUnit.SECONDS)
                .build()
            withContext(Dispatchers.IO) {
                val req = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                boundedClient.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Open-Meteo fallback HTTP ${response.code}")
                    }
                    response.body.string()
                }
            }
        }
    )

    suspend fun enrichIfNeeded(
        location: Location,
        wrapper: WeatherWrapper,
        freshForecastFetched: Boolean = true,
    ): WeatherWrapper {
        if (!store.isEnabled) {
            store.clearFallback(location.formattedId)
            return wrapper
        }

        val missing = detectMissingMetrics(wrapper)
        if (missing.isEmpty()) {
            if (freshForecastFetched) {
                store.clearFallback(location.formattedId)
            }
            return wrapper
        }

        val forecastDays = (wrapper.dailyForecast?.size ?: 7).coerceIn(7, 16)
        val url = buildOpenMeteoUrl(
            latitude = location.latitude,
            longitude = location.longitude,
            missingMetrics = missing,
            forecastDays = forecastDays
        )

        val fallbackResp = runCatching {
            val raw = fetcher(url)
            json.decodeFromString(OpenMeteoFallbackResponse.serializer(), raw)
        }.getOrNull() ?: run {
            if (freshForecastFetched) {
                store.clearFallback(location.formattedId)
            }
            return wrapper
        }

        val (merged, actuallyFilled) = mergeFallback(
            primary = wrapper,
            fallback = fallbackResp,
            missingMetrics = missing,
            timeZone = location.timeZone
        )
        if (actuallyFilled.isNotEmpty()) {
            store.recordFallback(location.formattedId, location.forecastSource, actuallyFilled)
        } else if (freshForecastFetched) {
            store.clearFallback(location.formattedId)
        }
        return merged
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            isLenient = true
        }

        fun detectMissingMetrics(wrapper: WeatherWrapper): Set<FallbackMetric> {
            val hourly = wrapper.hourlyForecast.orEmpty()
            val daily = wrapper.dailyForecast.orEmpty()
            val current = wrapper.current
            if (hourly.isEmpty() && daily.isEmpty() && current == null) {
                return emptySet()
            }

            return buildSet {
                if (hourly.none { it.uV?.index != null } &&
                    daily.none { it.uV?.index != null } &&
                    current?.uV?.index == null
                ) {
                    add(FallbackMetric.UV_INDEX)
                }
                if (hourly.none { it.pressure != null } &&
                    daily.none { it.pressure?.average != null } &&
                    current?.pressure == null
                ) {
                    add(FallbackMetric.PRESSURE)
                }
                if (hourly.none { it.precipitationProbability?.total != null } &&
                    daily.none {
                        it.day?.precipitationProbability?.total != null ||
                            it.night?.precipitationProbability?.total != null
                    }
                ) {
                    add(FallbackMetric.PRECIPITATION_PROBABILITY)
                }
                if (hourly.none { it.relativeHumidity != null } &&
                    daily.none { it.relativeHumidity?.average != null } &&
                    current?.relativeHumidity == null
                ) {
                    add(FallbackMetric.HUMIDITY)
                }
                if (hourly.none { it.dewPoint != null } &&
                    daily.none { it.dewPoint?.average != null } &&
                    current?.dewPoint == null
                ) {
                    add(FallbackMetric.DEW_POINT)
                }
                if (hourly.none { it.cloudCover != null } &&
                    daily.none { it.cloudCover?.average != null } &&
                    current?.cloudCover == null
                ) {
                    add(FallbackMetric.CLOUD_COVER)
                }
                if (hourly.none { it.visibility != null } &&
                    daily.none { it.visibility?.average != null } &&
                    current?.visibility == null
                ) {
                    add(FallbackMetric.VISIBILITY)
                }
            }
        }

        fun buildOpenMeteoUrl(
            latitude: Double,
            longitude: Double,
            missingMetrics: Set<FallbackMetric>,
            forecastDays: Int = 7,
        ): String {
            val hourlyVars = mutableListOf<String>()
            val dailyVars = mutableListOf<String>()
            val currentVars = mutableListOf<String>()

            if (FallbackMetric.UV_INDEX in missingMetrics) {
                hourlyVars += "uv_index"
                dailyVars += "uv_index_max"
                currentVars += "uv_index"
            }
            if (FallbackMetric.PRESSURE in missingMetrics) {
                hourlyVars += "pressure_msl"
                currentVars += "pressure_msl"
            }
            if (FallbackMetric.PRECIPITATION_PROBABILITY in missingMetrics) {
                hourlyVars += "precipitation_probability"
                dailyVars += "precipitation_probability_max"
            }
            if (FallbackMetric.HUMIDITY in missingMetrics) {
                hourlyVars += "relative_humidity_2m"
                currentVars += "relative_humidity_2m"
            }
            if (FallbackMetric.DEW_POINT in missingMetrics) {
                hourlyVars += "dew_point_2m"
                currentVars += "dew_point_2m"
            }
            if (FallbackMetric.CLOUD_COVER in missingMetrics) {
                hourlyVars += "cloud_cover"
                currentVars += "cloud_cover"
            }
            if (FallbackMetric.VISIBILITY in missingMetrics) {
                hourlyVars += "visibility"
                currentVars += "visibility"
            }

            val clampedDays = forecastDays.coerceIn(7, 16)
            return buildString {
                append("https://api.open-meteo.com/v1/forecast")
                append("?latitude=").append(String.format(Locale.US, "%.4f", latitude))
                append("&longitude=").append(String.format(Locale.US, "%.4f", longitude))
                if (hourlyVars.isNotEmpty()) {
                    append("&hourly=").append(hourlyVars.joinToString(","))
                }
                if (dailyVars.isNotEmpty()) {
                    append("&daily=").append(dailyVars.joinToString(","))
                }
                if (currentVars.isNotEmpty()) {
                    append("&current=").append(currentVars.joinToString(","))
                }
                append("&timeformat=unixtime&timezone=GMT&forecast_days=").append(clampedDays)
            }
        }

        private data class FallbackHourSlot(
            val hourEpochMs: Long,
            val uv: Double?,
            val pressureHpa: Double?,
            val rainProbPct: Double?,
            val rhPct: Double?,
            val dewPointC: Double?,
            val cloudCoverPct: Double?,
            val visibilityM: Double?,
        )

        fun mergeFallback(
            primary: WeatherWrapper,
            fallback: OpenMeteoFallbackResponse,
            missingMetrics: Set<FallbackMetric>,
            timeZone: TimeZone,
        ): Pair<WeatherWrapper, Set<FallbackMetric>> {
            val hourlySlotsByHourMs = buildHourlySlotMap(fallback.hourly)
            val filled = mutableSetOf<FallbackMetric>()

            val mergedHourly = primary.hourlyForecast?.map { h ->
                val hourMs = Math.floorDiv(h.date.time, 3_600_000L) * 3_600_000L
                val fb = hourlySlotsByHourMs[hourMs] ?: return@map h

                val newUv = if (h.uV?.index == null && FallbackMetric.UV_INDEX in missingMetrics) {
                    fb.uv?.let {
                        filled += FallbackMetric.UV_INDEX
                        UV(index = it)
                    }
                } else {
                    h.uV
                }

                val newPressure = if (h.pressure == null && FallbackMetric.PRESSURE in missingMetrics) {
                    fb.pressureHpa?.let {
                        filled += FallbackMetric.PRESSURE
                        it.hectopascals
                    }
                } else {
                    h.pressure
                }

                val newRainProb = if (h.precipitationProbability?.total == null &&
                    FallbackMetric.PRECIPITATION_PROBABILITY in missingMetrics
                ) {
                    fb.rainProbPct?.let {
                        filled += FallbackMetric.PRECIPITATION_PROBABILITY
                        PrecipitationProbability(total = it.percent)
                    }
                } else {
                    h.precipitationProbability
                }

                val newRh = if (h.relativeHumidity == null && FallbackMetric.HUMIDITY in missingMetrics) {
                    fb.rhPct?.let {
                        filled += FallbackMetric.HUMIDITY
                        it.percent
                    }
                } else {
                    h.relativeHumidity
                }

                val newDew = if (h.dewPoint == null && FallbackMetric.DEW_POINT in missingMetrics) {
                    fb.dewPointC?.let {
                        filled += FallbackMetric.DEW_POINT
                        it.celsius
                    }
                } else {
                    h.dewPoint
                }

                val newCloud = if (h.cloudCover == null && FallbackMetric.CLOUD_COVER in missingMetrics) {
                    fb.cloudCoverPct?.let {
                        filled += FallbackMetric.CLOUD_COVER
                        it.percent
                    }
                } else {
                    h.cloudCover
                }

                val newVis = if (h.visibility == null && FallbackMetric.VISIBILITY in missingMetrics) {
                    fb.visibilityM?.let {
                        filled += FallbackMetric.VISIBILITY
                        it.meters
                    }
                } else {
                    h.visibility
                }

                h.copy(
                    uV = newUv,
                    pressure = newPressure,
                    precipitationProbability = newRainProb,
                    relativeHumidity = newRh,
                    dewPoint = newDew,
                    cloudCover = newCloud,
                    visibility = newVis
                )
            }

            val mergedCurrent = primary.current?.let { cur ->
                val fbCur = fallback.current
                val nearestHourSlot = fbCur?.time?.let { t ->
                    hourlySlotsByHourMs[Math.floorDiv(t * 1000L, 3_600_000L) * 3_600_000L]
                } ?: hourlySlotsByHourMs.values.minByOrNull {
                    abs(it.hourEpochMs - System.currentTimeMillis())
                }

                val curUv = if (cur.uV?.index == null && FallbackMetric.UV_INDEX in missingMetrics) {
                    (fbCur?.uvIndex ?: nearestHourSlot?.uv)
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?.let {
                            filled += FallbackMetric.UV_INDEX
                            UV(index = it)
                        }
                } else {
                    cur.uV
                }

                val curPressure = if (cur.pressure == null && FallbackMetric.PRESSURE in missingMetrics) {
                    (fbCur?.pressureMsl ?: nearestHourSlot?.pressureHpa)
                        ?.takeIf { it.isFinite() && it > 0.0 }
                        ?.let {
                            filled += FallbackMetric.PRESSURE
                            it.hectopascals
                        }
                } else {
                    cur.pressure
                }

                val curRh = if (cur.relativeHumidity == null && FallbackMetric.HUMIDITY in missingMetrics) {
                    (fbCur?.relativeHumidity2m ?: nearestHourSlot?.rhPct)
                        ?.takeIf { it.isFinite() }
                        ?.coerceIn(0.0, 100.0)
                        ?.let {
                            filled += FallbackMetric.HUMIDITY
                            it.percent
                        }
                } else {
                    cur.relativeHumidity
                }

                val curDew = if (cur.dewPoint == null && FallbackMetric.DEW_POINT in missingMetrics) {
                    (fbCur?.dewPoint2m ?: nearestHourSlot?.dewPointC)
                        ?.takeIf { it.isFinite() }
                        ?.let {
                            filled += FallbackMetric.DEW_POINT
                            it.celsius
                        }
                } else {
                    cur.dewPoint
                }

                val curCloud = if (cur.cloudCover == null && FallbackMetric.CLOUD_COVER in missingMetrics) {
                    (fbCur?.cloudCover ?: nearestHourSlot?.cloudCoverPct)
                        ?.takeIf { it.isFinite() }
                        ?.coerceIn(0.0, 100.0)
                        ?.let {
                            filled += FallbackMetric.CLOUD_COVER
                            it.percent
                        }
                } else {
                    cur.cloudCover
                }

                val curVis = if (cur.visibility == null && FallbackMetric.VISIBILITY in missingMetrics) {
                    (fbCur?.visibility ?: nearestHourSlot?.visibilityM)
                        ?.takeIf { it.isFinite() && it >= 0.0 }
                        ?.let {
                            filled += FallbackMetric.VISIBILITY
                            it.meters
                        }
                } else {
                    cur.visibility
                }

                cur.copy(
                    uV = curUv,
                    pressure = curPressure,
                    relativeHumidity = curRh,
                    dewPoint = curDew,
                    cloudCover = curCloud,
                    visibility = curVis
                )
            }

            val mergedDaily = mergeDaily(
                primaryDaily = primary.dailyForecast,
                hourlySlots = hourlySlotsByHourMs.values.toList(),
                fallbackDaily = fallback.daily,
                missingMetrics = missingMetrics,
                timeZone = timeZone,
                filled = filled
            )

            return primary.copy(
                dailyForecast = mergedDaily,
                hourlyForecast = mergedHourly,
                current = mergedCurrent
            ) to filled
        }

        private fun buildHourlySlotMap(hourly: OpenMeteoFallbackHourly?): Map<Long, FallbackHourSlot> {
            val times = hourly?.time ?: return emptyMap()
            val uvs = hourly.uvIndex
            val pressures = hourly.pressureMsl
            val probs = hourly.precipitationProbability
            val rhs = hourly.relativeHumidity2m
            val dews = hourly.dewPoint2m
            val clouds = hourly.cloudCover
            val visibilities = hourly.visibility

            val map = LinkedHashMap<Long, FallbackHourSlot>(times.size)
            for (i in times.indices) {
                val hourMs = Math.floorDiv(times[i] * 1000L, 3_600_000L) * 3_600_000L
                map[hourMs] = FallbackHourSlot(
                    hourEpochMs = hourMs,
                    uv = uvs?.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 },
                    pressureHpa = pressures?.getOrNull(i)?.takeIf { it.isFinite() && it > 0.0 },
                    rainProbPct = probs?.getOrNull(i)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0),
                    rhPct = rhs?.getOrNull(i)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0),
                    dewPointC = dews?.getOrNull(i)?.takeIf { it.isFinite() },
                    cloudCoverPct = clouds?.getOrNull(i)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0),
                    visibilityM = visibilities?.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
                )
            }
            return map
        }

        private fun mergeDaily(
            primaryDaily: List<DailyWrapper>?,
            hourlySlots: List<FallbackHourSlot>,
            fallbackDaily: OpenMeteoFallbackDaily?,
            missingMetrics: Set<FallbackMetric>,
            timeZone: TimeZone,
            filled: MutableSet<FallbackMetric>,
        ): List<DailyWrapper>? {
            if (primaryDaily.isNullOrEmpty()) return primaryDaily
            val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                this.timeZone = timeZone
            }
            val slotsByDay = hourlySlots.groupBy { dayFmt.format(Date(it.hourEpochMs)) }

            val dailyMaxUvByKey = mutableMapOf<String, Double>()
            val dailyMaxProbByKey = mutableMapOf<String, Double>()
            val fbDailyTimes = fallbackDaily?.time.orEmpty()
            for (i in fbDailyTimes.indices) {
                val key = dayFmt.format(Date(fbDailyTimes[i] * 1000L))
                fallbackDaily?.uvIndexMax?.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }?.let {
                    dailyMaxUvByKey[key] = it
                }
                fallbackDaily?.precipitationProbabilityMax?.getOrNull(i)?.takeIf { it.isFinite() }?.let {
                    dailyMaxProbByKey[key] = it.coerceIn(0.0, 100.0)
                }
            }

            return primaryDaily.map { day ->
                val dayKey = dayFmt.format(day.date)
                val daySlots = slotsByDay[dayKey].orEmpty()

                val daytimeSlots = daySlots.filter { isDaytimeHour(it.hourEpochMs, timeZone) }
                val nightSlots = daySlots.filter { !isDaytimeHour(it.hourEpochMs, timeZone) }

                val newUv = if (day.uV?.index == null && FallbackMetric.UV_INDEX in missingMetrics) {
                    val uvMax = dailyMaxUvByKey[dayKey] ?: daySlots.mapNotNull { it.uv }.maxOrNull()
                    uvMax?.let {
                        filled += FallbackMetric.UV_INDEX
                        UV(index = it)
                    }
                } else {
                    day.uV
                }

                val newPressure = if (day.pressure?.average == null && FallbackMetric.PRESSURE in missingMetrics) {
                    val vals = daySlots.mapNotNull { it.pressureHpa }
                    vals.takeIf { it.isNotEmpty() }?.let {
                        filled += FallbackMetric.PRESSURE
                        DailyPressure(
                            min = it.min().hectopascals,
                            average = it.average().hectopascals,
                            max = it.max().hectopascals
                        )
                    }
                } else {
                    day.pressure
                }

                val newRh = if (day.relativeHumidity?.average == null && FallbackMetric.HUMIDITY in missingMetrics) {
                    val vals = daySlots.mapNotNull { it.rhPct }
                    vals.takeIf { it.isNotEmpty() }?.let {
                        filled += FallbackMetric.HUMIDITY
                        DailyRelativeHumidity(
                            min = it.min().percent,
                            average = it.average().percent,
                            max = it.max().percent
                        )
                    }
                } else {
                    day.relativeHumidity
                }

                val newDew = if (day.dewPoint?.average == null && FallbackMetric.DEW_POINT in missingMetrics) {
                    val vals = daySlots.mapNotNull { it.dewPointC }
                    vals.takeIf { it.isNotEmpty() }?.let {
                        filled += FallbackMetric.DEW_POINT
                        DailyDewPoint(
                            min = it.min().celsius,
                            average = it.average().celsius,
                            max = it.max().celsius
                        )
                    }
                } else {
                    day.dewPoint
                }

                val newCloud = if (day.cloudCover?.average == null && FallbackMetric.CLOUD_COVER in missingMetrics) {
                    val vals = daySlots.mapNotNull { it.cloudCoverPct }
                    vals.takeIf { it.isNotEmpty() }?.let {
                        filled += FallbackMetric.CLOUD_COVER
                        DailyCloudCover(
                            min = it.min().percent,
                            average = it.average().percent,
                            max = it.max().percent
                        )
                    }
                } else {
                    day.cloudCover
                }

                val newVis = if (day.visibility?.average == null && FallbackMetric.VISIBILITY in missingMetrics) {
                    val vals = daySlots.mapNotNull { it.visibilityM }
                    vals.takeIf { it.isNotEmpty() }?.let {
                        filled += FallbackMetric.VISIBILITY
                        DailyVisibility(
                            min = it.min().meters,
                            average = it.average().meters,
                            max = it.max().meters
                        )
                    }
                } else {
                    day.visibility
                }

                val fallbackDayProb = (daytimeSlots.mapNotNull { it.rainProbPct }.maxOrNull()
                    ?: dailyMaxProbByKey[dayKey])
                val fallbackNightProb = (nightSlots.mapNotNull { it.rainProbPct }.maxOrNull()
                    ?: dailyMaxProbByKey[dayKey])

                val newDayHalf = fillHalfDayProb(
                    half = day.day,
                    fallbackProb = fallbackDayProb,
                    allow = FallbackMetric.PRECIPITATION_PROBABILITY in missingMetrics,
                    filled = filled
                )
                val newNightHalf = fillHalfDayProb(
                    half = day.night,
                    fallbackProb = fallbackNightProb,
                    allow = FallbackMetric.PRECIPITATION_PROBABILITY in missingMetrics,
                    filled = filled
                )

                day.copy(
                    day = newDayHalf,
                    night = newNightHalf,
                    uV = newUv,
                    relativeHumidity = newRh,
                    dewPoint = newDew,
                    pressure = newPressure,
                    cloudCover = newCloud,
                    visibility = newVis
                )
            }
        }

        private fun fillHalfDayProb(
            half: HalfDayWrapper?,
            fallbackProb: Double?,
            allow: Boolean,
            filled: MutableSet<FallbackMetric>,
        ): HalfDayWrapper? {
            if (!allow || fallbackProb == null) return half
            if (half?.precipitationProbability?.total != null) return half
            filled += FallbackMetric.PRECIPITATION_PROBABILITY
            val prob = PrecipitationProbability(total = fallbackProb.percent)
            return half?.copy(precipitationProbability = prob)
                ?: HalfDayWrapper(precipitationProbability = prob)
        }

        private fun isDaytimeHour(epochMs: Long, timeZone: TimeZone): Boolean {
            val cal = Calendar.getInstance(timeZone, Locale.US).apply { timeInMillis = epochMs }
            return cal.get(Calendar.HOUR_OF_DAY) in 6..17
        }
    }
}
