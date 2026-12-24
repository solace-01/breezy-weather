package org.breezyweather.personal.alerts

import breezyweather.domain.weather.reference.WeatherCode
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-JVM 12-hour threshold evaluation (including Dual-Model Precipitation Alerts,
 * minimum rainfall guard, and truthful source attribution), cooldown deduplication,
 * severity-jump override, and Google Weather–style notification copy formatting.
 */
object ThresholdAlertEvaluator {

    const val HOUR_MS: Long = 3_600_000L
    const val WINDOW_HOURS: Long = 12L

    const val RAIN_INTENSITY_JUMP_DELTA_MM_H: Double = 5.0
    const val RAIN_INTENSITY_JUMP_RATIO: Double = 1.5
    const val RAIN_PROB_JUMP_DELTA_PCT: Double = 20.0
    const val UV_JUMP_DELTA: Double = 2.0
    const val AQI_JUMP_DELTA: Double = 50.0

    fun evaluate(
        input: ThresholdEvaluationInput,
        config: LocationAlertConfig,
        cooldownLookup: (ThresholdMetricType) -> AlertCooldownRecord?,
    ): List<ThresholdAlertTrigger> {
        if (!config.enabled) return emptyList()

        val timeZone = TimeZone.getTimeZone(input.timeZoneId)
        val windowStartMs = computeCurrentHourStartMs(input.nowEpochMs, timeZone)
        val windowEndMs = input.nowEpochMs + WINDOW_HOURS * HOUR_MS
        val inWindowPoints = input.hourlyPoints
            .filter { it.timestampEpochMs in windowStartMs..windowEndMs }
            .sortedBy { it.timestampEpochMs }

        val triggers = mutableListOf<ThresholdAlertTrigger>()

        if (config.rainEnabled) {
            evaluateRain(input, config, inWindowPoints, windowStartMs, windowEndMs)?.let { raw ->
                triggers += applyCooldown(
                    raw,
                    input.nowEpochMs,
                    config.cooldownHours,
                    cooldownLookup(ThresholdMetricType.RAIN)
                )
            }
        }
        if (config.uvEnabled) {
            evaluateUv(input, config, inWindowPoints)?.let { raw ->
                triggers += applyCooldown(
                    raw,
                    input.nowEpochMs,
                    config.cooldownHours,
                    cooldownLookup(ThresholdMetricType.UV)
                )
            }
        }
        if (config.aqiEnabled) {
            evaluateAqi(input, config, inWindowPoints)?.let { raw ->
                triggers += applyCooldown(
                    raw,
                    input.nowEpochMs,
                    config.cooldownHours,
                    cooldownLookup(ThresholdMetricType.AQI)
                )
            }
        }

        return triggers
    }

    internal fun computeCurrentHourStartMs(nowEpochMs: Long, timeZone: TimeZone): Long {
        val calendar = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowEpochMs
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return calendar.timeInMillis
    }

    private data class SingleRainModelEval(
        val series: RainModelSeries,
        val reading: RainModelPeakReading,
        val matches: List<HourlyAlertPoint>,
        val peakMatch: HourlyAlertPoint?,
        val triggeredByIntensity: Boolean,
        val triggeredByProbOnly: Boolean,
    )

    private fun evaluateSingleRainSeries(
        series: RainModelSeries,
        config: LocationAlertConfig,
        windowStartMs: Long,
        windowEndMs: Long,
    ): SingleRainModelEval {
        if (series.fetchFailed) {
            return SingleRainModelEval(
                series = series,
                reading = RainModelPeakReading(
                    modelId = series.modelId,
                    modelName = series.modelName,
                    shortName = series.shortName,
                    probSourceName = series.probSourceName,
                    triggered = false,
                    fetchFailed = true
                ),
                matches = emptyList(),
                peakMatch = null,
                triggeredByIntensity = false,
                triggeredByProbOnly = false
            )
        }

        val points = series.hourlyPoints
            .filter { it.timestampEpochMs in windowStartMs..windowEndMs }
            .sortedBy { it.timestampEpochMs }

        val minGuard = config.rainMinAmountGuardMmH.coerceAtLeast(0.0)
        val effectiveIntensityThreshold = max(config.rainIntensityThresholdMmH, minGuard)

        val matches = points.filter { point ->
            val prob = point.precipitationProbPct?.takeIf { it.isFinite() }
            val intensity = point.precipitationIntensityMmH?.takeIf { it.isFinite() }
            val passesMinAmountGuard = minGuard <= 0.0 || (intensity != null && intensity >= minGuard)
            val probHit = prob != null && prob >= config.rainProbThresholdPct && passesMinAmountGuard
            val intensityHit = intensity != null && intensity >= effectiveIntensityThreshold
            when (config.rainMatchMode) {
                RainMatchMode.EITHER -> probHit || intensityHit
                RainMatchMode.BOTH -> probHit && intensityHit
            }
        }

        val peakMatch = matches.maxWithOrNull(
            compareBy<HourlyAlertPoint>(
                { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } ?: -1.0 },
                { it.precipitationProbPct?.takeIf { v -> v.isFinite() } ?: -1.0 },
                { -it.timestampEpochMs }
            )
        )

        val overallPeakIntensity = points
            .mapNotNull { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } }
            .maxOrNull()
        val overallPeakProb = points
            .mapNotNull { it.precipitationProbPct?.takeIf { v -> v.isFinite() }?.roundToInt() }
            .maxOrNull()
        val overallPeakTimestamp = peakMatch?.timestampEpochMs
            ?: points.maxWithOrNull(
                compareBy<HourlyAlertPoint>(
                    { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } ?: -1.0 },
                    { it.precipitationProbPct?.takeIf { v -> v.isFinite() } ?: -1.0 },
                    { -it.timestampEpochMs }
                )
            )?.timestampEpochMs

        val triggeredByIntensity = (peakMatch?.precipitationIntensityMmH?.takeIf { it.isFinite() } ?: -1.0) >=
            effectiveIntensityThreshold
        val triggeredByProbOnly = peakMatch != null && !triggeredByIntensity

        val reading = RainModelPeakReading(
            modelId = series.modelId,
            modelName = series.modelName,
            shortName = series.shortName,
            peakIntensityMmH = peakMatch?.precipitationIntensityMmH?.takeIf { it.isFinite() }
                ?: overallPeakIntensity,
            peakProbPct = peakMatch?.precipitationProbPct?.takeIf { it.isFinite() }?.roundToInt()
                ?: overallPeakProb,
            probSourceName = series.probSourceName,
            peakTimestampEpochMs = overallPeakTimestamp,
            triggered = peakMatch != null,
            fetchFailed = false
        )

        return SingleRainModelEval(
            series = series,
            reading = reading,
            matches = matches,
            peakMatch = peakMatch,
            triggeredByIntensity = triggeredByIntensity,
            triggeredByProbOnly = triggeredByProbOnly
        )
    }

    private fun evaluateRain(
        input: ThresholdEvaluationInput,
        config: LocationAlertConfig,
        inWindowPoints: List<HourlyAlertPoint>,
        windowStartMs: Long,
        windowEndMs: Long,
    ): ThresholdAlertTrigger? {
        val primarySeries = input.rainPrimarySeries ?: RainModelSeries(
            modelId = config.rainPrimaryModelId,
            modelName = input.forecastModelName,
            shortName = shortModelLabel(input.forecastModelName),
            hourlyPoints = inWindowPoints,
            probSourceName = input.rainProbFallbackSourceName
        )
        val secondarySeries = input.rainSecondarySeries

        val primaryEval = evaluateSingleRainSeries(primarySeries, config, windowStartMs, windowEndMs)
        val secondaryEval = secondarySeries?.let {
            evaluateSingleRainSeries(it, config, windowStartMs, windowEndMs)
        }

        val isDualConfigured = secondaryEval != null
        val shouldFire = if (!isDualConfigured) {
            primaryEval.reading.triggered
        } else {
            when (config.rainDualModelMode) {
                DualModelTriggerMode.EITHER -> primaryEval.reading.triggered || secondaryEval!!.reading.triggered
                DualModelTriggerMode.BOTH -> primaryEval.reading.triggered && secondaryEval!!.reading.triggered
            }
        }
        if (!shouldFire) return null

        val triggeredEvals = listOfNotNull(
            primaryEval.takeIf { it.reading.triggered },
            secondaryEval?.takeIf { it.reading.triggered }
        )
        val winningEval = triggeredEvals.maxWithOrNull(
            compareBy<SingleRainModelEval>(
                { it.peakMatch?.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } ?: -1.0 },
                { it.peakMatch?.precipitationProbPct?.takeIf { v -> v.isFinite() } ?: -1.0 },
                { if (it === primaryEval) 1 else 0 }
            )
        ) ?: return null
        val winningPeak = winningEval.peakMatch ?: return null

        val allMatchTimestamps = triggeredEvals.flatMap { eval -> eval.matches.map { it.timestampEpochMs } }
        val (winStart, winEnd) = computeContiguousWindow(
            timestamps = allMatchTimestamps,
            peakTimestampMs = winningPeak.timestampEpochMs
        )

        val bestProbPct = triggeredEvals
            .mapNotNull { it.peakMatch?.precipitationProbPct?.takeIf { v -> v.isFinite() } }
            .maxOrNull()
            ?: listOfNotNull(primaryEval.reading.peakProbPct, secondaryEval?.reading?.peakProbPct)
                .maxOrNull()?.toDouble()

        val honestAttribution = buildHonestRainSourceAttribution(
            primaryEval = primaryEval,
            secondaryEval = secondaryEval,
            winningEval = winningEval
        )
        val effectiveModelName = if (!isDualConfigured) {
            // Single-model honest naming: if triggered purely by fallback rain %, never mislabel as primary!
            if (winningEval.triggeredByProbOnly && !winningEval.series.probSourceName.isNullOrBlank()) {
                winningEval.series.probSourceName
            } else {
                winningEval.series.modelName
            }
        } else {
            honestAttribution
        }

        val matchedRule = buildRainMatchedRuleText(
            config = config,
            winningEval = winningEval,
            isDualConfigured = isDualConfigured
        )
        val postPeakHint = derivePostPeakConditionHint(
            hourlyPoints = inWindowPoints.ifEmpty { winningEval.series.hourlyPoints },
            peakTimestampMs = winningPeak.timestampEpochMs,
            windowEndMs = winEnd
        )

        return ThresholdAlertTrigger(
            locationId = input.locationId,
            locationName = input.locationName,
            metricType = ThresholdMetricType.RAIN,
            modelName = effectiveModelName,
            peakValue = winningPeak.precipitationIntensityMmH?.takeIf { it.isFinite() } ?: 0.0,
            secondaryPeakValue = bestProbPct,
            peakTimestampEpochMs = winningPeak.timestampEpochMs,
            isCurrent = winningPeak.timestampEpochMs <= input.nowEpochMs,
            windowStartEpochMs = winStart,
            windowEndEpochMs = winEnd,
            matchedRuleText = matchedRule,
            rainPrimaryReading = primaryEval.reading,
            rainSecondaryReading = secondaryEval?.reading,
            dualModelMode = if (isDualConfigured) config.rainDualModelMode else null,
            postPeakHint = postPeakHint,
            honestSourceAttribution = honestAttribution
        )
    }

    private fun buildHonestRainSourceAttribution(
        primaryEval: SingleRainModelEval,
        secondaryEval: SingleRainModelEval?,
        winningEval: SingleRainModelEval,
    ): String {
        if (secondaryEval == null) {
            val probFallback = primaryEval.series.probSourceName
            return when {
                probFallback.isNullOrBlank() -> primaryEval.series.modelName
                winningEval.triggeredByProbOnly ->
                    "$probFallback (Rain %) · ${primaryEval.series.modelName} (mm/h)"
                else ->
                    "${primaryEval.series.modelName} (mm/h) · $probFallback (Rain %)"
            }
        }

        val parts = mutableListOf<String>()
        val pName = primaryEval.series.modelName
        val sName = secondaryEval.series.modelName
        if (secondaryEval.reading.fetchFailed) {
            parts += "$pName ($sName unavailable)"
        } else {
            parts += "$pName + $sName"
        }
        val fallbackProviders = listOfNotNull(
            primaryEval.series.probSourceName?.takeIf { primaryEval.reading.peakProbPct != null },
            secondaryEval.series.probSourceName?.takeIf { secondaryEval.reading.peakProbPct != null }
        ).distinct()
        if (fallbackProviders.isNotEmpty()) {
            parts += "Rain %: ${fallbackProviders.joinToString(", ")}"
        }
        return parts.joinToString(" · ")
    }

    private fun buildRainMatchedRuleText(
        config: LocationAlertConfig,
        winningEval: SingleRainModelEval,
        isDualConfigured: Boolean,
    ): String {
        val base = when (config.rainMatchMode) {
            RainMatchMode.BOTH -> String.format(
                Locale.US,
                "Threshold: ≥ %.1f mm/h & ≥ %d%% within 12h",
                config.rainIntensityThresholdMmH,
                config.rainProbThresholdPct
            )
            RainMatchMode.EITHER -> {
                if (winningEval.triggeredByIntensity) {
                    String.format(Locale.US, "Threshold: ≥ %.1f mm/h within 12h", config.rainIntensityThresholdMmH)
                } else {
                    String.format(Locale.US, "Threshold: ≥ %d%% chance within 12h", config.rainProbThresholdPct)
                }
            }
        }
        val guardSuffix = if (config.rainMinAmountGuardMmH > 0.0 && winningEval.triggeredByProbOnly) {
            String.format(Locale.US, " (min %.1f mm/h guard)", config.rainMinAmountGuardMmH)
        } else {
            ""
        }
        val modeSuffix = if (isDualConfigured) {
            when (config.rainDualModelMode) {
                DualModelTriggerMode.EITHER -> " · Mode: Either model warns"
                DualModelTriggerMode.BOTH -> " · Mode: Both models agree"
            }
        } else {
            ""
        }
        return base + guardSuffix + modeSuffix
    }

    private fun derivePostPeakConditionHint(
        hourlyPoints: List<HourlyAlertPoint>,
        peakTimestampMs: Long,
        windowEndMs: Long,
    ): String? {
        val nextPoint = hourlyPoints
            .firstOrNull {
                it.timestampEpochMs >= windowEndMs &&
                    it.timestampEpochMs > peakTimestampMs &&
                    it.timestampEpochMs <= windowEndMs + 3L * HOUR_MS
            }
            ?: return null
        val code = nextPoint.weatherCode ?: return null
        return when (code) {
            WeatherCode.CLEAR -> "then clearing"
            WeatherCode.PARTLY_CLOUDY -> "then partly cloudy"
            WeatherCode.CLOUDY -> "then cloudy"
            else -> null
        }
    }

    private fun evaluateUv(
        input: ThresholdEvaluationInput,
        config: LocationAlertConfig,
        inWindowPoints: List<HourlyAlertPoint>,
    ): ThresholdAlertTrigger? {
        data class UvCandidate(val value: Double, val timestampMs: Long, val isCurrent: Boolean)

        val candidates = mutableListOf<UvCandidate>()
        input.currentUvIndex?.takeIf { it.isFinite() && it >= config.uvThreshold }?.let {
            candidates += UvCandidate(value = it, timestampMs = input.nowEpochMs, isCurrent = true)
        }
        inWindowPoints.forEach { point ->
            val uv = point.uvIndex?.takeIf { it.isFinite() && it >= config.uvThreshold } ?: return@forEach
            candidates += UvCandidate(
                value = uv,
                timestampMs = point.timestampEpochMs,
                isCurrent = point.timestampEpochMs <= input.nowEpochMs
            )
        }
        if (candidates.isEmpty()) return null

        val peak = candidates.maxWithOrNull(
            compareBy<UvCandidate>(
                { it.value },
                { it.isCurrent },
                { -it.timestampMs }
            )
        ) ?: return null

        val (winStart, winEnd) = computeContiguousWindow(
            timestamps = candidates.map { it.timestampMs },
            peakTimestampMs = peak.timestampMs
        )
        val uvSource = input.uvFallbackSourceName?.takeIf { it.isNotBlank() } ?: input.forecastModelName

        return ThresholdAlertTrigger(
            locationId = input.locationId,
            locationName = input.locationName,
            metricType = ThresholdMetricType.UV,
            modelName = uvSource,
            peakValue = peak.value,
            peakTimestampEpochMs = peak.timestampMs,
            isCurrent = peak.isCurrent,
            windowStartEpochMs = winStart,
            windowEndEpochMs = winEnd,
            matchedRuleText = String.format(Locale.US, "Threshold: UV ≥ %.1f within 12h", config.uvThreshold),
            honestSourceAttribution = uvSource
        )
    }

    private fun evaluateAqi(
        input: ThresholdEvaluationInput,
        config: LocationAlertConfig,
        inWindowPoints: List<HourlyAlertPoint>,
    ): ThresholdAlertTrigger? {
        data class AqiCandidate(
            val value: Int,
            val timestampMs: Long,
            val isCurrent: Boolean,
            val isLive: Boolean,
            val modelName: String,
        )

        val candidates = mutableListOf<AqiCandidate>()
        if (config.includeLiveNearbyAqi) {
            input.liveNearbyUsAqi?.takeIf { it >= config.aqiThresholdUs }?.let { liveAqi ->
                candidates += AqiCandidate(
                    value = liveAqi,
                    timestampMs = input.nowEpochMs,
                    isCurrent = true,
                    isLive = true,
                    modelName = input.liveNearbyStationName?.takeIf { it.isNotBlank() }?.let { "Live: $it" }
                        ?: "Live AQI"
                )
            }
        }
        input.currentUsAqi?.takeIf { it >= config.aqiThresholdUs }?.let { currentAqi ->
            candidates += AqiCandidate(
                value = currentAqi,
                timestampMs = input.nowEpochMs,
                isCurrent = true,
                isLive = false,
                modelName = input.aqiModelName
            )
        }
        inWindowPoints.forEach { point ->
            val aqi = point.usAqi?.takeIf { it >= config.aqiThresholdUs } ?: return@forEach
            candidates += AqiCandidate(
                value = aqi,
                timestampMs = point.timestampEpochMs,
                isCurrent = point.timestampEpochMs <= input.nowEpochMs,
                isLive = false,
                modelName = input.aqiModelName
            )
        }
        if (candidates.isEmpty()) return null

        val peak = candidates.maxWithOrNull(
            compareBy<AqiCandidate>(
                { it.value },
                { it.isLive },
                { it.isCurrent },
                { -it.timestampMs }
            )
        ) ?: return null

        val (winStart, winEnd) = computeContiguousWindow(
            timestamps = candidates.map { it.timestampMs },
            peakTimestampMs = peak.timestampMs
        )

        return ThresholdAlertTrigger(
            locationId = input.locationId,
            locationName = input.locationName,
            metricType = ThresholdMetricType.AQI,
            modelName = peak.modelName,
            peakValue = peak.value.toDouble(),
            peakTimestampEpochMs = peak.timestampMs,
            isCurrent = peak.isCurrent,
            isLiveAqiStation = peak.isLive,
            windowStartEpochMs = winStart,
            windowEndEpochMs = winEnd,
            matchedRuleText = String.format(Locale.US, "Threshold: US AQI ≥ %d within 12h", config.aqiThresholdUs),
            honestSourceAttribution = peak.modelName
        )
    }

    private fun applyCooldown(
        trigger: ThresholdAlertTrigger,
        nowEpochMs: Long,
        cooldownHours: Int,
        previous: AlertCooldownRecord?,
    ): ThresholdAlertTrigger {
        if (previous == null) return trigger

        val cooldownMs = cooldownHours.coerceIn(1, 24) * HOUR_MS
        val elapsedMs = (nowEpochMs - previous.lastNotifiedEpochMs).coerceAtLeast(0L)
        if (elapsedMs >= cooldownMs) {
            return trigger
        }

        val jumped = isSeverityJump(trigger, previous)
        return if (jumped) {
            trigger.copy(suppressedByCooldown = false, severityJumpOverride = true)
        } else {
            trigger.copy(suppressedByCooldown = true, severityJumpOverride = false)
        }
    }

    internal fun isSeverityJump(
        trigger: ThresholdAlertTrigger,
        previous: AlertCooldownRecord,
    ): Boolean {
        return when (trigger.metricType) {
            ThresholdMetricType.RAIN -> {
                val intensityJump = trigger.peakValue >= previous.lastPeakValue + RAIN_INTENSITY_JUMP_DELTA_MM_H &&
                    trigger.peakValue >= previous.lastPeakValue * RAIN_INTENSITY_JUMP_RATIO
                val probJump = trigger.secondaryPeakValue != null &&
                    previous.lastSecondaryPeakValue != null &&
                    trigger.secondaryPeakValue >= previous.lastSecondaryPeakValue + RAIN_PROB_JUMP_DELTA_PCT
                intensityJump || probJump
            }
            ThresholdMetricType.UV -> trigger.peakValue >= previous.lastPeakValue + UV_JUMP_DELTA
            ThresholdMetricType.AQI -> trigger.peakValue >= previous.lastPeakValue + AQI_JUMP_DELTA
        }
    }

    fun formatMetricDescriptor(trigger: ThresholdAlertTrigger): String {
        return when (trigger.metricType) {
            ThresholdMetricType.RAIN -> when {
                trigger.peakValue >= 10.0 -> "Heavy rain"
                trigger.peakValue >= 2.5 -> "Moderate rain"
                trigger.peakValue > 0.0 -> "Rain"
                else -> "Rain likely"
            }
            ThresholdMetricType.UV -> when {
                trigger.peakValue >= 11.0 -> "Extreme UV"
                trigger.peakValue >= 8.0 -> "Very high UV"
                trigger.peakValue >= 6.0 -> "High UV"
                else -> "Elevated UV"
            }
            ThresholdMetricType.AQI -> {
                val aqi = trigger.peakValue.roundToInt()
                when {
                    aqi >= 301 -> "Hazardous AQI"
                    aqi >= 201 -> "Very unhealthy AQI"
                    aqi >= 151 -> "Unhealthy AQI"
                    aqi >= 101 -> "Unhealthy AQI (sensitive)"
                    else -> "Elevated AQI"
                }
            }
        }
    }

    fun formatPeakSummary(trigger: ThresholdAlertTrigger): String {
        return when (trigger.metricType) {
            ThresholdMetricType.RAIN -> {
                val hasIntensity = trigger.peakValue > 0.0
                val prob = trigger.secondaryPeakValue?.roundToInt()
                when {
                    hasIntensity && prob != null ->
                        String.format(Locale.US, "%.1f mm/h, %d%%", trigger.peakValue, prob)
                    hasIntensity ->
                        String.format(Locale.US, "%.1f mm/h", trigger.peakValue)
                    prob != null ->
                        String.format(Locale.US, "%d%% chance", prob)
                    else -> "Threshold met"
                }
            }
            ThresholdMetricType.UV -> String.format(Locale.US, "UV %.1f", trigger.peakValue)
            ThresholdMetricType.AQI -> String.format(Locale.US, "US AQI %d", trigger.peakValue.roundToInt())
        }
    }

    fun formatNotificationBody(
        trigger: ThresholdAlertTrigger,
        formattedTime: String,
    ): String {
        val descriptor = formatMetricDescriptor(trigger)
        val details = formatPeakSummary(trigger)
        return if (trigger.isCurrent) {
            "${trigger.locationName} (${trigger.modelName}): $descriptor right now ($details)"
        } else {
            "${trigger.locationName} (${trigger.modelName}): $descriptor expected ($details) around $formattedTime — within 12h"
        }
    }

    fun formatCollapsedSummary(
        trigger: ThresholdAlertTrigger,
        peakTimeText: String,
    ): String {
        val descriptor = formatMetricDescriptor(trigger)
        val details = formatPeakSummary(trigger).replace(", ", " · ")
        return if (trigger.isCurrent) {
            "$descriptor ($details) right now"
        } else {
            "$descriptor ($details) around $peakTimeText"
        }
    }

    /**
     * Rounds [epochMs] to the nearest whole hour so notifications show natural times like `2 PM`
     * instead of awkward timestamps like `13:39`.
     */
    fun roundToNearestHourMs(epochMs: Long): Long {
        return Math.floorDiv(epochMs + (HOUR_MS / 2L), HOUR_MS) * HOUR_MS
    }

    /**
     * Formats an epoch timestamp as a natural rounded hour (`2 PM`, `11 AM`, or `14:00` in 24h mode).
     */
    fun formatNaturalHour(
        epochMs: Long,
        timeZone: TimeZone,
        twelveHour: Boolean = true,
    ): String {
        val rounded = roundToNearestHourMs(epochMs)
        val cal = Calendar.getInstance(timeZone).apply { timeInMillis = rounded }
        val hour24 = cal.get(Calendar.HOUR_OF_DAY)
        if (!twelveHour) {
            return String.format(Locale.US, "%02d:00", hour24)
        }
        return when {
            hour24 == 0 -> "12 AM"
            hour24 < 12 -> "$hour24 AM"
            hour24 == 12 -> "12 PM"
            else -> "${hour24 - 12} PM"
        }
    }

    /**
     * Formats a rounded hour range like `11 AM – 2 PM` (or single hour if start == end).
     */
    fun formatNaturalHourWindow(
        startEpochMs: Long,
        endEpochMs: Long,
        timeZone: TimeZone,
        twelveHour: Boolean = true,
    ): String {
        val startRounded = roundToNearestHourMs(startEpochMs)
        val endRounded = roundToNearestHourMs(endEpochMs)
        val startText = formatNaturalHour(startRounded, timeZone, twelveHour)
        if (endRounded <= startRounded) return startText
        val endText = formatNaturalHour(endRounded, timeZone, twelveHour)
        return if (endText == startText) startText else "$startText – $endText"
    }

    /**
     * Strips technical/debug qualifiers (like `(MetNet keyless)` or `(Fallback)`) into clean
     * human-readable weather model names suitable for user-facing notifications.
     */
    fun humanModelName(rawName: String): String {
        val trimmed = rawName.trim()
        return when {
            trimmed.contains("Atmo AI", ignoreCase = true) -> "PAGASA Atmo AI"
            trimmed.contains("PAGASA", ignoreCase = true) && trimmed.contains("ECMWF", ignoreCase = true) ->
                "PAGASA ECMWF"
            trimmed.contains("PAGASA", ignoreCase = true) -> "PAGASA PANaHON"
            trimmed.contains("Open-Meteo", ignoreCase = true) -> "Open-Meteo"
            trimmed.contains("MetNet", ignoreCase = true) -> "Google MetNet"
            trimmed.contains("WeatherNext", ignoreCase = true) -> "Google WeatherNext"
            trimmed.contains("ECMWF AIFS", ignoreCase = true) -> "ECMWF AIFS"
            trimmed.contains("ECMWF IFS", ignoreCase = true) -> "ECMWF IFS"
            trimmed.contains("NASA GEOS-CF", ignoreCase = true) -> "NASA GEOS-CF"
            trimmed.contains("Ensemble", ignoreCase = true) -> "Open-Meteo Ensemble"
            else -> trimmed.replace(Regex("\\s*\\([^)]*(keyless|fallback)[^)]*\\)", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifEmpty { "Forecast" }
        }
    }

    /**
     * Google Weather–style clean, human-readable notification title (1 line, rounded hour, no jargon).
     * Examples:
     * - "Rain around 2 PM, then cloudy"
     * - "Heavy rain around 3 PM"
     * - "Very high UV around noon"
     * - "Poor air quality expected"
     */
    fun formatGoogleHeadline(
        trigger: ThresholdAlertTrigger,
        peakTimeText: String,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val timePhrase = if (trigger.isCurrent) "right now" else "around $peakTimeText"
        return when (trigger.metricType) {
            ThresholdMetricType.RAIN -> {
                val hintSuffix = if (!trigger.isCurrent && !trigger.postPeakHint.isNullOrBlank()) {
                    ", ${trigger.postPeakHint}"
                } else {
                    ""
                }
                when {
                    trigger.peakValue >= 7.5 -> "Heavy rain $timePhrase"
                    trigger.peakValue > 0.0 -> "Rain $timePhrase$hintSuffix"
                    else -> "Rain likely $timePhrase"
                }
            }
            ThresholdMetricType.UV -> {
                val uvTimePhrase = if (trigger.isCurrent) {
                    "right now"
                } else {
                    val cal = Calendar.getInstance(timeZone).apply {
                        timeInMillis = roundToNearestHourMs(trigger.peakTimestampEpochMs)
                    }
                    val hour = cal.get(Calendar.HOUR_OF_DAY)
                    if (hour == 12) "around noon" else "around $peakTimeText"
                }
                val label = when {
                    trigger.peakValue >= 11.0 -> "Extreme UV"
                    trigger.peakValue >= 8.0 -> "Very high UV"
                    trigger.peakValue >= 6.0 -> "High UV"
                    else -> "Elevated UV"
                }
                "$label $uvTimePhrase"
            }
            ThresholdMetricType.AQI -> {
                val aqi = trigger.peakValue.roundToInt()
                val suffix = if (trigger.isCurrent) "right now" else "expected"
                val label = when {
                    aqi >= 301 -> "Hazardous air quality"
                    aqi >= 201 -> "Very unhealthy air quality"
                    else -> "Poor air quality"
                }
                "$label $suffix"
            }
        }
    }

    /**
     * Google Weather–style single compact scannable subtitle line with micro-emoji & location.
     * Examples:
     * - "🌧️ 80% · 4.2 mm/h · Santo Tomas"
     * - "🌧️ 80% · 4.2 mm/h (2 models) · Santo Tomas"
     * - "☀️ UV 9 (Very high) · 11 AM – 2 PM · Santo Tomas"
     * - "😷 AQI 115 (Unhealthy) · Santo Tomas"
     */
    fun formatGoogleSubtitle(
        trigger: ThresholdAlertTrigger,
        timeWindowText: String,
    ): String {
        return when (trigger.metricType) {
            ThresholdMetricType.RAIN -> {
                val prob = trigger.secondaryPeakValue?.roundToInt()
                val bothAgree = trigger.rainPrimaryReading?.triggered == true &&
                    trigger.rainSecondaryReading?.triggered == true
                val metrics = buildList {
                    if (prob != null) add("$prob%")
                    if (trigger.peakValue > 0.0) {
                        val mmText = String.format(Locale.US, "%.1f mm/h", trigger.peakValue)
                        add(if (bothAgree) "$mmText (2 models)" else mmText)
                    } else if (bothAgree) {
                        add("2 models")
                    }
                }
                val metricsPart = if (metrics.isNotEmpty()) {
                    "🌧️ ${metrics.joinToString(" · ")}"
                } else {
                    "🌧️ Rain"
                }
                "$metricsPart · ${trigger.locationName}"
            }
            ThresholdMetricType.UV -> {
                val uvRounded = trigger.peakValue.roundToInt()
                val category = when {
                    trigger.peakValue >= 11.0 -> "Extreme"
                    trigger.peakValue >= 8.0 -> "Very high"
                    trigger.peakValue >= 6.0 -> "High"
                    else -> "Moderate"
                }
                "☀️ UV $uvRounded ($category) · $timeWindowText · ${trigger.locationName}"
            }
            ThresholdMetricType.AQI -> {
                val aqi = trigger.peakValue.roundToInt()
                val category = when {
                    aqi >= 301 -> "Hazardous"
                    aqi >= 201 -> "Very unhealthy"
                    aqi >= 101 -> "Unhealthy"
                    else -> "Moderate"
                }
                "😷 AQI $aqi ($category) · ${trigger.locationName}"
            }
        }
    }

    /**
     * Minimal, human-friendly expanded notification body (strictly 2 short lines, zero developer
     * jargon such as thresholds, trigger modes, or keyless labels).
     * Example:
     *   PAGASA Atmo AI: 4.2 mm/h · Open-Meteo: 3.1 mm/h
     *   See full forecast for Santo Tomas
     */
    fun formatExpandedBody(
        trigger: ThresholdAlertTrigger,
        timeWindowText: String,
    ): String {
        val summaryLine = when (trigger.metricType) {
            ThresholdMetricType.RAIN -> {
                val p = trigger.rainPrimaryReading
                val s = trigger.rainSecondaryReading
                if (p != null && s != null) {
                    val parts = listOfNotNull(
                        formatCleanModelRainReading(p),
                        formatCleanModelRainReading(s)
                    )
                    if (parts.isNotEmpty()) {
                        parts.joinToString(" · ")
                    } else {
                        "${humanModelName(trigger.modelName)}: ${String.format(Locale.US, "%.1f mm/h", trigger.peakValue)}"
                    }
                } else {
                    val model = humanModelName(p?.modelName ?: trigger.modelName)
                    val valueText = if (trigger.peakValue > 0.0) {
                        String.format(Locale.US, "%.1f mm/h", trigger.peakValue)
                    } else {
                        trigger.secondaryPeakValue?.roundToInt()?.let { "$it% chance" } ?: "Rain expected"
                    }
                    if (timeWindowText.isNotBlank()) "$model: $valueText · $timeWindowText" else "$model: $valueText"
                }
            }
            ThresholdMetricType.UV -> {
                val model = humanModelName(trigger.modelName)
                String.format(Locale.US, "%s: UV %.1f · %s", model, trigger.peakValue, timeWindowText)
            }
            ThresholdMetricType.AQI -> {
                val model = humanModelName(trigger.modelName)
                "US AQI ${trigger.peakValue.roundToInt()} · $model"
            }
        }
        return "$summaryLine\nSee full forecast for ${trigger.locationName}"
    }

    private fun formatCleanModelRainReading(reading: RainModelPeakReading): String? {
        if (reading.fetchFailed) return null
        val name = humanModelName(reading.modelName)
        val mm = reading.peakIntensityMmH?.takeIf { it.isFinite() }
        return if (mm != null) {
            String.format(Locale.US, "%s: %.1f mm/h", name, mm)
        } else {
            reading.peakProbPct?.let { "$name: $it%" }
        }
    }

    fun shortModelLabel(fullName: String): String {
        val trimmed = fullName.trim()
        return when {
            trimmed.contains("Atmo AI", ignoreCase = true) -> "Atmo AI"
            trimmed.contains("PAGASA ECMWF", ignoreCase = true) -> "PAGASA ECMWF"
            trimmed.contains("Open-Meteo 15m", ignoreCase = true) ||
                (trimmed.contains("MetNet", ignoreCase = true) && trimmed.contains("Open-Meteo", ignoreCase = true)) ->
                "Open-Meteo 15m"
            trimmed.contains("MetNet", ignoreCase = true) -> "MetNet"
            trimmed.contains("WeatherNext", ignoreCase = true) -> "WeatherNext"
            trimmed.contains("ECMWF IFS", ignoreCase = true) -> "ECMWF IFS"
            trimmed.contains("ECMWF AIFS", ignoreCase = true) -> "ECMWF AIFS"
            trimmed.contains("Ensemble", ignoreCase = true) -> "Ensemble"
            trimmed.contains("Open-Meteo (Fallback)", ignoreCase = true) -> "Open-Meteo Fallback"
            trimmed.contains("Open-Meteo", ignoreCase = true) -> "Open-Meteo"
            trimmed.contains("NASA GEOS-CF", ignoreCase = true) -> "NASA GEOS-CF"
            trimmed.contains("FMI SILAM", ignoreCase = true) -> "FMI SILAM"
            else -> trimmed.take(20)
        }
    }

    fun computeNext12hPeaks(input: ThresholdEvaluationInput): Next12hPeakSnapshot {
        val timeZone = TimeZone.getTimeZone(input.timeZoneId)
        val windowStartMs = computeCurrentHourStartMs(input.nowEpochMs, timeZone)
        val windowEndMs = input.nowEpochMs + WINDOW_HOURS * HOUR_MS
        val inWindowPoints = input.hourlyPoints
            .filter { it.timestampEpochMs in windowStartMs..windowEndMs }

        val primaryRainPoints = input.rainPrimarySeries?.hourlyPoints
            ?.filter { it.timestampEpochMs in windowStartMs..windowEndMs }
            ?: inWindowPoints
        val secondaryRainPoints = input.rainSecondarySeries
            ?.takeIf { !it.fetchFailed }
            ?.hourlyPoints
            ?.filter { it.timestampEpochMs in windowStartMs..windowEndMs }

        val maxRainMmH = primaryRainPoints
            .mapNotNull { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } }
            .maxOrNull()
        val maxRainProb = primaryRainPoints
            .mapNotNull { it.precipitationProbPct?.takeIf { v -> v.isFinite() }?.roundToInt() }
            .maxOrNull()
        val secondaryMaxRainMmH = secondaryRainPoints
            ?.mapNotNull { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } }
            ?.maxOrNull()
        val secondaryMaxRainProb = secondaryRainPoints
            ?.mapNotNull { it.precipitationProbPct?.takeIf { v -> v.isFinite() }?.roundToInt() }
            ?.maxOrNull()

        val maxUv = (listOfNotNull(input.currentUvIndex?.takeIf { it.isFinite() }) +
            inWindowPoints.mapNotNull { it.uvIndex?.takeIf { v -> v.isFinite() } })
            .maxOrNull()
        val maxAqi = (listOfNotNull(input.currentUsAqi, input.liveNearbyUsAqi) +
            inWindowPoints.mapNotNull { it.usAqi })
            .maxOrNull()

        return Next12hPeakSnapshot(
            maxRainMmH = maxRainMmH,
            maxRainProbPct = maxRainProb,
            maxUv = maxUv,
            maxUsAqi = maxAqi,
            forecastModelName = input.forecastModelName,
            aqiModelName = input.aqiModelName,
            hasWeatherData = input.hourlyPoints.isNotEmpty() ||
                primaryRainPoints.isNotEmpty() ||
                input.currentUvIndex != null ||
                input.currentUsAqi != null,
            primaryRainModelShortName = input.rainPrimarySeries?.shortName
                ?: shortModelLabel(input.forecastModelName),
            secondaryRainModelShortName = input.rainSecondarySeries?.shortName,
            secondaryMaxRainMmH = secondaryMaxRainMmH,
            secondaryMaxRainProbPct = secondaryMaxRainProb,
            rainProbFallbackSource = input.rainPrimarySeries?.probSourceName ?: input.rainProbFallbackSourceName
        )
    }

    internal fun computeContiguousWindow(
        timestamps: List<Long>,
        peakTimestampMs: Long,
        gapToleranceMs: Long = 90L * 60_000L,
    ): Pair<Long, Long> {
        if (timestamps.isEmpty()) return peakTimestampMs to peakTimestampMs
        val sorted = timestamps.distinct().sorted()
        val peakIdx = sorted.indexOf(peakTimestampMs)
        if (peakIdx < 0) return peakTimestampMs to peakTimestampMs

        var startIdx = peakIdx
        while (startIdx > 0 && sorted[startIdx] - sorted[startIdx - 1] <= gapToleranceMs) {
            startIdx--
        }
        var endIdx = peakIdx
        while (endIdx < sorted.lastIndex && sorted[endIdx + 1] - sorted[endIdx] <= gapToleranceMs) {
            endIdx++
        }
        val winStart = sorted[startIdx]
        val winEnd = if (sorted[endIdx] > winStart) sorted[endIdx] else winStart + HOUR_MS
        return winStart to winEnd
    }

    fun shouldShowOngoingEndTime(trigger: ThresholdAlertTrigger): Boolean {
        if (!trigger.isCurrent) return false
        if (trigger.windowEndEpochMs <= trigger.peakTimestampEpochMs) return false
        if (trigger.isLiveAqiStation &&
            trigger.windowEndEpochMs <= trigger.windowStartEpochMs + HOUR_MS
        ) {
            return false
        }
        return true
    }
}
