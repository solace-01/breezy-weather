package org.breezyweather.sources.personal.aqi

import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.breezyweather.common.utils.ISO8601Utils
import org.breezyweather.domain.weather.model.getIndex
import org.junit.jupiter.api.Test

class NasaGeosCfAsciiParserTest {

    private fun readFixture(name: String): String {
        return requireNotNull(javaClass.getResourceAsStream("/personal/fixtures/$name")) {
            "Missing fixture: $name"
        }.bufferedReader().use { it.readText() }
    }

    @Test
    fun `maps Sto Tomas coordinates to verified GEOS-CF 0_25 degree indices`() {
        NasaGeosCfAsciiParser.latToIndex(14.11) shouldBe 416
        NasaGeosCfAsciiParser.lonToIndex(121.14) shouldBe 1205

        // Boundary & wrap-around checks
        NasaGeosCfAsciiParser.latToIndex(-95.0) shouldBe 0
        NasaGeosCfAsciiParser.latToIndex(95.0) shouldBe 720
        NasaGeosCfAsciiParser.lonToIndex(-180.0) shouldBe 0
        NasaGeosCfAsciiParser.lonToIndex(180.0) shouldBe 0

        val url = NasaGeosCfAsciiParser.buildAsciiUrl(14.11, 121.14, steps = 120)
        url shouldContain "pm25_rh35[0:119][0:0][416:416][1205:1205]"
        url shouldContain "co[0:119][0:0][416:416][1205:1205]"

        val probeUrl = NasaGeosCfAsciiParser.buildTimeProbeUrl(14.11, 121.14)
        probeUrl shouldContain "pm25_rh35[0:0][0:0][416:416][1205:1205]"
    }

    @Test
    fun `converts GrADS days to UTC top-of-hour aligned timestamps`() {
        val rawSec = NasaGeosCfAsciiParser.gradsDayToUnixSeconds(739961.3958333334)
        rawSec shouldBe ISO8601Utils.parse("2026-12-10T09:30:00Z").time / 1000L

        val alignedMs = NasaGeosCfAsciiParser.gradsDayToAlignedHourEpochMs(739961.3958333334)
        alignedMs shouldBe ISO8601Utils.parse("2026-12-10T09:00:00Z").time
    }

    @Test
    fun `parses GDS multiline ASCII, converts mol per mol gases, and skips 1E15 fill step`() {
        val nowMs = ISO8601Utils.parse("2026-12-10T10:15:00Z").time
        val wrapper = NasaGeosCfAsciiParser.parse(
            asciiBody = readFixture("nasa_geos_cf_gds_sample.ascii"),
            nowEpochMs = nowMs
        )

        val hourly = wrapper.hourlyForecast.shouldNotBeNull()
        // Step [2] has 1.0E15 fill values across all variables, so 3 valid steps remain.
        hourly shouldHaveSize 3

        // Verify exact floating-point mol/mol -> ug/m3 unit conversion
        NasaGeosCfAsciiParser.molPerMolToUgM3(1.775e-8, 48.0).shouldNotBeNull() shouldBe (34.85 plusOrMinus 0.05)
        NasaGeosCfAsciiParser.molPerMolToUgM3(2.023e-9, 46.01).shouldNotBeNull() shouldBe (3.81 plusOrMinus 0.05)
        NasaGeosCfAsciiParser.molPerMolToUgM3(1.462e-9, 64.04).shouldNotBeNull() shouldBe (3.83 plusOrMinus 0.05)
        NasaGeosCfAsciiParser.molPerMolToUgM3(8.551e-8, 28.01).shouldNotBeNull() shouldBe (97.96 plusOrMinus 0.1)

        val firstKey = ISO8601Utils.parse("2026-12-10T09:00:00Z")
        val first = hourly[firstKey].shouldNotBeNull()
        // Breezy's PollutantConcentration quantizes stored concentrations to integer ug/m3.
        first.pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (5.0 plusOrMinus 0.01)
        first.pM10?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (28.0 plusOrMinus 0.01)
        first.o3?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (35.0 plusOrMinus 0.01)
        first.nO2?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (4.0 plusOrMinus 0.01)
        first.sO2?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (4.0 plusOrMinus 0.01)
        first.cO?.inMilligramsPerCubicMeter.shouldNotBeNull() shouldBe (0.098 plusOrMinus 0.005)
        first.getIndex().shouldNotBeNull()

        // Step [2] (11:00Z) should be skipped because all values were 1.0E15 fill
        hourly[ISO8601Utils.parse("2026-12-10T11:00:00Z")].shouldBeNull()

        // Nearest to 10:15Z is 10:00Z (PM2.5 = 6.20 -> 6 ug/m3)
        val current = wrapper.current.shouldNotBeNull()
        current.pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (6.0 plusOrMinus 0.01)
    }

    @Test
    fun `parses Hyrax inline ASCII format`() {
        val wrapper = NasaGeosCfAsciiParser.parse(readFixture("nasa_geos_cf_hyrax_sample.ascii"))
        val hourly = wrapper.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 2

        val h0 = hourly[ISO8601Utils.parse("2026-12-10T09:00:00Z")].shouldNotBeNull()
        h0.pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (19.0 plusOrMinus 0.01)
        h0.pM10?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (35.0 plusOrMinus 0.01)
    }

    @Test
    fun `returns empty wrapper on blank or corrupt input`() {
        NasaGeosCfAsciiParser.parse("").hourlyForecast.orEmpty().shouldBeEmpty()
        NasaGeosCfAsciiParser.parse("Error { code = 400; };").hourlyForecast.orEmpty().shouldBeEmpty()
    }

    @Test
    fun `parses real GDS response with blank lines between rows and repeated time blocks`() {
        val realGdsSnippet = """
            co, [3][1][1][1]
            [0][0][0], 8.5507054E-8


            [1][0][0], 8.8475645E-8


            [2][0][0], 9.1444235E-8



            time, [3]
            739961.3958333334, 739961.4375, 739961.4791666666
            lev, [1]
            72.0
            lat, [1]
            14.0
            lon, [1]
            121.25
            pm25_rh35, [3][1][1][1]
            [0][0][0], 4.8046875


            [1][0][0], 7.125


            [2][0][0], 9.5



            time, [3]
            739961.3958333334, 739961.4375, 739961.4791666666
            lev, [1]
            72.0
            lat, [1]
            14.0
            lon, [1]
            121.25
        """.trimIndent()

        val probeMs = NasaGeosCfAsciiParser.parseProbeStartEpochMs(realGdsSnippet).shouldNotBeNull()
        probeMs shouldBe ISO8601Utils.parse("2026-12-10T09:00:00Z").time

        val nowMs = ISO8601Utils.parse("2026-12-10T11:20:00Z").time
        val wrapper = NasaGeosCfAsciiParser.parse(realGdsSnippet, nowEpochMs = nowMs)

        val hourly = wrapper.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 3
        hourly[ISO8601Utils.parse("2026-12-10T10:00:00Z")].shouldNotBeNull()
            .pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (7.0 plusOrMinus 0.01)
        hourly[ISO8601Utils.parse("2026-12-10T11:00:00Z")].shouldNotBeNull()
            .pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (10.0 plusOrMinus 0.01)

        val current = wrapper.current.shouldNotBeNull()
        current.pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (10.0 plusOrMinus 0.01)
        current.getIndex().shouldNotBeNull()
    }

    @Test
    fun `parses Open-Meteo CAMS air quality fallback JSON`() {
        val jsonBody = """
            {
              "current": {
                "pm2_5": 11.4,
                "pm10": 23.8,
                "carbon_monoxide": 210.0,
                "nitrogen_dioxide": 6.5,
                "sulphur_dioxide": 2.1,
                "ozone": 42.0
              },
              "hourly": {
                "time": [1796947200, 1796950800],
                "pm2_5": [10.2, 12.6],
                "pm10": [20.0, 25.0],
                "carbon_monoxide": [200.0, 220.0],
                "nitrogen_dioxide": [5.0, 7.0],
                "sulphur_dioxide": [2.0, 2.5],
                "ozone": [40.0, 44.0]
              }
            }
        """.trimIndent()

        val wrapper = NasaGeosCfAsciiParser.parseOpenMeteoAirQualityFallback(jsonBody)
        wrapper.current.shouldNotBeNull().getIndex().shouldNotBeNull()
        wrapper.hourlyForecast.shouldNotBeNull() shouldHaveSize 2
    }

    @Test
    fun `verifies Sto Tomas live GEOS-CF v2 all 6 pollutants and explains PM10-driven AQI`() {
        val liveStoTomasSnippet = """
            co, [1][1][1][1]
            [0][0][0], 8.690404E-8
            time, [1]
            739963.3958333334
            no2, [1][1][1][1]
            [0][0][0], 2.1682354E-9
            o3, [1][1][1][1]
            [0][0][0], 2.0372681E-8
            pm10_rh35, [1][1][1][1]
            [0][0][0], 61.38
            pm25_rh35, [1][1][1][1]
            [0][0][0], 5.74
            so2, [1][1][1][1]
            [0][0][0], 1.3969839E-9
        """.trimIndent()

        val wrapper = NasaGeosCfAsciiParser.parse(liveStoTomasSnippet)
        val aq = wrapper.current.shouldNotBeNull()
        aq.pM25?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (6.0 plusOrMinus 0.01)
        aq.pM10?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (61.0 plusOrMinus 0.01)
        aq.o3?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (40.0 plusOrMinus 0.01)
        aq.nO2?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (4.0 plusOrMinus 0.01)
        aq.sO2?.inMicrogramsPerCubicMeter.shouldNotBeNull() shouldBe (4.0 plusOrMinus 0.01)
        aq.cO?.inMilligramsPerCubicMeter.shouldNotBeNull() shouldBe (0.100 plusOrMinus 0.005)
        // Overall Plume AQI is driven by PM10 (61 ug/m3 -> ~73) even when PM2.5 is ~6 ug/m3 (~23)
        aq.getIndex(org.breezyweather.domain.weather.index.PollutantIndex.PM25).shouldNotBeNull() shouldBe 23
        aq.getIndex(org.breezyweather.domain.weather.index.PollutantIndex.PM10).shouldNotBeNull() shouldBe 73
        aq.getIndex().shouldNotBeNull() shouldBe 73
    }
}
