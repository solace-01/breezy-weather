package org.breezyweather.sources.personal.panahon

import breezyweather.domain.weather.reference.WeatherCode
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.breezyweather.common.utils.ISO8601Utils
import org.breezyweather.sources.personal.panahon.json.PanahonAtmoResponse
import org.junit.jupiter.api.Test
import java.util.TimeZone

class PanahonAtmoConverterTest {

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
    fun `converts normalized option B proxy response into current hourly and daily`() {
        val response = json.decodeFromString(
            PanahonAtmoResponse.serializer(),
            readFixture("panahon_atmo_sample.json")
        )
        val manilaTz = TimeZone.getTimeZone("Asia/Manila")
        val nowMs = ISO8601Utils.parse("2026-12-11T06:10:00Z").time

        val wrapper = PanahonAtmoConverter.convert(response, manilaTz, nowEpochMs = nowMs)

        val hourly = wrapper.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 5
        hourly[1].temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.2 plusOrMinus 0.05)
        hourly[1].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (1.8 plusOrMinus 0.05)
        hourly[1].precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (55.0 plusOrMinus 0.05)
        hourly[1].relativeHumidity?.inPercent.shouldNotBeNull() shouldBe (62.0 plusOrMinus 0.05)
        hourly[1].wind?.speed?.inMetersPerSecond.shouldNotBeNull() shouldBe (4.5 plusOrMinus 0.05)
        hourly[1].weatherCode shouldBe WeatherCode.RAIN
        hourly[2].weatherCode shouldBe WeatherCode.THUNDERSTORM

        val current = wrapper.current.shouldNotBeNull()
        current.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.2 plusOrMinus 0.05)
        current.weatherCode shouldBe WeatherCode.RAIN

        // 00Z/06Z/12Z on Dec 11 fall in Dec 11 Asia/Manila; 18Z Dec 11 & 00Z Dec 12 fall in Dec 12.
        val daily = wrapper.dailyForecast.shouldNotBeNull()
        daily shouldHaveSize 2
        daily[0].day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (31.2 plusOrMinus 0.05)
        daily[0].night?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (25.0 plusOrMinus 0.05)
        daily[0].day?.precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (6.0 plusOrMinus 0.05)
    }

    @Test
    fun `converts raw kelvin dewpoint and ugrd vgrd wind vectors`() {
        val response = json.decodeFromString(
            PanahonAtmoResponse.serializer(),
            readFixture("panahon_atmo_raw_kelvin_uv.json")
        )
        val wrapper = PanahonAtmoConverter.convert(
            response = response,
            timeZone = TimeZone.getTimeZone("Asia/Manila"),
            nowEpochMs = ISO8601Utils.parse("2026-12-11T03:00:00Z").time
        )

        val hour = wrapper.hourlyForecast.shouldNotBeNull().single()
        hour.dewPoint?.inCelsius.shouldNotBeNull() shouldBe (22.0 plusOrMinus 0.05)
        hour.wind?.speed?.inMetersPerSecond.shouldNotBeNull() shouldBe (5.0 plusOrMinus 0.05)
        hour.wind?.degree.shouldNotBeNull() shouldBe (36.87 plusOrMinus 0.1)
        hour.weatherCode shouldBe WeatherCode.PARTLY_CLOUDY
    }

    @Test
    fun `handles empty response safely without crashing`() {
        val wrapper = PanahonAtmoConverter.convert(
            response = PanahonAtmoResponse(),
            timeZone = TimeZone.getTimeZone("Asia/Manila")
        )
        wrapper.hourlyForecast.shouldNotBeNull().shouldBeEmpty()
        wrapper.dailyForecast.shouldNotBeNull().shouldBeEmpty()
        wrapper.current.shouldBeNull()
    }
}
