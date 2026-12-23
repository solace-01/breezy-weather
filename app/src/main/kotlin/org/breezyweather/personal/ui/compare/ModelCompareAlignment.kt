package org.breezyweather.personal.ui.compare

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

object CompareModelColorRegistry {
    const val PALETTE_SIZE = 8

    private val FIXED_COLOR_INDICES = mapOf(
        "panahon_atmo" to 0,
        "google_weathernext" to 1,
        "ecmwf_aifs_personal" to 2,
        "google_metnet" to 3,
        "openmeteo_ecmwf_ifs" to 4,
        "openmeteo_ensemble_personal" to 5,
        "openmeteo" to 6,
        "nasa_geos_cf_aqi" to 7
    )

    fun colorIndexFor(compareId: String): Int {
        return FIXED_COLOR_INDICES[compareId] ?: ((compareId.hashCode() and 0x7fffffff) % PALETTE_SIZE)
    }
}

/**
 * Pure JVM alignment, summary aggregation, and model-agreement calculator for multi-model
 * weather comparison. Handles arbitrary timezones, DST transitions, and half-hour offsets
 * (such as NASA GEOS-CF `:30` timestamps) by snapping points onto canonical hourly slots.
 */
/**
 * Single source-of-truth scrub slot shared by BOTH the top [ScrubReadoutBanner] AND the floating
 * blue marker pill on [ModelCompareScreen].
 */
data class UnifiedCompareScrubSlot(
    val index: Int,
    val timestampEpochMs: Long,
    val formattedTimeLabel: String,
)

object ModelCompareAlignment {

    fun buildUnifiedCompareScrubSlots(
        canonicalSlotsMs: List<Long>,
        formatTime: (Long) -> String,
    ): List<UnifiedCompareScrubSlot> {
        return canonicalSlotsMs.mapIndexed { idx, ts ->
            UnifiedCompareScrubSlot(
                index = idx,
                timestampEpochMs = ts,
                formattedTimeLabel = formatTime(ts)
            )
        }
    }

    const val HOUR_MS: Long = 3_600_000L
    const val SNAP_TOLERANCE_MS: Long = 1_800_000L

    fun computeWindowStartMs(
        nowEpochMs: Long,
        timeZone: TimeZone,
    ): Long {
        val calendar = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowEpochMs
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return calendar.timeInMillis
    }

    fun buildCanonicalSlots(
        windowStartMs: Long,
        horizonHours: Int,
    ): List<Long> {
        if (horizonHours <= 0) return emptyList()
        return List(horizonHours) { index -> windowStartMs + index * HOUR_MS }
    }

    fun alignSeries(
        rawPoints: List<RawModelHourlyPoint>,
        canonicalSlotsMs: List<Long>,
        extractor: (RawModelHourlyPoint) -> Double?,
    ): Map<Long, Double> {
        if (rawPoints.isEmpty() || canonicalSlotsMs.isEmpty()) return emptyMap()

        val bestPerSlot = HashMap<Long, Pair<Long, Double>>()
        val minAllowed = canonicalSlotsMs.first() - SNAP_TOLERANCE_MS
        val maxAllowed = canonicalSlotsMs.last() + SNAP_TOLERANCE_MS

        for (point in rawPoints) {
            val ts = point.timestampEpochMs
            if (ts < minAllowed || ts > maxAllowed) continue

            val value = extractor(point)?.takeIf { it.isFinite() } ?: continue

            var bestSlot: Long? = null
            var bestDistance = Long.MAX_VALUE
            for (slot in canonicalSlotsMs) {
                val dist = abs(ts - slot)
                if (dist <= SNAP_TOLERANCE_MS && dist < bestDistance) {
                    bestDistance = dist
                    bestSlot = slot
                }
            }
            if (bestSlot != null) {
                val existing = bestPerSlot[bestSlot]
                if (existing == null || bestDistance < existing.first) {
                    bestPerSlot[bestSlot] = bestDistance to value
                }
            }
        }

        val ordered = LinkedHashMap<Long, Double>(canonicalSlotsMs.size)
        for (slot in canonicalSlotsMs) {
            bestPerSlot[slot]?.let { ordered[slot] = it.second }
        }
        return ordered
    }

    fun buildComparisonSnapshot(
        models: List<Triple<CompareModelOption, Int, CachedModelForecast>>,
        metric: CompareMetric,
        precipSubMode: PrecipSubMode,
        horizon: CompareHorizon,
        nowEpochMs: Long,
        timeZone: TimeZone,
    ): ModelCompareSnapshot {
        val windowStartMs = computeWindowStartMs(nowEpochMs, timeZone)
        val canonicalSlotsMs = buildCanonicalSlots(windowStartMs, horizon.hours)
        val windowEndMs = canonicalSlotsMs.lastOrNull() ?: windowStartMs
        val slots12 = canonicalSlotsMs.take(12)
        val slots24 = canonicalSlotsMs.take(24)

        val chartExtractor: (RawModelHourlyPoint) -> Double? = when (metric) {
            CompareMetric.PRECIPITATION -> {
                if (precipSubMode == PrecipSubMode.AMOUNT_MM) {
                    { it.precipitationMm }
                } else {
                    { it.precipitationProbPct }
                }
            }
            CompareMetric.TEMPERATURE -> {
                { it.temperatureC }
            }
            CompareMetric.WIND -> {
                { it.windSpeedMs }
            }
            CompareMetric.UV -> {
                { it.uvIndex }
            }
            CompareMetric.AIR_QUALITY -> {
                { it.aqiIndex }
            }
        }

        val alignedSeries = mutableListOf<AlignedModelSeries>()
        val summaryRows = mutableListOf<ModelSummaryRow>()

        for ((option, colorIndex, forecast) in models) {
            val primaryAligned = alignSeries(forecast.points, canonicalSlotsMs, chartExtractor)
            alignedSeries += AlignedModelSeries(
                compareId = option.compareId,
                displayName = option.displayName,
                colorIndex = colorIndex,
                hourlyValues = primaryAligned
            )

            summaryRows += if (metric == CompareMetric.PRECIPITATION) {
                val mmAligned = if (precipSubMode == PrecipSubMode.AMOUNT_MM) {
                    primaryAligned
                } else {
                    alignSeries(forecast.points, canonicalSlotsMs) { it.precipitationMm }
                }
                val probAligned = if (precipSubMode == PrecipSubMode.PROBABILITY_PCT) {
                    primaryAligned
                } else {
                    alignSeries(forecast.points, canonicalSlotsMs) { it.precipitationProbPct }
                }

                val mm12 = slots12.mapNotNull { mmAligned[it] }
                val mm24 = slots24.mapNotNull { mmAligned[it] }
                val prob12 = slots12.mapNotNull { probAligned[it] }
                val prob24 = slots24.mapNotNull { probAligned[it] }

                ModelSummaryRow(
                    compareId = option.compareId,
                    displayName = option.displayName,
                    colorIndex = colorIndex,
                    next12hPeak = mm12.maxOrNull(),
                    next12hTotal = if (mm12.isNotEmpty()) mm12.sum() else null,
                    next12hMin = mm12.minOrNull(),
                    next12hSecondaryPeak = prob12.maxOrNull(),
                    next24hPeak = mm24.maxOrNull(),
                    next24hTotal = if (mm24.isNotEmpty()) mm24.sum() else null,
                    next24hMin = mm24.minOrNull(),
                    next24hSecondaryPeak = prob24.maxOrNull()
                )
            } else {
                val v12 = slots12.mapNotNull { primaryAligned[it] }
                val v24 = slots24.mapNotNull { primaryAligned[it] }

                ModelSummaryRow(
                    compareId = option.compareId,
                    displayName = option.displayName,
                    colorIndex = colorIndex,
                    next12hPeak = v12.maxOrNull(),
                    next12hTotal = if (v12.isNotEmpty()) v12.sum() else null,
                    next12hMin = v12.minOrNull(),
                    next12hSecondaryPeak = null,
                    next24hPeak = v24.maxOrNull(),
                    next24hTotal = if (v24.isNotEmpty()) v24.sum() else null,
                    next24hMin = v24.minOrNull(),
                    next24hSecondaryPeak = null
                )
            }
        }

        val agreement = computeAgreement(
            canonicalSlotsMs = canonicalSlotsMs,
            alignedSeries = alignedSeries,
            summaryRows = summaryRows,
            metric = metric,
            precipSubMode = precipSubMode
        )

        return ModelCompareSnapshot(
            windowStartMs = windowStartMs,
            windowEndMs = windowEndMs,
            canonicalSlotsMs = canonicalSlotsMs,
            alignedSeries = alignedSeries,
            summaryRows = summaryRows,
            agreement = agreement
        )
    }

    private fun computeAgreement(
        canonicalSlotsMs: List<Long>,
        alignedSeries: List<AlignedModelSeries>,
        summaryRows: List<ModelSummaryRow>,
        metric: CompareMetric,
        precipSubMode: PrecipSubMode,
    ): AgreementSummary {
        val activeSeries = alignedSeries.filter { it.hourlyValues.isNotEmpty() }
        if (activeSeries.size < 2) {
            return AgreementSummary(
                level = ModelAgreementLevel.INSUFFICIENT_DATA,
                averageHourlySpread = null,
                overlapHours = 0
            )
        }

        val slotSpreads = mutableListOf<Double>()
        for (slot in canonicalSlotsMs) {
            val values = activeSeries.mapNotNull { it.hourlyValues[slot] }
            if (values.size >= 2) {
                slotSpreads += (values.max() - values.min())
            }
        }

        if (slotSpreads.isEmpty()) {
            return AgreementSummary(
                level = ModelAgreementLevel.INSUFFICIENT_DATA,
                averageHourlySpread = null,
                overlapHours = 0
            )
        }

        val avgSpread = slotSpreads.average()
        val level = when (metric) {
            CompareMetric.TEMPERATURE -> when {
                avgSpread <= 1.5 -> ModelAgreementLevel.HIGH
                avgSpread <= 3.5 -> ModelAgreementLevel.MODERATE
                else -> ModelAgreementLevel.LOW
            }
            CompareMetric.PRECIPITATION -> {
                if (precipSubMode == PrecipSubMode.AMOUNT_MM) {
                    val totals24 = summaryRows.mapNotNull { it.next24hTotal }
                    val totalSpread = if (totals24.size >= 2) totals24.max() - totals24.min() else 0.0
                    when {
                        avgSpread <= 0.5 && totalSpread <= 5.0 -> ModelAgreementLevel.HIGH
                        avgSpread <= 2.0 && totalSpread <= 15.0 -> ModelAgreementLevel.MODERATE
                        else -> ModelAgreementLevel.LOW
                    }
                } else {
                    when {
                        avgSpread <= 15.0 -> ModelAgreementLevel.HIGH
                        avgSpread <= 35.0 -> ModelAgreementLevel.MODERATE
                        else -> ModelAgreementLevel.LOW
                    }
                }
            }
            CompareMetric.WIND -> when {
                avgSpread <= 2.0 -> ModelAgreementLevel.HIGH
                avgSpread <= 4.5 -> ModelAgreementLevel.MODERATE
                else -> ModelAgreementLevel.LOW
            }
            CompareMetric.UV -> when {
                avgSpread <= 1.0 -> ModelAgreementLevel.HIGH
                avgSpread <= 2.5 -> ModelAgreementLevel.MODERATE
                else -> ModelAgreementLevel.LOW
            }
            CompareMetric.AIR_QUALITY -> when {
                avgSpread <= 15.0 -> ModelAgreementLevel.HIGH
                avgSpread <= 35.0 -> ModelAgreementLevel.MODERATE
                else -> ModelAgreementLevel.LOW
            }
        }

        return AgreementSummary(
            level = level,
            averageHourlySpread = avgSpread,
            overlapHours = slotSpreads.size
        )
    }
}
