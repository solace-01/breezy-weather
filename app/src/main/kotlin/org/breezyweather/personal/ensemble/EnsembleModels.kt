package org.breezyweather.personal.ensemble

import kotlinx.serialization.Serializable

/**
 * Marker interface for weather sources that populate per-hour percentile distributions
 * into [EnsembleCacheStore].
 */
interface EnsembleSpreadSource

/**
 * Summary statistics across ensemble members for a single forecast hour.
 */
@Serializable
data class PercentileStats(
    val mean: Double,
    val p10: Double,
    val p25: Double,
    val p50: Double,
    val p75: Double,
    val p90: Double,
    val memberCount: Int,
)

/**
 * Per-hour ensemble distribution point stored in the personal extension cache.
 */
@Serializable
data class EnsembleHourlyPoint(
    val timestampEpochMs: Long,
    val temperatureC: PercentileStats? = null,
    val precipitationMm: PercentileStats? = null,
    val precipitationProbabilityPct: Double? = null,
    val windSpeedMs: PercentileStats? = null,
    val windDirectionDeg: Double? = null,
    val relativeHumidityPct: Double? = null,
    val relativeHumidityStatsPct: PercentileStats? = null,
    val pressureMslHpa: PercentileStats? = null,
    val weatherCodeWmo: Int? = null,
)

/**
 * Cached ensemble forecast payload for a location and ensemble model.
 */
@Serializable
data class EnsembleForecastCacheEntry(
    val locationKey: String,
    val modelId: String,
    val fetchedAtEpochMs: Long,
    val memberCount: Int,
    val hourly: List<EnsembleHourlyPoint>,
)

object EnsembleModelLabels {
    fun displayName(modelId: String): String {
        return when (modelId) {
            "ecmwf_ifs025" -> "ECMWF IFS ENS"
            "gfs_seamless" -> "NOAA GFS ENS"
            "icon_seamless" -> "DWD ICON ENS"
            else -> modelId
        }
    }
}
