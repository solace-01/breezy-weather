package org.breezyweather.sources.personal.panahon.json

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

/**
 * Response envelope returned by the PAGASA PANaHON Option B proxy (or normalized Atmo AI endpoint).
 */
@Serializable
data class PanahonAtmoResponse(
    val success: Boolean? = null,
    val model: String? = null,
    val init: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    val hourly: List<PanahonAtmoHourly>? = null,
    val data: List<PanahonAtmoHourly>? = null,
)

/**
 * Hourly forecast item supporting both the normalized proxy schema and raw PANaHON `beta.*.js` keys.
 */
@Serializable
data class PanahonAtmoHourly(
    @JsonNames("time", "timestamp", "datetime")
    val timeIso: String? = null,
    @JsonNames("temp", "temperature")
    val tempC: Double? = null,
    @JsonNames("dewPoint")
    val dewPointC: Double? = null,
    val dpt: Double? = null,
    @JsonNames("rh", "humidity")
    val rhPct: Double? = null,
    @JsonNames("rain", "precipitation")
    val rainMm: Double? = null,
    @JsonNames("rainPct", "pop", "rainProbability")
    val rainProbPct: Double? = null,
    @JsonNames("windSpeed")
    val windSpeedMs: Double? = null,
    @JsonNames("windDirection", "windDeg")
    val windDirDeg: Double? = null,
    val ugrd: Double? = null,
    val vgrd: Double? = null,
    val icon: String? = null,
    @JsonNames("condition", "weatherText", "description")
    val conditionText: String? = null,
)
