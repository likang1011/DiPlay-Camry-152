package com.shilapi.xcertplay.airplay

import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Single reader and single decrypt worker. Reservations include reads and in-flight decryption. */
internal class ScreenInbox<T : Any>(
    private val limit: Int = 16,
    private val budget: Int = 4 * 1024 * 1024,
    private val sizeOf: (T) -> Int,
) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val pending = ArrayDeque<T>()
    private var count = 0
    private var bytes = 0L
    private var ended = false
    val size get() = lock.withLock { pending.size }

    fun read(size: Int, produce: () -> T?): Boolean {
        require(size >= 0)
        lock.withLock {
            while (!ended && count > 0 && (count >= limit || bytes + size > budget)) changed.await()
            if (ended) return false
            count++
            bytes += size
        }
        var committed = false
        try {
            val item = produce() ?: return false
            lock.withLock {
                if (ended) return false
                pending.addLast(item)
                committed = true
                changed.signalAll()
            }
            return true
        } finally {
            if (!committed) release(size)
        }
    }

    fun consume(process: (T) -> Unit): Boolean {
        val item = lock.withLock {
            while (!ended && pending.isEmpty()) changed.await()
            pending.pollFirst() ?: return false
        }
        try {
            process(item)
        } finally {
            release(sizeOf(item))
        }
        return true
    }

    private fun release(size: Int) = lock.withLock {
        count--
        bytes -= size
        changed.signalAll()
    }

    fun finish(cancel: Boolean) = lock.withLock {
        ended = true
        if (cancel) while (pending.isNotEmpty()) release(sizeOf(pending.removeFirst()))
        changed.signalAll()
    }
}
