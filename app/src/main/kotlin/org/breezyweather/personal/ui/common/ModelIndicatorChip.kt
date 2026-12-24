package org.breezyweather.personal.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import breezyweather.domain.location.model.Location
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.breezyweather.R
import org.breezyweather.common.options.appearance.DetailScreen
import org.breezyweather.personal.fallback.FallbackMetric
import org.breezyweather.personal.fallback.WeatherFallbackStore
import org.breezyweather.sources.SourceManager
import org.breezyweather.sources.personal.googleweather.GoogleMetNetService
import org.breezyweather.sources.personal.googleweather.GoogleWeatherNextService
import org.breezyweather.sources.personal.googleweather.GoogleWeatherSharedConfig
import org.breezyweather.sources.personal.panahon.PanahonAtmoService

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ModelIndicatorEntryPoint {
    fun sourceManager(): SourceManager
    fun weatherFallbackStore(): WeatherFallbackStore
    fun googleWeatherSharedConfig(): GoogleWeatherSharedConfig
}

sealed interface ModelIndicatorSpec {
    data class SingleModel(val modelName: String) : ModelIndicatorSpec

    data class FallbackModel(
        val fallbackProviderName: String,
        val primaryModelName: String,
        val missingMetricLabel: String,
    ) : ModelIndicatorSpec

    data class SingleWithPrecipProbFallback(
        val modelName: String,
        val fallbackProviderName: String,
    ) : ModelIndicatorSpec

    data class ForecastAndNowcast(
        val forecastName: String,
        val nowcastName: String,
        val rainProbFallbackProviderName: String? = null,
    ) : ModelIndicatorSpec

    data class AirQuality(
        val forecastName: String,
        val liveProviders: ImmutableList<String>,
    ) : ModelIndicatorSpec

    fun formatDefault(): String {
        return when (this) {
            is SingleModel -> "Model: $modelName"
            is FallbackModel ->
                "Model: $fallbackProviderName (Fallback — $primaryModelName lacks $missingMetricLabel)"
            is SingleWithPrecipProbFallback ->
                "Model: $modelName • Rain %: $fallbackProviderName (Fallback)"
            is ForecastAndNowcast -> if (rainProbFallbackProviderName == null) {
                "Forecast: $forecastName • Nowcast: $nowcastName"
            } else {
                "Forecast: $forecastName • Nowcast: $nowcastName • Rain %: $rainProbFallbackProviderName (Fallback)"
            }
            is AirQuality -> if (liveProviders.isEmpty()) {
                "Forecast: $forecastName"
            } else {
                "Forecast: $forecastName • Live: ${liveProviders.joinToString(", ")}"
            }
        }
    }
}

object ModelIndicatorResolver {

    const val FALLBACK_PROVIDER_NAME = "Open-Meteo"
    const val KEYLESS_METNET_NOWCAST_LABEL = "Open-Meteo 15m (Add free Google Demo Key for MetNet)"
    const val PRECIP_PROB_FALLBACK_TAG = "Open-Meteo (Fallback)"

    fun resolvePrecipitationSectionTag(
        isProbabilitySection: Boolean,
        primarySourceName: String,
        fallbackMetrics: Set<FallbackMetric>,
        primaryLacksRainProbNatively: Boolean = false,
        fallbackEnabled: Boolean = true,
        fallbackTag: String = PRECIP_PROB_FALLBACK_TAG,
    ): String {
        val usedRainProbFallback = isProbabilitySection && (
            FallbackMetric.PRECIPITATION_PROBABILITY in fallbackMetrics ||
                (primaryLacksRainProbNatively && fallbackEnabled)
            )
        return if (usedRainProbFallback) {
            fallbackTag
        } else {
            shortenSectionSourceTag(primarySourceName)
        }
    }

    fun resolve(
        screen: DetailScreen,
        forecastSourceId: String,
        minutelySourceId: String?,
        airQualitySourceId: String?,
        loadedLiveAqiProviders: List<String> = emptyList(),
        fallbackMetrics: Set<FallbackMetric> = emptySet(),
        metNetKeylessFallback: Boolean = false,
        keylessMetNetLabel: String = KEYLESS_METNET_NOWCAST_LABEL,
        resolveSourceName: (String) -> String?,
    ): ModelIndicatorSpec {
        fun nameOf(sourceId: String): String {
            return resolveSourceName(sourceId)?.takeIf { it.isNotBlank() } ?: sourceId
        }

        val fallbackMetricForScreen = when (screen) {
            DetailScreen.TAG_CONDITIONS -> FallbackMetric.AIR_TEMPERATURE
            DetailScreen.TAG_UV_INDEX -> FallbackMetric.UV_INDEX
            DetailScreen.TAG_PRESSURE -> FallbackMetric.PRESSURE
            DetailScreen.TAG_HUMIDITY -> FallbackMetric.HUMIDITY
            DetailScreen.TAG_CLOUD_COVER -> FallbackMetric.CLOUD_COVER
            DetailScreen.TAG_VISIBILITY -> FallbackMetric.VISIBILITY
            else -> null
        }

        return when (screen) {
            DetailScreen.TAG_AIR_QUALITY -> {
                val activeAqiId = airQualitySourceId?.takeIf { it.isNotBlank() } ?: forecastSourceId
                val distinctLive = loadedLiveAqiProviders
                    .asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .toImmutableList()
                ModelIndicatorSpec.AirQuality(
                    forecastName = nameOf(activeAqiId),
                    liveProviders = distinctLive
                )
            }
            DetailScreen.TAG_PRECIPITATION -> {
                val minutelyId = minutelySourceId?.takeIf { it.isNotBlank() }
                val rainProbFallback = if (FallbackMetric.PRECIPITATION_PROBABILITY in fallbackMetrics) {
                    FALLBACK_PROVIDER_NAME
                } else {
                    null
                }
                if (minutelyId != null && minutelyId != forecastSourceId) {
                    val nowcastLabel = if (minutelyId == GoogleMetNetService.SOURCE_ID && metNetKeylessFallback) {
                        keylessMetNetLabel
                    } else {
                        nameOf(minutelyId)
                    }
                    ModelIndicatorSpec.ForecastAndNowcast(
                        forecastName = nameOf(forecastSourceId),
                        nowcastName = nowcastLabel,
                        rainProbFallbackProviderName = rainProbFallback
                    )
                } else if (rainProbFallback != null) {
                    ModelIndicatorSpec.SingleWithPrecipProbFallback(
                        modelName = nameOf(forecastSourceId),
                        fallbackProviderName = rainProbFallback
                    )
                } else {
                    ModelIndicatorSpec.SingleModel(modelName = nameOf(forecastSourceId))
                }
            }
            else -> {
                if (fallbackMetricForScreen != null && fallbackMetricForScreen in fallbackMetrics) {
                    ModelIndicatorSpec.FallbackModel(
                        fallbackProviderName = FALLBACK_PROVIDER_NAME,
                        primaryModelName = nameOf(forecastSourceId),
                        missingMetricLabel = fallbackMetricForScreen.shortLabel
                    )
                } else {
                    ModelIndicatorSpec.SingleModel(modelName = nameOf(forecastSourceId))
                }
            }
        }
    }
}

@Composable
fun ModelIndicatorChip(
    location: Location,
    screen: DetailScreen,
    modifier: Modifier = Modifier,
    loadedLiveAqiProviders: ImmutableList<String> = persistentListOf(),
) {
    val context = LocalContext.current
    val entryPoint = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            ModelIndicatorEntryPoint::class.java
        )
    }
    val sourceManager = remember(entryPoint) { entryPoint.sourceManager() }
    val fallbackStore = remember(entryPoint) { entryPoint.weatherFallbackStore() }
    val googleSharedConfig = remember(entryPoint) { entryPoint.googleWeatherSharedConfig() }

    val storedFallbackMetrics = fallbackStore.getFallbackMetrics(
        locationId = location.formattedId,
        forecastSourceId = location.forecastSource
    )
    val panahonSource = sourceManager.getSource("panahon_atmo") as? PanahonAtmoService
    val isDirectPanahonAtmo = location.forecastSource == "panahon_atmo" &&
        panahonSource?.isDirectAtmoFeed() == true
    val fallbackMetrics = if (
        screen == DetailScreen.TAG_PRECIPITATION &&
        isDirectPanahonAtmo &&
        fallbackStore.isEnabled &&
        FallbackMetric.PRECIPITATION_PROBABILITY !in storedFallbackMetrics
    ) {
        storedFallbackMetrics + FallbackMetric.PRECIPITATION_PROBABILITY
    } else {
        storedFallbackMetrics
    }
    val metNetKeylessFallback = googleSharedConfig.getApiKeyOrDefault().isBlank()
    val keylessMetNetLabel = stringResource(R.string.personal_metnet_keyless_nowcast_label)
    val panahonActiveName = panahonSource?.getActiveModelDisplayName()

    val spec = remember(
        screen,
        location.forecastSource,
        location.minutelySource,
        location.airQualitySource,
        loadedLiveAqiProviders,
        fallbackMetrics,
        metNetKeylessFallback,
        keylessMetNetLabel,
        panahonActiveName,
        sourceManager
    ) {
        ModelIndicatorResolver.resolve(
            screen = screen,
            forecastSourceId = location.forecastSource,
            minutelySourceId = location.minutelySource,
            airQualitySourceId = location.airQualitySource,
            loadedLiveAqiProviders = loadedLiveAqiProviders,
            fallbackMetrics = fallbackMetrics,
            metNetKeylessFallback = metNetKeylessFallback,
            keylessMetNetLabel = keylessMetNetLabel,
            resolveSourceName = { sourceId ->
                when (val src = sourceManager.getSource(sourceId)) {
                    is PanahonAtmoService -> src.getActiveModelDisplayName()
                    is GoogleWeatherNextService -> if (src.isUsingAifsFallback()) {
                        "Google WeatherNext (AIFS fallback)"
                    } else {
                        src.name
                    }
                    else -> src?.name
                }
            }
        )
    }

    val label = when (spec) {
        is ModelIndicatorSpec.SingleModel -> stringResource(
            R.string.personal_model_indicator_single,
            spec.modelName
        )
        is ModelIndicatorSpec.FallbackModel -> stringResource(
            R.string.personal_model_indicator_fallback,
            spec.fallbackProviderName,
            spec.primaryModelName,
            spec.missingMetricLabel
        )
        is ModelIndicatorSpec.SingleWithPrecipProbFallback -> stringResource(
            R.string.personal_model_indicator_precip_with_rain_prob_fallback,
            spec.modelName,
            spec.fallbackProviderName
        )
        is ModelIndicatorSpec.ForecastAndNowcast -> if (spec.rainProbFallbackProviderName == null) {
            stringResource(
                R.string.personal_model_indicator_precip_dual,
                spec.forecastName,
                spec.nowcastName
            )
        } else {
            stringResource(
                R.string.personal_model_indicator_precip_dual_with_rain_prob_fallback,
                spec.forecastName,
                spec.nowcastName,
                spec.rainProbFallbackProviderName
            )
        }
        is ModelIndicatorSpec.AirQuality -> if (spec.liveProviders.isEmpty()) {
            stringResource(
                R.string.personal_model_indicator_aqi_only,
                spec.forecastName
            )
        } else {
            stringResource(
                R.string.personal_model_indicator_aqi_with_live,
                spec.forecastName,
                spec.liveProviders.joinToString(", ")
            )
        }
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.padding(top = 6.dp, bottom = 16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Layers,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Subtle section header with an inline source tag (e.g. `Hourly rain [PAGASA PANaHON]` or
 * `Precipitation probability [Open-Meteo (Fallback)]`) so data provenance is immediately clear.
 */
@Composable
fun PrecipitationSectionSourceHeader(
    title: String,
    location: Location,
    isProbabilitySection: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val entryPoint = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            ModelIndicatorEntryPoint::class.java
        )
    }
    val sourceManager = remember(entryPoint) { entryPoint.sourceManager() }
    val fallbackStore = remember(entryPoint) { entryPoint.weatherFallbackStore() }
    val fallbackTag = stringResource(R.string.personal_source_tag_fallback_open_meteo)
    val fallbackMetrics = fallbackStore.getFallbackMetrics(
        locationId = location.formattedId,
        forecastSourceId = location.forecastSource
    )
    val fallbackEnabled = fallbackStore.isEnabled

    val sourceTag = remember(
        location.formattedId,
        location.forecastSource,
        isProbabilitySection,
        fallbackMetrics,
        fallbackEnabled,
        sourceManager,
        fallbackTag
    ) {
        val activeSource = sourceManager.getSource(location.forecastSource)
        val rawName = when (activeSource) {
            is PanahonAtmoService -> activeSource.getActiveModelDisplayName()
            is GoogleWeatherNextService -> if (activeSource.isUsingAifsFallback()) {
                "Google WeatherNext (AIFS fallback)"
            } else {
                activeSource.name
            }
            else -> activeSource?.name
        }?.takeIf { it.isNotBlank() } ?: location.forecastSource

        val primaryLacksRainProbNatively = (activeSource as? PanahonAtmoService)?.isDirectAtmoFeed() == true
        ModelIndicatorResolver.resolvePrecipitationSectionTag(
            isProbabilitySection = isProbabilitySection,
            primarySourceName = rawName,
            fallbackMetrics = fallbackMetrics,
            primaryLacksRainProbNatively = primaryLacksRainProbNatively,
            fallbackEnabled = fallbackEnabled,
            fallbackTag = fallbackTag
        )
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHighest
        ) {
            Text(
                text = sourceTag,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

private fun shortenSectionSourceTag(fullName: String): String {
    return when {
        fullName.contains("PAGASA PANaHON", ignoreCase = true) -> "PAGASA PANaHON"
        fullName.contains("AIFS fallback", ignoreCase = true) -> "WeatherNext (AIFS)"
        fullName.contains("WeatherNext", ignoreCase = true) -> "Google WeatherNext"
        fullName.contains("ECMWF AIFS", ignoreCase = true) -> "ECMWF AIFS"
        fullName.contains("Open-Meteo Ensemble", ignoreCase = true) -> "Open-Meteo ENS"
        else -> fullName
    }
}
