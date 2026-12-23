package com.shilapi.xcertplay.pioneer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerDrainTeardownGuardTest {
    @Test
    fun enforcesFullTeardownWithin30SecondsOfDisconnect() {
        val guard = PowerDrainTeardownGuard()
        guard.onActiveSession()
        guard.onScreenOffOrUsbDisconnect(10_000L)
        assertFalse(guard.shouldForceTeardown(39_999L))
        assertTrue(guard.shouldForceTeardown(40_000L))
        assertFalse(guard.shouldForceTeardown(50_000L))
    }
}
