package com.shilapi.xcertplay.media

import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue

/**
 * Fixed-size ring pool of direct ByteBuffers for zero-allocation video frame decryption
 * (paired with [com.shilapi.xcertplay.airplay.NativeChacha.openDirectInPlace]) and
 * direct Annex-B staging into MediaCodec input buffers on i.MX6Q Cortex-A9.
 */
internal class DirectFrameRingPool(
    slotCount: Int = DEFAULT_SLOT_COUNT,
    private val slotCapacityBytes: Int = DEFAULT_SLOT_CAPACITY_BYTES,
) {
    private val available = ArrayBlockingQueue<ByteBuffer>(slotCount)

    init {
        require(slotCount > 0) { "slotCount must be positive" }
        require(slotCapacityBytes >= 4096) { "slotCapacityBytes too small" }
        repeat(slotCount) {
            available.offer(ByteBuffer.allocateDirect(slotCapacityBytes))
        }
    }

    /** Borrows a cleared direct buffer of at least [minBytes]; falls back to temporary direct allocation if oversized. */
    fun acquire(minBytes: Int): ByteBuffer {
        if (minBytes <= slotCapacityBytes) {
            val pooled = available.poll()
            if (pooled != null) {
                pooled.clear()
                return pooled
            }
        }
        return ByteBuffer.allocateDirect(minBytes.coerceAtLeast(slotCapacityBytes))
    }

    /** Returns a buffer to the pool if it matches the standard slot size and pool has room. */
    fun release(buffer: ByteBuffer) {
        if (!buffer.isDirect || buffer.capacity() != slotCapacityBytes) return
        buffer.clear()
        available.offer(buffer)
    }

    companion object {
        const val DEFAULT_SLOT_COUNT = 6
        const val DEFAULT_SLOT_CAPACITY_BYTES = 512 * 1024
    }
}
