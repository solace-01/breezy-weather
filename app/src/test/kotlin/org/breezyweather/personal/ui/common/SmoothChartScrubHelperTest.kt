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

    @Test
    fun `ChartScrubHolder deduplicates repeated index updates and clears cleanly`() {
        val holder = ChartScrubHolder()
        holder.activeIndex shouldBe ChartScrubHolder.NO_SELECTION
        holder.activeIndexFlow.value shouldBe null

        holder.updateIndex(3)
        holder.activeIndex shouldBe 3
        holder.activeIndexFlow.value shouldBe 3

        // Repeated updates to same index are no-ops
        holder.updateIndex(3)
        holder.activeIndex shouldBe 3

        // Negative values normalize to NO_SELECTION
        holder.updateIndex(-5)
        holder.activeIndex shouldBe ChartScrubHolder.NO_SELECTION
        holder.activeIndexFlow.value shouldBe null

        holder.updateIndex(7)
        holder.clear()
        holder.activeIndex shouldBe ChartScrubHolder.NO_SELECTION
        holder.activeIndexFlow.value shouldBe null
    }

    @Test
    fun `snapTimestampToIndex performs O(log n) nearest snap with tolerance`() {
        val timestamps = listOf(1000L, 2000L, 3000L, 4000L)

        snapTimestampToIndex(timestamps, 1000L) shouldBe 0
        snapTimestampToIndex(timestamps, 2400L) shouldBe 1
        snapTimestampToIndex(timestamps, 2600L) shouldBe 2
        snapTimestampToIndex(timestamps, 500L, toleranceMs = 600L) shouldBe 0
        snapTimestampToIndex(timestamps, 500L, toleranceMs = 400L) shouldBe ChartScrubHolder.NO_SELECTION
        snapTimestampToIndex(emptyList(), 1000L) shouldBe ChartScrubHolder.NO_SELECTION
    }
}
