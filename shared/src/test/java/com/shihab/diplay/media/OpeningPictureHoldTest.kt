package com.shihab.diplay.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningPictureHoldTest {
    @Test fun byteBudgetKeepsOnlyOwnedValidBytesAndResetsOnNextIdr() {
        val hold = OpeningPictureHold(maxBytes = 8)
        val pooled = idr.copyOf(4096)
        hold.accept(true, pooled, 10, idr.size)
        pooled.fill(0)
        hold.accept(false, predicted, 20)
        val replay = hold.snapshot()
        assertTrue(replay.askKeyframe)
        assertTrue(replay.frames.single().bytes.contentEquals(idr))
        hold.accept(true, pooled, 30)
        assertTrue(hold.needsKeyframeNow())
        hold.accept(true, idr, 40)
        assertFalse(hold.snapshot().askKeyframe)
    }

    private val idr = byteArrayOf(0, 0, 0, 1, 0x65, 1)
    private val predicted = byteArrayOf(0, 0, 0, 1, 0x41, 2)

    @Test fun nothingArrivedYetSoTheOpeningKeyframeMayStillBeInFlight() {
        val hold = OpeningPictureHold(maxFrames = 4)
        val replay = hold.snapshot()
        assertTrue(replay.frames.isEmpty())
        assertFalse(replay.askKeyframe)
    }

    @Test fun aCompleteChainIsReplayedAndDoesNotAskForAnotherKeyframe() {
        val hold = OpeningPictureHold(maxFrames = 4)
        hold.accept(isKeyframe = true, source = idr, presentNs = 10)
        hold.accept(isKeyframe = false, source = predicted, presentNs = 20)
        val replay = hold.snapshot()
        assertEquals(listOf(10L, 20L), replay.frames.map { it.presentNs })
        assertFalse(replay.askKeyframe)
        assertTrue(hold.snapshot().frames.isEmpty())
    }

    @Test fun predictedFramesBeforeAKeyframeAskImmediately() {
        val hold = OpeningPictureHold(maxFrames = 4)
        hold.accept(isKeyframe = false, source = predicted, presentNs = 10)
        val replay = hold.snapshot()
        assertTrue(replay.frames.isEmpty())
        assertTrue(replay.askKeyframe)
    }

    @Test fun aChainLongerThanTheCapKeepsTheKeyframeAndAsksAgain() {
        val hold = OpeningPictureHold(maxFrames = 2)
        hold.accept(isKeyframe = true, source = idr, presentNs = 1)
        hold.accept(isKeyframe = false, source = predicted, presentNs = 2)
        hold.accept(isKeyframe = false, source = byteArrayOf(0, 0, 0, 1, 0x41, 3), presentNs = 3)
        val replay = hold.snapshot()
        assertEquals(1, replay.frames.size)
        assertEquals(1L, replay.frames[0].presentNs)
        assertTrue(replay.askKeyframe)
    }

    @Test fun aLaterKeyframeReplacesTheChainThatWasHeld() {
        val hold = OpeningPictureHold(maxFrames = 4)
        hold.accept(isKeyframe = true, source = idr, presentNs = 1)
        hold.accept(isKeyframe = false, source = predicted, presentNs = 2)
        val next = byteArrayOf(0, 0, 0, 1, 0x65, 9)
        hold.accept(isKeyframe = true, source = next, presentNs = 3)
        val replay = hold.snapshot()
        assertEquals(1, replay.frames.size)
        assertEquals(9.toByte(), replay.frames[0].bytes[5])
        assertFalse(replay.askKeyframe)
    }

    @Test fun framesAreNotThrownAwayBeforeTheFirstPicture() {
        assertFalse(discardUnrenderedBacklog(renderedOnce = false, renderingNow = false, ageNs = 900_000_000L, maxAgeNs = 800_000_000L))
    }

    @Test fun aStallAfterThePictureWasShownStillDropsAStaleBacklog() {
        assertTrue(discardUnrenderedBacklog(renderedOnce = true, renderingNow = false, ageNs = 900_000_000L, maxAgeNs = 800_000_000L))
        assertFalse(discardUnrenderedBacklog(renderedOnce = true, renderingNow = true, ageNs = 900_000_000L, maxAgeNs = 800_000_000L))
    }

    @Test fun defaultSurfaceReplayCachesOnlyTheLatestKeyframe() {
        val replay = SurfacePictureReplay()
        replay.accept(isKeyframe = true, source = idr, length = idr.size)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        assertEquals(listOf(idr.size), replay.snapshot().map { it.length })
        replay.clear()
        assertTrue(replay.snapshot().isEmpty())
    }

    @Test fun returningSurfaceReplaysTheLatestCompleteChainWithoutConsumingIt() {
        val replay = SurfacePictureReplay(maxFrames = 4)
        replay.accept(isKeyframe = true, source = idr, length = idr.size)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        val first = replay.snapshot()
        val second = replay.snapshot()
        assertEquals(listOf(idr.size, predicted.size), first.map { it.length })
        assertEquals(first.map { it.length }, second.map { it.length })
        assertEquals(0x65.toByte(), first[0].bytes[4])
    }

    @Test fun returningSurfaceDoesNotRetainPredictedFramesWithoutAnIdr() {
        val replay = SurfacePictureReplay(maxFrames = 4)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        assertTrue(replay.snapshot().isEmpty())
    }

    @Test fun anOverflowKeepsOnlyTheIdrUntilTheNextCompleteChain() {
        val replay = SurfacePictureReplay(maxFrames = 2)
        replay.accept(isKeyframe = true, source = idr, length = idr.size)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        replay.accept(isKeyframe = false, source = byteArrayOf(0, 0, 0, 1, 0x41, 3), length = 6)
        assertEquals(listOf(idr.size), replay.snapshot().map { it.length })
        replay.accept(isKeyframe = true, source = idr, length = idr.size)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        assertEquals(listOf(idr.size, predicted.size), replay.snapshot().map { it.length })
    }

    @Test fun anOversizedGopKeepsOnlyItsIdrWithinTheByteBudget() {
        val replay = SurfacePictureReplay(maxFrames = 4, maxBytes = idr.size + predicted.size)
        replay.accept(isKeyframe = true, source = idr, length = idr.size)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        replay.accept(isKeyframe = false, source = predicted, length = predicted.size)
        assertEquals(listOf(idr.size), replay.snapshot().map { it.length })
    }
}
