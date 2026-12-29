package com.shilapi.xcertplay.media

internal fun copyNetworkPcm16(source: ByteArray, offset: Int, target: ByteArray, length: Int) {
    for (i in 0 until length step 2) {
        target[i] = source[offset + i + 1]
        target[i + 1] = source[offset + i]
    }
}

/** One converter per audio worker. Only the returned prefix is valid until the next call. */
internal class StereoPcmConverter(private val rate: Int, private val channels: Int) {
    init {
        require(rate > 0 && channels in 1..2)
    }

    var output = ByteArray(0)
        private set

    private var previousLeft = 0
    private var previousRight = 0
    // Distance from the previous input frame to the next output, measured in 1/48000 frames.
    // Emit the first sample exactly, then wait for both interpolation endpoints across packets.
    private var phase = 48_000L

    fun convert(data: ByteArray, offset: Int, length: Int): Int {
        val stride = channels * 2
        val frames = length / stride
        val required = ((frames * 48_000L + rate - 1) / rate) * 4
        require(required <= Int.MAX_VALUE)
        if (required > output.size) output = ByteArray(required.toInt())
        var written = 0
        var index = offset
        repeat(frames) {
            val left = sample(data, index)
            val right = if (channels == 1) left else sample(data, index + 2)
            while (phase <= 48_000L) {
                val l = interpolate(previousLeft, left)
                val r = if (channels == 1) l else interpolate(previousRight, right)
                output[written++] = l.toByte()
                output[written++] = (l shr 8).toByte()
                output[written++] = r.toByte()
                output[written++] = (r shr 8).toByte()
                phase += rate
            }
            phase -= 48_000L
            previousLeft = left
            previousRight = right
            index += stride
        }
        return written
    }

    private fun interpolate(a: Int, b: Int): Int =
        if (phase == 48_000L) b else a + ((b - a) * phase / 48_000L).toInt()

    private fun sample(data: ByteArray, index: Int): Int =
        (data[index].toInt() and 255) or (data[index + 1].toInt() shl 8)
}
