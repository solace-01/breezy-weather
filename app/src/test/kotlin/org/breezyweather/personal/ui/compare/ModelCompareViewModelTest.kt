package org.breezyweather.personal.ui.compare

import androidx.lifecycle.SavedStateHandle
import breezyweather.data.location.LocationRepository
import breezyweather.domain.location.model.Location
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.breezyweather.R
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class ModelCompareViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun sampleLocation() = Location(
        cityId = "sto_tomas",
        city = "Sto. Tomas",
        latitude = 14.11,
        longitude = 121.14,
        timeZone = TimeZone.getTimeZone("Asia/Manila"),
        countryCode = "PH",
        forecastSource = "openmeteo"
    )

    private fun sampleOptions() = listOf(
        CompareModelOption("openmeteo", "openmeteo", "Open-Meteo", isConfigured = true, supportsForecast = true, supportsAirQuality = true),
        CompareModelOption("ecmwf_aifs_personal", "ecmwf_aifs_personal", "ECMWF AIFS AI", isConfigured = true, supportsForecast = true, supportsAirQuality = false),
        CompareModelOption("panahon_atmo", "panahon_atmo", "PAGASA PANaHON", isConfigured = true, supportsForecast = true, supportsAirQuality = false),
        CompareModelOption("metno", "metno", "MET Norway", isConfigured = true, supportsForecast = true, supportsAirQuality = false),
        CompareModelOption("google_weather_personal", "google_weather_personal", "Google Weather", isConfigured = true, supportsForecast = true, supportsAirQuality = false)
    )

    @Test
    fun `handles loading, partial model failures, and empty forecast data without throwing`() = runTest(testDispatcher) {
        val loc = sampleLocation()
        val options = sampleOptions()
        val locationRepo = mockk<LocationRepository>()
        val compareRepo = mockk<ModelCompareRepository>()

        coEvery { locationRepo.getLocation(loc.formattedId, withParameters = true) } returns loc
        every { compareRepo.getAvailableModels(loc) } returns options
        every { compareRepo.pickDefaultSelection(loc, options) } returns listOf("openmeteo", "ecmwf_aifs_personal")
        coEvery { compareRepo.fetchModel(loc, options[0], false) } returns ModelFetchStatus.Loaded(
            CachedModelForecast(
                compareId = "openmeteo",
                fetchedAtEpochMs = 1_000L,
                points = emptyList()
            ),
            fromCache = false
        )
        coEvery { compareRepo.fetchModel(loc, options[1], false) } throws RuntimeException("Simulated network error")

        val vm = ModelCompareViewModel(
            locationRepository = locationRepo,
            repository = compareRepo,
            savedStateHandle = SavedStateHandle(mapOf(ModelCompareActivity.KEY_FORMATTED_LOCATION_ID to loc.formattedId))
        )

        // Initially loading before coroutine runs
        vm.uiState.value.isLoadingLocation shouldBe true

        advanceUntilIdle()

        val state = vm.uiState.value
        state.isLoadingLocation shouldBe false
        state.locationErrorRes.shouldBeNull()
        state.location.shouldNotBeNull()
        state.selectedModelIds shouldContainExactly listOf("openmeteo", "ecmwf_aifs_personal")
        state.modelStatuses["openmeteo"].shouldBeInstanceOf<ModelFetchStatus.Loaded>()
        state.modelStatuses["ecmwf_aifs_personal"].shouldBeInstanceOf<ModelFetchStatus.Error>()
    }

    @Test
    fun `handles missing location safely with no-location error state`() = runTest(testDispatcher) {
        val locationRepo = mockk<LocationRepository>()
        val compareRepo = mockk<ModelCompareRepository>()

        coEvery { locationRepo.getFirstLocation(withParameters = true) } returns null

        val vm = ModelCompareViewModel(
            locationRepository = locationRepo,
            repository = compareRepo,
            savedStateHandle = SavedStateHandle()
        )

        advanceUntilIdle()

        val state = vm.uiState.value
        state.isLoadingLocation shouldBe false
        state.location.shouldBeNull()
        state.locationErrorRes shouldBe R.string.personal_compare_no_location
        state.selectedModelIds shouldHaveSize 0
    }

    @Test
    fun `handles location repository exception safely and supports retry`() = runTest(testDispatcher) {
        val loc = sampleLocation()
        val options = sampleOptions()
        val locationRepo = mockk<LocationRepository>()
        val compareRepo = mockk<ModelCompareRepository>()

        coEvery { locationRepo.getFirstLocation(withParameters = true) } throws IllegalStateException("DB failed") andThen loc
        every { compareRepo.getAvailableModels(loc) } returns options
        every { compareRepo.pickDefaultSelection(loc, options) } returns listOf("openmeteo", "panahon_atmo")
        coEvery { compareRepo.fetchModel(loc, any(), any()) } returns ModelFetchStatus.Error("Offline")

        val vm = ModelCompareViewModel(
            locationRepository = locationRepo,
            repository = compareRepo,
            savedStateHandle = SavedStateHandle()
        )

        advanceUntilIdle()
        vm.uiState.value.isLoadingLocation shouldBe false
        vm.uiState.value.locationErrorRes shouldBe R.string.personal_compare_error_location

        vm.retryLoadLocation()
        advanceUntilIdle()
        vm.uiState.value.isLoadingLocation shouldBe false
        vm.uiState.value.locationErrorRes.shouldBeNull()
        vm.uiState.value.location.shouldNotBeNull()
    }

    @Test
    fun `enforces max 4 models banner and supports toggling and refreshing`() = runTest(testDispatcher) {
        val loc = sampleLocation()
        val options = sampleOptions()
        val locationRepo = mockk<LocationRepository>()
        val compareRepo = mockk<ModelCompareRepository>()

        coEvery { locationRepo.getFirstLocation(withParameters = true) } returns loc
        every { compareRepo.getAvailableModels(loc) } returns options
        every { compareRepo.pickDefaultSelection(loc, options) } returns listOf("openmeteo", "ecmwf_aifs_personal")
        coEvery { compareRepo.fetchModel(loc, any(), any()) } returns ModelFetchStatus.Loaded(
            CachedModelForecast("id", 1_000L, listOf(RawModelHourlyPoint(1_000L, temperatureC = 28.0))),
            fromCache = false
        )

        val vm = ModelCompareViewModel(
            locationRepository = locationRepo,
            repository = compareRepo,
            savedStateHandle = SavedStateHandle()
        )
        advanceUntilIdle()

        vm.toggleModel("panahon_atmo")
        vm.toggleModel("metno")
        advanceUntilIdle()
        vm.uiState.value.selectedModelIds shouldHaveSize 4
        vm.uiState.value.bannerMessageRes.shouldBeNull()

        // 5th selection triggers banner without crashing
        vm.toggleModel("google_weather_personal")
        vm.uiState.value.selectedModelIds shouldHaveSize 4
        vm.uiState.value.bannerMessageRes shouldBe R.string.personal_compare_limit_max

        vm.clearBanner()
        vm.uiState.value.bannerMessageRes.shouldBeNull()

        vm.setHorizon(CompareHorizon.HOURS_48)
        vm.setMetric(CompareMetric.TEMPERATURE)
        vm.setPrecipSubMode(PrecipSubMode.PROBABILITY_PCT)
        vm.refreshAll()
        advanceUntilIdle()
        vm.uiState.value.selectedHorizon shouldBe CompareHorizon.HOURS_48
        vm.uiState.value.selectedMetric shouldBe CompareMetric.TEMPERATURE
    }
}
