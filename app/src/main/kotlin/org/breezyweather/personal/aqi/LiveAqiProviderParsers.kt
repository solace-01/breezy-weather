package org.breezyweather.personal.aqi

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import org.breezyweather.common.utils.ISO8601Utils
import kotlin.math.abs

/**
 * Pure-Kotlin JSON parsers for AirGradient, Sensor.Community, WAQI/AQICN, OpenAQ v3, and IQAir AirVisual.
 */
object LiveAqiProviderParsers {

    private const val MOLAR_VOLUME_25C = 24.45
    private const val MW_O3 = 48.0
    private const val MW_NO2 = 46.01
    private const val MW_SO2 = 64.06
    private const val MW_CO = 28.01

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        isLenient = true
    }

    // --- Sensor.Community ---

    @Serializable
    data class SensorCommunityEntry(
        val id: Long? = null,
        val timestamp: String? = null,
        val location: SensorCommunityLocation? = null,
        val sensordatavalues: List<SensorCommunityValue>? = null,
    )

    @Serializable
    data class SensorCommunityLocation(
        val id: Long? = null,
        val latitude: String? = null,
        val longitude: String? = null,
        val country: String? = null,
        val indoor: Int? = null,
    )

    @Serializable
    data class SensorCommunityValue(
        @SerialName("value_type") val valueType: String? = null,
        val value: String? = null,
    )

    fun parseSensorCommunity(
        jsonBody: String,
        targetLat: Double,
        targetLon: Double,
    ): List<LiveAqiStationReading> {
        val entries = runCatching {
            json.decodeFromString<List<SensorCommunityEntry>>(jsonBody)
        }.getOrElse { return emptyList() }

        if (entries.isEmpty()) return emptyList()

        data class Acc(
            val stationId: String,
            val lat: Double,
            val lon: Double,
            val country: String?,
            var latestTs: Long?,
            val pm25Values: MutableList<Double> = mutableListOf(),
            val pm10Values: MutableList<Double> = mutableListOf(),
        )

        val grouped = linkedMapOf<String, Acc>()
        for (entry in entries) {
            if (entry.location?.indoor == 1) continue
            val lat = entry.location?.latitude?.toDoubleOrNull() ?: continue
            val lon = entry.location.longitude?.toDoubleOrNull() ?: continue
            val locId = entry.location.id?.toString()
                ?: String.format(java.util.Locale.US, "%.4f_%.4f", lat, lon)
            val tsMs = parseTimestampMs(entry.timestamp)

            val acc = grouped.getOrPut(locId) {
                Acc(
                    stationId = locId,
                    lat = lat,
                    lon = lon,
                    country = entry.location.country,
                    latestTs = tsMs
                )
            }
            if (tsMs != null && (acc.latestTs == null || tsMs > acc.latestTs!!)) {
                acc.latestTs = tsMs
            }

            entry.sensordatavalues.orEmpty().forEach { sv ->
                val v = sv.value?.toDoubleOrNull() ?: return@forEach
                if (!v.isFinite() || v < 0.0 || v > 2000.0) return@forEach
                when (sv.valueType?.uppercase()) {
                    "P2" -> acc.pm25Values.add(v)
                    "P1" -> acc.pm10Values.add(v)
                }
            }
        }

        return grouped.values.mapNotNull { acc ->
            val pm25 = acc.pm25Values.takeIf { it.isNotEmpty() }?.average()
            val pm10 = acc.pm10Values.takeIf { it.isNotEmpty() }?.average()
            val breezyAqi = AqiGeoAndScaleUtils.computeBreezyAqi(
                pm25UgM3 = pm25,
                pm10UgM3 = pm10
            ) ?: return@mapNotNull null

            val stationLabel = buildString {
                append("Sensor #")
                append(acc.stationId)
                if (!acc.country.isNullOrBlank()) {
                    append(" (")
                    append(acc.country)
                    append(")")
                }
            }

            LiveAqiStationReading(
                provider = LiveAqiProvider.SENSOR_COMMUNITY,
                stationId = acc.stationId,
                stationName = stationLabel,
                latitude = acc.lat,
                longitude = acc.lon,
                distanceKm = AqiGeoAndScaleUtils.haversineKm(targetLat, targetLon, acc.lat, acc.lon),
                observedAtEpochMs = acc.latestTs,
                breezyAqi = breezyAqi,
                dominantPollutant = if (pm25 != null) "PM2.5" else "PM10",
                pm25UgM3 = pm25,
                pm10UgM3 = pm10
            )
        }
    }

    // --- WAQI / AQICN ---

    @Serializable
    data class WaqiFeedResponse(
        val status: String? = null,
        val data: WaqiFeedData? = null,
    )

    @Serializable
    data class WaqiFeedData(
        val idx: Long? = null,
        val aqi: JsonPrimitive? = null,
        val dominentpol: String? = null,
        val city: WaqiCity? = null,
        val iaqi: Map<String, WaqiIaqiValue>? = null,
        val time: WaqiTime? = null,
    )

    @Serializable
    data class WaqiCity(
        val name: String? = null,
        val geo: List<Double>? = null,
    )

    @Serializable
    data class WaqiIaqiValue(
        val v: Double? = null,
    )

    @Serializable
    data class WaqiTime(
        val iso: String? = null,
        val v: Long? = null,
    )

    @Serializable
    data class WaqiBoundsResponse(
        val status: String? = null,
        val data: List<WaqiBoundsStation>? = null,
    )

    @Serializable
    data class WaqiBoundsStation(
        val uid: Long? = null,
        val aqi: JsonPrimitive? = null,
        val lat: Double? = null,
        val lon: Double? = null,
        val station: WaqiBoundsStationInfo? = null,
    )

    @Serializable
    data class WaqiBoundsStationInfo(
        val name: String? = null,
        val time: String? = null,
    )

    fun parseWaqiFeed(
        jsonBody: String,
        targetLat: Double,
        targetLon: Double,
    ): LiveAqiStationReading? {
        val resp = runCatching {
            json.decodeFromString(WaqiFeedResponse.serializer(), jsonBody)
        }.getOrNull() ?: return null

        if (!resp.status.equals("ok", ignoreCase = true)) return null
        val data = resp.data ?: return null

        val geo = data.city?.geo
        val lat = geo?.getOrNull(0) ?: targetLat
        val lon = geo?.getOrNull(1) ?: targetLon
        val usAqi = data.aqi?.intOrNull ?: data.aqi?.doubleOrNull?.toInt()

        // WAQI `iaqi` fields report US EPA sub-indices, not raw ug/m3.
        val pm25Sub = data.iaqi?.get("pm25")?.v
        val pm10Sub = data.iaqi?.get("pm10")?.v
        val pm25UgM3 = pm25Sub?.let { AqiGeoAndScaleUtils.usEpaPm25AqiToUgM3(it) }
        val pm10UgM3 = pm10Sub?.let { AqiGeoAndScaleUtils.usEpaPm10AqiToUgM3(it) }

        val breezyAqi = AqiGeoAndScaleUtils.computeBreezyAqi(
            pm25UgM3 = pm25UgM3,
            pm10UgM3 = pm10UgM3,
            fallbackUsAqi = usAqi
        ) ?: return null

        val observedMs = parseTimestampMs(data.time?.iso) ?: data.time?.v?.times(1000L)
        val stationName = data.city?.name?.takeIf { it.isNotBlank() } ?: "WAQI Station"
        val stationId = data.idx?.toString() ?: stationName

        return LiveAqiStationReading(
            provider = LiveAqiProvider.WAQI,
            stationId = stationId,
            stationName = stationName,
            latitude = lat,
            longitude = lon,
            distanceKm = AqiGeoAndScaleUtils.haversineKm(targetLat, targetLon, lat, lon),
            observedAtEpochMs = observedMs,
            breezyAqi = breezyAqi,
            usEpaAqi = usAqi,
            dominantPollutant = formatPollutantLabel(data.dominentpol),
            pm25UgM3 = pm25UgM3,
            pm10UgM3 = pm10UgM3
        )
    }

    fun parseWaqiBounds(
        jsonBody: String,
        targetLat: Double,
        targetLon: Double,
    ): List<LiveAqiStationReading> {
        val resp = runCatching {
            json.decodeFromString(WaqiBoundsResponse.serializer(), jsonBody)
        }.getOrNull() ?: return emptyList()

        if (!resp.status.equals("ok", ignoreCase = true)) return emptyList()

        return resp.data.orEmpty().mapNotNull { item ->
            val lat = item.lat ?: return@mapNotNull null
            val lon = item.lon ?: return@mapNotNull null
            val usAqi = item.aqi?.intOrNull ?: item.aqi?.doubleOrNull?.toInt() ?: return@mapNotNull null
            if (usAqi < 0) return@mapNotNull null

            val stationName = item.station?.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val stationId = item.uid?.toString() ?: stationName
            val breezyAqi = AqiGeoAndScaleUtils.usEpaAqiToBreezyPlumeAqi(usAqi)

            LiveAqiStationReading(
                provider = LiveAqiProvider.WAQI,
                stationId = stationId,
                stationName = stationName,
                latitude = lat,
                longitude = lon,
                distanceKm = AqiGeoAndScaleUtils.haversineKm(targetLat, targetLon, lat, lon),
                observedAtEpochMs = parseTimestampMs(item.station.time),
                breezyAqi = breezyAqi,
                usEpaAqi = usAqi
            )
        }
    }

    // --- OpenAQ v3 ---

    @Serializable
    data class OpenAqLocationsResponse(
        val results: List<OpenAqLocation>? = null,
    )

    @Serializable
    data class OpenAqLocation(
        val id: Long? = null,
        val name: String? = null,
        val locality: String? = null,
        val coordinates: OpenAqCoordinates? = null,
        val sensors: List<OpenAqSensor>? = null,
    )

    @Serializable
    data class OpenAqCoordinates(
        val latitude: Double? = null,
        val longitude: Double? = null,
    )

    @Serializable
    data class OpenAqSensor(
        val id: Long? = null,
        val parameter: OpenAqParameter? = null,
    )

    @Serializable
    data class OpenAqParameter(
        val name: String? = null,
        val units: String? = null,
    )

    @Serializable
    data class OpenAqLatestResponse(
        val results: List<OpenAqLatestMeasurement>? = null,
    )

    @Serializable
    data class OpenAqLatestMeasurement(
        val sensorsId: Long? = null,
        val value: Double? = null,
        val datetime: OpenAqDatetime? = null,
    )

    @Serializable
    data class OpenAqDatetime(
        val utc: String? = null,
    )

    data class OpenAqSensorMeta(
        val parameterName: String,
        val units: String,
    )

    data class OpenAqLocationMeta(
        val id: Long,
        val name: String,
        val latitude: Double,
        val longitude: Double,
        val distanceKm: Double,
        val sensorsById: Map<Long, OpenAqSensorMeta>,
    )

    fun parseOpenAqLocations(
        jsonBody: String,
        targetLat: Double,
        targetLon: Double,
    ): List<OpenAqLocationMeta> {
        val resp = runCatching {
            json.decodeFromString(OpenAqLocationsResponse.serializer(), jsonBody)
        }.getOrNull() ?: return emptyList()

        return resp.results.orEmpty().mapNotNull { loc ->
            val id = loc.id ?: return@mapNotNull null
            val lat = loc.coordinates?.latitude ?: return@mapNotNull null
            val lon = loc.coordinates.longitude ?: return@mapNotNull null
            val sensors = loc.sensors.orEmpty()
                .mapNotNull { sensor ->
                    val sensorId = sensor.id ?: return@mapNotNull null
                    val paramName = sensor.parameter?.name?.lowercase() ?: return@mapNotNull null
                    val units = sensor.parameter.units?.lowercase().orEmpty()
                    sensorId to OpenAqSensorMeta(paramName, units)
                }
                .toMap()
            if (sensors.isEmpty()) return@mapNotNull null

            val displayName = loc.name?.takeIf { it.isNotBlank() }
                ?: loc.locality?.takeIf { it.isNotBlank() }
                ?: "OpenAQ #$id"

            OpenAqLocationMeta(
                id = id,
                name = displayName,
                latitude = lat,
                longitude = lon,
                distanceKm = AqiGeoAndScaleUtils.haversineKm(targetLat, targetLon, lat, lon),
                sensorsById = sensors
            )
        }.sortedBy { it.distanceKm }
    }

    fun parseOpenAqLatest(
        locationMeta: OpenAqLocationMeta,
        jsonBody: String,
    ): LiveAqiStationReading? {
        val resp = runCatching {
            json.decodeFromString(OpenAqLatestResponse.serializer(), jsonBody)
        }.getOrNull() ?: return null

        var pm25: Double? = null
        var pm10: Double? = null
        var o3: Double? = null
        var no2: Double? = null
        var so2: Double? = null
        var coMgM3: Double? = null
        var latestTs: Long? = null

        for (measurement in resp.results.orEmpty()) {
            val sensorId = measurement.sensorsId ?: continue
            val value = measurement.value ?: continue
            if (!value.isFinite() || value < 0.0) continue

            val meta = locationMeta.sensorsById[sensorId] ?: continue
            val ts = parseTimestampMs(measurement.datetime?.utc)
            if (ts != null && (latestTs == null || ts > latestTs)) {
                latestTs = ts
            }

            when (meta.parameterName) {
                "pm25" -> pm25 = value
                "pm10" -> pm10 = value
                "o3" -> o3 = toUgM3(value, meta.units, MW_O3)
                "no2" -> no2 = toUgM3(value, meta.units, MW_NO2)
                "so2" -> so2 = toUgM3(value, meta.units, MW_SO2)
                "co" -> coMgM3 = toMgM3(value, meta.units, MW_CO)
            }
        }

        val breezyAqi = AqiGeoAndScaleUtils.computeBreezyAqi(
            pm25UgM3 = pm25,
            pm10UgM3 = pm10,
            o3UgM3 = o3,
            no2UgM3 = no2,
            so2UgM3 = so2,
            coMgM3 = coMgM3
        ) ?: return null

        val dominant = listOfNotNull(
            pm25?.let { "PM2.5" },
            pm10?.let { "PM10" },
            o3?.let { "O3" },
            no2?.let { "NO2" }
        ).firstOrNull()

        return LiveAqiStationReading(
            provider = LiveAqiProvider.OPENAQ,
            stationId = locationMeta.id.toString(),
            stationName = locationMeta.name,
            latitude = locationMeta.latitude,
            longitude = locationMeta.longitude,
            distanceKm = locationMeta.distanceKm,
            observedAtEpochMs = latestTs,
            breezyAqi = breezyAqi,
            dominantPollutant = dominant,
            pm25UgM3 = pm25,
            pm10UgM3 = pm10,
            o3UgM3 = o3,
            no2UgM3 = no2,
            so2UgM3 = so2,
            coMgM3 = coMgM3
        )
    }

    // --- IQAir AirVisual ---

    @Serializable
    data class IqAirResponse(
        val status: String? = null,
        val data: IqAirData? = null,
    )

    @Serializable
    data class IqAirData(
        val name: String? = null,
        val city: String? = null,
        val state: String? = null,
        val country: String? = null,
        val location: IqAirGeoLocation? = null,
        val current: IqAirCurrent? = null,
    )

    @Serializable
    data class IqAirGeoLocation(
        val coordinates: List<Double>? = null, // GeoJSON order: [lon, lat]
    )

    @Serializable
    data class IqAirCurrent(
        val pollution: IqAirPollution? = null,
    )

    @Serializable
    data class IqAirPollution(
        val ts: String? = null,
        val aqius: Int? = null,
        val mainus: String? = null,
    )

    fun parseIqAirNearestCity(
        jsonBody: String,
        targetLat: Double,
        targetLon: Double,
    ): LiveAqiStationReading? {
        val resp = runCatching {
            json.decodeFromString(IqAirResponse.serializer(), jsonBody)
        }.getOrNull() ?: return null

        if (!resp.status.equals("success", ignoreCase = true)) return null
        val data = resp.data ?: return null
        val pollution = data.current?.pollution ?: return null
        val usAqi = pollution.aqius?.takeIf { it >= 0 } ?: return null

        // IQAir uses GeoJSON [longitude, latitude]
        val coords = data.location?.coordinates
        val lon = coords?.getOrNull(0) ?: targetLon
        val lat = coords?.getOrNull(1) ?: targetLat

        val pm25UgM3 = if (pollution.mainus.equals("p2", ignoreCase = true)) {
            AqiGeoAndScaleUtils.usEpaPm25AqiToUgM3(usAqi.toDouble())
        } else {
            null
        }
        val pm10UgM3 = if (pollution.mainus.equals("p1", ignoreCase = true)) {
            AqiGeoAndScaleUtils.usEpaPm10AqiToUgM3(usAqi.toDouble())
        } else {
            null
        }

        val breezyAqi = AqiGeoAndScaleUtils.computeBreezyAqi(
            pm25UgM3 = pm25UgM3,
            pm10UgM3 = pm10UgM3,
            fallbackUsAqi = usAqi
        ) ?: return null

        val stationName = data.name?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(
                data.city?.takeIf { it.isNotBlank() },
                data.state?.takeIf { it.isNotBlank() }
            ).joinToString(", ").ifBlank { "IQAir Nearest City" }

        return LiveAqiStationReading(
            provider = LiveAqiProvider.IQAIR,
            stationId = stationName,
            stationName = stationName,
            latitude = lat,
            longitude = lon,
            distanceKm = AqiGeoAndScaleUtils.haversineKm(targetLat, targetLon, lat, lon),
            observedAtEpochMs = parseTimestampMs(pollution.ts),
            breezyAqi = breezyAqi,
            usEpaAqi = usAqi,
            dominantPollutant = formatPollutantLabel(pollution.mainus),
            pm25UgM3 = pm25UgM3,
            pm10UgM3 = pm10UgM3
        )
    }

    // --- AirGradient (Keyless Public Global Monitors) ---

    @Serializable
    data class AirGradientEntry(
        val locationId: Long? = null,
        val locationName: String? = null,
        val publicLocationName: String? = null,
        val latitude: Double? = null,
        val longitude: Double? = null,
        val offline: Boolean? = null,
        val pm02: Double? = null,
        val pm10: Double? = null,
        val timestamp: String? = null,
    )

    fun parseAirGradient(
        jsonBody: String,
        targetLat: Double,
        targetLon: Double,
        maxRadiusKm: Double = 100.0,
    ): List<LiveAqiStationReading> {
        val entries = runCatching {
            json.decodeFromString<List<AirGradientEntry>>(jsonBody)
        }.getOrElse { return emptyList() }

        if (entries.isEmpty()) return emptyList()

        // Fast bounding-box pre-filter before exact haversine
        val latToleranceDeg = (maxRadiusKm / 111.0) + 0.1
        return entries.mapNotNull { item ->
            if (item.offline == true) return@mapNotNull null
            val lat = item.latitude?.takeIf { it.isFinite() } ?: return@mapNotNull null
            val lon = item.longitude?.takeIf { it.isFinite() } ?: return@mapNotNull null
            if (abs(lat - targetLat) > latToleranceDeg) return@mapNotNull null

            val distanceKm = AqiGeoAndScaleUtils.haversineKm(targetLat, targetLon, lat, lon)
            if (!distanceKm.isFinite() || distanceKm > maxRadiusKm) return@mapNotNull null

            val pm25 = item.pm02?.takeIf { it.isFinite() && it in 0.0..2000.0 }
            val pm10 = item.pm10?.takeIf { it.isFinite() && it in 0.0..2000.0 }
            val breezyAqi = AqiGeoAndScaleUtils.computeBreezyAqi(
                pm25UgM3 = pm25,
                pm10UgM3 = pm10
            ) ?: return@mapNotNull null

            val stationId = item.locationId?.toString()
                ?: String.format(java.util.Locale.US, "%.4f_%.4f", lat, lon)
            val stationName = item.publicLocationName?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.locationName?.trim()?.takeIf { it.isNotEmpty() }
                ?: "AirGradient #$stationId"

            LiveAqiStationReading(
                provider = LiveAqiProvider.AIRGRADIENT,
                stationId = stationId,
                stationName = stationName,
                latitude = lat,
                longitude = lon,
                distanceKm = distanceKm,
                observedAtEpochMs = parseTimestampMs(item.timestamp),
                breezyAqi = breezyAqi,
                dominantPollutant = if (pm25 != null) "PM2.5" else "PM10",
                pm25UgM3 = pm25,
                pm10UgM3 = pm10
            )
        }
    }

    fun extractIqAirError(jsonBody: String): String? {
        val obj = runCatching {
            json.decodeFromString(JsonObject.serializer(), jsonBody)
        }.getOrNull() ?: return null
        val status = (obj["status"] as? JsonPrimitive)?.contentOrNull ?: return null
        if (status.equals("success", ignoreCase = true)) return null
        val dataObj = obj["data"] as? JsonObject
        val msg = (dataObj?.get("message") as? JsonPrimitive)?.contentOrNull
        return msg?.takeIf { it.isNotBlank() } ?: status
    }

    fun extractWaqiError(jsonBody: String): String? {
        val obj = runCatching {
            json.decodeFromString(JsonObject.serializer(), jsonBody)
        }.getOrNull() ?: return null
        val status = (obj["status"] as? JsonPrimitive)?.contentOrNull ?: return null
        if (status.equals("ok", ignoreCase = true)) return null
        val dataMsg = (obj["data"] as? JsonPrimitive)?.contentOrNull
        return dataMsg?.takeIf { it.isNotBlank() } ?: status
    }

    // --- Helpers ---

    private fun toUgM3(value: Double, units: String, molarMass: Double): Double {
        return when {
            units.contains("ppm") -> value * 1000.0 * (molarMass / MOLAR_VOLUME_25C)
            units.contains("ppb") -> value * (molarMass / MOLAR_VOLUME_25C)
            units.contains("mg/") -> value * 1000.0
            else -> value
        }
    }

    private fun toMgM3(value: Double, units: String, molarMass: Double): Double {
        return when {
            units.contains("ppm") -> value * (molarMass / MOLAR_VOLUME_25C)
            units.contains("ppb") -> value * (molarMass / MOLAR_VOLUME_25C) / 1000.0
            units.contains("µg") || units.contains("ug") -> value / 1000.0
            else -> value
        }
    }

    private fun formatPollutantLabel(raw: String?): String? {
        return when (raw?.trim()?.lowercase()) {
            "pm25", "p2" -> "PM2.5"
            "pm10", "p1" -> "PM10"
            "o3" -> "O3"
            "no2", "n2" -> "NO2"
            "so2", "s2" -> "SO2"
            "co" -> "CO"
            null, "" -> null
            else -> raw.uppercase()
        }
    }

    internal fun parseTimestampMs(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val normalized = if (!text.contains('T') && text.contains(' ')) {
            text.replace(' ', 'T') + "Z"
        } else {
            text
        }
        return runCatching { ISO8601Utils.parse(normalized).time }.getOrNull()
    }
}
