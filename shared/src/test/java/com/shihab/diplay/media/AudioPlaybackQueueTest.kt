// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.media

import org.junit.Assert.*
import org.junit.Test

class AudioPlaybackQueueTest {
    private fun packet(sample: Int) = AudioPacket(byteArrayOf(sample.toByte()), sample)

    @Test fun sustainedLagUsesTheNewestEnqueuedTimestampAcrossWrap() {
        val recycled = mutableListOf<ByteArray>()
        val queue = AudioPlaybackQueue(32, MediaPacketLagGuard(1_000)) { recycled.add(it) }
        for (i in 0..21) queue.offer(packet(-1000 + 100 * i))
        assertEquals(-1000, queue.poll(0)?.sample)
        assertEquals(0, queue.recover(1L))
        assertEquals(0, queue.recover(1_500_000_000L))
        assertEquals(5, queue.recover(1_500_000_001L))
        assertEquals(5, recycled.size)
        assertEquals(-400, queue.poll(0)?.sample)
    }

    @Test fun shortBurstNeverTriggersRecoveryOnceTheConsumerCatchesUp() {
        val queue = AudioPlaybackQueue(32, MediaPacketLagGuard(1000)) { fail("unexpected drop") }
        for (i in 0..20) queue.offer(packet(i * 100))
        assertEquals(0, queue.recover(1L))
        repeat(10) { queue.poll(0) }
        assertEquals(0, queue.recover(2_000_000_000L))
        assertEquals(11, queue.size)
    }

    @Test fun evictedPendingAndLateBuffersReturnExactlyOnce() {
        val recycled = mutableListOf<ByteArray>()
        val queue = AudioPlaybackQueue(2, null) { recycled.add(it) }
        val packets = (1..4).map(::packet)
        assertFalse(queue.offer(packets[0]))
        assertFalse(queue.offer(packets[1]))
        assertTrue(queue.offer(packets[2]))
        assertSame(packets[1], queue.poll(0))
        queue.close()
        queue.offer(packets[3])
        queue.close()
        assertTrue(queue.isEmpty())
        assertEquals(listOf(packets[0].rtp, packets[2].rtp, packets[3].rtp), recycled)
    }
}
