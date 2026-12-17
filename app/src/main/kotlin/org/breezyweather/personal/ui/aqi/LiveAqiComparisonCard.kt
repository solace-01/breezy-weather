package org.breezyweather.personal.ui.aqi

import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import breezyweather.domain.location.model.Location
import breezyweather.domain.weather.model.AirQuality
import breezyweather.domain.weather.model.Hourly
import dagger.hilt.android.EntryPointAccessors
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import org.breezyweather.R
import org.breezyweather.common.extensions.currentLocale
import org.breezyweather.common.extensions.getFormattedTime
import org.breezyweather.common.extensions.is12Hour
import org.breezyweather.common.extensions.toDate
import org.breezyweather.common.options.appearance.DetailScreen
import org.breezyweather.domain.weather.index.PollutantIndex
import org.breezyweather.domain.weather.model.getColor
import org.breezyweather.domain.weather.model.getConcentration
import org.breezyweather.domain.weather.model.getIndex
import org.breezyweather.domain.weather.model.getName
import org.breezyweather.personal.aqi.LiveAqiConfigSource
import org.breezyweather.personal.aqi.LiveAqiEntryPoint
import org.breezyweather.personal.aqi.LiveAqiSnapshot
import org.breezyweather.personal.aqi.LiveAqiStationReading
import org.breezyweather.personal.settings.openExternalUrl
import org.breezyweather.personal.ui.common.ModelIndicatorChip
import org.breezyweather.ui.common.widgets.Material3ExpressiveCardListItem
import org.breezyweather.ui.details.components.DetailsSectionHeader
import org.breezyweather.ui.settings.activities.SettingsActivity
import org.breezyweather.ui.settings.compose.SettingsScreenRouter
import org.breezyweather.unit.formatting.format
import java.util.Locale
import kotlin.math.abs

private const val MATCH_TOLERANCE_AQI = 5
private const val FORECAST_HOUR_TOLERANCE_MS = 90L * 60_000L

@Immutable
private data class ForecastAqiSummary(
    val sourceName: String,
    val aqi: Int?,
    val colorArgb: Int?,
    val levelName: String?,
    val pm25UgM3: Double?,
    val dominantDriverLabel: String? = null,
)

@Composable
fun AirQualityModelIndicatorChip(
    location: Location,
    modifier: Modifier = Modifier,
) {
    val liveAqiViewModel: LiveAqiViewModel = viewModel()
    LaunchedEffect(location.formattedId) {
        liveAqiViewModel.ensureLoaded(
            formattedId = location.formattedId,
            latitude = location.latitude,
            longitude = location.longitude
        )
    }
    val liveProviders by remember(location.formattedId, liveAqiViewModel) {
        liveAqiViewModel.providerBadgesFlowFor(location.formattedId)
    }.collectAsState(initial = persistentListOf())

    ModelIndicatorChip(
        location = location,
        screen = DetailScreen.TAG_AIR_QUALITY,
        modifier = modifier,
        loadedLiveAqiProviders = liveProviders
    )
}

@Composable
fun LiveAqiComparisonSection(
    location: Location,
    hourlyList: ImmutableList<Hourly>,
    defaultAirQuality: AirQuality?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val liveAqiViewModel: LiveAqiViewModel = viewModel()
    val entryPoint = remember(context.applicationContext) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            LiveAqiEntryPoint::class.java
        )
    }
    val configSource = remember(entryPoint) { entryPoint.liveAqiConfigSource() }

    LaunchedEffect(location.formattedId) {
        liveAqiViewModel.ensureLoaded(
            formattedId = location.formattedId,
            latitude = location.latitude,
            longitude = location.longitude
        )
    }

    val liveState by remember(location.formattedId, liveAqiViewModel) {
        liveAqiViewModel.stateFlowFor(location.formattedId)
    }.collectAsState(initial = LiveAqiLocationState())

    val forecastSummary = remember(
        hourlyList,
        defaultAirQuality,
        location.airQualitySource,
        location.forecastSource,
        entryPoint
    ) {
        val activeId = location.airQualitySource?.takeIf { it.isNotBlank() } ?: location.forecastSource
        val sourceName = entryPoint.sourceManager().getSource(activeId)?.name ?: activeId
        val nowMs = System.currentTimeMillis()
        val nearestForecast = hourlyList
            .asSequence()
            .filter { it.airQuality?.isValid == true }
            .minByOrNull { abs(it.date.time - nowMs) }
            ?.takeIf { abs(it.date.time - nowMs) <= FORECAST_HOUR_TOLERANCE_MS }
            ?.airQuality
            ?: defaultAirQuality?.takeIf { it.isValid }
        val aqi = nearestForecast?.getIndex()
        val driverPollutant = nearestForecast?.let { aq ->
            listOf(
                PollutantIndex.PM25,
                PollutantIndex.PM10,
                PollutantIndex.O3,
                PollutantIndex.NO2
            ).maxByOrNull { aq.getIndex(it) ?: -1 }
        }
        val dominantDriverLabel = if (
            driverPollutant != null &&
            driverPollutant != PollutantIndex.PM25 &&
            nearestForecast.getIndex(driverPollutant) == aqi
        ) {
            val conc = nearestForecast.getConcentration(driverPollutant)
            if (conc != null) {
                "${context.getString(driverPollutant.shortName)} ${conc.format(decimals = 1, locale = context.currentLocale)} µg/m³"
            } else {
                context.getString(driverPollutant.shortName)
            }
        } else {
            null
        }
        ForecastAqiSummary(
            sourceName = sourceName,
            aqi = aqi,
            colorArgb = nearestForecast?.getColor(context)?.takeIf { aqi != null },
            levelName = nearestForecast?.getName(context),
            pm25UgM3 = nearestForecast?.getConcentration(PollutantIndex.PM25),
            dominantDriverLabel = dominantDriverLabel
        )
    }

    val onRefresh = remember(location.formattedId, location.latitude, location.longitude, liveAqiViewModel) {
        {
            liveAqiViewModel.refresh(
                formattedId = location.formattedId,
                latitude = location.latitude,
                longitude = location.longitude
            )
        }
    }
    val onOpenSettings = remember(context) { { openLiveAqiSettings(context) } }

    ActualVsForecastCard(
        location = location,
        liveState = liveState,
        forecastSummary = forecastSummary,
        configSource = configSource,
        onRefresh = onRefresh,
        onOpenSettings = onOpenSettings,
        modifier = modifier
    )
}

@Composable
private fun ActualVsForecastCard(
    location: Location,
    liveState: LiveAqiLocationState,
    forecastSummary: ForecastAqiSummary,
    configSource: LiveAqiConfigSource,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isLoading = liveState.isLoading
    val hasError = liveState.hasError
    val snapshot = liveState.snapshot

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DetailsSectionHeader(
                sectionName = stringResource(R.string.personal_live_aqi_section_title),
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onOpenSettings
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = stringResource(R.string.personal_live_aqi_open_settings),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = onRefresh,
                enabled = !isLoading
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.personal_live_aqi_refresh),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Material3ExpressiveCardListItem(
            isFirst = true,
            isLast = true,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = dimensionResource(R.dimen.normal_margin),
                        vertical = dimensionResource(R.dimen.small_margin)
                    ),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.small_margin))
            ) {
                if (isLoading && snapshot == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = stringResource(R.string.personal_live_aqi_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (hasError && snapshot == null) {
                    Text(
                        text = stringResource(R.string.personal_live_aqi_error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LiveAqiSettingsQuickButton(onClick = onOpenSettings)
                    if (configSource.getIqAirKeyOrDefault().isBlank()) {
                        GetFreeIqAirKeyButton(onClick = { openExternalUrl(context, IQAIR_DASHBOARD_URL) })
                    }
                } else {
                    val nearest = snapshot?.nearestStation
                    if (isLoading) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    ComparisonHeaderRow(
                        forecastSummary = forecastSummary,
                        nearestStation = nearest,
                        location = location
                    )

                    if (nearest == null) {
                        val radiusKm = snapshot?.usedRadiusKm ?: configSource.getFallbackRadiusKm()
                        val diagnosticText = buildEmptyReason(
                            context = context,
                            snapshot = snapshot,
                            configSource = configSource,
                            radiusKm = radiusKm
                        )
                        Text(
                            text = diagnosticText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LiveAqiSettingsQuickButton(onClick = onOpenSettings)
                        if (configSource.getIqAirKeyOrDefault().isBlank()) {
                            GetFreeIqAirKeyButton(onClick = { openExternalUrl(context, IQAIR_DASHBOARD_URL) })
                        }
                    } else {
                        val forecastAqi = forecastSummary.aqi
                        if (forecastAqi != null) {
                            DifferenceBadge(
                                forecastAqi = forecastAqi,
                                actualAqi = nearest.breezyAqi
                            )
                        }

                        if (!snapshot.providerErrors.isNullOrEmpty()) {
                            val errText = snapshot.providerErrors.entries
                                .joinToString(" · ") { (p, msg) -> "${p.shortBadge}: $msg" }
                            Text(
                                text = errText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (snapshot.stations.size > 1) {
                            ExpandableNearbyStations(
                                stations = snapshot.stations,
                                location = location
                            )
                        }

                        if (configSource.getIqAirKeyOrDefault().isBlank()) {
                            GetFreeIqAirKeyButton(onClick = { openExternalUrl(context, IQAIR_DASHBOARD_URL) })
                            TextButtonRow(
                                text = stringResource(R.string.personal_live_aqi_add_iqair_cta),
                                onClick = onOpenSettings
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TextButtonRow(
    text: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Settings,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun GetFreeIqAirKeyButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text = stringResource(R.string.personal_live_aqi_get_iqair_key_title))
    }
}

private const val IQAIR_DASHBOARD_URL = "https://dashboard.iqair.com/"

@Composable
private fun LiveAqiSettingsQuickButton(onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(
            imageVector = Icons.Outlined.Settings,
            contentDescription = null,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = stringResource(R.string.personal_live_aqi_open_settings))
    }
}

private fun openLiveAqiSettings(context: Context) {
    val intent = Intent(context, SettingsActivity::class.java).apply {
        putExtra(
            SettingsActivity.KEY_SETTINGS_ACTIVITY_START_DESTINATION,
            SettingsScreenRouter.WeatherProviders.route
        )
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

private fun buildEmptyReason(
    context: Context,
    snapshot: LiveAqiSnapshot?,
    configSource: LiveAqiConfigSource,
    radiusKm: Int,
): String {
    val hasAnyKey = configSource.getWaqiTokenOrDefault().isNotBlank() ||
        configSource.getOpenAqKeyOrDefault().isNotBlank() ||
        configSource.getIqAirKeyOrDefault().isNotBlank()

    val errors = snapshot?.providerErrors.orEmpty()
    if (errors.isNotEmpty()) {
        val summary = errors.entries.joinToString("; ") { (provider, msg) ->
            "${provider.shortBadge}: $msg"
        }
        return context.getString(R.string.personal_live_aqi_provider_errors, radiusKm, summary)
    }

    return if (!hasAnyKey) {
        context.getString(R.string.personal_live_aqi_no_keyless_stations, radiusKm)
    } else {
        context.getString(R.string.personal_live_aqi_empty, radiusKm)
    }
}

@Composable
private fun ComparisonHeaderRow(
    forecastSummary: ForecastAqiSummary,
    nearestStation: LiveAqiStationReading?,
    location: Location,
) {
    val context = LocalContext.current
    val forecastAqi = forecastSummary.aqi
    val forecastColor = forecastSummary.colorArgb
        ?.let { Color(it) }
        ?: MaterialTheme.colorScheme.outlineVariant
    val forecastLevel = forecastSummary.levelName
    val forecastPm25 = forecastSummary.pm25UgM3

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.small_margin))
    ) {
        // Forecast column
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.personal_live_aqi_forecast_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = forecastSummary.sourceName,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_circle),
                    contentDescription = null,
                    tint = forecastColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = forecastAqi?.format(decimals = 0, locale = context.currentLocale)
                        ?: stringResource(R.string.personal_live_aqi_unavailable),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (!forecastLevel.isNullOrBlank()) {
                Text(
                    text = forecastLevel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (forecastPm25 != null) {
                Text(
                    text = stringResource(R.string.personal_live_aqi_pm25_tag, forecastPm25),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!forecastSummary.dominantDriverLabel.isNullOrBlank()) {
                Text(
                    text = stringResource(
                        R.string.personal_live_aqi_driver_tag,
                        forecastSummary.dominantDriverLabel
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Actual live station column
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.personal_live_aqi_actual_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (nearestStation != null) {
                    ProviderBadge(text = nearestStation.provider.shortBadge)
                }
            }

            if (nearestStation == null) {
                Text(
                    text = stringResource(R.string.personal_live_aqi_no_station_short),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val actualColor = Color(PollutantIndex.getAqiToColor(context, nearestStation.breezyAqi))
                val actualLevel = PollutantIndex.getAqiToName(context, nearestStation.breezyAqi)

                Text(
                    text = nearestStation.stationName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_circle),
                        contentDescription = null,
                        tint = actualColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = nearestStation.breezyAqi.format(decimals = 0, locale = context.currentLocale),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (!actualLevel.isNullOrBlank()) {
                    Text(
                        text = actualLevel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val metaParts = buildList {
                    add(stringResource(R.string.personal_live_aqi_distance_km, nearestStation.distanceKm))
                    formatObservedTime(context, nearestStation.observedAtEpochMs, location)?.let { add(it) }
                }
                Text(
                    text = metaParts.joinToString(" • "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val subMetrics = buildList {
                    if (nearestStation.isSuspectedZeroSensor) {
                        add(stringResource(R.string.personal_live_aqi_zero_sensor_tag))
                    } else {
                        nearestStation.pm25UgM3?.let {
                            add(stringResource(R.string.personal_live_aqi_pm25_tag, it))
                        }
                    }
                    add(stringResource(R.string.personal_live_aqi_same_scale_tag, nearestStation.breezyAqi))
                }
                if (subMetrics.isNotEmpty()) {
                    Text(
                        text = subMetrics.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun DifferenceBadge(
    forecastAqi: Int,
    actualAqi: Int,
) {
    val diff = actualAqi - forecastAqi
    val text = when {
        abs(diff) <= MATCH_TOLERANCE_AQI -> stringResource(R.string.personal_live_aqi_diff_matches)
        diff > 0 -> stringResource(R.string.personal_live_aqi_diff_higher, diff)
        else -> stringResource(R.string.personal_live_aqi_diff_lower, abs(diff))
    }
    val containerColor = when {
        abs(diff) <= MATCH_TOLERANCE_AQI -> MaterialTheme.colorScheme.secondaryContainer
        diff > 0 -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = when {
        abs(diff) <= MATCH_TOLERANCE_AQI -> MaterialTheme.colorScheme.onSecondaryContainer
        diff > 0 -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(containerColor)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun ExpandableNearbyStations(
    stations: List<LiveAqiStationReading>,
    location: Location,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(true) }

    HorizontalDivider(modifier = Modifier.padding(top = 4.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { expanded = !expanded }
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(R.string.personal_live_aqi_nearby_stations, stations.size),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Icon(
            imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
    }

    AnimatedVisibility(visible = expanded) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            stations.forEach { station ->
                val dotColor = Color(PollutantIndex.getAqiToColor(context, station.breezyAqi))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = station.stationName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            ProviderBadge(text = station.provider.shortBadge)
                        }
                        val subParts = buildList {
                            add(String.format(Locale.US, "%.1f km", station.distanceKm))
                            formatObservedTime(context, station.observedAtEpochMs, location)?.let { add(it) }
                            add(stringResource(R.string.personal_live_aqi_same_scale_tag, station.breezyAqi))
                            if (station.isSuspectedZeroSensor) {
                                add(stringResource(R.string.personal_live_aqi_zero_sensor_tag))
                            } else {
                                station.pm25UgM3?.let {
                                    add(stringResource(R.string.personal_live_aqi_pm25_tag, it))
                                }
                            }
                        }
                        Text(
                            text = subParts.joinToString(" • "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_circle),
                            contentDescription = null,
                            tint = dotColor,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = station.breezyAqi.format(decimals = 0, locale = context.currentLocale),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

@Composable
private fun ProviderBadge(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatObservedTime(
    context: Context,
    observedAtEpochMs: Long?,
    location: Location,
): String? {
    if (observedAtEpochMs == null) return null
    val ageMinutes = ((System.currentTimeMillis() - observedAtEpochMs) / 60_000L).coerceAtLeast(0L)
    return when {
        ageMinutes < 2L -> context.getString(R.string.personal_live_aqi_updated_just_now)
        ageMinutes < 60L -> context.getString(R.string.personal_live_aqi_updated_min_ago, ageMinutes.toInt())
        ageMinutes < 360L -> context.getString(R.string.personal_live_aqi_updated_hr_ago, (ageMinutes / 60L).toInt())
        else -> context.getString(
            R.string.personal_live_aqi_updated_at,
            observedAtEpochMs.toDate().getFormattedTime(location, context, context.is12Hour)
        )
    }
}
