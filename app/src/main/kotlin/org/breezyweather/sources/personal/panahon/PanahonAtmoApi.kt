package org.breezyweather.sources.personal.panahon

import io.reactivex.rxjava3.core.Observable
import org.breezyweather.sources.personal.panahon.json.PanahonAtmoResponse
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

/**
 * Retrofit client for the lightweight PAGASA PANaHON (Atmo AI) proxy endpoint.
 */
interface PanahonAtmoApi {

    @GET("panahon/forecast")
    fun getForecast(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("model") model: String,
        @Header("X-Solace-Key") proxyKey: String? = null,
    ): Observable<PanahonAtmoResponse>
}
