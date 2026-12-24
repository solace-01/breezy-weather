package org.breezyweather.personal.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Lightweight, stable scrub holder that stores only the snapped integer hour index and/or exact
 * snapped epoch-hour key. Parent composables that invoke `CartesianChartHost` or `LazyColumn`
 * should NEVER read [activeIndex] or [activeEpochHour]; only tiny leaf readout composables should
 * read them so dragging causes 0 recompositions in charts and sibling cards.
 */
@Stable
class ChartScrubHolder {
    private val _activeIndex = mutableIntStateOf(NO_SELECTION)
    private val _activeIndexFlow = MutableStateFlow<Int?>(null)
    private val _activeEpochHour = mutableLongStateOf(NO_EPOCH_HOUR)

    val activeIndex: Int
        get() = _activeIndex.intValue

    val activeIndexFlow: StateFlow<Int?> = _activeIndexFlow.asStateFlow()

    val activeEpochHour: Long
        get() = _activeEpochHour.longValue

    val hasEpochHourSelection: Boolean
        get() = _activeEpochHour.longValue != NO_EPOCH_HOUR

    fun updateIndex(index: Int) {
        val normalized = if (index < 0) NO_SELECTION else index
        if (_activeIndex.intValue == normalized) return
        _activeIndex.intValue = normalized
        _activeIndexFlow.value = if (normalized == NO_SELECTION) null else normalized
    }

    fun updateEpochHour(epochHour: Long) {
        if (_activeEpochHour.longValue == epochHour) return
        _activeEpochHour.longValue = epochHour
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

    /**
     * Resolves [rawEpochMs] strictly by snapped location-timezone `epochHour` against
     * [sortedEpochHours] (O(1) exact lookup when present, otherwise O(log N) binary search),
     * updates [activeEpochHour], and returns the exact snapped `epochHour` (or [NO_EPOCH_HOUR]).
     */
    fun syncFromEpochMs(
        rawEpochMs: Long?,
        sortedEpochHours: List<Long>,
        availableEpochHours: Set<Long>? = null,
        timeZone: TimeZone = UTC_TIME_ZONE,
        toleranceHours: Long = Long.MAX_VALUE,
    ): Long {
        if (rawEpochMs == null || sortedEpochHours.isEmpty()) {
            clear()
            return NO_EPOCH_HOUR
        }
        val targetEpochHour = epochMsToSnappedEpochHour(rawEpochMs, timeZone)
        val resolved = if (availableEpochHours != null && targetEpochHour in availableEpochHours) {
            targetEpochHour
        } else {
            snapEpochHour(
                sortedEpochHours = sortedEpochHours,
                targetEpochHour = targetEpochHour,
                toleranceHours = toleranceHours
            )
        }
        updateEpochHour(resolved)
        return resolved
    }

    fun clear() {
        updateIndex(NO_SELECTION)
        updateEpochHour(NO_EPOCH_HOUR)
    }

    companion object {
        const val NO_SELECTION = -1
        const val NO_EPOCH_HOUR = Long.MIN_VALUE
        private val UTC_TIME_ZONE: TimeZone = TimeZone.getTimeZone("UTC")
    }
}

private const val SCRUB_HOUR_MS = 3_600_000L
private const val SCRUB_HALF_HOUR_MS = 1_800_000L

/**
 * Snaps an epoch millisecond timestamp to the nearest whole hour boundary in [timeZone] and
 * returns a globally unique, monotonic `epochHour` key (safe across positive/negative UTC offsets,
 * half-hour timezones, and DST transitions).
 */
fun epochMsToSnappedEpochHour(
    timestampEpochMs: Long,
    timeZone: TimeZone = TimeZone.getTimeZone("UTC"),
): Long {
    val offsetMs = timeZone.getOffset(timestampEpochMs).toLong()
    val localMs = timestampEpochMs + offsetMs
    val snappedLocalMs = Math.floorDiv(localMs + SCRUB_HALF_HOUR_MS, SCRUB_HOUR_MS) * SCRUB_HOUR_MS
    val snappedEpochMs = snappedLocalMs - offsetMs
    return Math.floorDiv(snappedEpochMs, SCRUB_HOUR_MS)
}

/**
 * Pure-JVM binary search helper that snaps [targetEpochHour] to the nearest available `epochHour`
 * in a sorted [sortedEpochHours] list within [toleranceHours], or returns [ChartScrubHolder.NO_EPOCH_HOUR].
 */
fun snapEpochHour(
    sortedEpochHours: List<Long>,
    targetEpochHour: Long,
    toleranceHours: Long = Long.MAX_VALUE,
): Long {
    if (sortedEpochHours.isEmpty()) return ChartScrubHolder.NO_EPOCH_HOUR
    var low = 0
    var high = sortedEpochHours.lastIndex
    while (low <= high) {
        val mid = (low + high) ushr 1
        val midVal = sortedEpochHours[mid]
        when {
            midVal < targetEpochHour -> low = mid + 1
            midVal > targetEpochHour -> high = mid - 1
            else -> return midVal
        }
    }
    val rightIdx = low.coerceAtMost(sortedEpochHours.lastIndex)
    val leftIdx = (low - 1).coerceAtLeast(0)
    val leftVal = sortedEpochHours[leftIdx]
    val rightVal = sortedEpochHours[rightIdx]
    val leftDiff = abs(leftVal - targetEpochHour)
    val rightDiff = abs(rightVal - targetEpochHour)
    val bestVal = if (leftDiff <= rightDiff) leftVal else rightVal
    val bestDiff = minOf(leftDiff, rightDiff)
    return if (bestDiff <= toleranceHours) bestVal else ChartScrubHolder.NO_EPOCH_HOUR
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
 * Creates a stable [CartesianMarkerVisibilityListener] that maps pointer x-coordinates strictly
 * by exact snapped location-timezone `epochHour` and updates [scrubHolder] without capturing
 * stale day series across recompositions or pager swipes.
 */
@Composable
fun rememberEpochHourMarkerListener(
    sortedEpochHours: List<Long>,
    availableEpochHours: Set<Long>,
    timeZone: TimeZone,
    scrubHolder: ChartScrubHolder,
    toleranceHours: Long = Long.MAX_VALUE,
): CartesianMarkerVisibilityListener {
    val currentEpochHours by rememberUpdatedState(sortedEpochHours)
    val currentAvailableSet by rememberUpdatedState(availableEpochHours)
    val currentTimeZone by rememberUpdatedState(timeZone)

    return remember(scrubHolder, toleranceHours) {
        object : CartesianMarkerVisibilityListener {
            override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) {
                val rawX = targets.firstOrNull()?.x?.takeIf { it.isFinite() }?.roundToLong()
                if (rawX == null) {
                    scrubHolder.clear()
                    return
                }
                scrubHolder.syncFromEpochMs(
                    rawEpochMs = rawX,
                    sortedEpochHours = currentEpochHours,
                    availableEpochHours = currentAvailableSet,
                    timeZone = currentTimeZone,
                    toleranceHours = toleranceHours
                )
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
