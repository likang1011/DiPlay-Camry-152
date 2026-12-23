package com.shilapi.xcertplay.pioneer

/**
 * 12V battery drain protection contract (D-A10 / D-C19):
 * - Zero background PARTIAL_WAKE_LOCK allowed.
 * - Within 30 s of ACTION_SCREEN_OFF, ACC power-off, or USB disconnect, every polling timer,
 *   socket, USB I/O thread, and foreground service MUST be torn down.
 */
class PowerDrainTeardownGuard(
    private val teardownDeadlineMs: Long = MAX_TEARDOWN_WINDOW_MS,
) {
    private var disconnectedAtMs: Long? = null
    private var tornDown = false

    fun onActiveSession() {
        disconnectedAtMs = null
        tornDown = false
    }

    fun onScreenOffOrUsbDisconnect(nowMs: Long) {
        if (disconnectedAtMs == null) disconnectedAtMs = nowMs
    }

    fun shouldForceTeardown(nowMs: Long): Boolean {
        val start = disconnectedAtMs ?: return false
        if (tornDown) return false
        if (nowMs - start >= teardownDeadlineMs) {
            tornDown = true
            return true
        }
        return false
    }

    companion object {
        const val MAX_TEARDOWN_WINDOW_MS = 30_000L
    }
}
