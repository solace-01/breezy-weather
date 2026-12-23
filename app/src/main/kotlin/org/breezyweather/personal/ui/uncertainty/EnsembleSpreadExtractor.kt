package org.breezyweather.personal.ui.uncertainty

import org.breezyweather.personal.ensemble.EnsembleForecastCacheEntry
import org.breezyweather.personal.ensemble.PercentileStats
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
 * blue marker pill on [EnsembleUncertaintyChart]. Both UI surfaces read [timestampEpochMs] and
 * [headlineValue] from the exact same slot index so they can never disagree.
 */
data class UnifiedSpreadScrubSlot(
    val index: Int,
    val timestampEpochMs: Long,
    val primaryValue: Double?,
    val ensembleStats: PercentileStats,
    val headlineValue: Double,
)

/**
 * Pure JVM helper for slicing cached ensemble percentile distributions to a specific chart day
 * window, aligning active deterministic model lines (Mode B), and converting values into the
 * user's selected display unit.
 */
object EnsembleSpreadExtractor {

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
    ): SpreadDaySeries? {
        if (entry == null || entry.hourly.isEmpty()) return null

        val allValid = entry.hourly.mapNotNull { point ->
            val rawStats = when (metric) {
                SpreadMetric.TEMPERATURE -> point.temperatureC
                SpreadMetric.PRECIPITATION -> point.precipitationMm
                SpreadMetric.WIND -> point.windSpeedMs
                SpreadMetric.HUMIDITY -> point.relativeHumidityStatsPct
                SpreadMetric.PRESSURE -> point.pressureMslHpa
            } ?: return@mapNotNull null

            point.timestampEpochMs to rawStats
        }.sortedBy { it.first }

        if (allValid.isEmpty()) return null

        val inWindow = allValid.filter { (ts, _) -> ts in dayStartMs..dayEndMs }
        if (inWindow.isEmpty()) return null

        val selected = LinkedHashMap<Long, PercentileStats>()
        val firstInWindow = inWindow.first().first
        if (firstInWindow > dayStartMs) {
            allValid.lastOrNull { it.first < dayStartMs }?.let { (ts, stats) ->
                selected[ts] = stats
            }
        }
        inWindow.forEach { (ts, stats) ->
            selected[ts] = stats
        }
        val lastInWindow = inWindow.last().first
        if (lastInWindow < dayEndMs) {
            allValid.firstOrNull { it.first > dayEndMs }?.let { (ts, stats) ->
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

        val cleanPrimary = primaryPoints
            .asSequence()
            .filter { it.value.isFinite() }
            .sortedBy { it.timestampEpochMs }
            .distinctBy { it.timestampEpochMs }
            .map { pt ->
                if (metric == SpreadMetric.HUMIDITY) {
                    pt.copy(value = pt.value.coerceIn(0.0, 100.0))
                } else {
                    pt
                }
            }
            .toList()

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
     * Builds the canonical, sorted list of scrub slots for a [SpreadDaySeries].
     *
     * In Mode B overlay, uses the primary model's exact hourly timestamps paired with the nearest
     * ensemble percentile snapshot (never dropping slots on 3-hourly or 6-hourly ensemble days),
     * so both the floating blue marker pill and the top readout card always display the exact same
     * timestamp and headline value for every index.
     */
    fun buildUnifiedScrubSlots(
        series: SpreadDaySeries,
        isOverlayMode: Boolean,
    ): List<UnifiedSpreadScrubSlot> {
        if (series.points.isEmpty()) return emptyList()

        if (isOverlayMode && series.primaryPoints.isNotEmpty()) {
            return series.primaryPoints.mapIndexed { idx, primaryPt ->
                val nearestEnsemble = series.points.minBy {
                    abs(it.timestampEpochMs - primaryPt.timestampEpochMs)
                }
                UnifiedSpreadScrubSlot(
                    index = idx,
                    timestampEpochMs = primaryPt.timestampEpochMs,
                    primaryValue = primaryPt.value,
                    ensembleStats = nearestEnsemble.stats,
                    headlineValue = primaryPt.value
                )
            }
        }

        return series.points.mapIndexed { idx, spreadPt ->
            UnifiedSpreadScrubSlot(
                index = idx,
                timestampEpochMs = spreadPt.timestampEpochMs,
                primaryValue = null,
                ensembleStats = spreadPt.stats,
                headlineValue = spreadPt.stats.mean
            )
        }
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
    ): Pair<Long, Double>? {
        val slots = buildUnifiedScrubSlots(series, isOverlayMode)
        if (slots.isEmpty()) return null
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
