package org.breezyweather.personal.ui.compare

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.HourlyWrapper
import breezyweather.domain.weather.wrappers.TemperatureWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.reactivex.rxjava3.core.Observable
import kotlinx.coroutines.test.runTest
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.personal.ui.common.ChartScrubHolder
import org.breezyweather.sources.SourceManager
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.junit.jupiter.api.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger

class ModelCompareAlignmentTest {

    @Test
    fun `alignSeries snaps half-hour offsets and breaks ties by closest timestamp`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val nowMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 14, 25)
        val windowStart = ModelCompareAlignment.computeWindowStartMs(nowMs, tz)
        val slots = ModelCompareAlignment.buildCanonicalSlots(windowStart, 24)

        val expectedHour0 = epochMs(tz, 2026, Calendar.DECEMBER, 11, 14, 0)
        windowStart shouldBe expectedHour0

        val rawPoints = listOf(
            // Outside before window
            RawModelHourlyPoint(timestampEpochMs = windowStart - 2_000_000L, aqiIndex = 99.0),
            // Two points competing for slot 0: +20m vs +5m -> +5m wins
            RawModelHourlyPoint(timestampEpochMs = windowStart + 20 * 60_000L, aqiIndex = 40.0),
            RawModelHourlyPoint(timestampEpochMs = windowStart + 5 * 60_000L, aqiIndex = 42.0),
            // GEOS-CF :30 timestamp within 30m snap tolerance -> snaps to slot 1
            RawModelHourlyPoint(timestampEpochMs = slots[1] + 30 * 60_000L, aqiIndex = 55.0),
            // Outside after window
            RawModelHourlyPoint(timestampEpochMs = slots.last() + 2_000_000L, aqiIndex = 88.0)
        )

        val aligned = ModelCompareAlignment.alignSeries(rawPoints, slots) { it.aqiIndex }
        aligned shouldContainExactly mapOf(
            slots[0] to 42.0,
            slots[1] to 55.0
        )
    }

    @Test
    fun `computeWindowStartMs respects half-hour timezone offset Asia_Kolkata and DST transition`() {
        val ist = TimeZone.getTimeZone("Asia/Kolkata") // UTC+05:30
        val istNow = epochMs(ist, 2026, Calendar.DECEMBER, 11, 18, 45)
        val istStart = ModelCompareAlignment.computeWindowStartMs(istNow, ist)
        istStart shouldBe epochMs(ist, 2026, Calendar.DECEMBER, 11, 18, 0)

        val ny = TimeZone.getTimeZone("America/New_York")
        val dstNow = epochMs(ny, 2026, Calendar.MARCH, 8, 1, 15)
        val dstStart = ModelCompareAlignment.computeWindowStartMs(dstNow, ny)
        val slots = ModelCompareAlignment.buildCanonicalSlots(dstStart, 24)
        slots shouldHaveSize 24
        (slots.last() - slots.first()) shouldBe 23 * ModelCompareAlignment.HOUR_MS
    }

    @Test
    fun `buildComparisonSnapshot computes 12h and 24h peaks totals and agreement levels`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val nowMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 0, 10)
        val windowStart = ModelCompareAlignment.computeWindowStartMs(nowMs, tz)

        val optA = CompareModelOption("panahon", "panahon", "PANaHON", true, true, false)
        val optB = CompareModelOption("ecmwf", "openmeteo", "ECMWF", true, true, true)

        val pointsA = (0 until 48).map { h ->
            RawModelHourlyPoint(
                timestampEpochMs = windowStart + h * ModelCompareAlignment.HOUR_MS,
                temperatureC = 28.0 + (h % 4),
                precipitationMm = if (h < 12) 1.0 else 2.0,
                precipitationProbPct = if (h < 12) 40.0 else 80.0,
                windSpeedMs = 5.0,
                uvIndex = if (h in 10..14) 8.0 else 1.0,
                aqiIndex = null
            )
        }
        val pointsB = (0 until 48).map { h ->
            RawModelHourlyPoint(
                timestampEpochMs = windowStart + h * ModelCompareAlignment.HOUR_MS,
                temperatureC = 28.5 + (h % 4),
                precipitationMm = if (h < 12) 1.2 else 2.1,
                precipitationProbPct = if (h < 12) 45.0 else 85.0,
                windSpeedMs = 9.0, // +4 m/s spread -> MODERATE
                uvIndex = if (h in 10..14) 4.0 else 1.0, // high spread during 10..14
                aqiIndex = 35.0
            )
        }

        val models = listOf(
            Triple(optA, 0, CachedModelForecast("panahon", nowMs, pointsA)),
            Triple(optB, 1, CachedModelForecast("ecmwf", nowMs, pointsB))
        )

        val precipSnap = ModelCompareAlignment.buildComparisonSnapshot(
            models = models,
            metric = CompareMetric.PRECIPITATION,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            horizon = CompareHorizon.HOURS_48,
            nowEpochMs = nowMs,
            timeZone = tz
        )
        precipSnap.canonicalSlotsMs shouldHaveSize 48
        precipSnap.summaryRows[0].next12hTotal!! shouldBe (12.0 plusOrMinus 1e-6)
        precipSnap.summaryRows[0].next12hPeak!! shouldBe (1.0 plusOrMinus 1e-6)
        precipSnap.summaryRows[0].next12hSecondaryPeak!! shouldBe (40.0 plusOrMinus 1e-6)
        precipSnap.summaryRows[0].next24hTotal!! shouldBe (36.0 plusOrMinus 1e-6)
        precipSnap.summaryRows[0].next24hPeak!! shouldBe (2.0 plusOrMinus 1e-6)
        precipSnap.summaryRows[0].next24hSecondaryPeak!! shouldBe (80.0 plusOrMinus 1e-6)
        precipSnap.agreement.level shouldBe ModelAgreementLevel.HIGH

        val tempSnap = ModelCompareAlignment.buildComparisonSnapshot(
            models = models,
            metric = CompareMetric.TEMPERATURE,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            horizon = CompareHorizon.HOURS_24,
            nowEpochMs = nowMs,
            timeZone = tz
        )
        tempSnap.agreement.level shouldBe ModelAgreementLevel.HIGH
        tempSnap.summaryRows[0].next12hMin!! shouldBe (28.0 plusOrMinus 1e-6)
        tempSnap.summaryRows[0].next12hPeak!! shouldBe (31.0 plusOrMinus 1e-6)

        val windSnap = ModelCompareAlignment.buildComparisonSnapshot(
            models = models,
            metric = CompareMetric.WIND,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            horizon = CompareHorizon.HOURS_24,
            nowEpochMs = nowMs,
            timeZone = tz
        )
        windSnap.agreement.level shouldBe ModelAgreementLevel.MODERATE

        val aqiSnap = ModelCompareAlignment.buildComparisonSnapshot(
            models = models,
            metric = CompareMetric.AIR_QUALITY,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            horizon = CompareHorizon.HOURS_24,
            nowEpochMs = nowMs,
            timeZone = tz
        )
        // Only 1 model has AQI data -> INSUFFICIENT_DATA
        aqiSnap.agreement.level shouldBe ModelAgreementLevel.INSUFFICIENT_DATA
        aqiSnap.summaryRows[0].next24hPeak.shouldBeNull()
        aqiSnap.summaryRows[1].next24hPeak!! shouldBe (35.0 plusOrMinus 1e-6)
    }

    @Test
    fun `repository caches forecasts for 15 minutes and expires or forces refresh`() = runTest {
        var fakeClockMs = 1_797_000_000_000L
        val calls = AtomicInteger(0)

        val fakeSource = object : WeatherSource {
            override val id = "fake_model"
            override val name = "Fake Model"
            override val supportedFeatures = mapOf(SourceFeature.FORECAST to "Fake")
            override val testingLocations = emptyList<Location>()

            override fun requestWeather(
                context: Context,
                location: Location,
                requestedFeatures: List<SourceFeature>,
            ): Observable<WeatherWrapper> {
                calls.incrementAndGet()
                return Observable.just(
                    WeatherWrapper(
                        hourlyForecast = listOf(
                            HourlyWrapper(
                                date = Date(fakeClockMs),
                                temperature = TemperatureWrapper(temperature = 27.0.celsius)
                            ),
                            HourlyWrapper(
                                date = Date(fakeClockMs + ModelCompareAlignment.HOUR_MS),
                                temperature = TemperatureWrapper(temperature = 28.0.celsius)
                            )
                        )
                    )
                )
            }
        }

        val sourceManager = mockk<SourceManager>()
        every { sourceManager.getWeatherSource("fake_model") } returns fakeSource
        val context = mockk<Context>(relaxed = true)

        val repo = ModelCompareRepository(context, sourceManager) { fakeClockMs }
        val location = Location(latitude = 14.11, longitude = 121.14, timeZone = TimeZone.getTimeZone("Asia/Manila"))
        val option = CompareModelOption("fake_model", "fake_model", "Fake Model", true, true, false)

        val first = repo.fetchModel(location, option, forceRefresh = false) as ModelFetchStatus.Loaded
        first.fromCache shouldBe false
        calls.get() shouldBe 1

        // Within 15 min -> served from memory cache
        fakeClockMs += 10L * 60L * 1000L
        val second = repo.fetchModel(location, option, forceRefresh = false) as ModelFetchStatus.Loaded
        second.fromCache shouldBe true
        calls.get() shouldBe 1

        // Force refresh -> bypasses cache
        val forced = repo.fetchModel(location, option, forceRefresh = true) as ModelFetchStatus.Loaded
        forced.fromCache shouldBe false
        calls.get() shouldBe 2

        // Past 15 min TTL -> cache expires and fetches fresh
        fakeClockMs += ModelCompareRepository.CACHE_TTL_MS + 1_000L
        repo.getCached(location, option.compareId).shouldBeNull()
        val third = repo.fetchModel(location, option, forceRefresh = false) as ModelFetchStatus.Loaded
        third.fromCache shouldBe false
        third.forecast.points.shouldNotBeNull()
        calls.get() shouldBe 3
    }

    @Test
    fun `locks model color indices deterministically across precipitation sub-modes`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val nowMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 10, 0)
        val atmoOpt = CompareModelOption("panahon_atmo", "panahon_atmo", "Atmo AI", true, true, false)
        val ifsOpt = CompareModelOption("openmeteo_ecmwf_ifs", "openmeteo", "ECMWF IFS", true, true, false)

        val atmoForecast = CachedModelForecast(
            compareId = "panahon_atmo",
            fetchedAtEpochMs = nowMs,
            points = listOf(
                RawModelHourlyPoint(nowMs, precipitationMm = 2.0, precipitationProbPct = null),
                RawModelHourlyPoint(nowMs + ModelCompareAlignment.HOUR_MS, precipitationMm = 4.0, precipitationProbPct = null)
            )
        )
        val ifsForecast = CachedModelForecast(
            compareId = "openmeteo_ecmwf_ifs",
            fetchedAtEpochMs = nowMs,
            points = listOf(
                RawModelHourlyPoint(nowMs, precipitationMm = 1.0, precipitationProbPct = 60.0),
                RawModelHourlyPoint(nowMs + ModelCompareAlignment.HOUR_MS, precipitationMm = 3.0, precipitationProbPct = 80.0)
            )
        )

        val models = listOf(
            Triple(atmoOpt, CompareModelColorRegistry.colorIndexFor(atmoOpt.compareId), atmoForecast),
            Triple(ifsOpt, CompareModelColorRegistry.colorIndexFor(ifsOpt.compareId), ifsForecast)
        )
        val amountSnap = ModelCompareAlignment.buildComparisonSnapshot(
            models = models,
            metric = CompareMetric.PRECIPITATION,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            horizon = CompareHorizon.HOURS_24,
            nowEpochMs = nowMs,
            timeZone = tz
        )
        val probSnap = ModelCompareAlignment.buildComparisonSnapshot(
            models = models,
            metric = CompareMetric.PRECIPITATION,
            precipSubMode = PrecipSubMode.PROBABILITY_PCT,
            horizon = CompareHorizon.HOURS_24,
            nowEpochMs = nowMs,
            timeZone = tz
        )

        amountSnap.alignedSeries[0].colorIndex shouldBe probSnap.alignedSeries[0].colorIndex
        amountSnap.alignedSeries[1].colorIndex shouldBe probSnap.alignedSeries[1].colorIndex
        (amountSnap.alignedSeries[0].colorIndex != amountSnap.alignedSeries[1].colorIndex) shouldBe true
        probSnap.alignedSeries[0].hourlyValues.isEmpty() shouldBe true
    }

    @Test
    fun `compare precipitation amount Y-axis scales dynamically instead of stretching to 15 mm on light rain`() {
        val lightSeries = listOf(
            AlignedModelSeries(
                compareId = "panahon_atmo",
                displayName = "Atmo AI",
                colorIndex = 0,
                hourlyValues = mapOf(1_000L to 0.1, 2_000L to 0.8, 3_000L to 1.0)
            )
        )
        val (minLight, maxLight, stepLight) = computeChartBounds(
            activeSeries = lightSeries,
            metric = CompareMetric.PRECIPITATION,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            convert = { it },
            temperatureUnit = org.breezyweather.unit.temperature.TemperatureUnit.CELSIUS,
            precipitationUnit = org.breezyweather.unit.precipitation.PrecipitationUnit.MILLIMETER,
            speedUnit = org.breezyweather.unit.speed.SpeedUnit.KILOMETER_PER_HOUR
        )
        minLight shouldBe 0.0
        maxLight shouldBe 3.0
        stepLight shouldBe 1.0

        val moderateSeries = listOf(
            AlignedModelSeries(
                compareId = "panahon_atmo",
                displayName = "Atmo AI",
                colorIndex = 0,
                hourlyValues = mapOf(1_000L to 5.0, 2_000L to 1.0)
            )
        )
        val (_, maxMod, stepMod) = computeChartBounds(
            activeSeries = moderateSeries,
            metric = CompareMetric.PRECIPITATION,
            precipSubMode = PrecipSubMode.AMOUNT_MM,
            convert = { it },
            temperatureUnit = org.breezyweather.unit.temperature.TemperatureUnit.CELSIUS,
            precipitationUnit = org.breezyweather.unit.precipitation.PrecipitationUnit.MILLIMETER,
            speedUnit = org.breezyweather.unit.speed.SpeedUnit.KILOMETER_PER_HOUR
        )
        maxMod shouldBe 8.0
        stepMod shouldBe 2.0
    }

    @Test
    fun `unified compare scrub slots guarantee banner time matches floating marker pill for every index`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val nowMs = epochMs(tz, 2026, Calendar.DECEMBER, 23, 10, 35)
        val windowStart = ModelCompareAlignment.computeWindowStartMs(nowMs, tz)
        val fmt = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }
        val formatTime: (Long) -> String = { ts -> fmt.format(Date(ts)) }

        for (horizonHours in listOf(24, 48)) {
            val canonicalSlots = ModelCompareAlignment.buildCanonicalSlots(windowStart, horizonHours)
            val unifiedSlots = ModelCompareAlignment.buildUnifiedCompareScrubSlots(canonicalSlots, formatTime)
            unifiedSlots shouldHaveSize horizonHours

            val timestamps = unifiedSlots.map { it.timestampEpochMs }
            val indexByTimestamp = timestamps.withIndex().associate { it.value to it.index }
            val scrubHolder = ChartScrubHolder()

            for (expectedIdx in unifiedSlots.indices) {
                val slotTs = timestamps[expectedIdx]
                // Verify both exact X and +/- 15 min scrubbed X snap identically
                for (probeX in listOf(slotTs, slotTs + 15L * 60_000L, slotTs - 15L * 60_000L)) {
                    val snappedIdx = scrubHolder.syncFromRawX(
                        rawX = probeX,
                        timestamps = timestamps,
                        indexByTimestamp = indexByTimestamp
                    )
                    snappedIdx shouldBe expectedIdx
                    scrubHolder.activeIndex shouldBe expectedIdx

                    val bannerSlot = unifiedSlots[scrubHolder.activeIndex]
                    val pillSlot = unifiedSlots[snappedIdx]
                    bannerSlot.timestampEpochMs shouldBe slotTs
                    bannerSlot.formattedTimeLabel shouldBe pillSlot.formattedTimeLabel
                    bannerSlot.formattedTimeLabel shouldBe formatTime(slotTs)
                }
            }
        }
    }

    private fun epochMs(
        tz: TimeZone,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
    ): Long = Calendar.getInstance(tz).apply {
        clear()
        set(year, month, day, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
