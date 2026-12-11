package org.breezyweather.sources.personal.openmeteoensemble

import io.reactivex.rxjava3.core.Observable
import org.breezyweather.sources.personal.openmeteoensemble.json.OpenMeteoEnsembleResponse
import retrofit2.http.GET
import retrofit2.http.Query

/**
 * Retrofit API for Open-Meteo Ensemble API (`https://ensemble-api.open-meteo.com/v1/ensemble`).
 */
interface OpenMeteoEnsembleApi {

    @GET("ensemble")
    fun getEnsembleForecast(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double,
        @Query("hourly") hourly: String,
        @Query("models") models: String,
        @Query("forecast_days") forecastDays: Int = 7,
        @Query("wind_speed_unit") windSpeedUnit: String = "ms",
        @Query("timeformat") timeformat: String = "unixtime",
        @Query("timezone") timezone: String = "UTC",
    ): Observable<OpenMeteoEnsembleResponse>
}
