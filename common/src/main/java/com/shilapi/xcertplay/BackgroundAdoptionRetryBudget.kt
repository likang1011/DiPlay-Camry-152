package com.shilapi.xcertplay

/**
 * Single-task deadline budget for adopting an already-running background session.
 * Prevents indefinite 500 ms wake-ups on the main thread when adoption stays blocked.
 */
internal class BackgroundAdoptionRetryBudget(
    private val timeoutMillis: Long = TIMEOUT_MILLIS,
    private val maxRetries: Int = MAX_RETRIES,
) {
    private var startedAtElapsedMillis: Long? = null
    var retries: Int = 0
        private set

    fun canRetry(nowElapsedMillis: Long): Boolean {
        val started = startedAtElapsedMillis ?: nowElapsedMillis.also { startedAtElapsedMillis = it }
        if (nowElapsedMillis - started >= timeoutMillis || retries >= maxRetries) return false
        retries += 1
        return true
    }

    fun reset() {
        startedAtElapsedMillis = null
        retries = 0
    }

    companion object {
        const val TIMEOUT_MILLIS = 30_000L
        const val MAX_RETRIES = 60
    }
}
