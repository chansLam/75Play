package com.shihab.diplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DecoderCapabilitiesTest {
    @Test fun kitKatKeepsTheNativeCanvasWithoutSizeMetadata() {
        assertFalse(DecoderCapabilities.hasVideoCapabilities())
        for (picture in CarPlayRotation.Picture.values()) {
            assertNull(CarPlayRotation.squareSide(1920, picture, hevc = false) { _, _, _ ->
                error("A KitKat session must not probe an unverified canvas")
            })
        }
    }
}
