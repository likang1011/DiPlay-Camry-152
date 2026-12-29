package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionPowerDeadlineTest {
    @Test fun briefScreenOffCancelsAndAllowsAnotherCycle() {
        val power = SessionPowerDeadline()
        assertFalse(power.screenOn(0))
        assertEquals(20_000L, power.screenOff(10))
        assertFalse(power.screenOn(20_009))
        assertEquals(20_000L, power.screenOff(21_000))
        assertTrue(power.screenOn(41_000))
    }

    @Test fun repeatedOffAndDeepSleepDoNotRenewGrace() {
        val power = SessionPowerDeadline()
        power.screenOff(0)
        assertNull(power.screenOff(19_999))
        assertTrue(power.screenOn(60_000))
        assertFalse(power.screenOn(60_001))
    }

    @Test fun usbRoleSwitchGraceIsBoundedAndClearedOnDataOpen() {
        val power = SessionPowerDeadline()
        assertEquals(10_000L, power.usbDetachedBeforeDataPath(1_000L))
        assertNull(power.usbDetachedBeforeDataPath(5_000L))
        assertFalse(power.isRoleSwitchExpired(10_999L))
        assertTrue(power.isRoleSwitchExpired(11_000L))
        assertFalse(power.isRoleSwitchExpired(11_001L))

        assertEquals(10_000L, power.usbDetachedBeforeDataPath(20_000L))
        power.dataPathOpened()
        assertFalse(power.isRoleSwitchExpired(35_000L))
    }
}
