package com.shihab.diplay

import com.shihab.diplay.ui.HomeSettingsFallback
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class HomeSettingsFallbackTest {
    private val callbacks = LinkedBlockingQueue<() -> Unit>()
    private fun nextResult() = requireNotNull(callbacks.poll(3, TimeUnit.SECONDS))

    @Test fun repeatedClicksShareOneBackgroundAttemptAndStopAtSuccess() {
        val ui = Thread.currentThread()
        val attempts = mutableListOf<Thread>()
        val fallback = HomeSettingsFallback({ callbacks.add(it) }) {
            attempts.add(Thread.currentThread())
            attempts.size == 2
        }
        fallback.start { fail() }
        fallback.start { fail() }
        nextResult().invoke()
        assertFalse(fallback.pending)
        assertEquals(2, attempts.size)
        assertTrue(attempts.all { it !== ui })
    }

    @Test fun staleFailureCannotLaunchDialerOrClearNextRequest() {
        val fallback = HomeSettingsFallback({ callbacks.add(it) }) { false }
        fallback.start { fail() }
        val stale = nextResult()
        fallback.cancel()
        var failures = 0
        fallback.start { failures++ }
        stale()
        assertTrue(fallback.pending)
        nextResult().invoke()
        assertFalse(fallback.pending)
        assertEquals(1, failures)
    }
}
