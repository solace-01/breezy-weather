package org.breezyweather.personal.fallback

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.breezyweather.domain.settings.SourceConfigStore
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the missing-metric fallback toggle (enabled by default) and tracks which metrics
 * used Open-Meteo fallback per location so detail [ModelIndicatorChip] badges stay honest.
 */
@Singleton
class WeatherFallbackStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val config = SourceConfigStore(context, CONFIG_ID)
    private val memoryRecords = ConcurrentHashMap<String, StoredFallbackRecord>()

    private data class StoredFallbackRecord(
        val forecastSourceId: String,
        val metrics: Set<FallbackMetric>,
    )

    var isEnabled: Boolean
        get() = config.getString(KEY_ENABLED, null)?.toBooleanStrictOrNull() ?: true
        set(value) {
            config.edit().putString(KEY_ENABLED, value.toString()).apply()
        }

    fun recordFallback(
        locationId: String,
        forecastSourceId: String,
        metrics: Set<FallbackMetric>,
    ) {
        if (metrics.isEmpty()) {
            clearFallback(locationId)
            return
        }
        memoryRecords[locationId] = StoredFallbackRecord(forecastSourceId, metrics)
        val encoded = "$forecastSourceId|${metrics.joinToString(",") { it.name }}"
        config.edit().putString(locationKey(locationId), encoded).apply()
    }

    fun clearFallback(locationId: String) {
        memoryRecords.remove(locationId)
        config.edit().putString(locationKey(locationId), "").apply()
    }

    fun getFallbackMetrics(
        locationId: String,
        forecastSourceId: String,
    ): Set<FallbackMetric> {
        if (!isEnabled) return emptySet()
        val record = memoryRecords[locationId] ?: run {
            val raw = config.getString(locationKey(locationId), null)?.trim().orEmpty()
            if (raw.isEmpty()) return emptySet()
            val parts = raw.split("|", limit = 2)
            if (parts.size != 2) return emptySet()
            val parsedMetrics = parts[1]
                .split(",")
                .mapNotNull { token -> runCatching { FallbackMetric.valueOf(token) }.getOrNull() }
                .toSet()
            StoredFallbackRecord(parts[0], parsedMetrics).also {
                memoryRecords[locationId] = it
            }
        }
        return if (record.forecastSourceId == forecastSourceId) {
            record.metrics
        } else {
            emptySet()
        }
    }

    private fun locationKey(locationId: String): String = "loc_$locationId"

    companion object {
        const val CONFIG_ID = "personal_missing_metric_fallback"
        private const val KEY_ENABLED = "enabled"
    }
}
