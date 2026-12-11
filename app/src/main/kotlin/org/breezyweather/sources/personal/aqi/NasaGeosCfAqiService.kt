package org.breezyweather.sources.personal.aqi

import android.content.Context
import breezyweather.domain.location.model.Location
import breezyweather.domain.source.SourceContinent
import breezyweather.domain.source.SourceFeature
import breezyweather.domain.weather.wrappers.WeatherWrapper
import dagger.hilt.android.qualifiers.ApplicationContext
import io.reactivex.rxjava3.core.Observable
import okhttp3.OkHttpClient
import okhttp3.Request
import org.breezyweather.common.source.HttpSource
import org.breezyweather.common.source.WeatherSource
import java.io.IOException
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * NASA GMAO GEOS-CF v2 global air quality forecast source (0.25 deg, 120 hourly steps, zero API key).
 */
class NasaGeosCfAqiService @Inject constructor(
    @ApplicationContext context: Context,
    okHttpClient: OkHttpClient,
) : HttpSource(), WeatherSource {

    override val id = "nasa_geos_cf_aqi"
    override val name = "NASA GEOS-CF v2"
    override val continent = SourceContinent.WORLDWIDE
    override val privacyPolicyUrl = "https://www.nasa.gov/privacy/"

    override val supportedFeatures = mapOf(
        SourceFeature.AIR_QUALITY to "NASA GMAO GEOS-CF v2 (Public Domain)"
    )

    override val attributionLinks = mapOf(
        "NASA GMAO GEOS-CF v2" to "https://gmao.gsfc.nasa.gov/weather_prediction/GEOS-CF/"
    )

    override val testingLocations: List<Location> = listOf(
        Location(
            city = "Sto. Tomas",
            latitude = 14.11,
            longitude = 121.14,
            timeZone = TimeZone.getTimeZone("Asia/Manila"),
            countryCode = "PH",
            airQualitySource = id
        )
    )

    private val boundedClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    override fun requestWeather(
        context: Context,
        location: Location,
        requestedFeatures: List<SourceFeature>,
    ): Observable<WeatherWrapper> {
        if (SourceFeature.AIR_QUALITY !in requestedFeatures) {
            return Observable.just(WeatherWrapper())
        }

        val requestUrl = NasaGeosCfAsciiParser.buildAsciiUrl(
            latitude = location.latitude,
            longitude = location.longitude,
            steps = DEFAULT_FORECAST_HOURS
        )

        return Observable.fromCallable {
            val request = Request.Builder()
                .url(requestUrl)
                .header("Accept", "text/plain, */*")
                .get()
                .build()

            boundedClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("NASA GEOS-CF OPeNDAP HTTP ${response.code}")
                }
                val body = response.body.string()
                val airQuality = NasaGeosCfAsciiParser.parse(body)
                if (airQuality.hourlyForecast.isNullOrEmpty()) {
                    throw IOException("NASA GEOS-CF OPeNDAP returned empty air quality forecast")
                }
                WeatherWrapper(airQuality = airQuality)
            }
        }.onErrorResumeNext { error ->
            Observable.just(
                WeatherWrapper(
                    failedFeatures = mapOf(SourceFeature.AIR_QUALITY to error)
                )
            )
        }
    }

    companion object {
        private const val DEFAULT_FORECAST_HOURS = 120
    }
}
