// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.orchestration

import java.util.Locale
import javax.jmdns.impl.ServiceInfoImpl
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceDiscoveryLocaleTest {
    @Test fun serviceKeysAreStableAcrossSystemLanguages() {
        val original = Locale.getDefault()
        try {
            fun key() = ServiceInfoImpl("_AIRPLAY._tcp.local.", "IPHONE", "", 7000, 0, 0, false, "txt").key
            Locale.setDefault(Locale.US)
            val expected = key()
            Locale.setDefault(Locale("tr", "TR"))
            assertEquals(expected, key())
        } finally {
            Locale.setDefault(original)
        }
    }
}
