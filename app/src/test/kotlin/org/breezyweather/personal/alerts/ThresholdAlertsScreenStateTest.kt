package org.breezyweather.personal.alerts

import android.content.Context
import android.content.SharedPreferences
import breezyweather.domain.location.model.Location
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.breezyweather.ui.settings.compose.SettingsScreenRouter
import org.junit.jupiter.api.Test

class ThresholdAlertsScreenStateTest {

    @Test
    fun `initial state with default preferences and zero saved locations loads cleanly`() {
        val initial = ThresholdAlertsUiState()
        initial.selectedLocation.shouldBeNull()
        initial.selectedLocationKey shouldBe Location.CURRENT_POSITION_ID
        initial.currentConfig shouldBe LocationAlertConfig(locationId = Location.CURRENT_POSITION_ID)

        val afterEmptyLoad = reduceLocationsLoaded(
            current = initial,
            loadedLocations = emptyList(),
            loadedConfigs = emptyMap()
        )
        afterEmptyLoad.isLoaded shouldBe true
        afterEmptyLoad.selectedLocation.shouldBeNull()
        afterEmptyLoad.currentConfig.enabled shouldBe false
    }

    @Test
    fun `transition from empty to populated locations resolves selectedLocation safely and supports switching`() {
        val loc1 = Location(cityId = "1", city = "Sto. Tomas", latitude = 14.11, longitude = 121.14)
        val loc2 = Location(cityId = "2", city = "Manila", latitude = 14.59, longitude = 120.98)

        val loaded = reduceLocationsLoaded(
            current = ThresholdAlertsUiState(),
            loadedLocations = listOf(loc1, loc2, loc1),
            loadedConfigs = mapOf(
                loc2.formattedId to LocationAlertConfig(
                    locationId = loc2.formattedId,
                    enabled = true,
                    aqiThresholdUs = 120
                )
            )
        )

        loaded.locations shouldHaveSize 2
        loaded.selectedLocation.shouldNotBeNull().formattedId shouldBe loc1.formattedId
        loaded.currentConfig.enabled shouldBe false

        val switched = reduceSelectLocation(loaded, loc2.formattedId)
        switched.selectedLocation.shouldNotBeNull().formattedId shouldBe loc2.formattedId
        switched.currentConfig.enabled shouldBe true
        switched.currentConfig.aqiThresholdUs shouldBe 120

        val updated = reduceConfigUpdated(
            switched,
            switched.currentConfig.copy(uvThreshold = 9.5)
        )
        updated.currentConfig.uvThreshold shouldBe 9.5
    }

    @Test
    fun `ThresholdAlertStore handles corrupt SharedPreferences types without crashing`() {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getString(any(), any()) } throws ClassCastException("legacy non-string value")
        val context = mockk<Context>(relaxed = true)
        every { context.getSharedPreferences(ThresholdAlertStore.PREFS_NAME, Context.MODE_PRIVATE) } returns prefs

        val store = ThresholdAlertStore(prefs)
        store.getAllConfigs() shouldBe emptyMap()
        store.getConfig("loc1") shouldBe LocationAlertConfig(locationId = "loc1")
        store.getCooldownRecord("loc1", ThresholdMetricType.RAIN).shouldBeNull()
        ThresholdAlertStore.getEnabledCount(context) shouldBe 0
    }

    @Test
    fun `ThresholdAlertStore handles corrupt lastCheckStatus prefs safely`() {
        val prefs = mockk<SharedPreferences>(relaxed = true)
        every { prefs.getLong(any(), any()) } throws ClassCastException("legacy non-long")
        every { prefs.getString(any(), any()) } throws ClassCastException("legacy non-string")

        val store = ThresholdAlertStore(prefs)
        store.getLastCheckStatus() shouldBe AlertCheckStatus(lastCheckedEpochMs = 0L, lastSummary = "")
    }

    @Test
    fun `SettingsScreenRouter ThresholdAlerts route is unique and non-blank`() {
        val routes = listOf(
            SettingsScreenRouter.Root.route,
            SettingsScreenRouter.BackgroundUpdates.route,
            SettingsScreenRouter.Location.route,
            SettingsScreenRouter.WeatherProviders.route,
            SettingsScreenRouter.Appearance.route,
            SettingsScreenRouter.MainScreen.route,
            SettingsScreenRouter.Notifications.route,
            SettingsScreenRouter.ThresholdAlerts.route,
            SettingsScreenRouter.Unit.route,
            SettingsScreenRouter.Widgets.route,
            SettingsScreenRouter.Debug.route
        )
        SettingsScreenRouter.ThresholdAlerts.route.isNotBlank() shouldBe true
        routes.distinct() shouldHaveSize routes.size
    }
}
