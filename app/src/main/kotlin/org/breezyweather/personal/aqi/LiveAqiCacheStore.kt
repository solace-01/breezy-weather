package org.breezyweather.personal.aqi

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Memory + JSON disk cache with a 20-minute TTL for nearby live AQI station readings
 * so free-tier rate limits on WAQI / OpenAQ / IQAir / Sensor.Community are respected.
 */
@Singleton
class LiveAqiCacheStore internal constructor(
    private val cacheDir: File,
    private val ttlMs: Long = DEFAULT_TTL_MS,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        cacheDir = File(context.cacheDir, "personal_live_aqi_cache"),
        ttlMs = DEFAULT_TTL_MS
    )

    private val memoryCache = ConcurrentHashMap<String, LiveAqiSnapshot>()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun cacheKey(latitude: Double, longitude: Double, configFingerprint: String): String {
        return String.format(Locale.US, "%.2f_%.2f_%s", latitude, longitude, configFingerprint)
    }

    fun getFresh(key: String, nowEpochMs: Long = System.currentTimeMillis()): LiveAqiSnapshot? {
        val snapshot = getStale(key) ?: return null
        return if (nowEpochMs - snapshot.fetchedAtEpochMs <= ttlMs) snapshot else null
    }

    fun getStale(key: String): LiveAqiSnapshot? {
        memoryCache[key]?.let { return it }
        return runCatching {
            val file = fileForKey(key)
            if (!file.isFile) return null
            val decoded = json.decodeFromString(LiveAqiSnapshot.serializer(), file.readText())
            memoryCache[key] = decoded
            decoded
        }.getOrNull()
    }

    fun put(key: String, snapshot: LiveAqiSnapshot) {
        memoryCache[key] = snapshot
        runCatching {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val targetFile = fileForKey(key)
            val tmpFile = File(cacheDir, "${targetFile.name}.${Thread.currentThread().id}.tmp")
            val encoded = json.encodeToString(LiveAqiSnapshot.serializer(), snapshot)
            try {
                tmpFile.writeText(encoded)
                try {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                } catch (_: IOException) {
                    Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } finally {
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }
        }
    }

    fun clear() {
        memoryCache.clear()
        runCatching {
            if (cacheDir.exists()) {
                cacheDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private fun fileForKey(key: String): File {
        val safeName = key.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(cacheDir, "$safeName.json")
    }

    companion object {
        const val DEFAULT_TTL_MS = 20L * 60_000L
    }
}
