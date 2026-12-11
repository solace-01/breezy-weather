package org.breezyweather.sources.personal.panahon

import android.content.Context
import androidx.compose.ui.text.input.KeyboardType
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import io.reactivex.rxjava3.core.Observable
import okhttp3.OkHttpClient
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.common.preference.EditTextPreference
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.domain.settings.SourceConfigStore
import retrofit2.Converter
import retrofit2.Retrofit
import retrofit2.adapter.rxjava3.RxJava3CallAdapterFactory
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named

/**
 * PAGASA PANaHON (Atmo AI) weather source backed by the Option B Cloudflare Worker proxy.
 */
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
        SourceFeature.CURRENT to "DOST-PAGASA PANaHON (Atmo AI)"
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
            currentSource = id
        )
    )

    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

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
        return location.countryCode.equals("PH", ignoreCase = true) ||
            (location.latitude in 4.0..22.0 && location.longitude in 115.0..128.0)
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val rawProxyUrl = getProxyUrlOrDefault()
        val normalizedUrl = normalizeBaseUrl(rawProxyUrl)
        if (normalizedUrl == null) {
            val error = IllegalStateException("PANaHON proxy URL is not configured")
            return Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { error }
                )
            )
        }

        val api = try {
            getApi(normalizedUrl)
        } catch (t: Throwable) {
            return Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { t }
                )
            )
        }

        val proxyKey = getProxyKeyOrDefault().ifBlank { null }
        val activeModel = selectedModel.ifBlank { DEFAULT_MODEL }

        return api.getForecast(
            lat = location.latitude,
            lon = location.longitude,
            model = activeModel,
            proxyKey = proxyKey
        ).map { response ->
            val converted = PanahonAtmoConverter.convert(
                response = response,
                timeZone = location.timeZone
            )
            WeatherWrapper(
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
                }
            )
        }.onErrorResumeNext { error ->
            Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { error }
                )
            )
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
        get() = config.getString("model", null) ?: DEFAULT_MODEL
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

    override val isConfigured: Boolean
        get() = normalizeBaseUrl(getProxyUrlOrDefault()) != null

    override val isRestricted: Boolean
        get() = false

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            EditTextPreference(
                titleId = R.string.personal_panahon_proxy_url,
                summary = { c, content ->
                    content.trim().ifEmpty {
                        c.getString(R.string.personal_source_not_configured)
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
            ),
            ListPreference(
                titleId = R.string.personal_panahon_model,
                valueArrayId = R.array.personal_panahon_model_values,
                nameArrayId = R.array.personal_panahon_model_names,
                selectedKey = selectedModel,
                onValueChanged = { selectedModel = it }
            )
        )
    }

    companion object {
        private const val DEFAULT_MODEL = "atmo"
        private val HTTPS_URL_REGEX = Regex("^https://[^\\s]+$")
    }
}
