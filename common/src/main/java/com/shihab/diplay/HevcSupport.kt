package com.shihab.diplay


/**
 * HEVC is worth asking for only when a hardware decoder plays it. Without one, Android picks its own
 * software decoder, which a low-end head unit cannot keep up with while music plays (#727).
 */
internal object HevcSupport {
    data class Decoder(val name: String, val hardware: Boolean)

    /** The driver's software-HEVC choice keeps HEVC whenever any decoder exists. */
    fun usable(requested: Boolean, softwareChosen: Boolean, decoders: List<Decoder>): Boolean =
        requested && (decoders.any { it.hardware } || softwareChosen && decoders.isNotEmpty())

    // Platform codec types stay in DecoderCapabilities' API-guarded helpers so this object (and its
    // callers) verify on KitKat's Dalvik.
    fun decoders(): List<Decoder> = runCatching {
        DecoderCapabilities.decoders(DecoderCapabilities.HEVC_MIME).map { Decoder(it.name, it.hardware) }
    }.getOrDefault(emptyList())
}
