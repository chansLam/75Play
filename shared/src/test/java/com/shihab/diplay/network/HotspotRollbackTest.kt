package com.shihab.diplay.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotRollbackTest {
    private val changes = mutableListOf<Boolean>()

    private fun attempt(
        stationOn: Boolean = true,
        ready: Boolean = false,
        pause: (Long) -> Unit = {},
        request: () -> Boolean?,
    ) = CarHotspotEnable.switchToHotspot(
        stationOn, { changes.add(it) }, request, { ready }, 0L, pause = pause,
    )

    @Test fun rejectedOrUnavailableRequestRestoresStation() {
        assertFalse(attempt { false }.ok)
        assertFalse(attempt { null }.ok)
        assertEquals(listOf(false, true, false, true), changes)
    }

    @Test fun stationOriginallyOffStaysOff() {
        assertFalse(attempt(stationOn = false) { false }.ok)
        assertTrue(changes.isEmpty())
    }

    @Test fun acceptedBootRequestAndReadyApKeepStationOff() {
        assertTrue(attempt { true }.ok)
        assertTrue(attempt(ready = true) { false }.ok)
        assertEquals(listOf(false, false), changes)
    }

    @Test fun interruptedTeardownRestoresStationBeforeReturning() {
        val failure = runCatching {
            attempt(pause = { throw InterruptedException() }) { error("unexpected request") }
        }.exceptionOrNull()
        assertTrue(failure is InterruptedException)
        assertEquals(listOf(false, true), changes)
    }
}
