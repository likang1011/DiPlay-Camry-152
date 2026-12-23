package com.shilapi.xcertplay.pioneer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Acceptance test D-A9: verifies all 4 privileged chains degrade silently with zero crashes,
 * zero error dialogs, accurate state transitions, and clear Chinese diagnostic text under
 * DENIED / TIMEOUT / EXCEPTION outcomes.
 */
class PioneerRootDegradationPolicyTest {
    @Test
    fun allFourChainsDegradeSafelyOnDeniedTimeoutAndException() {
        val failures: List<() -> RootDispatchOutcome> = listOf(
            { RootDispatchOutcome.DENIED },
            { RootDispatchOutcome.TIMEOUT },
            { throw SecurityException("152 firmware rejected pfilesdoperator") },
        )

        val expectedFallback = mapOf(
            PrivilegedChain.HUD_FRIDA_FILTER to DegradedChainState.FALLBACK_DIRECT,
            PrivilegedChain.USB_SILENT_PERMISSION to DegradedChainState.FALLBACK_USB_ACCESSIBILITY_OR_DIALOG,
            PrivilegedChain.TENCENT_MAP_TOGGLE to DegradedChainState.TENCENT_READ_ONLY_HINT,
            PrivilegedChain.IDLE_AMAP_HIBERNATE to DegradedChainState.AMAP_DIAGNOSTIC_HINT_ONLY,
        )

        for ((chain, expectedState) in expectedFallback) {
            for (failure in failures) {
                val decision = PioneerRootDegradationPolicy.evaluate(chain, failure)
                assertEquals(expectedState, decision.state)
                assertFalse("Must never show error dialog on $chain", decision.showErrorDialog)
                assertFalse("Must never block CarPlay on $chain", decision.blocksCarPlay)
                assertTrue(decision.diagnosticMessageZh.isNotBlank())
                if (chain == PrivilegedChain.HUD_FRIDA_FILTER) {
                    assertEquals(PioneerRootDegradationPolicy.FALLBACK_HUD_REFRESH_THROTTLE_MS, decision.refreshThrottleMs)
                }
            }
        }
    }
}
