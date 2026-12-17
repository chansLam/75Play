package com.shihab.diplay

import jackpal.androidterm.emulatorview.TermSession
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class TerminalSessionLifecycleTest {
    @Test fun earlyAndRepeatedCloseReleaseBothStreamsExactlyOnce() {
        val session = TermSession()
        var callbacks = 0
        var outputCloses = 0
        session.setTermIn(object : ByteArrayInputStream(byteArrayOf()) {
            override fun close() = throw IOException("closed")
        })
        session.setTermOut(object : ByteArrayOutputStream() {
            override fun close() { outputCloses++ }
        })
        session.setFinishCallback { callbacks++ }
        session.finish()
        session.finish()
        assertEquals(1, outputCloses)
        assertEquals(1, callbacks)
        assertFalse(session.isRunning)
    }

    @Test fun bufferedOutputKeepsOrderAndWorkersStopOnClose() {
        val session = TermSession()
        val flushed = CountDownLatch(1)
        val output = object : ByteArrayOutputStream() {
            override fun flush() { if (size() == 6) flushed.countDown() }
        }
        session.setTermIn(ByteArrayInputStream(ByteArray(16 * 1024)))
        session.setTermOut(output)
        session.write("abc")
        session.initializeEmulator(40, 12)
        try {
            session.write("def")
            assertTrue(flushed.await(3, TimeUnit.SECONDS))
            assertEquals("abcdef", output.toString("UTF-8"))
        } finally {
            session.finish()
        }
        for (name in listOf("mReaderThread", "mWriterThread")) {
            val thread = TermSession::class.java.getDeclaredField(name).apply { isAccessible = true }.get(session) as Thread
            thread.join(2000)
            assertFalse(name, thread.isAlive)
        }
    }
}
