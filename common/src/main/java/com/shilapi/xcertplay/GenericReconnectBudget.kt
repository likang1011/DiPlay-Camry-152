package com.shilapi.xcertplay

/**
 * Bounded retry budget for generic (non-wireless-startup) session losses.
 *
 * A brief connection that drops immediately does not reset the counter; only a session that stays
 * active for [stableSessionMillis] or an explicit reset (manual retry, USB re-plug, mode or target
 * phone change) clears it.
 */
internal class GenericReconnectBudget(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val stableSessionMillis: Long = STABLE_SESSION_MILLIS,
) {
    var attempts: Int = 0
        private set
    private var activeSinceElapsedMillis: Long = 0L

    fun onSessionActive(elapsedMillis: Long) {
        activeSinceElapsedMillis = elapsedMillis.coerceAtLeast(1L)
    }

    fun onLoss(elapsedMillis: Long) {
        if (activeSinceElapsedMillis > 0L && elapsedMillis - activeSinceElapsedMillis >= stableSessionMillis) {
            attempts = 0
        }
        activeSinceElapsedMillis = 0L
    }

    fun isExhausted(): Boolean = attempts >= maxAttempts

    fun recordAttempt() {
        attempts += 1
    }

    fun reset() {
        attempts = 0
        activeSinceElapsedMillis = 0L
    }

    companion object {
        const val MAX_ATTEMPTS = 12
        const val STABLE_SESSION_MILLIS = 60_000L
    }
}
