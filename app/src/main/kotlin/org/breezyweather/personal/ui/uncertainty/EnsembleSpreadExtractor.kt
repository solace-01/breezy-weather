package org.breezyweather.personal.ui.uncertainty

import org.breezyweather.personal.ensemble.EnsembleForecastCacheEntry
import org.breezyweather.personal.ensemble.PercentileStats
import org.breezyweather.personal.ui.common.epochMsToSnappedEpochHour
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

enum class SpreadMetric {
    TEMPERATURE,
    PRECIPITATION,
    WIND,
    HUMIDITY,
    PRESSURE,
}

data class SpreadChartPoint(
    val timestampEpochMs: Long,
    val stats: PercentileStats,
)

data class PrimaryChartPoint(
    val timestampEpochMs: Long,
    val value: Double,
)

data class SpreadDaySeries(
    val modelId: String,
    val memberCount: Int,
    val points: List<SpreadChartPoint>,
    val primaryPoints: List<PrimaryChartPoint> = emptyList(),
    val minY: Double,
    val maxY: Double,
    val isAllZeroSpread: Boolean = false,
)

/**
 * Single source-of-truth scrub slot shared by BOTH the top [SpreadReadoutCard] AND the floating
 * blue marker pill on [EnsembleUncertaintyChart]. Keyed strictly by exact snapped [epochHour]
 * (in the location's timezone) so both surfaces always read the identical timestamp and value
 * even when primary and ensemble series have different start hours or lengths.
 */
data class UnifiedSpreadScrubSlot(
    val index: Int,
    val timestampEpochMs: Long,
    val primaryValue: Double?,
    val ensembleStats: PercentileStats,
    val headlineValue: Double,
    val epochHour: Long = epochMsToSnappedEpochHour(timestampEpochMs),
)

/**
 * Pure JVM helper for slicing cached ensemble percentile distributions to a specific chart day
 * window, aligning active deterministic model lines (Mode B), and converting values into the
 * user's selected display unit.
 */
object EnsembleSpreadExtractor {

    private const val HOUR_MS = 3_600_000L
    private const val HALF_HOUR_MS = 1_800_000L
    private val UTC_TIME_ZONE: TimeZone = TimeZone.getTimeZone("UTC")

    /**
     * Snaps [timestampEpochMs] to the nearest whole hour in [timeZone].
     */
    fun snapToLocationHourMs(
        timestampEpochMs: Long,
        timeZone: TimeZone = UTC_TIME_ZONE,
    ): Long {
        val offsetMs = timeZone.getOffset(timestampEpochMs).toLong()
        val localMs = timestampEpochMs + offsetMs
        val snappedLocalMs = Math.floorDiv(localMs + HALF_HOUR_MS, HOUR_MS) * HOUR_MS
        return snappedLocalMs - offsetMs
    }

    /**
     * Converts [timestampEpochMs] to a canonical, monotonic `epochHour` key in [timeZone].
     */
    fun toEpochHour(
        timestampEpochMs: Long,
        timeZone: TimeZone = UTC_TIME_ZONE,
    ): Long = epochMsToSnappedEpochHour(timestampEpochMs, timeZone)

    fun hasMetricData(
        entry: EnsembleForecastCacheEntry?,
        metric: SpreadMetric,
    ): Boolean {
        if (entry == null || entry.hourly.isEmpty()) return false
        var count = 0
        for (point in entry.hourly) {
            val stats = when (metric) {
                SpreadMetric.TEMPERATURE -> point.temperatureC
                SpreadMetric.PRECIPITATION -> point.precipitationMm
                SpreadMetric.WIND -> point.windSpeedMs
                SpreadMetric.HUMIDITY -> point.relativeHumidityStatsPct
                SpreadMetric.PRESSURE -> point.pressureMslHpa
            }
            if (stats != null) {
                count++
                if (count >= 2) return true
            }
        }
        return false
    }

    fun extractForDay(
        entry: EnsembleForecastCacheEntry?,
        metric: SpreadMetric,
        dayStartMs: Long,
        dayEndMs: Long,
        valueConverter: (Double) -> Double = { it },
        minPositiveMaxY: Double = 1.0,
        yStep: Double = 1.0,
        defaultMinY: Double? = null,
        defaultMaxY: Double? = null,
        primaryPoints: List<PrimaryChartPoint> = emptyList(),
        timeZone: TimeZone = UTC_TIME_ZONE,
    ): SpreadDaySeries? {
        if (entry == null || entry.hourly.isEmpty()) return null

        val snappedDayStart = snapToLocationHourMs(dayStartMs, timeZone)
        val snappedDayEnd = snapToLocationHourMs(dayEndMs, timeZone)

        val allValidByEpochHour = LinkedHashMap<Long, Pair<Long, PercentileStats>>()
        entry.hourly.forEach { point ->
            val rawStats = when (metric) {
                SpreadMetric.TEMPERATURE -> point.temperatureC
                SpreadMetric.PRECIPITATION -> point.precipitationMm
                SpreadMetric.WIND -> point.windSpeedMs
                SpreadMetric.HUMIDITY -> point.relativeHumidityStatsPct
                SpreadMetric.PRESSURE -> point.pressureMslHpa
            } ?: return@forEach

            val snappedMs = snapToLocationHourMs(point.timestampEpochMs, timeZone)
            val epochHour = Math.floorDiv(snappedMs, HOUR_MS)
            allValidByEpochHour[epochHour] = snappedMs to rawStats
        }
        val allValid = allValidByEpochHour.values.sortedBy { it.first }
        if (allValid.isEmpty()) return null

        val inWindow = allValid.filter { (ts, _) -> ts in snappedDayStart..snappedDayEnd }
        if (inWindow.isEmpty()) return null

        val selected = LinkedHashMap<Long, PercentileStats>()
        val firstInWindow = inWindow.first().first
        if (firstInWindow > snappedDayStart) {
            allValid.lastOrNull { it.first < snappedDayStart }?.let { (ts, stats) ->
                selected[ts] = stats
            }
        }
        inWindow.forEach { (ts, stats) ->
            selected[ts] = stats
        }
        val lastInWindow = inWindow.last().first
        if (lastInWindow < snappedDayEnd) {
            allValid.firstOrNull { it.first > snappedDayEnd }?.let { (ts, stats) ->
                selected[ts] = stats
            }
        }

        if (selected.size < 2) return null

        val convertedPoints = selected.entries
            .sortedBy { it.key }
            .map { (ts, raw) ->
                val normalized = normalizeStats(raw, valueConverter)
                val finalStats = if (metric == SpreadMetric.HUMIDITY) {
                    normalized.copy(
                        mean = normalized.mean.coerceIn(0.0, 100.0),
                        p10 = normalized.p10.coerceIn(0.0, 100.0),
                        p25 = normalized.p25.coerceIn(0.0, 100.0),
                        p50 = normalized.p50.coerceIn(0.0, 100.0),
                        p75 = normalized.p75.coerceIn(0.0, 100.0),
                        p90 = normalized.p90.coerceIn(0.0, 100.0)
                    )
                } else {
                    normalized
                }
                SpreadChartPoint(
                    timestampEpochMs = ts,
                    stats = finalStats
                )
            }

        val cleanPrimaryByEpochHour = LinkedHashMap<Long, PrimaryChartPoint>()
        primaryPoints
            .asSequence()
            .filter { it.value.isFinite() }
            .sortedBy { it.timestampEpochMs }
            .forEach { pt ->
                val snappedMs = snapToLocationHourMs(pt.timestampEpochMs, timeZone)
                if (snappedMs in snappedDayStart..snappedDayEnd) {
                    val epochHour = Math.floorDiv(snappedMs, HOUR_MS)
                    val clampedVal = if (metric == SpreadMetric.HUMIDITY) {
                        pt.value.coerceIn(0.0, 100.0)
                    } else {
                        pt.value
                    }
                    cleanPrimaryByEpochHour[epochHour] = PrimaryChartPoint(
                        timestampEpochMs = snappedMs,
                        value = clampedVal
                    )
                }
            }
        val cleanPrimary = cleanPrimaryByEpochHour.values.sortedBy { it.timestampEpochMs }

        val safeStep = if (yStep > 0.0 && yStep.isFinite()) yStep else 1.0
        val minP10 = convertedPoints.minOf { it.stats.p10 }
        val maxP90 = convertedPoints.maxOf { it.stats.p90 }
        val combinedMin = cleanPrimary.minOfOrNull { it.value }?.let { min(minP10, it) } ?: minP10
        val combinedMax = cleanPrimary.maxOfOrNull { it.value }?.let { max(maxP90, it) } ?: maxP90

        val (minY, maxY) = when (metric) {
            SpreadMetric.PRECIPITATION -> {
                val targetMax = if (combinedMax > 0.0) {
                    max(minPositiveMaxY, combinedMax * 1.25)
                } else {
                    minPositiveMaxY
                }
                val roundedMax = ceil(targetMax / safeStep) * safeStep
                0.0 to max(roundedMax, safeStep)
            }
            SpreadMetric.WIND -> {
                val targetMax = max(combinedMax, minPositiveMaxY)
                val roundedMax = ceil(targetMax / safeStep) * safeStep
                0.0 to max(roundedMax, safeStep)
            }
            SpreadMetric.HUMIDITY -> {
                0.0 to 100.0
            }
            SpreadMetric.TEMPERATURE -> {
                val roundedMin = floor(combinedMin / safeStep) * safeStep
                val roundedMax = ceil(combinedMax / safeStep) * safeStep
                val adjustedMax = if (roundedMax <= roundedMin) roundedMin + safeStep else roundedMax
                roundedMin to adjustedMax
            }
            SpreadMetric.PRESSURE -> {
                val lowerTarget = defaultMinY?.let { min(combinedMin, it) } ?: combinedMin
                val upperTarget = defaultMaxY?.let { max(combinedMax, it) } ?: combinedMax
                val roundedMin = floor(lowerTarget / safeStep) * safeStep
                val roundedMax = ceil(upperTarget / safeStep) * safeStep
                val adjustedMax = if (roundedMax <= roundedMin) roundedMin + safeStep else roundedMax
                roundedMin to adjustedMax
            }
        }

        val isAllZeroSpread = metric == SpreadMetric.PRECIPITATION &&
            convertedPoints.all { it.stats.p90 <= 1e-4 && it.stats.mean <= 1e-4 }

        return SpreadDaySeries(
            modelId = entry.modelId,
            memberCount = entry.memberCount,
            points = convertedPoints,
            primaryPoints = cleanPrimary,
            minY = minY,
            maxY = maxY,
            isAllZeroSpread = isAllZeroSpread
        )
    }

    fun normalizeStats(
        stats: PercentileStats,
        converter: (Double) -> Double = { it },
    ): PercentileStats {
        val rawMean = converter(stats.mean)
        val sortedQuantiles = listOf(
            converter(stats.p10),
            converter(stats.p25),
            converter(stats.p50),
            converter(stats.p75),
            converter(stats.p90)
        ).map { if (it.isFinite()) it else 0.0 }.sorted()

        val p10 = sortedQuantiles[0]
        val p25 = sortedQuantiles[1]
        val p50 = sortedQuantiles[2]
        val p75 = sortedQuantiles[3]
        val p90 = sortedQuantiles[4]
        val mean = if (rawMean.isFinite()) rawMean else p50

        return PercentileStats(
            mean = mean,
            p10 = p10,
            p25 = p25,
            p50 = p50,
            p75 = p75,
            p90 = p90,
            memberCount = stats.memberCount
        )
    }

    /**
     * Builds the canonical, `epochHour`-keyed list of scrub slots for a [SpreadDaySeries].
     *
     * In Mode B overlay, takes the sorted union of exact snapped `epochHour`s across BOTH the
     * primary model series and the ensemble series so EVERY plotted x-coordinate on the chart
     * resolves to its exact `epochHour` with zero list-position drift — even when primary has
     * fewer hours (e.g. 18h vs 24h) or starts at a different hour than the ensemble.
     */
    fun buildUnifiedScrubSlots(
        series: SpreadDaySeries,
        isOverlayMode: Boolean,
        timeZone: TimeZone = UTC_TIME_ZONE,
    ): List<UnifiedSpreadScrubSlot> {
        if (series.points.isEmpty()) return emptyList()

        val ensembleByEpochHour = LinkedHashMap<Long, SpreadChartPoint>(series.points.size)
        series.points.forEach { pt ->
            val snappedMs = snapToLocationHourMs(pt.timestampEpochMs, timeZone)
            val epochHour = Math.floorDiv(snappedMs, HOUR_MS)
            ensembleByEpochHour[epochHour] = pt.copy(timestampEpochMs = snappedMs)
        }
        val sortedEnsemble = ensembleByEpochHour.entries.sortedBy { it.key }

        if (isOverlayMode && series.primaryPoints.isNotEmpty()) {
            val primaryByEpochHour = LinkedHashMap<Long, PrimaryChartPoint>(series.primaryPoints.size)
            series.primaryPoints.forEach { pt ->
                val snappedMs = snapToLocationHourMs(pt.timestampEpochMs, timeZone)
                val epochHour = Math.floorDiv(snappedMs, HOUR_MS)
                primaryByEpochHour[epochHour] = pt.copy(timestampEpochMs = snappedMs)
            }

            val allEpochHours = (primaryByEpochHour.keys + ensembleByEpochHour.keys).sorted()
            return allEpochHours.mapIndexed { idx, epochHour ->
                val primaryPt = primaryByEpochHour[epochHour]
                val ensemblePt = ensembleByEpochHour[epochHour]
                    ?: sortedEnsemble.minBy { abs(it.key - epochHour) }.value
                val canonicalTs = primaryPt?.timestampEpochMs ?: ensemblePt.timestampEpochMs
                UnifiedSpreadScrubSlot(
                    index = idx,
                    timestampEpochMs = canonicalTs,
                    primaryValue = primaryPt?.value,
                    ensembleStats = ensemblePt.stats,
                    headlineValue = primaryPt?.value ?: ensemblePt.stats.mean,
                    epochHour = epochHour
                )
            }
        }

        return sortedEnsemble.mapIndexed { idx, (epochHour, spreadPt) ->
            UnifiedSpreadScrubSlot(
                index = idx,
                timestampEpochMs = spreadPt.timestampEpochMs,
                primaryValue = null,
                ensembleStats = spreadPt.stats,
                headlineValue = spreadPt.stats.mean,
                epochHour = epochHour
            )
        }
    }

    /**
     * Indexes [slots] strictly by [UnifiedSpreadScrubSlot.epochHour] for O(1) drift-free lookup.
     */
    fun buildScrubSlotMapByEpochHour(
        slots: List<UnifiedSpreadScrubSlot>,
    ): Map<Long, UnifiedSpreadScrubSlot> {
        val map = LinkedHashMap<Long, UnifiedSpreadScrubSlot>(slots.size)
        slots.forEach { slot ->
            map[slot.epochHour] = slot
        }
        return map
    }

    /**
     * Formats the exact floating marker pill label (`"<time> · <value>"`) from a unified slot so
     * tests and UI both verify 1:1 parity with the top summary readout card.
     */
    fun formatUnifiedPillLabel(
        slot: UnifiedSpreadScrubSlot,
        formatTime: (Long) -> String,
        formatValue: (Double) -> String,
    ): String {
        return "${formatTime(slot.timestampEpochMs)} · ${formatValue(slot.headlineValue)}"
    }

    fun resolveMarkerDisplayValue(
        series: SpreadDaySeries,
        targetX: Long,
        isOverlayMode: Boolean,
        toleranceMs: Long = 90L * 60_000L,
        timeZone: TimeZone = UTC_TIME_ZONE,
    ): Pair<Long, Double>? {
        val slots = buildUnifiedScrubSlots(series, isOverlayMode, timeZone)
        if (slots.isEmpty()) return null
        val targetEpochHour = toEpochHour(targetX, timeZone)
        val byEpochHour = buildScrubSlotMapByEpochHour(slots)
        val exact = byEpochHour[targetEpochHour]
        if (exact != null && abs(exact.timestampEpochMs - targetX) <= toleranceMs) {
            return exact.timestampEpochMs to exact.headlineValue
        }
        val nearest = slots.minByOrNull { abs(it.timestampEpochMs - targetX) } ?: return null
        if (abs(nearest.timestampEpochMs - targetX) > toleranceMs) return null
        return nearest.timestampEpochMs to nearest.headlineValue
    }

    /**
     * Computes a clean precipitation upper Y-bound (in mm) and step size (in mm)
     * so small rain events remain clearly visible instead of being squashed to 15 mm.
     */
    fun computeSmartPrecipUpperAndStep(maxVisibleMm: Double): Pair<Double, Double> {
        val safeMax = if (maxVisibleMm.isFinite() && maxVisibleMm > 0.0) maxVisibleMm else 0.0
        val rawUpper = max(3.0, safeMax * 1.25)
        val stepMm = when {
            rawUpper <= 5.0 -> 1.0
            rawUpper <= 12.0 -> 2.0
            rawUpper <= 30.0 -> 5.0
            else -> 10.0
        }
        val maxYMm = ceil(rawUpper / stepMm) * stepMm
        return maxYMm to stepMm
    }
}
