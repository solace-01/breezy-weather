package org.breezyweather.personal.ui.compare

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import breezyweather.data.location.LocationRepository
import breezyweather.domain.location.model.Location
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.breezyweather.R
import javax.inject.Inject

data class ModelCompareUiState(
    val isLoadingLocation: Boolean = true,
    @StringRes val locationErrorRes: Int? = null,
    val location: Location? = null,
    val availableModels: List<CompareModelOption> = emptyList(),
    val selectedModelIds: List<String> = emptyList(),
    val modelStatuses: Map<String, ModelFetchStatus> = emptyMap(),
    val selectedHorizon: CompareHorizon = CompareHorizon.HOURS_24,
    val selectedMetric: CompareMetric = CompareMetric.PRECIPITATION,
    val precipSubMode: PrecipSubMode = PrecipSubMode.AMOUNT_MM,
    @StringRes val bannerMessageRes: Int? = null,
    val windowAnchorEpochMs: Long = System.currentTimeMillis(),
)

@HiltViewModel
class ModelCompareViewModel @Inject constructor(
    private val locationRepository: LocationRepository,
    private val repository: ModelCompareRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val formattedId: String? = savedStateHandle.get<String>(ModelCompareActivity.KEY_FORMATTED_LOCATION_ID)
    private val activeJobs = mutableMapOf<String, Job>()

    private val _uiState = MutableStateFlow(ModelCompareUiState())
    val uiState: StateFlow<ModelCompareUiState> = _uiState.asStateFlow()

    init {
        loadInitialLocation()
    }

    fun retryLoadLocation() {
        loadInitialLocation()
    }

    private fun loadInitialLocation() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingLocation = true, locationErrorRes = null) }
            try {
                val location = if (!formattedId.isNullOrEmpty()) {
                    locationRepository.getLocation(formattedId, withParameters = true)
                } else {
                    null
                } ?: locationRepository.getFirstLocation(withParameters = true)

                if (location == null) {
                    _uiState.value = ModelCompareUiState(
                        isLoadingLocation = false,
                        locationErrorRes = R.string.personal_compare_no_location
                    )
                    return@launch
                }

                val available = repository.getAvailableModels(location)
                val defaults = repository.pickDefaultSelection(location, available)

                _uiState.value = ModelCompareUiState(
                    isLoadingLocation = false,
                    locationErrorRes = null,
                    location = location,
                    availableModels = available,
                    selectedModelIds = defaults,
                    windowAnchorEpochMs = System.currentTimeMillis()
                )

                defaults.forEach { compareId ->
                    fetchModelAsync(compareId, forceRefresh = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _uiState.value = ModelCompareUiState(
                    isLoadingLocation = false,
                    locationErrorRes = R.string.personal_compare_error_location
                )
            }
        }
    }

    fun toggleModel(compareId: String) {
        val current = _uiState.value
        if (compareId in current.selectedModelIds) {
            activeJobs.remove(compareId)?.cancel()
            _uiState.update { state ->
                state.copy(
                    selectedModelIds = state.selectedModelIds.filterNot { it == compareId },
                    bannerMessageRes = null
                )
            }
            return
        }

        if (current.selectedModelIds.size >= MAX_SELECTED_MODELS) {
            _uiState.update { it.copy(bannerMessageRes = R.string.personal_compare_limit_max) }
            return
        }

        _uiState.update { state ->
            state.copy(
                selectedModelIds = state.selectedModelIds + compareId,
                bannerMessageRes = null
            )
        }
        fetchModelAsync(compareId, forceRefresh = false)
    }

    fun refreshAll() {
        if (_uiState.value.location == null) {
            retryLoadLocation()
            return
        }
        val selected = _uiState.value.selectedModelIds
        _uiState.update { it.copy(windowAnchorEpochMs = System.currentTimeMillis(), bannerMessageRes = null) }
        selected.forEach { compareId ->
            fetchModelAsync(compareId, forceRefresh = true)
        }
    }

    fun retryModel(compareId: String) {
        fetchModelAsync(compareId, forceRefresh = true)
    }

    fun setHorizon(horizon: CompareHorizon) {
        _uiState.update { it.copy(selectedHorizon = horizon) }
    }

    fun setMetric(metric: CompareMetric) {
        _uiState.update { it.copy(selectedMetric = metric) }
    }

    fun setPrecipSubMode(mode: PrecipSubMode) {
        _uiState.update { it.copy(precipSubMode = mode) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessageRes = null) }
    }

    private fun fetchModelAsync(
        compareId: String,
        forceRefresh: Boolean,
    ) {
        val state = _uiState.value
        val location = state.location ?: return
        val option = state.availableModels.firstOrNull { it.compareId == compareId } ?: return

        activeJobs.remove(compareId)?.cancel()
        _uiState.update { current ->
            current.copy(
                modelStatuses = current.modelStatuses + (compareId to ModelFetchStatus.Loading)
            )
        }

        val job = viewModelScope.launch {
            val result = try {
                repository.fetchModel(
                    location = location,
                    option = option,
                    forceRefresh = forceRefresh
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                ModelFetchStatus.Error(
                    t.localizedMessage?.takeIf { it.isNotBlank() } ?: "Failed to load"
                )
            }
            _uiState.update { current ->
                current.copy(
                    modelStatuses = current.modelStatuses + (compareId to result)
                )
            }
        }
        activeJobs[compareId] = job
    }

    companion object {
        const val MIN_SELECTED_MODELS = 2
        const val MAX_SELECTED_MODELS = 4
    }
}
