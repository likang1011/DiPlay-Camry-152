package com.shilapi.xcertplay.vehicle.adapters.pioneer

import com.shilapi.xcertplay.vehicle.api.NowPlayingSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.Callable
import java.util.concurrent.Delayed
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class CeamInstrumentMediaSinkTest {
    private class ManualScheduler : AbstractExecutorService(), ScheduledExecutorService {
        data class Task(val runnable: Runnable, val delayMs: Long, var cancelled: Boolean = false, var ran: Boolean = false)

        val tasks = mutableListOf<Task>()

        override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
            val task = Task(command, unit.toMillis(delay))
            tasks += task
            return object : ScheduledFuture<Any?> {
                override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
                    task.cancelled = true
                    return true
                }
                override fun isCancelled() = task.cancelled
                override fun isDone() = task.ran || task.cancelled
                override fun get(): Any? = null
                override fun get(timeout: Long, unit: TimeUnit): Any? = null
                override fun getDelay(unit: TimeUnit) = 0L
                override fun compareTo(other: Delayed) = 0
            }
        }

        fun runNext(): Boolean {
            val next = tasks.firstOrNull { !it.cancelled && !it.ran } ?: return false
            next.ran = true
            next.runnable.run()
            return true
        }

        override fun <V> schedule(callable: Callable<V>, delay: Long, unit: TimeUnit) = throw UnsupportedOperationException()
        override fun scheduleAtFixedRate(command: Runnable, initialDelay: Long, period: Long, unit: TimeUnit) = throw UnsupportedOperationException()
        override fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit) = throw UnsupportedOperationException()
        override fun shutdown() {}
        override fun shutdownNow(): List<Runnable> = emptyList()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
        override fun execute(command: Runnable) { command.run() }
    }

    @Test
    fun activeSingleSlotRetryRecoversSameSongWithMonotonicClock() {
        var nowMs = 1_000L
        val scheduler = ManualScheduler()
        val calls = mutableListOf<String>()
        var failCount = 1
        val sink = CeamInstrumentMediaSink(
            report = {},
            clockMs = { nowMs },
            externalScheduler = scheduler,
            invoker = { snap ->
                calls += snap.title
                if (failCount > 0) {
                    failCount--
                    false
                } else {
                    true
                }
            },
        )
        val song = NowPlayingSnapshot(title = "Track A", artist = "Artist", album = "Album")
        assertFalse(sink.publish(song))
        assertEquals(listOf("Track A"), calls)
        assertEquals(1, scheduler.tasks.size)
        assertEquals(2_000L, scheduler.tasks[0].delayMs)

        // Same song called before backoff expires is skipped without extra Binder call.
        nowMs = 2_000L
        assertFalse(sink.publish(song))
        assertEquals(1, calls.size)

        // Active scheduled retry fires without any new metadata event and recovers Track A.
        nowMs = 3_000L
        assertTrue(scheduler.runNext())
        assertEquals(listOf("Track A", "Track A"), calls)
        assertTrue(sink.publish(song)) // Cached as lastText, no duplicate send.
        assertEquals(2, calls.size)
        sink.close()
        assertEquals(listOf("Track A", "Track A", ""), calls)
    }

    @Test
    fun trackSwitchCancelsPreviousPendingRetryAndCloseStopsFutureRetries() {
        var nowMs = 1_000L
        val scheduler = ManualScheduler()
        val calls = mutableListOf<String>()
        val sink = CeamInstrumentMediaSink(
            report = {},
            clockMs = { nowMs },
            externalScheduler = scheduler,
            invoker = { snap ->
                calls += snap.title
                snap.title == "Track B"
            },
        )
        assertFalse(sink.publish(NowPlayingSnapshot(title = "Track A")))
        assertEquals(1, scheduler.tasks.size)
        assertTrue(sink.publish(NowPlayingSnapshot(title = "Track B")))
        assertTrue(scheduler.tasks[0].cancelled)
        assertFalse(scheduler.runNext())
        assertEquals(listOf("Track A", "Track B"), calls)

        assertFalse(sink.publish(NowPlayingSnapshot(title = "Track C")))
        assertEquals(2, scheduler.tasks.size)
        sink.close()
        assertTrue(scheduler.tasks[1].cancelled)
        assertFalse(scheduler.runNext())
    }

    @Test
    fun classNotFoundStopsRetryingPermanently() {
        val scheduler = ManualScheduler()
        var invocations = 0
        val sink = CeamInstrumentMediaSink(
            report = {},
            clockMs = { 1_000L },
            externalScheduler = scheduler,
            invoker = {
                invocations++
                throw InvocationTargetException(ClassNotFoundException("MeterServiceController"))
            },
        )
        assertFalse(sink.publish(NowPlayingSnapshot(title = "Track A")))
        assertFalse(sink.publish(NowPlayingSnapshot(title = "Track B")))
        assertEquals(1, invocations)
        assertTrue(scheduler.tasks.isEmpty())
    }
}
