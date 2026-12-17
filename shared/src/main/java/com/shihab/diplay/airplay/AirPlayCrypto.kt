package com.shihab.diplay.airplay

import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA512Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Cryptographic primitives for the CarPlay pairing and control channel. */
object AirPlayCrypto {
    private const val MAC_BITS = 128
    private const val NONCE_SIZE = 12
    private const val LABEL_SIZE = 8
    private const val MAX_RETAINED_BUFFER = 1024 * 1024
    private val random = SecureRandom()
    // Android's Conscrypt name first, then a desktop JDK's (unit tests).
    private val PLATFORM_CHACHA_NAMES = listOf("ChaCha20/Poly1305/NoPadding", "ChaCha20-Poly1305")

    /**
     * The platform's ChaCha20-Poly1305 (Conscrypt on Android), used before BouncyCastle's Java one;
     * every video frame goes through it. Conscrypt gained its native direct-buffer AEAD path in
     * Android 12. Older supported releases use the array API to avoid extra staging copies. Buffers
     * for unusually large frames are temporary, so a frame cannot permanently retain large native
     * allocations on a long-lived receive thread.
     */
    private class PlatformChacha(val cipher: Cipher) {
        var input: ByteBuffer = ByteBuffer.allocateDirect(0)
        var output: ByteBuffer = ByteBuffer.allocateDirect(0)
        var implementation: String = cipher.provider.name
    }

    private val platformState = object : ThreadLocal<PlatformChacha?>() {
        override fun initialValue(): PlatformChacha? =
            PLATFORM_CHACHA_NAMES.firstNotNullOfOrNull { runCatching { Cipher.getInstance(it) }.getOrNull() }
                ?.let(::PlatformChacha)
    }
    private val nativeNote = ThreadLocal<String?>()
    private val directInput = ThreadLocal<ByteBuffer?>()
    private val directOutput = ThreadLocal<ByteBuffer?>()
    private val frameNonce = object : ThreadLocal<ByteArray>() {
        override fun initialValue() = ByteArray(NONCE_SIZE)
    }

    /** Implementation used by this thread's last successful operation, for diagnostics. */
    val chachaImplementation: String
        get() = nativeNote.get() ?: platformState.get()?.implementation ?: "BouncyCastle"

    data class X25519KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)
    data class Ed25519KeyPair(val privateKey: ByteArray, val publicKey: ByteArray)

    fun x25519Generate(): X25519KeyPair {
        val privateKey = X25519PrivateKeyParameters(random)
        return X25519KeyPair(privateKey.encoded, privateKey.generatePublicKey().encoded)
    }

    fun x25519Shared(privateKeyRaw: ByteArray, peerPublicKeyRaw: ByteArray): ByteArray {
        val privateKey = X25519PrivateKeyParameters(privateKeyRaw, 0)
        val peerPublicKey = X25519PublicKeyParameters(peerPublicKeyRaw, 0)
        val shared = ByteArray(X25519PrivateKeyParameters.SECRET_SIZE)
        privateKey.generateSecret(peerPublicKey, shared, 0)
        return shared
    }

    fun ed25519Generate(): Ed25519KeyPair {
        val privateKey = Ed25519PrivateKeyParameters(random)
        return Ed25519KeyPair(privateKey.encoded, privateKey.generatePublicKey().encoded)
    }

    fun ed25519Sign(privateKeyRaw: ByteArray, data: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKeyRaw, 0))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    fun ed25519Verify(publicKeyRaw: ByteArray, data: ByteArray, signature: ByteArray): Boolean = try {
        val signer = Ed25519Signer()
        signer.init(false, Ed25519PublicKeyParameters(publicKeyRaw, 0))
        signer.update(data, 0, data.size)
        signer.verifySignature(signature)
    } catch (_: Exception) {
        false
    }

    fun hkdfSha512(
        inputKeyMaterial: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int = 32,
    ): ByteArray {
        val generator = HKDFBytesGenerator(SHA512Digest())
        generator.init(HKDFParameters(inputKeyMaterial, salt, info))
        val output = ByteArray(length)
        generator.generateBytes(output, 0, length)
        return output
    }

    fun sha512(vararg parts: ByteArray): ByteArray = digest(SHA512Digest(), parts)

    fun chachaSeal(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        if (NativeChaCha.available) {
            val sealed = NativeChaCha.nativeSeal(key, nonce, aad, plaintext)
                ?: throw BadPaddingException("ChaCha20-Poly1305 seal failed")
            nativeNote.set("native")
            return sealed
        }
        nativeNote.set(null)
        return platformChacha(Cipher.ENCRYPT_MODE, key, nonce, plaintext, aad)
            ?: chachaSealBouncyCastle(key, nonce, plaintext, aad).also {
                platformState.get()?.implementation = "BouncyCastle"
            }
    }

    /**
     * Seals [plainLength] bytes into [destination] at [destinationOffset]. The nonce is [counter].
     * Returns the sealed length, including the 16-byte tag.
     */
    fun chachaSealInto(
        key: ByteArray,
        counter: Long,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        plain: ByteArray,
        plainOffset: Int,
        plainLength: Int,
        destination: ByteArray,
        destinationOffset: Int,
    ): Int {
        if (NativeChaCha.available && aadLength in 0..64 && plainLength in 0..4096 &&
            aadOffset >= 0 && plainOffset >= 0 && destinationOffset >= 0 &&
            aadOffset + aadLength <= aad.size && plainOffset + plainLength <= plain.size &&
            destinationOffset + plainLength + 16 <= destination.size) {
            val written = NativeChaCha.nativeSealInto(
                key, counter, aad, aadOffset, aadLength, plain, plainOffset, plainLength,
                destination, destinationOffset,
            )
            if (written >= 0) {
                nativeNote.set("native")
                return written
            }
        }
        val sealed = chachaSeal(
            key,
            nonce64(counter),
            plain.copyOfRange(plainOffset, plainOffset + plainLength),
            aad.copyOfRange(aadOffset, aadOffset + aadLength),
        )
        sealed.copyInto(destination, destinationOffset)
        return sealed.size
    }

    fun chachaOpen(
        key: ByteArray,
        nonce: ByteArray,
        ciphertextAndTag: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        if (NativeChaCha.available) return openNative(key, nonce, aad, ciphertextAndTag)
        nativeNote.set(null)
        return platformChacha(Cipher.DECRYPT_MODE, key, nonce, ciphertextAndTag, aad)
            ?: chachaOpenBouncyCastle(key, nonce, ciphertextAndTag, aad).also {
                platformState.get()?.implementation = "BouncyCastle"
            }
    }

    /**
     * Opens ciphertext that already sits inside a reused receive buffer. The returned plaintext is a
     * new array the caller may retain; the receive buffer can be overwritten on the next packet.
     */
    fun chachaOpenRange(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        sealed: ByteArray,
        sealedOffset: Int,
        sealedLength: Int,
    ): ByteArray {
        if (NativeChaCha.available) {
            val plain = NativeChaCha.nativeOpenRange(key, nonce, aad, aadOffset, aadLength, sealed, sealedOffset, sealedLength)
                ?: throw BadPaddingException("ChaCha20-Poly1305 tag mismatch")
            nativeNote.set("native")
            return plain
        }
        return chachaOpen(
            key,
            nonce,
            sealed.copyOfRange(sealedOffset, sealedOffset + sealedLength),
            aad.copyOfRange(aadOffset, aadOffset + aadLength),
        )
    }

    /**
     * Decrypts a ranged packet directly into [destination]. The caller allocates the one array that
     * playback retains, so the audio thread does not also allocate a temporary plaintext array.
     */
    fun chachaOpenRangeInto(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        sealed: ByteArray,
        sealedOffset: Int,
        sealedLength: Int,
        destination: ByteArray,
        destinationOffset: Int,
    ): Int {
        if (NativeChaCha.available && aadLength <= 64 && sealedLength <= 4096) {
            val written = NativeChaCha.nativeOpenRangeInto(
                key, nonce, aad, aadOffset, aadLength, sealed, sealedOffset, sealedLength,
                destination, destinationOffset,
            )
            if (written < 0) throw BadPaddingException("ChaCha20-Poly1305 tag mismatch")
            nativeNote.set("native")
            return written
        }
        if (NativeChaCha.available) {
            val plain = chachaOpenRange(key, nonce, aad, aadOffset, aadLength, sealed, sealedOffset, sealedLength)
            if (destinationOffset < 0 || plain.size > destination.size - destinationOffset) {
                throw BadPaddingException("ChaCha20-Poly1305 plaintext does not fit")
            }
            plain.copyInto(destination, destinationOffset)
            return plain.size
        }
        return chachaOpenRangeDirect(
            key, nonce, aad, aadOffset, aadLength, sealed, sealedOffset, sealedLength, destination, destinationOffset,
        )
    }

    /**
     * Decrypts [length] bytes at the start of [ciphertext] through the native cipher's reused direct
     * buffers. The returned array is the caller's to keep.
     */
    fun chachaOpenDirect(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        ciphertext: ByteArray,
        length: Int,
    ): ByteArray {
        val destination = ByteArray((length - 16).coerceAtLeast(0))
        val written = chachaOpenDirectInto(key, nonce, aad, ciphertext, length, destination)
        return if (written == destination.size) destination else destination.copyOf(written)
    }

    /**
     * Same as [chachaOpenDirect], writing the plaintext into [destination]. Returns the plaintext
     * length. [destination] may be larger; bytes past the returned length are left untouched.
     */
    fun chachaOpenDirectInto(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        ciphertext: ByteArray,
        length: Int,
        destination: ByteArray,
    ): Int {
        if (!NativeChaCha.available || length < 16) {
            return chachaOpenRangeDirect(key, nonce, aad, 0, aad.size, ciphertext, 0, length, destination, 0)
        }
        val input = retainedDirect(directInput, length)
        input.put(ciphertext, 0, length)
        val output = retainedDirect(directOutput, length - 16)
        val plainLength = NativeChaCha.nativeOpenDirect(key, nonce, aad, input, length, output)
        if (plainLength < 0) throw BadPaddingException("ChaCha20-Poly1305 tag mismatch")
        if (plainLength > destination.size) throw BadPaddingException("ChaCha20-Poly1305 plaintext does not fit")
        nativeNote.set("native")
        output.position(0)
        output.limit(plainLength)
        output.get(destination, 0, plainLength)
        return plainLength
    }

    /**
     * Decrypts one screen frame into [destination]. The nonce is [counter]; a matching tag
     * failure throws. A frame the native path cannot take falls back to [chachaOpenDirectInto].
     */
    fun chachaOpenFrameInto(
        key: ByteArray,
        counter: Long,
        aad: ByteArray,
        ciphertext: ByteArray,
        length: Int,
        destination: ByteArray,
    ): Int {
        if (NativeChaCha.available && aad.size <= 256 && length >= 16 && length <= ciphertext.size &&
            length - 16 <= destination.size) {
            val written = NativeChaCha.nativeOpenFrameInto(key, counter, aad, ciphertext, length, destination)
            if (written >= 0) {
                nativeNote.set("native")
                return written
            }
            if (written == -2) throw BadPaddingException("ChaCha20-Poly1305 tag mismatch")
        }
        return chachaOpenDirectInto(key, reusableNonce64(counter), aad, ciphertext, length, destination)
    }

    /** Opens a ranged packet directly into the caller's buffer on the non-native path. */
    private fun chachaOpenRangeDirect(
        key: ByteArray,
        nonce: ByteArray,
        aad: ByteArray,
        aadOffset: Int,
        aadLength: Int,
        sealed: ByteArray,
        sealedOffset: Int,
        sealedLength: Int,
        destination: ByteArray,
        destinationOffset: Int,
    ): Int {
        val plainLength = sealedLength - 16
        if (sealedLength < 16 || sealedOffset < 0 || sealedLength > sealed.size - sealedOffset ||
            destinationOffset < 0 || plainLength > destination.size - destinationOffset ||
            aadOffset < 0 || aadLength < 0 || aadLength > aad.size - aadOffset
        ) {
            throw BadPaddingException("ChaCha20-Poly1305 plaintext does not fit")
        }

        nativeNote.set(null)
        val state = platformState.get()
        if (state != null) {
            try {
                val cipher = state.cipher
                cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
                if (aadLength > 0) cipher.updateAAD(aad, aadOffset, aadLength)
                val written = cipher.doFinal(sealed, sealedOffset, sealedLength, destination, destinationOffset)
                state.implementation = cipher.provider.name
                return written
            } catch (failure: GeneralSecurityException) {
                if (failure.javaClass.name == "javax.crypto.AEADBadTagException") throw failure
            }
        }
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), MAC_BITS, nonce))
        if (aadLength > 0) cipher.processAADBytes(aad, aadOffset, aadLength)
        val written = cipher.processBytes(sealed, sealedOffset, sealedLength, destination, destinationOffset)
        val finalized = try {
            cipher.doFinal(destination, destinationOffset + written)
        } catch (error: org.bouncycastle.crypto.InvalidCipherTextException) {
            destination.fill(0, destinationOffset, destinationOffset + plainLength)
            throw error
        }
        state?.implementation = "BouncyCastle"
        return written + finalized
    }

    private fun openNative(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray {
        val plain = NativeChaCha.nativeOpen(key, nonce, aad, sealed)
            ?: throw BadPaddingException("ChaCha20-Poly1305 tag mismatch")
        nativeNote.set("native")
        return plain
    }

    private fun retainedDirect(slot: ThreadLocal<ByteBuffer?>, size: Int): ByteBuffer {
        var buffer = slot.get()
        if (buffer == null || buffer.capacity() < size) {
            buffer = ByteBuffer.allocateDirect(size)
            if (size <= MAX_RETAINED_BUFFER) slot.set(buffer)
        }
        buffer.clear()
        buffer.limit(size)
        return buffer
    }

    /**
     * Null when the platform has no ChaCha20-Poly1305 or refuses this use of it (a desktop JDK rejects
     * reusing a key and nonce for encryption, which tests do); a failed tag still throws.
     */
    internal fun platformChacha(
        mode: Int,
        key: ByteArray,
        nonce: ByteArray,
        input: ByteArray,
        aad: ByteArray,
        useDirectBuffers: Boolean = com.shihab.diplay.compat.realSdkInt() >= 31,
    ): ByteArray? {
        val state = platformState.get() ?: return null
        return try {
            val cipher = state.cipher
            cipher.init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
            if (aad.isNotEmpty()) cipher.updateAAD(aad)
            if (!useDirectBuffers) return cipher.doFinal(input).also { state.implementation = cipher.provider.name }
            val source = sized(state.input, input.size).also {
                if (it.capacity() <= MAX_RETAINED_BUFFER) state.input = it
            }
            source.put(input).flip()
            val target = sized(state.output, cipher.getOutputSize(input.size).coerceAtLeast(0)).also {
                if (it.capacity() <= MAX_RETAINED_BUFFER) state.output = it
            }
            val written = cipher.doFinal(source, target)
            target.flip()
            ByteArray(written).also { target.get(it); state.implementation = cipher.provider.name }
        } catch (failure: GeneralSecurityException) {
            // AEADBadTagException is API 21+; never reference it directly or Dalvik on
            // KitKat (API 19) fails to verify this class (VerifyError) and crashes at startup.
            if (failure.javaClass.name == "javax.crypto.AEADBadTagException") throw failure
            null
        }
    }

    /** [buffer], or a larger direct one, cleared and limited to [size]. */
    private fun sized(buffer: ByteBuffer, size: Int): ByteBuffer =
        (if (buffer.capacity() >= size) buffer else ByteBuffer.allocateDirect(
            if (size > MAX_RETAINED_BUFFER) size else maxOf(size, buffer.capacity() * 2).coerceAtMost(MAX_RETAINED_BUFFER),
        ))
            .apply { clear(); limit(size) }

    internal fun chachaSealBouncyCastle(
        key: ByteArray,
        nonce: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), MAC_BITS, nonce, aad))
        val output = ByteArray(cipher.getOutputSize(plaintext.size))
        val length = cipher.processBytes(plaintext, 0, plaintext.size, output, 0)
        cipher.doFinal(output, length)
        return output
    }

    internal fun chachaOpenBouncyCastle(
        key: ByteArray,
        nonce: ByteArray,
        ciphertextAndTag: ByteArray,
        aad: ByteArray = ByteArray(0),
    ): ByteArray {
        val cipher = ChaCha20Poly1305()
        cipher.init(false, AEADParameters(KeyParameter(key), MAC_BITS, nonce, aad))
        val output = ByteArray(cipher.getOutputSize(ciphertextAndTag.size))
        val processed = cipher.processBytes(ciphertextAndTag, 0, ciphertextAndTag.size, output, 0)
        val finalized = cipher.doFinal(output, processed)
        val outputLength = processed + finalized
        return if (outputLength == output.size) output else output.copyOf(outputLength)
    }

    /** 12-byte nonce: four zero bytes followed by an eight-byte little-endian counter. */
    fun nonce64(counter: Long): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        fillNonce64(nonce, counter)
        return nonce
    }

    private fun reusableNonce64(counter: Long): ByteArray = frameNonce.get()!!.also { fillNonce64(it, counter) }

    private fun fillNonce64(nonce: ByteArray, counter: Long) {
        var value = counter
        for (index in 4 until NONCE_SIZE) {
            nonce[index] = value.toByte()
            value = value ushr 8
        }
    }

    /** 12-byte nonce from an eight-byte ASCII label placed after four zero bytes. */
    fun nonceLabel(label: String): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        val ascii = label.asciiBytes()
        ascii.copyInto(nonce, 4, 0, minOf(ascii.size, LABEL_SIZE))
        return nonce
    }

    private fun digest(digest: Digest, parts: Array<out ByteArray>): ByteArray {
        for (part in parts) digest.update(part, 0, part.size)
        val output = ByteArray(digest.digestSize)
        digest.doFinal(output, 0)
        return output
    }
}
