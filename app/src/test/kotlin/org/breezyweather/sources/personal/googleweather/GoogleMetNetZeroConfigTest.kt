package org.breezyweather.sources.personal.googleweather

import android.content.Context
import android.content.SharedPreferences
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceFeature
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Test
import retrofit2.Retrofit
import java.util.TimeZone

class GoogleMetNetZeroConfigTest {

    private fun createService(apiKey: String = ""): GoogleMetNetService {
        val storage = mutableMapOf<String, String?>("apikey" to apiKey)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true) {
            every { putString(any(), any()) } answers {
                storage[firstArg()] = secondArg()
                this@mockk
            }
        }
        val prefs = mockk<SharedPreferences>(relaxed = true) {
            every { getString(any(), any()) } answers {
                storage[firstArg()] ?: secondArg()
            }
            every { edit() } returns editor
        }
        val context = mockk<Context>(relaxed = true) {
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        val sharedConfig = GoogleWeatherSharedConfig(context)
        return GoogleMetNetService(
            sharedConfig = sharedConfig,
            okHttpClient = OkHttpClient(),
            client = mockk<Retrofit.Builder>(relaxed = true)
        )
    }

    @Test
    fun `GoogleMetNetService is configured and unrestricted even with no API key`() {
        val service = createService(apiKey = "")
        service.isConfigured shouldBe true
        service.isRestricted shouldBe false
        service.isUsingKeylessFallback() shouldBe true
        service.supportedFeatures.keys shouldBe setOf(SourceFeature.MINUTELY)

        val keyedService = createService(apiKey = "demo-key")
        keyedService.isConfigured shouldBe true
        keyedService.isUsingKeylessFallback() shouldBe false
    }

    @Test
    fun `parses keyless Open-Meteo 15m and 0-12h hourly precipitation payload accurately`() {
        val nowSec = 1_797_487_200L
        val payload = """
            {
              "minutely_15": {
                "time": [$nowSec, ${nowSec + 900}, ${nowSec + 1800}, ${nowSec + 2700}],
                "precipitation": [0.25, 0.5, 0.0, 1.0]
              },
              "hourly": {
                "time": [$nowSec, ${nowSec + 3600}],
                "precipitation": [0.8, 3.2],
                "precipitation_probability": [45.0, 80.0]
              }
            }
        """.trimIndent()

        val parsed = GoogleMetNetService.parseOpenMeteoNowcastJson(
            rawJson = payload,
            nowEpochMs = nowSec * 1000L
        )

        val minutely = parsed.minutelyForecast.shouldNotBeNull()
        minutely shouldHaveSize 4
        minutely[0].minuteInterval shouldBe 15
        // 0.25 mm / 15 min -> 1.0 mm/h
        minutely[0].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (1.0 plusOrMinus 0.01)
        // 0.5 mm / 15 min -> 2.0 mm/h
        minutely[1].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (2.0 plusOrMinus 0.01)
        // 1.0 mm / 15 min -> 4.0 mm/h
        minutely[3].precipitationIntensity?.inMillimeters.shouldNotBeNull() shouldBe (4.0 plusOrMinus 0.01)

        val hourly = parsed.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 2
        hourly[0].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (0.8 plusOrMinus 0.01)
        hourly[0].precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (45.0 plusOrMinus 0.01)
        hourly[1].precipitation?.total?.inMillimeters.shouldNotBeNull() shouldBe (3.2 plusOrMinus 0.01)
        hourly[1].precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (80.0 plusOrMinus 0.01)
    }

    @Test
    fun `requestWeather skips network when MINUTELY is not requested`() {
        val service = createService(apiKey = "")
        val ctx = mockk<Context>(relaxed = true)
        val loc = Location(
            city = "Sto. Tomas",
            latitude = 14.11,
            longitude = 121.14,
            timeZone = TimeZone.getTimeZone("Asia/Manila")
        )
        val wrapper = service.requestWeather(ctx, loc, listOf(SourceFeature.FORECAST)).blockingFirst()
        wrapper.failedFeatures shouldBe null
        wrapper.minutelyForecast shouldBe null
    }
}
