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

    @Test
    fun `parses homepage HTML csrf token, nwp-runs, and fallback init`() {
        val html = """
            <html>
              <head>
                <meta name="csrf-token" content="abc123Token">
                <meta name="nwp-runs" content='{"ecmwf":"2026-12-11T00:00:00Z","atmo":"2026-12-11T06:00:00Z"}'>
              </head>
              <body>
                <span id="forecastInitialization" hidden>2026-12-11T00:00:00Z</span>
              </body>
            </html>
        """.trimIndent()

        val meta = PanahonAtmoSessionParser.parseHomepageHtml(html).shouldNotBeNull()
        meta.csrfToken shouldBe "abc123Token"
        PanahonAtmoSessionParser.resolveInitForModel(meta, "atmo") shouldBe "2026-12-11T06:00:00Z"
        PanahonAtmoSessionParser.resolveInitForModel(meta, "ecmwf") shouldBe "2026-12-11T00:00:00Z"
        PanahonAtmoSessionParser.resolveInitForModel(meta, "unknown") shouldBe "2026-12-11T00:00:00Z"

        PanahonAtmoSessionParser.parseHomepageHtml("<html><body>no token</body></html>").shouldBeNull()
    }

    @Test
    fun `converts direct panahon columnar JSON with 15-min intervals and Asia Manila timestamps`() {
        val directPayload = """
            {
              "success": true,
              "model": "atmo",
              "rain_unit": "mm/h",
              "data": {
                "accumulated_rain_1h": [
                  {"forecast_at": "2026-12-11 14:00:00", "value": 0.0},
                  {"forecast_at": "2026-12-11 14:15:00", "value": 0.4},
                  {"forecast_at": "2026-12-11 15:00:00", "value": 1.6},
                  {"forecast_at": "2026-12-11 22:00:00", "value": 0.0}
                ],
                "heat_index": [
                  {"forecast_at": "2026-12-11 14:00:00", "value": 34.5},
                  {"forecast_at": "2026-12-11 14:15:00", "value": 34.8},
                  {"forecast_at": "2026-12-11 15:00:00", "value": 32.1},
                  {"forecast_at": "2026-12-11 22:00:00", "value": 26.2}
                ],
                "wind_speed": [
                  {"forecast_at": "2026-12-11 14:00:00", "value": 3.7},
                  {"forecast_at": "2026-12-11 14:15:00", "value": 4.2},
                  {"forecast_at": "2026-12-11 15:00:00", "value": 5.1},
                  {"forecast_at": "2026-12-11 22:00:00", "value": 2.4}
                ],
                "wind_direction": [
                  {"forecast_at": "2026-12-11 14:00:00", "value": 72.8},
                  {"forecast_at": "2026-12-11 15:00:00", "value": 85.0},
                  {"forecast_at": "2026-12-11 22:00:00", "value": 90.0}
                ],
                "icon": [
                  {"forecast_at": "2026-12-11 14:00:00", "value": "icon-clear-skies"},
                  {"forecast_at": "2026-12-11 15:00:00", "value": "icon-cloudy-skies-with-rainshowers"},
                  {"forecast_at": "2026-12-11 22:00:00", "value": "icon-partly-cloudy-skies"}
                ]
              }
            }
        """.trimIndent()

        val manilaTz = TimeZone.getTimeZone("Asia/Manila")
        // 2026-12-11 15:10 Asia/Manila == 2026-12-11T07:10:00Z
        val nowMs = ISO8601Utils.parse("2026-12-11T07:10:00Z").time

        val wrapper = PanahonAtmoConverter.convertDirectJson(directPayload, manilaTz, nowEpochMs = nowMs)

        val hourly = wrapper.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 3
        hourly[0].weatherCode shouldBe WeatherCode.CLEAR
        hourly[0].weatherText shouldBe "Clear skies"
        hourly[0].temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (34.5 plusOrMinus 0.05)
        hourly[0].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (0.0 plusOrMinus 0.01)

        hourly[1].weatherCode shouldBe WeatherCode.RAIN
        hourly[1].temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (32.1 plusOrMinus 0.05)
        hourly[1].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (1.6 plusOrMinus 0.05)
        hourly[1].wind?.speed?.inMetersPerSecond.shouldNotBeNull() shouldBe (5.1 plusOrMinus 0.05)

        val current = wrapper.current.shouldNotBeNull()
        current.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (32.1 plusOrMinus 0.05)
        current.weatherCode shouldBe WeatherCode.RAIN

        val daily = wrapper.dailyForecast.shouldNotBeNull()
        daily shouldHaveSize 1
        daily[0].day?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (34.5 plusOrMinus 0.05)
        daily[0].night?.temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (26.2 plusOrMinus 0.05)
    }
}
