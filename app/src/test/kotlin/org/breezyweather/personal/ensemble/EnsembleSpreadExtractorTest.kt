package org.breezyweather.personal.ensemble

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.breezyweather.personal.ui.common.ChartScrubHolder
import org.breezyweather.personal.ui.uncertainty.EnsembleSpreadExtractor
import org.breezyweather.personal.ui.uncertainty.PrimaryChartPoint
import org.breezyweather.personal.ui.uncertainty.SpreadChartPoint
import org.breezyweather.personal.ui.uncertainty.SpreadDaySeries
import org.breezyweather.personal.ui.uncertainty.SpreadMetric
import org.junit.jupiter.api.Test
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class EnsembleSpreadExtractorTest {

    @Test
    fun `percentile stats handle 51-member zero-inflated precipitation`() {
        val members = List(40) { 0.0 } + List(6) { 1.5 } + List(5) { 8.0 }
        val stats = EnsembleStatistics.computeStats(members).shouldNotBeNull()

        stats.memberCount shouldBe 51
        stats.p10 shouldBe (0.0 plusOrMinus 1e-6)
        stats.p25 shouldBe (0.0 plusOrMinus 1e-6)
        stats.p50 shouldBe (0.0 plusOrMinus 1e-6)
        stats.p75 shouldBe (0.0 plusOrMinus 1e-6)
        stats.p90 shouldBe (1.5 plusOrMinus 1e-6)
        stats.mean shouldBe ((49.0 / 51.0) plusOrMinus 1e-6)
    }

    @Test
    fun `extractForDay slices day boundaries in Asia_Manila and includes adjacent bounds`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val dayStartMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 0, 0)
        val dayEndMs = epochMs(tz, 2026, Calendar.DECEMBER, 12, 0, 0)

        val hourly = (-2..26).map { hourOffset ->
            val ts = dayStartMs + hourOffset * 3_600_000L
            val base = 24.0 + (hourOffset % 12)
            EnsembleHourlyPoint(
                timestampEpochMs = ts,
                temperatureC = PercentileStats(
                    mean = base,
                    p10 = base - 2.0,
                    p25 = base - 1.0,
                    p50 = base,
                    p75 = base + 1.0,
                    p90 = base + 2.0,
                    memberCount = 51
                )
            )
        }
        val entry = EnsembleForecastCacheEntry(
            locationKey = "14.11_121.14",
            modelId = "ecmwf_ifs025",
            fetchedAtEpochMs = dayStartMs,
            memberCount = 51,
            hourly = hourly
        )

        val extracted = EnsembleSpreadExtractor.extractForDay(
            entry = entry,
            metric = SpreadMetric.TEMPERATURE,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            valueConverter = { c -> c * 9.0 / 5.0 + 32.0 }, // Fahrenheit conversion
            yStep = 5.0
        ).shouldNotBeNull()

        extracted.points shouldHaveSize 25 // 00:00 .. 24:00 inclusive
        extracted.points.first().timestampEpochMs shouldBe dayStartMs
        extracted.points.last().timestampEpochMs shouldBe dayEndMs
        extracted.maxY shouldBeGreaterThan extracted.minY
        extracted.points.all {
            val s = it.stats
            s.p10 <= s.p25 && s.p25 <= s.p50 && s.p50 <= s.p75 && s.p75 <= s.p90
        } shouldBe true
    }

    @Test
    fun `extractForDay handles dry precipitation day with non-degenerate Y bounds`() {
        val tz = TimeZone.getTimeZone("America/New_York")
        val dayStartMs = epochMs(tz, 2026, Calendar.MARCH, 8, 0, 0) // DST spring-forward day (23h)
        val dayEndMs = epochMs(tz, 2026, Calendar.MARCH, 9, 0, 0)

        val hourly = (0..22).map { idx ->
            EnsembleHourlyPoint(
                timestampEpochMs = dayStartMs + idx * 3_600_000L,
                precipitationMm = PercentileStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 40)
            )
        }
        val entry = EnsembleForecastCacheEntry(
            locationKey = "40.71_-74.01",
            modelId = "icon_seamless",
            fetchedAtEpochMs = dayStartMs,
            memberCount = 40,
            hourly = hourly
        )

        val extracted = EnsembleSpreadExtractor.extractForDay(
            entry = entry,
            metric = SpreadMetric.PRECIPITATION,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            minPositiveMaxY = 10.0,
            yStep = 2.0
        ).shouldNotBeNull()

        extracted.minY shouldBe 0.0
        extracted.maxY shouldBe 10.0
    }

    @Test
    fun `extractForDay returns null when fewer than two points exist in day`() {
        val tz = TimeZone.getTimeZone("UTC")
        val dayStartMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 0, 0)
        val dayEndMs = epochMs(tz, 2026, Calendar.DECEMBER, 12, 0, 0)

        val entry = EnsembleForecastCacheEntry(
            locationKey = "0.00_0.00",
            modelId = "ecmwf_ifs025",
            fetchedAtEpochMs = dayStartMs,
            memberCount = 51,
            hourly = listOf(
                EnsembleHourlyPoint(
                    timestampEpochMs = dayStartMs + 3_600_000L,
                    windSpeedMs = PercentileStats(3.0, 2.0, 2.5, 3.0, 3.5, 4.0, 51)
                )
            )
        )

        EnsembleSpreadExtractor.extractForDay(
            entry = entry,
            metric = SpreadMetric.WIND,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs
        ).shouldBeNull()
    }

    @Test
    fun `extractForDay handles humidity and pressure metrics and expands bounds for Mode B primary line`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val dayStartMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 0, 0)
        val dayEndMs = epochMs(tz, 2026, Calendar.DECEMBER, 12, 0, 0)

        val hourly = (0..6).map { idx ->
            val ts = dayStartMs + idx * 3_600_000L
            EnsembleHourlyPoint(
                timestampEpochMs = ts,
                temperatureC = PercentileStats(28.0, 26.0, 27.0, 28.0, 29.0, 30.0, 51),
                relativeHumidityStatsPct = PercentileStats(75.0, 62.0, 68.0, 75.0, 82.0, 92.0, 51),
                pressureMslHpa = PercentileStats(1012.0, 1009.0, 1010.5, 1012.0, 1013.5, 1015.0, 51)
            )
        }
        val entry = EnsembleForecastCacheEntry(
            locationKey = "overlay_ecmwf_ifs025_14.11_121.14",
            modelId = "ecmwf_ifs025",
            fetchedAtEpochMs = dayStartMs,
            memberCount = 51,
            hourly = hourly
        )

        val humiditySeries = EnsembleSpreadExtractor.extractForDay(
            entry = entry,
            metric = SpreadMetric.HUMIDITY,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            yStep = 20.0,
            primaryPoints = listOf(
                PrimaryChartPoint(dayStartMs, 80.0),
                PrimaryChartPoint(dayStartMs + 3_600_000L, 85.0)
            )
        ).shouldNotBeNull()
        humiditySeries.minY shouldBe 0.0
        humiditySeries.maxY shouldBe 100.0
        humiditySeries.primaryPoints shouldHaveSize 2

        val pressureSeries = EnsembleSpreadExtractor.extractForDay(
            entry = entry,
            metric = SpreadMetric.PRESSURE,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            valueConverter = { hpa -> hpa },
            yStep = 5.0,
            defaultMinY = 1005.25,
            defaultMaxY = 1021.25,
            primaryPoints = listOf(
                PrimaryChartPoint(dayStartMs, 1001.0),
                PrimaryChartPoint(dayStartMs + 3_600_000L, 1004.0)
            )
        ).shouldNotBeNull()
        pressureSeries.minY shouldBe 1000.0
        pressureSeries.maxY shouldBe 1025.0
        EnsembleSpreadExtractor.hasMetricData(entry, SpreadMetric.PRESSURE) shouldBe true
        EnsembleSpreadExtractor.hasMetricData(entry, SpreadMetric.WIND) shouldBe false
    }

    @Test
    fun `resolveMarkerDisplayValue uses active model rainfall in overlay mode instead of ensemble mean`() {
        val t0 = 1_797_001_200_000L // 2026-12-11T15:00:00Z (exact UTC hour)
        val t1 = t0 + 3_600_000L
        val series = SpreadDaySeries(
            modelId = "ecmwf_ifs025",
            memberCount = 51,
            points = listOf(
                SpreadChartPoint(t0, PercentileStats(0.0, 0.0, 0.0, 0.0, 0.2, 0.5, 51)),
                SpreadChartPoint(t1, PercentileStats(0.4, 0.0, 0.0, 0.2, 0.8, 1.5, 51))
            ),
            primaryPoints = listOf(
                PrimaryChartPoint(t0, 4.2),
                PrimaryChartPoint(t1, 1.8)
            ),
            minY = 0.0,
            maxY = 10.0
        )

        val overlayResolved = EnsembleSpreadExtractor.resolveMarkerDisplayValue(
            series = series,
            targetX = t0,
            isOverlayMode = true
        ).shouldNotBeNull()
        overlayResolved.first shouldBe t0
        overlayResolved.second shouldBe (4.2 plusOrMinus 1e-6)

        val nativeResolved = EnsembleSpreadExtractor.resolveMarkerDisplayValue(
            series = series,
            targetX = t0,
            isOverlayMode = false
        ).shouldNotBeNull()
        nativeResolved.first shouldBe t0
        nativeResolved.second shouldBe (0.0 plusOrMinus 1e-6)
    }

    @Test
    fun `computeSmartPrecipUpperAndStep scales small rain cleanly and detects all-zero spread`() {
        EnsembleSpreadExtractor.computeSmartPrecipUpperAndStep(0.0) shouldBe (3.0 to 1.0)
        EnsembleSpreadExtractor.computeSmartPrecipUpperAndStep(1.5) shouldBe (3.0 to 1.0)
        EnsembleSpreadExtractor.computeSmartPrecipUpperAndStep(3.0) shouldBe (4.0 to 1.0)
        EnsembleSpreadExtractor.computeSmartPrecipUpperAndStep(6.0) shouldBe (8.0 to 2.0)
        EnsembleSpreadExtractor.computeSmartPrecipUpperAndStep(14.0) shouldBe (20.0 to 5.0)

        val tz = TimeZone.getTimeZone("Asia/Manila")
        val dayStartMs = epochMs(tz, 2026, Calendar.DECEMBER, 11, 0, 0)
        val dayEndMs = epochMs(tz, 2026, Calendar.DECEMBER, 12, 0, 0)

        val dryEntry = EnsembleForecastCacheEntry(
            locationKey = "14.11_121.14",
            modelId = "ecmwf_ifs025",
            fetchedAtEpochMs = dayStartMs,
            memberCount = 51,
            hourly = (0..5).map { idx ->
                EnsembleHourlyPoint(
                    timestampEpochMs = dayStartMs + idx * 3_600_000L,
                    precipitationMm = PercentileStats(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 51)
                )
            }
        )
        val drySeries = EnsembleSpreadExtractor.extractForDay(
            entry = dryEntry,
            metric = SpreadMetric.PRECIPITATION,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            minPositiveMaxY = 3.0,
            yStep = 1.0
        ).shouldNotBeNull()
        drySeries.isAllZeroSpread shouldBe true
        drySeries.maxY shouldBe 3.0

        val wetEntry = dryEntry.copy(
            hourly = dryEntry.hourly.mapIndexed { idx, pt ->
                if (idx == 2) {
                    pt.copy(precipitationMm = PercentileStats(0.6, 0.0, 0.1, 0.3, 0.9, 1.4, 51))
                } else {
                    pt
                }
            }
        )
        val wetSeries = EnsembleSpreadExtractor.extractForDay(
            entry = wetEntry,
            metric = SpreadMetric.PRECIPITATION,
            dayStartMs = dayStartMs,
            dayEndMs = dayEndMs,
            minPositiveMaxY = 3.0,
            yStep = 1.0
        ).shouldNotBeNull()
        wetSeries.isAllZeroSpread shouldBe false
        wetSeries.maxY shouldBe 3.0
    }

    @Test
    fun `unified scrub slots guarantee card time and value match floating marker pill for every index in overlay and native modes`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val dayStartMs = epochMs(tz, 2026, Calendar.DECEMBER, 23, 0, 0)
        val hourMs = 3_600_000L
        val fmt = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }
        val formatTime: (Long) -> String = { ts -> fmt.format(Date(ts)) }
        val formatValue: (Double) -> String = { v -> String.format(Locale.US, "%.1f mph", v) }

        // Mode B Overlay with 6-hourly ensemble grid (days 4-7) and hourly primary grid (00:00..23:00)
        val ensemblePoints = listOf(0, 6, 12, 18, 24).map { h ->
            val mean = 8.0 + h * 0.2
            SpreadChartPoint(
                timestampEpochMs = dayStartMs + h * hourMs,
                stats = PercentileStats(mean, mean - 2.0, mean - 1.0, mean, mean + 1.0, mean + 2.0, 51)
            )
        }
        val primaryPoints = (0..23).map { h ->
            PrimaryChartPoint(
                timestampEpochMs = dayStartMs + h * hourMs,
                value = 5.0 + h * 0.5
            )
        }
        val overlaySeries = SpreadDaySeries(
            modelId = "ecmwf_ifs025",
            memberCount = 51,
            points = ensemblePoints,
            primaryPoints = primaryPoints,
            minY = 0.0,
            maxY = 25.0
        )

        val overlaySlots = EnsembleSpreadExtractor.buildUnifiedScrubSlots(overlaySeries, isOverlayMode = true, timeZone = tz)
        // Sorted union of 00:00..23:00 (primary) and 00:00,06:00,12:00,18:00,24:00 (ensemble) = 25 slots
        overlaySlots shouldHaveSize 25
        val slotsByEpochHour = EnsembleSpreadExtractor.buildScrubSlotMapByEpochHour(overlaySlots)
        val sortedEpochHours = overlaySlots.map { it.epochHour }
        val scrubHolder = ChartScrubHolder()

        for (slot in overlaySlots) {
            val rawX = slot.timestampEpochMs
            // Simulate scrubbing both on exact hour X and slightly offset (+12 min) X
            for (probeX in listOf(rawX, rawX + 12L * 60_000L)) {
                val snappedEpochHour = scrubHolder.syncFromEpochMs(
                    rawEpochMs = probeX,
                    sortedEpochHours = sortedEpochHours,
                    availableEpochHours = slotsByEpochHour.keys,
                    timeZone = tz
                )
                snappedEpochHour shouldBe slot.epochHour
                scrubHolder.activeEpochHour shouldBe slot.epochHour

                val cardSlot = slotsByEpochHour[scrubHolder.activeEpochHour].shouldNotBeNull()
                val pillSlot = slotsByEpochHour[snappedEpochHour].shouldNotBeNull()

                val cardTime = formatTime(cardSlot.timestampEpochMs)
                val cardValue = formatValue(cardSlot.headlineValue)
                val pillLabel = EnsembleSpreadExtractor.formatUnifiedPillLabel(pillSlot, formatTime, formatValue)

                cardTime shouldBe formatTime(rawX)
                cardSlot.epochHour shouldBe pillSlot.epochHour
                pillLabel shouldBe "$cardTime · $cardValue"
            }
        }

        // Mode A Native Ensemble (no primary overlay)
        val nativeSlots = EnsembleSpreadExtractor.buildUnifiedScrubSlots(overlaySeries, isOverlayMode = false, timeZone = tz)
        nativeSlots shouldHaveSize 5
        val nativeByEpochHour = EnsembleSpreadExtractor.buildScrubSlotMapByEpochHour(nativeSlots)
        val nativeEpochHours = nativeSlots.map { it.epochHour }
        val nativeHolder = ChartScrubHolder()

        for (slot in nativeSlots) {
            val rawX = slot.timestampEpochMs
            val snappedEpochHour = nativeHolder.syncFromEpochMs(
                rawEpochMs = rawX,
                sortedEpochHours = nativeEpochHours,
                availableEpochHours = nativeByEpochHour.keys,
                timeZone = tz
            )
            snappedEpochHour shouldBe slot.epochHour
            val cardSlot = nativeByEpochHour[nativeHolder.activeEpochHour].shouldNotBeNull()
            val pillLabel = EnsembleSpreadExtractor.formatUnifiedPillLabel(
                slot = nativeByEpochHour[snappedEpochHour].shouldNotBeNull(),
                formatTime = formatTime,
                formatValue = formatValue
            )
            pillLabel shouldBe "${formatTime(cardSlot.timestampEpochMs)} · ${formatValue(cardSlot.headlineValue)}"
        }
    }

    @Test
    fun `epochHour scrub alignment has zero-hour drift on future days with mismatched-length 18h vs 24h series`() {
        val tz = TimeZone.getTimeZone("Asia/Manila")
        val dec26StartMs = epochMs(tz, 2026, Calendar.DECEMBER, 26, 0, 0)
        val dec26EndMs = epochMs(tz, 2026, Calendar.DECEMBER, 27, 0, 0)
        val hourMs = 3_600_000L
        val fmt = SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = tz }
        val formatTime: (Long) -> String = { ts -> fmt.format(Date(ts)) }
        val formatPct: (Double) -> String = { v -> "${v.toInt()}%" }

        // Ensemble covers full 24h+1 (00:00..24:00) on Dec 26 (25 points, e.g. 24-hour day).
        val ensembleHourly = (0..24).map { h ->
            val meanRh = 50.0 + h
            EnsembleHourlyPoint(
                timestampEpochMs = dec26StartMs + h * hourMs,
                relativeHumidityStatsPct = PercentileStats(
                    mean = meanRh,
                    p10 = meanRh - 8.0,
                    p25 = meanRh - 4.0,
                    p50 = meanRh,
                    p75 = meanRh + 4.0,
                    p90 = meanRh + 8.0,
                    memberCount = 51
                )
            )
        }
        val entry = EnsembleForecastCacheEntry(
            locationKey = "overlay_ecmwf_ifs025_14.11_121.14",
            modelId = "ecmwf_ifs025",
            fetchedAtEpochMs = dec26StartMs,
            memberCount = 51,
            hourly = ensembleHourly
        )

        // Primary model starts 6 hours late (18-hour series: 06:00..23:00), plus an off-day point at Dec 25 23:00.
        // With raw list indexing `entries[i]`, index 9 would be 15:00 on primary vs 09:00 on ensemble (massive drift!).
        val primaryPoints = buildList {
            add(PrimaryChartPoint(dec26StartMs - hourMs, 99.0)) // Off-day Dec 25 23:00 — must be excluded
            for (h in 6..23) {
                // Distinct per-hour humidity (e.g. 15:00 -> 68%, 17:00 -> 75%)
                val rh = when (h) {
                    15 -> 68.0
                    17 -> 75.0
                    else -> 55.0 + h
                }
                add(PrimaryChartPoint(dec26StartMs + h * hourMs, rh))
            }
        }

        val series = EnsembleSpreadExtractor.extractForDay(
            entry = entry,
            metric = SpreadMetric.HUMIDITY,
            dayStartMs = dec26StartMs,
            dayEndMs = dec26EndMs,
            yStep = 20.0,
            primaryPoints = primaryPoints,
            timeZone = tz
        ).shouldNotBeNull()

        series.primaryPoints shouldHaveSize 18 // Exactly 06:00..23:00
        series.points shouldHaveSize 25 // Exactly 00:00..24:00

        val slots = EnsembleSpreadExtractor.buildUnifiedScrubSlots(series, isOverlayMode = true, timeZone = tz)
        slots shouldHaveSize 25
        val slotsByEpochHour = EnsembleSpreadExtractor.buildScrubSlotMapByEpochHour(slots)
        val sortedEpochHours = slots.map { it.epochHour }
        val scrubHolder = ChartScrubHolder()

        // Verify EVERY single hour from 00:00 through 24:00 has 0-hour drift between card & pill!
        for (h in 0..24) {
            val targetMs = dec26StartMs + h * hourMs
            val expectedEpochHour = EnsembleSpreadExtractor.toEpochHour(targetMs, tz)
            val snappedEpochHour = scrubHolder.syncFromEpochMs(
                rawEpochMs = targetMs,
                sortedEpochHours = sortedEpochHours,
                availableEpochHours = slotsByEpochHour.keys,
                timeZone = tz
            )
            snappedEpochHour shouldBe expectedEpochHour
            scrubHolder.activeEpochHour shouldBe expectedEpochHour

            val cardSlot = slotsByEpochHour[scrubHolder.activeEpochHour].shouldNotBeNull()
            val pillSlot = slotsByEpochHour[snappedEpochHour].shouldNotBeNull()

            formatTime(cardSlot.timestampEpochMs) shouldBe formatTime(targetMs)
            formatTime(pillSlot.timestampEpochMs) shouldBe formatTime(targetMs)
            cardSlot.headlineValue shouldBe pillSlot.headlineValue
            EnsembleSpreadExtractor.formatUnifiedPillLabel(pillSlot, formatTime, formatPct) shouldBe
                "${formatTime(cardSlot.timestampEpochMs)} · ${formatPct(cardSlot.headlineValue)}"

            if (h in 6..23) {
                cardSlot.primaryValue.shouldNotBeNull()
                if (h == 15) cardSlot.headlineValue shouldBe (68.0 plusOrMinus 1e-6)
                if (h == 17) cardSlot.headlineValue shouldBe (75.0 plusOrMinus 1e-6)
            } else {
                // Hours outside 18h primary coverage (00:00..05:00 and 24:00) cleanly report ensemble mean
                cardSlot.primaryValue.shouldBeNull()
                cardSlot.headlineValue shouldBe (50.0 + h plusOrMinus 1e-6)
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
