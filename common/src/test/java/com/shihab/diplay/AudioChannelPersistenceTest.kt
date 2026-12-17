package com.shihab.diplay

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE)
class AudioChannelPersistenceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("xcertplay_airplay", Context.MODE_PRIVATE)

    @Before fun clearPreferences() {
        prefs.edit().clear().apply()
    }

    @Test fun freshInstallUsesMediaMusicAndNavigationDefaults() {
        // Media defaults to stream 3; navigation defaults to stream 10; calls default to 5.
        // Call stream 0 stays silent on this head unit unless Bluetooth hands-free is up.
        assertEquals(3, AirPlayPersistence.loadMediaAudioChannel(context))
        assertEquals(10, AirPlayPersistence.loadNavigationAudioChannel(context))
        assertEquals(5, AirPlayPersistence.loadCallAudioChannel(context))
        org.junit.Assert.assertTrue(AirPlayPersistence.loadAudioFocusAutoYield(context))
    }

    @Test fun explicitCallChannelZeroStaysOnTheVoiceCallStream() {
        AirPlayPersistence.saveCallAudioChannel(context, 0)
        assertEquals(0, AirPlayPersistence.loadCallAudioChannel(context))
    }

    @Test fun invalidCallChannelFallsBackToTheAudibleNotificationStream() {
        prefs.edit().putInt("call_audio_channel", 21).apply()
        assertEquals(5, AirPlayPersistence.loadCallAudioChannel(context))
    }

    @Test fun audioFocusAutoYieldCanBeSavedAndRestored() {
        AirPlayPersistence.saveAudioFocusAutoYield(context, false)
        org.junit.Assert.assertFalse(AirPlayPersistence.loadAudioFocusAutoYield(context))
        AirPlayPersistence.saveAudioFocusAutoYield(context, true)
        org.junit.Assert.assertTrue(AirPlayPersistence.loadAudioFocusAutoYield(context))
    }

    @Test fun legacyNavigationChannelIsInheritedWithoutChangingMedia() {
        AirPlayPersistence.saveNavigationStreamType(context, 15)
        assertEquals(15, AirPlayPersistence.loadNavigationAudioChannel(context))
        assertEquals(3, AirPlayPersistence.loadMediaAudioChannel(context))
    }

    @Test fun explicitNavigationChannelTakesPrecedenceOverLegacySetting() {
        AirPlayPersistence.saveNavigationStreamType(context, 14)
        AirPlayPersistence.saveNavigationAudioChannel(context, 15)
        assertEquals(15, AirPlayPersistence.loadNavigationAudioChannel(context))
    }

    @Test fun explicitAutomaticRoutingTakesPrecedenceOverLegacySetting() {
        AirPlayPersistence.saveNavigationStreamType(context, 15)
        AirPlayPersistence.saveNavigationAudioChannel(context, 0)
        assertEquals(0, AirPlayPersistence.loadNavigationAudioChannel(context))
    }

    @Test fun extendedChannelsCanBeSavedForMediaAndNavigation() {
        for (channel in listOf(11, 14, 15, 20)) {
            AirPlayPersistence.saveMediaAudioChannel(context, channel)
            AirPlayPersistence.saveNavigationAudioChannel(context, channel)
            assertEquals(channel, AirPlayPersistence.loadMediaAudioChannel(context))
            assertEquals(channel, AirPlayPersistence.loadNavigationAudioChannel(context))
        }
    }

    @Test fun existingExtendedChannelsRemainAvailable() {
        prefs.edit().putInt("media_audio_channel", 15).putInt("navigation_audio_channel", 15).apply()
        assertEquals(15, AirPlayPersistence.loadMediaAudioChannel(context))
        assertEquals(15, AirPlayPersistence.loadNavigationAudioChannel(context))
    }

    @Test fun invalidSavedChannelsUseAutomaticRouting() {
        for (channel in listOf(-1, 21)) {
            AirPlayPersistence.saveMediaAudioChannel(context, channel)
            AirPlayPersistence.saveNavigationAudioChannel(context, channel)
            assertEquals(0, AirPlayPersistence.loadMediaAudioChannel(context))
            assertEquals(0, AirPlayPersistence.loadNavigationAudioChannel(context))
        }
    }

    @Test fun invalidStoredChannelsUseAutomaticRouting() {
        AirPlayPersistence.saveNavigationStreamType(context, 15)
        for (channel in listOf(-1, 21)) {
            prefs.edit().putInt("media_audio_channel", channel).putInt("navigation_audio_channel", channel).apply()
            assertEquals(0, AirPlayPersistence.loadMediaAudioChannel(context))
            assertEquals(0, AirPlayPersistence.loadNavigationAudioChannel(context))
        }
    }

    @Test fun malformedLegacyChannelIsIgnoredWhenAnExplicitChoiceExists() {
        prefs.edit().putString("navigation_stream_type", "bad").apply()
        AirPlayPersistence.saveNavigationAudioChannel(context, 0)
        assertEquals(0, AirPlayPersistence.loadNavigationAudioChannel(context))
        assertEquals("bad", prefs.getString("navigation_stream_type", null))
    }

    @Test fun malformedChannelsUseTheirOwnDefaults() {
        prefs.edit().putString("media_audio_channel", "bad").putBoolean("call_audio_channel", true)
            .putString("navigation_stream_type", "bad").apply()
        assertEquals(3, AirPlayPersistence.loadMediaAudioChannel(context))
        assertEquals(10, AirPlayPersistence.loadNavigationAudioChannel(context))
        assertEquals(5, AirPlayPersistence.loadCallAudioChannel(context))
    }

    @Test fun invalidLegacyChannelUsesAutomaticRouting() {
        AirPlayPersistence.saveNavigationStreamType(context, 21)
        assertEquals(0, AirPlayPersistence.loadNavigationAudioChannel(context))
    }
}
