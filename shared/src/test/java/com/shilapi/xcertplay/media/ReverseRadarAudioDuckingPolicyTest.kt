package com.shilapi.xcertplay.media

import org.junit.Assert.assertEquals
import org.junit.Test

class ReverseRadarAudioDuckingPolicyTest {
    @Test
    fun ducksOnReverseAndRestoresOnExit() {
        val policy = ReverseRadarAudioDuckingPolicy(enabledProvider = { true }, dspBypassProvider = { false })
        assertEquals(ReverseAudioDuckingAction.DUCK_OR_PAUSE, policy.onReverseStateChanged(inReverse = true, mediaCurrentlyPlaying = true))
        assertEquals(ReverseAudioDuckingAction.NONE, policy.onReverseStateChanged(inReverse = true, mediaCurrentlyPlaying = false))
        assertEquals(ReverseAudioDuckingAction.RESTORE, policy.onReverseStateChanged(inReverse = false, mediaCurrentlyPlaying = false))
        assertEquals(ReverseAudioDuckingAction.NONE, policy.onReverseStateChanged(inReverse = false, mediaCurrentlyPlaying = true))
    }

    @Test
    fun doesNothingInDspBypassMode() {
        val policy = ReverseRadarAudioDuckingPolicy(enabledProvider = { true }, dspBypassProvider = { true })
        assertEquals(ReverseAudioDuckingAction.NONE, policy.onReverseStateChanged(inReverse = true, mediaCurrentlyPlaying = true))
        assertEquals(ReverseAudioDuckingAction.NONE, policy.onReverseStateChanged(inReverse = false, mediaCurrentlyPlaying = false))
    }
}
