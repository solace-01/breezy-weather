package org.breezyweather.sources.personal.googleweather

import android.content.Context
import android.content.SharedPreferences
import breezyweather.domain.weather.reference.AlertSeverity
import breezyweather.domain.weather.reference.WeatherCode
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDailyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleHourlyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GooglePublicAlertsResponse
import org.junit.jupiter.api.Test
import java.util.TimeZone

class GoogleWeatherConverterTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private fun readFixture(name: String): String {
        return requireNotNull(javaClass.getResourceAsStream("/personal/fixtures/$name")) {
            "Missing fixture: $name"
        }.bufferedReader().use { it.readText() }
    }

    @Test
    fun `converts current hourly daily and minutely fixtures accurately`() {
        val currentResp = json.decodeFromString(
            GoogleCurrentConditionsResponse.serializer(),
            readFixture("google_weather_current.json")
        )
        val hourlyResp = json.decodeFromString(
            GoogleHourlyForecastResponse.serializer(),
            readFixture("google_weather_hourly.json")
        )
        val dailyResp = json.decodeFromString(
            GoogleDailyForecastResponse.serializer(),
            readFixture("google_weather_daily.json")
        )
        val minutelyResp = json.decodeFromString(
            GoogleMinutelyForecastResponse.serializer(),
            readFixture("google_weather_minutely.json")
        )

        val current = GoogleWeatherConverter.convertCurrent(currentResp).shouldNotBeNull()
        current.weatherCode shouldBe WeatherCode.PARTLY_CLOUDY
        current.weatherText shouldBe "Partly cloudy"
        current.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (30.4 plusOrMinus 0.05)
        current.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (34.1 plusOrMinus 0.05)
        current.wind?.speed?.inMetersPerSecond.shouldNotBeNull() shouldBe (5.0 plusOrMinus 0.05)
        current.wind?.degree.shouldNotBeNull() shouldBe (75.0 plusOrMinus 0.05)
        current.pressure?.inHectopascals.shouldNotBeNull() shouldBe (1012.4 plusOrMinus 0.1)
        current.visibility?.inKilometers.shouldNotBeNull() shouldBe (16.0 plusOrMinus 0.05)

        val hourly = GoogleWeatherConverter.convertHourly(hourlyResp.forecastHours)
        hourly shouldHaveSize 2
        hourly[0].weatherCode shouldBe WeatherCode.RAIN
        hourly[0].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (1.4 plusOrMinus 0.05)
        hourly[0].precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (45.0 plusOrMinus 0.05)
        hourly[1].weatherCode shouldBe WeatherCode.THUNDERSTORM
        hourly[1].precipitationProbability?.thunderstorm?.inPercent.shouldNotBeNull() shouldBe (70.0 plusOrMinus 0.05)

        val daily = GoogleWeatherConverter.convertDaily(
            dailyResp.forecastDays,
            TimeZone.getTimeZone("Asia/Manila")
        )
        daily shouldHaveSize 1
        daily[0].day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.5 plusOrMinus 0.05)
        daily[0].night?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (23.4 plusOrMinus 0.05)
        daily[0].day?.precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (4.2 plusOrMinus 0.05)

        val minutely = GoogleWeatherConverter.convertMinutely(minutelyResp)
        minutely shouldHaveSize 2
        minutely[0].minuteInterval shouldBe 10
        minutely[0].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (0.5 plusOrMinus 0.05)
        minutely[1].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (2.4 plusOrMinus 0.05)
    }

    @Test
    fun `handles empty minutely and empty current responses gracefully`() {
        GoogleWeatherConverter.convertMinutely(GoogleMinutelyForecastResponse()).shouldBeEmpty()
        GoogleWeatherConverter.convertMinutely(null).shouldBeEmpty()
        GoogleWeatherConverter.convertCurrent(GoogleCurrentConditionsResponse()).shouldBeNull()
        GoogleWeatherConverter.convertCurrent(null).shouldBeNull()
    }

    @Test
    fun `maps public alerts, ice thickness, heatIndex fallback, and extended condition codes`() {
        val alertsJson = """
            {
              "regionCode": "PH",
              "weatherAlerts": [
                {
                  "alertId": "pagasa-ts-01",
                  "alertTitle": { "text": "Thunderstorm Advisory No. 1", "languageCode": "en" },
                  "eventType": "THUNDERSTORM",
                  "areaName": "Batangas",
                  "severity": "SEVERE",
                  "startTime": "2026-12-12T06:00:00Z",
                  "expirationTime": "2026-12-12T09:00:00Z",
                  "description": "Moderate to heavy rainshowers with lightning expected.",
                  "instruction": "Take precautionary measures against flash floods.",
                  "dataSource": { "name": "PAGASA", "authority": "PHILIPPINES_PAGASA" }
                }
              ]
            }
        """.trimIndent()
        val alertsResp = json.decodeFromString(GooglePublicAlertsResponse.serializer(), alertsJson)
        val alerts = GoogleWeatherConverter.convertAlerts(alertsResp)
        alerts shouldHaveSize 1
        alerts[0].alertId shouldBe "pagasa-ts-01"
        alerts[0].headline shouldBe "Thunderstorm Advisory No. 1"
        alerts[0].severity shouldBe AlertSeverity.SEVERE
        alerts[0].source shouldBe "PAGASA"

        val currentHeatOnly = json.decodeFromString(
            GoogleCurrentConditionsResponse.serializer(),
            """
            {
              "weatherCondition": { "type": "TROPICAL_STORM", "description": { "text": "Tropical storm" } },
              "temperature": { "degrees": 29.0, "unit": "CELSIUS" },
              "heatIndex": { "degrees": 35.0, "unit": "CELSIUS" }
            }
            """.trimIndent()
        )
        val current = GoogleWeatherConverter.convertCurrent(currentHeatOnly).shouldNotBeNull()
        current.weatherCode shouldBe WeatherCode.THUNDERSTORM
        current.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (35.0 plusOrMinus 0.05)

        val hourlyIceJson = """
            {
              "forecastHours": [
                {
                  "interval": { "startTime": "2026-12-12T08:00:00Z" },
                  "weatherCondition": { "type": "FREEZING_RAIN" },
                  "precipitation": {
                    "probability": { "percent": 65.0, "type": "FREEZING_RAIN" },
                    "qpf": { "quantity": 2.0, "unit": "MILLIMETERS" }
                  },
                  "iceThickness": { "thickness": 1.2, "unit": "MILLIMETERS" }
                }
              ]
            }
        """.trimIndent()
        val hourly = GoogleWeatherConverter.convertHourly(
            json.decodeFromString(GoogleHourlyForecastResponse.serializer(), hourlyIceJson).forecastHours
        )
        hourly shouldHaveSize 1
        hourly[0].weatherCode shouldBe WeatherCode.SLEET
        hourly[0].precipitation?.ice?.inMillimeters.shouldNotBeNull() shouldBe (1.2 plusOrMinus 0.05)
        hourly[0].precipitationProbability?.ice?.inPercent.shouldNotBeNull() shouldBe (65.0 plusOrMinus 0.05)

        GoogleWeatherConverter.mapWeatherCode("FOG") shouldBe WeatherCode.FOG
        GoogleWeatherConverter.mapWeatherCode("HAZE") shouldBe WeatherCode.HAZE
        GoogleWeatherConverter.mapWeatherCode("DRIZZLE") shouldBe WeatherCode.RAIN
        GoogleWeatherConverter.mapWeatherCode("ISOLATED_THUNDERSTORMS") shouldBe WeatherCode.THUNDERSTORM
    }

    @Test
    fun `converts 0-12h hourly QPF into short-range minutely entries for MetNet Global fallback`() {
        val hourlyResp = json.decodeFromString(
            GoogleHourlyForecastResponse.serializer(),
            readFixture("google_weather_hourly.json")
        )
        val shortRangeMinutely = GoogleWeatherConverter.convertHourlyToShortRangeMinutely(hourlyResp.forecastHours)
        shortRangeMinutely shouldHaveSize 2
        shortRangeMinutely[0].minuteInterval shouldBe 60
        shortRangeMinutely[0].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (1.4 plusOrMinus 0.05)
        shortRangeMinutely[1].minuteInterval shouldBe 60
        shortRangeMinutely[1].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (6.5 plusOrMinus 0.05)
    }

    @Test
    fun `shared config reads legacy google_weather_personal store so WeatherNext and MetNet share one key`() {
        val storage = mutableMapOf<String, String?>("apikey" to "demo-key-123")
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            storage[firstArg()] = secondArg()
            editor
        }
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getString(any(), any()) } answers {
            storage[firstArg()] ?: secondArg()
        }
        every { prefs.edit() } returns editor

        val context = mockk<Context>(relaxed = true)
        every {
            context.getSharedPreferences("source_${GoogleWeatherSharedConfig.SHARED_CONFIG_ID}_preferences", Context.MODE_PRIVATE)
        } returns prefs

        val sharedConfig = GoogleWeatherSharedConfig(context)
        sharedConfig.getApiKeyOrDefault() shouldBe "demo-key-123"
        sharedConfig.apikey = "updated-demo-key"
        sharedConfig.getApiKeyOrDefault() shouldBe "updated-demo-key"
    }
}
