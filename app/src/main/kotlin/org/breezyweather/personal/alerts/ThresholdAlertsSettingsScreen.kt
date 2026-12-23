package org.breezyweather.personal.alerts

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import breezyweather.domain.location.model.Location
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.breezyweather.R
import org.breezyweather.common.extensions.plus
import org.breezyweather.common.options.UpdateInterval
import org.breezyweather.common.utils.helpers.IntentHelper
import org.breezyweather.domain.location.model.getPlace
import org.breezyweather.domain.settings.SettingsManager
import org.breezyweather.ui.common.composables.AnimatedVisibilitySlideVertically
import org.breezyweather.ui.common.widgets.Material3ExpressiveCardListItem
import org.breezyweather.ui.common.widgets.Material3Scaffold
import org.breezyweather.ui.common.widgets.defaultCardListItemElevation
import org.breezyweather.ui.common.widgets.generateCollapsedScrollBehavior
import org.breezyweather.ui.common.widgets.insets.FitStatusBarTopAppBar
import org.breezyweather.ui.settings.compose.AboutActivityIconButton
import org.breezyweather.ui.settings.preference.bottomInsetItem
import org.breezyweather.ui.settings.preference.clickablePreferenceItem
import org.breezyweather.ui.settings.preference.composables.PreferenceScreen
import org.breezyweather.ui.settings.preference.composables.PreferenceViewWithCard
import org.breezyweather.ui.settings.preference.composables.SwitchPreferenceView
import org.breezyweather.ui.settings.preference.largeSeparatorItem
import org.breezyweather.ui.settings.preference.listPreferenceItem
import org.breezyweather.ui.settings.preference.smallSeparatorItem
import org.breezyweather.ui.settings.preference.switchPreferenceItem
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class ThresholdAlertsUiState(
    val isLoaded: Boolean = false,
    val locations: List<Location> = emptyList(),
    val selectedLocationId: String? = null,
    val configsById: Map<String, LocationAlertConfig> = emptyMap(),
) {
    val selectedLocation: Location?
        get() = locations.firstOrNull { it.formattedId == selectedLocationId } ?: locations.firstOrNull()

    val selectedLocationKey: String
        get() = selectedLocation?.formattedId ?: Location.CURRENT_POSITION_ID

    val currentConfig: LocationAlertConfig
        get() = configsById[selectedLocationKey] ?: LocationAlertConfig(locationId = selectedLocationKey)
}

internal fun reduceLocationsLoaded(
    current: ThresholdAlertsUiState,
    loadedLocations: List<Location>,
    loadedConfigs: Map<String, LocationAlertConfig>,
): ThresholdAlertsUiState {
    val distinctLocations = loadedLocations.distinctBy { it.formattedId }
    val nextSelectedId = if (
        current.selectedLocationId != null &&
        distinctLocations.any { it.formattedId == current.selectedLocationId }
    ) {
        current.selectedLocationId
    } else {
        distinctLocations.firstOrNull()?.formattedId
    }
    return current.copy(
        isLoaded = true,
        locations = distinctLocations,
        selectedLocationId = nextSelectedId,
        configsById = loadedConfigs
    )
}

internal fun reduceSelectLocation(
    current: ThresholdAlertsUiState,
    locationId: String,
): ThresholdAlertsUiState {
    return current.copy(selectedLocationId = locationId)
}

internal fun reduceConfigUpdated(
    current: ThresholdAlertsUiState,
    updatedConfig: LocationAlertConfig,
): ThresholdAlertsUiState {
    return current.copy(
        configsById = current.configsById + (updatedConfig.locationId to updatedConfig)
    )
}

@Composable
fun ThresholdAlertsSettingsScreen(
    context: Context,
    onNavigateBack: () -> Unit,
    hasNotificationPermission: Boolean,
    postNotificationPermissionEnsurer: (succeedCallback: () -> Unit) -> Unit,
    onNavigateToBackgroundUpdates: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val entryPoint = remember(context) {
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            ThresholdAlertEntryPoint::class.java
        )
    }
    val store = remember(entryPoint) { entryPoint.thresholdAlertStore() }
    val runner = remember(entryPoint) { entryPoint.thresholdAlertRunner() }
    val locationRepository = remember(entryPoint) { entryPoint.locationRepository() }

    val scrollBehavior = generateCollapsedScrollBehavior()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var uiState by remember {
        mutableStateOf(
            ThresholdAlertsUiState(
                configsById = runCatching { store.getAllConfigs() }.getOrDefault(emptyMap())
            )
        )
    }
    var checkStatus by remember { mutableStateOf(runCatching { store.getLastCheckStatus() }.getOrDefault(AlertCheckStatus())) }
    var peaksSnapshot by remember { mutableStateOf<Next12hPeakSnapshot?>(null) }
    var isRunningLiveCheck by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val loaded = try {
            withContext(Dispatchers.IO) { locationRepository.getAllLocations() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyList()
        }
        val latestConfigs = runCatching { store.getAllConfigs() }.getOrDefault(emptyMap())
        uiState = reduceLocationsLoaded(
            current = uiState,
            loadedLocations = loaded,
            loadedConfigs = latestConfigs
        )
        checkStatus = runCatching { store.getLastCheckStatus() }.getOrDefault(AlertCheckStatus())
    }

    val activeLocation = uiState.selectedLocation
    val activeConfig = uiState.currentConfig
    val selectableRainModels = remember(activeLocation?.formattedId, activeLocation?.forecastSource) {
        activeLocation?.let { runner.getSelectableRainModels(it) }.orEmpty()
    }

    LaunchedEffect(
        activeLocation?.formattedId,
        activeConfig.includeLiveNearbyAqi,
        activeConfig.rainPrimaryModelId,
        activeConfig.rainSecondaryModelId
    ) {
        val loc = activeLocation
        if (loc == null) {
            peaksSnapshot = null
            return@LaunchedEffect
        }
        peaksSnapshot = try {
            withContext(Dispatchers.IO) {
                runner.loadNext12hPeaks(
                    location = loc,
                    includeLiveAqi = activeConfig.includeLiveNearbyAqi
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    fun updateConfig(transform: (LocationAlertConfig) -> LocationAlertConfig) {
        val updated = transform(uiState.currentConfig)
        store.saveConfig(updated)
        uiState = reduceConfigUpdated(uiState, updated)
    }

    val backgroundUpdatesDisabled =
        SettingsManager.getInstance(context).updateInterval == UpdateInterval.INTERVAL_NEVER

    Material3Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            FitStatusBarTopAppBar(
                title = stringResource(R.string.personal_alerts_screen_title),
                onBackPressed = onNavigateBack,
                actions = { AboutActivityIconButton(context) },
                scrollBehavior = scrollBehavior
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { paddings ->
        PreferenceScreen(
            paddingValues = paddings.plus(
                PaddingValues(horizontal = dimensionResource(R.dimen.normal_margin))
            )
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                listPreferenceItem(R.string.settings_notifications_permission) { title ->
                    AnimatedVisibilitySlideVertically(visible = !hasNotificationPermission) {
                        PreferenceViewWithCard(
                            iconId = R.drawable.ic_about,
                            title = stringResource(title),
                            summary = stringResource(
                                R.string.settings_notifications_permission_summary,
                                stringResource(R.string.action_grant_permission)
                            ),
                            surface = MaterialTheme.colorScheme.primaryContainer,
                            onSurface = MaterialTheme.colorScheme.onPrimaryContainer,
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            isFirst = true,
                            isLast = true,
                            modifier = Modifier.padding(bottom = dimensionResource(R.dimen.normal_margin)),
                            onClick = { postNotificationPermissionEnsurer {} }
                        )
                    }
                }
            }

            if (backgroundUpdatesDisabled) {
                item(key = "personal_alerts_bg_warning") {
                    PreferenceViewWithCard(
                        iconId = R.drawable.ic_warning,
                        title = stringResource(R.string.personal_alerts_bg_warning_title),
                        summary = stringResource(R.string.personal_alerts_bg_warning_summary),
                        surface = MaterialTheme.colorScheme.secondaryContainer,
                        onSurface = MaterialTheme.colorScheme.onSecondaryContainer,
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        isFirst = true,
                        isLast = true,
                        modifier = Modifier.padding(bottom = dimensionResource(R.dimen.normal_margin)),
                        onClick = onNavigateToBackgroundUpdates
                    )
                }
            }

            val allLocations = uiState.locations
            val allConfigsById = uiState.configsById

            if (activeLocation == null) {
                item(key = "personal_alerts_empty_locations") {
                    Material3ExpressiveCardListItem(isFirst = true, isLast = true) {
                        Text(
                            text = stringResource(R.string.personal_alerts_no_locations),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(dimensionResource(R.dimen.normal_margin))
                        )
                    }
                }
            } else {
                val loc = activeLocation
                val locationName = loc.getPlace(context)
                val forecastModelName = runner.resolveSourceDisplayName(loc.forecastSource)
                val aqiModelName = runner.resolveAqiSourceDisplayName(loc)
                val primaryRainModelName = runner.resolveRainModelDisplayName(activeConfig.rainPrimaryModelId)
                val secondaryRainModelName = activeConfig.rainSecondaryModelId
                    .takeIf { it.isNotBlank() && it != LocationAlertConfig.RAIN_MODEL_NONE && it != activeConfig.rainPrimaryModelId }
                    ?.let { runner.resolveRainModelDisplayName(it) }

                if (allLocations.size > 1) {
                    item(key = "personal_alerts_location_chips") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = dimensionResource(R.dimen.small_margin))
                        ) {
                            items(allLocations, key = { it.formattedId }) { itemLoc ->
                                val itemEnabled = allConfigsById[itemLoc.formattedId]?.enabled == true
                                val isSelected = itemLoc.formattedId == loc.formattedId
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { uiState = reduceSelectLocation(uiState, itemLoc.formattedId) },
                                    label = { Text(itemLoc.getPlace(context)) },
                                    leadingIcon = if (itemEnabled) {
                                        {
                                            Icon(
                                                imageVector = Icons.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }
                }

                // 1. LIVE STATUS CARD (TOP)
                item(key = "personal_alerts_live_status_card") {
                    LiveStatusCard(
                        context = context,
                        locationName = locationName,
                        forecastModelName = forecastModelName,
                        aqiModelName = aqiModelName,
                        hasNotificationPermission = hasNotificationPermission,
                        checkStatus = checkStatus,
                        peaks = peaksSnapshot,
                        isRunningLiveCheck = isRunningLiveCheck,
                        onAllowNotifications = { postNotificationPermissionEnsurer {} },
                        onRunLiveCheck = {
                            val executeLiveCheck = {
                                if (!isRunningLiveCheck) {
                                    isRunningLiveCheck = true
                                    scope.launch {
                                        try {
                                            val result = withContext(Dispatchers.IO) {
                                                runner.runLiveCheckNow(loc)
                                            }
                                            peaksSnapshot = result.peaks
                                            checkStatus = AlertCheckStatus(
                                                lastCheckedEpochMs = result.checkedAtEpochMs,
                                                lastSummary = result.summary
                                            )
                                            snackbarHostState.showSnackbar(result.summary)
                                        } finally {
                                            isRunningLiveCheck = false
                                        }
                                    }
                                }
                            }
                            if (hasNotificationPermission) {
                                executeLiveCheck()
                            } else {
                                postNotificationPermissionEnsurer { executeLiveCheck() }
                            }
                        },
                        onSendSamplePreview = {
                            val sendSample = {
                                val posted = ThresholdAlertNotifier.sendTestNotification(
                                    context = context,
                                    location = loc,
                                    primaryModelName = primaryRainModelName,
                                    secondaryModelName = secondaryRainModelName
                                )
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        context.getString(
                                            if (posted) {
                                                R.string.personal_alerts_test_sent
                                            } else {
                                                R.string.personal_alerts_test_permission_needed
                                            }
                                        )
                                    )
                                }
                            }
                            if (hasNotificationPermission) {
                                sendSample()
                            } else {
                                postNotificationPermissionEnsurer { sendSample() }
                            }
                        }
                    )
                }

                smallSeparatorItem()

                // Master Enable Switch
                switchPreferenceItem(R.string.personal_alerts_enable_title) { titleId ->
                    SwitchPreferenceView(
                        title = stringResource(titleId),
                        summary = { ctx, checked ->
                            if (checked) {
                                ctx.getString(R.string.personal_alerts_enable_on, locationName)
                            } else {
                                ctx.getString(R.string.personal_alerts_enable_off, locationName)
                            }
                        },
                        checked = activeConfig.enabled,
                        withState = false,
                        enabled = true,
                        isFirst = true,
                        isLast = true,
                        onValueChanged = { enabled ->
                            if (enabled && !hasNotificationPermission) {
                                postNotificationPermissionEnsurer {
                                    updateConfig { it.copy(enabled = true) }
                                }
                            } else {
                                updateConfig { it.copy(enabled = enabled) }
                            }
                        }
                    )
                }

                val controlsEnabled = activeConfig.enabled

                largeSeparatorItem()

                // 2. RAIN ALERT CARD
                item(key = "personal_alerts_rain_card") {
                    RainAlertCard(
                        config = activeConfig,
                        enabled = controlsEnabled,
                        rainModels = selectableRainModels,
                        resolveModelDisplayName = { id -> runner.resolveRainModelDisplayName(id) },
                        onUpdate = ::updateConfig
                    )
                }

                largeSeparatorItem()

                // 3. UV ALERT CARD
                item(key = "personal_alerts_uv_card") {
                    UvAlertCard(
                        config = activeConfig,
                        enabled = controlsEnabled,
                        onUpdate = ::updateConfig
                    )
                }

                largeSeparatorItem()

                // 4. AIR QUALITY ALERT CARD
                item(key = "personal_alerts_aqi_card") {
                    AqiAlertCard(
                        config = activeConfig,
                        enabled = controlsEnabled,
                        onUpdate = ::updateConfig
                    )
                }

                largeSeparatorItem()

                // 5. QUIET REPEAT COOLDOWN CARD
                item(key = "personal_alerts_cooldown_card") {
                    CooldownCard(
                        cooldownHours = activeConfig.cooldownHours,
                        enabled = controlsEnabled,
                        onSelectHours = { hours ->
                            updateConfig { it.copy(cooldownHours = hours) }
                        }
                    )
                }

                smallSeparatorItem()

                // 6. OPTIONAL GOOGLE-STYLE COMPACT DAILY SUMMARY TOGGLE
                switchPreferenceItem(R.string.personal_alerts_compact_summary_title) { titleId ->
                    SwitchPreferenceView(
                        title = stringResource(titleId),
                        summary = { ctx, _ -> ctx.getString(R.string.personal_alerts_compact_summary_summary) },
                        checked = activeConfig.compactDailySummaryEnabled,
                        withState = false,
                        enabled = controlsEnabled,
                        isFirst = true,
                        isLast = true,
                        onValueChanged = { checked ->
                            updateConfig { it.copy(compactDailySummaryEnabled = checked) }
                        }
                    )
                }

                smallSeparatorItem()

                clickablePreferenceItem(R.string.personal_alerts_channel_settings_title) { titleId ->
                    PreferenceViewWithCard(
                        titleId = titleId,
                        summaryId = R.string.personal_alerts_channel_settings_summary,
                        iconId = R.drawable.ic_settings,
                        isFirst = false,
                        isLast = true,
                        onClick = {
                            ThresholdAlertNotifier.createChannel(context)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                            putExtra(Settings.EXTRA_CHANNEL_ID, ThresholdAlertNotifier.CHANNEL_ID)
                                        }
                                    )
                                }.onFailure {
                                    IntentHelper.startNotificationSettingsActivity(context)
                                }
                            } else {
                                IntentHelper.startNotificationSettingsActivity(context)
                            }
                        }
                    )
                }
            }

            bottomInsetItem()
        }
    }
}

@Composable
private fun LiveStatusCard(
    context: Context,
    locationName: String,
    forecastModelName: String,
    aqiModelName: String,
    hasNotificationPermission: Boolean,
    checkStatus: AlertCheckStatus,
    peaks: Next12hPeakSnapshot?,
    isRunningLiveCheck: Boolean,
    onAllowNotifications: () -> Unit,
    onRunLiveCheck: () -> Unit,
    onSendSamplePreview: () -> Unit,
) {
    Material3ExpressiveCardListItem(
        elevation = defaultCardListItemElevation,
        isFirst = true,
        isLast = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(dimensionResource(R.dimen.normal_margin))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.personal_alerts_status_card_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (hasNotificationPermission) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (hasNotificationPermission) {
                                Icons.Outlined.NotificationsActive
                            } else {
                                Icons.Outlined.NotificationsOff
                            },
                            contentDescription = null,
                            tint = if (hasNotificationPermission) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                if (hasNotificationPermission) {
                                    R.string.personal_alerts_perm_allowed
                                } else {
                                    R.string.personal_alerts_perm_denied
                                }
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = if (hasNotificationPermission) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                    }
                }
            }

            if (!hasNotificationPermission) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.personal_alerts_test_permission_needed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onAllowNotifications) {
                        Text(stringResource(R.string.personal_alerts_perm_allow_btn))
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = formatLastCheckedLabel(context, checkStatus),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (checkStatus.lastSummary.isNotBlank()) {
                Text(
                    text = checkStatus.lastSummary,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(
                        text = stringResource(R.string.personal_alerts_next_12h_peaks_label, locationName),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    if (peaks == null || !peaks.hasWeatherData) {
                        Text(
                            text = stringResource(R.string.personal_alerts_next_12h_no_data),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        val rainMm = peaks.maxRainMmH?.let { String.format(Locale.US, "%.1f mm/h", it) } ?: "—"
                        val rainProb = peaks.maxRainProbPct?.let { pct ->
                            if (!peaks.rainProbFallbackSource.isNullOrBlank()) "$pct% Open-Meteo" else "$pct%"
                        } ?: "—"
                        val secPart = if (!peaks.secondaryRainModelShortName.isNullOrBlank()) {
                            val secMm = peaks.secondaryMaxRainMmH?.let { String.format(Locale.US, "%.1f mm/h", it) } ?: "—"
                            " / ${peaks.secondaryRainModelShortName} $secMm"
                        } else {
                            ""
                        }
                        val primaryLabel = peaks.primaryRainModelShortName.ifBlank { "Rain" }
                        val uvText = peaks.maxUv?.let { String.format(Locale.US, "%.1f", it) } ?: "—"
                        val aqiText = peaks.maxUsAqi?.toString() ?: "—"
                        Text(
                            text = "$primaryLabel $rainMm$secPart ($rainProb) · UV: $uvText · AQI: $aqiText",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(
                            R.string.personal_alerts_location_models,
                            forecastModelName,
                            aqiModelName
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = onRunLiveCheck,
                    enabled = !isRunningLiveCheck
                ) {
                    if (isRunningLiveCheck) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.personal_alerts_running_live_check))
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.personal_alerts_run_live_check))
                    }
                }
                OutlinedButton(onClick = onSendSamplePreview) {
                    Text(stringResource(R.string.personal_alerts_send_preview))
                }
            }
        }
    }
}

@Composable
private fun RainAlertCard(
    config: LocationAlertConfig,
    enabled: Boolean,
    rainModels: List<RainModelOption>,
    resolveModelDisplayName: (String) -> String,
    onUpdate: ((LocationAlertConfig) -> LocationAlertConfig) -> Unit,
) {
    val active = enabled && config.rainEnabled
    val hasSecondary = config.rainSecondaryModelId.isNotBlank() &&
        config.rainSecondaryModelId != LocationAlertConfig.RAIN_MODEL_NONE &&
        config.rainSecondaryModelId != config.rainPrimaryModelId

    Material3ExpressiveCardListItem(
        elevation = if (enabled) defaultCardListItemElevation else 0.dp,
        isFirst = true,
        isLast = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.5f)
                .padding(dimensionResource(R.dimen.normal_margin))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.personal_alerts_rain_enable),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.personal_alerts_rain_explain),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = config.rainEnabled,
                    enabled = enabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(rainEnabled = checked) } }
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

            // Dual-Model Selection
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (active) 1f else 0.55f)
            ) {
                Text(
                    text = stringResource(R.string.personal_alerts_dual_models_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                RainModelDropdownRow(
                    label = stringResource(R.string.personal_alerts_primary_model_label),
                    selectedDisplayName = resolveModelDisplayName(config.rainPrimaryModelId),
                    selectedModelId = config.rainPrimaryModelId,
                    options = rainModels,
                    includeNoneOption = false,
                    enabled = active,
                    onSelect = { newId ->
                        onUpdate { cur ->
                            val adjustedSecondary = if (cur.rainSecondaryModelId == newId) {
                                LocationAlertConfig.RAIN_MODEL_NONE
                            } else {
                                cur.rainSecondaryModelId
                            }
                            cur.copy(
                                rainPrimaryModelId = newId,
                                rainSecondaryModelId = adjustedSecondary
                            )
                        }
                    }
                )

                RainModelDropdownRow(
                    label = stringResource(R.string.personal_alerts_secondary_model_label),
                    selectedDisplayName = if (hasSecondary) {
                        resolveModelDisplayName(config.rainSecondaryModelId)
                    } else {
                        stringResource(R.string.personal_alerts_secondary_model_none)
                    },
                    selectedModelId = if (hasSecondary) config.rainSecondaryModelId else LocationAlertConfig.RAIN_MODEL_NONE,
                    options = rainModels.filter { it.modelId != config.rainPrimaryModelId },
                    includeNoneOption = true,
                    enabled = active,
                    onSelect = { newId ->
                        onUpdate { it.copy(rainSecondaryModelId = newId) }
                    }
                )

                if (hasSecondary) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.personal_alerts_dual_mode_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = config.rainDualModelMode == DualModelTriggerMode.EITHER,
                            enabled = active,
                            onClick = { onUpdate { it.copy(rainDualModelMode = DualModelTriggerMode.EITHER) } },
                            label = { Text(stringResource(R.string.personal_alerts_dual_mode_either)) }
                        )
                        FilterChip(
                            selected = config.rainDualModelMode == DualModelTriggerMode.BOTH,
                            enabled = active,
                            onClick = { onUpdate { it.copy(rainDualModelMode = DualModelTriggerMode.BOTH) } },
                            label = { Text(stringResource(R.string.personal_alerts_dual_mode_both)) }
                        )
                    }
                    Text(
                        text = stringResource(
                            if (config.rainDualModelMode == DualModelTriggerMode.EITHER) {
                                R.string.personal_alerts_dual_mode_either_desc
                            } else {
                                R.string.personal_alerts_dual_mode_both_desc
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.alpha(if (active) 1f else 0.55f)
            ) {
                val isLight = abs(config.rainIntensityThresholdMmH - 2.0) < 0.05 && config.rainProbThresholdPct == 50
                val isModerate = abs(config.rainIntensityThresholdMmH - 5.0) < 0.05 && config.rainProbThresholdPct == 70
                val isHeavy = abs(config.rainIntensityThresholdMmH - 10.0) < 0.05 && config.rainProbThresholdPct == 80

                FilterChip(
                    selected = isLight,
                    enabled = active,
                    onClick = {
                        onUpdate { it.copy(rainIntensityThresholdMmH = 2.0, rainProbThresholdPct = 50) }
                    },
                    label = { Text(stringResource(R.string.personal_alerts_rain_preset_light)) }
                )
                FilterChip(
                    selected = isModerate,
                    enabled = active,
                    onClick = {
                        onUpdate { it.copy(rainIntensityThresholdMmH = 5.0, rainProbThresholdPct = 70) }
                    },
                    label = { Text(stringResource(R.string.personal_alerts_rain_preset_moderate)) }
                )
                FilterChip(
                    selected = isHeavy,
                    enabled = active,
                    onClick = {
                        onUpdate { it.copy(rainIntensityThresholdMmH = 10.0, rainProbThresholdPct = 80) }
                    },
                    label = { Text(stringResource(R.string.personal_alerts_rain_preset_heavy)) }
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            SliderRow(
                title = stringResource(R.string.personal_alerts_rain_intensity_title),
                valueText = stringResource(
                    R.string.personal_alerts_rain_intensity_value,
                    config.rainIntensityThresholdMmH
                ),
                value = config.rainIntensityThresholdMmH.toFloat(),
                valueRange = 0.5f..50.0f,
                steps = 98,
                enabled = active,
                onValueChange = { raw ->
                    val snapped = ((raw * 2f).roundToInt() / 2.0).coerceIn(0.5, 50.0)
                    if (snapped != config.rainIntensityThresholdMmH) {
                        onUpdate { it.copy(rainIntensityThresholdMmH = snapped) }
                    }
                }
            )

            Spacer(modifier = Modifier.height(6.dp))

            SliderRow(
                title = stringResource(R.string.personal_alerts_rain_prob_title),
                valueText = stringResource(
                    R.string.personal_alerts_rain_prob_value,
                    config.rainProbThresholdPct
                ),
                value = config.rainProbThresholdPct.toFloat(),
                valueRange = 10f..100f,
                steps = 17,
                enabled = active,
                onValueChange = { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(10, 100)
                    if (snapped != config.rainProbThresholdPct) {
                        onUpdate { it.copy(rainProbThresholdPct = snapped) }
                    }
                }
            )

            Spacer(modifier = Modifier.height(8.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (active) 1f else 0.55f)
            ) {
                Text(
                    text = stringResource(R.string.personal_alerts_min_guard_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.personal_alerts_min_guard_explain),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val guardOptions = listOf(
                        0.5 to "≥ 0.5 mm/h",
                        1.0 to "≥ 1.0 mm/h",
                        0.2 to "≥ 0.2 mm/h",
                        0.0 to stringResource(R.string.personal_alerts_min_guard_off)
                    )
                    guardOptions.forEach { (mm, label) ->
                        FilterChip(
                            selected = abs(config.rainMinAmountGuardMmH - mm) < 0.05,
                            enabled = active,
                            onClick = { onUpdate { it.copy(rainMinAmountGuardMmH = mm) } },
                            label = { Text(label) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.personal_alerts_rain_mode_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = config.rainMatchMode == RainMatchMode.EITHER,
                    enabled = active,
                    onClick = { onUpdate { it.copy(rainMatchMode = RainMatchMode.EITHER) } },
                    label = { Text(stringResource(R.string.personal_alerts_rain_mode_either)) }
                )
                FilterChip(
                    selected = config.rainMatchMode == RainMatchMode.BOTH,
                    enabled = active,
                    onClick = { onUpdate { it.copy(rainMatchMode = RainMatchMode.BOTH) } },
                    label = { Text(stringResource(R.string.personal_alerts_rain_mode_both)) }
                )
            }
        }
    }
}

@Composable
private fun RainModelDropdownRow(
    label: String,
    selectedDisplayName: String,
    selectedModelId: String,
    options: List<RainModelOption>,
    includeNoneOption: Boolean,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { expanded = true }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = selectedDisplayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.ArrowDropDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            if (includeNoneOption) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.personal_alerts_secondary_model_none)) },
                    leadingIcon = if (selectedModelId == LocationAlertConfig.RAIN_MODEL_NONE) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(LocationAlertConfig.RAIN_MODEL_NONE)
                    }
                )
            }
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.displayName) },
                    leadingIcon = if (option.modelId == selectedModelId) {
                        { Icon(Icons.Filled.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(option.modelId)
                    }
                )
            }
        }
    }
}

@Composable
private fun UvAlertCard(
    config: LocationAlertConfig,
    enabled: Boolean,
    onUpdate: ((LocationAlertConfig) -> LocationAlertConfig) -> Unit,
) {
    val active = enabled && config.uvEnabled
    Material3ExpressiveCardListItem(
        elevation = if (enabled) defaultCardListItemElevation else 0.dp,
        isFirst = true,
        isLast = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.5f)
                .padding(dimensionResource(R.dimen.normal_margin))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.personal_alerts_uv_enable),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.personal_alerts_uv_explain),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = config.uvEnabled,
                    enabled = enabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(uvEnabled = checked) } }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            SliderRow(
                title = stringResource(R.string.personal_alerts_uv_threshold_title),
                valueText = stringResource(
                    R.string.personal_alerts_uv_threshold_value,
                    config.uvThreshold,
                    UsAqiCalculator.uvCategoryLabel(config.uvThreshold)
                ),
                value = config.uvThreshold.toFloat(),
                valueRange = 1.0f..15.0f,
                steps = 27,
                enabled = active,
                onValueChange = { raw ->
                    val snapped = ((raw * 2f).roundToInt() / 2.0).coerceIn(1.0, 15.0)
                    if (snapped != config.uvThreshold) {
                        onUpdate { it.copy(uvThreshold = snapped) }
                    }
                }
            )
            Text(
                text = stringResource(R.string.personal_alerts_uv_scale_hints),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AqiAlertCard(
    config: LocationAlertConfig,
    enabled: Boolean,
    onUpdate: ((LocationAlertConfig) -> LocationAlertConfig) -> Unit,
) {
    val active = enabled && config.aqiEnabled
    Material3ExpressiveCardListItem(
        elevation = if (enabled) defaultCardListItemElevation else 0.dp,
        isFirst = true,
        isLast = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.5f)
                .padding(dimensionResource(R.dimen.normal_margin))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.personal_alerts_aqi_enable),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.personal_alerts_aqi_explain),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = config.aqiEnabled,
                    enabled = enabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(aqiEnabled = checked) } }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            SliderRow(
                title = stringResource(R.string.personal_alerts_aqi_threshold_title),
                valueText = stringResource(
                    R.string.personal_alerts_aqi_threshold_value,
                    config.aqiThresholdUs,
                    UsAqiCalculator.usAqiCategoryLabel(config.aqiThresholdUs)
                ),
                value = config.aqiThresholdUs.toFloat(),
                valueRange = 25f..300f,
                steps = 54,
                enabled = active,
                onValueChange = { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(25, 300)
                    if (snapped != config.aqiThresholdUs) {
                        onUpdate { it.copy(aqiThresholdUs = snapped) }
                    }
                }
            )
            Text(
                text = stringResource(R.string.personal_alerts_aqi_scale_hints),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (active) 1f else 0.55f)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.personal_alerts_aqi_live_enable),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.personal_alerts_aqi_live_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = config.includeLiveNearbyAqi,
                    enabled = active,
                    onCheckedChange = { checked -> onUpdate { it.copy(includeLiveNearbyAqi = checked) } }
                )
            }
        }
    }
}

@Composable
private fun CooldownCard(
    cooldownHours: Int,
    enabled: Boolean,
    onSelectHours: (Int) -> Unit,
) {
    Material3ExpressiveCardListItem(
        elevation = if (enabled) defaultCardListItemElevation else 0.dp,
        isFirst = true,
        isLast = false
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabled) 1f else 0.5f)
                .padding(dimensionResource(R.dimen.normal_margin))
        ) {
            Text(
                text = stringResource(R.string.personal_alerts_cooldown_card_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.personal_alerts_cooldown_explain),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(3, 6, 12).forEach { hours ->
                    FilterChip(
                        selected = cooldownHours == hours,
                        enabled = enabled,
                        onClick = { onSelectHours(hours) },
                        label = { Text("${hours}h") }
                    )
                }
            }
        }
    }
}

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

private fun formatLastCheckedLabel(
    context: Context,
    status: AlertCheckStatus,
): String {
    if (status.lastCheckedEpochMs <= 0L) {
        return context.getString(R.string.personal_alerts_last_check_never)
    }
    val elapsedMs = (System.currentTimeMillis() - status.lastCheckedEpochMs).coerceAtLeast(0L)
    val mins = (elapsedMs / 60_000L).toInt()
    return when {
        mins < 1 -> context.getString(R.string.personal_alerts_last_check_just_now)
        mins < 60 -> context.getString(R.string.personal_alerts_last_check_min_ago, mins)
        else -> context.getString(R.string.personal_alerts_last_check_hr_ago, mins / 60)
    }
}
