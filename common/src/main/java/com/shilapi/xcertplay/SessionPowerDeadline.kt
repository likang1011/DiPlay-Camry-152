package com.shilapi.xcertplay

/** Main-thread only. Repeated OFF broadcasts must never extend the original deadline. */
internal class SessionPowerDeadline {
    private var deadline: Long? = null

    fun screenOff(now: Long): Long? {
        if (deadline != null) return null
        deadline = now + GRACE_MS
        return GRACE_MS
    }

    // Handler time pauses in suspend. Check elapsed time again on wake.
    fun screenOn(now: Long): Boolean {
        val expired = deadline?.let { now >= it } ?: false
        deadline = null
        return expired
    }

    private companion object {
        const val GRACE_MS = 20_000L
    }
}
