package com.shilapi.xcertplay.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreescaleNoReorderSessionPolicyTest {
    @Test
    fun matchesFreescaleByResolvedNameOnlyWhenTunedAndAllowed() {
        val policy = FreescaleNoReorderSessionPolicy()
        assertTrue(policy.shouldApply(tuned = true, codecName = "OMX.Freescale.std.decoder.avc.v3.hw-based"))
        assertTrue(policy.shouldApply(tuned = true, codecName = "omx.freescale.avc"))
        assertFalse(policy.shouldApply(tuned = false, codecName = "OMX.Freescale.std.decoder.avc.v3.hw-based"))
        assertFalse(policy.shouldApply(tuned = true, codecName = "OMX.qcom.video.decoder.avc"))
        assertFalse(policy.shouldApply(tuned = true, codecName = null))
    }

    @Test
    fun runtimeFailureDisablesOnlyForActiveRealCodecErrors() {
        val policy = FreescaleNoReorderSessionPolicy()
        // Ignore surface lifecycle and non-IllegalStateException failures.
        assertFalse(policy.onRuntimeCodecFailure(true, "SurfaceChanged", true, true, IllegalStateException("surface")))
        assertFalse(policy.onRuntimeCodecFailure(true, "DetachSurface", true, true, IllegalStateException("detach")))
        assertFalse(policy.onRuntimeCodecFailure(true, "Frame", false, true, IllegalStateException("stopping")))
        assertFalse(policy.onRuntimeCodecFailure(true, "Frame", true, false, IllegalStateException("no surface")))
        assertFalse(policy.onRuntimeCodecFailure(true, "Frame", true, true, IllegalArgumentException("bad input")))
        assertFalse(policy.onRuntimeCodecFailure(false, "Frame", true, true, IllegalStateException("no reorder off")))
        assertTrue(policy.allowed)

        // Genuine runtime IllegalStateException disables for this session only.
        assertTrue(policy.onRuntimeCodecFailure(true, "Frame", true, true, IllegalStateException("codec failed")))
        assertFalse(policy.allowed)
        assertFalse(policy.shouldApply(tuned = true, codecName = "OMX.Freescale.std.decoder.avc.v3.hw-based"))
        assertFalse(policy.disableForSession())

        // A new session starts fresh.
        val nextSession = FreescaleNoReorderSessionPolicy()
        assertTrue(nextSession.allowed)
        assertTrue(nextSession.shouldApply(tuned = true, codecName = "OMX.Freescale.std.decoder.avc.v3.hw-based"))
    }
}
