package org.breezyweather.personal.ui.uncertainty

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Daily
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.Axis
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisGuidelineComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLineComponent
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisTickComponent
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.cartesian.marker.DefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.Insets
import com.patrykandpatrick.vico.compose.common.component.TextComponent
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import dagger.hilt.android.EntryPointAccessors
import org.breezyweather.R
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.toCalendarWithTimeZone
import org.breezyweather.common.extensions.toTimezoneSpecificHour
import org.breezyweather.common.extensions.windowHeightInDp
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.personal.ensemble.EnsembleSpreadSource
import org.breezyweather.ui.common.charts.compose.TimeHorizontalAxisItemPlacer
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.precipitation.toPrecipitation
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.speed.toSpeed
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.breezyweather.unit.temperature.toTemperature
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.math.max

/**
 * Wraps an upstream hourly detail chart (Temperature, Precipitation, or Wind) and adds the
 * Weather Lab–style "Forecast spread (Mean & Percentiles)" Material 3 toggle chip ONLY when the
 * active weather source provides ensemble percentile data for this location and day.
 */
@Composable
fun EnsembleSpreadChartHost(
    location: Location,
    daily: Daily,
    metric: SpreadMetric,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    standardChart: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val entryPoint = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            EnsembleSpreadEntryPoint::class.java
        )
    }

    val isEnsembleCapable = remember(location.forecastSource, enabled) {
        if (!enabled) {
            false
        } else {
            val activeSource = entryPoint.sourceManager().getWeatherSource(location.forecastSource)
            activeSource is EnsembleSpreadSource || location.forecastSource == ENSEMBLE_SOURCE_ID
        }
    }

    if (!isEnsembleCapable) {
        standardChart()
        return
    }

    val startingDate = remember(daily.date, location.timeZone) {
        daily.date.toTimezoneSpecificHour(location.timeZone, 0)
    }
    val endingDate = remember(daily.date, location.timeZone) {
        daily.date.toCalendarWithTimeZone(location.timeZone).apply {
            add(Calendar.DAY_OF_MONTH, 1)
        }.time.toTimezoneSpecificHour(location.timeZone, 0)
    }

    val settings = remember(context) { SettingsManager.getInstance(context) }
    val temperatureUnit = remember(settings) { settings.getTemperatureUnit(context) }
    val precipitationUnit = remember(settings) { settings.getPrecipitationUnit(context) }
    val speedUnit = remember(settings) { settings.getSpeedUnit(context) }

    val spreadSeries = remember(
        location.latitude,
        location.longitude,
        startingDate.time,
        endingDate.time,
        metric,
        temperatureUnit,
        precipitationUnit,
        speedUnit
    ) {
        val cacheEntry = entryPoint.ensembleCacheStore().get(location.latitude, location.longitude)
        when (metric) {
            SpreadMetric.TEMPERATURE -> EnsembleSpreadExtractor.extractForDay(
                entry = cacheEntry,
                metric = metric,
                dayStartMs = startingDate.time,
                dayEndMs = endingDate.time,
                valueConverter = { it.celsius.toDouble(temperatureUnit) },
                yStep = temperatureUnit.chartStep
            )
            SpreadMetric.PRECIPITATION -> EnsembleSpreadExtractor.extractForDay(
                entry = cacheEntry,
                metric = metric,
                dayStartMs = startingDate.time,
                dayEndMs = endingDate.time,
                valueConverter = { it.millimeters.toDouble(precipitationUnit) },
                minPositiveMaxY = breezylikePrecipMinMaxY(precipitationUnit),
                yStep = precipitationUnit.chartStep
            )
            SpreadMetric.WIND -> EnsembleSpreadExtractor.extractForDay(
                entry = cacheEntry,
                metric = metric,
                dayStartMs = startingDate.time,
                dayEndMs = endingDate.time,
                valueConverter = { it.metersPerSecond.toDouble(speedUnit) },
                minPositiveMaxY = 15.0.metersPerSecond.toDouble(speedUnit),
                yStep = speedUnit.chartStep
            )
        }
    }

    if (spreadSeries == null) {
        standardChart()
        return
    }

    var showSpread by rememberSaveable(metric.name) { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        FilterChip(
            selected = showSpread,
            onClick = { showSpread = !showSpread },
            label = {
                Text(
                    text = stringResource(R.string.personal_spread_toggle),
                    style = MaterialTheme.typography.labelLarge
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = if (showSpread) Icons.Filled.Check else Icons.Outlined.ShowChart,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        )
        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
        if (showSpread) {
            EnsembleUncertaintyChartContent(
                location = location,
                startingDate = startingDate,
                endingDate = endingDate,
                metric = metric,
                series = spreadSeries,
                formatValue = { value ->
                    formatMetricValue(
                        context = context,
                        metric = metric,
                        value = value,
                        temperatureUnit = temperatureUnit,
                        precipitationUnit = precipitationUnit,
                        speedUnit = speedUnit
                    )
                },
                yStep = when (metric) {
                    SpreadMetric.TEMPERATURE -> temperatureUnit.chartStep
                    SpreadMetric.PRECIPITATION -> precipitationUnit.chartStep
                    SpreadMetric.WIND -> speedUnit.chartStep
                }
            )
        } else {
            standardChart()
        }
    }
}

@Composable
private fun EnsembleUncertaintyChartContent(
    location: Location,
    startingDate: Date,
    endingDate: Date,
    metric: SpreadMetric,
    series: SpreadDaySeries,
    formatValue: (Double) -> String,
    yStep: Double,
) {
    val context = LocalContext.current
    val isLightTheme = ThemeManager.isLightTheme(context, location)
    val lineColor = Color(context.getThemeColor(com.google.android.material.R.attr.colorOutline))
    val labelColor = colorResource(
        if (isLightTheme) R.color.colorTextGrey else R.color.colorTextGrey2nd
    )

    val accentColor = when (metric) {
        SpreadMetric.TEMPERATURE -> MaterialTheme.colorScheme.primary
        SpreadMetric.PRECIPITATION -> Color(60, 116, 160)
        SpreadMetric.WIND -> MaterialTheme.colorScheme.tertiary
    }
    val outerRibbonColor = accentColor.copy(alpha = if (isLightTheme) 0.16f else 0.22f)
    val innerRibbonColor = accentColor.copy(alpha = if (isLightTheme) 0.34f else 0.40f)
    val medianLineColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)

    var activePoint: SpreadChartPoint? by remember(series) { mutableStateOf(null) }
    val pointByTime = remember(series) {
        series.points.associateBy { it.timestampEpochMs }
    }

    val markerVisibilityListener = remember(series) {
        object : CartesianMarkerVisibilityListener {
            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val targetX = targets.firstOrNull()?.x?.toLong()
                activePoint = targetX?.let { x ->
                    pointByTime[x] ?: series.points.minByOrNull { abs(it.timestampEpochMs - x) }
                }
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                onShown(marker, targets)
            }

            override fun onHidden(marker: CartesianMarker) {
                activePoint = null
            }
        }
    }

    val modelProducer = remember { CartesianChartModelProducer() }
    LaunchedEffect(series) {
        modelProducer.runTransaction {
            lineModel {
                series(
                    x = series.points.map { it.timestampEpochMs },
                    y = series.points.map { it.stats.mean }
                )
                series(
                    x = series.points.map { it.timestampEpochMs },
                    y = series.points.map { it.stats.p50 }
                )
            }
        }
    }

    val timeValueFormatter = CartesianValueFormatter { _, value, _ ->
        Date(value.toLong()).getFormattedTime(location, context, context.is12Hour)
    }

    val markerFormatter = remember(series, formatValue, location) {
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            val x = targets.firstOrNull()?.x?.toLong()
            val pt = x?.let { px ->
                pointByTime[px] ?: series.points.minByOrNull { abs(it.timestampEpochMs - px) }
            }
            if (pt != null) {
                val time = Date(pt.timestampEpochMs).getFormattedTime(location, context, context.is12Hour)
                "$time · ${formatValue(pt.stats.mean)}"
            } else {
                ""
            }
        }
    }

    val marker = rememberDefaultCartesianMarker(
        label = rememberTextComponent(
            style = TextStyle(
                color = Color(context.getThemeColor(com.google.android.material.R.attr.colorOnPrimary)),
                textAlign = TextAlign.Center
            ),
            background = rememberShapeComponent(
                fill = Fill(Color(context.getThemeColor(androidx.appcompat.R.attr.colorPrimary))),
                shape = RoundedCornerShape(50),
                shadows = listOf(
                    Shadow(
                        radius = 4.dp,
                        spread = 2.dp
                    )
                )
            ),
            padding = Insets(
                dimensionResource(R.dimen.normal_margin),
                dimensionResource(R.dimen.small_margin)
            ),
            minWidth = TextComponent.MinWidth.fixed(40.dp)
        ),
        guideline = rememberLineComponent(fill = Fill(labelColor)),
        valueFormatter = markerFormatter
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        SpreadReadoutCard(
            location = location,
            series = series,
            activePoint = activePoint,
            formatValue = formatValue,
            accentColor = accentColor
        )
        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))

        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(
                        LineCartesianLayer.rememberLine(
                            fill = LineCartesianLayer.LineFill.single(Fill(accentColor)),
                            areaFill = null,
                            stroke = LineCartesianLayer.LineStroke.Continuous(3.dp),
                            interpolator = LineCartesianLayer.Interpolator.Sharp
                        ),
                        LineCartesianLayer.rememberLine(
                            fill = LineCartesianLayer.LineFill.single(Fill(medianLineColor)),
                            areaFill = null,
                            stroke = LineCartesianLayer.LineStroke.Dashed(
                                thickness = 2.dp,
                                dashLength = 6.dp,
                                gapLength = 4.dp
                            ),
                            interpolator = LineCartesianLayer.Interpolator.Sharp
                        )
                    ),
                    rangeProvider = CartesianLayerRangeProvider.fixed(
                        minX = startingDate.time.toDouble(),
                        maxX = endingDate.time.toDouble(),
                        minY = series.minY,
                        maxY = series.maxY
                    ),
                    verticalAxisPosition = Axis.Position.Vertical.End
                ),
                endAxis = VerticalAxis.rememberEnd(
                    line = rememberAxisLineComponent(fill = Fill(lineColor)),
                    label = rememberAxisLabelComponent(style = TextStyle(color = labelColor)),
                    valueFormatter = { _, value, _ -> formatValue(value) },
                    tick = rememberAxisTickComponent(fill = Fill(lineColor)),
                    guideline = rememberAxisGuidelineComponent(fill = Fill(lineColor)),
                    itemPlacer = remember(yStep) { VerticalAxis.ItemPlacer.step({ yStep }) }
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    line = rememberAxisLineComponent(fill = Fill(lineColor)),
                    label = rememberAxisLabelComponent(style = TextStyle(color = labelColor)),
                    valueFormatter = timeValueFormatter,
                    tick = rememberAxisTickComponent(fill = Fill(lineColor)),
                    guideline = rememberAxisGuidelineComponent(fill = Fill(lineColor)),
                    itemPlacer = remember(startingDate, location.timeZone) {
                        TimeHorizontalAxisItemPlacer(startingDate, location.timeZone)
                    }
                ),
                decorations = remember(series, outerRibbonColor, innerRibbonColor) {
                    listOf(
                        PercentileRibbonDecoration(
                            points = series.points,
                            outerFillColor = outerRibbonColor,
                            innerFillColor = innerRibbonColor,
                            verticalAxisPosition = Axis.Position.Vertical.End
                        )
                    )
                },
                marker = marker,
                markerVisibilityListener = markerVisibilityListener,
                markerController = CartesianMarkerController.rememberShowOnPress(consumeMoveEvents = true)
            ),
            modelProducer = modelProducer,
            modifier = Modifier
                .fillMaxWidth()
                .height(max(140f, context.windowHeightInDp.div(4)).dp),
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            animateIn = SettingsManager.getInstance(context).isElementsAnimationEnabled
        )

        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
        SpreadLegend(
            accentColor = accentColor,
            medianColor = medianLineColor,
            innerColor = innerRibbonColor,
            outerColor = outerRibbonColor
        )
    }
}

@Composable
private fun SpreadReadoutCard(
    location: Location,
    series: SpreadDaySeries,
    activePoint: SpreadChartPoint?,
    formatValue: (Double) -> String,
    accentColor: Color,
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (activePoint == null) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    text = stringResource(R.string.personal_spread_tap_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        R.string.personal_spread_members_meta,
                        series.memberCount,
                        series.modelId
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val stats = activePoint.stats
            val timeText = Date(activePoint.timestampEpochMs).getFormattedTime(
                location = location,
                context = context,
                twelveHour = context.is12Hour
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor
                    )
                    Text(
                        text = stringResource(
                            R.string.personal_spread_members_meta,
                            stats.memberCount,
                            series.modelId
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ReadoutMetricCell(
                        label = stringResource(R.string.personal_spread_mean),
                        value = formatValue(stats.mean),
                        modifier = Modifier.weight(1f)
                    )
                    ReadoutMetricCell(
                        label = stringResource(R.string.personal_spread_median),
                        value = formatValue(stats.p50),
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ReadoutMetricCell(
                        label = stringResource(R.string.personal_spread_p25_p75),
                        value = "${formatValue(stats.p25)} – ${formatValue(stats.p75)}",
                        modifier = Modifier.weight(1f)
                    )
                    ReadoutMetricCell(
                        label = stringResource(R.string.personal_spread_p10_p90),
                        value = "${formatValue(stats.p10)} – ${formatValue(stats.p90)}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadoutMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SpreadLegend(
    accentColor: Color,
    medianColor: Color,
    innerColor: Color,
    outerColor: Color,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .width(16.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accentColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.personal_spread_mean),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(modifier = Modifier.size(width = 16.dp, height = 4.dp)) {
                drawLine(
                    color = medianColor,
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = 4f,
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.personal_spread_median),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(innerColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.personal_spread_p25_p75),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(outerColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.personal_spread_p10_p90),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun breezylikePrecipMinMaxY(unit: org.breezyweather.unit.precipitation.PrecipitationUnit): Double {
    return breezyweather.domain.weather.model.Precipitation.PRECIPITATION_HOURLY_HEAVY
        .millimeters
        .toDouble(unit)
}

private fun formatMetricValue(
    context: Context,
    metric: SpreadMetric,
    value: Double,
    temperatureUnit: org.breezyweather.unit.temperature.TemperatureUnit,
    precipitationUnit: org.breezyweather.unit.precipitation.PrecipitationUnit,
    speedUnit: org.breezyweather.unit.speed.SpeedUnit,
): String {
    return when (metric) {
        SpreadMetric.TEMPERATURE -> value.toTemperature(temperatureUnit).formatMeasure(
            context = context,
            unit = temperatureUnit,
            valueWidth = UnitWidth.NARROW,
            unitWidth = UnitWidth.NARROW
        )
        SpreadMetric.PRECIPITATION -> value.toPrecipitation(precipitationUnit).formatMeasure(
            context = context,
            unit = precipitationUnit
        )
        SpreadMetric.WIND -> value.toSpeed(speedUnit).formatMeasure(context)
    }
}

private const val ENSEMBLE_SOURCE_ID = "openmeteo_ensemble_personal"
