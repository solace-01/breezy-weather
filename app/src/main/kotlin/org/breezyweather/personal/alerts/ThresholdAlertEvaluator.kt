package org.breezyweather.personal.alerts

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Pure-JVM 12-hour threshold evaluation, cooldown deduplication, severity-jump override,
 * and notification copy formatting.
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
            evaluateRain(input, config, inWindowPoints)?.let { raw ->
                triggers += applyCooldown(raw, input.nowEpochMs, config.cooldownHours, cooldownLookup(ThresholdMetricType.RAIN))
            }
        }
        if (config.uvEnabled) {
            evaluateUv(input, config, inWindowPoints)?.let { raw ->
                triggers += applyCooldown(raw, input.nowEpochMs, config.cooldownHours, cooldownLookup(ThresholdMetricType.UV))
            }
        }
        if (config.aqiEnabled) {
            evaluateAqi(input, config, inWindowPoints)?.let { raw ->
                triggers += applyCooldown(raw, input.nowEpochMs, config.cooldownHours, cooldownLookup(ThresholdMetricType.AQI))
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

    private fun evaluateRain(
        input: ThresholdEvaluationInput,
        config: LocationAlertConfig,
        inWindowPoints: List<HourlyAlertPoint>,
    ): ThresholdAlertTrigger? {
        val matches = inWindowPoints.filter { point ->
            val prob = point.precipitationProbPct?.takeIf { it.isFinite() }
            val intensity = point.precipitationIntensityMmH?.takeIf { it.isFinite() }
            val probHit = prob != null && prob >= config.rainProbThresholdPct
            val intensityHit = intensity != null && intensity >= config.rainIntensityThresholdMmH
            when (config.rainMatchMode) {
                RainMatchMode.EITHER -> probHit || intensityHit
                RainMatchMode.BOTH -> probHit && intensityHit
            }
        }
        if (matches.isEmpty()) return null

        val peak = matches.maxWithOrNull(
            compareBy<HourlyAlertPoint>(
                { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } ?: -1.0 },
                { it.precipitationProbPct?.takeIf { v -> v.isFinite() } ?: -1.0 },
                { -it.timestampEpochMs }
            )
        ) ?: return null

        val (winStart, winEnd) = computeContiguousWindow(
            timestamps = matches.map { it.timestampEpochMs },
            peakTimestampMs = peak.timestampEpochMs
        )
        val matchedRule = when (config.rainMatchMode) {
            RainMatchMode.BOTH -> String.format(
                Locale.US,
                "Threshold: ≥ %.1f mm/h & ≥ %d%% within 12h",
                config.rainIntensityThresholdMmH,
                config.rainProbThresholdPct
            )
            RainMatchMode.EITHER -> {
                val intensityMet = (peak.precipitationIntensityMmH ?: -1.0) >= config.rainIntensityThresholdMmH
                if (intensityMet) {
                    String.format(Locale.US, "Threshold: ≥ %.1f mm/h within 12h", config.rainIntensityThresholdMmH)
                } else {
                    String.format(Locale.US, "Threshold: ≥ %d%% chance within 12h", config.rainProbThresholdPct)
                }
            }
        }

        return ThresholdAlertTrigger(
            locationId = input.locationId,
            locationName = input.locationName,
            metricType = ThresholdMetricType.RAIN,
            modelName = input.forecastModelName,
            peakValue = peak.precipitationIntensityMmH?.takeIf { it.isFinite() } ?: 0.0,
            secondaryPeakValue = peak.precipitationProbPct?.takeIf { it.isFinite() },
            peakTimestampEpochMs = peak.timestampEpochMs,
            isCurrent = peak.timestampEpochMs <= input.nowEpochMs,
            windowStartEpochMs = winStart,
            windowEndEpochMs = winEnd,
            matchedRuleText = matchedRule
        )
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

        return ThresholdAlertTrigger(
            locationId = input.locationId,
            locationName = input.locationName,
            metricType = ThresholdMetricType.UV,
            modelName = input.forecastModelName,
            peakValue = peak.value,
            peakTimestampEpochMs = peak.timestampMs,
            isCurrent = peak.isCurrent,
            windowStartEpochMs = winStart,
            windowEndEpochMs = winEnd,
            matchedRuleText = String.format(Locale.US, "Threshold: UV ≥ %.1f within 12h", config.uvThreshold)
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
            matchedRuleText = String.format(Locale.US, "Threshold: US AQI ≥ %d within 12h", config.aqiThresholdUs)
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

    fun formatExpandedBody(
        trigger: ThresholdAlertTrigger,
        timeWindowText: String,
    ): String {
        val details = formatPeakSummary(trigger).replace(", ", " · ")
        val lines = buildList {
            add("Peak: $details ($timeWindowText)")
            if (trigger.modelName.isNotBlank()) {
                add("Source: ${trigger.modelName}")
            }
            if (trigger.matchedRuleText.isNotBlank()) {
                add(trigger.matchedRuleText)
            }
        }
        return lines.joinToString("\n")
    }

    fun computeNext12hPeaks(input: ThresholdEvaluationInput): Next12hPeakSnapshot {
        val timeZone = TimeZone.getTimeZone(input.timeZoneId)
        val windowStartMs = computeCurrentHourStartMs(input.nowEpochMs, timeZone)
        val windowEndMs = input.nowEpochMs + WINDOW_HOURS * HOUR_MS
        val inWindowPoints = input.hourlyPoints
            .filter { it.timestampEpochMs in windowStartMs..windowEndMs }

        val maxRainMmH = inWindowPoints
            .mapNotNull { it.precipitationIntensityMmH?.takeIf { v -> v.isFinite() } }
            .maxOrNull()
        val maxRainProb = inWindowPoints
            .mapNotNull { it.precipitationProbPct?.takeIf { v -> v.isFinite() }?.roundToInt() }
            .maxOrNull()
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
            hasWeatherData = input.hourlyPoints.isNotEmpty() || input.currentUvIndex != null || input.currentUsAqi != null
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
