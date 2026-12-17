// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.connect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionPreparationTest {
    @Test fun cancellingDuringDisconnectRestoresWithoutSelectingTarget() {
        val preparation = ConnectionPreparation()
        val events = mutableListOf<String>()
        assertFalse(switchWifiNetwork(true, preparation.begin(),
            disconnect = { events.add("disconnect") },
            restore = { events.add("restore") },
            settle = preparation::cancel,
        ) { error("stale request") })
        assertEquals(listOf("disconnect", "restore"), events)
    }

    @Test fun failedOrSupersededJoinRollsBackButSuccessDoesNot() {
        var restores = 0
        val preparation = ConnectionPreparation()
        fun join(authenticate: () -> Boolean) = switchWifiNetwork(
            true, preparation.begin(), {}, { restores++ }, {}, authenticate,
        )
        assertFalse(join { false })
        assertFalse(join { preparation.begin(); true })
        assertEquals(2, restores)
        assertTrue(join { true })
        assertEquals(2, restores)
    }

    @Test fun interruptedSettleRestoresAndPropagatesInterruption() {
        var restored = false
        val result = runCatching {
            switchWifiNetwork(true, { true }, {}, { restored = true },
                settle = { throw InterruptedException() }) { true }
        }
        assertTrue(result.exceptionOrNull() is InterruptedException)
        assertTrue(restored)
    }

    @Test fun onlyLatestRequestCanContinue() {
        val preparation = ConnectionPreparation()
        val first = preparation.begin()
        val second = preparation.begin()
        assertFalse(first())
        assertTrue(second())
        preparation.cancel()
        assertFalse(second())
        assertTrue(preparation.begin()())
        assertFalse(first())
    }

    @Test fun authenticationEndsPollingImmediately() {
        var polls = 0
        assertTrue(awaitWifiAuthentication({ true }, { error("unexpected retry") }, {}) { ++polls == 2 })
        assertEquals(2, polls)
    }

    @Test fun cancellationDuringWaitPreventsNextRadioOperation() {
        val preparation = ConnectionPreparation()
        val current = preparation.begin()
        assertFalse(awaitWifiAuthentication(current, { error("retry") }, preparation::cancel) {
            error("stale poll")
        })
    }

    @Test fun timeoutKeepsTwoRadioRetriesAndBoundedWait() {
        var polls = 0
        val retries = mutableListOf<Int>()
        assertFalse(awaitWifiAuthentication({ true }, { retries.add(polls) }, { polls++ }) { false })
        assertEquals(24, polls)
        assertEquals(listOf(9, 17), retries)
    }
}
