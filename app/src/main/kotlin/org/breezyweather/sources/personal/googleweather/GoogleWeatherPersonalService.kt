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
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.domain.settings.SourceConfigStore
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDailyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleForecastHour
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import retrofit2.HttpException
import retrofit2.Retrofit
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Named

/**
 * Google Maps Platform Weather API v1 source (WeatherNext / MetNet).
 * DeepMind Weather Lab is auth-gated (302 -> accounts.google.com), so only the official API is used.
 */
class GoogleWeatherPersonalService @Inject constructor(
    @ApplicationContext context: Context,
    @Named("JsonClient") client: Retrofit.Builder,
) : HttpSource(), WeatherSource, ConfigurableSource {

    override val id = "google_weather_personal"
    override val name = "Google Weather (WeatherNext / MetNet)"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://policies.google.com/privacy"

    override val supportedFeatures = mapOf(
        SourceFeature.FORECAST to "Google Weather (WeatherNext / MetNet)",
        SourceFeature.CURRENT to "Google Weather (WeatherNext / MetNet)",
        SourceFeature.MINUTELY to "Google Weather (MetNet)"
    )

    override val attributionLinks = mapOf(
        "Google Weather" to "https://developers.google.com/maps/documentation/weather"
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
            val error = IllegalStateException("Google Weather API key is not configured")
            return Observable.just(
                WeatherWrapper(
                    failedFeatures = requestedFeatures.associateWith { error }
                )
            )
        }

        val languageCode = context.currentLocale.code.ifBlank { "en" }
        val failedFeatures = mutableMapOf<SourceFeature, Throwable>()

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

        return Observable.zip(currentObs, hourlyObs, dailyObs, minutelyObs) {
                currentResp,
                hourlyItems,
                dailyResp,
                minutelyResp,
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
                failedFeatures = failedFeatures
            )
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

    private fun getApiKeyOrDefault(): String {
        return apikey.ifBlank { BuildConfig.GOOGLE_WEATHER_PERSONAL_KEY.trim() }
    }

    override val isConfigured: Boolean
        get() = getApiKeyOrDefault().isNotBlank()

    override val isRestricted: Boolean
        get() = apikey.isBlank()

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            EditTextPreference(
                titleId = R.string.personal_google_weather_api_key,
                summary = { c, content ->
                    if (content.trim().isEmpty()) {
                        c.getString(R.string.personal_source_not_configured)
                    } else {
                        "••••••••"
                    }
                },
                content = apikey,
                onValueChanged = { apikey = it }
            )
        )
    }

    companion object {
        private const val GOOGLE_WEATHER_BASE_URL = "https://weather.googleapis.com/v1/"
        private const val MAX_HOURLY_HOURS = 120
        private const val HOURLY_PAGE_SIZE = 24
        private const val MAX_HOURLY_PAGES = 5
    }
}
