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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import kotlinx.coroutines.launch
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
import org.breezyweather.ui.settings.preference.sectionFooterItem
import org.breezyweather.ui.settings.preference.sectionHeaderItem
import org.breezyweather.ui.settings.preference.smallSeparatorItem
import org.breezyweather.ui.settings.preference.switchPreferenceItem
import kotlin.math.roundToInt

@Composable
fun ThresholdAlertsSettingsScreen(
    context: Context,
    onNavigateBack: () -> Unit,
    hasNotificationPermission: Boolean,
    postNotificationPermissionEnsurer: (succeedCallback: () -> Unit) -> Unit,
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

    var locations by remember { mutableStateOf<List<Location>>(emptyList()) }
    var selectedLocationId by remember { mutableStateOf<String?>(null) }
    var configsById by remember { mutableStateOf(store.getAllConfigs()) }

    LaunchedEffect(Unit) {
        val loaded = locationRepository.getAllLocations()
        locations = loaded
        if (selectedLocationId == null || loaded.none { it.formattedId == selectedLocationId }) {
            selectedLocationId = loaded.firstOrNull()?.formattedId
        }
        configsById = store.getAllConfigs()
    }

    val selectedLocation = remember(locations, selectedLocationId) {
        locations.firstOrNull { it.formattedId == selectedLocationId } ?: locations.firstOrNull()
    }
    val selectedId = selectedLocation?.formattedId ?: Location.CURRENT_POSITION_ID
    val currentConfig = remember(configsById, selectedId) {
        configsById[selectedId] ?: LocationAlertConfig(locationId = selectedId)
    }

    fun updateConfig(transform: (LocationAlertConfig) -> LocationAlertConfig) {
        val updated = transform(currentConfig)
        store.saveConfig(updated)
        configsById = configsById + (updated.locationId to updated)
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
                        onClick = {}
                    )
                }
            }

            if (locations.isEmpty()) {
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
                val loc = selectedLocation!!
                val locationName = loc.getPlace(context)
                val forecastModelName = runner.resolveSourceDisplayName(loc.forecastSource)
                val aqiModelName = runner.resolveSourceDisplayName(loc.airQualitySource ?: loc.forecastSource)

                if (locations.size > 1) {
                    item(key = "personal_alerts_location_chips") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = dimensionResource(R.dimen.small_margin))
                        ) {
                            items(locations, key = { it.formattedId }) { itemLoc ->
                                val itemEnabled = configsById[itemLoc.formattedId]?.enabled == true
                                val isSelected = itemLoc.formattedId == loc.formattedId
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { selectedLocationId = itemLoc.formattedId },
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

                item(key = "personal_alerts_model_meta") {
                    Text(
                        text = stringResource(
                            R.string.personal_alerts_location_models,
                            forecastModelName,
                            aqiModelName
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = dimensionResource(R.dimen.small_margin),
                            vertical = dimensionResource(R.dimen.small_margin)
                        )
                    )
                }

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
                        checked = currentConfig.enabled,
                        withState = false,
                        enabled = hasNotificationPermission,
                        isFirst = true,
                        isLast = true,
                        onValueChanged = { enabled ->
                            updateConfig { it.copy(enabled = enabled) }
                        }
                    )
                }

                val controlsEnabled = hasNotificationPermission && currentConfig.enabled

                largeSeparatorItem()

                // --- RAIN SECTION ---
                sectionHeaderItem(R.string.personal_alerts_section_rain)
                switchPreferenceItem(R.string.personal_alerts_rain_enable) { titleId ->
                    SwitchPreferenceView(
                        titleId = titleId,
                        summaryOnId = R.string.settings_enabled,
                        summaryOffId = R.string.settings_disabled,
                        checked = currentConfig.rainEnabled,
                        withState = false,
                        enabled = controlsEnabled,
                        isFirst = true,
                        isLast = false,
                        onValueChanged = { checked ->
                            updateConfig { it.copy(rainEnabled = checked) }
                        }
                    )
                }
                smallSeparatorItem()
                item(key = "personal_alerts_rain_mode") {
                    val rainActive = controlsEnabled && currentConfig.rainEnabled
                    Material3ExpressiveCardListItem(
                        elevation = if (rainActive) defaultCardListItemElevation else 0.dp,
                        isFirst = false,
                        isLast = false
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (rainActive) 1f else 0.5f)
                                .padding(dimensionResource(R.dimen.normal_margin))
                        ) {
                            Text(
                                text = stringResource(R.string.personal_alerts_rain_mode_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = currentConfig.rainMatchMode == RainMatchMode.EITHER,
                                    enabled = rainActive,
                                    onClick = {
                                        updateConfig { it.copy(rainMatchMode = RainMatchMode.EITHER) }
                                    },
                                    label = {
                                        Text(stringResource(R.string.personal_alerts_rain_mode_either))
                                    }
                                )
                                FilterChip(
                                    selected = currentConfig.rainMatchMode == RainMatchMode.BOTH,
                                    enabled = rainActive,
                                    onClick = {
                                        updateConfig { it.copy(rainMatchMode = RainMatchMode.BOTH) }
                                    },
                                    label = {
                                        Text(stringResource(R.string.personal_alerts_rain_mode_both))
                                    }
                                )
                            }
                        }
                    }
                }
                smallSeparatorItem()
                item(key = "personal_alerts_rain_prob_slider") {
                    ThresholdSliderCard(
                        title = stringResource(R.string.personal_alerts_rain_prob_title),
                        valueText = stringResource(
                            R.string.personal_alerts_rain_prob_value,
                            currentConfig.rainProbThresholdPct
                        ),
                        value = currentConfig.rainProbThresholdPct.toFloat(),
                        valueRange = 10f..100f,
                        steps = 17,
                        enabled = controlsEnabled && currentConfig.rainEnabled,
                        isFirst = false,
                        isLast = false,
                        onValueChange = { raw ->
                            val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(10, 100)
                            if (snapped != currentConfig.rainProbThresholdPct) {
                                updateConfig { it.copy(rainProbThresholdPct = snapped) }
                            }
                        }
                    )
                }
                smallSeparatorItem()
                item(key = "personal_alerts_rain_intensity_slider") {
                    ThresholdSliderCard(
                        title = stringResource(R.string.personal_alerts_rain_intensity_title),
                        valueText = stringResource(
                            R.string.personal_alerts_rain_intensity_value,
                            currentConfig.rainIntensityThresholdMmH
                        ),
                        value = currentConfig.rainIntensityThresholdMmH.toFloat(),
                        valueRange = 0.5f..50.0f,
                        steps = 98,
                        enabled = controlsEnabled && currentConfig.rainEnabled,
                        isFirst = false,
                        isLast = true,
                        onValueChange = { raw ->
                            val snapped = ((raw * 2f).roundToInt() / 2.0).coerceIn(0.5, 50.0)
                            if (snapped != currentConfig.rainIntensityThresholdMmH) {
                                updateConfig { it.copy(rainIntensityThresholdMmH = snapped) }
                            }
                        }
                    )
                }
                sectionFooterItem(R.string.personal_alerts_section_rain)

                largeSeparatorItem()

                // --- UV SECTION ---
                sectionHeaderItem(R.string.personal_alerts_section_uv)
                switchPreferenceItem(R.string.personal_alerts_uv_enable) { titleId ->
                    SwitchPreferenceView(
                        titleId = titleId,
                        summaryOnId = R.string.settings_enabled,
                        summaryOffId = R.string.settings_disabled,
                        checked = currentConfig.uvEnabled,
                        withState = false,
                        enabled = controlsEnabled,
                        isFirst = true,
                        isLast = false,
                        onValueChanged = { checked ->
                            updateConfig { it.copy(uvEnabled = checked) }
                        }
                    )
                }
                smallSeparatorItem()
                item(key = "personal_alerts_uv_slider") {
                    ThresholdSliderCard(
                        title = stringResource(R.string.personal_alerts_uv_threshold_title),
                        valueText = stringResource(
                            R.string.personal_alerts_uv_threshold_value,
                            currentConfig.uvThreshold,
                            UsAqiCalculator.uvCategoryLabel(currentConfig.uvThreshold)
                        ),
                        value = currentConfig.uvThreshold.toFloat(),
                        valueRange = 1.0f..15.0f,
                        steps = 27,
                        enabled = controlsEnabled && currentConfig.uvEnabled,
                        isFirst = false,
                        isLast = true,
                        onValueChange = { raw ->
                            val snapped = ((raw * 2f).roundToInt() / 2.0).coerceIn(1.0, 15.0)
                            if (snapped != currentConfig.uvThreshold) {
                                updateConfig { it.copy(uvThreshold = snapped) }
                            }
                        }
                    )
                }
                sectionFooterItem(R.string.personal_alerts_section_uv)

                largeSeparatorItem()

                // --- AQI SECTION ---
                sectionHeaderItem(R.string.personal_alerts_section_aqi)
                switchPreferenceItem(R.string.personal_alerts_aqi_enable) { titleId ->
                    SwitchPreferenceView(
                        titleId = titleId,
                        summaryOnId = R.string.settings_enabled,
                        summaryOffId = R.string.settings_disabled,
                        checked = currentConfig.aqiEnabled,
                        withState = false,
                        enabled = controlsEnabled,
                        isFirst = true,
                        isLast = false,
                        onValueChanged = { checked ->
                            updateConfig { it.copy(aqiEnabled = checked) }
                        }
                    )
                }
                smallSeparatorItem()
                item(key = "personal_alerts_aqi_slider") {
                    ThresholdSliderCard(
                        title = stringResource(R.string.personal_alerts_aqi_threshold_title),
                        valueText = stringResource(
                            R.string.personal_alerts_aqi_threshold_value,
                            currentConfig.aqiThresholdUs,
                            UsAqiCalculator.usAqiCategoryLabel(currentConfig.aqiThresholdUs)
                        ),
                        value = currentConfig.aqiThresholdUs.toFloat(),
                        valueRange = 25f..300f,
                        steps = 54,
                        enabled = controlsEnabled && currentConfig.aqiEnabled,
                        isFirst = false,
                        isLast = false,
                        onValueChange = { raw ->
                            val snapped = ((raw / 5f).roundToInt() * 5).coerceIn(25, 300)
                            if (snapped != currentConfig.aqiThresholdUs) {
                                updateConfig { it.copy(aqiThresholdUs = snapped) }
                            }
                        }
                    )
                }
                smallSeparatorItem()
                switchPreferenceItem(R.string.personal_alerts_aqi_live_enable) { titleId ->
                    SwitchPreferenceView(
                        title = stringResource(titleId),
                        summary = { ctx, _ -> ctx.getString(R.string.personal_alerts_aqi_live_summary) },
                        checked = currentConfig.includeLiveNearbyAqi,
                        withState = false,
                        enabled = controlsEnabled && currentConfig.aqiEnabled,
                        isFirst = false,
                        isLast = true,
                        onValueChanged = { checked ->
                            updateConfig { it.copy(includeLiveNearbyAqi = checked) }
                        }
                    )
                }
                sectionFooterItem(R.string.personal_alerts_section_aqi)

                largeSeparatorItem()

                // --- DELIVERY & TEST SECTION ---
                sectionHeaderItem(R.string.personal_alerts_section_delivery)
                item(key = "personal_alerts_cooldown_slider") {
                    ThresholdSliderCard(
                        title = stringResource(R.string.personal_alerts_cooldown_title),
                        summary = stringResource(R.string.personal_alerts_cooldown_summary),
                        valueText = stringResource(
                            R.string.personal_alerts_cooldown_value,
                            currentConfig.cooldownHours
                        ),
                        value = currentConfig.cooldownHours.toFloat(),
                        valueRange = 1f..24f,
                        steps = 22,
                        enabled = controlsEnabled,
                        isFirst = true,
                        isLast = false,
                        onValueChange = { raw ->
                            val snapped = raw.roundToInt().coerceIn(1, 24)
                            if (snapped != currentConfig.cooldownHours) {
                                updateConfig { it.copy(cooldownHours = snapped) }
                            }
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
                        isLast = false,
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
                smallSeparatorItem()
                clickablePreferenceItem(R.string.personal_alerts_test_button_title) { titleId ->
                    PreferenceViewWithCard(
                        title = stringResource(titleId),
                        summary = stringResource(R.string.personal_alerts_test_button_summary, locationName),
                        iconId = R.drawable.ic_notifications,
                        isFirst = false,
                        isLast = true,
                        onClick = {
                            val sendSample = {
                                val posted = ThresholdAlertNotifier.sendTestNotification(
                                    context = context,
                                    location = loc,
                                    modelName = forecastModelName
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
                sectionFooterItem(R.string.personal_alerts_section_delivery)
            }

            bottomInsetItem()
        }
    }
}

@Composable
private fun ThresholdSliderCard(
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    summary: String? = null,
    onValueChange: (Float) -> Unit,
) {
    Material3ExpressiveCardListItem(
        elevation = if (enabled) defaultCardListItemElevation else 0.dp,
        isFirst = isFirst,
        isLast = isLast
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
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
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
            if (!summary.isNullOrEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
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
}
