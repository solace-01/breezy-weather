package org.breezyweather.personal.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Hourly
import breezyweather.domain.weather.reference.WeatherCode
import kotlinx.collections.immutable.ImmutableMap
import org.breezyweather.R
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getVisibilityDescription
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.isLandscape
import org.breezyweather.common.extensions.toBitmap
import org.breezyweather.ui.details.components.TextFixedHeight
import org.breezyweather.ui.theme.resource.ResourcesProviderFactory
import org.breezyweather.unit.distance.Distance
import org.breezyweather.unit.distance.DistanceUnit
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.temperature.TemperatureUnit
import java.util.Date

private val MEASURE_DIGITS = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9')

/**
 * Pure non-Composable equivalent of `UnitUtils.formatUnitsDifferentFontSize` so formatted
 * measures can be precomputed once inside `remember { ... }` with zero per-scrub allocations.
 */
private fun formatUnitsWithFontSize(
    formattedMeasure: String,
    fontSize: TextUnit,
): AnnotatedString {
    val firstDigit = formattedMeasure.indexOfAny(MEASURE_DIGITS, 0)
    val lastDigit = formattedMeasure.lastIndexOfAny(MEASURE_DIGITS, formattedMeasure.length - 1)
    return buildAnnotatedString {
        if (firstDigit < 0 || lastDigit < 0 || lastDigit > formattedMeasure.length) {
            append(formattedMeasure)
        } else {
            if (firstDigit > 0) {
                withStyle(style = SpanStyle(fontSize = fontSize)) {
                    append(formattedMeasure.substring(0, firstDigit))
                }
            }
            append(formattedMeasure.substring(firstDigit, lastDigit + 1))
            if (lastDigit < formattedMeasure.length) {
                withStyle(style = SpanStyle(fontSize = fontSize)) {
                    append(formattedMeasure.substring(lastDigit + 1))
                }
            }
        }
    }
}

/**
 * Precomputed per-hour display strings for `DetailsVisibility` scrubbing so dragging across
 * hours performs O(1) lookup with zero ICU `DateFormat`/`MeasureFormat` allocations per step.
 */
@Immutable
data class PrecomputedVisibilitySlot(
    val formattedTime: String,
    val formattedMeasure: AnnotatedString,
    val contentDescription: String,
    val description: String,
)

@Composable
fun rememberPrecomputedVisibilitySlots(
    location: Location,
    scrubKeys: List<Long>,
    mappedValues: ImmutableMap<Long, Distance>,
    distanceUnit: DistanceUnit,
    unitFontSize: TextUnit = MaterialTheme.typography.headlineSmall.fontSize,
): List<PrecomputedVisibilitySlot?> {
    val context = LocalContext.current
    val is12Hour = context.is12Hour
    return remember(location.timeZone, scrubKeys, mappedValues, distanceUnit, is12Hour, unitFontSize) {
        scrubKeys.map { ts ->
            val vis = mappedValues[ts] ?: return@map null
            PrecomputedVisibilitySlot(
                formattedTime = Date(ts).getFormattedTime(location, context, is12Hour),
                formattedMeasure = formatUnitsWithFontSize(
                    formattedMeasure = vis.formatMeasure(context),
                    fontSize = unitFontSize
                ),
                contentDescription = vis.formatMeasure(context, unitWidth = UnitWidth.LONG),
                description = vis.getVisibilityDescription(context) ?: ""
            )
        }
    }
}

@Composable
fun PrecomputedVisibilityScrubItem(
    slot: PrecomputedVisibilitySlot,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        TextFixedHeight(
            text = slot.formattedTime,
            style = MaterialTheme.typography.labelMedium
        )
        TextFixedHeight(
            text = slot.formattedMeasure,
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = slot.contentDescription
            }
        )
        TextFixedHeight(
            text = slot.description,
            style = MaterialTheme.typography.labelMedium
        )
    }
}

/**
 * Precomputed per-hour display data (formatted time, actual & feels-like strings, and cached
 * weather icon [ImageBitmap]) for `DetailsConditions` scrubbing (both Actual and Feels like) so
 * scrubbing performs zero ICU formatting, zero `ResourcesProviderFactory` creation, zero vector
 * bitmap rasterization, and zero `TooltipBox` overhead per drag step.
 */
@Immutable
data class PrecomputedTemperatureSlot(
    val formattedTime: String,
    val primaryTempText: String,
    val primaryTempContentDesc: String,
    val actualTempLine: String,
    val actualTempContentDesc: String,
    val weatherText: String,
    val weatherIcon: ImageBitmap?,
)

@Composable
fun rememberPrecomputedTemperatureSlots(
    location: Location,
    scrubKeys: List<Long>,
    mappedValues: ImmutableMap<Long, Hourly>,
    showRealTemp: Boolean,
    temperatureUnit: TemperatureUnit,
): List<PrecomputedTemperatureSlot?> {
    val context = LocalContext.current
    val is12Hour = context.is12Hour
    return remember(location.timeZone, scrubKeys, mappedValues, showRealTemp, temperatureUnit, is12Hour) {
        val provider = ResourcesProviderFactory.newInstance
        val iconCache = HashMap<Pair<WeatherCode, Boolean>, ImageBitmap>(8)
        val realPrefix = if (!showRealTemp) {
            context.getString(R.string.temperature_real) + context.getString(R.string.colon_separator)
        } else {
            ""
        }

        scrubKeys.map { ts ->
            val hourly = mappedValues[ts] ?: return@map null
            val tempObj = hourly.temperature
            val primaryTemp = if (showRealTemp) tempObj?.temperature else tempObj?.feelsLikeTemperature
            val actualTemp = tempObj?.temperature

            val weatherIcon = hourly.weatherCode?.let { code ->
                iconCache.getOrPut(code to hourly.isDaylight) {
                    provider.getWeatherIcon(code, hourly.isDaylight).toBitmap().asImageBitmap()
                }
            }

            PrecomputedTemperatureSlot(
                formattedTime = Date(ts).getFormattedTime(location, context, is12Hour),
                primaryTempText = primaryTemp?.formatMeasure(
                    context,
                    temperatureUnit,
                    unitWidth = UnitWidth.NARROW
                ) ?: "",
                primaryTempContentDesc = primaryTemp?.formatMeasure(
                    context,
                    temperatureUnit,
                    unitWidth = UnitWidth.LONG
                ) ?: "",
                actualTempLine = if (!showRealTemp && actualTemp != null) {
                    realPrefix + actualTemp.formatMeasure(context, temperatureUnit)
                } else {
                    ""
                },
                actualTempContentDesc = if (!showRealTemp && actualTemp != null) {
                    realPrefix + actualTemp.formatMeasure(context, temperatureUnit, unitWidth = UnitWidth.LONG)
                } else {
                    ""
                },
                weatherText = hourly.weatherText ?: "",
                weatherIcon = weatherIcon
            )
        }
    }
}

@Composable
fun PrecomputedTemperatureScrubItem(
    slot: PrecomputedTemperatureSlot,
    showRealTemp: Boolean,
    keepSpaceForSubtext: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isLandscape = context.isLandscape

    Column(modifier = modifier.fillMaxWidth()) {
        TextFixedHeight(
            text = slot.formattedTime,
            style = MaterialTheme.typography.labelMedium
        )
        Row {
            Column {
                TextFixedHeight(
                    text = slot.primaryTempText,
                    style = MaterialTheme.typography.displaySmall,
                    modifier = Modifier.clearAndSetSemantics {
                        if (slot.primaryTempContentDesc.isNotEmpty()) {
                            contentDescription = slot.primaryTempContentDesc
                        }
                    }
                )
                if (!showRealTemp) {
                    TextFixedHeight(
                        text = slot.actualTempLine,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics {
                            if (slot.actualTempContentDesc.isNotEmpty()) {
                                contentDescription = slot.actualTempContentDesc
                            }
                        }
                    )
                } else if (keepSpaceForSubtext) {
                    TextFixedHeight(text = "", style = MaterialTheme.typography.labelLarge)
                }
            }
            if (isLandscape) {
                Spacer(Modifier.width(dimensionResource(R.dimen.large_margin)))
                CompactScrubConditionRow(slot.weatherIcon, slot.weatherText)
            }
        }
        if (!isLandscape) {
            Spacer(Modifier.height(dimensionResource(R.dimen.small_margin)))
            CompactScrubConditionRow(slot.weatherIcon, slot.weatherText)
        }
    }
}

@Composable
private fun CompactScrubConditionRow(
    weatherIcon: ImageBitmap?,
    weatherText: String,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.small_margin)),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        if (weatherIcon != null) {
            Image(
                bitmap = weatherIcon,
                contentDescription = null,
                modifier = Modifier.size(dimensionResource(R.dimen.small_weather_icon_size))
            )
        }
        TextFixedHeight(
            text = weatherText,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold,
            maxLines = 2
        )
    }
}
