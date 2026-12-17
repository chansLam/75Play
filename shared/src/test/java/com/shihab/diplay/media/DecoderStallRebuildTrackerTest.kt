package com.shihab.diplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecoderStallRebuildTrackerTest {
    @Test
    fun firstTwoStallsDoNotForceThirdDoes() {
        val tracker = DecoderStallRebuildTracker()
        assertFalse(tracker.onStall())
        assertFalse(tracker.onStall())
        assertTrue(tracker.onStall())
    }

    @Test
    fun forcingResetsSoNextCycleNeedsThreeMore() {
        val tracker = DecoderStallRebuildTracker()
        tracker.onStall()
        tracker.onStall()
        assertTrue(tracker.onStall())
        assertFalse(tracker.onStall())
        assertFalse(tracker.onStall())
        assertTrue(tracker.onStall())
    }

    @Test
    fun renderedFrameBreaksTheSequence() {
        val tracker = DecoderStallRebuildTracker()
        tracker.onStall()
        tracker.onStall()
        tracker.onOutput()
        assertFalse(tracker.onStall())
        assertFalse(tracker.onStall())
        assertTrue(tracker.onStall())
    }

    @Test
    fun resetClearsPartialCount() {
        val tracker = DecoderStallRebuildTracker()
        tracker.onStall()
        tracker.onStall()
        tracker.reset()
        assertFalse(tracker.onStall())
        assertFalse(tracker.onStall())
        assertTrue(tracker.onStall())
    }

    @Test
    fun thresholdIsThree() {
        assertEquals(3, DecoderStallRebuildTracker.REBUILD_AFTER_STALLS)
    }

    @Test fun stillPictureAndResumeDoNotCountAsContinuousStalls() {
        val pending = PendingVideoOutput(stillGapNs = 500, stallNs = 2500)
        pending.queued(0)
        pending.queued(50)
        assertFalse(pending.stalled(4000))
        pending.queued(4000)
        pending.queued(4050)
        assertFalse(pending.stalled(4050))
        for (time in 4500L..6500L step 500L) pending.queued(time)
        assertTrue(pending.stalled(6500))
        pending.clear()
        pending.queued(6510)
        pending.queued(6520)
        assertFalse(pending.stalled(6520))
    }
}
