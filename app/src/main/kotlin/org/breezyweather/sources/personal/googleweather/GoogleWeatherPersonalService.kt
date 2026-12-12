package org.breezyweather.sources.personal.googleweather

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import io.reactivex.rxjava3.core.Observable
import org.breezyweather.BuildConfig
import org.breezyweather.R
import org.breezyweather.common.extensions.code
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.preference.EditTextPreference
import org.breezyweather.common.preference.ListPreference
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.domain.settings.SourceConfigStore
import org.breezyweather.sources.personal.ecmwfaifs.EcmwfAifsService
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDailyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleForecastHour
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GooglePublicAlertsResponse
import retrofit2.HttpException
import retrofit2.Retrofit
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named

/**
 * Google Maps Platform Weather API v1 source (WeatherNext / MetNet).
 * DeepMind Weather Lab is auth-gated (302 -> accounts.google.com), so we pair the official
 * Maps Weather API (supports free no-card Maps Demo Keys) with an optional keyless ECMWF AIFS
 * (`ecmwf_aifs025_single`) backup via Open-Meteo.
 */
class GoogleWeatherPersonalService @Inject constructor(
    @ApplicationContext context: Context,
    @Named("JsonClient") client: Retrofit.Builder,
    private val ecmwfAifsService: EcmwfAifsService,
) : HttpSource(), WeatherSource, ConfigurableSource {

    override val id = "google_weather_personal"
    override val name = "Google Weather (WeatherNext / MetNet)"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://policies.google.com/privacy"

    override val supportedFeatures = mapOf(
        SourceFeature.FORECAST to "Google Weather (WeatherNext / MetNet) + ECMWF AIFS AI",
        SourceFeature.CURRENT to "Google Weather (WeatherNext / MetNet) + ECMWF AIFS AI",
        SourceFeature.MINUTELY to "Google Weather (MetNet)",
        SourceFeature.ALERT to "Google Weather (Public Alerts)"
    )

    override val attributionLinks = mapOf(
        "Google Weather" to "https://developers.google.com/maps/documentation/weather",
        "Get Free Maps Demo Key" to "https://developers.google.com/maps/documentation/weather/get-demo-key",
        "ECMWF AIFS (Open-Meteo)" to "https://open-meteo.com/en/docs/ecmwf-api"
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
            minutelySource = id,
            alertSource = id
        )
    )

    private val api: GoogleWeatherPersonalApi by lazy {
        client
            .baseUrl(GOOGLE_WEATHER_BASE_URL)
            .build()
            .create(GoogleWeatherPersonalApi::class.java)
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val activeKey = getApiKeyOrDefault()
        if (activeKey.isBlank()) {
            if (isAiFallbackEnabled()) {
                return requestEcmwfAifsFallback(context, location, requestedFeatures)
            }
            val error = IllegalStateException("Google Weather API key is not configured")
            return Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { error }
                )
            )
        }

        val languageCode = context.currentLocale.code.ifBlank { "en" }
        val failedFeatures = ConcurrentHashMap<SourceFeature, Throwable>()

        val currentObs = if (SourceFeature.CURRENT in requestedFeatures) {
            api.getCurrentConditions(
                apiKey = activeKey,
                latitude = location.latitude,
                longitude = location.longitude,
                languageCode = languageCode
            ).onErrorResumeNext { err ->
                failedFeatures[SourceFeature.CURRENT] = err
                Observable.just(GoogleCurrentConditionsResponse())
            }
        } else {
            Observable.just(GoogleCurrentConditionsResponse())
        }

        val hourlyObs = if (SourceFeature.FORECAST in requestedFeatures) {
            fetchHourlyPages(
                apiKey = activeKey,
                latitude = location.latitude,
                longitude = location.longitude,
                languageCode = languageCode
            ).onErrorResumeNext { err ->
                failedFeatures[SourceFeature.FORECAST] = err
                Observable.just(emptyList())
            }
        } else {
            Observable.just(emptyList())
        }

        val dailyObs = if (SourceFeature.FORECAST in requestedFeatures) {
            api.getDailyForecast(
                apiKey = activeKey,
                latitude = location.latitude,
                longitude = location.longitude,
                languageCode = languageCode,
                days = 10,
                pageSize = 10
            ).onErrorResumeNext { err ->
                failedFeatures[SourceFeature.FORECAST] = err
                Observable.just(GoogleDailyForecastResponse())
            }
        } else {
            Observable.just(GoogleDailyForecastResponse())
        }

        val minutelyObs = if (SourceFeature.MINUTELY in requestedFeatures) {
            api.getMinutelyForecast(
                apiKey = activeKey,
                latitude = location.latitude,
                longitude = location.longitude,
                languageCode = languageCode
            ).onErrorResumeNext { err ->
                // Minute nowcast is unavailable outside supported regions (e.g. PH returns 404/400).
                val isUnsupportedRegion = err is HttpException && (err.code() == 404 || err.code() == 400)
                if (!isUnsupportedRegion) {
                    failedFeatures[SourceFeature.MINUTELY] = err
                }
                Observable.just(GoogleMinutelyForecastResponse())
            }
        } else {
            Observable.just(GoogleMinutelyForecastResponse())
        }

        val alertsObs = if (SourceFeature.ALERT in requestedFeatures) {
            api.getPublicAlerts(
                apiKey = activeKey,
                latitude = location.latitude,
                longitude = location.longitude,
                languageCode = languageCode
            ).onErrorResumeNext { err ->
                val isUnsupportedRegion = err is HttpException && (err.code() == 404 || err.code() == 400)
                if (!isUnsupportedRegion) {
                    failedFeatures[SourceFeature.ALERT] = err
                }
                Observable.just(GooglePublicAlertsResponse())
            }
        } else {
            Observable.just(GooglePublicAlertsResponse())
        }

        return Observable.zip(currentObs, hourlyObs, dailyObs, minutelyObs, alertsObs) {
                currentResp,
                hourlyItems,
                dailyResp,
                minutelyResp,
                alertsResp,
            ->
            WeatherWrapper(
                dailyForecast = if (SourceFeature.FORECAST in requestedFeatures) {
                    GoogleWeatherConverter.convertDaily(dailyResp.forecastDays, location.timeZone)
                } else {
                    null
                },
                hourlyForecast = if (SourceFeature.FORECAST in requestedFeatures) {
                    GoogleWeatherConverter.convertHourly(hourlyItems)
                } else {
                    null
                },
                current = if (SourceFeature.CURRENT in requestedFeatures) {
                    GoogleWeatherConverter.convertCurrent(currentResp)
                } else {
                    null
                },
                minutelyForecast = if (SourceFeature.MINUTELY in requestedFeatures) {
                    GoogleWeatherConverter.convertMinutely(minutelyResp)
                } else {
                    null
                },
                alertList = if (SourceFeature.ALERT in requestedFeatures) {
                    GoogleWeatherConverter.convertAlerts(alertsResp)
                } else {
                    null
                },
                failedFeatures = failedFeatures.toMap()
            )
        }.flatMap { googleWrapper ->
            val googleFailed = googleWrapper.failedFeatures.orEmpty()
            val needsForecastFallback = SourceFeature.FORECAST in requestedFeatures &&
                (SourceFeature.FORECAST in googleFailed ||
                    googleWrapper.hourlyForecast.isNullOrEmpty())
            val needsCurrentFallback = SourceFeature.CURRENT in requestedFeatures &&
                (SourceFeature.CURRENT in googleFailed ||
                    googleWrapper.current == null)

            if (!isAiFallbackEnabled() || (!needsForecastFallback && !needsCurrentFallback)) {
                Observable.just(googleWrapper)
            } else {
                val fallbackFeatures = buildList {
                    if (needsForecastFallback) add(SourceFeature.FORECAST)
                    if (needsCurrentFallback) add(SourceFeature.CURRENT)
                }
                ecmwfAifsService.requestWeather(context, location, fallbackFeatures)
                    .map { aifsWrapper ->
                        val mergedFailed = googleFailed.toMutableMap()
                        if (needsForecastFallback && !aifsWrapper.hourlyForecast.isNullOrEmpty()) {
                            mergedFailed.remove(SourceFeature.FORECAST)
                        }
                        if (needsCurrentFallback && aifsWrapper.current != null) {
                            mergedFailed.remove(SourceFeature.CURRENT)
                        }
                        googleWrapper.copy(
                            dailyForecast = if (needsForecastFallback && !aifsWrapper.dailyForecast.isNullOrEmpty()) {
                                aifsWrapper.dailyForecast
                            } else {
                                googleWrapper.dailyForecast
                            },
                            hourlyForecast = if (needsForecastFallback && !aifsWrapper.hourlyForecast.isNullOrEmpty()) {
                                aifsWrapper.hourlyForecast
                            } else {
                                googleWrapper.hourlyForecast
                            },
                            current = if (needsCurrentFallback && aifsWrapper.current != null) {
                                aifsWrapper.current
                            } else {
                                googleWrapper.current
                            },
                            failedFeatures = mergedFailed
                        )
                    }
            }
        }
    }

    private fun requestEcmwfAifsFallback(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val aifsFeatures = requestedFeatures.filter {
            it == SourceFeature.FORECAST || it == SourceFeature.CURRENT
        }
        if (aifsFeatures.isEmpty()) {
            return Observable.just(
                WeatherWrapper(
                    minutelyForecast = if (SourceFeature.MINUTELY in requestedFeatures) emptyList() else null,
                    alertList = if (SourceFeature.ALERT in requestedFeatures) emptyList() else null
                )
            )
        }
        return ecmwfAifsService.requestWeather(context, location, aifsFeatures)
            .map { wrapper ->
                var updated = wrapper
                if (SourceFeature.MINUTELY in requestedFeatures && updated.minutelyForecast == null) {
                    updated = updated.copy(minutelyForecast = emptyList())
                }
                if (SourceFeature.ALERT in requestedFeatures && updated.alertList == null) {
                    updated = updated.copy(alertList = emptyList())
                }
                updated
            }
    }

    private fun fetchHourlyPages(
        apiKey: String,
        latitude: Double,
        longitude: Double,
        languageCode: String,
        pageToken: String? = null,
        remainingPages: Int = MAX_HOURLY_PAGES,
        accumulated: List<GoogleForecastHour> = emptyList(),
    ): Observable<List<GoogleForecastHour>> {
        return api.getHourlyForecast(
            apiKey = apiKey,
            latitude = latitude,
            longitude = longitude,
            languageCode = languageCode,
            hours = MAX_HOURLY_HOURS,
            pageSize = HOURLY_PAGE_SIZE,
            pageToken = pageToken
        ).flatMap { resp ->
            val combined = accumulated + resp.forecastHours.orEmpty()
            val nextToken = resp.nextPageToken
            if (nextToken.isNullOrBlank() || remainingPages <= 1) {
                Observable.just(combined)
            } else {
                fetchHourlyPages(
                    apiKey = apiKey,
                    latitude = latitude,
                    longitude = longitude,
                    languageCode = languageCode,
                    pageToken = nextToken,
                    remainingPages = remainingPages - 1,
                    accumulated = combined
                ).onErrorReturnItem(combined)
            }
        }
    }

    // CONFIG
    private val config = SourceConfigStore(context, id)

    private var apikey: String
        get() = config.getString("apikey", null)?.trim() ?: ""
        set(value) {
            config.edit().putString("apikey", value.trim()).apply()
        }

    private var aiFallbackMode: String
        get() = config.getString(KEY_AI_FALLBACK, null) ?: FALLBACK_ECMWF_AIFS
        set(value) {
            config.edit().putString(KEY_AI_FALLBACK, value).apply()
        }

    private fun isAiFallbackEnabled(): Boolean = aiFallbackMode != FALLBACK_DISABLED

    private fun getApiKeyOrDefault(): String {
        return apikey.ifBlank { BuildConfig.GOOGLE_WEATHER_PERSONAL_KEY.trim() }
    }

    override val isConfigured: Boolean
        get() = getApiKeyOrDefault().isNotBlank() || isAiFallbackEnabled()

    override val isRestricted: Boolean
        get() = getApiKeyOrDefault().isBlank() && !isAiFallbackEnabled()

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            EditTextPreference(
                titleId = R.string.personal_google_weather_api_key,
                summary = { c, content ->
                    if (content.trim().isEmpty()) {
                        c.getString(R.string.personal_google_weather_demo_key_summary)
                    } else {
                        "••••••••"
                    }
                },
                content = apikey,
                placeholder = context.getString(R.string.personal_google_weather_demo_key_placeholder),
                onValueChanged = { apikey = it }
            ),
            ListPreference(
                titleId = R.string.personal_google_weather_ai_backup,
                valueArrayId = R.array.personal_google_weather_ai_backup_values,
                nameArrayId = R.array.personal_google_weather_ai_backup_names,
                selectedKey = aiFallbackMode,
                onValueChanged = { aiFallbackMode = it }
            )
        )
    }

    companion object {
        private const val GOOGLE_WEATHER_BASE_URL = "https://weather.googleapis.com/v1/"
        private const val KEY_AI_FALLBACK = "ai_fallback_mode"
        private const val FALLBACK_ECMWF_AIFS = "ecmwf_aifs"
        private const val FALLBACK_DISABLED = "disabled"
        private const val MAX_HOURLY_HOURS = 120
        private const val HOURLY_PAGE_SIZE = 24
        private const val MAX_HOURLY_PAGES = 5
    }
}
