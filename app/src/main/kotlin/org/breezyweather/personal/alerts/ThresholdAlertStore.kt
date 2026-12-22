package org.breezyweather.personal.alerts

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persistent SharedPreferences + JSON store for per-location 12-hour threshold alert configs
 * and (locationId, metricType) cooldown/peak records.
 */
@Singleton
class ThresholdAlertStore internal constructor(
    private val preferences: SharedPreferences,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    private val lock = Any()

    fun getConfig(locationId: String): LocationAlertConfig {
        synchronized(lock) {
            return readConfigsLocked()[locationId] ?: LocationAlertConfig(locationId = locationId)
        }
    }

    fun saveConfig(config: LocationAlertConfig) {
        synchronized(lock) {
            val map = readConfigsLocked().toMutableMap()
            map[config.locationId] = config
            preferences.edit()
                .putString(KEY_CONFIGS_JSON, json.encodeToString(configsSerializer, map))
                .apply()
        }
    }

    fun getAllConfigs(): Map<String, LocationAlertConfig> {
        synchronized(lock) {
            return readConfigsLocked()
        }
    }

    fun getEnabledLocationIds(): Set<String> {
        synchronized(lock) {
            return readConfigsLocked()
                .values
                .filter { it.enabled }
                .map { it.locationId }
                .toSet()
        }
    }

    fun getCooldownRecord(locationId: String, metric: ThresholdMetricType): AlertCooldownRecord? {
        synchronized(lock) {
            return readCooldownsLocked()[cooldownKey(locationId, metric)]
        }
    }

    fun saveCooldownRecord(
        locationId: String,
        metric: ThresholdMetricType,
        record: AlertCooldownRecord,
    ) {
        synchronized(lock) {
            val map = readCooldownsLocked().toMutableMap()
            map[cooldownKey(locationId, metric)] = record
            preferences.edit()
                .putString(KEY_COOLDOWNS_JSON, json.encodeToString(cooldownsSerializer, map))
                .apply()
        }
    }

    fun clearCooldownsForLocation(locationId: String) {
        synchronized(lock) {
            val map = readCooldownsLocked()
            val prefix = "$locationId|"
            val filtered = map.filterKeys { !it.startsWith(prefix) }
            if (filtered.size != map.size) {
                preferences.edit()
                    .putString(KEY_COOLDOWNS_JSON, json.encodeToString(cooldownsSerializer, filtered))
                    .apply()
            }
        }
    }

    fun saveLastCheckStatus(timestampEpochMs: Long, summary: String) {
        synchronized(lock) {
            preferences.edit()
                .putLong(KEY_LAST_CHECK_TS, timestampEpochMs)
                .putString(KEY_LAST_CHECK_SUMMARY, summary)
                .apply()
        }
    }

    fun getLastCheckStatus(): AlertCheckStatus {
        synchronized(lock) {
            val ts = runCatching { preferences.getLong(KEY_LAST_CHECK_TS, 0L) }.getOrDefault(0L)
            val summary = runCatching { preferences.getString(KEY_LAST_CHECK_SUMMARY, "") }
                .getOrNull()
                .orEmpty()
            return AlertCheckStatus(
                lastCheckedEpochMs = ts,
                lastSummary = summary
            )
        }
    }

    fun getLastDailySummaryEpochMs(locationId: String): Long {
        synchronized(lock) {
            return runCatching { preferences.getLong(dailySummaryKey(locationId), 0L) }.getOrDefault(0L)
        }
    }

    fun saveLastDailySummaryEpochMs(locationId: String, timestampEpochMs: Long) {
        synchronized(lock) {
            preferences.edit()
                .putLong(dailySummaryKey(locationId), timestampEpochMs)
                .apply()
        }
    }

    private fun dailySummaryKey(locationId: String): String = "daily_summary_ts_$locationId"

    private fun readConfigsLocked(): Map<String, LocationAlertConfig> {
        val raw = runCatching { preferences.getString(KEY_CONFIGS_JSON, null) }.getOrNull()
            ?: return emptyMap()
        return runCatching {
            json.decodeFromString(configsSerializer, raw)
        }.getOrDefault(emptyMap())
    }

    private fun readCooldownsLocked(): Map<String, AlertCooldownRecord> {
        val raw = runCatching { preferences.getString(KEY_COOLDOWNS_JSON, null) }.getOrNull()
            ?: return emptyMap()
        return runCatching {
            json.decodeFromString(cooldownsSerializer, raw)
        }.getOrDefault(emptyMap())
    }

    companion object {
        const val PREFS_NAME = "personal_threshold_alerts_v1"
        private const val KEY_CONFIGS_JSON = "configs_json"
        private const val KEY_COOLDOWNS_JSON = "cooldowns_json"
        private const val KEY_LAST_CHECK_TS = "last_check_ts"
        private const val KEY_LAST_CHECK_SUMMARY = "last_check_summary"

        private val json = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
        }

        private val configsSerializer = MapSerializer(
            String.serializer(),
            LocationAlertConfig.serializer()
        )
        private val cooldownsSerializer = MapSerializer(
            String.serializer(),
            AlertCooldownRecord.serializer()
        )

        private fun cooldownKey(locationId: String, metric: ThresholdMetricType): String {
            return "$locationId|${metric.key}"
        }

        fun getEnabledCount(context: Context): Int {
            return runCatching {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val raw = prefs.getString(KEY_CONFIGS_JSON, null) ?: return 0
                json.decodeFromString(configsSerializer, raw).values.count { it.enabled }
            }.getOrDefault(0)
        }
    }
}
