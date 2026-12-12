package org.breezyweather.sources.personal.ecmwfaifs

import breezyweather.domain.weather.reference.WeatherCode
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.breezyweather.sources.personal.ecmwfaifs.json.EcmwfAifsResponse
import org.junit.jupiter.api.Test
import java.util.TimeZone

class EcmwfAifsConverterTest {

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    @Test
    fun `converts Open-Meteo ecmwf_aifs025_single response into current hourly and daily`() {
        val payload = """
            {
              "latitude": 14.0,
              "longitude": 121.25,
              "current": {
                "time": 1797011100,
                "temperature_2m": 25.0,
                "apparent_temperature": 29.4,
                "relative_humidity_2m": 90,
                "dew_point_2m": 23.3,
                "weather_code": 51,
                "wind_speed_10m": 2.51,
                "wind_direction_10m": 67,
                "cloud_cover": 23,
                "pressure_msl": 1014.7
              },
              "hourly": {
                "time": [1796947200, 1796950800, 1796976000],
                "temperature_2m": [27.2, 28.5, 24.4],
                "apparent_temperature": [31.8, 32.5, 27.1],
                "relative_humidity_2m": [83, 78, 88],
                "dew_point_2m": [24.1, 24.2, 22.3],
                "precipitation": [0.05, 1.4, 0.0],
                "precipitation_probability": [16, 65, 10],
                "weather_code": [51, 80, 2],
                "wind_speed_10m": [3.01, 4.20, 1.80],
                "wind_direction_10m": [75, 80, 45],
                "cloud_cover": [21, 60, 35],
                "pressure_msl": [1014.7, 1013.9, 1015.2],
                "is_day": [1, 1, 0]
              },
              "daily": {
                "time": [1796947200],
                "weather_code": [80],
                "temperature_2m_max": [30.1],
                "temperature_2m_min": [23.8],
                "apparent_temperature_max": [34.0],
                "apparent_temperature_min": [26.0],
                "precipitation_sum": [2.2]
              }
            }
        """.trimIndent()

        val response = json.decodeFromString(EcmwfAifsResponse.serializer(), payload)
        val wrapper = EcmwfAifsConverter.convert(response, TimeZone.getTimeZone("Asia/Manila"))

        val current = wrapper.current.shouldNotBeNull()
        current.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (25.0 plusOrMinus 0.05)
        current.temperature?.feelsLike?.inCelsius.shouldNotBeNull() shouldBe (29.4 plusOrMinus 0.05)
        current.weatherCode shouldBe WeatherCode.RAIN
        current.wind?.speed?.inMetersPerSecond.shouldNotBeNull() shouldBe (2.51 plusOrMinus 0.05)
        current.pressure?.inHectopascals.shouldNotBeNull() shouldBe (1014.7 plusOrMinus 0.1)

        val hourly = wrapper.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 3
        hourly[1].weatherCode shouldBe WeatherCode.RAIN
        hourly[1].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (1.4 plusOrMinus 0.05)
        hourly[1].precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (65.0 plusOrMinus 0.05)
        hourly[2].isDaylight shouldBe false
        hourly[2].weatherCode shouldBe WeatherCode.PARTLY_CLOUDY

        val daily = wrapper.dailyForecast.shouldNotBeNull()
        daily shouldHaveSize 1
        daily[0].day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (30.1 plusOrMinus 0.05)
        daily[0].night?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (23.8 plusOrMinus 0.05)
        daily[0].day?.precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (2.2 plusOrMinus 0.05)
    }

    @Test
    fun `handles empty response safely`() {
        val wrapper = EcmwfAifsConverter.convert(EcmwfAifsResponse(), TimeZone.getTimeZone("UTC"))
        wrapper.hourlyForecast.shouldNotBeNull().shouldBeEmpty()
        wrapper.dailyForecast.shouldNotBeNull().shouldBeEmpty()
        wrapper.current.shouldBeNull()
    }
}
