package org.breezyweather.sources.personal.googleweather

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.OkHttpClient
import org.breezyweather.common.extensions.code
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.sources.personal.ecmwfaifs.EcmwfAifsService
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDailyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleForecastHour
import org.breezyweather.sources.personal.googleweather.json.GooglePublicAlertsResponse
import retrofit2.HttpException
import retrofit2.Retrofit
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named

/**
 * Google WeatherNext source (`google_weathernext`) for Forecast, Current Conditions, and Alerts.
 * Shares the saved Google Maps Weather Demo API key with [GoogleMetNetService] and optionally falls
 * back to keyless ECMWF AIFS (`ecmwf_aifs025_single`) via Open-Meteo when no key is set.
 */
class GoogleWeatherNextService @Inject constructor(
    private val sharedConfig: GoogleWeatherSharedConfig,
    okHttpClient: OkHttpClient,
    @Named("JsonClient") client: Retrofit.Builder,
    private val ecmwfAifsService: EcmwfAifsService,
) : HttpSource(), WeatherSource, ConfigurableSource {

    override val id = SOURCE_ID
    override val name = "Google WeatherNext"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://policies.google.com/privacy"

    override val supportedFeatures = mapOf(
        SourceFeature.FORECAST to "Google WeatherNext + ECMWF AIFS AI",
        SourceFeature.CURRENT to "Google WeatherNext + ECMWF AIFS AI",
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
            alertSource = id
        )
    )

    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val api: GoogleWeatherPersonalApi by lazy {
        client
            .baseUrl(GoogleWeatherSharedConfig.GOOGLE_WEATHER_BASE_URL)
            .client(boundedClient)
            .build()
            .create(GoogleWeatherPersonalApi::class.java)
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        val activeKey = sharedConfig.getApiKeyOrDefault()
        if (activeKey.isBlank()) {
            if (sharedConfig.isAiFallbackEnabled()) {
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
            ).subscribeOn(Schedulers.io()).onErrorResumeNext { err ->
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
            ).subscribeOn(Schedulers.io()).onErrorResumeNext { err ->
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
            ).subscribeOn(Schedulers.io()).onErrorResumeNext { err ->
                failedFeatures[SourceFeature.FORECAST] = err
                Observable.just(GoogleDailyForecastResponse())
            }
        } else {
            Observable.just(GoogleDailyForecastResponse())
        }

        val alertsObs = if (SourceFeature.ALERT in requestedFeatures) {
            api.getPublicAlerts(
                apiKey = activeKey,
                latitude = location.latitude,
                longitude = location.longitude,
                languageCode = languageCode
            ).subscribeOn(Schedulers.io()).onErrorResumeNext { err ->
                val isUnsupportedRegion = err is HttpException && (err.code() == 404 || err.code() == 400)
                if (!isUnsupportedRegion) {
                    failedFeatures[SourceFeature.ALERT] = err
                }
                Observable.just(GooglePublicAlertsResponse())
            }
        } else {
            Observable.just(GooglePublicAlertsResponse())
        }

        return Observable.zip(currentObs, hourlyObs, dailyObs, alertsObs) {
                currentResp,
                hourlyItems,
                dailyResp,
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

            if (!sharedConfig.isAiFallbackEnabled() || (!needsForecastFallback && !needsCurrentFallback)) {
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
                    alertList = if (SourceFeature.ALERT in requestedFeatures) emptyList() else null
                )
            )
        }
        return ecmwfAifsService.requestWeather(context, location, aifsFeatures)
            .map { wrapper ->
                if (SourceFeature.ALERT in requestedFeatures && wrapper.alertList == null) {
                    wrapper.copy(alertList = emptyList())
                } else {
                    wrapper
                }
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

    fun isUsingAifsFallback(): Boolean =
        sharedConfig.getApiKeyOrDefault().isBlank() && sharedConfig.isAiFallbackEnabled()

    override val isConfigured: Boolean
        get() = sharedConfig.getApiKeyOrDefault().isNotBlank() || sharedConfig.isAiFallbackEnabled()

    override val isRestricted: Boolean
        get() = sharedConfig.getApiKeyOrDefault().isBlank() && !sharedConfig.isAiFallbackEnabled()

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            sharedConfig.buildApiKeyPreference(context),
            sharedConfig.buildAiFallbackPreference()
        )
    }

    companion object {
        const val SOURCE_ID = "google_weathernext"
        private const val MAX_HOURLY_HOURS = 72
        private const val HOURLY_PAGE_SIZE = 24
        private const val MAX_HOURLY_PAGES = 3
    }
}
