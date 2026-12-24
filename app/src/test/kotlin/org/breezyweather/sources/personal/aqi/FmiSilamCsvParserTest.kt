package org.breezyweather.sources.personal.aqi

import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.util.Date

class FmiSilamCsvParserTest {

    private val sampleCsvBatangas = """
        time,station,latitude[unit="degrees_north"],longitude[unit="degrees_east"],cnc_PM2_5[unit="kg/m3"],cnc_PM10[unit="kg/m3"],vmr_O3_gas[unit="mole/mole"],vmr_NO2_gas[unit="mole/mole"],vmr_SO2_gas[unit="mole/mole"],vmr_CO_gas[unit="mole/mole"],air_dens[unit="kg/m3"]
        2026-12-24T00:00:00Z,GridPointRequestedAt[14.110N_121.140E],14.200,121.200,6.373739E-9,1.2892997E-8,1.8626451E-8,4.0745363E-9,2.0081643E-9,1.4901161E-7,1.171875
        2026-12-24T01:00:00Z,GridPointRequestedAt[14.110N_121.140E],14.200,121.200,6.199116E-9,1.207809E-8,2.028537E-8,3.8417056E-9,2.2992026E-9,1.4901161E-7,1.1699219
        2026-12-24T02:00:00Z,GridPointRequestedAt[14.110N_121.140E],14.200,121.200,5.7625584E-9,1.05646905E-8,2.476736E-8,2.9976945E-9,2.4447218E-9,1.4901161E-7,1.1679688
    """.trimIndent()

    @Test
    fun `buildCsvUrl builds keyless THREDDS NCSS point CSV query with all 6 pollutants and air_dens`() {
        val nowMs = FmiSilamCsvParser.parseUtcIsoToAlignedHourMs("2026-12-24T10:00:00Z").shouldNotBeNull()
        val url = FmiSilamCsvParser.buildCsvUrl(
            latitude = 14.11,
            longitude = 121.14,
            nowEpochMs = nowMs,
            pastHours = 6,
            futureHours = 48
        )

        url shouldContain FmiSilamCsvParser.BASE_NCSS_URL
        url shouldContain "var=cnc_PM2_5"
        url shouldContain "var=cnc_PM10"
        url shouldContain "var=vmr_O3_gas"
        url shouldContain "var=vmr_NO2_gas"
        url shouldContain "var=vmr_SO2_gas"
        url shouldContain "var=vmr_CO_gas"
        url shouldContain "var=air_dens"
        url shouldContain "latitude=14.1100"
        url shouldContain "longitude=121.1400"
        url shouldContain "time_start=2026-12-24T04:00:00Z"
        url shouldContain "time_end=2026-12-26T10:00:00Z"
        url shouldContain "accept=csv"
    }

    @Test
    fun `parseCsv converts Batangas-Laguna SILAM kg-m3 and vmr columns accurately into Breezy AirQuality`() {
        val t0Ms = FmiSilamCsvParser.parseUtcIsoToAlignedHourMs("2026-12-24T00:00:00Z").shouldNotBeNull()
        val parsed = FmiSilamCsvParser.parseCsv(sampleCsvBatangas, nowEpochMs = t0Ms + 20 * 60_000L)

        val hourly = parsed.hourlyForecast.shouldNotBeNull()
        hourly shouldHaveSize 3

        val first = hourly[Date(t0Ms)].shouldNotBeNull()
        // Verify exact floating-point unit conversions (kg/m3 -> ug/m3 and vmr -> ug/m3)
        FmiSilamCsvParser.kgPerM3ToUgPerM3(6.373739E-9)!! shouldBe (6.373739 plusOrMinus 1e-4)
        FmiSilamCsvParser.vmrToUgPerM3(1.8626451E-8, 48.0, 1.171875)!! shouldBe (36.17 plusOrMinus 0.1)
        // Breezy PollutantConcentration stores whole ug/m3 as Long (rounds to nearest integer ug/m3)
        first.pM25!!.inMicrogramsPerCubicMeter shouldBe (6.0 plusOrMinus 1.0)
        first.pM10!!.inMicrogramsPerCubicMeter shouldBe (13.0 plusOrMinus 1.0)
        first.o3!!.inMicrogramsPerCubicMeter shouldBe (36.0 plusOrMinus 1.0)
        first.nO2!!.inMicrogramsPerCubicMeter shouldBe (8.0 plusOrMinus 1.0)
        first.sO2!!.inMicrogramsPerCubicMeter shouldBe (5.0 plusOrMinus 1.0)
        first.cO!!.inMilligramsPerCubicMeter shouldBe (0.169 plusOrMinus 0.005)

        val current = parsed.current.shouldNotBeNull()
        current.pM25!!.inMicrogramsPerCubicMeter shouldBe (6.0 plusOrMinus 1.0)
    }

    @Test
    fun `parseCsv rejects NetCDF fill values and handles missing air_dens cleanly`() {
        val csvWithFill = """
            time,station,latitude[unit="degrees_north"],longitude[unit="degrees_east"],cnc_PM2_5[unit="kg/m3"],cnc_PM10[unit="kg/m3"],vmr_O3_gas[unit="mole/mole"],air_dens[unit="kg/m3"]
            2026-12-24T00:00:00Z,GridPoint,14.200,121.200,-1.74483046E9,1.0E-8,2.0E-8,NaN
        """.trimIndent()
        val t0Ms = FmiSilamCsvParser.parseUtcIsoToAlignedHourMs("2026-12-24T00:00:00Z").shouldNotBeNull()
        val parsed = FmiSilamCsvParser.parseCsv(csvWithFill, nowEpochMs = t0Ms)

        val first = parsed.hourlyForecast.shouldNotBeNull()[Date(t0Ms)].shouldNotBeNull()
        first.pM25.shouldBeNull()
        first.pM10!!.inMicrogramsPerCubicMeter shouldBe (10.0 plusOrMinus 1e-4)
        // Fallback standard air density 1.184 kg/m3 -> 2e-8 * (48 / 28.9647) * 1.184 * 1e9 ≈ 39.24 ug/m3 (stored as 39 ug/m3)
        FmiSilamCsvParser.vmrToUgPerM3(2.0E-8, 48.0, null)!! shouldBe (39.24 plusOrMinus 0.2)
        first.o3!!.inMicrogramsPerCubicMeter shouldBe (39.0 plusOrMinus 1.0)
    }

    @Test
    fun `parseCsv returns empty wrapper on HTML error page or blank response`() {
        FmiSilamCsvParser.parseCsv("").hourlyForecast.shouldBeNull()
        FmiSilamCsvParser.parseCsv("<html><body>500 Server Error</body></html>").hourlyForecast.shouldBeNull()
    }
}
