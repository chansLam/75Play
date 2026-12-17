// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.orchestration

import java.io.Closeable
import java.io.IOException
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class WiredAirPlayServerTest {
    @Test fun closesAllSessionsEvenIfOneCloseFails() {
        val started = CountDownLatch(2)
        val closed = AtomicInteger()
        val failures = AtomicInteger()
        val server = WiredAirPlayServer(
            createSession = { socket -> Closeable {
                socket.close()
                if (closed.incrementAndGet() == 1) throw IOException("test close failure")
            } },
            startSession = { started.countDown() },
            logFailure = { _, _ -> failures.incrementAndGet() },
        )
        server.use {
            val port = server.start(0) { assertTrue(it > 0) }
            assertFalse(server.tcpArrived)
            Socket("127.0.0.1", port).use {
                Socket("127.0.0.1", port).use {
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    assertTrue(server.tcpArrived)
                    server.close()
                    server.close()
                    assertEquals(2, closed.get())
                    assertEquals(1, failures.get())
                }
            }
        }
    }

    @Test fun closeDuringSessionConstructionRejectsLateStart() {
        val creating = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val released = CountDownLatch(1)
        val starts = AtomicInteger()
        val server = WiredAirPlayServer(
            createSession = { socket ->
                creating.countDown()
                resume.await(5, TimeUnit.SECONDS)
                Closeable { socket.close(); released.countDown() }
            },
            startSession = { starts.incrementAndGet() },
            logFailure = { _, _ -> },
        )
        server.use {
            val port = server.start(0) {}
            Socket("127.0.0.1", port).use {
                assertTrue(creating.await(5, TimeUnit.SECONDS))
                server.close()
                resume.countDown()
                assertTrue(released.await(5, TimeUnit.SECONDS))
                assertEquals(0, starts.get())
                assertFalse(server.tcpArrived)
            }
        }
    }

    @Test fun failedSessionStartDoesNotStopNextConnection() {
        val attempts = AtomicInteger()
        val failures = CountDownLatch(1)
        val ready = CountDownLatch(1)
        val releases = AtomicInteger()
        val server = WiredAirPlayServer(
            createSession = { socket ->
                Closeable {
                    releases.incrementAndGet()
                    socket.close()
                }
            },
            startSession = {
                if (attempts.incrementAndGet() == 1) throw IOException("test start failure")
                ready.countDown()
            },
            logFailure = { _, _ -> failures.countDown() },
        )
        server.use {
            val port = server.start(0) {}
            Socket("127.0.0.1", port).use {
                assertTrue(failures.await(5, TimeUnit.SECONDS))
                assertFalse(server.tcpArrived)
                assertEquals(1, releases.get())
            }
            Socket("127.0.0.1", port).use {
                assertTrue(ready.await(5, TimeUnit.SECONDS))
            }
        }
        assertEquals(2, releases.get())
    }

    @Test fun failedRegistrationReleasesTheBoundPort() {
        var bound = 0
        val server = WiredAirPlayServer<Socket>({ it }, {}, { _, _ -> })
        try {
            server.start(0) { bound = it; throw IOException("registration failed") }
            fail("expected failed registration")
        } catch (e: IOException) {
            assertEquals("registration failed", e.message)
        }
        assertTrue(bound > 0)
        WiredAirPlayServer<Socket>({ it }, {}, { _, _ -> }).use {
            assertEquals(bound, it.start(bound) {})
        }
    }
}
