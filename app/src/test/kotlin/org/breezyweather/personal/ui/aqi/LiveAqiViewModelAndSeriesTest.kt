package org.breezyweather.personal.ui.aqi

import breezyweather.domain.weather.model.AirQuality
import breezyweather.domain.weather.model.Hourly
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.breezyweather.domain.weather.index.PollutantIndex
import org.breezyweather.personal.aqi.LiveAqiProvider
import org.breezyweather.personal.aqi.LiveAqiRepository
import org.breezyweather.personal.aqi.LiveAqiSnapshot
import org.breezyweather.personal.aqi.LiveAqiStationReading
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.microgramsPerCubicMeter
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.milligramsPerCubicMeter
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class LiveAqiViewModelAndSeriesTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleSnapshot(key: String, vararg providers: LiveAqiProvider): LiveAqiSnapshot {
        val stations = providers.mapIndexed { idx, provider ->
            LiveAqiStationReading(
                provider = provider,
                stationId = "s_$idx",
                stationName = "Station $idx",
                latitude = 14.11,
                longitude = 121.14,
                distanceKm = 2.0 + idx,
                observedAtEpochMs = 1_797_000_000_000L,
                breezyAqi = 42 + idx
            )
        }
        return LiveAqiSnapshot(
            locationKey = key,
            fetchedAtEpochMs = 1_797_000_000_000L,
            usedRadiusKm = 25,
            stations = stations,
            queriedProviders = providers.toList()
        )
    }

    @Test
    fun `ensureLoaded memoizes by formattedId and does not refetch on repeated calls`() = runTest(testDispatcher) {
        val repository = mockk<LiveAqiRepository>()
        coEvery { repository.getLiveAqi(14.11, 121.14, false) } returns sampleSnapshot(
            "14.11_121.14",
            LiveAqiProvider.IQAIR,
            LiveAqiProvider.WAQI,
            LiveAqiProvider.IQAIR
        )
        coEvery { repository.getLiveAqi(14.60, 120.98, false) } returns sampleSnapshot(
            "14.60_120.98",
            LiveAqiProvider.AIRGRADIENT
        )
        coEvery { repository.getLiveAqi(14.11, 121.14, true) } returns sampleSnapshot(
            "14.11_121.14",
            LiveAqiProvider.OPENAQ
        )

        val vm = LiveAqiViewModel(repository, testDispatcher)

        // Repeated calls for the same formattedId (e.g. tab switch / scrub / re-entry) only fetch once
        vm.ensureLoaded("loc_1", 14.11, 121.14)
        vm.ensureLoaded("loc_1", 14.11, 121.14)
        advanceUntilIdle()
        vm.ensureLoaded("loc_1", 14.11, 121.14)
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.getLiveAqi(14.11, 121.14, false) }

        val state1 = vm.states.value["loc_1"].shouldNotBeNull()
        state1.isLoading shouldBe false
        state1.hasError shouldBe false
        state1.loadedProviderBadges.shouldContainExactly("IQAir", "WAQI")

        // Second formattedId loads independently
        vm.ensureLoaded("loc_2", 14.60, 120.98)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.getLiveAqi(14.60, 120.98, false) }
        vm.states.value["loc_2"].shouldNotBeNull().loadedProviderBadges.shouldContainExactly("AirGradient")

        // Explicit refresh forces a fresh fetch
        vm.refresh("loc_1", 14.11, 121.14)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.getLiveAqi(14.11, 121.14, true) }
        vm.states.value["loc_1"].shouldNotBeNull().loadedProviderBadges.shouldContainExactly("OpenAQ")
    }

    @Test
    fun `failed initial load clears reservation so subsequent ensureLoaded retries`() = runTest(testDispatcher) {
        val repository = mockk<LiveAqiRepository>()
        coEvery { repository.getLiveAqi(14.11, 121.14, false) } throws IOException("Timeout") andThen sampleSnapshot(
            "14.11_121.14",
            LiveAqiProvider.AIRGRADIENT
        )

        val vm = LiveAqiViewModel(repository, testDispatcher)
        vm.ensureLoaded("loc_retry", 14.11, 121.14)
        advanceUntilIdle()

        val failed = vm.states.value["loc_retry"].shouldNotBeNull()
        failed.isLoading shouldBe false
        failed.hasError shouldBe true

        vm.ensureLoaded("loc_retry", 14.11, 121.14)
        advanceUntilIdle()

        coVerify(exactly = 2) { repository.getLiveAqi(14.11, 121.14, false) }
        val recovered = vm.states.value["loc_retry"].shouldNotBeNull()
        recovered.isLoading shouldBe false
        recovered.hasError shouldBe false
        recovered.loadedProviderBadges.shouldContainExactly("AirGradient")
    }

    @Test
    fun `AqiChartSeriesBuilder precomputes AQI and all pollutant series sorted by time`() {
        val t0 = 1_797_033_600_000L
        val t1 = t0 + 3_600_000L
        val t2 = t0 + 7_200_000L

        val hourlyUnsorted = listOf(
            Hourly(
                date = Date(t2),
                airQuality = AirQuality(
                    pM25 = 24.0.microgramsPerCubicMeter,
                    pM10 = 40.0.microgramsPerCubicMeter,
                    o3 = 75.0.microgramsPerCubicMeter,
                    nO2 = 18.0.microgramsPerCubicMeter,
                    sO2 = 6.0.microgramsPerCubicMeter,
                    cO = 0.8.milligramsPerCubicMeter
                )
            ),
            Hourly(
                date = Date(t0),
                airQuality = AirQuality(
                    pM25 = 12.0.microgramsPerCubicMeter,
                    pM10 = 20.0.microgramsPerCubicMeter,
                    o3 = 50.0.microgramsPerCubicMeter,
                    nO2 = 10.0.microgramsPerCubicMeter
                    // SO2 & CO intentionally omitted in hour 0
                )
            ),
            Hourly(
                date = Date(t1),
                airQuality = AirQuality(
                    pM25 = 18.0.microgramsPerCubicMeter,
                    pM10 = 32.0.microgramsPerCubicMeter,
                    o3 = 62.0.microgramsPerCubicMeter,
                    nO2 = 15.0.microgramsPerCubicMeter,
                    sO2 = 4.0.microgramsPerCubicMeter,
                    cO = 0.5.milligramsPerCubicMeter
                )
            )
        )

        val supported = listOf(
            PollutantIndex.PM25,
            PollutantIndex.PM10,
            PollutantIndex.O3,
            PollutantIndex.NO2,
            PollutantIndex.SO2,
            PollutantIndex.CO
        )

        val seriesMap = AqiChartSeriesBuilder.buildSeriesMap(
            hourlyList = hourlyUnsorted,
            supportedPollutants = supported,
            formatTopLabel = { it.toString() }
        )

        // Overall AQI (null key) + all 6 pollutants
        seriesMap.keys shouldHaveSize 7
        val aqiSeries = seriesMap[null].shouldNotBeNull()
        aqiSeries.xValues.shouldContainExactly(t0, t1, t2)
        aqiSeries.topAxisLabels.size shouldBe 3

        val pm25Series = seriesMap[PollutantIndex.PM25].shouldNotBeNull()
        pm25Series.xValues.shouldContainExactly(t0, t1, t2)
        pm25Series.yValues.shouldContainExactly(12.0, 18.0, 24.0)
        pm25Series.topAxisLabels[t0] shouldBe "12"
        pm25Series.topAxisLabels[t2] shouldBe "24"

        // SO2 & CO skipped hour 0 where they were null, keeping sorted t1, t2
        val so2Series = seriesMap[PollutantIndex.SO2].shouldNotBeNull()
        so2Series.xValues.shouldContainExactly(t1, t2)
        so2Series.yValues.shouldContainExactly(4.0, 6.0)

        val coSeries = seriesMap[PollutantIndex.CO].shouldNotBeNull()
        coSeries.xValues.shouldContainExactly(t1, t2)
        coSeries.yValues.shouldContainExactly(0.5, 0.8)
    }

    @Test
    fun `resolveCurrentHourAirQuality picks exact same current hour for Today so headline matches Actual vs Forecast`() {
        val h18 = 1_797_033_600_000L
        val h19 = h18 + 3_600_000L
        val h20 = h18 + 7_200_000L
        val nowMs = h19 + 15L * 60_000L // 19:15

        val aq18 = AirQuality(pM25 = 18.0.microgramsPerCubicMeter)
        val aq19 = AirQuality(pM25 = 6.0.microgramsPerCubicMeter)
        val aqDailyAvg = AirQuality(pM25 = 12.0.microgramsPerCubicMeter)

        val hourly = listOf(
            Hourly(date = Date(h18), airQuality = aq18),
            Hourly(date = Date(h19), airQuality = aq19),
            Hourly(date = Date(h20), airQuality = aq18)
        )

        val resolvedToday = resolveCurrentHourAirQuality(
            hourlyList = hourly,
            defaultValue = null,
            dailyAirQuality = aqDailyAvg,
            isToday = true,
            nowMs = nowMs
        ).shouldNotBeNull()

        resolvedToday.isCurrentHourMatch shouldBe true
        resolvedToday.timestampEpochMs shouldBe h19
        resolvedToday.airQuality shouldBe aq19

        // Non-today tab falls back cleanly to daily average
        val resolvedFuture = resolveCurrentHourAirQuality(
            hourlyList = hourly,
            defaultValue = null,
            dailyAirQuality = aqDailyAvg,
            isToday = false,
            nowMs = nowMs
        ).shouldNotBeNull()
        resolvedFuture.isCurrentHourMatch shouldBe false
        resolvedFuture.airQuality shouldBe aqDailyAvg
    }
}
