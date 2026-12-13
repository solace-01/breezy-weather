package org.breezyweather.personal.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import org.breezyweather.common.extensions.toDate
import java.util.Date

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
