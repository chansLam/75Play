// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.media

import com.shihab.diplay.airplay.AudioPacketBuffers
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal class AudioPacket(val rtp: ByteArray, val sample: Int)

/** Owns queued packets until playback takes them or they are recycled. */
internal class AudioPlaybackQueue(
    capacity: Int,
    private val lagGuard: MediaPacketLagGuard?,
    private val recycle: (ByteArray) -> Unit = AudioPacketBuffers::give,
) {
    private val packets = ArrayBlockingQueue<AudioPacket>(capacity)
    private var newestSample = 0
    private var closed = false
    val size: Int get() = packets.size
    fun isEmpty() = packets.isEmpty()
    fun poll(timeoutMillis: Long): AudioPacket? = packets.poll(timeoutMillis, TimeUnit.MILLISECONDS)

    /** Returns true when capacity forced an eviction. Polling remains independent of this lock. */
    @Synchronized fun offer(packet: AudioPacket): Boolean {
        if (closed) {
            recycle(packet.rtp)
            return false
        }
        newestSample = packet.sample
        if (packets.offer(packet)) return false
        val oldest = packets.poll()
        if (oldest != null) recycle(oldest.rtp)
        packets.add(packet)
        return oldest != null
    }

    @Synchronized fun recover(nowNs: Long): Int =
        lagGuard?.recover(packets, newestSample, AudioPacket::sample, nowNs) { recycle(it.rtp) } ?: 0

    @Synchronized fun close() {
        closed = true
        while (true) recycle((packets.poll() ?: return).rtp)
    }
}
