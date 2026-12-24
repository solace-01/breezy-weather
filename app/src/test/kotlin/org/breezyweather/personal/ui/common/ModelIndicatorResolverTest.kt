package org.breezyweather.personal.ui.common

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.breezyweather.common.options.appearance.DetailScreen
import org.breezyweather.personal.fallback.FallbackMetric
import org.junit.jupiter.api.Test

class ModelIndicatorResolverTest {

    private val sourceNames = mapOf(
        "panahon_atmo" to "PAGASA PANaHON (Atmo AI)",
        "google_weathernext" to "Google WeatherNext",
        "google_metnet" to "Google MetNet Global",
        "nasa_geos_cf_aqi" to "NASA GEOS-CF v2",
        "openmeteo" to "Open-Meteo",
        "openmeteo_ensemble_personal" to "Open-Meteo Ensemble"
    )

    private val resolver: (String) -> String? = { id -> sourceNames[id] }

    @Test
    fun `forecast element screens show main forecast model name`() {
        val forecastScreens = listOf(
            DetailScreen.TAG_CONDITIONS,
            DetailScreen.TAG_FEELS_LIKE,
            DetailScreen.TAG_WIND,
            DetailScreen.TAG_UV_INDEX,
            DetailScreen.TAG_HUMIDITY,
            DetailScreen.TAG_PRESSURE,
            DetailScreen.TAG_CLOUD_COVER,
            DetailScreen.TAG_VISIBILITY
        )

        forecastScreens.forEach { screen ->
            val spec = ModelIndicatorResolver.resolve(
                screen = screen,
                forecastSourceId = "panahon_atmo",
                minutelySourceId = "google_metnet",
                airQualitySourceId = "nasa_geos_cf_aqi",
                resolveSourceName = resolver
            )
            val single = spec.shouldBeInstanceOf<ModelIndicatorSpec.SingleModel>()
            single.modelName shouldBe "PAGASA PANaHON (Atmo AI)"
            single.formatDefault() shouldBe "Model: PAGASA PANaHON (Atmo AI)"
        }
    }

    @Test
    fun `precipitation page shows forecast plus nowcast when minutely differs`() {
        val spec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_PRECIPITATION,
            forecastSourceId = "openmeteo",
            minutelySourceId = "google_metnet",
            airQualitySourceId = null,
            resolveSourceName = resolver
        )
        val dual = spec.shouldBeInstanceOf<ModelIndicatorSpec.ForecastAndNowcast>()
        dual.forecastName shouldBe "Open-Meteo"
        dual.nowcastName shouldBe "Google MetNet Global"
        dual.formatDefault() shouldBe
            "Forecast: Open-Meteo • Nowcast: Google MetNet Global"
    }

    @Test
    fun `precipitation page shows single model when minutely matches forecast or is blank`() {
        val sameSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_PRECIPITATION,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = "panahon_atmo",
            airQualitySourceId = null,
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.SingleModel>()
        sameSpec.modelName shouldBe "PAGASA PANaHON (Atmo AI)"

        val nullSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_PRECIPITATION,
            forecastSourceId = "openmeteo_ensemble_personal",
            minutelySourceId = null,
            airQualitySourceId = null,
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.SingleModel>()
        nullSpec.modelName shouldBe "Open-Meteo Ensemble"
    }

    @Test
    fun `air quality page shows forecast model and deduplicated loaded live providers`() {
        val specNoLive = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_AIR_QUALITY,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = "nasa_geos_cf_aqi",
            loadedLiveAqiProviders = emptyList(),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.AirQuality>()
        specNoLive.forecastName shouldBe "NASA GEOS-CF v2"
        specNoLive.liveProviders shouldBe emptyList()
        specNoLive.formatDefault() shouldBe "Forecast: NASA GEOS-CF v2"

        val specWithLive = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_AIR_QUALITY,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = "nasa_geos_cf_aqi",
            loadedLiveAqiProviders = listOf("IQAir", "WAQI", "IQAir", " "),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.AirQuality>()
        specWithLive.forecastName shouldBe "NASA GEOS-CF v2"
        specWithLive.liveProviders.shouldContainExactly("IQAir", "WAQI")
        specWithLive.formatDefault() shouldBe "Forecast: NASA GEOS-CF v2 • Live: IQAir, WAQI"
    }

    @Test
    fun `air quality falls back to forecast source and unknown ids fall back to raw id`() {
        val spec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_AIR_QUALITY,
            forecastSourceId = "custom_model_id",
            minutelySourceId = null,
            airQualitySourceId = null,
            resolveSourceName = { null }
        ).shouldBeInstanceOf<ModelIndicatorSpec.AirQuality>()

        spec.forecastName shouldBe "custom_model_id"
        spec.formatDefault() shouldBe "Forecast: custom_model_id"
    }

    @Test
    fun `fallback metrics show honest Open-Meteo fallback badge on affected detail screens`() {
        val uvSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_UV_INDEX,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = null,
            fallbackMetrics = setOf(FallbackMetric.UV_INDEX, FallbackMetric.PRESSURE),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.FallbackModel>()
        uvSpec.formatDefault() shouldBe "Model: Open-Meteo (Fallback — PAGASA PANaHON (Atmo AI) lacks UV)"

        val pressureSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_PRESSURE,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = null,
            fallbackMetrics = setOf(FallbackMetric.UV_INDEX, FallbackMetric.PRESSURE),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.FallbackModel>()
        pressureSpec.formatDefault() shouldBe "Model: Open-Meteo (Fallback — PAGASA PANaHON (Atmo AI) lacks Pressure)"

        // Wind is native on Atmo AI, so it keeps the primary model badge
        val windSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_WIND,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = null,
            fallbackMetrics = setOf(FallbackMetric.UV_INDEX, FallbackMetric.PRESSURE),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.SingleModel>()
        windSpec.formatDefault() shouldBe "Model: PAGASA PANaHON (Atmo AI)"
    }

    @Test
    fun `precipitation page shows keyless MetNet label and rain probability fallback when active`() {
        val dualSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_PRECIPITATION,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = "google_metnet",
            airQualitySourceId = null,
            fallbackMetrics = setOf(FallbackMetric.PRECIPITATION_PROBABILITY),
            metNetKeylessFallback = true,
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.ForecastAndNowcast>()
        dualSpec.formatDefault() shouldBe
            "Forecast: PAGASA PANaHON (Atmo AI) • Nowcast: Open-Meteo 15m (Add free Google Demo Key for MetNet) • Rain %: Open-Meteo (Fallback)"
    }

    @Test
    fun `conditions screen shows air temp fallback badge while feels like keeps primary model`() {
        val condSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_CONDITIONS,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = null,
            fallbackMetrics = setOf(FallbackMetric.AIR_TEMPERATURE),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.FallbackModel>()
        condSpec.formatDefault() shouldBe
            "Model: Open-Meteo (Fallback — PAGASA PANaHON (Atmo AI) lacks Air temp)"

        val feelsSpec = ModelIndicatorResolver.resolve(
            screen = DetailScreen.TAG_FEELS_LIKE,
            forecastSourceId = "panahon_atmo",
            minutelySourceId = null,
            airQualitySourceId = null,
            fallbackMetrics = setOf(FallbackMetric.AIR_TEMPERATURE),
            resolveSourceName = resolver
        ).shouldBeInstanceOf<ModelIndicatorSpec.SingleModel>()
        feelsSpec.formatDefault() shouldBe "Model: PAGASA PANaHON (Atmo AI)"
    }

    @Test
    fun `precipitation section tag honestly attributes rain probability to Open-Meteo Fallback`() {
        ModelIndicatorResolver.resolvePrecipitationSectionTag(
            isProbabilitySection = false,
            primarySourceName = "PAGASA PANaHON (Atmo AI)",
            fallbackMetrics = setOf(FallbackMetric.PRECIPITATION_PROBABILITY),
            primaryLacksRainProbNatively = true
        ) shouldBe "PAGASA PANaHON"

        ModelIndicatorResolver.resolvePrecipitationSectionTag(
            isProbabilitySection = true,
            primarySourceName = "PAGASA PANaHON (Atmo AI)",
            fallbackMetrics = setOf(FallbackMetric.PRECIPITATION_PROBABILITY),
            primaryLacksRainProbNatively = true
        ) shouldBe "Open-Meteo (Fallback)"

        // Even before a fresh refresh populates fallbackMetrics, direct Atmo AI rain % is still Open-Meteo (Fallback)
        ModelIndicatorResolver.resolvePrecipitationSectionTag(
            isProbabilitySection = true,
            primarySourceName = "PAGASA PANaHON (Atmo AI)",
            fallbackMetrics = emptySet(),
            primaryLacksRainProbNatively = true,
            fallbackEnabled = true
        ) shouldBe "Open-Meteo (Fallback)"
    }
}
