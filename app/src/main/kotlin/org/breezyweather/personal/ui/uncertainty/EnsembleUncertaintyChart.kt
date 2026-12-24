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
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.Daily
import breezyweather.domain.weather.model.Hourly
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
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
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
import kotlinx.collections.immutable.ImmutableList
import org.breezyweather.R
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.formatPercent
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.toCalendarWithTimeZone
import org.breezyweather.common.extensions.toTimezoneSpecificHour
import org.breezyweather.common.extensions.windowHeightInDp
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.personal.ensemble.EnsembleModelLabels
import org.breezyweather.personal.ensemble.EnsembleSpreadSource
import org.breezyweather.personal.fallback.FallbackMetric
import org.breezyweather.personal.ui.common.ChartScrubHolder
import org.breezyweather.personal.ui.common.rememberCachedCartesianValueFormatter
import org.breezyweather.personal.ui.common.rememberEpochHourMarkerListener
import org.breezyweather.sources.personal.panahon.PanahonAtmoService
import org.breezyweather.ui.common.charts.compose.TimeHorizontalAxisItemPlacer
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.precipitation.PrecipitationUnit
import org.breezyweather.unit.precipitation.toPrecipitation
import org.breezyweather.unit.pressure.Pressure.Companion.hectopascals
import org.breezyweather.unit.pressure.Pressure.Companion.pascals
import org.breezyweather.unit.pressure.PressureUnit
import org.breezyweather.unit.pressure.toPressure
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.speed.SpeedUnit
import org.breezyweather.unit.speed.toSpeed
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.breezyweather.unit.temperature.TemperatureUnit
import org.breezyweather.unit.temperature.toTemperature
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Wraps an upstream hourly detail chart (Temperature, Precipitation, Wind, Humidity, or Pressure)
 * and adds the Weather Lab–style "Forecast spread (Mean & Percentiles)" Material 3 toggle chip
 * in TWO seamless modes:
 * - Mode A (Native Ensemble): plots the active ensemble model's Mean, P25–P75, and P10–P90 bands.
 * - Mode B (Overlay for ANY deterministic model): fetches free keyless Open-Meteo Ensemble
 *   (`ecmwf_ifs025`, 51 members, cached 30 min on IO) and renders P10–P90 + P25–P75 + Ensemble
 *   Mean alongside the active model's primary line.
 */
@Composable
fun EnsembleSpreadChartHost(
    location: Location,
    daily: Daily,
    hourlyList: ImmutableList<Hourly>,
    metric: SpreadMetric,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    standardChart: @Composable () -> Unit,
) {
    if (!enabled) {
        standardChart()
        return
    }

    val context = LocalContext.current
    val entryPoint = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            EnsembleSpreadEntryPoint::class.java
        )
    }
    val spreadViewModel: EnsembleSpreadViewModel = viewModel()

    val fallbackMetrics = remember(location.formattedId, location.forecastSource, entryPoint) {
        entryPoint.weatherFallbackStore().getFallbackMetrics(
            locationId = location.formattedId,
            forecastSourceId = location.forecastSource
        )
    }
    val (isNativeEnsemble, activeModelName) = remember(
        location.forecastSource,
        metric,
        fallbackMetrics,
        entryPoint
    ) {
        val activeSource = entryPoint.sourceManager().getWeatherSource(location.forecastSource)
        val native = activeSource is EnsembleSpreadSource || location.forecastSource == ENSEMBLE_SOURCE_ID
        val primaryName = (activeSource as? PanahonAtmoService)?.getActiveModelDisplayName()
            ?: activeSource?.name
            ?: location.forecastSource
        val resolvedName = resolveSpreadPrimaryModelName(
            metric = metric,
            primaryModelName = primaryName,
            fallbackMetrics = fallbackMetrics
        )
        native to resolvedName
    }

    val isSpreadEnabled by spreadViewModel.isSpreadEnabled.collectAsState()
    val stateKey = remember(location.formattedId, isNativeEnsemble, spreadViewModel) {
        spreadViewModel.stateKey(location.formattedId, isNativeEnsemble)
    }
    val loadState by remember(stateKey, spreadViewModel) {
        spreadViewModel.stateFlowFor(stateKey)
    }.collectAsState(initial = EnsembleLoadState.Idle)

    LaunchedEffect(stateKey, metric, isSpreadEnabled) {
        if (isSpreadEnabled) {
            spreadViewModel.ensureLoaded(
                formattedId = location.formattedId,
                latitude = location.latitude,
                longitude = location.longitude,
                timeZone = location.timeZone,
                isNativeEnsemble = isNativeEnsemble,
                requiredMetric = metric
            )
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        FilterChip(
            selected = isSpreadEnabled,
            onClick = { spreadViewModel.toggleSpread() },
            label = {
                Text(
                    text = stringResource(R.string.personal_spread_toggle),
                    style = MaterialTheme.typography.labelLarge
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = if (isSpreadEnabled) Icons.Filled.Check else Icons.Outlined.ShowChart,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        )
        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))

        if (!isSpreadEnabled) {
            standardChart()
            return@Column
        }

        when (val state = loadState) {
            EnsembleLoadState.Idle, EnsembleLoadState.Loading -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.personal_spread_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
                standardChart()
            }
            is EnsembleLoadState.Error -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.personal_spread_error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                spreadViewModel.ensureLoaded(
                                    formattedId = location.formattedId,
                                    latitude = location.latitude,
                                    longitude = location.longitude,
                                    timeZone = location.timeZone,
                                    isNativeEnsemble = isNativeEnsemble,
                                    requiredMetric = metric,
                                    forceRefresh = true
                                )
                            }
                        ) {
                            Text(text = stringResource(R.string.personal_spread_retry))
                        }
                    }
                }
                Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
                standardChart()
            }
            is EnsembleLoadState.Ready -> {
                val settings = remember(context) { SettingsManager.getInstance(context) }
                val temperatureUnit = remember(settings) { settings.getTemperatureUnit(context) }
                val precipitationUnit = remember(settings) { settings.getPrecipitationUnit(context) }
                val speedUnit = remember(settings) { settings.getSpeedUnit(context) }
                val pressureUnit = remember(settings) { settings.getPressureUnit(context) }

                val startingDate = remember(daily.date, location.timeZone) {
                    daily.date.toTimezoneSpecificHour(location.timeZone, 0)
                }
                val endingDate = remember(daily.date, location.timeZone) {
                    daily.date.toCalendarWithTimeZone(location.timeZone).apply {
                        add(Calendar.DAY_OF_MONTH, 1)
                    }.time.toTimezoneSpecificHour(location.timeZone, 0)
                }

                val primaryPoints = remember(
                    hourlyList,
                    isNativeEnsemble,
                    metric,
                    temperatureUnit,
                    precipitationUnit,
                    speedUnit,
                    pressureUnit,
                    location.timeZone
                ) {
                    if (isNativeEnsemble) {
                        emptyList()
                    } else {
                        extractPrimaryPoints(
                            hourlyList = hourlyList,
                            metric = metric,
                            temperatureUnit = temperatureUnit,
                            precipitationUnit = precipitationUnit,
                            speedUnit = speedUnit,
                            pressureUnit = pressureUnit,
                            timeZone = location.timeZone
                        )
                    }
                }

                val precipScale = remember(
                    state.entry,
                    startingDate.time,
                    endingDate.time,
                    metric,
                    hourlyList,
                    precipitationUnit
                ) {
                    if (metric == SpreadMetric.PRECIPITATION) {
                        val dayStart = startingDate.time
                        val dayEnd = endingDate.time
                        val maxEnsembleMm = state.entry.hourly
                            .asSequence()
                            .filter { it.timestampEpochMs in dayStart..dayEnd }
                            .mapNotNull { it.precipitationMm?.p90 }
                            .filter { it.isFinite() }
                            .maxOrNull() ?: 0.0
                        val maxPrimaryMm = hourlyList
                            .asSequence()
                            .filter { it.date.time in dayStart..dayEnd }
                            .mapNotNull { it.precipitation?.total?.inMillimeters }
                            .filter { it.isFinite() }
                            .maxOrNull() ?: 0.0
                        val (_, stepMm) = EnsembleSpreadExtractor.computeSmartPrecipUpperAndStep(
                            max(maxEnsembleMm, maxPrimaryMm)
                        )
                        val minUpperInUnit = 3.0.millimeters.toDouble(precipitationUnit).coerceAtLeast(0.1)
                        val stepInUnit = stepMm.millimeters.toDouble(precipitationUnit).coerceAtLeast(0.1)
                        minUpperInUnit to stepInUnit
                    } else {
                        null
                    }
                }

                val spreadSeries = remember(
                    state.entry,
                    startingDate.time,
                    endingDate.time,
                    metric,
                    primaryPoints,
                    precipScale,
                    temperatureUnit,
                    precipitationUnit,
                    speedUnit,
                    pressureUnit,
                    location.timeZone
                ) {
                    val yStep = metricStep(
                        metric = metric,
                        temperatureUnit = temperatureUnit,
                        precipitationUnit = precipitationUnit,
                        speedUnit = speedUnit,
                        pressureUnit = pressureUnit
                    )
                    when (metric) {
                        SpreadMetric.TEMPERATURE -> EnsembleSpreadExtractor.extractForDay(
                            entry = state.entry,
                            metric = metric,
                            dayStartMs = startingDate.time,
                            dayEndMs = endingDate.time,
                            valueConverter = { it.celsius.toDouble(temperatureUnit) },
                            yStep = yStep,
                            primaryPoints = primaryPoints,
                            timeZone = location.timeZone
                        )
                        SpreadMetric.PRECIPITATION -> EnsembleSpreadExtractor.extractForDay(
                            entry = state.entry,
                            metric = metric,
                            dayStartMs = startingDate.time,
                            dayEndMs = endingDate.time,
                            valueConverter = { it.millimeters.toDouble(precipitationUnit) },
                            minPositiveMaxY = precipScale?.first ?: 3.0.millimeters.toDouble(precipitationUnit),
                            yStep = precipScale?.second ?: yStep,
                            primaryPoints = primaryPoints,
                            timeZone = location.timeZone
                        )
                        SpreadMetric.WIND -> EnsembleSpreadExtractor.extractForDay(
                            entry = state.entry,
                            metric = metric,
                            dayStartMs = startingDate.time,
                            dayEndMs = endingDate.time,
                            valueConverter = { it.metersPerSecond.toDouble(speedUnit) },
                            minPositiveMaxY = 15.0.metersPerSecond.toDouble(speedUnit),
                            yStep = yStep,
                            primaryPoints = primaryPoints,
                            timeZone = location.timeZone
                        )
                        SpreadMetric.HUMIDITY -> EnsembleSpreadExtractor.extractForDay(
                            entry = state.entry,
                            metric = metric,
                            dayStartMs = startingDate.time,
                            dayEndMs = endingDate.time,
                            valueConverter = { it },
                            yStep = yStep,
                            primaryPoints = primaryPoints,
                            timeZone = location.timeZone
                        )
                        SpreadMetric.PRESSURE -> {
                            val stdPressure = PressureUnit.STANDARD.pascals.toDouble(pressureUnit)
                            EnsembleSpreadExtractor.extractForDay(
                                entry = state.entry,
                                metric = metric,
                                dayStartMs = startingDate.time,
                                dayEndMs = endingDate.time,
                                valueConverter = { it.hectopascals.toDouble(pressureUnit) },
                                yStep = yStep,
                                defaultMinY = stdPressure - yStep * 1.6,
                                defaultMaxY = stdPressure + yStep * 1.6,
                                primaryPoints = primaryPoints,
                                timeZone = location.timeZone
                            )
                        }
                    }
                }

                if (spreadSeries == null) {
                    Text(
                        text = stringResource(R.string.personal_spread_unavailable_day),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
                    standardChart()
                } else {
                    val yStep = precipScale?.second ?: metricStep(
                        metric = metric,
                        temperatureUnit = temperatureUnit,
                        precipitationUnit = precipitationUnit,
                        speedUnit = speedUnit,
                        pressureUnit = pressureUnit
                    )
                    val formatValueLambda = remember(
                        context,
                        metric,
                        temperatureUnit,
                        precipitationUnit,
                        speedUnit,
                        pressureUnit
                    ) {
                        { value: Double ->
                            formatMetricValue(
                                context = context,
                                metric = metric,
                                value = value,
                                temperatureUnit = temperatureUnit,
                                precipitationUnit = precipitationUnit,
                                speedUnit = speedUnit,
                                pressureUnit = pressureUnit
                            )
                        }
                    }
                    EnsembleUncertaintyChartContent(
                        location = location,
                        startingDate = startingDate,
                        endingDate = endingDate,
                        metric = metric,
                        series = spreadSeries,
                        isOverlayMode = !isNativeEnsemble && spreadSeries.primaryPoints.size >= 2,
                        activeModelName = activeModelName,
                        formatValue = formatValueLambda,
                        yStep = yStep
                    )
                }
            }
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
    isOverlayMode: Boolean,
    activeModelName: String,
    formatValue: (Double) -> String,
    yStep: Double,
) {
    val context = LocalContext.current
    val isLightTheme = ThemeManager.isLightTheme(context, location)
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryModelColor = MaterialTheme.colorScheme.primary

    val spreadAccentColor = when (metric) {
        SpreadMetric.TEMPERATURE -> if (isLightTheme) Color(0xFFE06D3B) else Color(0xFFFF9E6D)
        SpreadMetric.PRECIPITATION -> if (isLightTheme) Color(0xFF0288D1) else Color(0xFF4FC3F7)
        SpreadMetric.WIND -> MaterialTheme.colorScheme.tertiary
        SpreadMetric.HUMIDITY -> if (isLightTheme) Color(0xFF00897B) else Color(0xFF4DB6AC)
        SpreadMetric.PRESSURE -> if (isLightTheme) Color(0xFF7E57C2) else Color(0xFFB39DDB)
    }
    val outerRibbonColor = if (metric == SpreadMetric.PRECIPITATION) {
        spreadAccentColor.copy(alpha = if (isLightTheme) 0.22f else 0.24f)
    } else {
        spreadAccentColor.copy(alpha = if (isLightTheme) 0.16f else 0.24f)
    }
    val innerRibbonColor = if (metric == SpreadMetric.PRECIPITATION) {
        spreadAccentColor.copy(alpha = if (isLightTheme) 0.42f else 0.44f)
    } else {
        spreadAccentColor.copy(alpha = if (isLightTheme) 0.34f else 0.42f)
    }
    val outerBorderColor = if (metric == SpreadMetric.PRECIPITATION) {
        spreadAccentColor.copy(alpha = if (isLightTheme) 0.55f else 0.58f)
    } else {
        spreadAccentColor.copy(alpha = if (isLightTheme) 0.36f else 0.42f)
    }
    val secondaryLineColor = when {
        metric == SpreadMetric.PRECIPITATION -> if (isLightTheme) Color(0xFFE65100) else Color(0xFFFFB74D)
        isOverlayMode -> spreadAccentColor
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
    }
    val primaryLineColor = when {
        metric == SpreadMetric.PRECIPITATION && isOverlayMode ->
            if (isLightTheme) Color(0xFF1565C0) else Color(0xFF82B1FF)
        isOverlayMode -> primaryModelColor
        else -> spreadAccentColor
    }

    val unifiedSlots = remember(series, isOverlayMode, location.timeZone) {
        EnsembleSpreadExtractor.buildUnifiedScrubSlots(series, isOverlayMode, location.timeZone)
    }
    val slotsByEpochHour = remember(unifiedSlots) {
        EnsembleSpreadExtractor.buildScrubSlotMapByEpochHour(unifiedSlots)
    }
    val sortedEpochHours = remember(unifiedSlots) { unifiedSlots.map { it.epochHour } }

    // Single stable scrub holder so Vico's marker listener and valueFormatter never hold an
    // orphaned instance across series updates; cleared cleanly whenever day/series changes.
    val scrubHolder = remember { ChartScrubHolder() }
    LaunchedEffect(series, isOverlayMode) {
        scrubHolder.clear()
    }
    val markerVisibilityListener = rememberEpochHourMarkerListener(
        sortedEpochHours = sortedEpochHours,
        availableEpochHours = slotsByEpochHour.keys,
        timeZone = location.timeZone,
        scrubHolder = scrubHolder
    )

    val modelProducer = remember { CartesianChartModelProducer() }
    LaunchedEffect(series, isOverlayMode) {
        modelProducer.runTransaction {
            lineModel {
                if (isOverlayMode) {
                    series(
                        x = series.primaryPoints.map { it.timestampEpochMs },
                        y = series.primaryPoints.map { it.value }
                    )
                    series(
                        x = series.points.map { it.timestampEpochMs },
                        y = series.points.map { it.stats.mean }
                    )
                } else {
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
    }

    val is12Hour = context.is12Hour
    val timeValueFormatter = rememberCachedCartesianValueFormatter(location.timeZone, is12Hour) { value ->
        Date(value.toLong()).getFormattedTime(location, context, is12Hour)
    }
    val endAxisFormatter = rememberCachedCartesianValueFormatter(formatValue) { value ->
        formatValue(value)
    }

    val slotTimeLabelsByEpochHour = remember(unifiedSlots, location, is12Hour) {
        HashMap<Long, String>(unifiedSlots.size).apply {
            unifiedSlots.forEach { slot ->
                put(slot.epochHour, Date(slot.timestampEpochMs).getFormattedTime(location, context, is12Hour))
            }
        }
    }
    val markerLabelsByEpochHour = remember(unifiedSlots, slotTimeLabelsByEpochHour, formatValue) {
        HashMap<Long, String>(unifiedSlots.size).apply {
            unifiedSlots.forEach { slot ->
                val time = slotTimeLabelsByEpochHour[slot.epochHour].orEmpty()
                put(slot.epochHour, "$time · ${formatValue(slot.headlineValue)}")
            }
        }
    }
    val currentSortedEpochHours by rememberUpdatedState(sortedEpochHours)
    val currentAvailableEpochHours by rememberUpdatedState(slotsByEpochHour.keys)
    val currentMarkerLabelsByEpochHour by rememberUpdatedState(markerLabelsByEpochHour)
    val currentTimeZone by rememberUpdatedState(location.timeZone)

    val markerFormatter = remember(scrubHolder) {
        DefaultCartesianMarker.ValueFormatter { _, targets ->
            val x = targets.firstOrNull()?.x?.takeIf { it.isFinite() }?.roundToLong()
                ?: return@ValueFormatter ""
            val epochHour = scrubHolder.syncFromEpochMs(
                rawEpochMs = x,
                sortedEpochHours = currentSortedEpochHours,
                availableEpochHours = currentAvailableEpochHours,
                timeZone = currentTimeZone
            )
            currentMarkerLabelsByEpochHour[epochHour].orEmpty()
        }
    }

    val markerBgColor = remember(context, isLightTheme) {
        Color(context.getThemeColor(androidx.appcompat.R.attr.colorPrimary))
    }
    val markerTextColor = remember(context, isLightTheme) {
        Color(context.getThemeColor(com.google.android.material.R.attr.colorOnPrimary))
    }
    val marker = rememberDefaultCartesianMarker(
        label = rememberTextComponent(
            style = remember(markerTextColor) {
                TextStyle(
                    color = markerTextColor,
                    textAlign = TextAlign.Center
                )
            },
            background = rememberShapeComponent(
                fill = remember(markerBgColor) { Fill(markerBgColor) },
                shape = remember { RoundedCornerShape(50) }
            ),
            padding = Insets(
                dimensionResource(R.dimen.normal_margin),
                dimensionResource(R.dimen.small_margin)
            ),
            minWidth = TextComponent.MinWidth.fixed(40.dp)
        ),
        guideline = rememberLineComponent(fill = remember(labelColor) { Fill(labelColor) }),
        valueFormatter = markerFormatter
    )

    val rangeProvider = remember(startingDate, endingDate, series.minY, series.maxY) {
        CartesianLayerRangeProvider.fixed(
            minX = startingDate.time.toDouble(),
            maxX = endingDate.time.toDouble(),
            minY = series.minY,
            maxY = series.maxY
        )
    }
    val decorations = remember(series, outerRibbonColor, innerRibbonColor, outerBorderColor) {
        listOf(
            PercentileRibbonDecoration(
                points = series.points,
                outerFillColor = outerRibbonColor,
                innerFillColor = innerRibbonColor,
                outerBorderColor = outerBorderColor,
                verticalAxisPosition = Axis.Position.Vertical.End
            )
        )
    }

    val primaryLine = LineCartesianLayer.rememberLine(
        fill = remember(primaryLineColor) { LineCartesianLayer.LineFill.single(Fill(primaryLineColor)) },
        areaFill = null,
        stroke = remember { LineCartesianLayer.LineStroke.Continuous(3.2.dp) },
        interpolator = LineCartesianLayer.Interpolator.Sharp
    )
    val secondaryLine = LineCartesianLayer.rememberLine(
        fill = remember(secondaryLineColor) { LineCartesianLayer.LineFill.single(Fill(secondaryLineColor)) },
        areaFill = null,
        stroke = remember {
            LineCartesianLayer.LineStroke.Dashed(
                thickness = 2.4.dp,
                dashLength = 6.dp,
                gapLength = 4.dp
            )
        },
        interpolator = LineCartesianLayer.Interpolator.Sharp
    )
    val lineProvider = remember(primaryLine, secondaryLine) {
        LineCartesianLayer.LineProvider.series(primaryLine, secondaryLine)
    }
    val lineFillObj = remember(lineColor) { Fill(lineColor) }
    val labelTextStyle = remember(labelColor) { TextStyle(color = labelColor) }
    val axisLine = rememberAxisLineComponent(fill = lineFillObj)
    val axisLabel = rememberAxisLabelComponent(style = labelTextStyle)
    val axisTick = rememberAxisTickComponent(fill = lineFillObj)
    val axisGuideline = rememberAxisGuidelineComponent(fill = lineFillObj)
    val endAxisItemPlacer = remember(yStep) { VerticalAxis.ItemPlacer.step({ yStep }) }
    val bottomAxisItemPlacer = remember(startingDate, location.timeZone) {
        TimeHorizontalAxisItemPlacer(startingDate, location.timeZone)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SpreadReadoutCard(
            series = series,
            slotsByEpochHour = slotsByEpochHour,
            slotTimeLabelsByEpochHour = slotTimeLabelsByEpochHour,
            isOverlayMode = isOverlayMode,
            activeModelName = activeModelName,
            scrubHolder = scrubHolder,
            formatValue = formatValue,
            accentColor = primaryLineColor
        )
        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))

        CartesianChartHost(
            chart = rememberCartesianChart(
                rememberLineCartesianLayer(
                    lineProvider = lineProvider,
                    rangeProvider = rangeProvider,
                    verticalAxisPosition = Axis.Position.Vertical.End
                ),
                endAxis = VerticalAxis.rememberEnd(
                    line = axisLine,
                    label = axisLabel,
                    valueFormatter = endAxisFormatter,
                    tick = axisTick,
                    guideline = axisGuideline,
                    itemPlacer = endAxisItemPlacer
                ),
                bottomAxis = HorizontalAxis.rememberBottom(
                    line = axisLine,
                    label = axisLabel,
                    valueFormatter = timeValueFormatter,
                    tick = axisTick,
                    guideline = axisGuideline,
                    itemPlacer = bottomAxisItemPlacer
                ),
                decorations = decorations,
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

        if (metric == SpreadMetric.PRECIPITATION && series.isAllZeroSpread) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Text(
                    text = stringResource(R.string.personal_spread_precip_all_zero, series.memberCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.small_margin)))
        SpreadLegend(
            isOverlayMode = isOverlayMode,
            activeModelName = activeModelName,
            ensembleModelLabel = EnsembleModelLabels.displayName(series.modelId),
            primaryLineColor = primaryLineColor,
            secondaryLineColor = secondaryLineColor,
            innerColor = innerRibbonColor,
            outerColor = outerRibbonColor
        )
    }
}

@Composable
private fun SpreadReadoutCard(
    series: SpreadDaySeries,
    slotsByEpochHour: Map<Long, UnifiedSpreadScrubSlot>,
    slotTimeLabelsByEpochHour: Map<Long, String>,
    isOverlayMode: Boolean,
    activeModelName: String,
    scrubHolder: ChartScrubHolder,
    formatValue: (Double) -> String,
    accentColor: Color,
) {
    val modelLabel = EnsembleModelLabels.displayName(series.modelId)

    val activeEpochHour = scrubHolder.activeEpochHour
    val activeSlot = if (activeEpochHour != ChartScrubHolder.NO_EPOCH_HOUR) {
        slotsByEpochHour[activeEpochHour]
    } else {
        null
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (activeSlot == null) {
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
                        modelLabel
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val stats = activeSlot.ensembleStats
            val timeText = slotTimeLabelsByEpochHour[activeSlot.epochHour].orEmpty()
            val primaryValue = activeSlot.primaryValue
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
                            modelLabel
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
                    if (isOverlayMode && primaryValue != null) {
                        ReadoutMetricCell(
                            label = activeModelName,
                            value = formatValue(primaryValue),
                            modifier = Modifier.weight(1f)
                        )
                        ReadoutMetricCell(
                            label = stringResource(R.string.personal_spread_ensemble_mean),
                            value = formatValue(stats.mean),
                            modifier = Modifier.weight(1f)
                        )
                    } else {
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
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
    isOverlayMode: Boolean,
    activeModelName: String,
    ensembleModelLabel: String,
    primaryLineColor: Color,
    secondaryLineColor: Color,
    innerColor: Color,
    outerColor: Color,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth()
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
                        .background(primaryLineColor)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isOverlayMode) activeModelName else stringResource(R.string.personal_spread_mean),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Canvas(modifier = Modifier.size(width = 16.dp, height = 4.dp)) {
                    drawLine(
                        color = secondaryLineColor,
                        start = Offset(0f, size.height / 2f),
                        end = Offset(size.width, size.height / 2f),
                        strokeWidth = 4f,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isOverlayMode) {
                        stringResource(R.string.personal_spread_ensemble_mean)
                    } else {
                        stringResource(R.string.personal_spread_median)
                    },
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
        Text(
            text = stringResource(R.string.personal_spread_overlay_legend, ensembleModelLabel),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun extractPrimaryPoints(
    hourlyList: List<Hourly>,
    metric: SpreadMetric,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
    pressureUnit: PressureUnit,
    timeZone: TimeZone,
): List<PrimaryChartPoint> {
    return hourlyList.mapNotNull { hourly ->
        val rawValue = when (metric) {
            SpreadMetric.TEMPERATURE -> hourly.temperature?.temperature?.toDouble(temperatureUnit)
            SpreadMetric.PRECIPITATION -> hourly.precipitation?.total?.toDouble(precipitationUnit)
            SpreadMetric.WIND -> hourly.wind?.speed?.toDouble(speedUnit)
            SpreadMetric.HUMIDITY -> hourly.relativeHumidity?.inPercent
            SpreadMetric.PRESSURE -> hourly.pressure?.toDouble(pressureUnit)
        } ?: return@mapNotNull null

        if (!rawValue.isFinite()) return@mapNotNull null
        // Snap strictly to location-timezone hour boundary so Mode B primary & ensemble share exact epochHour keys.
        val hourAlignedTs = EnsembleSpreadExtractor.snapToLocationHourMs(hourly.date.time, timeZone)
        PrimaryChartPoint(
            timestampEpochMs = hourAlignedTs,
            value = rawValue
        )
    }
}

private fun metricStep(
    metric: SpreadMetric,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
    pressureUnit: PressureUnit,
): Double {
    return when (metric) {
        SpreadMetric.TEMPERATURE -> temperatureUnit.chartStep
        SpreadMetric.PRECIPITATION -> precipitationUnit.chartStep
        SpreadMetric.WIND -> speedUnit.chartStep
        SpreadMetric.HUMIDITY -> 20.0
        SpreadMetric.PRESSURE -> pressureUnit.chartStep
    }
}

private fun breezylikePrecipMinMaxY(unit: PrecipitationUnit): Double {
    return breezyweather.domain.weather.model.Precipitation.PRECIPITATION_HOURLY_HEAVY
        .millimeters
        .toDouble(unit)
}

private fun formatMetricValue(
    context: Context,
    metric: SpreadMetric,
    value: Double,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
    pressureUnit: PressureUnit,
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
        SpreadMetric.HUMIDITY -> value.coerceIn(0.0, 100.0).percent.formatPercent(context)
        SpreadMetric.PRESSURE -> value.toPressure(pressureUnit).formatMeasure(context)
    }
}

private const val ENSEMBLE_SOURCE_ID = "openmeteo_ensemble_personal"
private const val SCRUB_MATCH_TOLERANCE_MS = 90L * 60_000L

internal fun resolveSpreadPrimaryModelName(
    metric: SpreadMetric,
    primaryModelName: String,
    fallbackMetrics: Set<FallbackMetric>,
): String {
    val fallbackMetric = when (metric) {
        SpreadMetric.TEMPERATURE -> FallbackMetric.AIR_TEMPERATURE
        SpreadMetric.HUMIDITY -> FallbackMetric.HUMIDITY
        SpreadMetric.PRESSURE -> FallbackMetric.PRESSURE
        SpreadMetric.PRECIPITATION, SpreadMetric.WIND -> null
    }
    return if (fallbackMetric != null && fallbackMetric in fallbackMetrics) {
        "Open-Meteo (Fallback)"
    } else {
        primaryModelName
    }
}
