package org.breezyweather.sources.personal.aqi

import breezyweather.domain.weather.model.AirQuality
import breezyweather.domain.weather.wrappers.AirQualityWrapper
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.microgramsPerCubicMeter
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Parser and OPeNDAP URL/grid helper for NASA GMAO GEOS-CF v2 hourly forecasts:
 * https://opendap.nccs.nasa.gov/dods/gmao/geos-cf/v2/fcst/aqc_tavg_1hr_glo_L1440x721_slv.latest
 *
 * Supports both GrADS Data Server (GDS) multiline OPeNDAP ASCII output and Hyrax inline ASCII output.
 */
object NasaGeosCfAsciiParser {

    private const val BASE_ASCII_URL =
        "https://opendap.nccs.nasa.gov/dods/gmao/geos-cf/v2/fcst/aqc_tavg_1hr_glo_L1440x721_slv.latest.ascii"

    private const val LAT_MIN = -90.0
    private const val LON_MIN = -180.0
    private const val GRID_STEP = 0.25
    private const val MAX_LAT_INDEX = 720
    private const val MAX_LON_INDEX = 1439

    private const val GRADS_EPOCH_OFFSET_DAYS = 719164.0
    private const val SECONDS_PER_DAY = 86400.0
    private const val SECONDS_PER_HOUR = 3600L
    private const val FILL_THRESHOLD = 1e14

    // Molar volume at 25 C, 1 atm (24.45 L/mol) and molar masses (g/mol)
    private const val MOLAR_VOLUME_25C = 24.45
    private const val MW_O3 = 48.0
    private const val MW_NO2 = 46.01
    private const val MW_SO2 = 64.06
    private const val MW_CO = 28.01

    private const val CURRENT_NEAREST_TOLERANCE_MS = 2L * 3600_000L

    private val INDEXED_ROW_REGEX = Regex("""^\[(\d+)](?:\[\d+])*\s*,\s*(.+)$""")
    private val HYRAX_INLINE_REGEX = Regex("""^([a-zA-Z0-9_.]+)\[(\d+)](?:\[\d+])*\s*,\s*(.+)$""")

    fun latToIndex(latitude: Double): Int {
        return ((latitude.coerceIn(-90.0, 90.0) - LAT_MIN) / GRID_STEP)
            .roundToInt()
            .coerceIn(0, MAX_LAT_INDEX)
    }

    fun lonToIndex(longitude: Double): Int {
        var normLon = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        if (normLon >= 179.875) {
            normLon -= 360.0
        }
        return ((normLon - LON_MIN) / GRID_STEP)
            .roundToInt()
            .coerceIn(0, MAX_LON_INDEX)
    }

    fun buildAsciiUrl(latitude: Double, longitude: Double, steps: Int = 120): String {
        val last = (steps - 1).coerceAtLeast(0)
        val latIdx = latToIndex(latitude)
        val lonIdx = lonToIndex(longitude)
        val slice = "[0:$last][0:0][$latIdx:$latIdx][$lonIdx:$lonIdx]"
        val query = listOf(
            "time[0:$last]",
            "pm25_rh35$slice",
            "pm10_rh35$slice",
            "o3$slice",
            "no2$slice",
            "so2$slice",
            "co$slice"
        ).joinToString(",")
        return "$BASE_ASCII_URL?$query"
    }

    /**
     * Converts GrADS `days since 1-1-1 00:00:00` to Unix seconds.
     */
    fun gradsDayToUnixSeconds(gradsDay: Double): Long {
        return ((gradsDay - GRADS_EPOCH_OFFSET_DAYS) * SECONDS_PER_DAY).roundToLong()
    }

    /**
     * GEOS-CF `tavg_1hr` timestamps are centered at `:30:00Z` (representing `[HH:00, HH+1:00)`).
     * Snap down to the start of the UTC hour so Breezy's `RefreshHelper` matches hourly forecast slots.
     */
    fun gradsDayToAlignedHourEpochMs(gradsDay: Double): Long {
        val unixSeconds = gradsDayToUnixSeconds(gradsDay)
        return Math.floorDiv(unixSeconds, SECONDS_PER_HOUR) * SECONDS_PER_HOUR * 1000L
    }

    fun molPerMolToUgM3(molPerMol: Double, molarMass: Double): Double? {
        if (!isValidValue(molPerMol)) return null
        return molPerMol * 1e9 * (molarMass / MOLAR_VOLUME_25C)
    }

    fun isValidValue(value: Double?): Boolean {
        return value != null && value.isFinite() && value >= 0.0 && value < FILL_THRESHOLD
    }

    fun parse(asciiBody: String, nowEpochMs: Long = System.currentTimeMillis()): AirQualityWrapper {
        if (asciiBody.isBlank()) {
            return AirQualityWrapper()
        }

        val lines = asciiBody.lineSequence().toList()
        val separatorIdx = lines.indexOfFirst { it.trim().startsWith("----------") }
        val dataLines = if (separatorIdx >= 0) lines.drop(separatorIdx + 1) else lines

        val times = mutableListOf<Double>()
        val fallbackTimes = mutableListOf<Double>()
        val seriesByVar = mutableMapOf<String, MutableMap<Int, Double>>()

        var currentBlock: String? = null
        var expectingTimeValues = false
        var expectingFallbackTimeValues = false
        var ignoringBlock = false

        for (rawLine in dataLines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                currentBlock = null
                expectingTimeValues = false
                expectingFallbackTimeValues = false
                ignoringBlock = false
                continue
            }

            // Hyrax inline format: `pm25_rh35.pm25_rh35[0][0][0], 4.80`
            val hyraxMatch = HYRAX_INLINE_REGEX.matchEntire(line)
            if (hyraxMatch != null) {
                val fullVar = hyraxMatch.groupValues[1]
                val timeIndex = hyraxMatch.groupValues[2].toIntOrNull()
                val rawValue = hyraxMatch.groupValues[3].trim().toDoubleOrNull()
                val canonical = canonicalVariableName(fullVar)
                if (canonical != null && timeIndex != null && isValidValue(rawValue)) {
                    seriesByVar.getOrPut(canonical) { mutableMapOf() }[timeIndex] = rawValue!!
                }
                continue
            }

            // GDS indexed data row: `[0][0][0], 4.80`
            val indexedMatch = INDEXED_ROW_REGEX.matchEntire(line)
            if (indexedMatch != null) {
                val timeIndex = indexedMatch.groupValues[1].toIntOrNull()
                val rawValue = indexedMatch.groupValues[2].trim().toDoubleOrNull()
                val targetVar = currentBlock
                if (!ignoringBlock && targetVar != null && timeIndex != null && isValidValue(rawValue)) {
                    seriesByVar.getOrPut(targetVar) { mutableMapOf() }[timeIndex] = rawValue!!
                }
                continue
            }

            // Header line or inline comma-separated array
            val commaIdx = line.indexOf(',')
            if (commaIdx > 0) {
                val headerToken = line.substring(0, commaIdx).trim()
                val remainder = line.substring(commaIdx + 1).trim()

                if (headerToken == "time" || headerToken.endsWith(".time")) {
                    val isTopLevelTime = headerToken == "time"
                    currentBlock = null
                    ignoringBlock = false
                    if (remainder.startsWith("[")) {
                        // GDS header: `time, [120]`
                        expectingTimeValues = isTopLevelTime
                        expectingFallbackTimeValues = !isTopLevelTime && fallbackTimes.isEmpty()
                    } else {
                        // Hyrax inline: `time, 739961.3958, 739961.4375, ...`
                        val parsed = parseCommaDoubles(remainder)
                        if (isTopLevelTime) {
                            times.addAll(parsed)
                        } else if (fallbackTimes.isEmpty()) {
                            fallbackTimes.addAll(parsed)
                        }
                        expectingTimeValues = false
                        expectingFallbackTimeValues = false
                    }
                    continue
                }

                if (headerToken.endsWith(".lev") ||
                    headerToken.endsWith(".lat") ||
                    headerToken.endsWith(".lon")
                ) {
                    currentBlock = null
                    expectingTimeValues = false
                    expectingFallbackTimeValues = false
                    ignoringBlock = true
                    continue
                }

                val canonical = canonicalVariableName(headerToken)
                if (canonical != null) {
                    currentBlock = canonical
                    expectingTimeValues = false
                    expectingFallbackTimeValues = false
                    ignoringBlock = false
                    if (!remainder.startsWith("[")) {
                        // Possibly inline values if any
                        remainder.toDoubleOrNull()?.let { v ->
                            if (isValidValue(v)) {
                                seriesByVar.getOrPut(canonical) { mutableMapOf() }[0] = v
                            }
                        }
                    }
                    continue
                }
            }

            if (expectingTimeValues) {
                times.addAll(parseCommaDoubles(line))
                continue
            }
            if (expectingFallbackTimeValues) {
                fallbackTimes.addAll(parseCommaDoubles(line))
                continue
            }
        }

        val activeTimes = if (times.isNotEmpty()) times else fallbackTimes
        if (activeTimes.isEmpty()) {
            return AirQualityWrapper()
        }

        val pm25Map = seriesByVar["pm25_rh35"].orEmpty()
        val pm10Map = seriesByVar["pm10_rh35"].orEmpty()
        val o3Map = seriesByVar["o3"].orEmpty()
        val no2Map = seriesByVar["no2"].orEmpty()
        val so2Map = seriesByVar["so2"].orEmpty()
        val coMap = seriesByVar["co"].orEmpty()

        val hourlyForecast = linkedMapOf<Date, AirQuality>()
        for (i in activeTimes.indices) {
            val gradsDay = activeTimes[i]
            if (!gradsDay.isFinite() || gradsDay >= FILL_THRESHOLD) continue

            val pm25 = pm25Map[i]?.takeIf { isValidValue(it) }
            val pm10 = pm10Map[i]?.takeIf { isValidValue(it) }
            val o3 = o3Map[i]?.let { molPerMolToUgM3(it, MW_O3) }
            val no2 = no2Map[i]?.let { molPerMolToUgM3(it, MW_NO2) }
            val so2 = so2Map[i]?.let { molPerMolToUgM3(it, MW_SO2) }
            val co = coMap[i]?.let { molPerMolToUgM3(it, MW_CO) }

            val airQuality = AirQuality(
                pM25 = pm25?.microgramsPerCubicMeter,
                pM10 = pm10?.microgramsPerCubicMeter,
                sO2 = so2?.microgramsPerCubicMeter,
                nO2 = no2?.microgramsPerCubicMeter,
                o3 = o3?.microgramsPerCubicMeter,
                cO = co?.microgramsPerCubicMeter
            )
            if (airQuality.isValid) {
                val timestampMs = gradsDayToAlignedHourEpochMs(gradsDay)
                hourlyForecast[Date(timestampMs)] = airQuality
            }
        }

        if (hourlyForecast.isEmpty()) {
            return AirQualityWrapper()
        }

        val current = hourlyForecast.entries
            .minByOrNull { abs(it.key.time - nowEpochMs) }
            ?.takeIf { abs(it.key.time - nowEpochMs) <= CURRENT_NEAREST_TOLERANCE_MS }
            ?.value

        return AirQualityWrapper(
            current = current,
            hourlyForecast = hourlyForecast
        )
    }

    private fun canonicalVariableName(token: String): String? {
        val base = token.substringAfterLast('.').lowercase()
        return when (base) {
            "pm25_rh35", "pm10_rh35", "o3", "no2", "so2", "co" -> base
            else -> null
        }
    }

    private fun parseCommaDoubles(text: String): List<Double> {
        return text.split(',')
            .mapNotNull { part ->
                part.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it < FILL_THRESHOLD }
            }
    }
}
