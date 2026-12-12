package org.breezyweather.personal.ui.uncertainty

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.breezyweather.personal.ensemble.EnsembleCacheStore
import org.breezyweather.personal.ensemble.EnsembleForecastCacheEntry
import org.breezyweather.personal.ensemble.EnsembleSpreadRepository
import java.util.TimeZone
import javax.inject.Inject

@Immutable
sealed interface EnsembleLoadState {
    data object Idle : EnsembleLoadState
    data object Loading : EnsembleLoadState
    data class Ready(val entry: EnsembleForecastCacheEntry) : EnsembleLoadState
    data class Error(val message: String?) : EnsembleLoadState
}

@HiltViewModel
class EnsembleSpreadViewModel internal constructor(
    private val repository: EnsembleSpreadRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

    @Inject
    constructor(repository: EnsembleSpreadRepository) : this(
        repository = repository,
        ioDispatcher = Dispatchers.IO,
        nowProvider = { System.currentTimeMillis() }
    )

    private val _isSpreadEnabled = MutableStateFlow(repository.isSpreadEnabled())
    val isSpreadEnabled: StateFlow<Boolean> = _isSpreadEnabled.asStateFlow()

    private val _loadStates = MutableStateFlow<Map<String, EnsembleLoadState>>(emptyMap())
    private val activeJobs = mutableMapOf<String, Job>()

    fun toggleSpread() {
        val next = !_isSpreadEnabled.value
        _isSpreadEnabled.value = next
        repository.setSpreadEnabled(next)
    }

    fun setSpreadEnabled(enabled: Boolean) {
        if (_isSpreadEnabled.value == enabled) return
        _isSpreadEnabled.value = enabled
        repository.setSpreadEnabled(enabled)
    }

    fun stateKey(formattedId: String, isNativeEnsemble: Boolean): String {
        return "$formattedId|${if (isNativeEnsemble) "native" else "overlay"}"
    }

    fun stateFlowFor(key: String): Flow<EnsembleLoadState> {
        return _loadStates
            .map { it[key] ?: EnsembleLoadState.Idle }
            .distinctUntilChanged()
    }

    fun ensureLoaded(
        formattedId: String,
        latitude: Double,
        longitude: Double,
        timeZone: TimeZone,
        isNativeEnsemble: Boolean,
        requiredMetric: SpreadMetric,
        forceRefresh: Boolean = false,
    ) {
        if (!_isSpreadEnabled.value) return
        val key = stateKey(formattedId, isNativeEnsemble)
        val current = _loadStates.value[key]

        if (!forceRefresh) {
            if (current is EnsembleLoadState.Loading) return
            if (current is EnsembleLoadState.Ready) {
                val isFresh = nowProvider() - current.entry.fetchedAtEpochMs in
                    0L..EnsembleCacheStore.OVERLAY_CACHE_TTL_MS
                if (isFresh && EnsembleSpreadExtractor.hasMetricData(current.entry, requiredMetric)) {
                    return
                }
            }
        }

        activeJobs.remove(key)?.cancel()
        _loadStates.update { it + (key to EnsembleLoadState.Loading) }

        val job = viewModelScope.launch(ioDispatcher) {
            try {
                val entry = repository.getOrFetchSpread(
                    latitude = latitude,
                    longitude = longitude,
                    timeZone = timeZone,
                    isNativeEnsemble = isNativeEnsemble,
                    requiredMetric = requiredMetric,
                    forceRefresh = forceRefresh
                )
                _loadStates.update { it + (key to EnsembleLoadState.Ready(entry)) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _loadStates.update { it + (key to EnsembleLoadState.Error(t.message)) }
            }
        }
        activeJobs[key] = job
    }
}
