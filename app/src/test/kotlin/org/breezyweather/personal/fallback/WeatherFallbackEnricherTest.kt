package org.breezyweather.personal.fallback

import android.content.Context
import android.content.SharedPreferences
import breezyweather.domain.location.model.Location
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
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import org.breezyweather.unit.distance.Distance.Companion.kilometers
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.pressure.Pressure.Companion.hectopascals
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Date
import java.util.TimeZone

class WeatherFallbackEnricherTest {

    private lateinit var backingPrefs: MutableMap<String, String?>
    private lateinit var store: WeatherFallbackStore
    private val manilaTz = TimeZone.getTimeZone("Asia/Manila")
    private val testLocation = Location(
        city = "Sto. Tomas",
        latitude = 14.11,
        longitude = 121.14,
        timeZone = manilaTz,
        countryCode = "PH",
        forecastSource = "panahon_atmo"
    )

    @BeforeEach
    fun setUp() {
        backingPrefs = mutableMapOf()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true) {
            every { putString(any(), any()) } answers {
                backingPrefs[firstArg()] = secondArg()
                this@mockk
            }
        }
        val prefs = mockk<SharedPreferences>(relaxed = true) {
            every { getString(any(), any()) } answers {
                backingPrefs[firstArg()] ?: secondArg()
            }
            every { edit() } returns editor
        }
        val context = mockk<Context>(relaxed = true) {
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        store = WeatherFallbackStore(context)
    }

    @Test
    fun `detectMissingMetrics is empty and triggers zero network calls when all core fields exist`() = runBlocking {
        val hourDate = Date(1_765_965_600_000L) // exact hour
        val complete = WeatherWrapper(
            dailyForecast = listOf(
                DailyWrapper(
                    date = hourDate,
                    day = HalfDayWrapper(precipitationProbability = PrecipitationProbability(total = 35.0.percent)),
                    uV = UV(index = 7.0)
                )
            ),
            hourlyForecast = listOf(
                HourlyWrapper(
                    date = hourDate,
                    temperature = TemperatureWrapper(temperature = 29.0.celsius),
                    precipitation = Precipitation(total = 1.2.millimeters),
                    precipitationProbability = PrecipitationProbability(total = 40.0.percent),
                    uV = UV(index = 5.0),
                    relativeHumidity = 75.0.percent,
                    dewPoint = 24.0.celsius,
                    pressure = 1011.0.hectopascals,
                    cloudCover = 50.0.percent,
                    visibility = 10.0.kilometers
                )
            ),
            current = CurrentWrapper(
                temperature = TemperatureWrapper(temperature = 29.0.celsius),
                uV = UV(index = 5.0),
                relativeHumidity = 75.0.percent,
                dewPoint = 24.0.celsius,
                pressure = 1011.0.hectopascals,
                cloudCover = 50.0.percent,
                visibility = 10.0.kilometers
            )
        )

        var fetchCount = 0
        val enricher = WeatherFallbackEnricher(store) {
            fetchCount++
            "{}"
        }

        val result = enricher.enrichIfNeeded(testLocation, complete)
        fetchCount shouldBe 0
        result shouldBe complete
        store.getFallbackMetrics(testLocation.formattedId, "panahon_atmo") shouldBe emptySet()
    }

    @Test
    fun `fills null UV, Pressure, Rain %, Humidity, DewPoint, CloudCover, Visibility without overwriting primary data`() = runBlocking {
        // 2026-12-17T06:00:00Z = 14:00 Asia/Manila (daytime)
        val hourSec = 1_797_487_200L
        val hourDate = Date(hourSec * 1000L)
        val dayDate = Date(hourSec * 1000L - 14L * 3_600_000L)

        // Simulate Atmo AI wrapper: has temp, wind, rain mm, weatherCode; missing UV, Pressure, Rain %, RH, Dew, Cloud, Vis
        val atmoPrimary = WeatherWrapper(
            dailyForecast = listOf(
                DailyWrapper(
                    date = dayDate,
                    day = HalfDayWrapper(
                        weatherCode = WeatherCode.RAIN,
                        temperature = TemperatureWrapper(temperature = 31.4.celsius),
                        precipitation = Precipitation(total = 4.5.millimeters)
                    ),
                    night = HalfDayWrapper(
                        weatherCode = WeatherCode.CLOUDY,
                        temperature = TemperatureWrapper(temperature = 24.2.celsius)
                    )
                )
            ),
            hourlyForecast = listOf(
                HourlyWrapper(
                    date = hourDate,
                    weatherCode = WeatherCode.RAIN,
                    temperature = TemperatureWrapper(temperature = 30.8.celsius, feelsLike = 34.9.celsius),
                    precipitation = Precipitation(total = 2.4.millimeters, rain = 2.4.millimeters),
                    wind = Wind(degree = 70.0, speed = 4.2.metersPerSecond)
                )
            ),
            current = CurrentWrapper(
                weatherCode = WeatherCode.RAIN,
                temperature = TemperatureWrapper(temperature = 30.8.celsius, feelsLike = 34.9.celsius),
                wind = Wind(degree = 70.0, speed = 4.2.metersPerSecond)
            )
        )

        val capturedUrls = mutableListOf<String>()
        val openMeteoPayload = """
            {
              "hourly": {
                "time": [$hourSec],
                "uv_index": [8.4],
                "pressure_msl": [1012.6],
                "precipitation_probability": [68.0],
                "relative_humidity_2m": [79.0],
                "dew_point_2m": [25.1],
                "cloud_cover": [82.0],
                "visibility": [14500.0]
              },
              "daily": {
                "time": [$hourSec],
                "uv_index_max": [9.1],
                "precipitation_probability_max": [75.0]
              },
              "current": {
                "time": $hourSec,
                "uv_index": 8.4,
                "pressure_msl": 1012.6,
                "relative_humidity_2m": 79.0,
                "dew_point_2m": 25.1,
                "cloud_cover": 82.0,
                "visibility": 14500.0
              }
            }
        """.trimIndent()

        val enricher = WeatherFallbackEnricher(store) { url ->
            capturedUrls += url
            openMeteoPayload
        }

        val enriched = enricher.enrichIfNeeded(testLocation, atmoPrimary)
        capturedUrls shouldHaveSize 1
        val url = capturedUrls.single()
        url.contains("uv_index") shouldBe true
        url.contains("pressure_msl") shouldBe true
        url.contains("precipitation_probability") shouldBe true

        // Primary fields MUST remain untouched
        val h = enriched.hourlyForecast!!.single()
        h.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (30.8 plusOrMinus 0.01)
        h.precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (2.4 plusOrMinus 0.01)
        h.wind?.speed?.inMetersPerSecond.shouldNotBeNull() shouldBe (4.2 plusOrMinus 0.01)
        h.weatherCode shouldBe WeatherCode.RAIN

        // Missing fields MUST be filled
        h.uV?.index.shouldNotBeNull() shouldBe (8.4 plusOrMinus 0.01)
        h.pressure?.inHectopascals.shouldNotBeNull() shouldBe (1012.6 plusOrMinus 0.01)
        h.precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (68.0 plusOrMinus 0.01)
        h.relativeHumidity?.inPercent.shouldNotBeNull() shouldBe (79.0 plusOrMinus 0.01)
        h.dewPoint?.inCelsius.shouldNotBeNull() shouldBe (25.1 plusOrMinus 0.01)
        h.cloudCover?.inPercent.shouldNotBeNull() shouldBe (82.0 plusOrMinus 0.01)
        h.visibility?.inKilometers.shouldNotBeNull() shouldBe (14.5 plusOrMinus 0.01)

        val d = enriched.dailyForecast!!.single()
        d.day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.4 plusOrMinus 0.01)
        d.uV?.index.shouldNotBeNull() shouldBe (9.1 plusOrMinus 0.01)
        d.pressure?.average?.inHectopascals.shouldNotBeNull() shouldBe (1012.6 plusOrMinus 0.01)
        d.day?.precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (68.0 plusOrMinus 0.01)

        val c = enriched.current.shouldNotBeNull()
        c.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (30.8 plusOrMinus 0.01)
        c.uV?.index.shouldNotBeNull() shouldBe (8.4 plusOrMinus 0.01)
        c.pressure?.inHectopascals.shouldNotBeNull() shouldBe (1012.6 plusOrMinus 0.01)

        store.getFallbackMetrics(testLocation.formattedId, "panahon_atmo").shouldContainExactlyInAnyOrder(
            FallbackMetric.UV_INDEX,
            FallbackMetric.PRESSURE,
            FallbackMetric.PRECIPITATION_PROBABILITY,
            FallbackMetric.HUMIDITY,
            FallbackMetric.DEW_POINT,
            FallbackMetric.CLOUD_COVER,
            FallbackMetric.VISIBILITY
        )
    }

    @Test
    fun `disabled fallback skips network call and clears recorded metrics`() = runBlocking {
        store.recordFallback(testLocation.formattedId, "panahon_atmo", setOf(FallbackMetric.UV_INDEX))
        store.isEnabled = false

        var fetchCount = 0
        val enricher = WeatherFallbackEnricher(store) {
            fetchCount++
            "{}"
        }
        val incomplete = WeatherWrapper(
            hourlyForecast = listOf(HourlyWrapper(date = Date(), temperature = TemperatureWrapper(30.0.celsius)))
        )

        val result = enricher.enrichIfNeeded(testLocation, incomplete)
        fetchCount shouldBe 0
        result shouldBe incomplete
        store.getFallbackMetrics(testLocation.formattedId, "panahon_atmo") shouldBe emptySet()
    }

    @Test
    fun `fills missing air temperature from Open-Meteo while preserving PANaHON heat index as feelsLike`() = runBlocking {
        // 2026-12-17T06:00:00Z = 14:00 Asia/Manila
        val hourSec = 1_797_487_200L
        val hourDate = Date(hourSec * 1000L)
        val dayDate = Date(hourSec * 1000L - 14L * 3_600_000L)

        val panahonDirect = WeatherWrapper(
            dailyForecast = listOf(
                DailyWrapper(
                    date = dayDate,
                    day = HalfDayWrapper(
                        weatherCode = WeatherCode.PARTLY_CLOUDY,
                        temperature = TemperatureWrapper(temperature = null, feelsLike = 38.4.celsius)
                    ),
                    night = HalfDayWrapper(
                        weatherCode = WeatherCode.CLEAR,
                        temperature = TemperatureWrapper(temperature = null, feelsLike = 27.5.celsius)
                    )
                )
            ),
            hourlyForecast = listOf(
                HourlyWrapper(
                    date = hourDate,
                    weatherCode = WeatherCode.PARTLY_CLOUDY,
                    temperature = TemperatureWrapper(temperature = null, feelsLike = 38.4.celsius)
                )
            ),
            current = CurrentWrapper(
                weatherCode = WeatherCode.PARTLY_CLOUDY,
                temperature = TemperatureWrapper(temperature = null, feelsLike = 38.4.celsius)
            )
        )

        val openMeteoPayload = """
            {
              "hourly": {
                "time": [$hourSec],
                "temperature_2m": [31.2],
                "uv_index": [7.5],
                "pressure_msl": [1011.0],
                "precipitation_probability": [20.0],
                "relative_humidity_2m": [72.0],
                "dew_point_2m": [25.0],
                "cloud_cover": [45.0],
                "visibility": [18000.0]
              },
              "daily": {
                "time": [$hourSec],
                "temperature_2m_max": [32.0],
                "temperature_2m_min": [24.0],
                "uv_index_max": [8.0],
                "precipitation_probability_max": [25.0]
              },
              "current": {
                "time": $hourSec,
                "temperature_2m": 31.2,
                "uv_index": 7.5,
                "pressure_msl": 1011.0,
                "relative_humidity_2m": 72.0,
                "dew_point_2m": 25.0,
                "cloud_cover": 45.0,
                "visibility": 18000.0
              }
            }
        """.trimIndent()

        val capturedUrls = mutableListOf<String>()
        val enricher = WeatherFallbackEnricher(store) { url ->
            capturedUrls += url
            openMeteoPayload
        }

        val enriched = enricher.enrichIfNeeded(testLocation, panahonDirect)
        capturedUrls.single().contains("temperature_2m") shouldBe true

        val h = enriched.hourlyForecast!!.single()
        h.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.2 plusOrMinus 0.01)
        h.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (38.4 plusOrMinus 0.01)

        val c = enriched.current.shouldNotBeNull()
        c.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.2 plusOrMinus 0.01)
        c.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (38.4 plusOrMinus 0.01)

        val d = enriched.dailyForecast!!.single()
        d.day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.2 plusOrMinus 0.01)
        d.day?.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (38.4 plusOrMinus 0.01)
        d.night?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (24.0 plusOrMinus 0.01)
        d.night?.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (27.5 plusOrMinus 0.01)

        store.getFallbackMetrics(testLocation.formattedId, "panahon_atmo")
            .contains(FallbackMetric.AIR_TEMPERATURE) shouldBe true
    }

    @Test
    fun `falls back to feelsLike air temperature safely when fallback is disabled or offline`() = runBlocking {
        val panahonDirect = WeatherWrapper(
            hourlyForecast = listOf(
                HourlyWrapper(
                    date = Date(1_797_487_200_000L),
                    temperature = TemperatureWrapper(temperature = null, feelsLike = 37.8.celsius)
                )
            ),
            current = CurrentWrapper(
                temperature = TemperatureWrapper(temperature = null, feelsLike = 37.8.celsius)
            )
        )

        // Case 1: Fallback disabled
        store.isEnabled = false
        val disabledEnricher = WeatherFallbackEnricher(store) { "{}" }
        val disabledResult = disabledEnricher.enrichIfNeeded(testLocation, panahonDirect)
        disabledResult.hourlyForecast!!.single().temperature?.temperature?.inCelsius
            .shouldNotBeNull() shouldBe (37.8 plusOrMinus 0.01)
        disabledResult.current?.temperature?.temperature?.inCelsius
            .shouldNotBeNull() shouldBe (37.8 plusOrMinus 0.01)

        // Case 2: Fallback enabled but network fails
        store.isEnabled = true
        val offlineEnricher = WeatherFallbackEnricher(store) { throw IOException("Offline") }
        val offlineResult = offlineEnricher.enrichIfNeeded(testLocation, panahonDirect)
        offlineResult.hourlyForecast!!.single().temperature?.temperature?.inCelsius
            .shouldNotBeNull() shouldBe (37.8 plusOrMinus 0.01)
        offlineResult.current?.temperature?.temperature?.inCelsius
            .shouldNotBeNull() shouldBe (37.8 plusOrMinus 0.01)
    }

    @Test
    fun `detectMissingMetrics ignores 1-2 past null hours when future air temperature exists, and flags when future hours are all null`() {
        val nowMs = 1_797_487_200_000L // exact hour
        val hourMs = 3_600_000L

        // Case 1: 2 past/midnight hours have null air temp, but future hours have genuine Atmo AI temperatures
        val partialPastNull = WeatherWrapper(
            hourlyForecast = listOf(
                HourlyWrapper(
                    date = Date(nowMs - 2L * hourMs),
                    temperature = TemperatureWrapper(temperature = null, feelsLike = 28.0.celsius)
                ),
                HourlyWrapper(
                    date = Date(nowMs - 1L * hourMs),
                    temperature = TemperatureWrapper(temperature = null, feelsLike = 29.0.celsius)
                ),
                HourlyWrapper(
                    date = Date(nowMs),
                    temperature = TemperatureWrapper(temperature = 30.5.celsius, feelsLike = 34.0.celsius)
                ),
                HourlyWrapper(
                    date = Date(nowMs + hourMs),
                    temperature = TemperatureWrapper(temperature = 31.0.celsius, feelsLike = 35.0.celsius)
                )
            )
        )
        val missingPartial = WeatherFallbackEnricher.detectMissingMetrics(partialPastNull, nowEpochMs = nowMs)
        missingPartial.contains(FallbackMetric.AIR_TEMPERATURE) shouldBe false

        // Case 2: 1 stale past hour has air temp, but ALL future forecast hours are null (lacks future data)
        val futureAllNull = WeatherWrapper(
            hourlyForecast = listOf(
                HourlyWrapper(
                    date = Date(nowMs - 2L * hourMs),
                    temperature = TemperatureWrapper(temperature = 27.0.celsius)
                ),
                HourlyWrapper(
                    date = Date(nowMs),
                    temperature = TemperatureWrapper(temperature = null, feelsLike = 34.0.celsius)
                ),
                HourlyWrapper(
                    date = Date(nowMs + hourMs),
                    temperature = TemperatureWrapper(temperature = null, feelsLike = 35.0.celsius)
                )
            )
        )
        val missingFuture = WeatherFallbackEnricher.detectMissingMetrics(futureAllNull, nowEpochMs = nowMs)
        missingFuture.contains(FallbackMetric.AIR_TEMPERATURE) shouldBe true
    }

    @Test
    fun `resolveSpreadPrimaryModelName matches Open-Meteo Fallback whenever metric uses fallback`() {
        org.breezyweather.personal.ui.uncertainty.resolveSpreadPrimaryModelName(
            metric = org.breezyweather.personal.ui.uncertainty.SpreadMetric.TEMPERATURE,
            primaryModelName = "PAGASA PANaHON (Atmo AI)",
            fallbackMetrics = setOf(FallbackMetric.AIR_TEMPERATURE, FallbackMetric.HUMIDITY)
        ) shouldBe "Open-Meteo (Fallback)"

        org.breezyweather.personal.ui.uncertainty.resolveSpreadPrimaryModelName(
            metric = org.breezyweather.personal.ui.uncertainty.SpreadMetric.HUMIDITY,
            primaryModelName = "PAGASA PANaHON (Atmo AI)",
            fallbackMetrics = setOf(FallbackMetric.HUMIDITY)
        ) shouldBe "Open-Meteo (Fallback)"

        org.breezyweather.personal.ui.uncertainty.resolveSpreadPrimaryModelName(
            metric = org.breezyweather.personal.ui.uncertainty.SpreadMetric.PRECIPITATION,
            primaryModelName = "PAGASA PANaHON (Atmo AI)",
            fallbackMetrics = setOf(FallbackMetric.AIR_TEMPERATURE, FallbackMetric.HUMIDITY)
        ) shouldBe "PAGASA PANaHON (Atmo AI)"
    }

    @Test
    fun `includes past_days=1, keeps daytime high consistent with merged daytime hours, and coalesces concurrent fetches`() = runBlocking {
        // 2026-12-23 Asia/Manila: 02:00 (night), 13:00 (day), 15:00 (day), 22:00 (night)
        val cal = java.util.Calendar.getInstance(manilaTz).apply {
            clear()
            set(2026, java.util.Calendar.DECEMBER, 23, 0, 0, 0)
        }
        val dayStartMs = cal.timeInMillis
        val h02 = dayStartMs + 2L * 3_600_000L
        val h13 = dayStartMs + 13L * 3_600_000L
        val h15 = dayStartMs + 15L * 3_600_000L
        val h22 = dayStartMs + 22L * 3_600_000L

        val panahonDirect = WeatherWrapper(
            dailyForecast = listOf(
                DailyWrapper(
                    date = Date(dayStartMs),
                    day = HalfDayWrapper(temperature = TemperatureWrapper(temperature = null, feelsLike = 32.0.celsius)),
                    night = HalfDayWrapper(temperature = TemperatureWrapper(temperature = null, feelsLike = 26.0.celsius))
                )
            ),
            hourlyForecast = listOf(
                HourlyWrapper(date = Date(h02), temperature = TemperatureWrapper(temperature = null, feelsLike = 27.5.celsius)),
                HourlyWrapper(date = Date(h13), temperature = TemperatureWrapper(temperature = null, feelsLike = 31.8.celsius)),
                HourlyWrapper(date = Date(h15), temperature = TemperatureWrapper(temperature = null, feelsLike = 31.0.celsius)),
                HourlyWrapper(date = Date(h22), temperature = TemperatureWrapper(temperature = null, feelsLike = 28.0.celsius))
            )
        )

        val payload = """
            {
              "hourly": {
                "time": [${h02 / 1000L}, ${h13 / 1000L}, ${h15 / 1000L}, ${h22 / 1000L}],
                "temperature_2m": [23.4, 28.3, 27.6, 29.9]
              },
              "daily": {
                "time": [${h13 / 1000L}],
                "temperature_2m_max": [30.5],
                "temperature_2m_min": [22.0]
              }
            }
        """.trimIndent()

        val fetchCount = AtomicInteger(0)
        val capturedUrls = mutableListOf<String>()
        var nowMs = h13
        val enricher = WeatherFallbackEnricher(
            store = store,
            fetcher = { url ->
                capturedUrls += url
                fetchCount.incrementAndGet()
                delay(40)
                payload
            },
            clockMs = { nowMs }
        )

        val d1 = async { enricher.enrichIfNeeded(testLocation, panahonDirect) }
        val d2 = async { enricher.enrichIfNeeded(testLocation, panahonDirect) }
        val enriched1 = d1.await()
        val enriched2 = d2.await()

        // Concurrent calls coalesce into 1 fetch, and repeat call within 60s hits cache
        fetchCount.get() shouldBe 1
        capturedUrls.single().contains("past_days=1") shouldBe true

        nowMs += 30_000L
        enricher.enrichIfNeeded(testLocation, panahonDirect)
        fetchCount.get() shouldBe 1

        // Day high strictly equals daytime (06..17) max (28.3), NOT 22:00 night outlier (29.9) or UTC daily max (30.5)
        val daily = enriched1.dailyForecast!!.single()
        daily.day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (28.3 plusOrMinus 0.01)
        daily.night?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (23.4 plusOrMinus 0.01)
        enriched2.dailyForecast!!.single().day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (28.3 plusOrMinus 0.01)
    }
}
