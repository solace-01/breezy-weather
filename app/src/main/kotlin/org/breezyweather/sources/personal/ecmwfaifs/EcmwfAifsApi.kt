package org.breezyweather.sources.personal.ecmwfaifs

import io.reactivex.rxjava3.core.Observable
import org.breezyweather.sources.personal.ecmwfaifs.json.EcmwfAifsResponse
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Retrofit API for Open-Meteo's keyless ECMWF AIFS (`ecmwf_aifs025_single`) AI weather model.
 */
interface EcmwfAifsApi {

    @GET("v1/forecast")
    fun getForecast(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double,
        @Query("models") models: String = "ecmwf_aifs025_single",
        @Query("hourly") hourly: String,
        @Query("daily") daily: String,
        @Query("current") current: String,
        @Query("wind_speed_unit") windSpeedUnit: String = "ms",
        @Query("timeformat") timeformat: String = "unixtime",
        @Query("timezone") timezone: String = "GMT",
        @Query("forecast_days") forecastDays: Int = 7,
    ): Observable<EcmwfAifsResponse>
}
