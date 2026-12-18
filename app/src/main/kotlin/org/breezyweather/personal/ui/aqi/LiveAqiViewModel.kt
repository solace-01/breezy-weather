package org.breezyweather.personal.ui.aqi

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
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
import org.breezyweather.personal.aqi.LiveAqiRepository
import org.breezyweather.personal.aqi.LiveAqiSnapshot
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@Immutable
data class LiveAqiLocationState(
    val isLoading: Boolean = true,
    val hasError: Boolean = false,
    val snapshot: LiveAqiSnapshot? = null,
    val loadedProviderBadges: ImmutableList<String> = persistentListOf(),
)

/**
 * Memoizes nearby live AQI station lookups strictly by `location.formattedId` on [Dispatchers.IO]
 * so chart scrubbing, pollutant tab switching, and LazyColumn item recycling never re-trigger
 * network calls, disk cache reads, or Haversine sorting.
 */
@HiltViewModel
class LiveAqiViewModel internal constructor(
    private val repository: LiveAqiRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    @Inject
    constructor(repository: LiveAqiRepository) : this(repository, Dispatchers.IO)

    private val _states = MutableStateFlow<Map<String, LiveAqiLocationState>>(emptyMap())
    val states: StateFlow<Map<String, LiveAqiLocationState>> = _states.asStateFlow()

    private val loadedOrActiveKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun ensureLoaded(
        formattedId: String,
        latitude: Double,
        longitude: Double,
    ) {
        if (!loadedOrActiveKeys.add(formattedId)) return
        launchFetch(
            formattedId = formattedId,
            latitude = latitude,
            longitude = longitude,
            forceRefresh = false
        )
    }

    fun refresh(
        formattedId: String,
        latitude: Double,
        longitude: Double,
    ) {
        loadedOrActiveKeys.add(formattedId)
        activeJobs.remove(formattedId)?.cancel()
        launchFetch(
            formattedId = formattedId,
            latitude = latitude,
            longitude = longitude,
            forceRefresh = true
        )
    }

    fun stateFlowFor(formattedId: String): Flow<LiveAqiLocationState> {
        return states
            .map { it[formattedId] ?: LiveAqiLocationState() }
            .distinctUntilChanged()
    }

    fun providerBadgesFlowFor(formattedId: String): Flow<ImmutableList<String>> {
        return states
            .map { it[formattedId]?.loadedProviderBadges ?: persistentListOf() }
            .distinctUntilChanged()
    }

    private fun launchFetch(
        formattedId: String,
        latitude: Double,
        longitude: Double,
        forceRefresh: Boolean,
    ) {
        loadedOrActiveKeys.add(formattedId)
        _states.update { current ->
            val existing = current[formattedId]
            current + (
                formattedId to (
                    existing?.copy(isLoading = true, hasError = false)
                        ?: LiveAqiLocationState(isLoading = true, hasError = false)
                    )
                )
        }

        lateinit var job: Job
        job = viewModelScope.launch(ioDispatcher, start = CoroutineStart.LAZY) {
            try {
                val snapshot = repository.getLiveAqi(
                    latitude = latitude,
                    longitude = longitude,
                    forceRefresh = forceRefresh
                )
                val badges = snapshot.stations
                    .asSequence()
                    .map { it.provider.shortBadge }
                    .distinct()
                    .toImmutableList()

                _states.update { current ->
                    current + (
                        formattedId to LiveAqiLocationState(
                            isLoading = false,
                            hasError = false,
                            snapshot = snapshot,
                            loadedProviderBadges = badges
                        )
                        )
                }
            } catch (e: CancellationException) {
                if (activeJobs[formattedId] === job && _states.value[formattedId]?.snapshot == null) {
                    loadedOrActiveKeys.remove(formattedId)
                }
                throw e
            } catch (_: Throwable) {
                var hasExistingSnapshot = false
                _states.update { current ->
                    val existing = current[formattedId]
                    hasExistingSnapshot = existing?.snapshot != null
                    current + (
                        formattedId to (
                            existing?.copy(isLoading = false, hasError = true)
                                ?: LiveAqiLocationState(isLoading = false, hasError = true)
                            )
                        )
                }
                if (!hasExistingSnapshot && activeJobs[formattedId] === job) {
                    loadedOrActiveKeys.remove(formattedId)
                }
            } finally {
                activeJobs.remove(formattedId, job)
            }
        }
        activeJobs[formattedId] = job
        job.start()
    }
}
