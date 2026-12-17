package com.shihab.diplay

import android.media.MediaCodecList

internal class DecoderEntry(
    val name: String,
    /** True on a hardware (vendor) decoder. */
    val hardware: Boolean,
    /** Software decoder inferred from its component name. */
    val softwareOnly: Boolean,
    private val capabilities: () -> DecoderVideoCapabilities?,
) {
    /** Video capabilities for the queried mime, or null when the decoder does not report them. */
    fun videoCapabilities(): DecoderVideoCapabilities? = capabilities()
}

internal interface DecoderVideoCapabilities {
    val maxWidth: Int
    val maxHeight: Int
    fun isSizeSupported(width: Int, height: Int): Boolean
    fun areSizeAndRateSupported(width: Int, height: Int, fps: Double): Boolean
    /** "widths=.. heights=.. alignment=WxH fpsRange=.." for diagnostics. */
    fun describe(): String
}

internal object DecoderCapabilities {
    const val AVC_MIME = "video/avc"
    const val HEVC_MIME = "video/hevc"

    // API 19 enumerates components and MIME types but cannot report verified canvas limits.
    fun hasVideoCapabilities(): Boolean = false

    /** API 16 enumeration. KitKat provides no reliable size/rate capability query. */
    @Suppress("DEPRECATION")
    fun decoders(mime: String): List<DecoderEntry> =
        (0 until MediaCodecList.getCodecCount()).mapNotNull { index ->
            val info = MediaCodecList.getCodecInfoAt(index)
            if (info.isEncoder || info.supportedTypes.none { it.equals(mime, true) }) return@mapNotNull null
            val hardware = looksHardware(info.name)
            DecoderEntry(info.name, hardware, !hardware) { null }
        }

    /** Platform heuristic used before API 29 exposed the hardware flag. */
    fun looksHardware(name: String): Boolean =
        !name.startsWith("OMX.google.") && !name.startsWith("c2.android.")
}
