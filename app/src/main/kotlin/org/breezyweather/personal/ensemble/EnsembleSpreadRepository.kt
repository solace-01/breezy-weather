package org.breezyweather.personal.ensemble

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.rx3.awaitFirst
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.breezyweather.personal.ui.uncertainty.EnsembleSpreadExtractor
import org.breezyweather.personal.ui.uncertainty.SpreadMetric
import org.breezyweather.sources.personal.openmeteoensemble.OpenMeteoEnsembleApi
import org.breezyweather.sources.personal.openmeteoensemble.OpenMeteoEnsembleConverter
import org.breezyweather.sources.personal.openmeteoensemble.OpenMeteoEnsembleService
import org.breezyweather.sources.personal.openmeteoensemble.json.OpenMeteoEnsembleResponse
import retrofit2.Retrofit
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Fetches and caches (30-minute TTL on [Dispatchers.IO]) free, keyless Open-Meteo Ensemble
 * (`ecmwf_ifs025`, 51 members) spread data for BOTH native ensemble locations (Mode A) and
 * deterministic weather sources (Mode B overlay).
 */
@Singleton
class EnsembleSpreadRepository internal constructor(
    private val cacheStore: EnsembleCacheStore,
    private val fetcher: suspend (Double, Double, String) -> OpenMeteoEnsembleResponse,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val prefReader: () -> Boolean = { false },
    private val prefWriter: (Boolean) -> Unit = {},
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        okHttpClient: OkHttpClient,
        @Named("JsonClient") client: Retrofit.Builder,
        cacheStore: EnsembleCacheStore,
    ) : this(
        cacheStore = cacheStore,
        fetcher = createDefaultFetcher(okHttpClient, client),
        nowProvider = { System.currentTimeMillis() },
        prefReader = {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SPREAD_ENABLED, false)
        },
        prefWriter = { enabled ->
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SPREAD_ENABLED, enabled)
                .apply()
        }
    )

    private val inFlightFetches = ConcurrentHashMap<String, CompletableDeferred<EnsembleForecastCacheEntry>>()

    fun isSpreadEnabled(): Boolean = prefReader()

    fun setSpreadEnabled(enabled: Boolean) {
        prefWriter(enabled)
    }

    suspend fun getOrFetchSpread(
        latitude: Double,
        longitude: Double,
        timeZone: TimeZone,
        isNativeEnsemble: Boolean,
        requiredMetric: SpreadMetric,
        forceRefresh: Boolean = false,
    ): EnsembleForecastCacheEntry = withContext(ioDispatcher) {
        val cacheKey = if (isNativeEnsemble) {
            cacheStore.locationKey(latitude, longitude)
        } else {
            cacheStore.overlayLocationKey(latitude, longitude, OVERLAY_MODEL_ID)
        }

        if (!forceRefresh) {
            val fresh = cacheStore.getFresh(
                locationKey = cacheKey,
                ttlMs = EnsembleCacheStore.OVERLAY_CACHE_TTL_MS,
                nowEpochMs = nowProvider()
            )
            if (fresh != null && EnsembleSpreadExtractor.hasMetricData(fresh, requiredMetric)) {
                return@withContext fresh
            }
        }

        // Deduplicate concurrent fetches for the same cacheKey so flipping between tabs or days
        // never triggers duplicate network calls.
        var isOwner = false
        val deferred = inFlightFetches.computeIfAbsent(cacheKey) {
            isOwner = true
            CompletableDeferred()
        }

        if (!isOwner) {
            return@withContext deferred.await()
        }

        try {
            val existingModelId = if (isNativeEnsemble) {
                cacheStore.get(cacheKey)?.modelId?.takeIf { it.isNotBlank() } ?: OVERLAY_MODEL_ID
            } else {
                OVERLAY_MODEL_ID
            }
            val response = fetcher(latitude, longitude, existingModelId)
            val converted = OpenMeteoEnsembleConverter.convert(
                response = response,
                locationKey = cacheKey,
                modelId = existingModelId,
                headlineStat = "mean",
                timeZone = timeZone,
                nowEpochMs = nowProvider()
            )
            val entry = converted.cacheEntry
            if (entry.hourly.isNotEmpty()) {
                cacheStore.put(entry)
            }
            deferred.complete(entry)
            entry
        } catch (e: CancellationException) {
            inFlightFetches.remove(cacheKey, deferred)
            deferred.cancel(e)
            throw e
        } catch (t: Throwable) {
            val stale = cacheStore.get(cacheKey)
            if (stale != null && EnsembleSpreadExtractor.hasMetricData(stale, requiredMetric)) {
                deferred.complete(stale)
                stale
            } else {
                deferred.completeExceptionally(t)
                throw t
            }
        } finally {
            inFlightFetches.remove(cacheKey, deferred)
        }
    }

    companion object {
        const val OVERLAY_MODEL_ID = EnsembleCacheStore.DEFAULT_OVERLAY_MODEL_ID
        private const val FETCH_TIMEOUT_MS = 20_000L
        private const val PREFS_NAME = "personal_spread_prefs"
        private const val KEY_SPREAD_ENABLED = "spread_enabled"

        private fun createDefaultFetcher(
            okHttpClient: OkHttpClient,
            client: Retrofit.Builder,
        ): suspend (Double, Double, String) -> OpenMeteoEnsembleResponse {
            val boundedClient by lazy {
                okHttpClient.newBuilder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .callTimeout(18, TimeUnit.SECONDS)
                    .build()
            }
            val api: OpenMeteoEnsembleApi by lazy {
                client
                    .baseUrl(OpenMeteoEnsembleService.OPEN_METEO_ENSEMBLE_BASE_URL)
                    .client(boundedClient)
                    .build()
                    .create(OpenMeteoEnsembleApi::class.java)
            }
            return { lat, lon, modelId ->
                withTimeout(FETCH_TIMEOUT_MS) {
                    api.getEnsembleForecast(
                        latitude = lat,
                        longitude = lon,
                        hourly = OpenMeteoEnsembleService.HOURLY_VARIABLES,
                        models = modelId,
                        forecastDays = OpenMeteoEnsembleService.DEFAULT_FORECAST_DAYS
                    ).awaitFirst()
                }
            }
        }
    }
}
