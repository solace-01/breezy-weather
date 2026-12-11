package org.breezyweather.personal.ensemble

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure statistical helpers for computing ensemble percentiles and aggregated metrics.
 */
object EnsembleStatistics {

    /**
     * Computes the [p]-th percentile (0..100) from a non-empty ascending [sortedValues] list
     * using R-7 linear interpolation.
     */
    fun percentile(sortedValues: List<Double>, p: Double): Double {
        require(sortedValues.isNotEmpty()) { "sortedValues must not be empty" }
        if (sortedValues.size == 1) return sortedValues[0]

        val rank = (p.coerceIn(0.0, 100.0) / 100.0) * (sortedValues.size - 1)
        val lo = floor(rank).toInt()
        val hi = ceil(rank).toInt()
        val frac = rank - lo
        return sortedValues[lo] + frac * (sortedValues[hi] - sortedValues[lo])
    }

    /**
     * Computes mean, P10, P25, P50, P75, P90 across finite values, or `null` if none are valid.
     */
    fun computeStats(values: List<Double?>): PercentileStats? {
        val sorted = values.mapNotNull { value ->
            value?.takeIf { it.isFinite() }
        }.sorted()

        if (sorted.isEmpty()) return null

        return PercentileStats(
            mean = sorted.sum() / sorted.size,
            p10 = percentile(sorted, 10.0),
            p25 = percentile(sorted, 25.0),
            p50 = percentile(sorted, 50.0),
            p75 = percentile(sorted, 75.0),
            p90 = percentile(sorted, 90.0),
            memberCount = sorted.size
        )
    }

    /**
     * Computes precipitation probability (%) as the share of valid members meeting [thresholdMm].
     */
    fun precipitationProbabilityPct(
        memberRainMm: List<Double?>,
        thresholdMm: Double = 0.1,
    ): Double? {
        val valid = memberRainMm.mapNotNull { it?.takeIf(Double::isFinite) }
        if (valid.isEmpty()) return null
        val wetCount = valid.count { it >= thresholdMm }
        return (wetCount.toDouble() / valid.size) * 100.0
    }

    /**
     * Computes circular mean wind direction in degrees [0, 360).
     */
    fun circularMeanDegrees(anglesDeg: List<Double?>): Double? {
        val valid = anglesDeg.mapNotNull { it?.takeIf(Double::isFinite) }
        if (valid.isEmpty()) return null

        var sumSin = 0.0
        var sumCos = 0.0
        for (angle in valid) {
            val rad = angle * PI / 180.0
            sumSin += sin(rad)
            sumCos += cos(rad)
        }

        // Perfectly opposing wind vectors cancel out; fall back to first valid direction.
        if (hypot(sumSin, sumCos) < 1e-6) {
            return ((valid.first() % 360.0) + 360.0) % 360.0
        }

        val meanDeg = atan2(sumSin, sumCos) * 180.0 / PI
        return ((meanDeg % 360.0) + 360.0) % 360.0
    }

    /**
     * Returns the most frequent non-null integer (tie-broken by first occurrence).
     */
    fun modeInt(values: List<Int?>): Int? {
        val counts = LinkedHashMap<Int, Int>()
        for (value in values) {
            if (value != null) {
                counts[value] = (counts[value] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.key
    }
}
