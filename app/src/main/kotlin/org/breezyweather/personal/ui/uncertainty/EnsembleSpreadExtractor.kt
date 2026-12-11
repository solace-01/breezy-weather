package org.breezyweather.personal.ui.uncertainty

import org.breezyweather.personal.ensemble.EnsembleForecastCacheEntry
import org.breezyweather.personal.ensemble.PercentileStats
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

enum class SpreadMetric {
    TEMPERATURE,
    PRECIPITATION,
    WIND,
}

data class SpreadChartPoint(
    val timestampEpochMs: Long,
    val stats: PercentileStats,
)

data class SpreadDaySeries(
    val modelId: String,
    val memberCount: Int,
    val points: List<SpreadChartPoint>,
    val minY: Double,
    val maxY: Double,
)

/**
 * Pure JVM helper for slicing cached ensemble percentile distributions to a specific chart day
 * window and converting values into the user's selected display unit.
 */
object EnsembleSpreadExtractor {

    fun extractForDay(
        entry: EnsembleForecastCacheEntry?,
        metric: SpreadMetric,
        dayStartMs: Long,
        dayEndMs: Long,
        valueConverter: (Double) -> Double = { it },
        minPositiveMaxY: Double = 1.0,
        yStep: Double = 1.0,
    ): SpreadDaySeries? {
        if (entry == null || entry.hourly.isEmpty()) return null

        val allValid = entry.hourly.mapNotNull { point ->
            val rawStats = when (metric) {
                SpreadMetric.TEMPERATURE -> point.temperatureC
                SpreadMetric.PRECIPITATION -> point.precipitationMm
                SpreadMetric.WIND -> point.windSpeedMs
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
                SpreadChartPoint(
                    timestampEpochMs = ts,
                    stats = normalizeStats(raw, valueConverter)
                )
            }

        val safeStep = if (yStep > 0.0 && yStep.isFinite()) yStep else 1.0
        val minP10 = convertedPoints.minOf { it.stats.p10 }
        val maxP90 = convertedPoints.maxOf { it.stats.p90 }

        val (minY, maxY) = when (metric) {
            SpreadMetric.PRECIPITATION, SpreadMetric.WIND -> {
                val targetMax = max(maxP90, minPositiveMaxY)
                val roundedMax = ceil(targetMax / safeStep) * safeStep
                0.0 to max(roundedMax, safeStep)
            }
            SpreadMetric.TEMPERATURE -> {
                val roundedMin = floor(minP10 / safeStep) * safeStep
                val roundedMax = ceil(maxP90 / safeStep) * safeStep
                val adjustedMax = if (roundedMax <= roundedMin) roundedMin + safeStep else roundedMax
                roundedMin to adjustedMax
            }
        }

        return SpreadDaySeries(
            modelId = entry.modelId,
            memberCount = entry.memberCount,
            points = convertedPoints,
            minY = minY,
            maxY = maxY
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
}
