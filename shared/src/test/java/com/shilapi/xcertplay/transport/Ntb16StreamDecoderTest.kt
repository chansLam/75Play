// SPDX-License-Identifier: AGPL-3.0-only
package com.shilapi.xcertplay.transport

import org.junit.Assert.*
import org.junit.Test

class Ntb16StreamDecoderTest {
    private val frames = mutableListOf<ByteArray>()
    private val messages = mutableListOf<String>()
    private fun decoder(packetSize: Int = 512) = Ntb16StreamDecoder(
        packetSize, { frames.add(it) }, { messages.add(it) }, { IllegalStateException(it) },
    )

    @Test fun alignedBlockAllowsSplitPaddingOrImmediateNextHeader() {
        for (size in listOf(64, 512)) for (padded in listOf(true, false)) {
            val decoder = decoder(size)
            val first = ByteArray(size - 28) { 42 }
            val next = byteArrayOf(1, 2, 3)
            decoder.append(Ntb16Codec.build(first, 0), size)
            if (padded) decoder.append(byteArrayOf(0))
            for (b in Ntb16Codec.build(next, 1)) decoder.append(byteArrayOf(b))
            assertArrayEquals(first, frames[frames.size - 2])
            assertArrayEquals(next, frames.last())
        }
        assertEquals(8, frames.size)
        assertTrue(messages.isEmpty())
    }

    @Test fun coalescedBlocksAndPartialTailSurviveCompaction() {
        val decoder = decoder()
        val frame = ByteArray(1200) { it.toByte() }
        val block = Ntb16Codec.build(frame, 1)
        val stream = ByteArray(80 * block.size) { block[it % block.size] }
        for (chunk in stream.asList().chunked(16000)) decoder.append(chunk.toByteArray())
        assertEquals(80, frames.size)
        frames.forEach { assertArrayEquals(frame, it) }
        assertTrue(messages.isEmpty())
    }

    @Test fun recoversAfterDamagedBytesAndSplitHeaderAtNonzeroOffset() {
        val decoder = decoder()
        val first = Ntb16Codec.build(byteArrayOf(7), 1)
        val next = Ntb16Codec.build(byteArrayOf(8), 2)
        decoder.append(first + ByteArray(30) { 42 } + next.copyOf(7))
        decoder.append(next.copyOfRange(7, next.size))
        assertEquals(listOf(7, 8), frames.map { it.single().toInt() })
        assertTrue(messages.single().contains("skipped=30"))
    }
}
