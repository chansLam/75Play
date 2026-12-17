// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay

import android.app.Activity
import com.shihab.diplay.glance.CarPlayGlance
import com.shihab.diplay.iap2.message.Iap2Messages
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class NavigationLifecycleTest {
    @Test fun retiringHostDoesNotInterruptGuidanceAndDisconnectClearsParkedRoute() {
        val app = RuntimeEnvironment.getApplication()
        val first = NaviClusterBroadcast.attach(app)
        val replacement = NaviClusterBroadcast.attach(app)
        try {
            first.close()
            first.close()
            CarPlayGlance.setConnected(true)
            CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5202) { u16(1, 7); u8(3, 2); string(4, "Main") })
            CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5201) { u8(1, 1); u32(0x0a, 350); u16List(0x0d, listOf(7)) })
            CarPlayGlance.onFrame(Iap2Messages.buildRaw(0x5001) { group(0) { string(1, "Song") } })
            replacement.close()
            CarPlayGlance.setConnected(false)
            val intents = shadowOf(app).broadcastIntents.filter { it.action == NaviClusterBroadcast.ACTION }
            assertEquals(listOf(2000, 2002, 2000), intents.map { it.getIntExtra("KEY_TPYE", -1) })
            assertEquals(1, intents.first().getIntExtra("TYPE", -1))
            assertEquals(3, intents[1].getIntExtra("rg_on_direction", -1))
            assertEquals(7, intents.last().getIntExtra("TYPE", -1))
        } finally {
            CarPlayGlance.setConnected(false)
            replacement.close()
        }
    }

    @Test fun oldAudioSessionCannotResetNewNavigationStream() {
        val host = Robolectric.buildActivity(Activity::class.java).create().get()
        val old = CarPlayVolumeTarget.navigationListener()
        val current = CarPlayVolumeTarget.navigationListener()
        AirPlayPersistence.saveMediaAudioChannel(host, 3)
        CarPlayVolumeTarget.attach(host)
        try {
            old(10)
            current(5)
            old(null)
            assertEquals(5, host.volumeControlStream)
            current(null)
            assertEquals(3, host.volumeControlStream)
        } finally {
            current(null)
            CarPlayVolumeTarget.detach(host)
        }
    }
}
