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

package org.breezyweather.ui.common.charts.compose

import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import breezyweather.domain.location.model.Location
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
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.common.Fill
import kotlinx.collections.immutable.ImmutableList
import org.breezyweather.R
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getThemeColor
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.isRtl
import org.breezyweather.common.extensions.toDate
import org.breezyweather.common.extensions.windowHeightInDp
import org.breezyweather.domain.settings.SettingsManager
// --- PERSONAL FORK HOOKUP ---
import org.breezyweather.personal.ui.common.GpuColorScaleAreaAndLineFill
import org.breezyweather.personal.ui.common.TRANSPARENT_GPU_FAST_PATH_LINE_FILL
import org.breezyweather.personal.ui.common.rememberCachedCartesianValueFormatter
// --- END PERSONAL FORK HOOKUP ---
import org.breezyweather.ui.theme.ThemeManager
import java.util.Date
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A line chart with time as X-Axis and a formatted value on Y-Axis
 *
 * @param location The location
 * @param modelProducer Model producer containing the data
 * @param endAxisValueFormatter value formatter for the right side
 */
@Composable
fun EphemerisChart(
    location: Location,
    modelProducer: CartesianChartModelProducer,
    endAxisValueFormatter: CartesianValueFormatter,
    lineColors: ImmutableList<Int>,
    startingDate: Long,
    endingDate: Long,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    // 90 is the zenith, but add a safe-zone
    // --- PERSONAL FORK HOOKUP ---
    val cartesianLayerRangeProvider = remember(startingDate, endingDate) {
        CartesianLayerRangeProvider.fixed(
            minX = startingDate.toDouble(),
            maxX = endingDate.toDouble(),
            minY = -90.0,
            maxY = 90.0
        )
    }

    val timeValueFormatter = rememberCachedCartesianValueFormatter(location.timeZone, context.is12Hour) { value ->
        Date(value.toLong()).getFormattedTime(location, context, context.is12Hour)
    }
    val cachedEndAxisValueFormatter = remember(endAxisValueFormatter) {
        val cache = HashMap<Double, String>(16)
        CartesianValueFormatter { ctx, value, pos ->
            if (!value.isFinite()) return@CartesianValueFormatter ""
            cache[value]?.let { return@CartesianValueFormatter it }
            endAxisValueFormatter.format(ctx, value, pos).toString().also { cache[value] = it }
        }
    }

    val isLightTheme = ThemeManager.isLightTheme(context, location)
    val lineColor = remember(context, isLightTheme) {
        Color(context.getThemeColor(com.google.android.material.R.attr.colorOutline))
    }
    val labelColor = colorResource(
        if (isLightTheme) R.color.colorTextGrey else R.color.colorTextGrey2nd
    )
    val verticalAxisPosition = if (context.isRtl) {
        Axis.Position.Vertical.Start
    } else {
        Axis.Position.Vertical.End
    }
    val lineStroke = remember { LineCartesianLayer.LineStroke.Continuous(LINE_THICKNESS_DP.dp) }
    val cubicInterpolator = remember {
        LineCartesianLayer.Interpolator.cubic(curvature = ((PI - 2.0) / PI).toFloat())
    }
    val lineProvider = remember(lineColors, verticalAxisPosition, lineStroke, cubicInterpolator) {
        LineCartesianLayer.LineProvider.series(
            lineColors.map { fillColor ->
                val halfAlphaColor = Color(ColorUtils.setAlphaComponent(fillColor, (255 * 0.5).roundToInt()))
                LineCartesianLayer.Line(
                    fill = TRANSPARENT_GPU_FAST_PATH_LINE_FILL,
                    stroke = lineStroke,
                    areaFill = GpuColorScaleAreaAndLineFill(
                        lineColors = mapOf(
                            0.1f to Color(fillColor),
                            -0.1f to halfAlphaColor
                        ),
                        verticalAxisPosition = verticalAxisPosition,
                        drawAreaFill = true,
                        areaColors = mapOf(
                            0.1f to halfAlphaColor,
                            -0.1f to Color.Transparent
                        ),
                        areaBaselineY = 0.0
                    ),
                    interpolator = cubicInterpolator
                )
            }
        )
    }
    val lineFillObj = remember(lineColor) { Fill(lineColor) }
    val labelTextStyle = remember(labelColor) { TextStyle(color = labelColor) }
    val axisLine = rememberAxisLineComponent(fill = lineFillObj)
    val axisLabel = rememberAxisLabelComponent(style = labelTextStyle)
    val axisTick = rememberAxisTickComponent(fill = lineFillObj)
    val axisGuideline = rememberAxisGuidelineComponent(fill = lineFillObj)
    val endAxisItemPlacer = remember { SpecificVerticalAxisItemPlacer(listOf(0.0, 90.0)) }
    val bottomAxisItemPlacer = remember(startingDate, location.timeZone) {
        TimeHorizontalAxisItemPlacer(startingDate.toDate(), location.timeZone)
    }
    // --- END PERSONAL FORK HOOKUP ---

    CartesianChartHost(
        chart = rememberCartesianChart(
            rememberLineCartesianLayer(
                lineProvider = lineProvider,
                rangeProvider = cartesianLayerRangeProvider
            ),
            endAxis = VerticalAxis.rememberEnd(
                line = axisLine,
                label = axisLabel,
                valueFormatter = cachedEndAxisValueFormatter,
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
            markerController = CartesianMarkerController.rememberShowOnPress(consumeMoveEvents = true)
        ),
        modelProducer = modelProducer,
        modifier = modifier
            .height(max(LINE_CHART_HEIGHT_MIN_DP.toFloat(), context.windowHeightInDp.div(4)).dp),
        scrollState = rememberVicoScrollState(scrollEnabled = false),
        animateIn = SettingsManager.getInstance(context).isElementsAnimationEnabled
    )
}

private const val LINE_CHART_HEIGHT_MIN_DP = 100
private const val LINE_THICKNESS_DP = 5f
