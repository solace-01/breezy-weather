package org.breezyweather.sources.personal.aqi

import breezyweather.domain.weather.model.AirQuality
import breezyweather.domain.weather.wrappers.AirQualityWrapper
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.microgramsPerCubicMeter
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.milligramsPerCubicMeter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Pure-JVM URL builder and THREDDS NCSS CSV parser for FMI SILAM Global v6.1 surface air quality
 * forecasts (`0.20°` / ~20 km keyless global grid, CC BY 4.0):
 * `https://thredds.silam.fmi.fi/thredds/ncss/grid/silam_glob_v6_1_sfc/silam_glob_v6_1_sfc_best.ncd`
 */
object FmiSilamCsvParser {

    const val BASE_NCSS_URL =
        "https://thredds.silam.fmi.fi/thredds/ncss/grid/silam_glob_v6_1_sfc/silam_glob_v6_1_sfc_best.ncd"

    private const val HOUR_MS = 3_600_000L
    private const val DEFAULT_PAST_HOURS = 6L
    private const val DEFAULT_FUTURE_HOURS = 96L
    private const val FILL_UPPER_THRESHOLD = 1e14
    private const val FILL_LOWER_THRESHOLD = -1e6

    // Dry air molar mass (g/mol) and standard air density fallback at 25°C, 1 atm (kg/m3)
    private const val MW_DRY_AIR = 28.9647
    private const val DEFAULT_AIR_DENS_KG_M3 = 1.184
    private const val MW_O3 = 48.0
    private const val MW_NO2 = 46.0055
    private const val MW_SO2 = 64.066
    private const val MW_CO = 28.0101

    private const val CURRENT_PREFERRED_TOLERANCE_MS = 6L * HOUR_MS
    private const val CURRENT_FALLBACK_TOLERANCE_MS = 24L * HOUR_MS

    private val UTC_TZ: TimeZone = TimeZone.getTimeZone("UTC")
    private val ISO_UTC_FORMAT: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = UTC_TZ
            isLenient = false
        }
    }

    /**
     * Builds a compact THREDDS NCSS point-as-CSV request URL centered on [nowEpochMs]
     * (`now - 6h` .. `now + 96h`, snapped to UTC whole hours).
     */
    fun buildCsvUrl(
        latitude: Double,
        longitude: Double,
        nowEpochMs: Long = System.currentTimeMillis(),
        pastHours: Long = DEFAULT_PAST_HOURS,
        futureHours: Long = DEFAULT_FUTURE_HOURS,
    ): String {
        val clampedLat = latitude.coerceIn(-89.6, 89.6)
        val normalizedLon = normalizeLongitude(longitude)
        val anchorHourMs = Math.floorDiv(nowEpochMs, HOUR_MS) * HOUR_MS
        val startIso = formatUtcIso(anchorHourMs - pastHours.coerceAtLeast(0L) * HOUR_MS)
        val endIso = formatUtcIso(anchorHourMs + futureHours.coerceAtLeast(1L) * HOUR_MS)

        return buildString {
            append(BASE_NCSS_URL)
            append("?var=cnc_PM2_5")
            append("&var=cnc_PM10")
            append("&var=vmr_O3_gas")
            append("&var=vmr_NO2_gas")
            append("&var=vmr_SO2_gas")
            append("&var=vmr_CO_gas")
            append("&var=air_dens")
            append("&latitude=").append(String.format(Locale.US, "%.4f", clampedLat))
            append("&longitude=").append(String.format(Locale.US, "%.4f", normalizedLon))
            append("&time_start=").append(startIso)
            append("&time_end=").append(endIso)
            append("&accept=csv")
        }
    }

    /**
     * Converts SILAM aerosol mass concentration (`kg/m3`) into `µg/m³`.
     */
    fun kgPerM3ToUgPerM3(value: Double?): Double? {
        if (!isValidNonNegative(value)) return null
        return value!! * 1e9
    }

    /**
     * Converts SILAM gas volume mixing ratio (`mole/mole`) into `µg/m³` using local air density
     * (`kg/m3`, falling back to standard 25°C dry-air density `1.184 kg/m3` if missing).
     */
    fun vmrToUgPerM3(
        vmrMolPerMol: Double?,
        molarMassGPerMol: Double,
        airDensityKgPerM3: Double? = null,
    ): Double? {
        if (!isValidNonNegative(vmrMolPerMol)) return null
        val density = airDensityKgPerM3
            ?.takeIf { it.isFinite() && it in 0.2..2.5 }
            ?: DEFAULT_AIR_DENS_KG_M3
        return vmrMolPerMol!! * (molarMassGPerMol / MW_DRY_AIR) * density * 1e9
    }

    fun isValidNonNegative(value: Double?): Boolean {
        return value != null &&
            value.isFinite() &&
            value >= 0.0 &&
            value < FILL_UPPER_THRESHOLD &&
            value > FILL_LOWER_THRESHOLD
    }

    fun parseCsv(
        csvBody: String,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): AirQualityWrapper {
        if (csvBody.isBlank()) return AirQualityWrapper()
        val lines = csvBody.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.size < 2) return AirQualityWrapper()

        val headers = splitCsvRow(lines.first()).map { normalizeColumnHeader(it) }
        val timeIdx = headers.indexOfFirst { it == "time" || it == "date" }
        if (timeIdx < 0) return AirQualityWrapper()

        val pm25Idx = headers.indexOfFirst { it.equals("cnc_PM2_5", ignoreCase = true) }
        val pm10Idx = headers.indexOfFirst { it.equals("cnc_PM10", ignoreCase = true) }
        val o3Idx = headers.indexOfFirst { it.equals("vmr_O3_gas", ignoreCase = true) }
        val no2Idx = headers.indexOfFirst { it.equals("vmr_NO2_gas", ignoreCase = true) }
        val so2Idx = headers.indexOfFirst { it.equals("vmr_SO2_gas", ignoreCase = true) }
        val coIdx = headers.indexOfFirst { it.equals("vmr_CO_gas", ignoreCase = true) }
        val airDensIdx = headers.indexOfFirst { it.equals("air_dens", ignoreCase = true) }

        val hourlyMap = LinkedHashMap<Date, AirQuality>(lines.size)
        for (rowIdx in 1 until lines.size) {
            val cols = splitCsvRow(lines[rowIdx])
            val rawTime = cols.getOrNull(timeIdx)?.trim() ?: continue
            val epochMs = parseUtcIsoToAlignedHourMs(rawTime) ?: continue

            val airDens = cols.getOrNull(airDensIdx)?.toDoubleOrNull()
            val pm25Ug = kgPerM3ToUgPerM3(cols.getOrNull(pm25Idx)?.toDoubleOrNull())
            val pm10Ug = kgPerM3ToUgPerM3(cols.getOrNull(pm10Idx)?.toDoubleOrNull())
            val o3Ug = vmrToUgPerM3(cols.getOrNull(o3Idx)?.toDoubleOrNull(), MW_O3, airDens)
            val no2Ug = vmrToUgPerM3(cols.getOrNull(no2Idx)?.toDoubleOrNull(), MW_NO2, airDens)
            val so2Ug = vmrToUgPerM3(cols.getOrNull(so2Idx)?.toDoubleOrNull(), MW_SO2, airDens)
            val coMg = vmrToUgPerM3(cols.getOrNull(coIdx)?.toDoubleOrNull(), MW_CO, airDens)?.div(1000.0)

            val aq = AirQuality(
                pM25 = pm25Ug?.microgramsPerCubicMeter,
                pM10 = pm10Ug?.microgramsPerCubicMeter,
                sO2 = so2Ug?.microgramsPerCubicMeter,
                nO2 = no2Ug?.microgramsPerCubicMeter,
                o3 = o3Ug?.microgramsPerCubicMeter,
                cO = coMg?.milligramsPerCubicMeter
            )
            if (aq.isValid) {
                hourlyMap[Date(epochMs)] = aq
            }
        }

        if (hourlyMap.isEmpty()) return AirQualityWrapper()

        val sortedHourly = hourlyMap.entries
            .sortedBy { it.key.time }
            .associate { it.key to it.value }

        val current = selectCurrentAirQuality(sortedHourly, nowEpochMs)
        return AirQualityWrapper(
            current = current,
            hourlyForecast = sortedHourly
        )
    }

    private fun selectCurrentAirQuality(
        hourlyMap: Map<Date, AirQuality>,
        nowEpochMs: Long,
    ): AirQuality? {
        if (hourlyMap.isEmpty()) return null
        val nearest = hourlyMap.entries.minByOrNull { abs(it.key.time - nowEpochMs) } ?: return null
        val diff = abs(nearest.key.time - nowEpochMs)
        return when {
            diff <= CURRENT_PREFERRED_TOLERANCE_MS -> nearest.value
            diff <= CURRENT_FALLBACK_TOLERANCE_MS -> nearest.value
            else -> hourlyMap.values.firstOrNull()
        }
    }

    private fun normalizeColumnHeader(rawHeader: String): String {
        val trimmed = rawHeader.trim().removeSurrounding("\"")
        val bracketIdx = trimmed.indexOf('[')
        return if (bracketIdx > 0) trimmed.substring(0, bracketIdx).trim() else trimmed
    }

    private fun splitCsvRow(line: String): List<String> {
        val out = ArrayList<String>(12)
        val current = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    out.add(current.toString())
                    current.setLength(0)
                }
                else -> current.append(ch)
            }
        }
        out.add(current.toString())
        return out
    }

    private fun normalizeLongitude(lon: Double): Double {
        var norm = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (norm == -180.0 && lon > 0.0) norm = 180.0
        return norm.coerceIn(-180.0, 180.0)
    }

    private fun formatUtcIso(epochMs: Long): String {
        return ISO_UTC_FORMAT.get()!!.format(Date(epochMs))
    }

    internal fun parseUtcIsoToAlignedHourMs(rawIso: String): Long? {
        val cleaned = rawIso.trim().removeSurrounding("\"")
        val normalized = if (cleaned.endsWith("Z", ignoreCase = true)) {
            cleaned.dropLast(1) + "Z"
        } else {
            return null
        }
        val parsed = runCatching { ISO_UTC_FORMAT.get()!!.parse(normalized) }.getOrNull() ?: return null
        return Math.floorDiv(parsed.time, HOUR_MS) * HOUR_MS
    }
}
