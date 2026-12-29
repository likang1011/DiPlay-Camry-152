package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class CamryPreferencesBackupTest {
    @Test
    fun roundTripsAllCamryPreferencesCleanly() {
        val original = CamryPreferencesBackup(
            audioMode = "hifi_dsp_bluetooth",
            dspSilentHold401Slot = true,
            videoFps = 25,
            widthPhysicalMm = 205,
            usbChargingCurrent = "one_amp",
            voiceKeyMode = "long_press_siri",
            hudFilterEnabled = true,
            dayNightOverride = "force_dark",
            reverseAudioDuckingEnabled = true,
            hideShortcutBar = true,
        )
        val restored = CamryPreferencesBackup.fromJson(original.toJson())
        assertEquals(original, restored)
    }
}
