package org.breezyweather.sources.personal.ecmwfaifs

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.schedulers.Schedulers
import okhttp3.OkHttpClient
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import retrofit2.Retrofit
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named

/**
 * 100% free, zero-API-key ECMWF AIFS (`ecmwf_aifs025_single`) AI weather model source via Open-Meteo.
 * Also serves as the built-in keyless AI backup when Google Weather has no API key or hits quota limits.
 */
class EcmwfAifsService @Inject constructor(
    okHttpClient: OkHttpClient,
    @Named("JsonClient") client: Retrofit.Builder,
) : HttpSource(), WeatherSource {

    override val id = "ecmwf_aifs_personal"
    override val name = "ECMWF AIFS AI (Open-Meteo)"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://open-meteo.com/en/terms"

    override val supportedFeatures = mapOf(
        SourceFeature.FORECAST to "ECMWF AIFS AI via Open-Meteo (CC BY 4.0)",
        SourceFeature.CURRENT to "ECMWF AIFS AI via Open-Meteo (CC BY 4.0)"
    )

    override val attributionLinks = mapOf(
        "Open-Meteo ECMWF AIFS" to "https://open-meteo.com/en/docs/ecmwf-api"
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
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private val api: EcmwfAifsApi by lazy {
        client
            .baseUrl(OPEN_METEO_FORECAST_URL)
            .client(boundedClient)
            .build()
            .create(EcmwfAifsApi::class.java)
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        return api.getForecast(
            latitude = location.latitude,
            longitude = location.longitude,
            hourly = if (SourceFeature.FORECAST in requestedFeatures) HOURLY_VARIABLES else "",
            daily = if (SourceFeature.FORECAST in requestedFeatures) DAILY_VARIABLES else "",
            current = if (SourceFeature.CURRENT in requestedFeatures) CURRENT_VARIABLES else ""
        ).subscribeOn(Schedulers.io()).map { response ->
            val converted = EcmwfAifsConverter.convert(response, location.timeZone)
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

    companion object {
        private const val OPEN_METEO_FORECAST_URL = "https://api.open-meteo.com/"
        private const val HOURLY_VARIABLES =
            "temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m," +
                "precipitation,precipitation_probability,weather_code,wind_speed_10m," +
                "wind_direction_10m,cloud_cover,pressure_msl,is_day"
        private const val DAILY_VARIABLES =
            "weather_code,temperature_2m_max,temperature_2m_min," +
                "apparent_temperature_max,apparent_temperature_min,precipitation_sum"
        private const val CURRENT_VARIABLES =
            "temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m," +
                "weather_code,wind_speed_10m,wind_direction_10m,cloud_cover,pressure_msl"
    }
}
