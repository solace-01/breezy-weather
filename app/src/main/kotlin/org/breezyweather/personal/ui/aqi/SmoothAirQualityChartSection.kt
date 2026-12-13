package org.breezyweather.personal.ui.aqi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.AirQuality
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
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.decoration.HorizontalLine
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
import com.patrykandpatrick.vico.compose.common.Position
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import org.breezyweather.R
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.isRtl
import org.breezyweather.common.extensions.roundUpToNearestMultiplier
import org.breezyweather.common.extensions.toCalendarWithTimeZone
import org.breezyweather.common.extensions.toDate
import org.breezyweather.common.extensions.toTimezoneSpecificHour
import org.breezyweather.common.extensions.windowHeightInDp
import org.breezyweather.common.options.appearance.DetailScreen
import org.breezyweather.common.utils.UnitUtils
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.domain.weather.index.PollutantIndex
import org.breezyweather.domain.weather.model.getColor
import org.breezyweather.domain.weather.model.getConcentration
import org.breezyweather.domain.weather.model.getIndex
import org.breezyweather.domain.weather.model.getName
import org.breezyweather.ui.common.charts.compose.SpecificVerticalAxisItemPlacer
import org.breezyweather.ui.common.charts.compose.TimeHorizontalAxisItemPlacer
import org.breezyweather.ui.common.charts.compose.TimeTopAxisItemPlacer
import org.breezyweather.ui.details.components.TextFixedHeight
import org.breezyweather.ui.details.components.UnavailableChart
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.unit.formatting.format
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

@Immutable
data class AqiChartSeriesData(
    val xValues: ImmutableList<Long>,
    val yValues: ImmutableList<Double>,
    val itemsByTimestamp: ImmutableMap<Long, AirQuality>,
    val topAxisLabels: ImmutableMap<Long, String>,
    val maxY: Int,
    val thresholds: ImmutableList<Int>,
    val warningThreshold: Double,
)

/**
 * Pure JVM pre-computation builder that extracts all AQI & per-pollutant chart series in a single
 * pass over [hourlyList], eliminating per-frame sorting, filtering, and formatting on tab switches
 * or chart scrub gestures.
 */
object AqiChartSeriesBuilder {

    fun buildSeriesMap(
        hourlyList: List<Hourly>,
        supportedPollutants: List<PollutantIndex>,
        formatTopLabel: (Int) -> String,
    ): Map<PollutantIndex?, AqiChartSeriesData> {
        val keys: List<PollutantIndex?> = buildList(supportedPollutants.size + 1) {
            add(null)
            supportedPollutants.forEach { add(it) }
        }
        val sortedHourly = hourlyList.sortedBy { it.date.time }

        return buildMap(keys.size) {
            keys.forEach { pollutant ->
                put(pollutant, buildSingleSeries(sortedHourly, pollutant, formatTopLabel))
            }
        }
    }

    fun buildSingleSeries(
        sortedHourly: List<Hourly>,
        pollutant: PollutantIndex?,
        formatTopLabel: (Int) -> String,
    ): AqiChartSeriesData {
        val xList = ArrayList<Long>(sortedHourly.size)
        val yList = ArrayList<Double>(sortedHourly.size)
        val itemMap = LinkedHashMap<Long, AirQuality>(sortedHourly.size)
        val topLabels = LinkedHashMap<Long, String>(sortedHourly.size)

        var peakRounded = 0
        for (hourly in sortedHourly) {
            val aq = hourly.airQuality ?: continue
            val ts = hourly.date.time
            val yValue: Double? = if (pollutant == null) {
                aq.getIndex()?.toDouble()
            } else {
                aq.getConcentration(pollutant)
            }
            if (yValue == null || !yValue.isFinite()) continue
            if (itemMap.containsKey(ts)) continue

            xList.add(ts)
            yList.add(yValue)
            itemMap[ts] = aq

            val topRounded = if (pollutant == null) {
                yValue.roundToInt()
            } else {
                yValue.roundToInt()
            }
            topLabels[ts] = formatTopLabel(topRounded)

            val candidateMax = if (pollutant == null) {
                yValue.roundToInt()
            } else {
                yValue.roundUpToNearestMultiplier(1.0).roundToInt()
            }
            if (candidateMax > peakRounded) {
                peakRounded = candidateMax
            }
        }

        val thresholdsList = (pollutant?.thresholds ?: PollutantIndex.aqiThresholds).toImmutableList()
        val baselineMax = pollutant?.maxY ?: PollutantIndex.aqiThresholds[4]
        val maxY = max(baselineMax, peakRounded)
        val warningThreshold = (pollutant?.thresholds?.getOrNull(3) ?: PollutantIndex.aqiThresholds[3]).toDouble()

        return AqiChartSeriesData(
            xValues = xList.toImmutableList(),
            yValues = yList.toImmutableList(),
            itemsByTimestamp = itemMap.toImmutableMap(),
            topAxisLabels = topLabels.toImmutableMap(),
            maxY = maxY,
            thresholds = thresholdsList,
            warningThreshold = warningThreshold
        )
    }
}

@Composable
fun SmoothAirQualityHeaderAndChart(
    location: Location,
    supportedPollutants: ImmutableList<PollutantIndex>,
    selectedPollutant: PollutantIndex?,
    hourlyList: ImmutableList<Hourly>,
    daily: Daily,
    defaultValue: Pair<Date, AirQuality>?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val locale: Locale = context.currentLocale

    val seriesByPollutant = remember(hourlyList, supportedPollutants, locale) {
        AqiChartSeriesBuilder.buildSeriesMap(
            hourlyList = hourlyList,
            supportedPollutants = supportedPollutants,
            formatTopLabel = { value -> value.format(decimals = 0, locale = locale) }
        )
    }

    val activeSeries = seriesByPollutant[selectedPollutant]
    // Keep scrubbed timestamp isolated inside state so reading it in SmoothAirQualityReadoutHeader
    // NEVER triggers recomposition of the chart, pollutant switcher, or ActualVsForecastCard.
    val activeTimestampState = remember(hourlyList) { mutableStateOf<Long?>(null) }

    LaunchedEffect(selectedPollutant, activeSeries) {
        val currentTs = activeTimestampState.value
        if (currentTs != null && activeSeries?.itemsByTimestamp?.containsKey(currentTs) != true) {
            activeTimestampState.value = null
        }
    }

    val onActiveTimestampChanged = remember(activeTimestampState) {
        { ts: Long? -> activeTimestampState.value = ts }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SmoothAirQualityReadoutHeader(
            location = location,
            daily = daily,
            selectedPollutant = selectedPollutant,
            defaultValue = defaultValue,
            activeSeries = activeSeries,
            activeTimestampProvider = { activeTimestampState.value }
        )
        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
        if (activeSeries != null && activeSeries.xValues.size >= DetailScreen.CHART_MIN_COUNT) {
            SmoothAirQualityVicoChart(
                location = location,
                selectedPollutant = selectedPollutant,
                series = activeSeries,
                daily = daily,
                onActiveTimestampChanged = onActiveTimestampChanged
            )
        } else {
            UnavailableChart(activeSeries?.xValues?.size ?: 0)
        }
    }
}

@Composable
private fun SmoothAirQualityReadoutHeader(
    location: Location,
    daily: Daily,
    selectedPollutant: PollutantIndex?,
    defaultValue: Pair<Date, AirQuality>?,
    activeSeries: AqiChartSeriesData?,
    activeTimestampProvider: () -> Long?,
) {
    val context = LocalContext.current
    val activeItem by remember(activeSeries, activeTimestampProvider) {
        derivedStateOf {
            activeTimestampProvider()?.let { ts ->
                activeSeries?.itemsByTimestamp?.get(ts)?.let { aq ->
                    Pair(ts.toDate(), aq)
                }
            }
        }
    }

    val currentActive = activeItem
    if (currentActive != null) {
        SmoothAirQualityItem(
            header = currentActive.first.getFormattedTime(location, context, context.is12Hour),
            selectedPollutant = selectedPollutant,
            airQuality = currentActive.second
        )
    } else if (daily.airQuality?.isValid == true) {
        SmoothAirQualityItem(
            header = stringResource(R.string.air_quality_average),
            selectedPollutant = selectedPollutant,
            airQuality = daily.airQuality
        )
    } else {
        SmoothAirQualityItem(
            header = defaultValue?.first?.getFormattedTime(location, context, context.is12Hour),
            selectedPollutant = selectedPollutant,
            airQuality = defaultValue?.second
        )
    }
}

@Composable
private fun SmoothAirQualityItem(
    header: String?,
    selectedPollutant: PollutantIndex?,
    airQuality: AirQuality?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.small_margin)),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        Icon(
            modifier = Modifier.size(dimensionResource(R.dimen.material_icon_size)),
            painter = painterResource(R.drawable.ic_circle),
            contentDescription = null,
            tint = airQuality?.getColor(context, selectedPollutant)?.let { Color(it) } ?: Color.Transparent
        )
        Column {
            TextFixedHeight(
                text = header ?: "",
                style = MaterialTheme.typography.labelMedium
            )
            TextFixedHeight(
                text = buildAnnotatedString {
                    if (selectedPollutant == null) {
                        airQuality?.getIndex()?.let {
                            append(it.format(decimals = 0, locale = context.currentLocale))
                            append(" ")
                        }
                    } else {
                        airQuality?.getConcentration(selectedPollutant)?.let {
                            append(
                                UnitUtils.formatUnitsDifferentFontSize(
                                    formattedMeasure = PollutantIndex.getUnit(selectedPollutant)
                                        .formatMeasure(context, it),
                                    fontSize = MaterialTheme.typography.headlineSmall.fontSize
                                )
                            )
                            append(" ")
                        }
                    }
                    airQuality?.getName(context, selectedPollutant)?.let {
                        withStyle(
                            style = SpanStyle(
                                fontSize = MaterialTheme.typography.headlineSmall.fontSize,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        ) {
                            append(it)
                        }
                    }
                },
                style = MaterialTheme.typography.displaySmall
            )
        }
    }
}

@Composable
private fun SmoothAirQualityVicoChart(
    location: Location,
    selectedPollutant: PollutantIndex?,
    series: AqiChartSeriesData,
    daily: Daily,
    onActiveTimestampChanged: (Long?) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val settings = remember(context) { SettingsManager.getInstance(context) }
    val isTrendHorizontalLinesEnabled = settings.isTrendHorizontalLinesEnabled
    val isElementsAnimationEnabled = settings.isElementsAnimationEnabled
    val is12Hour = context.is12Hour
    val isRtl = context.isRtl
    val locale = context.currentLocale

    val modelProducer = remember { CartesianChartModelProducer() }
    LaunchedEffect(series) {
        modelProducer.runTransaction {
            lineModel {
                series(
                    x = series.xValues,
                    y = series.yValues
                )
            }
        }
    }

    val onTimestampCallback by rememberUpdatedState(onActiveTimestampChanged)
    val markerVisibilityListener = remember {
        object : CartesianMarkerVisibilityListener {
            private var lastTimestampMs: Long? = Long.MIN_VALUE

            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val ts = targets.firstOrNull()?.x?.toLong()
                if (ts != lastTimestampMs) {
                    lastTimestampMs = ts
                    onTimestampCallback(ts)
                }
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                onShown(marker, targets)
            }

            override fun onHidden(marker: CartesianMarker) {
                if (lastTimestampMs != Long.MIN_VALUE) {
                    lastTimestampMs = Long.MIN_VALUE
                    onTimestampCallback(null)
                }
            }
        }
    }

    val startingDate = remember(daily.date, location.timeZone) {
        daily.date.toTimezoneSpecificHour(location.timeZone, 0)
    }
    val endingDate = remember(daily.date, location.timeZone) {
        daily.date.toCalendarWithTimeZone(location.timeZone).apply {
            add(Calendar.DAY_OF_MONTH, 1)
        }.time.toTimezoneSpecificHour(location.timeZone, 0)
    }

    val rangeProvider = remember(startingDate, endingDate, series.maxY) {
        CartesianLayerRangeProvider.fixed(
            minX = startingDate.time.toDouble(),
            maxX = endingDate.time.toDouble(),
            minY = null,
            maxY = series.maxY.toDouble()
        )
    }

    val isLightTheme = ThemeManager.isLightTheme(context, location)
    val lineColor = remember(context, isLightTheme) {
        Color(context.getThemeColor(com.google.android.material.R.attr.colorOutline))
    }
    val labelColor = colorResource(
        if (isLightTheme) R.color.colorTextGrey else R.color.colorTextGrey2nd
    )

    val reversedLevelColors = remember(resources) {
        resources.getIntArray(PollutantIndex.colorsArrayId).reversed().map { Color(it) }
    }
    val colorScale = remember(selectedPollutant, reversedLevelColors) {
        (selectedPollutant?.thresholds ?: PollutantIndex.aqiThresholds)
            .reversed()
            .map { it.toFloat() }
            .zip(reversedLevelColors)
            .toMap()
            .toImmutableMap()
    }

    val timeValueFormatter = remember(location.timeZone, is12Hour, locale) {
        CartesianValueFormatter { _, value, _ ->
            Date(value.toLong()).getFormattedTime(location, context, is12Hour)
        }
    }
    val endAxisValueFormatter = remember(selectedPollutant, locale) {
        CartesianValueFormatter { _, value, _ ->
            if (selectedPollutant == null) {
                value.roundToInt().format(decimals = 0, locale = locale)
            } else {
                PollutantIndex.getUnit(selectedPollutant).formatMeasure(context, value)
            }
        }
    }
    val topAxisValueFormatter = remember(series) {
        CartesianValueFormatter { _, value, _ ->
            series.topAxisLabels[value.toLong()] ?: "-"
        }
    }

    val topAxisItemPlacer = remember(series.xValues) {
        TimeTopAxisItemPlacer(series.xValues)
    }
    val bottomAxisItemPlacer = remember(startingDate, location.timeZone) {
        TimeHorizontalAxisItemPlacer(startingDate, location.timeZone)
    }
    val endAxisItemPlacer = remember(series.thresholds, series.maxY) {
        SpecificVerticalAxisItemPlacer(
            series.thresholds
                .map { it.toDouble() }
                .toMutableList()
                .apply {
                    if (series.maxY > last()) {
                        add(series.maxY.toDouble())
                    }
                }
        )
    }

    val warningLabel = remember(resources) {
        resources.getStringArray(R.array.air_quality_levels)[3]
    }
    val axisPosition = if (isRtl) Axis.Position.Vertical.Start else Axis.Position.Vertical.End

    val lineLayer = rememberLineCartesianLayer(
        lineProvider = LineCartesianLayer.LineProvider.series(
            LineCartesianLayer.rememberLine(
                fill = LineCartesianLayer.LineFill.colorScale(axisPosition) {
                    colorScale.entries.forEach { it.value at it.key }
                },
                areaFill = LineCartesianLayer.AreaFill.colorScale(axisPosition) {
                    colorScale.entries.forEach {
                        Color(
                            ColorUtils.setAlphaComponent(it.value.toArgb(), (255 * 0.5).roundToInt())
                        ) at it.key
                    }
                },
                stroke = LineCartesianLayer.LineStroke.Continuous(5.dp)
            )
        ),
        rangeProvider = rangeProvider
    )

    val marker = rememberDefaultCartesianMarker(
        label = rememberTextComponent(
            style = TextStyle(color = Color.Transparent)
        ),
        guideline = rememberLineComponent(fill = Fill(labelColor)),
        valueFormatter = remember {
            DefaultCartesianMarker.ValueFormatter.default(colorCode = false)
        }
    )

    val warningLineComponent = rememberLineComponent(fill = Fill(lineColor))
    val warningLabelComponent = rememberTextComponent(style = TextStyle(color = labelColor))
    val horizontalWarningLine = remember(
        series.warningThreshold,
        warningLineComponent,
        warningLabelComponent,
        warningLabel
    ) {
        HorizontalLine(
            y = { series.warningThreshold },
            verticalLabelPosition = Position.Vertical.Bottom,
            line = warningLineComponent,
            labelComponent = warningLabelComponent,
            label = { warningLabel }
        )
    }
    val decorations = remember(isTrendHorizontalLinesEnabled, horizontalWarningLine) {
        if (isTrendHorizontalLinesEnabled) listOf(horizontalWarningLine) else emptyList()
    }

    CartesianChartHost(
        chart = rememberCartesianChart(
            lineLayer,
            endAxis = VerticalAxis.rememberEnd(
                line = rememberAxisLineComponent(fill = Fill(lineColor)),
                label = rememberAxisLabelComponent(style = TextStyle(color = labelColor)),
                valueFormatter = endAxisValueFormatter,
                tick = rememberAxisTickComponent(fill = Fill(lineColor)),
                guideline = rememberAxisGuidelineComponent(fill = Fill(lineColor)),
                itemPlacer = endAxisItemPlacer
            ),
            bottomAxis = HorizontalAxis.rememberBottom(
                line = rememberAxisLineComponent(fill = Fill(lineColor)),
                label = rememberAxisLabelComponent(style = TextStyle(color = labelColor)),
                valueFormatter = timeValueFormatter,
                tick = rememberAxisTickComponent(fill = Fill(lineColor)),
                guideline = rememberAxisGuidelineComponent(fill = Fill(lineColor)),
                itemPlacer = bottomAxisItemPlacer
            ),
            topAxis = HorizontalAxis.rememberTop(
                line = rememberAxisLineComponent(fill = Fill(lineColor)),
                label = rememberAxisLabelComponent(style = TextStyle(color = labelColor)),
                valueFormatter = topAxisValueFormatter,
                tick = null,
                guideline = null,
                itemPlacer = topAxisItemPlacer
            ),
            decorations = decorations,
            marker = marker,
            markerVisibilityListener = markerVisibilityListener,
            markerController = CartesianMarkerController.rememberShowOnPress(consumeMoveEvents = true)
        ),
        modelProducer = modelProducer,
        modifier = Modifier.height(max(100f, context.windowHeightInDp.div(4)).dp),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        animateIn = isElementsAnimationEnabled
    )
}
