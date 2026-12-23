package com.shilapi.xcertplay.airplay

import com.shilapi.xcertplay.network.UserspaceLwip
import java.nio.ByteBuffer

/**
 * ChaCha20-Poly1305 through the bundled Conscrypt BoringSSL AEAD, skipping
 * javax.crypto.Cipher. On i.MX6Q Cortex-A9 EVP_AEAD_CTX_open reaches ~66 MB/s.
 */
internal object NativeChacha {
    private val used = object : ThreadLocal<Boolean>() {
        override fun initialValue() = false
    }
    private val nativeAvailable: Boolean by lazy { UserspaceLwip.ensureLoaded() }

    private val comparison: String by lazy {
        if (nativeAvailable) nativeCompare() else "JniCompare selected=disabled reason=library"
    }

    fun comparisonReport(): String = comparison

    val implementation: String?
        get() = if (used.get() == true) "ConscryptAEAD/" + comparison.substringAfter("selected=").substringBefore(" ") else null

    fun open(key: ByteArray, nonce: ByteArray, input: ByteArray, aad: ByteArray): ByteArray? =
        invoke { nativeOpen(key, nonce, input, aad) }

    /**
     * Zero-allocation in-place decryption directly on a [ByteBuffer.isDirect] buffer.
     * Returns decrypted plaintext length, or -1 if native path is unavailable.
     */
    fun openDirectInPlace(
        key: ByteArray,
        nonce: ByteArray,
        directBuffer: ByteBuffer,
        offset: Int,
        length: Int,
        aad: ByteArray = ByteArray(0),
    ): Int {
        if (!prepare() || !directBuffer.isDirect || offset < 0 || length < 16) return -1
        val outLen = nativeOpenDirectInPlace(key, nonce, directBuffer, offset, length, aad)
        if (outLen >= 0) used.set(true)
        return outLen
    }

    fun seal(key: ByteArray, nonce: ByteArray, input: ByteArray, aad: ByteArray): ByteArray? =
        invoke { nativeSeal(key, nonce, input, aad) }

    private val selfTestResult: String by lazy {
        if (prepare()) nativeSelfTest() + " | " + comparison else "fail native-unavailable | " + comparison
    }

    fun selfTest(): String = selfTestResult

    private inline fun invoke(call: () -> ByteArray?): ByteArray? {
        if (!prepare()) return null
        val output = call() ?: return null
        used.set(true)
        return output
    }

    private fun prepare(): Boolean = nativeAvailable && !comparison.contains("selected=disabled")

    @JvmStatic private external fun nativeOpen(key: ByteArray, nonce: ByteArray, input: ByteArray, aad: ByteArray): ByteArray?
    @JvmStatic private external fun nativeOpenDirectInPlace(
        key: ByteArray,
        nonce: ByteArray,
        directBuffer: ByteBuffer,
        offset: Int,
        length: Int,
        aad: ByteArray,
    ): Int
    @JvmStatic private external fun nativeSeal(key: ByteArray, nonce: ByteArray, input: ByteArray, aad: ByteArray): ByteArray?
    @JvmStatic private external fun nativeSelfTest(): String
    @JvmStatic private external fun nativeCompare(): String
}
