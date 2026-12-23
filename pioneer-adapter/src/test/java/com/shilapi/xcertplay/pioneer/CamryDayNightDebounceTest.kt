package com.shilapi.xcertplay.pioneer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CamryDayNightDebounceTest {
    @Test
    fun ignoresBriefShadowFlickerUnderOverpassAndCommitsSustainedChange() {
        val debounce = CamryDayNightDebounce(debounceMs = 2800L)
        assertFalse(debounce.onSensorReading(rawNight = false, nowMs = 0L))
        // Brief tree shadow (1500 ms) -> stays light
        assertFalse(debounce.onSensorReading(rawNight = true, nowMs = 1000L))
        assertFalse(debounce.onSensorReading(rawNight = true, nowMs = 2500L))
        // Exits shadow -> pending reset
        assertFalse(debounce.onSensorReading(rawNight = false, nowMs = 2600L))
        // Enters tunnel (sustained >= 2800 ms) -> commits dark
        assertFalse(debounce.onSensorReading(rawNight = true, nowMs = 5000L))
        assertTrue(debounce.onSensorReading(rawNight = true, nowMs = 7800L))
    }

    @Test
    fun respectsManualLightAndDarkOverrides() {
        val debounce = CamryDayNightDebounce()
        assertFalse(debounce.onSensorReading(rawNight = true, nowMs = 0L, override = CamryDayNightOverride.FORCE_LIGHT))
        assertTrue(debounce.onSensorReading(rawNight = false, nowMs = 0L, override = CamryDayNightOverride.FORCE_DARK))
    }
}
