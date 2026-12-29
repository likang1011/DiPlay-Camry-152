package com.shilapi.xcertplay.airplay

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class ScreenInboxTest {
    @Test fun cancellationWakesReaderBeforeAllocationAndDropsQueuedMessages() {
        for ((first, next) in listOf(4 to 1, 5 to 0, 1 to 5, 0 to 0)) {
            val inbox = ScreenInbox<Int>(limit = if (first == 0) 1 else 16, budget = 4) { it }
            assertTrue(inbox.read(first) { first })
            val started = CountDownLatch(1)
            val allocated = CountDownLatch(1)
            val reader = thread(isDaemon = true) {
                started.countDown()
                inbox.read(next) { allocated.countDown(); next }
            }
            assertTrue(started.await(1, TimeUnit.SECONDS))
            assertFalse(allocated.await(50, TimeUnit.MILLISECONDS))
            inbox.finish(cancel = true)
            reader.join(1000)
            assertFalse(reader.isAlive)
            assertEquals(1L, allocated.count)
            assertFalse(inbox.consume { fail() })
        }
    }

    @Test(timeout = 2000) fun truncatedReadReleasesReservationAndEofDrainsInOrder() {
        val inbox = ScreenInbox<Int>(budget = 4) { it }
        assertFalse(inbox.read(5) { null })
        assertTrue(inbox.read(3) { 3 })
        assertTrue(inbox.read(1) { 1 })
        inbox.finish(cancel = false)
        val delivered = mutableListOf<Int>()
        while (inbox.consume { delivered.add(it) }) Unit
        assertEquals(listOf(3, 1), delivered)
    }
}
