// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.orchestration

import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** Owns the loopback listener and every live connection forwarded by lwIP. */
internal class WiredAirPlayServer<T : Closeable>(
    private val createSession: (Socket) -> T,
    private val startSession: (T) -> Unit,
    private val logFailure: (String, Throwable) -> Unit,
) : Closeable {
    private val listener = ServerSocket()
    private val sessions = mutableSetOf<T>()
    @Volatile private var closed = false
    @Volatile var tcpArrived = false
        private set

    fun start(port: Int, register: (Int) -> Unit): Int {
        try {
            listener.reuseAddress = true
            listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
            val boundPort = listener.localPort
            register(boundPort)
            Thread(::acceptLoop, "xcertplay-wired-airplay-accept").apply {
                isDaemon = true
                start()
            }
            return boundPort
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = try {
                listener.accept()
            } catch (failure: Exception) {
                if (!closed) logFailure("wired AirPlay accept ended", failure)
                return
            }
            try {
                socket.tcpNoDelay = true
                socket.keepAlive = true
                socket.setSoLinger(true, 0)
                val session = createSession(socket)
                if (!attach(session)) {
                    release(session)
                    return
                }
            } catch (failure: Exception) {
                release(socket)
                if (!closed) logFailure("wired AirPlay connection failed", failure)
            }
        }
    }

    // startSession only launches the control thread. Never close a session under this lock.
    private fun attach(session: T): Boolean {
        try {
            synchronized(sessions) {
                if (closed) return false
                sessions.add(session)
                startSession(session)
                tcpArrived = true
                return true
            }
        } catch (failure: Throwable) {
            if (detach(session)) release(session)
            throw failure
        }
    }

    fun detach(session: T): Boolean = synchronized(sessions) { sessions.remove(session) }

    override fun close() {
        val remaining = synchronized(sessions) {
            if (closed) return
            closed = true
            sessions.toList().also { sessions.clear() }
        }
        release(listener)
        remaining.forEach(::release)
    }

    private fun release(resource: Closeable) {
        try {
            resource.close()
        } catch (failure: Exception) {
            logFailure("wired AirPlay close failed", failure)
        }
    }
}
