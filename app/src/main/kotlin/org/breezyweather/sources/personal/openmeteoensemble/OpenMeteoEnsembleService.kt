package org.breezyweather.sources.personal.openmeteoensemble

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.OkHttpClient
import org.breezyweather.R
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.domain.settings.SourceConfigStore
import org.breezyweather.personal.ensemble.EnsembleCacheStore
import org.breezyweather.personal.ensemble.EnsembleSpreadSource
import retrofit2.Retrofit
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named

/**
 * Free, keyless Open-Meteo Ensemble source computing per-hour mean and P10/P25/P50/P75/P90
 * statistics across ensemble members and persisting them to [EnsembleCacheStore].
 */
class OpenMeteoEnsembleService @Inject constructor(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
    @Named("JsonClient") client: Retrofit.Builder,
    private val ensembleCacheStore: EnsembleCacheStore,
) : HttpSource(), WeatherSource, ConfigurableSource, EnsembleSpreadSource {

    constructor(
        context: Context,
        client: Retrofit.Builder,
        ensembleCacheStore: EnsembleCacheStore,
    ) : this(context, OkHttpClient(), client, ensembleCacheStore)

    override val id = "openmeteo_ensemble_personal"
    override val name = "Open-Meteo Ensemble"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://open-meteo.com/en/terms"

    override val supportedFeatures = mapOf(
        SourceFeature.FORECAST to "Open-Meteo Ensemble",
        SourceFeature.CURRENT to "Open-Meteo Ensemble"
    )

    override val attributionLinks = mapOf(
        "Open-Meteo Ensemble" to "https://open-meteo.com/en/docs/ensemble-api"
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
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(18, TimeUnit.SECONDS)
            .build()
    }

    private val api: OpenMeteoEnsembleApi by lazy {
        client
            .baseUrl(OPEN_METEO_ENSEMBLE_BASE_URL)
            .client(boundedClient)
            .build()
            .create(OpenMeteoEnsembleApi::class.java)
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val activeModel = selectedModel.ifBlank { DEFAULT_MODEL }
        val activeStat = selectedHeadlineStat.ifBlank { DEFAULT_HEADLINE_STAT }
        val locationKey = ensembleCacheStore.locationKey(location.latitude, location.longitude)

        return api.getEnsembleForecast(
            latitude = location.latitude,
            longitude = location.longitude,
            hourly = HOURLY_VARIABLES,
            models = activeModel,
            forecastDays = DEFAULT_FORECAST_DAYS
        ).subscribeOn(Schedulers.io()).map { response ->
            val converted = OpenMeteoEnsembleConverter.convert(
                response = response,
                locationKey = locationKey,
                modelId = activeModel,
                headlineStat = activeStat,
                timeZone = location.timeZone
            )
            ensembleCacheStore.put(converted.cacheEntry)

            WeatherWrapper(
                dailyForecast = if (SourceFeature.FORECAST in requestedFeatures) {
                    converted.weatherWrapper.dailyForecast
                } else {
                    null
                },
                hourlyForecast = if (SourceFeature.FORECAST in requestedFeatures) {
                    converted.weatherWrapper.hourlyForecast
                } else {
                    null
                },
                current = if (SourceFeature.CURRENT in requestedFeatures) {
                    converted.weatherWrapper.current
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

    private var selectedModel: String
        get() = config.getString("model", null)
            ?.takeIf { it in VALID_MODELS }
            ?: DEFAULT_MODEL
        set(value) {
            config.edit().putString("model", value).apply()
        }

    private var selectedHeadlineStat: String
        get() = config.getString("headline_stat", null)
            ?.takeIf { it in VALID_HEADLINE_STATS }
            ?: DEFAULT_HEADLINE_STAT
        set(value) {
            config.edit().putString("headline_stat", value).apply()
        }

    override val isConfigured: Boolean
        get() = true

    override val isRestricted: Boolean
        get() = false

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            ListPreference(
                titleId = R.string.personal_openmeteo_ensemble_model,
                valueArrayId = R.array.personal_openmeteo_ensemble_model_values,
                nameArrayId = R.array.personal_openmeteo_ensemble_model_names,
                selectedKey = selectedModel,
                onValueChanged = { selectedModel = it }
            ),
            ListPreference(
                titleId = R.string.personal_openmeteo_ensemble_stat,
                valueArrayId = R.array.personal_openmeteo_ensemble_stat_values,
                nameArrayId = R.array.personal_openmeteo_ensemble_stat_names,
                selectedKey = selectedHeadlineStat,
                onValueChanged = { selectedHeadlineStat = it }
            )
        )
    }

    companion object {
        internal const val OPEN_METEO_ENSEMBLE_BASE_URL = "https://ensemble-api.open-meteo.com/v1/"
        internal const val DEFAULT_MODEL = "ecmwf_ifs025"
        private const val DEFAULT_HEADLINE_STAT = "mean"
        private val VALID_MODELS = setOf("ecmwf_ifs025", "gfs_seamless", "icon_seamless")
        private val VALID_HEADLINE_STATS = setOf("mean", "p50")
        internal const val DEFAULT_FORECAST_DAYS = 7
        internal const val HOURLY_VARIABLES =
            "temperature_2m,precipitation,wind_speed_10m,wind_direction_10m,relative_humidity_2m,pressure_msl,weather_code"
    }
}
