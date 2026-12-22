package org.breezyweather.personal.ui.aqi

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.AnnotatedString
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
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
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
import kotlinx.collections.immutable.persistentListOf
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
import org.breezyweather.domain.weather.model.isToday
import org.breezyweather.personal.ui.common.ChartScrubHolder
import org.breezyweather.personal.ui.common.rememberCachedCartesianValueFormatter
import org.breezyweather.personal.ui.common.rememberCachedColorScaleAreaFill
import org.breezyweather.personal.ui.common.rememberCachedColorScaleLineFill
import org.breezyweather.personal.ui.common.rememberChartScrubHolder
import org.breezyweather.personal.ui.common.rememberIndexedMarkerListener
import kotlin.math.abs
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
    val airQualities: ImmutableList<AirQuality> = persistentListOf(),
    val formattedTimes: ImmutableList<String> = persistentListOf(),
    val levelNames: ImmutableList<String> = persistentListOf(),
    val colorArgbs: ImmutableList<Int> = persistentListOf(),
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
        formatTime: ((Long) -> String)? = null,
        resolveLevelName: ((AirQuality, PollutantIndex?) -> String)? = null,
        resolveColorArgb: ((AirQuality, PollutantIndex?) -> Int)? = null,
    ): Map<PollutantIndex?, AqiChartSeriesData> {
        val keys: List<PollutantIndex?> = buildList(supportedPollutants.size + 1) {
            add(null)
            supportedPollutants.forEach { add(it) }
        }
        val sortedHourly = hourlyList.sortedBy { it.date.time }

        return buildMap(keys.size) {
            keys.forEach { pollutant ->
                put(
                    pollutant,
                    buildSingleSeries(
                        sortedHourly = sortedHourly,
                        pollutant = pollutant,
                        formatTopLabel = formatTopLabel,
                        formatTime = formatTime,
                        resolveLevelName = resolveLevelName,
                        resolveColorArgb = resolveColorArgb
                    )
                )
            }
        }
    }

    fun buildSingleSeries(
        sortedHourly: List<Hourly>,
        pollutant: PollutantIndex?,
        formatTopLabel: (Int) -> String,
        formatTime: ((Long) -> String)? = null,
        resolveLevelName: ((AirQuality, PollutantIndex?) -> String)? = null,
        resolveColorArgb: ((AirQuality, PollutantIndex?) -> Int)? = null,
    ): AqiChartSeriesData {
        val xList = ArrayList<Long>(sortedHourly.size)
        val yList = ArrayList<Double>(sortedHourly.size)
        val aqList = ArrayList<AirQuality>(sortedHourly.size)
        val timeList = ArrayList<String>(sortedHourly.size)
        val levelList = ArrayList<String>(sortedHourly.size)
        val colorList = ArrayList<Int>(sortedHourly.size)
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
            aqList.add(aq)
            itemMap[ts] = aq
            if (formatTime != null) timeList.add(formatTime(ts))
            if (resolveLevelName != null) levelList.add(resolveLevelName(aq, pollutant))
            if (resolveColorArgb != null) colorList.add(resolveColorArgb(aq, pollutant))

            val topRounded = yValue.roundToInt()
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
            warningThreshold = warningThreshold,
            airQualities = aqList.toImmutableList(),
            formattedTimes = timeList.toImmutableList(),
            levelNames = levelList.toImmutableList(),
            colorArgbs = colorList.toImmutableList()
        )
    }
}

@Immutable
data class ResolvedCurrentHourAirQuality(
    val airQuality: AirQuality,
    val timestampEpochMs: Long?,
    val isCurrentHourMatch: Boolean,
)

/**
 * Shared pure-JVM selector used by BOTH the Air Quality page headline and the
 * `Actual vs. Forecast` comparison card so they always reference the exact same hour
 * for Today (avoiding conflicting daily-average vs. current-hour numbers).
 */
internal fun resolveCurrentHourAirQuality(
    hourlyList: List<Hourly>,
    defaultValue: Pair<Date, AirQuality>?,
    dailyAirQuality: AirQuality?,
    isToday: Boolean,
    nowMs: Long = System.currentTimeMillis(),
    toleranceMs: Long = 90L * 60_000L,
): ResolvedCurrentHourAirQuality? {
    if (isToday) {
        val nearestHourly = hourlyList
            .asSequence()
            .filter { it.airQuality?.isValid == true }
            .minByOrNull { abs(it.date.time - nowMs) }
            ?.takeIf { abs(it.date.time - nowMs) <= toleranceMs }
        if (nearestHourly?.airQuality != null) {
            return ResolvedCurrentHourAirQuality(
                airQuality = nearestHourly.airQuality!!,
                timestampEpochMs = nearestHourly.date.time,
                isCurrentHourMatch = true
            )
        }
        if (defaultValue?.second?.isValid == true) {
            return ResolvedCurrentHourAirQuality(
                airQuality = defaultValue.second,
                timestampEpochMs = defaultValue.first.time,
                isCurrentHourMatch = true
            )
        }
    }
    if (dailyAirQuality?.isValid == true) {
        return ResolvedCurrentHourAirQuality(
            airQuality = dailyAirQuality,
            timestampEpochMs = null,
            isCurrentHourMatch = false
        )
    }
    if (defaultValue?.second?.isValid == true) {
        return ResolvedCurrentHourAirQuality(
            airQuality = defaultValue.second,
            timestampEpochMs = defaultValue.first.time,
            isCurrentHourMatch = false
        )
    }
    return null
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
    val is12Hour = context.is12Hour

    val seriesByPollutant = remember(hourlyList, supportedPollutants, locale, location.timeZone, is12Hour) {
        AqiChartSeriesBuilder.buildSeriesMap(
            hourlyList = hourlyList,
            supportedPollutants = supportedPollutants,
            formatTopLabel = { value -> value.format(decimals = 0, locale = locale) },
            formatTime = { ts -> Date(ts).getFormattedTime(location, context, is12Hour) },
            resolveLevelName = { aq, p -> aq.getName(context, p) ?: "" },
            resolveColorArgb = { aq, p -> aq.getColor(context, p) }
        )
    }

    val activeSeries = seriesByPollutant[selectedPollutant]
    // Keep scrubbed index isolated inside ChartScrubHolder so reading it in SmoothAirQualityReadoutHeader
    // NEVER triggers recomposition of SmoothAirQualityHeaderAndChart, SmoothAirQualityVicoChart, or ActualVsForecastCard.
    val scrubHolder = rememberChartScrubHolder(hourlyList)

    LaunchedEffect(selectedPollutant, activeSeries) {
        val currentIdx = scrubHolder.activeIndexFlow.value
        val maxSize = activeSeries?.xValues?.size ?: 0
        if (currentIdx != null && currentIdx >= maxSize) {
            scrubHolder.clear()
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SmoothAirQualityReadoutHeader(
            location = location,
            hourlyList = hourlyList,
            daily = daily,
            selectedPollutant = selectedPollutant,
            defaultValue = defaultValue,
            activeSeries = activeSeries,
            scrubHolder = scrubHolder
        )
        Spacer(modifier = Modifier.height(dimensionResource(R.dimen.normal_margin)))
        if (activeSeries != null && activeSeries.xValues.size >= DetailScreen.CHART_MIN_COUNT) {
            SmoothAirQualityVicoChart(
                location = location,
                selectedPollutant = selectedPollutant,
                series = activeSeries,
                daily = daily,
                scrubHolder = scrubHolder
            )
        } else {
            UnavailableChart(activeSeries?.xValues?.size ?: 0)
        }
    }
}

@Composable
private fun SmoothAirQualityReadoutHeader(
    location: Location,
    hourlyList: ImmutableList<Hourly>,
    daily: Daily,
    selectedPollutant: PollutantIndex?,
    defaultValue: Pair<Date, AirQuality>?,
    activeSeries: AqiChartSeriesData?,
    scrubHolder: ChartScrubHolder,
) {
    val context = LocalContext.current
    val activeIdx = scrubHolder.activeIndex
    val activeAq = if (activeSeries != null && activeIdx in activeSeries.airQualities.indices) {
        activeSeries.airQualities[activeIdx]
    } else {
        null
    }

    if (activeSeries != null && activeAq != null) {
        val precomputedTime = activeSeries.formattedTimes.getOrNull(activeIdx)
            ?: Date(activeSeries.xValues[activeIdx]).getFormattedTime(location, context, context.is12Hour)
        SmoothAirQualityItem(
            header = precomputedTime,
            selectedPollutant = selectedPollutant,
            airQuality = activeAq,
            precomputedLevelName = activeSeries.levelNames.getOrNull(activeIdx)?.takeIf { it.isNotEmpty() },
            precomputedColorArgb = activeSeries.colorArgbs.getOrNull(activeIdx)
        )
    } else {
        val isToday = remember(daily, location) { daily.isToday(location) }
        val resolved = remember(hourlyList, defaultValue, daily.airQuality, isToday) {
            resolveCurrentHourAirQuality(
                hourlyList = hourlyList,
                defaultValue = defaultValue,
                dailyAirQuality = daily.airQuality,
                isToday = isToday
            )
        }
        val headerLabel = when {
            resolved != null && resolved.isCurrentHourMatch && resolved.timestampEpochMs != null -> {
                val timeText = Date(resolved.timestampEpochMs).getFormattedTime(location, context, context.is12Hour)
                stringResource(R.string.personal_live_aqi_now_header, timeText)
            }
            resolved != null && !resolved.isCurrentHourMatch && resolved.timestampEpochMs == null ->
                stringResource(R.string.air_quality_average)
            resolved?.timestampEpochMs != null ->
                Date(resolved.timestampEpochMs).getFormattedTime(location, context, context.is12Hour)
            else -> ""
        }
        SmoothAirQualityItem(
            header = headerLabel,
            selectedPollutant = selectedPollutant,
            airQuality = resolved?.airQuality
        )
    }
}

@Composable
private fun SmoothAirQualityItem(
    header: String?,
    selectedPollutant: PollutantIndex?,
    airQuality: AirQuality?,
    modifier: Modifier = Modifier,
    precomputedLevelName: String? = null,
    precomputedColorArgb: Int? = null,
) {
    val context = LocalContext.current
    val dotColor = remember(airQuality, selectedPollutant, precomputedColorArgb) {
        val argb = precomputedColorArgb ?: airQuality?.getColor(context, selectedPollutant)
        argb?.let { Color(it) } ?: Color.Transparent
    }
    val levelName = precomputedLevelName ?: airQuality?.getName(context, selectedPollutant)
    val labelSmallStyle = MaterialTheme.typography.headlineSmall
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val formattedConcentration = if (selectedPollutant != null) {
        airQuality?.getConcentration(selectedPollutant)?.let {
            UnitUtils.formatUnitsDifferentFontSize(
                formattedMeasure = PollutantIndex.getUnit(selectedPollutant)
                    .formatMeasure(context, it),
                fontSize = labelSmallStyle.fontSize
            )
        }
    } else {
        null
    }

    val formattedValueText: AnnotatedString = remember(
        airQuality,
        selectedPollutant,
        formattedConcentration,
        levelName,
        labelSmallStyle.fontSize,
        onSurfaceVariant
    ) {
        buildAnnotatedString {
            if (selectedPollutant == null) {
                airQuality?.getIndex()?.let {
                    append(it.format(decimals = 0, locale = context.currentLocale))
                    append(" ")
                }
            } else if (formattedConcentration != null) {
                append(formattedConcentration)
                append(" ")
            }
            levelName?.let {
                withStyle(
                    style = SpanStyle(
                        fontSize = labelSmallStyle.fontSize,
                        color = onSurfaceVariant
                    )
                ) {
                    append(it)
                }
            }
        }
    }

    Row(
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.small_margin)),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Icon(
            modifier = Modifier.size(dimensionResource(R.dimen.material_icon_size)),
            painter = painterResource(R.drawable.ic_circle),
            contentDescription = null,
            tint = dotColor
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.weight(1f)
        ) {
            Text(
                text = header ?: "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 18.dp)
            )
            Text(
                text = formattedValueText,
                style = MaterialTheme.typography.displaySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 44.dp)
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
    scrubHolder: ChartScrubHolder,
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

    val markerVisibilityListener = rememberIndexedMarkerListener(
        timestamps = series.xValues,
        scrubHolder = scrubHolder
    )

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

    val timeValueFormatter = rememberCachedCartesianValueFormatter(location.timeZone, is12Hour, locale) { value ->
        Date(value.toLong()).getFormattedTime(location, context, is12Hour)
    }
    val endAxisValueFormatter = rememberCachedCartesianValueFormatter(selectedPollutant, locale) { value ->
        if (selectedPollutant == null) {
            value.roundToInt().format(decimals = 0, locale = locale)
        } else {
            PollutantIndex.getUnit(selectedPollutant).formatMeasure(context, value)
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

    val lineFill = rememberCachedColorScaleLineFill(
        colors = colorScale,
        verticalAxisPosition = axisPosition
    )
    val areaFill = rememberCachedColorScaleAreaFill(
        colors = colorScale,
        verticalAxisPosition = axisPosition,
        alphaFactor = 0.5f
    )
    val lineStroke = remember { LineCartesianLayer.LineStroke.Continuous(5.dp) }
    val chartLine = LineCartesianLayer.rememberLine(
        fill = lineFill,
        areaFill = areaFill,
        stroke = lineStroke
    )
    val lineProvider = remember(chartLine) {
        LineCartesianLayer.LineProvider.series(chartLine)
    }
    val lineLayer = rememberLineCartesianLayer(
        lineProvider = lineProvider,
        rangeProvider = rangeProvider
    )

    val lineFillObj = remember(lineColor) { Fill(lineColor) }
    val labelFillObj = remember(labelColor) { Fill(labelColor) }
    val labelTextStyle = remember(labelColor) { TextStyle(color = labelColor) }
    val transparentTextStyle = remember { TextStyle(color = Color.Transparent) }
    val defaultMarkerValueFormatter = remember {
        DefaultCartesianMarker.ValueFormatter.default(colorCode = false)
    }

    val marker = rememberDefaultCartesianMarker(
        label = rememberTextComponent(style = transparentTextStyle),
        guideline = rememberLineComponent(fill = labelFillObj),
        valueFormatter = defaultMarkerValueFormatter
    )

    val warningLineComponent = rememberLineComponent(fill = lineFillObj)
    val warningLabelComponent = rememberTextComponent(style = labelTextStyle)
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

    val axisLine = rememberAxisLineComponent(fill = lineFillObj)
    val axisLabel = rememberAxisLabelComponent(style = labelTextStyle)
    val axisTick = rememberAxisTickComponent(fill = lineFillObj)
    val axisGuideline = rememberAxisGuidelineComponent(fill = lineFillObj)

    CartesianChartHost(
        chart = rememberCartesianChart(
            lineLayer,
            endAxis = VerticalAxis.rememberEnd(
                line = axisLine,
                label = axisLabel,
                valueFormatter = endAxisValueFormatter,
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
            topAxis = HorizontalAxis.rememberTop(
                line = axisLine,
                label = axisLabel,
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
