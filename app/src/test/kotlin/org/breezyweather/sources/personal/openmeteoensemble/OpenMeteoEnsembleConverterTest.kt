package org.breezyweather.sources.personal.openmeteoensemble

import breezyweather.domain.weather.reference.WeatherCode
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.breezyweather.personal.ensemble.EnsembleCacheStore
import org.breezyweather.sources.personal.openmeteoensemble.json.OpenMeteoEnsembleResponse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.TimeZone

class OpenMeteoEnsembleConverterTest {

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
    fun `computes per-hour percentiles mean and stores cache entry`(@TempDir tempDir: File) {
        val response = json.decodeFromString(
            OpenMeteoEnsembleResponse.serializer(),
            readFixture("openmeteo_ensemble_ecmwf.json")
        )
        val cacheStore = EnsembleCacheStore(tempDir)
        val locationKey = cacheStore.locationKey(14.11, 121.14)

        val meanResult = OpenMeteoEnsembleConverter.convert(
            response = response,
            locationKey = locationKey,
            modelId = "ecmwf_ifs025",
            headlineStat = "mean",
            timeZone = TimeZone.getTimeZone("UTC"),
            nowEpochMs = 1797033600000L
        )
        cacheStore.put(meanResult.cacheEntry)

        val cached = cacheStore.get(14.11, 121.14).shouldNotBeNull()
        cached.memberCount shouldBe 5
        cached.hourly shouldHaveSize 3

        val h0Stats = cached.hourly[0].temperatureC.shouldNotBeNull()
        h0Stats.mean shouldBe (28.0 plusOrMinus 1e-6)
        h0Stats.p10 shouldBe (25.4 plusOrMinus 1e-6)
        h0Stats.p25 shouldBe (26.0 plusOrMinus 1e-6)
        h0Stats.p50 shouldBe (27.0 plusOrMinus 1e-6)
        h0Stats.p75 shouldBe (28.0 plusOrMinus 1e-6)
        h0Stats.p90 shouldBe (31.6 plusOrMinus 1e-6)

        val h0HumidityStats = cached.hourly[0].relativeHumidityStatsPct.shouldNotBeNull()
        h0HumidityStats.mean shouldBe (82.0 plusOrMinus 1e-6)
        h0HumidityStats.p50 shouldBe (82.0 plusOrMinus 1e-6)

        val h0PressureStats = cached.hourly[0].pressureMslHpa.shouldNotBeNull()
        h0PressureStats.mean shouldBe (1013.0 plusOrMinus 1e-6)
        h0PressureStats.p50 shouldBe (1012.0 plusOrMinus 1e-6)

        val hourlyMean = meanResult.weatherWrapper.hourlyForecast.shouldNotBeNull()
        hourlyMean shouldHaveSize 3
        hourlyMean[0].temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (28.0 plusOrMinus 0.05)
        hourlyMean[0].precipitationProbability?.total?.inPercent.shouldNotBeNull() shouldBe (20.0 plusOrMinus 0.05)
        hourlyMean[0].pressure?.inHectopascals.shouldNotBeNull() shouldBe (1013.0 plusOrMinus 0.05)
        hourlyMean[0].weatherCode shouldBe WeatherCode.PARTLY_CLOUDY
        hourlyMean[1].weatherCode shouldBe WeatherCode.RAIN

        // Verify headlineStat = "p50" switches primary scalar temperature from mean (28.0) to median (27.0).
        val medianResult = OpenMeteoEnsembleConverter.convert(
            response = response,
            locationKey = locationKey,
            modelId = "ecmwf_ifs025",
            headlineStat = "p50",
            timeZone = TimeZone.getTimeZone("UTC"),
            nowEpochMs = 1797033600000L
        )
        val hourlyMedian = medianResult.weatherWrapper.hourlyForecast.shouldNotBeNull()
        hourlyMedian[0].temperature?.temperature?.inCelsius.shouldNotBeNull() shouldBe (27.0 plusOrMinus 0.05)
        medianResult.weatherWrapper.dailyForecast.shouldNotBeNull() shouldHaveSize 2
    }

    @Test
    fun `parses multi-model suffixed keys and ISO timestamps`() {
        val response = json.decodeFromString(
            OpenMeteoEnsembleResponse.serializer(),
            readFixture("openmeteo_ensemble_multimodel.json")
        )
        val result = OpenMeteoEnsembleConverter.convert(
            response = response,
            locationKey = "14.11_121.14",
            modelId = "ecmwf_ifs025",
            headlineStat = "mean",
            timeZone = TimeZone.getTimeZone("UTC")
        )

        result.cacheEntry.memberCount shouldBe 3
        result.cacheEntry.hourly shouldHaveSize 2
        result.cacheEntry.hourly[0].temperatureC?.mean.shouldNotBeNull() shouldBe (26.0 plusOrMinus 1e-6)
        result.cacheEntry.hourly[1].precipitationProbabilityPct.shouldNotBeNull() shouldBe (100.0 plusOrMinus 1e-6)
    }
}
