package com.shilapi.xcertplay

/** Main-thread only. Repeated OFF/DETACHED broadcasts must never extend the original deadline. */
internal class SessionPowerDeadline {
    private var deadline: Long? = null
    private var usbRoleSwitchDeadline: Long? = null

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

    /**
     * When USB DETACHED arrives before the data path is owned, it may be either a normal iPhone
     * role switch or a genuine unplug during permission/reconnect. Start a bounded grace window
     * instead of immediately killing role switch or leaving the service alive forever.
     */
    fun usbDetachedBeforeDataPath(now: Long): Long? {
        if (usbRoleSwitchDeadline != null) return null
        usbRoleSwitchDeadline = now + ROLE_SWITCH_GRACE_MS
        return ROLE_SWITCH_GRACE_MS
    }

    fun dataPathOpened() {
        usbRoleSwitchDeadline = null
    }

    fun isRoleSwitchExpired(now: Long): Boolean {
        val target = usbRoleSwitchDeadline ?: return false
        if (now < target) return false
        usbRoleSwitchDeadline = null
        return true
    }

    private companion object {
        const val GRACE_MS = 20_000L
        const val ROLE_SWITCH_GRACE_MS = 10_000L
    }
}
