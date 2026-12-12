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
import org.breezyweather.sources.SourceManager

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ModelIndicatorEntryPoint {
    fun sourceManager(): SourceManager
}

sealed interface ModelIndicatorSpec {
    data class SingleModel(val modelName: String) : ModelIndicatorSpec

    data class ForecastAndNowcast(
        val forecastName: String,
        val nowcastName: String,
    ) : ModelIndicatorSpec

    data class AirQuality(
        val forecastName: String,
        val liveProviders: ImmutableList<String>,
    ) : ModelIndicatorSpec

    fun formatDefault(): String {
        return when (this) {
            is SingleModel -> "Model: $modelName"
            is ForecastAndNowcast -> "Forecast: $forecastName • Nowcast: $nowcastName"
            is AirQuality -> if (liveProviders.isEmpty()) {
                "Forecast: $forecastName"
            } else {
                "Forecast: $forecastName • Live: ${liveProviders.joinToString(", ")}"
            }
        }
    }
}

object ModelIndicatorResolver {

    fun resolve(
        screen: DetailScreen,
        forecastSourceId: String,
        minutelySourceId: String?,
        airQualitySourceId: String?,
        loadedLiveAqiProviders: List<String> = emptyList(),
        resolveSourceName: (String) -> String?,
    ): ModelIndicatorSpec {
        fun nameOf(sourceId: String): String {
            return resolveSourceName(sourceId)?.takeIf { it.isNotBlank() } ?: sourceId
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
                if (minutelyId != null && minutelyId != forecastSourceId) {
                    ModelIndicatorSpec.ForecastAndNowcast(
                        forecastName = nameOf(forecastSourceId),
                        nowcastName = nameOf(minutelyId)
                    )
                } else {
                    ModelIndicatorSpec.SingleModel(modelName = nameOf(forecastSourceId))
                }
            }
            else -> {
                ModelIndicatorSpec.SingleModel(modelName = nameOf(forecastSourceId))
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
    val sourceManager = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            ModelIndicatorEntryPoint::class.java
        ).sourceManager()
    }

    val spec = remember(
        screen,
        location.forecastSource,
        location.minutelySource,
        location.airQualitySource,
        loadedLiveAqiProviders,
        sourceManager
    ) {
        ModelIndicatorResolver.resolve(
            screen = screen,
            forecastSourceId = location.forecastSource,
            minutelySourceId = location.minutelySource,
            airQualitySourceId = location.airQualitySource,
            loadedLiveAqiProviders = loadedLiveAqiProviders,
            resolveSourceName = { sourceId -> sourceManager.getSource(sourceId)?.name }
        )
    }

    val label = when (spec) {
        is ModelIndicatorSpec.SingleModel -> stringResource(
            R.string.personal_model_indicator_single,
            spec.modelName
        )
        is ModelIndicatorSpec.ForecastAndNowcast -> stringResource(
            R.string.personal_model_indicator_precip_dual,
            spec.forecastName,
            spec.nowcastName
        )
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
        modifier = modifier.padding(bottom = 8.dp)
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
