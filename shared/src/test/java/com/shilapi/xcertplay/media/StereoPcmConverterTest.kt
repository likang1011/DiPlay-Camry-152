package com.shilapi.xcertplay.media

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class StereoPcmConverterTest {
    @Test fun swapLeavesHeaderSourceAndUnusedCapacityUntouched() {
        val source = byteArrayOf(9, 9, 1, 2, 3, 4)
        val target = ByteArray(5)
        copyNetworkPcm16(source, 2, target, 4)
        assertArrayEquals(byteArrayOf(2, 1, 4, 3, 0), target)
        assertArrayEquals(byteArrayOf(9, 9, 1, 2, 3, 4), source)
    }

    @Test fun monoInterpolatesAcrossBoundaryAndReusesBuffer() {
        val converter = StereoPcmConverter(24_000, 1)
        assertEquals(4, converter.convert(byteArrayOf(-10, -1), 0, 2))
        val buffer = converter.output
        assertEquals(8, converter.convert(byteArrayOf(10, 0), 0, 2))
        assertSame(buffer, converter.output)
        assertArrayEquals(byteArrayOf(0, 0, 0, 0, 10, 0, 10, 0), buffer)
    }

    @Test fun packetSplitsPreserveStereoAndFrameCount() {
        for (rate in listOf(16_000, 44_100, 48_000, 96_000)) {
            val data = ByteArray(40004) { (it * 31).toByte() }
            val whole = StereoPcmConverter(rate, 2)
            val length = whole.convert(data, 0, data.size)
            assertEquals((10000L * 48000 / rate + 1) * 4, length.toLong())
            val split = StereoPcmConverter(rate, 2)
            val result = ByteArrayOutputStream()
            for (offset in data.indices step 68) {
                val count = split.convert(data, offset, minOf(68, data.size - offset))
                result.write(split.output, 0, count)
            }
            assertArrayEquals(whole.output.copyOf(length), result.toByteArray())
            if (rate == 48_000) assertArrayEquals(data, result.toByteArray())
        }
    }
}
