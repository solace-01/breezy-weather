package org.breezyweather.sources.personal.googleweather

import breezyweather.domain.weather.reference.WeatherCode
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDailyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleHourlyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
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
    fun `handles empty minutely response gracefully`() {
        GoogleWeatherConverter.convertMinutely(GoogleMinutelyForecastResponse()).shouldBeEmpty()
        GoogleWeatherConverter.convertMinutely(null).shouldBeEmpty()
    }
}
