package org.breezyweather.personal.ui.compare

import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import breezyweather.domain.location.model.Location
import kotlinx.coroutines.CancellationException
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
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
import org.breezyweather.R
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.extensions.formatMeasure
import org.breezyweather.common.extensions.formatPercent
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.getWeek
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.setSystemBarStyle
import org.breezyweather.common.extensions.windowHeightInDp
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.personal.ui.common.ChartScrubHolder
import org.breezyweather.personal.ui.common.rememberCachedCartesianValueFormatter
import org.breezyweather.personal.ui.common.rememberChartScrubHolder
import org.breezyweather.personal.ui.common.rememberIndexedMarkerListener
import org.breezyweather.personal.ui.common.snapTimestampToIndex
import org.breezyweather.ui.common.widgets.Material3Scaffold
import org.breezyweather.ui.common.widgets.insets.BWCenterAlignedTopAppBar
import org.breezyweather.ui.theme.ThemeManager
import org.breezyweather.ui.theme.compose.BreezyWeatherTheme
import org.breezyweather.unit.formatting.UnitWidth
import org.breezyweather.unit.formatting.format
import org.breezyweather.unit.precipitation.Precipitation.Companion.millimeters
import org.breezyweather.unit.precipitation.PrecipitationUnit
import org.breezyweather.unit.precipitation.toPrecipitation
import org.breezyweather.unit.ratio.Ratio.Companion.percent
import org.breezyweather.unit.speed.Speed.Companion.metersPerSecond
import org.breezyweather.unit.speed.SpeedUnit
import org.breezyweather.unit.speed.toSpeed
import org.breezyweather.unit.temperature.Temperature.Companion.celsius
import org.breezyweather.unit.temperature.TemperatureUnit
import org.breezyweather.unit.temperature.toTemperature
import java.util.Date
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

@Composable
internal fun ModelCompareScreen(
    onBackPressed: () -> Unit,
    compareViewModel: ModelCompareViewModel,
) {
    val uiState by compareViewModel.uiState.collectAsState()
    val context = LocalContext.current
    val activity = LocalActivity.current

    val isLightTheme = ThemeManager.isLightTheme(context, uiState.location)
    LaunchedEffect(uiState.location, isLightTheme) {
        if (uiState.location != null && activity != null) {
            activity.window.setSystemBarStyle(isLightTheme)
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val bannerMessage = uiState.bannerMessageRes?.let { stringResource(it) }
    LaunchedEffect(bannerMessage) {
        if (bannerMessage != null) {
            snackbarHostState.showSnackbar(bannerMessage)
            compareViewModel.clearBanner()
        }
    }

    BreezyWeatherTheme(!isLightTheme) {
        val palette = remember(isLightTheme) { modelPalette(isLightTheme) }
        Material3Scaffold(
            topBar = {
                BWCenterAlignedTopAppBar(
                    title = stringResource(R.string.personal_compare_models),
                    onBackPressed = onBackPressed,
                    actions = {
                        IconButton(onClick = { compareViewModel.refreshAll() }) {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.personal_compare_refresh)
                            )
                        }
                    }
                )
            },
            snackbarHost = { SnackbarHost(snackbarHostState) }
        ) { paddings ->
            val location = uiState.location
            if (uiState.isLoadingLocation) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddings)
                ) {
                    CircularProgressIndicator()
                }
                return@Material3Scaffold
            }

            if (location == null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddings)
                        .padding(horizontal = 24.dp)
                ) {
                    Text(
                        text = stringResource(
                            uiState.locationErrorRes ?: R.string.personal_compare_no_location
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(onClick = { compareViewModel.retryLoadLocation() }) {
                        Text(stringResource(R.string.personal_compare_retry))
                    }
                }
                return@Material3Scaffold
            }

            val loadedModels = remember(
                uiState.selectedModelIds,
                uiState.availableModels,
                uiState.modelStatuses
            ) {
                val optionById = uiState.availableModels.associateBy { it.compareId }
                uiState.selectedModelIds.mapNotNull { compareId ->
                    val option = optionById[compareId] ?: return@mapNotNull null
                    val status = uiState.modelStatuses[compareId] as? ModelFetchStatus.Loaded
                        ?: return@mapNotNull null
                    Triple(option, CompareModelColorRegistry.colorIndexFor(compareId), status.forecast)
                }
            }

            val snapshot = remember(
                loadedModels,
                uiState.selectedMetric,
                uiState.precipSubMode,
                uiState.selectedHorizon,
                uiState.windowAnchorEpochMs,
                location.timeZone
            ) {
                ModelCompareAlignment.buildComparisonSnapshot(
                    models = loadedModels,
                    metric = uiState.selectedMetric,
                    precipSubMode = uiState.precipSubMode,
                    horizon = uiState.selectedHorizon,
                    nowEpochMs = uiState.windowAnchorEpochMs,
                    timeZone = location.timeZone
                )
            }

            val layoutDir = LocalLayoutDirection.current
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        top = paddings.calculateTopPadding(),
                        start = paddings.calculateStartPadding(layoutDir),
                        end = paddings.calculateEndPadding(layoutDir)
                    ),
                contentPadding = PaddingValues(
                    start = dimensionResource(R.dimen.normal_margin),
                    end = dimensionResource(R.dimen.normal_margin),
                    top = dimensionResource(R.dimen.small_margin),
                    bottom = paddings.calculateBottomPadding() + dimensionResource(R.dimen.large_margin)
                ),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.normal_margin))
            ) {
                item {
                    LocationAndHorizonHeader(
                        location = location,
                        selectedHorizon = uiState.selectedHorizon,
                        onSelectHorizon = compareViewModel::setHorizon
                    )
                }

                item {
                    ModelSelectorSection(
                        availableModels = uiState.availableModels,
                        selectedModelIds = uiState.selectedModelIds,
                        modelStatuses = uiState.modelStatuses,
                        palette = palette,
                        onToggleModel = compareViewModel::toggleModel,
                        onRetryModel = compareViewModel::retryModel
                    )
                }

                item {
                    MetricTabsSection(
                        selectedMetric = uiState.selectedMetric,
                        precipSubMode = uiState.precipSubMode,
                        onSelectMetric = compareViewModel::setMetric,
                        onSelectPrecipSubMode = compareViewModel::setPrecipSubMode
                    )
                }

                item {
                    ComparisonChartCard(
                        location = location,
                        snapshot = snapshot,
                        metric = uiState.selectedMetric,
                        precipSubMode = uiState.precipSubMode,
                        horizon = uiState.selectedHorizon,
                        selectedCount = uiState.selectedModelIds.size,
                        anyLoading = uiState.selectedModelIds.any {
                            uiState.modelStatuses[it] is ModelFetchStatus.Loading
                        },
                        palette = palette
                    )
                }

                item {
                    ComparisonSummaryTableCard(
                        snapshot = snapshot,
                        metric = uiState.selectedMetric,
                        precipSubMode = uiState.precipSubMode,
                        selectedCount = uiState.selectedModelIds.size,
                        palette = palette
                    )
                }
            }
        }
    }
}

@Composable
private fun LocationAndHorizonHeader(
    location: Location,
    selectedHorizon: CompareHorizon,
    onSelectHorizon: (CompareHorizon) -> Unit,
) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = location.getPlace(context),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        SingleChoiceSegmentedButtonRow {
            val horizons = CompareHorizon.entries
            horizons.forEachIndexed { index, horizon ->
                SegmentedButton(
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = horizons.size),
                    onClick = { onSelectHorizon(horizon) },
                    selected = selectedHorizon == horizon
                ) {
                    Text(
                        stringResource(
                            if (horizon == CompareHorizon.HOURS_24) {
                                R.string.personal_compare_horizon_24h
                            } else {
                                R.string.personal_compare_horizon_48h
                            }
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelSelectorSection(
    availableModels: List<CompareModelOption>,
    selectedModelIds: List<String>,
    modelStatuses: Map<String, ModelFetchStatus>,
    palette: List<Color>,
    onToggleModel: (String) -> Unit,
    onRetryModel: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.personal_compare_subtitle_hint),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "${selectedModelIds.size}/${ModelCompareViewModel.MAX_SELECTED_MODELS}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(availableModels, key = { it.compareId }) { option ->
                val isSelected = option.compareId in selectedModelIds
                val status = modelStatuses[option.compareId]
                val swatchColor = if (isSelected) {
                    palette[CompareModelColorRegistry.colorIndexFor(option.compareId) % palette.size]
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                FilterChip(
                    selected = isSelected,
                    onClick = { onToggleModel(option.compareId) },
                    label = {
                        Text(
                            text = option.displayName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = if (isSelected) {
                        {
                            when (status) {
                                is ModelFetchStatus.Loading -> CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                is ModelFetchStatus.Error -> Icon(
                                    imageVector = Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                else -> Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor)
                                )
                            }
                        }
                    } else if (!option.isConfigured) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    } else {
                        null
                    }
                )
            }
        }

        if (selectedModelIds.size < ModelCompareViewModel.MIN_SELECTED_MODELS) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.personal_compare_need_two),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
        }

        val failedSelected = selectedModelIds.mapNotNull { id ->
            val err = modelStatuses[id] as? ModelFetchStatus.Error ?: return@mapNotNull null
            val opt = availableModels.firstOrNull { it.compareId == id } ?: return@mapNotNull null
            opt to err
        }
        if (failedSelected.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    failedSelected.forEach { (option, err) ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = err.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            if (!err.needsConfig) {
                                TextButton(onClick = { onRetryModel(option.compareId) }) {
                                    Text(stringResource(R.string.personal_compare_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTabsSection(
    selectedMetric: CompareMetric,
    precipSubMode: PrecipSubMode,
    onSelectMetric: (CompareMetric) -> Unit,
    onSelectPrecipSubMode: (PrecipSubMode) -> Unit,
) {
    val metrics = CompareMetric.entries
    Column(modifier = Modifier.fillMaxWidth()) {
        PrimaryScrollableTabRow(
            selectedTabIndex = metrics.indexOf(selectedMetric),
            edgePadding = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            metrics.forEach { metric ->
                Tab(
                    selected = selectedMetric == metric,
                    onClick = { onSelectMetric(metric) },
                    text = { Text(text = stringResource(metricTitleRes(metric))) }
                )
            }
        }

        if (selectedMetric == CompareMetric.PRECIPITATION) {
            Spacer(modifier = Modifier.height(10.dp))
            val subModes = PrecipSubMode.entries
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                subModes.forEachIndexed { index, mode ->
                    SegmentedButton(
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = subModes.size),
                        onClick = { onSelectPrecipSubMode(mode) },
                        selected = precipSubMode == mode,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            stringResource(
                                if (mode == PrecipSubMode.AMOUNT_MM) {
                                    R.string.personal_compare_precip_mm
                                } else {
                                    R.string.personal_compare_precip_prob
                                }
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparisonChartCard(
    location: Location,
    snapshot: ModelCompareSnapshot,
    metric: CompareMetric,
    precipSubMode: PrecipSubMode,
    horizon: CompareHorizon,
    selectedCount: Int,
    anyLoading: Boolean,
    palette: List<Color>,
) {
    val context = LocalContext.current
    val settings = remember(context) { SettingsManager.getInstance(context) }
    val temperatureUnit = remember(settings) { settings.getTemperatureUnit(context) }
    val precipitationUnit = remember(settings) { settings.getPrecipitationUnit(context) }
    val speedUnit = remember(settings) { settings.getSpeedUnit(context) }

    val convertFromCanonical: (Double) -> Double = remember(metric, precipSubMode, temperatureUnit, precipitationUnit, speedUnit) {
        { raw ->
            when (metric) {
                CompareMetric.PRECIPITATION -> {
                    if (precipSubMode == PrecipSubMode.AMOUNT_MM) {
                        raw.millimeters.toDouble(precipitationUnit)
                    } else {
                        raw
                    }
                }
                CompareMetric.TEMPERATURE -> raw.celsius.toDouble(temperatureUnit)
                CompareMetric.WIND -> raw.metersPerSecond.toDouble(speedUnit)
                CompareMetric.UV -> raw
                CompareMetric.AIR_QUALITY -> raw
            }
        }
    }

    val formatDisplayValue: (Double) -> String = remember(
        context,
        metric,
        precipSubMode,
        temperatureUnit,
        precipitationUnit,
        speedUnit
    ) {
        { displayValue ->
            formatCompareValue(
                context = context,
                displayValue = displayValue,
                metric = metric,
                precipSubMode = precipSubMode,
                temperatureUnit = temperatureUnit,
                precipitationUnit = precipitationUnit,
                speedUnit = speedUnit
            )
        }
    }

    val activeSeries = remember(snapshot.alignedSeries) {
        snapshot.alignedSeries.filter { it.hourlyValues.isNotEmpty() }
    }
    val drawableSeries = remember(activeSeries, convertFromCanonical) {
        activeSeries.filter { seriesData ->
            seriesData.hourlyValues.values.count { convertFromCanonical(it).isFinite() } >= 2
        }
    }
    val hasDrawableChart = remember(drawableSeries, snapshot.windowStartMs, snapshot.windowEndMs) {
        drawableSeries.isNotEmpty() && snapshot.windowEndMs > snapshot.windowStartMs
    }

    val is12Hour = context.is12Hour
    val unifiedCompareSlots = remember(snapshot.canonicalSlotsMs, location, horizon, is12Hour) {
        ModelCompareAlignment.buildUnifiedCompareScrubSlots(snapshot.canonicalSlotsMs) { ts ->
            val d = Date(ts)
            if (horizon == CompareHorizon.HOURS_48) {
                "${d.getWeek(location, context)} · ${d.getFormattedTime(location, context, is12Hour)}"
            } else {
                d.getFormattedTime(location, context, is12Hour)
            }
        }
    }
    val slotIndexByTimestamp = remember(snapshot.canonicalSlotsMs) {
        HashMap<Long, Int>(snapshot.canonicalSlotsMs.size).apply {
            snapshot.canonicalSlotsMs.forEachIndexed { idx, ts -> putIfAbsent(ts, idx) }
        }
    }
    val scrubHolder = rememberChartScrubHolder(snapshot)

    Surface(
        shape = MaterialTheme.shapes.large,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            ScrubReadoutBanner(
                unifiedSlots = unifiedCompareSlots,
                scrubHolder = scrubHolder,
                activeSeries = activeSeries,
                palette = palette,
                convert = convertFromCanonical,
                formatDisplayValue = formatDisplayValue
            )

            Spacer(modifier = Modifier.height(10.dp))

            if (selectedCount < ModelCompareViewModel.MIN_SELECTED_MODELS) {
                EmptyChartBox(text = stringResource(R.string.personal_compare_need_two))
            } else if (!hasDrawableChart) {
                if (anyLoading) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    EmptyChartBox(
                        text = stringResource(
                            R.string.personal_compare_no_metric_data,
                            stringResource(metricTitleRes(metric))
                        )
                    )
                }
            } else {
                val (minY, maxY, yStep) = remember(
                    drawableSeries,
                    metric,
                    precipSubMode,
                    temperatureUnit,
                    precipitationUnit,
                    speedUnit
                ) {
                    computeChartBounds(
                        activeSeries = drawableSeries,
                        metric = metric,
                        precipSubMode = precipSubMode,
                        convert = convertFromCanonical,
                        temperatureUnit = temperatureUnit,
                        precipitationUnit = precipitationUnit,
                        speedUnit = speedUnit
                    )
                }

                val modelProducer = remember { CartesianChartModelProducer() }
                LaunchedEffect(drawableSeries, convertFromCanonical) {
                    val prepared = drawableSeries.mapNotNull { seriesData ->
                        val xs = mutableListOf<Long>()
                        val ys = mutableListOf<Double>()
                        seriesData.hourlyValues.forEach { (x, rawY) ->
                            val y = convertFromCanonical(rawY)
                            if (y.isFinite()) {
                                xs.add(x)
                                ys.add(y)
                            }
                        }
                        if (xs.size >= 2) xs to ys else null
                    }
                    if (prepared.isNotEmpty()) {
                        try {
                            modelProducer.runTransaction {
                                lineModel {
                                    prepared.forEach { (xs, ys) ->
                                        series(x = xs, y = ys)
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Guard against transient chart transaction cancellation/races.
                        }
                    }
                }

                val isLightTheme = ThemeManager.isLightTheme(context, location)
                val lineColor = MaterialTheme.colorScheme.outlineVariant
                val labelColor = colorResource(
                    if (isLightTheme) R.color.colorTextGrey else R.color.colorTextGrey2nd
                )

                val markerVisibilityListener = rememberIndexedMarkerListener(
                    timestamps = snapshot.canonicalSlotsMs,
                    scrubHolder = scrubHolder
                )

                val timeValueFormatter = rememberCachedCartesianValueFormatter(location.timeZone, horizon, is12Hour) { value ->
                    val date = Date(value.toLong())
                    if (horizon == CompareHorizon.HOURS_48) {
                        "${date.getWeek(location, context)} ${date.getFormattedTime(location, context, is12Hour)}"
                    } else {
                        date.getFormattedTime(location, context, is12Hour)
                    }
                }
                val endAxisValueFormatter = rememberCachedCartesianValueFormatter(formatDisplayValue) { value ->
                    formatDisplayValue(value)
                }
                val rangeProvider = remember(snapshot.windowStartMs, snapshot.windowEndMs, minY, maxY) {
                    CartesianLayerRangeProvider.fixed(
                        minX = snapshot.windowStartMs.toDouble(),
                        maxX = snapshot.windowEndMs.toDouble(),
                        minY = minY,
                        maxY = maxY
                    )
                }

                val primaryColor = MaterialTheme.colorScheme.primary
                val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
                val marker = rememberDefaultCartesianMarker(
                    label = rememberTextComponent(
                        style = remember(onPrimaryColor) {
                            TextStyle(
                                color = onPrimaryColor,
                                textAlign = TextAlign.Center
                            )
                        },
                        background = rememberShapeComponent(
                            fill = remember(primaryColor) { Fill(primaryColor) },
                            shape = remember { RoundedCornerShape(50) }
                        ),
                        padding = Insets(
                            dimensionResource(R.dimen.normal_margin),
                            dimensionResource(R.dimen.small_margin)
                        ),
                        minWidth = TextComponent.MinWidth.fixed(40.dp)
                    ),
                    guideline = rememberLineComponent(fill = remember(labelColor) { Fill(labelColor) }),
                    valueFormatter = remember(
                        scrubHolder,
                        snapshot.canonicalSlotsMs,
                        slotIndexByTimestamp,
                        unifiedCompareSlots
                    ) {
                        DefaultCartesianMarker.ValueFormatter { _, targets ->
                            val x = targets.firstOrNull()?.x?.takeIf { it.isFinite() }?.toLong()
                                ?: return@ValueFormatter ""
                            val idx = scrubHolder.syncFromRawX(
                                rawX = x,
                                timestamps = snapshot.canonicalSlotsMs,
                                indexByTimestamp = slotIndexByTimestamp
                            )
                            unifiedCompareSlots.getOrNull(idx)?.formattedTimeLabel ?: ""
                        }
                    }
                )

                val lineStroke = remember { LineCartesianLayer.LineStroke.Continuous(3.dp) }
                val activeLines = drawableSeries.map { seriesData ->
                    val colorIdx = seriesData.colorIndex % palette.size
                    key(seriesData.compareId, colorIdx) {
                        val seriesColor = palette[colorIdx]
                        LineCartesianLayer.rememberLine(
                            fill = remember(seriesColor) { LineCartesianLayer.LineFill.single(Fill(seriesColor)) },
                            areaFill = null,
                            stroke = lineStroke,
                            interpolator = LineCartesianLayer.Interpolator.Sharp
                        )
                    }
                }
                val lineProvider = remember(activeLines) {
                    LineCartesianLayer.LineProvider.series(activeLines)
                }
                val lineFillObj = remember(lineColor) { Fill(lineColor) }
                val labelTextStyle = remember(labelColor) { TextStyle(color = labelColor) }
                val axisLine = rememberAxisLineComponent(fill = lineFillObj)
                val axisLabel = rememberAxisLabelComponent(style = labelTextStyle)
                val axisTick = rememberAxisTickComponent(fill = lineFillObj)
                val axisGuideline = rememberAxisGuidelineComponent(fill = lineFillObj)
                val endAxisItemPlacer = remember(yStep) { VerticalAxis.ItemPlacer.step({ yStep }) }
                val bottomAxisItemPlacer = remember(snapshot.windowStartMs, horizon) {
                    CompareTimeAxisItemPlacer(
                        windowStartMs = snapshot.windowStartMs,
                        horizonHours = horizon.hours
                    )
                }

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
                        marker = marker,
                        markerVisibilityListener = markerVisibilityListener,
                        markerController = CartesianMarkerController.rememberShowOnPress(consumeMoveEvents = true)
                    ),
                    modelProducer = modelProducer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(max(160f, context.windowHeightInDp.div(4)).dp),
                    scrollState = rememberVicoScrollState(scrollEnabled = false),
                    animateIn = SettingsManager.getInstance(context).isElementsAnimationEnabled
                )
            }

            if (snapshot.alignedSeries.isNotEmpty()) {
                val isPrecipProb = metric == CompareMetric.PRECIPITATION &&
                    precipSubMode == PrecipSubMode.PROBABILITY_PCT
                val hasAtmoAmountOnlyNote = isPrecipProb && snapshot.alignedSeries.any {
                    it.compareId == "panahon_atmo" && it.hourlyValues.isEmpty()
                }
                val isTempMetric = metric == CompareMetric.TEMPERATURE
                val hasPanahonHeatIndexOnlyNote = isTempMetric && snapshot.alignedSeries.any {
                    it.compareId == "panahon_atmo" && it.hourlyValues.isEmpty()
                }
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    snapshot.alignedSeries.forEach { seriesData ->
                        val color = palette[seriesData.colorIndex % palette.size]
                        val hasData = seriesData.hourlyValues.isNotEmpty()
                        val isAtmoProbEmpty = isPrecipProb && seriesData.compareId == "panahon_atmo" && !hasData
                        val isPanahonTempEmpty = isTempMetric && seriesData.compareId == "panahon_atmo" && !hasData
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .width(14.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(if (hasData) color else color.copy(alpha = 0.35f))
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    hasData -> seriesData.displayName
                                    isAtmoProbEmpty -> "${seriesData.displayName} (${stringResource(R.string.personal_compare_amount_only_short)})"
                                    isPanahonTempEmpty -> "${seriesData.displayName} (${stringResource(R.string.personal_compare_heat_index_only_short)})"
                                    else -> "${seriesData.displayName} (${stringResource(R.string.personal_compare_model_no_data)})"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (hasData) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
                if (hasAtmoAmountOnlyNote) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.personal_compare_atmo_amount_only),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (hasPanahonHeatIndexOnlyNote) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.personal_compare_panahon_heat_index_only),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrubReadoutBanner(
    unifiedSlots: List<UnifiedCompareScrubSlot>,
    scrubHolder: ChartScrubHolder,
    activeSeries: List<AlignedModelSeries>,
    palette: List<Color>,
    convert: (Double) -> Double,
    formatDisplayValue: (Double) -> String,
) {
    val activeIdx = scrubHolder.activeIndex
    val activeSlot = unifiedSlots.getOrNull(activeIdx)
    if (activeSlot == null) {
        Text(
            text = stringResource(R.string.personal_compare_scrub_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }

    val scrubbedSlotMs = activeSlot.timestampEpochMs
    val header = activeSlot.formattedTimeLabel

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            activeSeries.forEach { seriesData ->
                val raw = seriesData.hourlyValues[scrubbedSlotMs]
                val color = palette[seriesData.colorIndex % palette.size]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(color)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${seriesData.displayName}: ${raw?.let { formatDisplayValue(convert(it)) } ?: "—"}",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyChartBox(text: String) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ComparisonSummaryTableCard(
    snapshot: ModelCompareSnapshot,
    metric: CompareMetric,
    precipSubMode: PrecipSubMode,
    selectedCount: Int,
    palette: List<Color>,
) {
    val context = LocalContext.current
    val settings = remember(context) { SettingsManager.getInstance(context) }
    val temperatureUnit = remember(settings) { settings.getTemperatureUnit(context) }
    val precipitationUnit = remember(settings) { settings.getPrecipitationUnit(context) }
    val speedUnit = remember(settings) { settings.getSpeedUnit(context) }

    Surface(
        shape = MaterialTheme.shapes.large,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.personal_compare_summary_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                AgreementBadge(agreement = snapshot.agreement)
            }

            val spreadText = snapshot.agreement.averageHourlySpread?.let { avgSpread ->
                formatSpreadValue(
                    context = context,
                    rawSpread = avgSpread,
                    metric = metric,
                    precipSubMode = precipSubMode,
                    temperatureUnit = temperatureUnit,
                    precipitationUnit = precipitationUnit,
                    speedUnit = speedUnit
                )
            }
            if (spreadText != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.personal_compare_avg_spread, spreadText),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (selectedCount < ModelCompareViewModel.MIN_SELECTED_MODELS || snapshot.summaryRows.isEmpty()) {
                Text(
                    text = stringResource(R.string.personal_compare_need_two),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                return@Surface
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.personal_compare_col_model),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1.4f)
                )
                Text(
                    text = stringResource(R.string.personal_compare_col_next_12h),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = stringResource(R.string.personal_compare_col_next_24h),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }

            snapshot.summaryRows.forEach { row ->
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                )
                val dotColor = palette[row.colorIndex % palette.size]
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1.4f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = row.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = formatSummaryCell(
                            context = context,
                            metric = metric,
                            peak = row.next12hPeak,
                            total = row.next12hTotal,
                            min = row.next12hMin,
                            secondaryPeak = row.next12hSecondaryPeak,
                            temperatureUnit = temperatureUnit,
                            precipitationUnit = precipitationUnit,
                            speedUnit = speedUnit
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = formatSummaryCell(
                            context = context,
                            metric = metric,
                            peak = row.next24hPeak,
                            total = row.next24hTotal,
                            min = row.next24hMin,
                            secondaryPeak = row.next24hSecondaryPeak,
                            temperatureUnit = temperatureUnit,
                            precipitationUnit = precipitationUnit,
                            speedUnit = speedUnit
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AgreementBadge(agreement: AgreementSummary) {
    val (labelRes, bgColor, textColor) = when (agreement.level) {
        ModelAgreementLevel.HIGH -> Triple(
            R.string.personal_compare_agreement_high,
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        ModelAgreementLevel.MODERATE -> Triple(
            R.string.personal_compare_agreement_moderate,
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        ModelAgreementLevel.LOW -> Triple(
            R.string.personal_compare_agreement_low,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        ModelAgreementLevel.INSUFFICIENT_DATA -> Triple(
            R.string.personal_compare_agreement_na,
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Surface(
        shape = RoundedCornerShape(50),
        color = bgColor
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

private class CompareTimeAxisItemPlacer(
    windowStartMs: Long,
    horizonHours: Int,
) : HorizontalAxis.ItemPlacer by HorizontalAxis.ItemPlacer.segmented(shiftExtremeLines = false) {

    private val labelValues: List<Double> = buildList {
        val stepHours = if (horizonHours <= 24) 6 else 12
        var offset = stepHours
        while (offset < horizonHours) {
            add((windowStartMs + offset * ModelCompareAlignment.HOUR_MS).toDouble())
            offset += stepHours
        }
    }

    override fun getLabelValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float,
    ): List<Double> = labelValues

    override fun getLineValues(
        context: CartesianDrawingContext,
        visibleXRange: ClosedFloatingPointRange<Double>,
        fullXRange: ClosedFloatingPointRange<Double>,
        maxLabelWidth: Float,
    ): List<Double>? = null
}

private fun modelPalette(isLightTheme: Boolean): List<Color> {
    return if (isLightTheme) {
        listOf(
            Color(0xFF1B6EF3),
            Color(0xFFD9534F),
            Color(0xFF1F9D68),
            Color(0xFF00897B),
            Color(0xFF8B5CF6),
            Color(0xFFE06D3B),
            Color(0xFF0288D1),
            Color(0xFFAD1457)
        )
    } else {
        listOf(
            Color(0xFF7CB4FF),
            Color(0xFFFF8A80),
            Color(0xFF6EE7B7),
            Color(0xFF4DB6AC),
            Color(0xFFC4B5FD),
            Color(0xFFFFB74D),
            Color(0xFF4FC3F7),
            Color(0xFFF48FB1)
        )
    }
}

private fun metricTitleRes(metric: CompareMetric): Int = when (metric) {
    CompareMetric.PRECIPITATION -> R.string.personal_compare_metric_precip
    CompareMetric.TEMPERATURE -> R.string.personal_compare_metric_temp
    CompareMetric.WIND -> R.string.personal_compare_metric_wind
    CompareMetric.UV -> R.string.personal_compare_metric_uv
    CompareMetric.AIR_QUALITY -> R.string.personal_compare_metric_aqi
}

internal fun computeChartBounds(
    activeSeries: List<AlignedModelSeries>,
    metric: CompareMetric,
    precipSubMode: PrecipSubMode,
    convert: (Double) -> Double,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
): Triple<Double, Double, Double> {
    val allCanonicalValues = activeSeries.flatMap { it.hourlyValues.values }
        .filter { it.isFinite() }
    val allDisplayValues = allCanonicalValues
        .map(convert)
        .filter { it.isFinite() }
    val rawMin = allDisplayValues.minOrNull() ?: 0.0
    val rawMax = allDisplayValues.maxOrNull() ?: 1.0

    val (minY, maxY, rawStep) = when (metric) {
        CompareMetric.PRECIPITATION -> {
            if (precipSubMode == PrecipSubMode.PROBABILITY_PCT) {
                Triple(0.0, 100.0, 20.0)
            } else {
                val maxCanonicalMm = allCanonicalValues.maxOrNull()?.coerceAtLeast(0.0) ?: 0.0
                val rawUpperMm = max(3.0, maxCanonicalMm * 1.3)
                val stepMm = when {
                    rawUpperMm <= 5.0 -> 1.0
                    rawUpperMm <= 12.0 -> 2.0
                    rawUpperMm <= 30.0 -> 5.0
                    else -> 10.0
                }
                val maxYMm = ceil(rawUpperMm / stepMm) * stepMm
                val maxInUnit = maxYMm.millimeters.toDouble(precipitationUnit)
                val stepInUnit = stepMm.millimeters.toDouble(precipitationUnit)
                    .takeIf { it.isFinite() && it > 0.0 }
                    ?: (precipitationUnit.chartStep.takeIf { it.isFinite() && it > 0.0 } ?: 1.0)
                Triple(0.0, max(maxInUnit, stepInUnit), stepInUnit)
            }
        }
        CompareMetric.TEMPERATURE -> {
            val step = temperatureUnit.chartStep.takeIf { it.isFinite() && it > 0.0 } ?: 5.0
            val minBound = floor(rawMin / step) * step
            val maxBound = ceil(rawMax / step) * step
            Triple(minBound, if (maxBound <= minBound) minBound + step else maxBound, step)
        }
        CompareMetric.WIND -> {
            val step = speedUnit.chartStep.takeIf { it.isFinite() && it > 0.0 } ?: 5.0
            val minCeiling = 15.0.metersPerSecond.toDouble(speedUnit)
            val roundedMax = ceil(max(rawMax, minCeiling) / step) * step
            Triple(0.0, max(roundedMax, step), step)
        }
        CompareMetric.UV -> {
            val step = 2.0
            val roundedMax = ceil(max(rawMax, 6.0) / step) * step
            Triple(0.0, roundedMax, step)
        }
        CompareMetric.AIR_QUALITY -> {
            val step = 25.0
            val roundedMax = ceil(max(rawMax, 50.0) / step) * step
            Triple(0.0, roundedMax, step)
        }
    }
    val safeStep = rawStep.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
    val safeMin = minY.takeIf { it.isFinite() } ?: 0.0
    val safeMax = maxY.takeIf { it.isFinite() && it > safeMin } ?: (safeMin + safeStep)
    return Triple(safeMin, safeMax, safeStep)
}

private fun formatCompareValue(
    context: Context,
    displayValue: Double,
    metric: CompareMetric,
    precipSubMode: PrecipSubMode,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
): String {
    return when (metric) {
        CompareMetric.PRECIPITATION -> {
            if (precipSubMode == PrecipSubMode.AMOUNT_MM) {
                displayValue.toPrecipitation(precipitationUnit).formatMeasure(context, precipitationUnit)
            } else {
                displayValue.coerceIn(0.0, 100.0).percent.formatPercent(context)
            }
        }
        CompareMetric.TEMPERATURE -> displayValue.toTemperature(temperatureUnit).formatMeasure(
            context = context,
            unit = temperatureUnit,
            valueWidth = UnitWidth.NARROW,
            unitWidth = UnitWidth.NARROW
        )
        CompareMetric.WIND -> displayValue.toSpeed(speedUnit).formatMeasure(context)
        CompareMetric.UV -> displayValue.format(decimals = 1, locale = context.currentLocale)
        CompareMetric.AIR_QUALITY -> displayValue.roundToInt().format(decimals = 0, locale = context.currentLocale)
    }
}

private fun formatSpreadValue(
    context: Context,
    rawSpread: Double,
    metric: CompareMetric,
    precipSubMode: PrecipSubMode,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
): String {
    return when (metric) {
        CompareMetric.PRECIPITATION -> {
            if (precipSubMode == PrecipSubMode.AMOUNT_MM) {
                rawSpread.millimeters.formatMeasure(context, precipitationUnit)
            } else {
                rawSpread.percent.formatPercent(context)
            }
        }
        CompareMetric.TEMPERATURE -> {
            val displayDelta = rawSpread.celsius.toDouble(temperatureUnit) - 0.0.celsius.toDouble(temperatureUnit)
            "${displayDelta.format(decimals = 1, locale = context.currentLocale)} ${temperatureUnit.getDisplayName(context, context.currentLocale)}"
        }
        CompareMetric.WIND -> rawSpread.metersPerSecond.formatMeasure(context)
        CompareMetric.UV -> rawSpread.format(decimals = 1, locale = context.currentLocale)
        CompareMetric.AIR_QUALITY -> "${rawSpread.roundToInt()} AQI"
    }
}

private fun formatSummaryCell(
    context: Context,
    metric: CompareMetric,
    peak: Double?,
    total: Double?,
    min: Double?,
    secondaryPeak: Double?,
    temperatureUnit: TemperatureUnit,
    precipitationUnit: PrecipitationUnit,
    speedUnit: SpeedUnit,
): String {
    return when (metric) {
        CompareMetric.PRECIPITATION -> {
            val totalStr = total?.let { it.millimeters.formatMeasure(context, precipitationUnit) }
            val peakStr = peak?.let { it.millimeters.formatMeasure(context, precipitationUnit) }
            val probStr = secondaryPeak?.let { it.coerceIn(0.0, 100.0).percent.formatPercent(context) }
            when {
                totalStr != null && peakStr != null && probStr != null -> "$totalStr\nPeak $peakStr · $probStr"
                totalStr != null && peakStr != null -> "$totalStr\nPeak $peakStr"
                probStr != null -> "Peak $probStr"
                else -> "—"
            }
        }
        CompareMetric.TEMPERATURE -> {
            if (peak != null && min != null) {
                val hi = peak.celsius.formatMeasure(context, temperatureUnit, UnitWidth.NARROW, UnitWidth.NARROW)
                val lo = min.celsius.formatMeasure(context, temperatureUnit, UnitWidth.NARROW, UnitWidth.NARROW)
                "$lo – $hi"
            } else {
                "—"
            }
        }
        CompareMetric.WIND -> {
            peak?.let { "Peak ${it.metersPerSecond.formatMeasure(context)}" } ?: "—"
        }
        CompareMetric.UV -> {
            peak?.let { "Peak ${it.format(decimals = 1, locale = context.currentLocale)}" } ?: "—"
        }
        CompareMetric.AIR_QUALITY -> {
            peak?.let { "Peak ${it.roundToInt()} AQI" } ?: "—"
        }
    }
}
