package org.breezyweather.sources.personal.openmeteoensemble.json

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Dynamic JSON response from `https://ensemble-api.open-meteo.com/v1/ensemble`.
 * The `hourly` object holds dynamic `*_member01..NN` arrays whose count varies by model.
 */
@Serializable
data class OpenMeteoEnsembleResponse(
    val latitude: Double? = null,
    val longitude: Double? = null,
    @SerialName("utc_offset_seconds")
    val utcOffsetSeconds: Int? = null,
    val timezone: String? = null,
    val hourly: JsonObject? = null,
)
