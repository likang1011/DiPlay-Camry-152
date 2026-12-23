package com.shilapi.xcertplay.media

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CamryAudioModePolicyTest {
    @Test
    fun dspBypassSkipsAudioStackAndDoesNotSteal401ByDefault() {
        val plan = CamryAudioModePolicy.resolve(CamryAudioMode.HIFI_DSP_BLUETOOTH)
        assertTrue(plan.disableAudioOutput)
        assertTrue(plan.displayOnlyMediaSession)
        assertFalse(plan.initializeAudioStack)
        assertFalse(plan.requestHeadUnit401Focus)
        assertFalse(plan.silentHold401Slot)
        assertTrue(plan.callsUseCarBluetoothHfp)
        assertFalse(plan.audioClockTrimEnabled)
    }

    @Test
    fun dspOptionalSilent401HoldStillKeepsAudioStackOff() {
        val plan = CamryAudioModePolicy.resolve(CamryAudioMode.HIFI_DSP_BLUETOOTH, dspSilentHold401Slot = true)
        assertTrue(plan.disableAudioOutput)
        assertFalse(plan.initializeAudioStack)
        assertTrue(plan.silentHold401Slot)
    }

    @Test
    fun headUnit401EnablesFullAudioStackWithoutWiredClockTrim() {
        val plan = CamryAudioModePolicy.resolve(CamryAudioMode.HEAD_UNIT_401)
        assertFalse(plan.disableAudioOutput)
        assertTrue(plan.initializeAudioStack)
        assertTrue(plan.requestHeadUnit401Focus)
        assertFalse(plan.audioClockTrimEnabled)
    }
}
