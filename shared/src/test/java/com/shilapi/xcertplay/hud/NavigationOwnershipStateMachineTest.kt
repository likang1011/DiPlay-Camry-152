package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.platform.HudDeliveryMode
import com.shilapi.xcertplay.platform.NavigationOwnershipState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationOwnershipStateMachineTest {
    private fun sampleCarPlay(ts: Long) = NavigationInfo(
        source = NavigationSource.CARPLAY,
        maneuver = 2,
        maneuverDistanceMeters = 350,
        currentRoadName = "天河路",
        nextRoadName = "体育西路",
        currentSpeedKmh = 42.5f,
        speedLimitKmh = null,
        remainingDistanceMeters = 4200,
        remainingTimeSeconds = 600,
        destinationName = "广州南站",
        timestamp = ts,
        validity = true,
    )

    @Test
    fun yieldsWhenAmapIsActiveOrUnknown() {
        val sm = NavigationOwnershipStateMachine()
        sm.onAmapStateChanged(NavigationOwnershipState.ACTIVE)
        val activeRes = sm.evaluate(sampleCarPlay(1000L), 1100L, fridaFilterActive = true)
        assertTrue(activeRes is HudDispatchDecision.YieldToExternal)

        sm.onAmapStateChanged(NavigationOwnershipState.UNKNOWN)
        val unknownRes = sm.evaluate(sampleCarPlay(1000L), 1100L, fridaFilterActive = true)
        assertTrue(unknownRes is HudDispatchDecision.YieldToExternal)
    }

    @Test
    fun switchesBetweenFilterActiveAndFallbackDirectAndClearsOnTimeout() {
        val sm = NavigationOwnershipStateMachine(freshnessTimeoutMs = 5_000L)
        sm.onAmapStateChanged(NavigationOwnershipState.IDLE)

        val d1 = sm.evaluate(sampleCarPlay(1000L), 1500L, fridaFilterActive = false) as HudDispatchDecision.WriteCarPlay
        assertEquals(HudDeliveryMode.FALLBACK_DIRECT, d1.mode)
        assertNull(d1.info.speedLimitKmh)

        val d2 = sm.evaluate(sampleCarPlay(1000L), 7000L, fridaFilterActive = false) as HudDispatchDecision.ClearDisplay
        assertTrue(d2.callOnMapExit)
        assertEquals("", d2.clearFrame.currentRoadName)
        assertEquals(0, d2.clearFrame.maneuverDistanceMeters)
    }
}
