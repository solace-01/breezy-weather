package org.breezyweather.personal.alerts

import android.content.Context
import android.content.SharedPreferences
import breezyweather.data.location.LocationRepository
import breezyweather.data.weather.WeatherRepository
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.AirQuality
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.breezyweather.common.source.Source
import org.breezyweather.personal.aqi.LiveAqiProvider
import org.breezyweather.personal.aqi.LiveAqiRepository
import org.breezyweather.personal.aqi.LiveAqiStationReading
import org.breezyweather.sources.SourceManager
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.microgramsPerCubicMeter
import org.breezyweather.unit.pollutant.PollutantConcentration.Companion.milligramsPerCubicMeter
import org.junit.jupiter.api.Test
import java.util.Calendar
import java.util.TimeZone

class ThresholdAlertEvaluatorTest {

    private val manilaTz = TimeZone.getTimeZone("Asia/Manila")
    private val hourMs = ThresholdAlertEvaluator.HOUR_MS

    private fun manilaEpoch(
        hour: Int,
        minute: Int = 0,
        dayOfMonth: Int = 12,
    ): Long {
        return Calendar.getInstance(manilaTz).apply {
            set(2026, Calendar.DECEMBER, dayOfMonth, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun baseConfig(
        locationId: String = "14.11&121.14&panahon_atmo",
        enabled: Boolean = true,
        rainMatchMode: RainMatchMode = RainMatchMode.EITHER,
        rainProbThresholdPct: Int = 70,
        rainIntensityThresholdMmH: Double = 5.0,
        uvThreshold: Double = 8.0,
        aqiThresholdUs: Int = 100,
        includeLiveNearbyAqi: Boolean = true,
        cooldownHours: Int = 6,
    ) = LocationAlertConfig(
        locationId = locationId,
        enabled = enabled,
        rainEnabled = true,
        rainMatchMode = rainMatchMode,
        rainProbThresholdPct = rainProbThresholdPct,
        rainIntensityThresholdMmH = rainIntensityThresholdMmH,
        uvEnabled = true,
        uvThreshold = uvThreshold,
        aqiEnabled = true,
        aqiThresholdUs = aqiThresholdUs,
        includeLiveNearbyAqi = includeLiveNearbyAqi,
        cooldownHours = cooldownHours
    )

    @Test
    fun `current hour rain, current UV, current AQI, and live nearby AQI trigger immediately`() {
        val nowMs = manilaEpoch(hour = 12, minute = 20)
        val currentHourStartMs = manilaEpoch(hour = 12, minute = 0)

        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "PAGASA PANaHON (Atmo AI)",
            aqiModelName = "NASA GEOS-CF v2",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            currentUvIndex = 9.2,
            currentUsAqi = 112,
            liveNearbyUsAqi = 138,
            liveNearbyStationName = "Calamba Station",
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = currentHourStartMs,
                    precipitationProbPct = 85.0,
                    precipitationIntensityMmH = 12.4,
                    uvIndex = 7.5,
                    usAqi = 95
                )
            )
        )

        val triggers = ThresholdAlertEvaluator.evaluate(input, baseConfig("loc1")) { null }
        triggers shouldHaveSize 3

        val byMetric = triggers.associateBy { it.metricType }
        byMetric.keys shouldContainExactlyInAnyOrder setOf(
            ThresholdMetricType.RAIN,
            ThresholdMetricType.UV,
            ThresholdMetricType.AQI
        )

        val rain = byMetric[ThresholdMetricType.RAIN]!!
        rain.isCurrent shouldBe true
        rain.peakValue shouldBe 12.4
        rain.secondaryPeakValue shouldBe 85.0
        rain.peakTimestampEpochMs shouldBe currentHourStartMs
        rain.suppressedByCooldown shouldBe false

        val uv = byMetric[ThresholdMetricType.UV]!!
        uv.isCurrent shouldBe true
        uv.peakValue shouldBe 9.2
        uv.peakTimestampEpochMs shouldBe nowMs

        val aqi = byMetric[ThresholdMetricType.AQI]!!
        aqi.isCurrent shouldBe true
        aqi.isLiveAqiStation shouldBe true
        aqi.peakValue shouldBe 138.0
        aqi.modelName shouldBe "Live: Calamba Station"
    }

    @Test
    fun `plus 11h hourly forecast triggers Rain, UV, and AQI with exact peak timestamp`() {
        val nowMs = manilaEpoch(hour = 4, minute = 0)
        val plus11h = nowMs + 11L * hourMs

        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = nowMs + 3L * hourMs,
                    precipitationProbPct = 40.0,
                    precipitationIntensityMmH = 1.2,
                    uvIndex = 4.0,
                    usAqi = 60
                ),
                HourlyAlertPoint(
                    timestampEpochMs = plus11h,
                    precipitationProbPct = 85.0,
                    precipitationIntensityMmH = 12.4,
                    uvIndex = 10.5,
                    usAqi = 142
                )
            )
        )

        val triggers = ThresholdAlertEvaluator.evaluate(input, baseConfig("loc1")) { null }
        triggers shouldHaveSize 3
        triggers.forEach { trigger ->
            trigger.isCurrent shouldBe false
            trigger.peakTimestampEpochMs shouldBe plus11h
            trigger.suppressedByCooldown shouldBe false
        }
    }

    @Test
    fun `plus 12h boundary is included while plus 13h and past minus 2h entries are ignored`() {
        val nowMs = manilaEpoch(hour = 10, minute = 0)
        val minus2h = nowMs - 2L * hourMs
        val plus12h = nowMs + 12L * hourMs
        val plus13h = nowMs + 13L * hourMs

        val inputOutside = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = minus2h,
                    precipitationProbPct = 95.0,
                    precipitationIntensityMmH = 25.0,
                    uvIndex = 12.0,
                    usAqi = 200
                ),
                HourlyAlertPoint(
                    timestampEpochMs = plus13h,
                    precipitationProbPct = 99.0,
                    precipitationIntensityMmH = 30.0,
                    uvIndex = 13.0,
                    usAqi = 250
                )
            )
        )

        ThresholdAlertEvaluator.evaluate(inputOutside, baseConfig("loc1")) { null }.shouldBeEmpty()

        val inputAtBoundary = inputOutside.copy(
            hourlyPoints = inputOutside.hourlyPoints + HourlyAlertPoint(
                timestampEpochMs = plus12h,
                precipitationProbPct = 80.0,
                precipitationIntensityMmH = 6.0,
                uvIndex = 8.5,
                usAqi = 105
            )
        )

        val triggers = ThresholdAlertEvaluator.evaluate(inputAtBoundary, baseConfig("loc1")) { null }
        triggers shouldHaveSize 3
        triggers.forEach { it.peakTimestampEpochMs shouldBe plus12h }
    }

    @Test
    fun `rain match mode EITHER vs BOTH evaluates probability and intensity accurately`() {
        val nowMs = manilaEpoch(hour = 12, minute = 0)
        val plus2h = nowMs + 2L * hourMs

        val probOnlyInput = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus2h,
                    precipitationProbPct = 80.0,
                    precipitationIntensityMmH = 1.5
                )
            )
        )

        ThresholdAlertEvaluator.evaluate(
            probOnlyInput,
            baseConfig("loc1", rainMatchMode = RainMatchMode.EITHER)
        ) { null } shouldHaveSize 1

        ThresholdAlertEvaluator.evaluate(
            probOnlyInput,
            baseConfig("loc1", rainMatchMode = RainMatchMode.BOTH)
        ) { null }.shouldBeEmpty()

        val bothInput = probOnlyInput.copy(
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus2h,
                    precipitationProbPct = 80.0,
                    precipitationIntensityMmH = 7.2
                )
            )
        )
        val bothTriggers = ThresholdAlertEvaluator.evaluate(
            bothInput,
            baseConfig("loc1", rainMatchMode = RainMatchMode.BOTH)
        ) { null }
        bothTriggers shouldHaveSize 1
        bothTriggers.first().peakValue shouldBe 7.2
        bothTriggers.first().secondaryPeakValue shouldBe 80.0
    }

    @Test
    fun `cooldown suppresses repeat alert within cooldown window and re-notifies after cooldown expires`() {
        val t0 = manilaEpoch(hour = 8, minute = 0)
        val plus3h = t0 + 3L * hourMs
        val plus6h = t0 + 6L * hourMs

        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = plus3h,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus3h + hourMs,
                    precipitationProbPct = 80.0,
                    precipitationIntensityMmH = 6.5,
                    uvIndex = 8.5,
                    usAqi = 115
                )
            )
        )

        val cooldownMap = mapOf(
            ThresholdMetricType.RAIN to AlertCooldownRecord(
                lastNotifiedEpochMs = t0,
                lastPeakValue = 6.0,
                lastSecondaryPeakValue = 75.0
            ),
            ThresholdMetricType.UV to AlertCooldownRecord(
                lastNotifiedEpochMs = t0,
                lastPeakValue = 8.0
            ),
            ThresholdMetricType.AQI to AlertCooldownRecord(
                lastNotifiedEpochMs = t0,
                lastPeakValue = 110.0
            )
        )

        // Within 6h cooldown (3h elapsed) and without significant jump -> all suppressed
        val suppressedTriggers = ThresholdAlertEvaluator.evaluate(
            input,
            baseConfig("loc1", cooldownHours = 6)
        ) { cooldownMap[it] }
        suppressedTriggers shouldHaveSize 3
        suppressedTriggers.forEach {
            it.suppressedByCooldown shouldBe true
            it.severityJumpOverride shouldBe false
        }

        // At 6h boundary (6h elapsed >= 6h cooldown) -> all active again
        val expiredInput = input.copy(
            nowEpochMs = plus6h,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus6h + hourMs,
                    precipitationProbPct = 80.0,
                    precipitationIntensityMmH = 6.5,
                    uvIndex = 8.5,
                    usAqi = 115
                )
            )
        )
        val activeTriggers = ThresholdAlertEvaluator.evaluate(
            expiredInput,
            baseConfig("loc1", cooldownHours = 6)
        ) { cooldownMap[it] }
        activeTriggers shouldHaveSize 3
        activeTriggers.forEach {
            it.suppressedByCooldown shouldBe false
            it.severityJumpOverride shouldBe false
        }
    }

    @Test
    fun `cooldown is isolated per metric type`() {
        val t0 = manilaEpoch(hour = 8, minute = 0)
        val plus2h = t0 + 2L * hourMs
        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = plus2h,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus2h + hourMs,
                    precipitationProbPct = 85.0,
                    precipitationIntensityMmH = 8.0,
                    uvIndex = 9.0
                )
            )
        )

        // Only RAIN has an active cooldown; UV should still fire
        val triggers = ThresholdAlertEvaluator.evaluate(input, baseConfig("loc1")) { metric ->
            if (metric == ThresholdMetricType.RAIN) {
                AlertCooldownRecord(lastNotifiedEpochMs = t0, lastPeakValue = 7.5, lastSecondaryPeakValue = 80.0)
            } else {
                null
            }
        }.associateBy { it.metricType }

        triggers[ThresholdMetricType.RAIN]!!.suppressedByCooldown shouldBe true
        triggers[ThresholdMetricType.UV]!!.suppressedByCooldown shouldBe false
    }

    @Test
    fun `severity jump overrides cooldown across Rain intensity, Rain prob, UV, and AQI`() {
        val t0 = manilaEpoch(hour = 9, minute = 0)
        val plus2h = t0 + 2L * hourMs

        val cooldownMap = mapOf(
            ThresholdMetricType.RAIN to AlertCooldownRecord(
                lastNotifiedEpochMs = t0,
                lastPeakValue = 6.0,
                lastSecondaryPeakValue = 70.0
            ),
            ThresholdMetricType.UV to AlertCooldownRecord(
                lastNotifiedEpochMs = t0,
                lastPeakValue = 8.0
            ),
            ThresholdMetricType.AQI to AlertCooldownRecord(
                lastNotifiedEpochMs = t0,
                lastPeakValue = 105.0
            )
        )

        // Rain intensity jump (+6.4 mm/h >= +5.0 and >= 1.5x), UV jump (+2.5 >= +2.0), AQI jump (+55 >= +50)
        val jumpedInput = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = plus2h,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus2h + hourMs,
                    precipitationProbPct = 75.0,
                    precipitationIntensityMmH = 12.4,
                    uvIndex = 10.5,
                    usAqi = 160
                )
            )
        )

        val triggers = ThresholdAlertEvaluator.evaluate(
            jumpedInput,
            baseConfig("loc1", cooldownHours = 6)
        ) { cooldownMap[it] }
        triggers shouldHaveSize 3
        triggers.forEach {
            it.suppressedByCooldown shouldBe false
            it.severityJumpOverride shouldBe true
        }

        // Rain probability jump (+25% >= +20%) without intensity jump also overrides cooldown
        val probJumpInput = jumpedInput.copy(
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus2h + hourMs,
                    precipitationProbPct = 95.0,
                    precipitationIntensityMmH = 6.5
                )
            )
        )
        val probJumpTrigger = ThresholdAlertEvaluator.evaluate(
            probJumpInput,
            baseConfig("loc1", cooldownHours = 6)
        ) { cooldownMap[it] }.single()
        probJumpTrigger.suppressedByCooldown shouldBe false
        probJumpTrigger.severityJumpOverride shouldBe true
    }

    @Test
    fun `disabled config or disabled individual metric emits no triggers`() {
        val nowMs = manilaEpoch(hour = 12, minute = 0)
        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            forecastModelName = "Atmo AI",
            aqiModelName = "NASA GEOS-CF",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            currentUvIndex = 12.0,
            currentUsAqi = 200,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = nowMs + hourMs,
                    precipitationProbPct = 95.0,
                    precipitationIntensityMmH = 20.0
                )
            )
        )

        ThresholdAlertEvaluator.evaluate(input, baseConfig("loc1", enabled = false)) { null }
            .shouldBeEmpty()

        val rainOnlyConfig = baseConfig("loc1").copy(uvEnabled = false, aqiEnabled = false)
        val triggers = ThresholdAlertEvaluator.evaluate(input, rainOnlyConfig) { null }
        triggers shouldHaveSize 1
        triggers.first().metricType shouldBe ThresholdMetricType.RAIN
    }

    @Test
    fun `UsAqiCalculator computes expected US EPA AQI values and live station fallback`() {
        // 2024 US EPA PM2.5 Good ceiling is 9.0 µg/m³ (AQI 50), 9.1 µg/m³ enters Moderate (AQI 51)
        UsAqiCalculator.computeUsAqi(pm25UgM3 = 9.0) shouldBe 50
        UsAqiCalculator.computeUsAqi(pm25UgM3 = 9.1) shouldBe 51
        // PM2.5 = 35.4 µg/m³ is the exact upper boundary of Moderate (100)
        UsAqiCalculator.computeUsAqi(pm25UgM3 = 35.4) shouldBe 100
        // PM2.5 = 55.4 µg/m³ is the upper boundary of USG (150)
        UsAqiCalculator.computeUsAqi(pm25UgM3 = 55.4) shouldBe 150

        val airQuality = AirQuality(
            pM25 = 40.0.microgramsPerCubicMeter,
            pM10 = 40.0.microgramsPerCubicMeter,
            cO = 1.0.milligramsPerCubicMeter
        )
        val computed = UsAqiCalculator.computeUsAqi(airQuality)
        computed.shouldNotBeNull()
        computed shouldBeGreaterThanOrEqual 110
        computed shouldBeLessThanOrEqual 115

        val stationWithDirectUs = LiveAqiStationReading(
            provider = LiveAqiProvider.WAQI,
            stationId = "s1",
            stationName = "Calamba",
            latitude = 14.2,
            longitude = 121.1,
            distanceKm = 10.0,
            breezyAqi = 60,
            usEpaAqi = 128
        )
        UsAqiCalculator.fromLiveStation(stationWithDirectUs) shouldBe 128

        val stationPlumeOnly = LiveAqiStationReading(
            provider = LiveAqiProvider.IQAIR,
            stationId = "s2",
            stationName = "Batangas",
            latitude = 13.8,
            longitude = 121.0,
            distanceKm = 25.0,
            breezyAqi = 50,
            usEpaAqi = null
        )
        UsAqiCalculator.fromLiveStation(stationPlumeOnly) shouldBe 100
    }

    @Test
    fun `notification body formatting includes location, model, metric, peak, and exact time window`() {
        val futureTrigger = ThresholdAlertTrigger(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            metricType = ThresholdMetricType.RAIN,
            modelName = "Atmo AI",
            peakValue = 12.4,
            secondaryPeakValue = 85.0,
            peakTimestampEpochMs = manilaEpoch(hour = 15, minute = 0),
            isCurrent = false
        )
        ThresholdAlertEvaluator.formatNotificationBody(futureTrigger, "3:00 PM") shouldBe
            "Sto. Tomas (Atmo AI): Heavy rain expected (12.4 mm/h, 85%) around 3:00 PM — within 12h"

        val currentUvTrigger = ThresholdAlertTrigger(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            metricType = ThresholdMetricType.UV,
            modelName = "Open-Meteo",
            peakValue = 9.5,
            peakTimestampEpochMs = manilaEpoch(hour = 12, minute = 0),
            isCurrent = true
        )
        ThresholdAlertEvaluator.formatNotificationBody(currentUvTrigger, "12:00 PM") shouldBe
            "Sto. Tomas (Open-Meteo): Very high UV right now (UV 9.5)"
    }

    @Test
    fun `contiguous window, matchedRuleText, BigTextStyle copy, and computeNext12hPeaks work cleanly`() {
        val nowMs = manilaEpoch(hour = 12, minute = 0)
        val h3 = nowMs + 3L * hourMs
        val h4 = nowMs + 4L * hourMs
        val h5 = nowMs + 5L * hourMs

        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Santo Tomas",
            forecastModelName = "PAGASA PANaHON (Atmo AI)",
            aqiModelName = "NASA GEOS-CF v2",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            currentUvIndex = 6.5,
            liveNearbyUsAqi = 88,
            hourlyPoints = listOf(
                HourlyAlertPoint(h3, precipitationProbPct = 75.0, precipitationIntensityMmH = 6.0, uvIndex = 7.0, usAqi = 55),
                HourlyAlertPoint(h4, precipitationProbPct = 85.0, precipitationIntensityMmH = 12.4, uvIndex = 5.0, usAqi = 60),
                HourlyAlertPoint(h5, precipitationProbPct = 70.0, precipitationIntensityMmH = 5.5, uvIndex = 3.0, usAqi = 50)
            )
        )

        val peaks = ThresholdAlertEvaluator.computeNext12hPeaks(input)
        peaks.hasWeatherData shouldBe true
        peaks.maxRainMmH shouldBe 12.4
        peaks.maxRainProbPct shouldBe 85
        peaks.maxUv shouldBe 7.0
        peaks.maxUsAqi shouldBe 88

        val triggers = ThresholdAlertEvaluator.evaluate(input, baseConfig("loc1")) { null }
        val rain = triggers.single()
        rain.windowStartEpochMs shouldBe h3
        rain.windowEndEpochMs shouldBe h5
        rain.matchedRuleText shouldBe "Threshold: ≥ 5.0 mm/h within 12h"

        ThresholdAlertEvaluator.formatCollapsedSummary(rain, "4:00 PM") shouldBe
            "Heavy rain (12.4 mm/h · 85%) around 4:00 PM"
        ThresholdAlertEvaluator.formatExpandedBody(rain, "3 PM – 5 PM") shouldBe
            "PAGASA Atmo AI: 12.4 mm/h · 3 PM – 5 PM\nSee full forecast for Santo Tomas"
    }

    @Test
    fun `shouldShowOngoingEndTime shows end time for ongoing multi-hour events only`() {
        val t0 = manilaEpoch(hour = 13, minute = 0)
        val ongoingRain = ThresholdAlertTrigger(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            metricType = ThresholdMetricType.RAIN,
            modelName = "Atmo AI",
            peakValue = 8.0,
            peakTimestampEpochMs = t0,
            isCurrent = true,
            windowStartEpochMs = t0,
            windowEndEpochMs = t0 + 3L * hourMs
        )
        ThresholdAlertEvaluator.shouldShowOngoingEndTime(ongoingRain) shouldBe true

        val liveAqiSinglePoint = ThresholdAlertTrigger(
            locationId = "loc1",
            locationName = "Sto. Tomas",
            metricType = ThresholdMetricType.AQI,
            modelName = "Live: Calamba",
            peakValue = 120.0,
            peakTimestampEpochMs = t0 + 60_000L,
            isCurrent = true,
            isLiveAqiStation = true,
            windowStartEpochMs = t0 + 60_000L,
            windowEndEpochMs = t0 + 60_000L + hourMs
        )
        ThresholdAlertEvaluator.shouldShowOngoingEndTime(liveAqiSinglePoint) shouldBe false

        ThresholdAlertEvaluator.shouldShowOngoingEndTime(ongoingRain.copy(isCurrent = false)) shouldBe false
    }

    @Test
    fun `ThresholdAlertRunner ignores empty alerts without clobbering status and falls back on blank airQualitySource`() =
        runBlocking {
            val prefsMap = mutableMapOf<String, String?>()
            val editor = mockk<SharedPreferences.Editor>(relaxed = true) {
                every { putString(any(), any()) } answers {
                    prefsMap[firstArg()] = secondArg()
                    this@mockk
                }
                every { putLong(any(), any()) } answers { this@mockk }
            }
            val prefs = mockk<SharedPreferences>(relaxed = true) {
                every { getString(any(), any()) } answers { prefsMap[firstArg()] ?: secondArg() }
                every { getLong(any(), any()) } returns 0L
                every { edit() } returns editor
            }
            val store = ThresholdAlertStore(prefs)
            store.saveLastCheckStatus(1_000L, "Previous clear status")

            val ctx = mockk<Context>(relaxed = true)
            val panahonSource = mockk<Source> {
                every { name } returns "PAGASA PANaHON (Atmo AI)"
            }
            val sourceManager = mockk<SourceManager> {
                every { getSource("panahon_atmo") } returns panahonSource
            }
            val runner = ThresholdAlertRunner(
                context = ctx,
                store = store,
                sourceManager = sourceManager,
                liveAqiRepository = mockk<LiveAqiRepository>(relaxed = true),
                locationRepository = mockk<LocationRepository>(relaxed = true),
                weatherRepository = mockk<WeatherRepository>(relaxed = true)
            )

            val locBlankAqi = Location(
                city = "Sto. Tomas",
                latitude = 14.11,
                longitude = 121.14,
                forecastSource = "panahon_atmo",
                airQualitySource = ""
            )

            // No location has alerts enabled -> should return early without clobbering status
            runner.evaluateAndNotify(listOf(locBlankAqi), nowEpochMs = 2_000L)
            store.getLastCheckStatus().lastSummary shouldBe "Previous clear status"

            // Blank airQualitySource falls back cleanly to forecastSource display name
            runner.resolveAqiSourceDisplayName(locBlankAqi) shouldBe "PAGASA PANaHON (Atmo AI)"
        }

    @Test
    fun `minimum rainfall guard blocks 80pct trace drizzle 0_1 mm unless trace alerts are explicitly allowed`() {
        val nowMs = manilaEpoch(hour = 12, minute = 0)
        val plus2h = nowMs + 2L * hourMs

        val traceInput = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Santo Tomas",
            forecastModelName = "PAGASA PANaHON (Atmo AI)",
            aqiModelName = "NASA GEOS-CF v2",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            rainProbFallbackSourceName = ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = plus2h,
                    precipitationProbPct = 80.0,
                    precipitationIntensityMmH = 0.1
                )
            )
        )

        // Default 0.5 mm/h guard blocks false 80% / 0.1 mm trace drizzle alert
        val blocked = ThresholdAlertEvaluator.evaluate(
            traceInput,
            baseConfig("loc1").copy(rainMinAmountGuardMmH = 0.5)
        ) { null }
        blocked.shouldBeEmpty()

        // Explicitly setting guard = 0.0 allows trace-rain alerts AND attributes Open-Meteo (Fallback) truthfully
        val allowed = ThresholdAlertEvaluator.evaluate(
            traceInput,
            baseConfig("loc1").copy(rainMinAmountGuardMmH = 0.0)
        ) { null }
        allowed shouldHaveSize 1
        val trigger = allowed.single()
        trigger.modelName shouldBe ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL
        trigger.honestSourceAttribution shouldBe
            "Open-Meteo (Fallback) (Rain %) · PAGASA PANaHON (Atmo AI) (mm/h)"
        val expanded = ThresholdAlertEvaluator.formatExpandedBody(trigger, "2 PM – 3 PM")
        expanded.lines() shouldHaveSize 2
        expanded.contains("Threshold:") shouldBe false
        expanded.contains("Mode:") shouldBe false
        expanded.contains("MetNet keyless") shouldBe false
    }

    @Test
    fun `dual-model precipitation alerts evaluate EITHER vs BOTH agree with truthful source attribution`() {
        val nowMs = manilaEpoch(hour = 11, minute = 0)
        val h2pm = nowMs + 3L * hourMs
        val h3pm = nowMs + 4L * hourMs

        val atmoSeries = RainModelSeries(
            modelId = "panahon_atmo",
            modelName = "PAGASA PANaHON (Atmo AI)",
            shortName = "Atmo AI",
            probSourceName = ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL,
            hourlyPoints = listOf(
                HourlyAlertPoint(h2pm, precipitationProbPct = 80.0, precipitationIntensityMmH = 4.2),
                HourlyAlertPoint(h3pm, weatherCode = breezyweather.domain.weather.reference.WeatherCode.CLOUDY)
            )
        )
        val metNetDrySeries = RainModelSeries(
            modelId = "google_metnet",
            modelName = "Google MetNet Global",
            shortName = "MetNet",
            hourlyPoints = listOf(
                HourlyAlertPoint(h2pm, precipitationProbPct = 20.0, precipitationIntensityMmH = 0.3)
            )
        )
        val metNetRainSeries = RainModelSeries(
            modelId = "google_metnet",
            modelName = "Google MetNet Global",
            shortName = "MetNet",
            hourlyPoints = listOf(
                HourlyAlertPoint(h2pm, precipitationProbPct = 75.0, precipitationIntensityMmH = 3.1)
            )
        )

        val disagreeInput = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Santo Tomas",
            forecastModelName = "PAGASA PANaHON (Atmo AI)",
            aqiModelName = "NASA GEOS-CF v2",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            hourlyPoints = atmoSeries.hourlyPoints,
            rainPrimarySeries = atmoSeries,
            rainSecondarySeries = metNetDrySeries,
            rainProbFallbackSourceName = ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL
        )

        // EITHER mode: fires when Atmo warns, displaying BOTH models' peaks in subtitle & expanded view
        val eitherTriggers = ThresholdAlertEvaluator.evaluate(
            disagreeInput,
            baseConfig("loc1").copy(
                rainDualModelMode = DualModelTriggerMode.EITHER,
                rainMinAmountGuardMmH = 0.5
            )
        ) { null }
        eitherTriggers shouldHaveSize 1
        val eitherRain = eitherTriggers.single()
        eitherRain.rainPrimaryReading!!.triggered shouldBe true
        eitherRain.rainSecondaryReading!!.triggered shouldBe false

        val headline = ThresholdAlertEvaluator.formatGoogleHeadline(eitherRain, "2 PM", manilaTz)
        headline shouldBe "Rain around 2 PM, then cloudy"

        val subtitle = ThresholdAlertEvaluator.formatGoogleSubtitle(eitherRain, "2 PM – 3 PM")
        subtitle shouldBe "🌧️ 80% · 4.2 mm/h · Santo Tomas"

        val expanded = ThresholdAlertEvaluator.formatExpandedBody(eitherRain, "2 PM – 3 PM")
        expanded shouldBe "PAGASA Atmo AI: 4.2 mm/h · Google MetNet: 0.3 mm/h\nSee full forecast for Santo Tomas"
        expanded.contains("Threshold:") shouldBe false
        expanded.contains("Mode:") shouldBe false
        expanded.contains("MetNet keyless") shouldBe false

        // BOTH mode: suppressed when only 1 model crosses threshold
        ThresholdAlertEvaluator.evaluate(
            disagreeInput,
            baseConfig("loc1").copy(
                rainDualModelMode = DualModelTriggerMode.BOTH,
                rainMinAmountGuardMmH = 0.5
            )
        ) { null }.shouldBeEmpty()

        // BOTH mode: fires when BOTH Atmo AI and MetNet agree above threshold
        val agreeInput = disagreeInput.copy(rainSecondarySeries = metNetRainSeries)
        val bothTriggers = ThresholdAlertEvaluator.evaluate(
            agreeInput,
            baseConfig("loc1").copy(
                rainDualModelMode = DualModelTriggerMode.BOTH,
                rainMinAmountGuardMmH = 0.5
            )
        ) { null }
        bothTriggers shouldHaveSize 1
        val bothRain = bothTriggers.single()
        ThresholdAlertEvaluator.formatGoogleSubtitle(bothRain, "2 PM – 3 PM") shouldBe
            "🌧️ 80% · 4.2 mm/h (2 models) · Santo Tomas"
        ThresholdAlertEvaluator.formatExpandedBody(bothRain, "2 PM – 3 PM") shouldBe
            "PAGASA Atmo AI: 4.2 mm/h · Google MetNet: 3.1 mm/h\nSee full forecast for Santo Tomas"
    }

    @Test
    fun `Google-style UV, AQI, rounded hours, and keyless model stripping match clean 2-line spec`() {
        val nowMs = manilaEpoch(hour = 8, minute = 0)
        val middayMs = manilaEpoch(hour = 12, minute = 0)
        val oddMinuteMs = manilaEpoch(hour = 13, minute = 39)

        // 13:39 rounds cleanly to 2 PM; 21:06 rounds cleanly to 9 PM / 21:00 (never ugly ":06" minutes!)
        ThresholdAlertEvaluator.formatNaturalHour(oddMinuteMs, manilaTz, twelveHour = true) shouldBe "2 PM"
        val oddEveningMs = manilaEpoch(hour = 21, minute = 6)
        ThresholdAlertEvaluator.formatNaturalHour(oddEveningMs, manilaTz, twelveHour = true) shouldBe "9 PM"
        ThresholdAlertEvaluator.formatNaturalHour(oddEveningMs, manilaTz, twelveHour = false) shouldBe "21:00"
        ThresholdAlertEvaluator.formatNaturalHourWindow(
            manilaEpoch(hour = 11, minute = 0),
            manilaEpoch(hour = 14, minute = 0),
            manilaTz,
            twelveHour = true
        ) shouldBe "11 AM – 2 PM"
        ThresholdAlertEvaluator.humanModelName("Open-Meteo 15m (MetNet keyless)") shouldBe "Open-Meteo"
        ThresholdAlertEvaluator.shortModelLabel("Open-Meteo 15m") shouldBe "Open-Meteo 15m"
        ThresholdAlertEvaluator.shortModelLabel("FMI SILAM Global v6.1") shouldBe "FMI SILAM"

        val input = ThresholdEvaluationInput(
            locationId = "loc1",
            locationName = "Santo Tomas",
            forecastModelName = "PAGASA PANaHON (Atmo AI)",
            aqiModelName = "NASA GEOS-CF v2",
            timeZoneId = manilaTz.id,
            nowEpochMs = nowMs,
            uvFallbackSourceName = ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL,
            hourlyPoints = listOf(
                HourlyAlertPoint(
                    timestampEpochMs = middayMs,
                    uvIndex = 9.2,
                    usAqi = 115
                )
            )
        )

        val triggers = ThresholdAlertEvaluator.evaluate(input, baseConfig("loc1")) { null }
            .associateBy { it.metricType }

        val uv = triggers[ThresholdMetricType.UV]!!
        uv.modelName shouldBe ThresholdAlertRunner.OPEN_METEO_FALLBACK_LABEL
        ThresholdAlertEvaluator.formatGoogleHeadline(uv, "12 PM", manilaTz) shouldBe
            "Very high UV around noon"
        ThresholdAlertEvaluator.formatGoogleSubtitle(uv, "11 AM – 2 PM") shouldBe
            "☀️ UV 9 (Very high) · 11 AM – 2 PM · Santo Tomas"
        ThresholdAlertEvaluator.formatExpandedBody(uv, "11 AM – 2 PM") shouldBe
            "Open-Meteo: UV 9.2 · 11 AM – 2 PM\nSee full forecast for Santo Tomas"

        val aqi = triggers[ThresholdMetricType.AQI]!!
        ThresholdAlertEvaluator.formatGoogleHeadline(aqi, "12 PM", manilaTz) shouldBe
            "Poor air quality expected"
        ThresholdAlertEvaluator.formatGoogleSubtitle(aqi, "12 PM – 1 PM") shouldBe
            "😷 AQI 115 (Unhealthy) · Santo Tomas"
        ThresholdAlertEvaluator.formatExpandedBody(aqi, "12 PM – 1 PM") shouldBe
            "US AQI 115 · NASA GEOS-CF\nSee full forecast for Santo Tomas"
    }
}
