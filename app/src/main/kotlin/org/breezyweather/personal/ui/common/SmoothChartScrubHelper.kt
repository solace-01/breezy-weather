package org.breezyweather.personal.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.breezyweather.common.extensions.toDate
import java.util.Date
import kotlin.math.abs

/**
 * Lightweight, stable scrub holder that stores only the snapped integer hour index.
 * Parent composables that invoke `CartesianChartHost` or `LazyColumn` should NEVER read
 * [activeIndex]; only tiny leaf readout composables should read it so dragging causes
 * 0 recompositions in charts and sibling cards.
 */
@Stable
class ChartScrubHolder {
    private val _activeIndex = mutableIntStateOf(NO_SELECTION)
    private val _activeIndexFlow = MutableStateFlow<Int?>(null)

    val activeIndex: Int
        get() = _activeIndex.intValue

    val activeIndexFlow: StateFlow<Int?> = _activeIndexFlow.asStateFlow()

    fun updateIndex(index: Int) {
        val normalized = if (index < 0) NO_SELECTION else index
        if (_activeIndex.intValue == normalized) return
        _activeIndex.intValue = normalized
        _activeIndexFlow.value = if (normalized == NO_SELECTION) null else normalized
    }

    /**
     * Resolves [rawX] against [timestamps] (O(1) exact map lookup or O(log N) binary search),
     * synchronizes [activeIndex] to the exact snapped slot, and returns that snapped index.
     * Used by BOTH marker visibility listeners and floating pill value formatters so the top
     * readout card and floating marker pill can never disagree on hour or value.
     */
    fun syncFromRawX(
        rawX: Long?,
        timestamps: List<Long>,
        indexByTimestamp: Map<Long, Int>? = null,
        toleranceMs: Long = Long.MAX_VALUE,
    ): Int {
        if (rawX == null || timestamps.isEmpty()) {
            clear()
            return NO_SELECTION
        }
        val resolvedIdx = indexByTimestamp?.get(rawX)
            ?: snapTimestampToIndex(
                timestamps = timestamps,
                targetX = rawX,
                toleranceMs = toleranceMs
            )
        updateIndex(resolvedIdx)
        return resolvedIdx
    }

    fun clear() {
        updateIndex(NO_SELECTION)
    }

    companion object {
        const val NO_SELECTION = -1
    }
}

/**
 * Pure-JVM binary search helper that snaps [targetX] to the nearest index in a sorted
 * [timestamps] list within [toleranceMs], or returns [ChartScrubHolder.NO_SELECTION].
 */
fun snapTimestampToIndex(
    timestamps: List<Long>,
    targetX: Long,
    toleranceMs: Long = Long.MAX_VALUE,
): Int {
    if (timestamps.isEmpty()) return ChartScrubHolder.NO_SELECTION
    var low = 0
    var high = timestamps.lastIndex
    while (low <= high) {
        val mid = (low + high) ushr 1
        val midVal = timestamps[mid]
        when {
            midVal < targetX -> low = mid + 1
            midVal > targetX -> high = mid - 1
            else -> return mid
        }
    }
    val rightIdx = low.coerceAtMost(timestamps.lastIndex)
    val leftIdx = (low - 1).coerceAtLeast(0)
    val leftDiff = abs(timestamps[leftIdx] - targetX)
    val rightDiff = abs(timestamps[rightIdx] - targetX)
    val bestIdx = if (leftDiff <= rightDiff) leftIdx else rightIdx
    val bestDiff = minOf(leftDiff, rightDiff)
    return if (bestDiff <= toleranceMs) bestIdx else ChartScrubHolder.NO_SELECTION
}

@Composable
fun rememberChartScrubHolder(vararg keys: Any?): ChartScrubHolder {
    return remember(*keys) { ChartScrubHolder() }
}

/**
 * Tiny leaf Composable that isolates [ChartScrubHolder.activeIndex] reads so parent screens,
 * `LazyColumn`, and `CartesianChartHost` have zero recompositions during finger dragging.
 */
@Composable
fun ScrubbedHeaderSlot(
    scrubHolder: ChartScrubHolder,
    content: @Composable (activeIndex: Int) -> Unit,
) {
    content(scrubHolder.activeIndex)
}

/**
 * Creates a stable [CartesianMarkerVisibilityListener] that maps pointer x-coordinates to an
 * integer index in [timestamps] and updates [scrubHolder] only when the snapped index changes.
 */
@Composable
fun rememberIndexedMarkerListener(
    timestamps: List<Long>,
    scrubHolder: ChartScrubHolder,
    toleranceMs: Long = Long.MAX_VALUE,
): CartesianMarkerVisibilityListener {
    val indexByTimestamp = remember(timestamps) {
        HashMap<Long, Int>(timestamps.size).apply {
            timestamps.forEachIndexed { index, ts ->
                putIfAbsent(ts, index)
            }
        }
    }
    val currentTimestamps by rememberUpdatedState(timestamps)
    val currentIndexMap by rememberUpdatedState(indexByTimestamp)

    return remember(scrubHolder, toleranceMs) {
        object : CartesianMarkerVisibilityListener {
            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val rawX = targets.firstOrNull()?.x?.toLong()
                if (rawX == null) {
                    scrubHolder.clear()
                    return
                }
                val exactIdx = currentIndexMap[rawX]
                val resolvedIdx = exactIdx ?: snapTimestampToIndex(
                    timestamps = currentTimestamps,
                    targetX = rawX,
                    toleranceMs = toleranceMs
                )
                scrubHolder.updateIndex(resolvedIdx)
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                onShown(marker, targets)
            }

            override fun onHidden(marker: CartesianMarker) {
                scrubHolder.clear()
            }
        }
    }
}

/**
 * Memoizes Vico axis/label formatting in a bounded [HashMap] so Canvas redraws during scrubbing
 * perform O(1) lookups with zero `DateFormat`/`MeasureFormat` allocations per frame.
 */
@Composable
fun rememberCachedCartesianValueFormatter(
    vararg keys: Any?,
    format: (Double) -> String,
): CartesianValueFormatter {
    val currentFormat by rememberUpdatedState(format)
    return remember(*keys) {
        val cache = HashMap<Double, String>(64)
        CartesianValueFormatter { _, value, _ ->
            if (!value.isFinite()) return@CartesianValueFormatter ""
            cache[value]?.let { return@CartesianValueFormatter it }
            if (cache.size >= 256) {
                cache.clear()
            }
            val formatted = currentFormat(value)
            cache[value] = formatted
            formatted
        }
    }
}

/**
 * Pure-JVM scrub deduplicator that ignores repeated pixel/touch callbacks within the same
 * snapped key (e.g., hourly timestamp) and only emits when the active key actually changes.
 */
class DeduplicatedScrubTracker<K>(
    private val onChanged: (K?) -> Unit,
) {
    private var hasEmitted = false
    private var lastKey: K? = null

    fun onScrub(newKey: K?) {
        if (!hasEmitted || newKey != lastKey) {
            hasEmitted = true
            lastKey = newKey
            onChanged(newKey)
        }
    }

    fun onHide(resetKey: K? = null) {
        if (hasEmitted && lastKey == resetKey) return
        hasEmitted = true
        lastKey = resetKey
        onChanged(resetKey)
    }
}

/**
 * Creates a stable [CartesianMarkerVisibilityListener] that deduplicates pixel-level scrub updates
 * by snapped timestamp and writes directly to [activeItemState] without recomposing the parent chart.
 */
@Composable
fun <V> rememberDeduplicatedMarkerListener(
    mappedValues: Map<Long, V>,
    activeItemState: MutableState<Pair<Date, V>?>,
    defaultOnHide: Pair<Date, V>? = null,
): CartesianMarkerVisibilityListener {
    val currentMap by rememberUpdatedState(mappedValues)
    val currentDefault by rememberUpdatedState(defaultOnHide)

    return remember(activeItemState) {
        object : CartesianMarkerVisibilityListener {
            private var lastTimestampMs: Long? = Long.MIN_VALUE

            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val ts = targets.firstOrNull()?.x?.toLong()
                if (ts == lastTimestampMs) return
                lastTimestampMs = ts
                activeItemState.value = ts?.let { key ->
                    currentMap[key]?.let { value -> Pair(key.toDate(), value) }
                }
            }

            override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                onShown(marker, targets)
            }

            override fun onHidden(marker: CartesianMarker) {
                if (lastTimestampMs == Long.MIN_VALUE) return
                lastTimestampMs = Long.MIN_VALUE
                activeItemState.value = currentDefault
            }
        }
    }
}
