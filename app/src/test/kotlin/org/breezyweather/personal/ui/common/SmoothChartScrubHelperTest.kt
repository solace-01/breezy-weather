package org.breezyweather.personal.ui.common

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SmoothChartScrubHelperTest {

    @Test
    fun `deduplicated scrub tracker emits once per snapped hour across repeated pixel updates`() {
        val emitted = mutableListOf<Long?>()
        val tracker = DeduplicatedScrubTracker<Long> { emitted += it }

        // 25 pixel drag events snapped to hour 1000L -> only 1 emission
        repeat(25) {
            tracker.onScrub(1000L)
        }
        // Dragging into hour 2000L -> emits once for 2000L
        repeat(15) {
            tracker.onScrub(2000L)
        }
        // Lifting finger -> resets once to null
        tracker.onHide()
        tracker.onHide()

        emitted.shouldContainExactly(1000L, 2000L, null)
        emitted.size shouldBe 3
    }
}
