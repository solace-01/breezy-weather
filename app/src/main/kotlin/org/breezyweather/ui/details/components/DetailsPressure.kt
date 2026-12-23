/*
 * This file is part of Breezy Weather.
 *
 * Breezy Weather is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, version 3 of the License.
 *
 * Breezy Weather is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Breezy Weather. If not, see <https://www.gnu.org/licenses/>.
 */

package org.breezyweather.ui.details.components

import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.Hourly
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import org.breezyweather.R
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.roundDownToNearestMultiplier
import org.breezyweather.common.extensions.roundUpToNearestMultiplier
import org.breezyweather.common.extensions.toBitmap
import org.breezyweather.common.extensions.toDate
import org.breezyweather.common.options.appearance.DetailScreen
import org.breezyweather.common.utils.UnitUtils
import org.breezyweather.domain.settings.SettingsManager
// --- PERSONAL FORK HOOKUP ---
import org.breezyweather.personal.ui.common.ModelIndicatorChip
import org.breezyweather.personal.ui.common.ScrubbedHeaderSlot
import org.breezyweather.personal.ui.common.rememberChartScrubHolder
import org.breezyweather.personal.ui.common.rememberIndexedMarkerListener
import org.breezyweather.personal.ui.uncertainty.EnsembleSpreadChartHost
import org.breezyweather.personal.ui.uncertainty.SpreadMetric
// --- END PERSONAL FORK HOOKUP ---
import org.breezyweather.ui.common.charts.compose.BreezyLineChart
import org.breezyweather.ui.common.charts.compose.IconCartesianMarker
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.pressure.Pressure
import org.breezyweather.unit.pressure.Pressure.Companion.hectopascals
import org.breezyweather.unit.pressure.Pressure.Companion.pascals
import org.breezyweather.unit.pressure.PressureUnit
import org.breezyweather.unit.pressure.toPressure
import java.util.Date
import kotlin.math.max
import kotlin.math.min

@Composable
fun DetailsPressure(
    location: Location,
    hourlyList: ImmutableList<Hourly>,
    daily: Daily,
    defaultValue: Pair<Date, Pressure>?,
    modifier: Modifier = Modifier,
) {
    val mappedValues = remember(hourlyList) {
        buildMap(hourlyList.size) {
            hourlyList.forEach { hourly ->
                val pressure = hourly.pressure ?: return@forEach
                put(hourly.date.time, pressure)
            }
        }.toImmutableMap()
    }
    // --- PERSONAL FORK HOOKUP ---
    val scrubKeys = remember(mappedValues) { mappedValues.keys.toList() }
    val scrubHolder = rememberChartScrubHolder(scrubKeys)
    val markerVisibilityListener = rememberIndexedMarkerListener(scrubKeys, scrubHolder)
    // --- END PERSONAL FORK HOOKUP ---

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            horizontal = dimensionResource(R.dimen.normal_margin),
            vertical = dimensionResource(R.dimen.small_margin)
        )
    ) {
        // --- PERSONAL FORK HOOKUP ---
        item(key = "model_indicator") {
            ModelIndicatorChip(location = location, screen = DetailScreen.TAG_PRESSURE)
        }
        // --- END PERSONAL FORK HOOKUP ---
        item {
            // --- PERSONAL FORK HOOKUP ---
            ScrubbedHeaderSlot(scrubHolder) { idx ->
                val activePressure = scrubKeys.getOrNull(idx)?.let { ts ->
                    mappedValues[ts]?.let { Date(ts) to it }
                }
                PressureHeader(location, daily, activePressure, defaultValue)
            }
            // --- END PERSONAL FORK HOOKUP ---
        }
        item {
            Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
        }
        item {
            // --- PERSONAL FORK HOOKUP ---
            EnsembleSpreadChartHost(
                location = location,
                daily = daily,
                hourlyList = hourlyList,
                metric = SpreadMetric.PRESSURE
            ) {
                if (mappedValues.size >= DetailScreen.CHART_MIN_COUNT) {
                    PressureChart(location, mappedValues, daily, markerVisibilityListener)
                } else {
                    UnavailableChart(mappedValues.size)
                }
            }
            // --- END PERSONAL FORK HOOKUP ---
        }
        item {
            Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
        }
        // TODO: Daily summary
        item {
            DetailsSectionHeader(stringResource(R.string.pressure_about))
        }
        item {
            DetailsCardText(
                stringResource(R.string.pressure_about_description1),
                stringResource(R.string.pressure_about_description2)
            )
        }
        bottomDetailsInset()
    }
}

@Composable
fun PressureHeader(
    location: Location,
    daily: Daily,
    activeItem: Pair<Date, Pressure>?,
    defaultValue: Pair<Date, Pressure>?,
) {
    val context = LocalContext.current

    if (activeItem != null) {
        PressureItem(
            header = activeItem.first.getFormattedTime(location, context, context.is12Hour),
            pressure = activeItem.second
        )
    } else if (daily.pressure?.average != null) {
        PressureItem(
            header = daily.pressure?.average?.let { stringResource(R.string.pressure_average) },
            pressure = daily.pressure?.average
        )
    } else {
        PressureItem(
            header = defaultValue?.first?.getFormattedTime(location, context, context.is12Hour),
            pressure = defaultValue?.second
        )
    }
}

@Composable
private fun PressureItem(
    header: String?,
    pressure: Pressure?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        TextFixedHeight(
            text = header ?: "",
            style = MaterialTheme.typography.labelMedium
        )
        TextFixedHeight(
            text = pressure?.let {
                UnitUtils.formatUnitsDifferentFontSize(
                    formattedMeasure = it.formatMeasure(context),
                    fontSize = MaterialTheme.typography.headlineSmall.fontSize
                )
            } ?: AnnotatedString(""),
            style = MaterialTheme.typography.displaySmall,
            modifier = Modifier
                .clearAndSetSemantics {
                    pressure?.let {
                        contentDescription = it.formatMeasure(context, unitWidth = UnitWidth.LONG)
                    }
                }
        )
    }
}

@Composable
private fun PressureChart(
    location: Location,
    mappedValues: ImmutableMap<Long, Pressure>,
    daily: Daily,
    markerVisibilityListener: CartesianMarkerVisibilityListener,
) {
    val context = LocalContext.current

    val pressureUnit = SettingsManager.getInstance(context).getPressureUnit(context)
    val chartStep = pressureUnit.chartStep
    val maxY = remember(mappedValues) {
        max(
            PressureUnit.STANDARD.pascals.toDouble(pressureUnit) + chartStep.times(1.6),
            mappedValues.values.maxOf { it.toDouble(pressureUnit) }
        ).roundUpToNearestMultiplier(chartStep)
    }
    val minY = remember(mappedValues) {
        min(
            PressureUnit.STANDARD.pascals.toDouble(pressureUnit) - chartStep.times(1.6),
            mappedValues.values.minOf { it.toDouble(pressureUnit) }
        ).roundDownToNearestMultiplier(chartStep)
    }
    val iconColor = MaterialTheme.colorScheme.onSurface
    val iconSizePx = with(LocalDensity.current) { IconCartesianMarker.DEFAULT_ICON_SIZE.roundToPx() }

    val modelProducer = remember { CartesianChartModelProducer() }

    LaunchedEffect(mappedValues) {
        modelProducer.runTransaction {
            lineModel {
                series(
                    x = mappedValues.keys,
                    y = mappedValues.values.map { it.toDouble(pressureUnit) }
                )
            }
        }
    }

    BreezyLineChart(
        location = location,
        modelProducer = modelProducer,
        theDay = daily.date,
        maxY = maxY,
        topIconValues = remember(mappedValues) { mappedValues.keys.toImmutableList() },
        topIconTint = iconColor,
        topIconProvider = remember(mappedValues, iconSizePx) {
            { x: Long ->
                val currentIndex = mappedValues.keys.indexOfFirst { it == x }.let {
                    if (it == 0) 1 else it
                }
                if (currentIndex > 0) {
                    val previousValue = mappedValues.values.elementAt(currentIndex - 1)
                    val currentValue = mappedValues.values.elementAt(currentIndex)
                    val trendIcon = with(currentValue.value - previousValue.value) {
                        when {
                            // Take into account the trend if the difference is of at least 0.5
                            this >= 0.5 -> R.drawable.ic_arrow_upward_alt
                            this <= -0.5 -> R.drawable.ic_arrow_downward_alt
                            else -> R.drawable.ic_equal
                        }
                    }
                    AppCompatResources.getDrawable(context, trendIcon)?.let {
                        // Clear the vector's own baked-in `android:tint`
                        it.mutate()
                        it.setTintList(null)
                        it.toBitmap(iconSizePx, iconSizePx).asImageBitmap()
                    }
                } else {
                    null
                }
            }
        },
        endAxisValueFormatter = remember(pressureUnit) {
            { _, value, _ -> value.toPressure(pressureUnit).formatMeasure(context) }
        },
        colors = remember {
            persistentListOf(
                persistentMapOf(
                    1080.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(48, 8, 24),
                    1046.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(111, 24, 64),
                    1038.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(142, 47, 57),
                    1030.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(159, 81, 44),
                    1024.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(163, 116, 67),
                    1019.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(167, 147, 107),
                    1015.25.hectopascals.toDouble(pressureUnit).toFloat() to Color(176, 174, 152),
                    1013.25.hectopascals.toDouble(pressureUnit).toFloat() to Color(182, 182, 182),
                    1011.25.hectopascals.toDouble(pressureUnit).toFloat() to Color(155, 183, 172),
                    1007.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(103, 162, 155),
                    1002.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(26, 140, 147),
                    995.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(0, 117, 146),
                    986.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(0, 90, 148),
                    976.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(0, 52, 146),
                    950.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(0, 32, 96),
                    900.0.hectopascals.toDouble(pressureUnit).toFloat() to Color(8, 16, 48)
                )
            )
        },
        trendHorizontalLines = remember(pressureUnit) {
            persistentMapOf(
                PressureUnit.STANDARD.pascals.toDouble(pressureUnit) to
                    context.getString(R.string.pressure_standard)
            )
        },
        minY = minY,
        endAxisItemPlacer = remember { VerticalAxis.ItemPlacer.step({ chartStep }) },
        markerVisibilityListener = markerVisibilityListener
    )
}
