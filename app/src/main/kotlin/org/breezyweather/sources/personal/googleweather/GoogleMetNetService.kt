package org.breezyweather.sources.personal.googleweather

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.reactivex.rxjava3.core.Observable
import org.breezyweather.R
import org.breezyweather.common.extensions.code
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.sources.personal.googleweather.json.GoogleHourlyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import retrofit2.HttpException
import retrofit2.Retrofit
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Named

/**
 * Dedicated Google MetNet Global source (`google_metnet`) for Precipitation Nowcast (minutely)
 * and 0–12h short-range precipitation comparison in Compare Models. Shares the saved Google Maps
 * Weather Demo API key via [GoogleWeatherSharedConfig].
 */
class GoogleMetNetService @Inject constructor(
    private val sharedConfig: GoogleWeatherSharedConfig,
    @Named("JsonClient") client: Retrofit.Builder,
) : HttpSource(), WeatherSource, ConfigurableSource {

    override val id = SOURCE_ID
    override val name = "Google MetNet Global"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://policies.google.com/privacy"

    override val supportedFeatures = mapOf(
        SourceFeature.MINUTELY to "Google MetNet Global (Precipitation Nowcast)"
    )

    override val attributionLinks = mapOf(
        "Google Weather" to "https://developers.google.com/maps/documentation/weather",
        "Get Free Maps Demo Key" to "https://developers.google.com/maps/documentation/weather/get-demo-key"
    )

    override val testingLocations: List<Location> = listOf(
        Location(
            city = "Sto. Tomas",
            latitude = 14.11,
            longitude = 121.14,
            timeZone = TimeZone.getTimeZone("Asia/Manila"),
            countryCode = "PH",
            minutelySource = id
        )
    )

    private val api: GoogleWeatherPersonalApi by lazy {
        client
            .baseUrl(GoogleWeatherSharedConfig.GOOGLE_WEATHER_BASE_URL)
            .build()
            .create(GoogleWeatherPersonalApi::class.java)
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        if (SourceFeature.MINUTELY !in requestedFeatures) {
            return Observable.just(WeatherWrapper())
        }

        val activeKey = sharedConfig.getApiKeyOrDefault()
        if (activeKey.isBlank()) {
            val error = IllegalStateException("Google Weather API key is not configured")
            return Observable.just(
                WeatherWrapper(failedFeatures = mapOf(SourceFeature.MINUTELY to error))
            )
        }

        val languageCode = context.currentLocale.code.ifBlank { "en" }
        return api.getMinutelyForecast(
            apiKey = activeKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode
        ).flatMap { minutelyResp ->
            val converted = GoogleWeatherConverter.convertMinutely(minutelyResp)
            if (converted.isNotEmpty()) {
                Observable.just(WeatherWrapper(minutelyForecast = converted))
            } else {
                fetchShortRangeFallbackMinutely(activeKey, location, languageCode)
            }
        }.onErrorResumeNext { err ->
            val isUnsupportedRegion = err is HttpException && (err.code() == 404 || err.code() == 400)
            if (isUnsupportedRegion) {
                fetchShortRangeFallbackMinutely(activeKey, location, languageCode)
            } else {
                Observable.just(
                    WeatherWrapper(failedFeatures = mapOf(SourceFeature.MINUTELY to err))
                )
            }
        }
    }

    /**
     * Fetches 0–12h short-range precipitation amount and probability for Compare Models.
     */
    fun requestShortRangePrecipitation(
        context: Context,
        location: Location,
    ): Observable<WeatherWrapper> {
        val activeKey = sharedConfig.getApiKeyOrDefault()
        if (activeKey.isBlank()) {
            val error = IllegalStateException("Google Weather API key is not configured")
            return Observable.just(
                WeatherWrapper(failedFeatures = mapOf(SourceFeature.MINUTELY to error))
            )
        }

        val languageCode = context.currentLocale.code.ifBlank { "en" }
        val hourlyObs = api.getHourlyForecast(
            apiKey = activeKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode,
            hours = SHORT_RANGE_HOURS,
            pageSize = SHORT_RANGE_HOURS
        )
        val minutelyObs = api.getMinutelyForecast(
            apiKey = activeKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode
        ).onErrorReturnItem(GoogleMinutelyForecastResponse())

        return Observable.zip(hourlyObs, minutelyObs) { hourlyResp, minutelyResp ->
            val hours = hourlyResp.forecastHours.orEmpty().take(SHORT_RANGE_HOURS)
            val convertedHours = GoogleWeatherConverter.convertHourly(hours)
            val convertedMinutely = GoogleWeatherConverter.convertMinutely(minutelyResp)
                .ifEmpty { GoogleWeatherConverter.convertHourlyToShortRangeMinutely(hours) }
            WeatherWrapper(
                hourlyForecast = convertedHours,
                minutelyForecast = convertedMinutely
            )
        }.onErrorResumeNext { err ->
            Observable.just(
                WeatherWrapper(failedFeatures = mapOf(SourceFeature.MINUTELY to err))
            )
        }
    }

    private fun fetchShortRangeFallbackMinutely(
        apiKey: String,
        location: Location,
        languageCode: String,
    ): Observable<WeatherWrapper> {
        return api.getHourlyForecast(
            apiKey = apiKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode,
            hours = SHORT_RANGE_HOURS,
            pageSize = SHORT_RANGE_HOURS
        ).map { hourlyResp: GoogleHourlyForecastResponse ->
            WeatherWrapper(
                minutelyForecast = GoogleWeatherConverter.convertHourlyToShortRangeMinutely(
                    hourlyResp.forecastHours
                )
            )
        }.onErrorResumeNext { err ->
            val isUnsupportedRegion = err is HttpException && (err.code() == 404 || err.code() == 400)
            if (isUnsupportedRegion) {
                Observable.just(WeatherWrapper(minutelyForecast = emptyList()))
            } else {
                Observable.just(
                    WeatherWrapper(failedFeatures = mapOf(SourceFeature.MINUTELY to err))
                )
            }
        }
    }

    override val isConfigured: Boolean
        get() = sharedConfig.getApiKeyOrDefault().isNotBlank()

    override val isRestricted: Boolean
        get() = !isConfigured

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            sharedConfig.buildApiKeyPreference(
                context = context,
                titleId = R.string.personal_google_metnet_api_key
            )
        )
    }

    companion object {
        const val SOURCE_ID = "google_metnet"
        private const val SHORT_RANGE_HOURS = 12
    }
}
