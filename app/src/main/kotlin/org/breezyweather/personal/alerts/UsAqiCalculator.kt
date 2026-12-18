package org.breezyweather.personal.alerts

import breezyweather.domain.weather.model.AirQuality
import org.breezyweather.personal.aqi.LiveAqiStationReading
import kotlin.math.roundToInt

/**
 * Pure-JVM US EPA AQI (0–500) calculator for alert thresholds and UI labels.
 * Keeps Breezy Weather's native Plume AQI index untouched while allowing accurate
 * US AQI threshold comparisons (e.g., 100 = Unhealthy for Sensitive Groups).
 */
object UsAqiCalculator {

    private data class Breakpoint(
        val cLow: Double,
        val cHigh: Double,
        val iLow: Double,
        val iHigh: Double,
    )

    // US EPA PM2.5 24h breakpoints (µg/m³, 2024 standard)
    private val PM25_BREAKPOINTS = listOf(
        Breakpoint(0.0, 9.0, 0.0, 50.0),
        Breakpoint(9.1, 35.4, 51.0, 100.0),
        Breakpoint(35.5, 55.4, 101.0, 150.0),
        Breakpoint(55.5, 150.4, 151.0, 200.0),
        Breakpoint(150.5, 250.4, 201.0, 300.0),
        Breakpoint(250.5, 500.4, 301.0, 500.0)
    )

    // US EPA PM10 24h breakpoints (µg/m³)
    private val PM10_BREAKPOINTS = listOf(
        Breakpoint(0.0, 54.0, 0.0, 50.0),
        Breakpoint(55.0, 154.0, 51.0, 100.0),
        Breakpoint(155.0, 254.0, 101.0, 150.0),
        Breakpoint(255.0, 354.0, 151.0, 200.0),
        Breakpoint(355.0, 424.0, 201.0, 300.0),
        Breakpoint(425.0, 604.0, 301.0, 500.0)
    )

    // US EPA O3 8h breakpoints (ppb)
    private val O3_PPB_BREAKPOINTS = listOf(
        Breakpoint(0.0, 54.0, 0.0, 50.0),
        Breakpoint(55.0, 70.0, 51.0, 100.0),
        Breakpoint(71.0, 85.0, 101.0, 150.0),
        Breakpoint(86.0, 105.0, 151.0, 200.0),
        Breakpoint(106.0, 200.0, 201.0, 300.0),
        Breakpoint(201.0, 504.0, 301.0, 500.0)
    )

    // US EPA NO2 1h breakpoints (ppb)
    private val NO2_PPB_BREAKPOINTS = listOf(
        Breakpoint(0.0, 53.0, 0.0, 50.0),
        Breakpoint(54.0, 100.0, 51.0, 100.0),
        Breakpoint(101.0, 360.0, 101.0, 150.0),
        Breakpoint(361.0, 649.0, 151.0, 200.0),
        Breakpoint(650.0, 1249.0, 201.0, 300.0),
        Breakpoint(1250.0, 2049.0, 301.0, 500.0)
    )

    // US EPA SO2 1h breakpoints (ppb)
    private val SO2_PPB_BREAKPOINTS = listOf(
        Breakpoint(0.0, 35.0, 0.0, 50.0),
        Breakpoint(36.0, 75.0, 51.0, 100.0),
        Breakpoint(76.0, 185.0, 101.0, 150.0),
        Breakpoint(186.0, 304.0, 151.0, 200.0),
        Breakpoint(305.0, 604.0, 201.0, 300.0),
        Breakpoint(605.0, 1004.0, 301.0, 500.0)
    )

    // US EPA CO 8h breakpoints (ppm)
    private val CO_PPM_BREAKPOINTS = listOf(
        Breakpoint(0.0, 4.4, 0.0, 50.0),
        Breakpoint(4.5, 9.4, 51.0, 100.0),
        Breakpoint(9.5, 12.4, 101.0, 150.0),
        Breakpoint(12.5, 15.4, 151.0, 200.0),
        Breakpoint(15.5, 30.4, 201.0, 300.0),
        Breakpoint(30.5, 50.4, 301.0, 500.0)
    )

    private val US_EPA_ANCHORS = listOf(0, 50, 100, 150, 200, 300)
    private val BREEZY_PLUME_ANCHORS = listOf(0, 20, 50, 100, 150, 250)

    fun computeUsAqi(airQuality: AirQuality): Int? {
        return computeUsAqi(
            pm25UgM3 = airQuality.pM25?.inMicrogramsPerCubicMeter,
            pm10UgM3 = airQuality.pM10?.inMicrogramsPerCubicMeter,
            o3UgM3 = airQuality.o3?.inMicrogramsPerCubicMeter,
            no2UgM3 = airQuality.nO2?.inMicrogramsPerCubicMeter,
            so2UgM3 = airQuality.sO2?.inMicrogramsPerCubicMeter,
            coMgM3 = airQuality.cO?.inMilligramsPerCubicMeter
        )
    }

    fun computeUsAqi(
        pm25UgM3: Double? = null,
        pm10UgM3: Double? = null,
        o3UgM3: Double? = null,
        no2UgM3: Double? = null,
        so2UgM3: Double? = null,
        coMgM3: Double? = null,
    ): Int? {
        val subIndices = listOfNotNull(
            pm25UgM3?.let { interpolate(it, PM25_BREAKPOINTS) },
            pm10UgM3?.let { interpolate(it, PM10_BREAKPOINTS) },
            o3UgM3?.let { interpolate(it / 1.96, O3_PPB_BREAKPOINTS) },
            no2UgM3?.let { interpolate(it / 1.88, NO2_PPB_BREAKPOINTS) },
            so2UgM3?.let { interpolate(it / 2.62, SO2_PPB_BREAKPOINTS) },
            coMgM3?.let { interpolate(it / 1.145, CO_PPM_BREAKPOINTS) }
        )
        return subIndices.maxOrNull()
    }

    fun fromLiveStation(reading: LiveAqiStationReading): Int? {
        reading.usEpaAqi?.takeIf { it >= 0 }?.let { return it }
        computeUsAqi(
            pm25UgM3 = reading.pm25UgM3,
            pm10UgM3 = reading.pm10UgM3,
            o3UgM3 = reading.o3UgM3,
            no2UgM3 = reading.no2UgM3,
            so2UgM3 = reading.so2UgM3,
            coMgM3 = reading.coMgM3
        )?.let { return it }
        return if (reading.breezyAqi >= 0) {
            breezyPlumeAqiToUsEpaAqi(reading.breezyAqi)
        } else {
            null
        }
    }

    fun breezyPlumeAqiToUsEpaAqi(plumeAqi: Int): Int {
        val clamped = plumeAqi.coerceAtLeast(0)
        for (i in 0 until BREEZY_PLUME_ANCHORS.lastIndex) {
            val bLo = BREEZY_PLUME_ANCHORS[i]
            val bHi = BREEZY_PLUME_ANCHORS[i + 1]
            if (clamped <= bHi) {
                val uLo = US_EPA_ANCHORS[i]
                val uHi = US_EPA_ANCHORS[i + 1]
                val ratio = (clamped - bLo).toDouble() / (bHi - bLo).toDouble()
                return (uLo + ratio * (uHi - uLo)).roundToInt()
            }
        }
        return ((clamped.toDouble() / 250.0) * 300.0).roundToInt()
    }

    fun usAqiCategoryLabel(aqi: Int): String = when {
        aqi <= 50 -> "Good"
        aqi <= 100 -> "Moderate"
        aqi <= 150 -> "Unhealthy (sensitive)"
        aqi <= 200 -> "Unhealthy"
        aqi <= 300 -> "Very unhealthy"
        else -> "Hazardous"
    }

    fun uvCategoryLabel(uv: Double): String = when {
        uv < 3.0 -> "Low"
        uv < 6.0 -> "Moderate"
        uv < 8.0 -> "High"
        uv < 11.0 -> "Very high"
        else -> "Extreme"
    }

    private fun interpolate(concentration: Double, breakpoints: List<Breakpoint>): Int? {
        if (!concentration.isFinite() || concentration < 0.0) return null
        val bp = breakpoints.firstOrNull { concentration <= it.cHigh }
        if (bp == null) {
            val last = breakpoints.last()
            val ratio = (concentration - last.cLow) / (last.cHigh - last.cLow)
            return (last.iLow + ratio * (last.iHigh - last.iLow)).roundToInt().coerceAtLeast(500)
        }
        if (concentration <= bp.cLow) {
            return bp.iLow.roundToInt()
        }
        val ratio = (concentration - bp.cLow) / (bp.cHigh - bp.cLow)
        return (bp.iLow + ratio * (bp.iHigh - bp.iLow)).roundToInt()
    }
}
