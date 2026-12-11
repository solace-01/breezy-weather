package org.breezyweather.personal.ensemble

import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class EnsembleStatisticsTest {

    @Test
    fun `computeStats computes exact mean and R7 percentiles`() {
        val stats = EnsembleStatistics.computeStats(
            listOf(34.0, 25.0, null, 27.0, Double.NaN, 28.0, 26.0, Double.POSITIVE_INFINITY)
        ).shouldNotBeNull()

        stats.memberCount shouldBe 5
        stats.mean shouldBe (28.0 plusOrMinus 1e-6)
        stats.p10 shouldBe (25.4 plusOrMinus 1e-6)
        stats.p25 shouldBe (26.0 plusOrMinus 1e-6)
        stats.p50 shouldBe (27.0 plusOrMinus 1e-6)
        stats.p75 shouldBe (28.0 plusOrMinus 1e-6)
        stats.p90 shouldBe (31.6 plusOrMinus 1e-6)
    }

    @Test
    fun `computeStats returns null when no finite values exist`() {
        EnsembleStatistics.computeStats(listOf(null, Double.NaN, Double.NEGATIVE_INFINITY)).shouldBeNull()
        EnsembleStatistics.computeStats(emptyList()).shouldBeNull()
    }

    @Test
    fun `precipitationProbabilityPct counts members meeting threshold`() {
        val prob = EnsembleStatistics.precipitationProbabilityPct(
            listOf(0.0, 0.05, 0.1, 2.5, null),
            thresholdMm = 0.1
        ).shouldNotBeNull()

        prob shouldBe (50.0 plusOrMinus 1e-6)
    }

    @Test
    fun `circularMeanDegrees wraps across 360 boundary`() {
        val meanDeg = EnsembleStatistics.circularMeanDegrees(
            listOf(350.0, 10.0)
        ).shouldNotBeNull()

        val wrapped = if (meanDeg > 180.0) 360.0 - meanDeg else meanDeg
        wrapped shouldBe (0.0 plusOrMinus 1e-6)
    }

    @Test
    fun `EnsembleCacheStore persists and reloads entries`(@TempDir tempDir: File) {
        val writerStore = EnsembleCacheStore(tempDir)
        val key = writerStore.locationKey(14.11, 121.14)
        key shouldBe "14.11_121.14"

        val entry = EnsembleForecastCacheEntry(
            locationKey = key,
            modelId = "ecmwf_ifs025",
            fetchedAtEpochMs = 1797033600000L,
            memberCount = 51,
            hourly = listOf(
                EnsembleHourlyPoint(
                    timestampEpochMs = 1797033600000L,
                    temperatureC = PercentileStats(28.0, 25.4, 26.0, 27.0, 28.0, 31.6, 51),
                    precipitationMm = PercentileStats(1.2, 0.0, 0.0, 0.4, 1.8, 3.5, 51),
                    precipitationProbabilityPct = 60.0,
                    windSpeedMs = PercentileStats(4.0, 2.5, 3.0, 4.0, 5.0, 5.5, 51),
                    windDirectionDeg = 90.0,
                    relativeHumidityPct = 75.0,
                    weatherCodeWmo = 61
                )
            )
        )

        writerStore.put(entry)

        // New instance forces disk read rather than in-memory hit.
        val readerStore = EnsembleCacheStore(tempDir)
        val loaded = readerStore.get(14.11, 121.14).shouldNotBeNull()
        loaded shouldBe entry
    }
}
