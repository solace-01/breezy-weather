package org.breezyweather.personal.aqi

import org.breezyweather.domain.weather.index.PollutantIndex
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoBoundingBox(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double,
)

object AqiGeoAndScaleUtils {

    private const val EARTH_RADIUS_KM = 6371.0
    private const val DEFAULT_MAX_AGE_MS = 3L * 3600_000L

    private data class EpaBreakpoint(
        val cLow: Double,
        val cHigh: Double,
        val iLow: Double,
        val iHigh: Double,
    )

    // US EPA PM2.5 24-hour breakpoints (2012/2024 standard interpolation)
    private val PM25_EPA_BREAKPOINTS = listOf(
        EpaBreakpoint(0.0, 12.0, 0.0, 50.0),
        EpaBreakpoint(12.1, 35.4, 51.0, 100.0),
        EpaBreakpoint(35.5, 55.4, 101.0, 150.0),
        EpaBreakpoint(55.5, 150.4, 151.0, 200.0),
        EpaBreakpoint(150.5, 250.4, 201.0, 300.0),
        EpaBreakpoint(250.5, 500.4, 301.0, 500.0)
    )

    // US EPA PM10 24-hour breakpoints
    private val PM10_EPA_BREAKPOINTS = listOf(
        EpaBreakpoint(0.0, 54.0, 0.0, 50.0),
        EpaBreakpoint(55.0, 154.0, 51.0, 100.0),
        EpaBreakpoint(155.0, 254.0, 101.0, 150.0),
        EpaBreakpoint(255.0, 354.0, 151.0, 200.0),
        EpaBreakpoint(355.0, 424.0, 201.0, 300.0),
        EpaBreakpoint(425.0, 604.0, 301.0, 500.0)
    )

    private val US_EPA_ANCHORS = listOf(0, 50, 100, 150, 200, 300)
    private val BREEZY_PLUME_ANCHORS = listOf(0, 20, 50, 100, 150, 250)

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val a = sin(dLat / 2.0).pow(2) + cos(rLat1) * cos(rLat2) * sin(dLon / 2.0).pow(2)
        val c = 2.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_KM * c
    }

    fun boundingBox(latitude: Double, longitude: Double, radiusKm: Double): GeoBoundingBox {
        val latDelta = Math.toDegrees(radiusKm / EARTH_RADIUS_KM)
        val cosLat = cos(Math.toRadians(latitude)).coerceAtLeast(0.05)
        val lonDelta = Math.toDegrees(radiusKm / (EARTH_RADIUS_KM * cosLat))
        return GeoBoundingBox(
            minLat = (latitude - latDelta).coerceIn(-90.0, 90.0),
            minLon = (longitude - lonDelta).coerceIn(-180.0, 180.0),
            maxLat = (latitude + latDelta).coerceIn(-90.0, 90.0),
            maxLon = (longitude + lonDelta).coerceIn(-180.0, 180.0)
        )
    }

    fun usEpaPm25AqiToUgM3(aqi: Double): Double? {
        return invertEpaBreakpoints(aqi, PM25_EPA_BREAKPOINTS)
    }

    fun usEpaPm10AqiToUgM3(aqi: Double): Double? {
        return invertEpaBreakpoints(aqi, PM10_EPA_BREAKPOINTS)
    }

    private fun invertEpaBreakpoints(aqi: Double, breakpoints: List<EpaBreakpoint>): Double? {
        if (!aqi.isFinite() || aqi < 0.0) return null
        val bp = breakpoints.firstOrNull { aqi <= it.iHigh } ?: breakpoints.last()
        return ((aqi - bp.iLow) / (bp.iHigh - bp.iLow)) * (bp.cHigh - bp.cLow) + bp.cLow
    }

    /**
     * Maps a US EPA AQI (0-500) onto Breezy's Plume 2023 AQI thresholds ([0, 20, 50, 100, 150, 250])
     * when raw pollutant concentrations are unavailable (e.g., bounds-only or IQAir summary feeds).
     */
    fun usEpaAqiToBreezyPlumeAqi(usAqi: Int): Int {
        val clamped = usAqi.coerceAtLeast(0)
        for (i in 0 until US_EPA_ANCHORS.lastIndex) {
            val uLo = US_EPA_ANCHORS[i]
            val uHi = US_EPA_ANCHORS[i + 1]
            if (clamped <= uHi) {
                val bLo = BREEZY_PLUME_ANCHORS[i]
                val bHi = BREEZY_PLUME_ANCHORS[i + 1]
                val ratio = (clamped - uLo).toDouble() / (uHi - uLo).toDouble()
                return (bLo + ratio * (bHi - bLo)).roundToInt()
            }
        }
        return ((clamped.toDouble() / 300.0) * 250.0).roundToInt()
    }

    /**
     * Computes Breezy Weather's native Plume AQI index from observed concentrations,
     * falling back to mapped US EPA AQI when concentrations are absent.
     */
    fun computeBreezyAqi(
        pm25UgM3: Double? = null,
        pm10UgM3: Double? = null,
        o3UgM3: Double? = null,
        no2UgM3: Double? = null,
        so2UgM3: Double? = null,
        coMgM3: Double? = null,
        fallbackUsAqi: Int? = null,
    ): Int? {
        val primaryIndices = listOfNotNull(
            pm25UgM3?.takeIf { it.isFinite() && it >= 0.0 }?.let { PollutantIndex.PM25.getIndex(it) },
            pm10UgM3?.takeIf { it.isFinite() && it >= 0.0 }?.let { PollutantIndex.PM10.getIndex(it) },
            o3UgM3?.takeIf { it.isFinite() && it >= 0.0 }?.let { PollutantIndex.O3.getIndex(it) },
            no2UgM3?.takeIf { it.isFinite() && it >= 0.0 }?.let { PollutantIndex.NO2.getIndex(it) }
        )
        if (primaryIndices.isNotEmpty()) {
            return primaryIndices.max()
        }

        val secondaryIndices = listOfNotNull(
            so2UgM3?.takeIf { it.isFinite() && it >= 0.0 }?.let { PollutantIndex.SO2.getIndex(it) },
            coMgM3?.takeIf { it.isFinite() && it >= 0.0 }?.let { PollutantIndex.CO.getIndex(it) }
        )
        if (secondaryIndices.isNotEmpty()) {
            return secondaryIndices.max()
        }

        return fallbackUsAqi?.takeIf { it >= 0 }?.let { usEpaAqiToBreezyPlumeAqi(it) }
    }

    /**
     * Filters stale/invalid readings, deduplicates by (provider, stationId), prefers stations
     * within [primaryRadiusKm], and falls back to [fallbackRadiusKm] when none exist inside primary.
     */
    fun selectNearestStations(
        candidates: List<LiveAqiStationReading>,
        primaryRadiusKm: Int = 50,
        fallbackRadiusKm: Int = 100,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): Pair<Int, List<LiveAqiStationReading>> {
        val effectiveFallback = fallbackRadiusKm.coerceAtLeast(primaryRadiusKm)
        val valid = candidates
            .asSequence()
            .filter { it.breezyAqi >= 0 && it.distanceKm.isFinite() && it.distanceKm <= effectiveFallback }
            .filter { reading ->
                val ts = reading.observedAtEpochMs ?: return@filter true
                nowEpochMs - ts <= maxAgeMs
            }
            .groupBy { it.provider to it.stationId }
            .values
            .map { group ->
                group.maxWithOrNull(
                    compareBy<LiveAqiStationReading>(
                        { it.observedAtEpochMs ?: Long.MIN_VALUE },
                        { it.pm25UgM3 != null }
                    )
                )!!
            }
            .sortedWith(
                compareBy<LiveAqiStationReading>(
                    { it.isSuspectedZeroSensor },
                    { it.distanceKm },
                    { -(it.observedAtEpochMs ?: 0L) },
                    { providerPriority(it.provider) }
                )
            )

        val withinPrimary = valid.filter { it.distanceKm <= primaryRadiusKm }
        return if (withinPrimary.any { !it.isSuspectedZeroSensor }) {
            primaryRadiusKm to withinPrimary
        } else {
            effectiveFallback to valid
        }
    }

    private fun providerPriority(provider: LiveAqiProvider): Int = when (provider) {
        LiveAqiProvider.WAQI -> 0
        LiveAqiProvider.OPENAQ -> 1
        LiveAqiProvider.IQAIR -> 2
        LiveAqiProvider.AIRGRADIENT -> 3
        LiveAqiProvider.SENSOR_COMMUNITY -> 4
    }
}
