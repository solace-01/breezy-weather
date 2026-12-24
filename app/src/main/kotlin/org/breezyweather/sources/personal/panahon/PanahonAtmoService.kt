package org.breezyweather.sources.personal.panahon

import android.content.Context
import androidx.compose.ui.text.input.KeyboardType
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.common.preference.EditTextPreference
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.common.source.WeatherSource.Companion.PRIORITY_HIGHEST
import org.breezyweather.common.source.WeatherSource.Companion.PRIORITY_NONE
import org.breezyweather.domain.settings.SourceConfigStore
import retrofit2.Converter
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Zero-config PAGASA PANaHON (Atmo AI / ECMWF) weather source.
 * By default fetches directly from `https://panahon.gov.ph/` with an automatic on-device session
 * and CSRF handshake; optionally supports an Option B proxy URL override in settings.
 */
@Singleton
class PanahonAtmoService @Inject constructor(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
    @Named("JsonSerializer") private val jsonConverterFactory: Converter.Factory,
    private val callAdapterFactory: RxJava3CallAdapterFactory,
) : HttpSource(), WeatherSource, ConfigurableSource {

    override val id = "panahon_atmo"
    override val name = "PAGASA PANaHON (Atmo AI)"
    override val continent = SourceContinent.ASIA
    override val privacyPolicyUrl = "https://panahon.gov.ph/"

    override val supportedFeatures = mapOf(
        SourceFeature.FORECAST to "DOST-PAGASA PANaHON (Atmo AI)",
        SourceFeature.CURRENT to "DOST-PAGASA PANaHON (Atmo AI)",
        SourceFeature.MINUTELY to "DOST-PAGASA PANaHON (Atmo AI)"
    )

    override val attributionLinks = mapOf(
        "DOST-PAGASA PANaHON" to "https://panahon.gov.ph/"
    )

    override val testingLocations: List<Location> = listOf(
        Location(
            city = "Sto. Tomas",
            latitude = 14.11,
            longitude = 121.14,
            timeZone = TimeZone.getTimeZone("Asia/Manila"),
            countryCode = "PH",
            forecastSource = id,
            currentSource = id,
            minutelySource = id
        )
    )

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    private val inMemoryCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val key = url.host
            val merged = ConcurrentHashMap.newKeySet<String>()
            val existing = cookieStore[key].orEmpty()
            val updated = mutableListOf<Cookie>()
            for (cookie in cookies) {
                if (cookie.expiresAt > System.currentTimeMillis()) {
                    merged.add(cookie.name)
                    updated.add(cookie)
                }
            }
            for (old in existing) {
                if (old.name !in merged && old.expiresAt > System.currentTimeMillis()) {
                    updated.add(old)
                }
            }
            cookieStore[key] = updated
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val list = cookieStore[url.host] ?: return emptyList()
            val valid = list.filter { it.expiresAt > now }
            if (valid.size != list.size) {
                cookieStore[url.host] = valid.toMutableList()
            }
            return valid
        }
    }

    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val directClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .cookieJar(inMemoryCookieJar)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private data class CachedSession(
        val meta: PanahonSessionMeta,
        val fetchedAtMs: Long,
    )

    private data class CachedRawForecast(
        val rawJson: String,
        val fetchedAtMs: Long,
    )

    private data class CachedProxyForecast(
        val response: org.breezyweather.sources.personal.panahon.json.PanahonAtmoResponse,
        val fetchedAtMs: Long,
    )

    @Volatile
    private var cachedSession: CachedSession? = null
    private val sessionLock = Any()
    private val rawForecastCache = ConcurrentHashMap<String, CachedRawForecast>()
    private val inFlightDirectFetches = ConcurrentHashMap<String, CompletableFuture<String>>()
    private val proxyForecastCache = ConcurrentHashMap<String, CachedProxyForecast>()
    private val inFlightProxyFetches =
        ConcurrentHashMap<String, CompletableFuture<org.breezyweather.sources.personal.panahon.json.PanahonAtmoResponse>>()

    @Volatile
    private var cachedApiPair: Pair<String, PanahonAtmoApi>? = null

    private fun getApi(baseUrl: String): PanahonAtmoApi {
        val existing = cachedApiPair
        if (existing != null && existing.first == baseUrl) {
            return existing.second
        }
        val created = Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(boundedClient)
            .addConverterFactory(jsonConverterFactory)
            .addCallAdapterFactory(callAdapterFactory)
            .build()
            .create(PanahonAtmoApi::class.java)
        cachedApiPair = baseUrl to created
        return created
    }

    override fun isFeatureSupportedForLocation(
        location: Location,
        feature: SourceFeature,
    ): Boolean {
        if (feature !in supportedFeatures) return false
        return isPhilippinesLocation(location) ||
            (!location.isUsable && location.countryCode.isNullOrBlank())
    }

    override fun getFeaturePriorityForLocation(
        location: Location,
        feature: SourceFeature,
    ): Int {
        return if (isPhilippinesLocation(location) && feature in supportedFeatures) {
            PRIORITY_HIGHEST
        } else {
            PRIORITY_NONE
        }
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val activeModel = selectedModel.ifBlank { DEFAULT_MODEL }
        val normalizedProxyUrl = normalizeBaseUrl(getProxyUrlOrDefault())

        if (normalizedProxyUrl != null) {
            return requestViaProxy(normalizedProxyUrl, location, activeModel, requestedFeatures)
        }

        return requestDirect(location, activeModel, requestedFeatures)
    }

    private fun requestViaProxy(
        proxyBaseUrl: String,
        location: Location,
        activeModel: String,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val api = try {
            getApi(proxyBaseUrl)
        } catch (t: Throwable) {
            return Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { t }
                )
            )
        }

        val proxyKey = getProxyKeyOrDefault().ifBlank { null }
        val cacheKey = buildForecastCacheKey(location.latitude, location.longitude, activeModel)

        return Observable.fromCallable {
            val response = coalesceWithCache(
                cacheKey = "$proxyBaseUrl|$cacheKey",
                cache = proxyForecastCache,
                inFlight = inFlightProxyFetches,
                ttlMs = FORECAST_CACHE_TTL_MS,
                extractValue = { it.response },
                extractTimestamp = { it.fetchedAtMs },
                wrapValue = { value, ts -> CachedProxyForecast(value, ts) }
            ) {
                api.getForecast(
                    lat = location.latitude,
                    lon = location.longitude,
                    model = activeModel,
                    proxyKey = proxyKey
                ).blockingFirst()
            }
            val converted = PanahonAtmoConverter.convert(
                response = response,
                timeZone = location.timeZone,
                synthesizeAirTempFromHeatIndex = false
            )
            filterRequestedFeatures(converted, requestedFeatures)
        }.subscribeOn(Schedulers.io()).onErrorResumeNext { error ->
            Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { error }
                )
            )
        }
    }

    private fun requestDirect(
        location: Location,
        activeModel: String,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        return Observable.fromCallable {
            val rawJson = fetchDirectWithRetry(
                latitude = location.latitude,
                longitude = location.longitude,
                model = activeModel
            )
            val converted = PanahonAtmoConverter.convertDirectJson(
                rawJson = rawJson,
                timeZone = location.timeZone,
                synthesizeAirTempFromHeatIndex = false
            )
            filterRequestedFeatures(converted, requestedFeatures)
        }.subscribeOn(Schedulers.io()).onErrorResumeNext { error ->
            Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { error }
                )
            )
        }
    }

    private fun fetchDirectWithRetry(
        latitude: Double,
        longitude: Double,
        model: String,
    ): String {
        val cacheKey = buildForecastCacheKey(latitude, longitude, model)
        return coalesceWithCache(
            cacheKey = cacheKey,
            cache = rawForecastCache,
            inFlight = inFlightDirectFetches,
            ttlMs = FORECAST_CACHE_TTL_MS,
            extractValue = { it.rawJson },
            extractTimestamp = { it.fetchedAtMs },
            wrapValue = { value, ts -> CachedRawForecast(value, ts) }
        ) {
            val firstMeta = ensureSession(forceRefresh = false)
            val firstAttempt = executeDirectForecast(latitude, longitude, model, firstMeta)
            if (firstAttempt.isSuccess) {
                firstAttempt.getOrThrow()
            } else {
                val err = firstAttempt.exceptionOrNull()
                if (err is SessionRejectedException) {
                    invalidateSession()
                    val refreshedMeta = ensureSession(forceRefresh = true)
                    executeDirectForecast(latitude, longitude, model, refreshedMeta).getOrThrow()
                } else {
                    throw err ?: IOException("PANaHON direct fetch failed")
                }
            }
        }
    }

    private fun ensureSession(forceRefresh: Boolean): PanahonSessionMeta {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            cachedSession?.let { cached ->
                if (now - cached.fetchedAtMs in 0L until SESSION_TTL_MS) {
                    return cached.meta
                }
            }
        }

        synchronized(sessionLock) {
            val currentTime = System.currentTimeMillis()
            if (!forceRefresh) {
                cachedSession?.let { cached ->
                    if (currentTime - cached.fetchedAtMs in 0L until SESSION_TTL_MS) {
                        return cached.meta
                    }
                }
            } else {
                cookieStore.clear()
                cachedSession = null
            }

            val req = Request.Builder()
                .url(PANAHON_HOME_URL)
                .header("User-Agent", BROWSER_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .get()
                .build()

            directClient.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("PANaHON homepage HTTP ${response.code}")
                }
                val html = response.body.string()
                val parsed = PanahonAtmoSessionParser.parseHomepageHtml(html)
                    ?: throw IOException("PANaHON homepage missing CSRF/session metadata")
                cachedSession = CachedSession(parsed, System.currentTimeMillis())
                return parsed
            }
        }
    }

    private fun invalidateSession() {
        synchronized(sessionLock) {
            cachedSession = null
            cookieStore.clear()
        }
    }

    private fun executeDirectForecast(
        latitude: Double,
        longitude: Double,
        model: String,
        meta: PanahonSessionMeta,
    ): Result<String> {
        val urlBuilder = PANAHON_FORECAST_URL.toHttpUrl().newBuilder()
            .addQueryParameter("lat", latitude.toString())
            .addQueryParameter("lon", longitude.toString())
            .addQueryParameter("model", model)
            .addQueryParameter("token", meta.csrfToken)

        PanahonAtmoSessionParser.resolveInitForModel(meta, model)?.let { initIso ->
            urlBuilder.addQueryParameter("init", initIso)
        }

        val req = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Referer", PANAHON_HOME_URL)
            .header("Origin", PANAHON_ORIGIN)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("Accept-Language", "en-US,en;q=0.9")
            .get()
            .build()

        return runCatching {
            directClient.newCall(req).execute().use { response ->
                if (response.code == 401 || response.code == 403 || response.code == 419) {
                    throw SessionRejectedException("PANaHON session rejected HTTP ${response.code}")
                }
                if (!response.isSuccessful) {
                    throw IOException("PANaHON forecast HTTP ${response.code}")
                }
                val contentType = response.header("Content-Type").orEmpty()
                val body = response.body.string()
                val trimmed = body.trimStart()
                if (!contentType.contains("json", ignoreCase = true) && !trimmed.startsWith("{")) {
                    throw SessionRejectedException("PANaHON returned non-JSON payload")
                }
                if (trimmed.contains("\"success\":false")) {
                    throw SessionRejectedException("PANaHON returned success=false")
                }
                body
            }
        }
    }

    private fun filterRequestedFeatures(
        converted: WeatherWrapper,
        requestedFeatures: List<SourceFeature>,
    ): WeatherWrapper {
        return WeatherWrapper(
            dailyForecast = if (SourceFeature.FORECAST in requestedFeatures) {
                converted.dailyForecast
            } else {
                null
            },
            hourlyForecast = if (SourceFeature.FORECAST in requestedFeatures) {
                converted.hourlyForecast
            } else {
                null
            },
            current = if (SourceFeature.CURRENT in requestedFeatures) {
                converted.current
            } else {
                null
            },
            minutelyForecast = if (SourceFeature.MINUTELY in requestedFeatures) {
                converted.minutelyForecast
            } else {
                null
            }
        )
    }

    private class SessionRejectedException(message: String) : IOException(message)

    fun getActiveModelId(): String = selectedModel.ifBlank { DEFAULT_MODEL }

    fun getActiveModelDisplayName(): String {
        return when (getActiveModelId()) {
            MODEL_ECMWF -> "PAGASA PANaHON (ECMWF)"
            else -> name
        }
    }

    // CONFIG
    private val config = SourceConfigStore(context, id)

    private var proxyUrl: String
        get() = config.getString("proxy_url", null)?.trim() ?: ""
        set(value) {
            config.edit().putString("proxy_url", value.trim()).apply()
        }

    private var proxyKey: String
        get() = config.getString("proxy_key", null)?.trim() ?: ""
        set(value) {
            config.edit().putString("proxy_key", value.trim()).apply()
        }

    private var selectedModel: String
        get() = config.getString("model", null)
            ?.takeIf { it in VALID_MODELS }
            ?: DEFAULT_MODEL
        set(value) {
            config.edit().putString("model", value).apply()
        }

    private fun getProxyUrlOrDefault(): String {
        return proxyUrl.ifBlank { BuildConfig.PANAHON_ATMO_PROXY_URL.trim() }
    }

    private fun getProxyKeyOrDefault(): String {
        return proxyKey.ifBlank { BuildConfig.PANAHON_ATMO_PROXY_KEY.trim() }
    }

    private fun normalizeBaseUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (!trimmed.startsWith("https://")) return null
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    fun isDirectAtmoFeed(): Boolean = normalizeBaseUrl(getProxyUrlOrDefault()) == null

    override val isConfigured: Boolean
        get() = true

    override val isRestricted: Boolean
        get() = false

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            ListPreference(
                titleId = R.string.personal_panahon_model,
                valueArrayId = R.array.personal_panahon_model_values,
                nameArrayId = R.array.personal_panahon_model_names,
                selectedKey = selectedModel,
                onValueChanged = { selectedModel = it }
            ),
            EditTextPreference(
                titleId = R.string.personal_panahon_proxy_url,
                summary = { c, content ->
                    content.trim().ifEmpty {
                        c.getString(R.string.personal_panahon_direct_default)
                    }
                },
                content = proxyUrl,
                placeholder = context.getString(R.string.personal_panahon_proxy_url_placeholder),
                regex = HTTPS_URL_REGEX,
                regexError = context.getString(R.string.personal_panahon_proxy_url_invalid),
                keyboardType = KeyboardType.Uri,
                onValueChanged = { proxyUrl = it }
            ),
            EditTextPreference(
                titleId = R.string.personal_panahon_proxy_key,
                summary = { c, content ->
                    if (content.trim().isEmpty()) {
                        c.getString(R.string.personal_source_optional_empty)
                    } else {
                        "••••••••"
                    }
                },
                content = proxyKey,
                onValueChanged = { proxyKey = it }
            )
        )
    }

    companion object {
        private const val PANAHON_ORIGIN = "https://panahon.gov.ph"
        private const val PANAHON_HOME_URL = "https://panahon.gov.ph/"
        private const val PANAHON_FORECAST_URL = "https://panahon.gov.ph/api/v1/tiles/point/forecast"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val SESSION_TTL_MS = 45L * 60L * 1000L
        internal const val FORECAST_CACHE_TTL_MS = 60_000L
        private const val DEFAULT_MODEL = "atmo"
        private const val MODEL_ECMWF = "ecmwf"
        private val VALID_MODELS = setOf(DEFAULT_MODEL, MODEL_ECMWF)
        private val HTTPS_URL_REGEX = Regex("^https://[^\\s]+$")

        internal fun buildForecastCacheKey(
            latitude: Double,
            longitude: Double,
            model: String,
        ): String = String.format(Locale.US, "%.2f_%.2f_%s", latitude, longitude, model)

        /**
         * Coalesces concurrent in-flight fetches for the same [cacheKey] into a single upstream
         * HTTP request and serves subsequent calls within [ttlMs] directly from memory.
         */
        internal fun <V, C> coalesceWithCache(
            cacheKey: String,
            cache: ConcurrentHashMap<String, C>,
            inFlight: ConcurrentHashMap<String, CompletableFuture<V>>,
            ttlMs: Long = FORECAST_CACHE_TTL_MS,
            clockMs: () -> Long = { System.currentTimeMillis() },
            extractValue: (C) -> V,
            extractTimestamp: (C) -> Long,
            wrapValue: (V, Long) -> C,
            fetcher: () -> V,
        ): V {
            val now = clockMs()
            cache[cacheKey]?.let { cached ->
                if (now - extractTimestamp(cached) in 0L until ttlMs) {
                    return extractValue(cached)
                }
            }

            val mine = CompletableFuture<V>()
            val existing = inFlight.putIfAbsent(cacheKey, mine)
            if (existing != null) {
                return try {
                    existing.get()
                } catch (e: ExecutionException) {
                    throw e.cause ?: e
                }
            }

            return try {
                val fresh = fetcher()
                cache[cacheKey] = wrapValue(fresh, clockMs())
                mine.complete(fresh)
                fresh
            } catch (t: Throwable) {
                mine.completeExceptionally(t)
                throw t
            } finally {
                inFlight.remove(cacheKey, mine)
            }
        }

        internal fun isPhilippinesLocation(location: Location): Boolean {
            return location.countryCode.equals("PH", ignoreCase = true) ||
                (location.latitude in 4.0..22.0 && location.longitude in 115.0..128.0)
        }
    }
}
