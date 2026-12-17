package com.shihab.diplay.session

import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class SessionPairingsTest {
    @Test fun nextSessionCanLoadSavedPairing() {
        val app = RuntimeEnvironment.getApplication()
        val key = ByteArray(32) { it.toByte() }
        CarPlaySessionFactory.sessionPairings(app).save("phone", key)
        assertArrayEquals(key, CarPlaySessionFactory.sessionPairings(app).get("phone"))
    }
}
