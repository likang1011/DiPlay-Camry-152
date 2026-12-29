package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketAddress
import java.util.concurrent.atomic.AtomicInteger

class NtpClockBackoffTest {
    private class FailingReceiveSocket(
        private val attempts: AtomicInteger,
    ) : DatagramSocket(null as SocketAddress?) {
        override fun receive(p: DatagramPacket) {
            attempts.incrementAndGet()
            throw IOException("simulated receive failure")
        }
    }

    @Test
    fun receiveErrorsBackOffInsteadOfTightSpinning() {
        val attempts = AtomicInteger()
        val clock = NtpClock(
            receiveErrorBackoffMs = 40L,
            socketFactory = { FailingReceiveSocket(attempts) },
        )
        try {
            clock.listen()
            Thread.sleep(130L)
            val count = attempts.get()
            assertTrue("expected backoff to prevent spinning, got $count attempts", count in 1..9)
        } finally {
            clock.close()
        }
    }

    @Test
    fun closeInterruptsBackoffSleepAndStopsReceiverPromptly() {
        val attempts = AtomicInteger()
        val clock = NtpClock(
            receiveErrorBackoffMs = 5_000L,
            socketFactory = { FailingReceiveSocket(attempts) },
        )
        clock.listen()
        val waitStart = System.currentTimeMillis()
        while (attempts.get() == 0 && System.currentTimeMillis() - waitStart < 500L) {
            Thread.sleep(5L)
        }
        assertTrue("receiver should have attempted receive at least once", attempts.get() >= 1)

        val receiverField = NtpClock::class.java.getDeclaredField("receiver").apply { isAccessible = true }
        val receiver = receiverField.get(clock) as Thread
        val closeStart = System.nanoTime()
        clock.close()
        receiver.join(500L)
        val elapsedMs = (System.nanoTime() - closeStart) / 1_000_000L
        assertTrue("receiver thread should terminate promptly on close, alive=${receiver.isAlive}", !receiver.isAlive)
        assertTrue("close should interrupt 5s backoff promptly, took ${elapsedMs}ms", elapsedMs < 500L)
    }
}
