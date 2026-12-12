package org.breezyweather.sources.personal.googleweather

import io.reactivex.rxjava3.core.Observable
import org.breezyweather.sources.personal.googleweather.json.GoogleCurrentConditionsResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleDailyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleHourlyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GoogleMinutelyForecastResponse
import org.breezyweather.sources.personal.googleweather.json.GooglePublicAlertsResponse
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Retrofit interface for the Google Maps Platform Weather API v1 (`https://weather.googleapis.com/v1/`).
 */
interface GoogleWeatherPersonalApi {

    @GET("currentConditions:lookup")
    fun getCurrentConditions(
        @Query("key") apiKey: String,
        @Query("location.latitude") latitude: Double,
        @Query("location.longitude") longitude: Double,
        @Query("unitsSystem") unitsSystem: String = "METRIC",
        @Query("languageCode") languageCode: String = "en",
    ): Observable<GoogleCurrentConditionsResponse>

    @GET("forecast/hours:lookup")
    fun getHourlyForecast(
        @Query("key") apiKey: String,
        @Query("location.latitude") latitude: Double,
        @Query("location.longitude") longitude: Double,
        @Query("unitsSystem") unitsSystem: String = "METRIC",
        @Query("languageCode") languageCode: String = "en",
        @Query("hours") hours: Int = 120,
        @Query("pageSize") pageSize: Int = 24,
        @Query("pageToken") pageToken: String? = null,
    ): Observable<GoogleHourlyForecastResponse>

    @GET("forecast/days:lookup")
    fun getDailyForecast(
        @Query("key") apiKey: String,
        @Query("location.latitude") latitude: Double,
        @Query("location.longitude") longitude: Double,
        @Query("unitsSystem") unitsSystem: String = "METRIC",
        @Query("languageCode") languageCode: String = "en",
        @Query("days") days: Int = 10,
        @Query("pageSize") pageSize: Int = 10,
    ): Observable<GoogleDailyForecastResponse>

    @GET("forecast/minutes:lookup")
    fun getMinutelyForecast(
        @Query("key") apiKey: String,
        @Query("location.latitude") latitude: Double,
        @Query("location.longitude") longitude: Double,
        @Query("unitsSystem") unitsSystem: String = "METRIC",
        @Query("languageCode") languageCode: String = "en",
    ): Observable<GoogleMinutelyForecastResponse>

    @GET("publicAlerts:lookup")
    fun getPublicAlerts(
        @Query("key") apiKey: String,
        @Query("location.latitude") latitude: Double,
        @Query("location.longitude") longitude: Double,
        @Query("languageCode") languageCode: String = "en",
        @Query("pageSize") pageSize: Int = 20,
    ): Observable<GooglePublicAlertsResponse>
}
