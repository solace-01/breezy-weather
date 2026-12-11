package org.breezyweather.personal.ensemble

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated memory + JSON disk cache for ensemble percentile distributions so upstream
 * Room/SQLite weather schemas remain untouched.
 */
@Singleton
class EnsembleCacheStore internal constructor(
    private val cacheDir: File,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        File(context.filesDir, "personal_ensemble_cache")
    )

    private val memoryCache = ConcurrentHashMap<String, EnsembleForecastCacheEntry>()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun locationKey(latitude: Double, longitude: Double): String {
        return String.format(Locale.US, "%.2f_%.2f", latitude, longitude)
    }

    fun put(entry: EnsembleForecastCacheEntry) {
        memoryCache[entry.locationKey] = entry
        runCatching {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val file = fileForKey(entry.locationKey)
            file.writeText(json.encodeToString(EnsembleForecastCacheEntry.serializer(), entry))
        }
    }

    fun get(locationKey: String): EnsembleForecastCacheEntry? {
        memoryCache[locationKey]?.let { return it }
        return runCatching {
            val file = fileForKey(locationKey)
            if (!file.isFile) return null
            val decoded = json.decodeFromString(EnsembleForecastCacheEntry.serializer(), file.readText())
            memoryCache[locationKey] = decoded
            decoded
        }.getOrNull()
    }

    fun get(latitude: Double, longitude: Double): EnsembleForecastCacheEntry? {
        return get(locationKey(latitude, longitude))
    }

    fun clear() {
        memoryCache.clear()
        runCatching {
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun fileForKey(locationKey: String): File {
        val safeName = locationKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(cacheDir, "$safeName.json")
    }
}
