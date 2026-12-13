package org.breezyweather.personal.aqi

import kotlinx.serialization.Serializable

@Serializable
enum class LiveAqiProvider(
    val id: String,
    val displayName: String,
    val shortBadge: String,
) {
    WAQI("waqi", "WAQI / AQICN", "WAQI"),
    OPENAQ("openaq", "OpenAQ v3", "OpenAQ"),
    IQAIR("iqair", "IQAir AirVisual", "IQAir"),
    AIRGRADIENT("airgradient", "AirGradient", "AirGradient"),
    SENSOR_COMMUNITY("sensor_community", "Sensor.Community", "Sensor.Community"),
}

@Serializable
data class LiveAqiStationReading(
    val provider: LiveAqiProvider,
    val stationId: String,
    val stationName: String,
    val latitude: Double,
    val longitude: Double,
    val distanceKm: Double,
    val observedAtEpochMs: Long? = null,
    val breezyAqi: Int,
    val usEpaAqi: Int? = null,
    val dominantPollutant: String? = null,
    val pm25UgM3: Double? = null,
    val pm10UgM3: Double? = null,
    val o3UgM3: Double? = null,
    val no2UgM3: Double? = null,
    val so2UgM3: Double? = null,
    val coMgM3: Double? = null,
) {
    val isSuspectedZeroSensor: Boolean
        get() = (pm25UgM3 != null && pm25UgM3 <= 0.0) &&
            (pm10UgM3 == null || pm10UgM3 <= 0.0) &&
            breezyAqi == 0
}

@Serializable
data class LiveAqiSnapshot(
    val locationKey: String,
    val fetchedAtEpochMs: Long,
    val usedRadiusKm: Int,
    val stations: List<LiveAqiStationReading>,
    val queriedProviders: List<LiveAqiProvider>,
    val failedProviders: List<LiveAqiProvider> = emptyList(),
    val providerErrors: Map<LiveAqiProvider, String> = emptyMap(),
) {
    val nearestStation: LiveAqiStationReading?
        get() = stations.firstOrNull { !it.isSuspectedZeroSensor } ?: stations.firstOrNull()
}
