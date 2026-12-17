package org.breezyweather.sources.personal.googleweather

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.model.Minutely
import breezyweather.domain.weather.model.Precipitation
import breezyweather.domain.weather.model.PrecipitationProbability
import breezyweather.domain.weather.wrappers.HourlyWrapper
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.breezyweather.R
import org.breezyweather.common.extensions.code
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.preference.Preference
import org.breezyweather.common.source.ConfigurableSource
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import org.breezyweather.personal.settings.PersonalActionPreference
import org.breezyweather.personal.settings.openExternalUrl
import org.breezyweather.sources.personal.googleweather.json.GoogleHourlyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import retrofit2.HttpException
import retrofit2.Retrofit
import java.io.IOException
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named

/**
 * Dedicated Google MetNet Global source (`google_metnet`) for 0–12h Precipitation Nowcasting
 * (`MINUTELY`, rain only — not a full temperature/7-day forecast) and 0–12h precipitation
 * comparison in Compare Models.
 *
 * Works out-of-the-box with zero configuration: when no optional Google Maps Weather Demo API key
 * is set, automatically uses keyless Open-Meteo 15-minute precipitation nowcasting.
 */
class GoogleMetNetService @Inject constructor(
    private val sharedConfig: GoogleWeatherSharedConfig,
    okHttpClient: OkHttpClient,
    @Named("JsonClient") client: Retrofit.Builder,
) : HttpSource(), WeatherSource, ConfigurableSource {

    override val id = SOURCE_ID
    override val name = "Google MetNet Global (0–12h Rain)"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://policies.google.com/privacy"

    override val supportedFeatures = mapOf(
        SourceFeature.MINUTELY to
            "0–12h precipitation nowcast (rain only, not full 7-day forecast; keyless Open-Meteo 15m fallback when no Google key)"
    )

    override val attributionLinks = mapOf(
        "Google Weather" to "https://developers.google.com/maps/documentation/weather",
        "Get Free Maps Demo Key" to DEMO_KEY_URL,
        "Open-Meteo 15m Nowcast" to "https://open-meteo.com/en/docs"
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

    fun isUsingKeylessFallback(): Boolean = sharedConfig.getApiKeyOrDefault().isBlank()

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
            return requestOpenMeteoNowcast(location, includeHourly = false)
        }

        val languageCode = context.currentLocale.code.ifBlank { "en" }
        return api.getMinutelyForecast(
            apiKey = activeKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode
        ).subscribeOn(Schedulers.io()).flatMap { minutelyResp ->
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
                requestOpenMeteoNowcast(location, includeHourly = false)
            }
        }
    }

    /**
     * Fetches 0–12h short-range precipitation amount and probability for Compare Models.
     * Uses keyless Open-Meteo 15m/hourly precipitation nowcasting when no Google key is entered.
     */
    fun requestShortRangePrecipitation(
        context: Context,
        location: Location,
    ): Observable<WeatherWrapper> {
        val activeKey = sharedConfig.getApiKeyOrDefault()
        if (activeKey.isBlank()) {
            return requestOpenMeteoNowcast(location, includeHourly = true)
        }

        val languageCode = context.currentLocale.code.ifBlank { "en" }
        val hourlyObs = api.getHourlyForecast(
            apiKey = activeKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode,
            hours = SHORT_RANGE_HOURS,
            pageSize = SHORT_RANGE_HOURS
        ).subscribeOn(Schedulers.io())
        val minutelyObs = api.getMinutelyForecast(
            apiKey = activeKey,
            latitude = location.latitude,
            longitude = location.longitude,
            languageCode = languageCode
        ).subscribeOn(Schedulers.io()).onErrorReturnItem(GoogleMinutelyForecastResponse())

        return Observable.zip(hourlyObs, minutelyObs) { hourlyResp, minutelyResp ->
            val hours = hourlyResp.forecastHours.orEmpty().take(SHORT_RANGE_HOURS)
            val convertedHours = GoogleWeatherConverter.convertHourly(hours)
            val convertedMinutely = GoogleWeatherConverter.convertMinutely(minutelyResp)
                .ifEmpty { GoogleWeatherConverter.convertHourlyToShortRangeMinutely(hours) }
            WeatherWrapper(
                hourlyForecast = convertedHours,
                minutelyForecast = convertedMinutely
            )
        }.onErrorResumeNext { _ ->
            requestOpenMeteoNowcast(location, includeHourly = true)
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
        ).subscribeOn(Schedulers.io()).map { hourlyResp: GoogleHourlyForecastResponse ->
            val converted = GoogleWeatherConverter.convertHourlyToShortRangeMinutely(
                hourlyResp.forecastHours
            )
            WeatherWrapper(minutelyForecast = converted)
        }.flatMap { wrapper ->
            if (wrapper.minutelyForecast.isNullOrEmpty()) {
                requestOpenMeteoNowcast(location, includeHourly = false)
            } else {
                Observable.just(wrapper)
            }
        }.onErrorResumeNext { _ ->
            requestOpenMeteoNowcast(location, includeHourly = false)
        }
    }

    internal fun requestOpenMeteoNowcast(
        location: Location,
        includeHourly: Boolean,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Observable<WeatherWrapper> {
        return Observable.fromCallable {
            val url = buildOpenMeteoNowcastUrl(location.latitude, location.longitude, includeHourly)
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build()
            boundedClient.newCall(req).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Open-Meteo 15m nowcast HTTP ${response.code}")
                }
                val body = response.body.string()
                val parsed = parseOpenMeteoNowcastJson(body, nowEpochMs)
                if (includeHourly) {
                    parsed
                } else {
                    WeatherWrapper(minutelyForecast = parsed.minutelyForecast)
                }
            }
        }.subscribeOn(Schedulers.io()).onErrorResumeNext { err ->
            Observable.just(
                WeatherWrapper(failedFeatures = mapOf(SourceFeature.MINUTELY to err))
            )
        }
    }

    override val isConfigured: Boolean = true

    override val isRestricted: Boolean = false

    override fun getPreferences(context: Context): List<Preference> {
        return listOf(
            sharedConfig.buildApiKeyPreference(
                context = context,
                titleId = R.string.personal_google_metnet_api_key,
                emptySummaryId = R.string.personal_google_metnet_api_key_summary
            ),
            PersonalActionPreference(
                titleId = R.string.personal_google_metnet_get_demo_key_title,
                summaryId = R.string.personal_google_metnet_get_demo_key_summary,
                onClick = { openExternalUrl(context, DEMO_KEY_URL) }
            )
        )
    }

    @Serializable
    internal data class OpenMeteoNowcastResponse(
        @SerialName("minutely_15") val minutely15: OpenMeteoMinutely15? = null,
        val hourly: OpenMeteoNowcastHourly? = null,
    )

    @Serializable
    internal data class OpenMeteoMinutely15(
        val time: List<Long>? = null,
        val precipitation: List<Double?>? = null,
    )

    @Serializable
    internal data class OpenMeteoNowcastHourly(
        val time: List<Long>? = null,
        val precipitation: List<Double?>? = null,
        @SerialName("precipitation_probability") val precipitationProbability: List<Double?>? = null,
    )

    companion object {
        const val SOURCE_ID = "google_metnet"
        private const val SHORT_RANGE_HOURS = 12
        private const val DEMO_KEY_URL =
            "https://developers.google.com/maps/documentation/weather/get-demo-key"

        private val nowcastJson = Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            isLenient = true
        }

        internal fun buildOpenMeteoNowcastUrl(
            latitude: Double,
            longitude: Double,
            includeHourly: Boolean,
        ): String {
            return buildString {
                append("https://api.open-meteo.com/v1/forecast")
                append("?latitude=").append(String.format(Locale.US, "%.4f", latitude))
                append("&longitude=").append(String.format(Locale.US, "%.4f", longitude))
                append("&minutely_15=precipitation")
                if (includeHourly) {
                    append("&hourly=precipitation,precipitation_probability")
                }
                append("&timeformat=unixtime&timezone=GMT&forecast_hours=12&forecast_minutely_15=48")
            }
        }

        internal fun parseOpenMeteoNowcastJson(
            rawJson: String,
            nowEpochMs: Long = System.currentTimeMillis(),
        ): WeatherWrapper {
            val resp = nowcastJson.decodeFromString(OpenMeteoNowcastResponse.serializer(), rawJson)

            val minutelyList = buildList {
                val times = resp.minutely15?.time.orEmpty()
                val precips = resp.minutely15?.precipitation.orEmpty()
                if (times.isNotEmpty()) {
                    val windowStartMs = nowEpochMs - 15L * 60_000L
                    val startIdx = times.indexOfFirst { it * 1000L >= windowStartMs }
                        .let { if (it >= 0) it else 0 }
                    val endExclusive = minOf(startIdx + 8, times.size)
                    for (i in startIdx until endExclusive) {
                        val mm15 = precips.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
                        add(
                            Minutely(
                                date = Date(times[i] * 1000L),
                                minuteInterval = 15,
                                precipitationIntensity = mm15?.times(4.0)?.millimeters
                            )
                        )
                    }
                }
            }

            val hourlyList = buildList {
                val times = resp.hourly?.time.orEmpty()
                val precips = resp.hourly?.precipitation.orEmpty()
                val probs = resp.hourly?.precipitationProbability.orEmpty()
                val limit = minOf(times.size, SHORT_RANGE_HOURS)
                for (i in 0 until limit) {
                    val rainMm = precips.getOrNull(i)?.takeIf { it.isFinite() && it >= 0.0 }
                    val probPct = probs.getOrNull(i)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0)
                    add(
                        HourlyWrapper(
                            date = Date(times[i] * 1000L),
                            precipitation = rainMm?.let {
                                Precipitation(total = it.millimeters, rain = it.millimeters)
                            },
                            precipitationProbability = probPct?.let {
                                PrecipitationProbability(total = it.percent)
                            }
                        )
                    )
                }
            }

            return WeatherWrapper(
                hourlyForecast = hourlyList.ifEmpty { null },
                minutelyForecast = minutelyList
            )
        }
    }
}
