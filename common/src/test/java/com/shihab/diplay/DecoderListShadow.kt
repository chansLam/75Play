package com.shihab.diplay

import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Supply explicit decoder limits for policy tests. KitKat never reports these limits. */
@Implements(DecoderCapabilities::class, isInAndroidSdk = false)
internal class DecoderListShadow {
    @Implementation fun hasVideoCapabilities() = true
    @Implementation fun decoders(mime: String): List<DecoderEntry> =
        entries.filter { it.first == mime }.map { it.second }

    companion object {
        private val entries = mutableListOf<Pair<String, DecoderEntry>>()
        fun reset() = entries.clear()

        fun add(name: String, mime: String, hardware: Boolean, widthLimit: Int, heightLimit: Int,
                fpsLimit: Double = 60.0, alignment: Int = 2): DecoderVideoCapabilities {
            val limits = object : DecoderVideoCapabilities {
                override val maxWidth = widthLimit
                override val maxHeight = heightLimit
                override fun isSizeSupported(width: Int, height: Int) =
                    width in 64..maxWidth && height in 64..maxHeight &&
                        width % alignment == 0 && height % alignment == 0
                override fun areSizeAndRateSupported(width: Int, height: Int, fps: Double) =
                    isSizeSupported(width, height) && fps <= fpsLimit
                override fun describe() = "test decoder"
            }
            entries.add(mime to DecoderEntry(name, hardware, !hardware) { limits })
            return limits
        }
    }
}
