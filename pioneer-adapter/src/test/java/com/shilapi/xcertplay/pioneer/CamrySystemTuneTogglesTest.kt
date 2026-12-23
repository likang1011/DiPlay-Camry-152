package com.shilapi.xcertplay.pioneer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CamrySystemTuneTogglesTest {
    @Test
    fun neverForceStopsAmapWhenNotConfirmedIdle() {
        var called = false
        val decision = CamrySystemTuneToggles.hibernateIdleAmapIfSafe(amapConfirmedIdle = false) {
            called = true
            RootDispatchOutcome.SUCCESS
        }
        assertFalse(called)
        assertEquals(DegradedChainState.AMAP_DIAGNOSTIC_HINT_ONLY, decision.state)
        assertFalse(decision.showErrorDialog)
    }

    @Test
    fun usesForceStopNeverDisableForIdleAmapAndDegradesOnDeny() {
        var capturedCmd = ""
        val decision = CamrySystemTuneToggles.hibernateIdleAmapIfSafe(amapConfirmedIdle = true) { cmd ->
            capturedCmd = cmd
            RootDispatchOutcome.DENIED
        }
        assertEquals("am force-stop ${CamrySystemTuneToggles.PKG_AMAP_AUTO}", capturedCmd)
        assertEquals(DegradedChainState.AMAP_DIAGNOSTIC_HINT_ONLY, decision.state)
        assertFalse(decision.blocksCarPlay)
    }
}
