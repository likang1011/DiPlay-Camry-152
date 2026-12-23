package com.shilapi.xcertplay.media

/**
 * Dual-mode audio architecture for Camry 8.5G (P-Q1 / P-Q2 Plan A):
 * - [HEAD_UNIT_401]: full CarPlay audio/mic over Pioneer 401 media slot.
 * - [HIFI_DSP_BLUETOOTH]: iPhone plays audio directly to aftermarket DSP Bluetooth;
 *   DiPlay negotiates disableAudioOutput=true + PR #1291 display-only session, skips
 *   allocating AudioTrack/MediaAudioBuffer/AudioWatchdog/Speex/Concentus, and routes
 *   phone calls via factory HFP / phone by default.
 */
enum class CamryAudioMode(val key: String) {
    HEAD_UNIT_401("head_unit_401"),
    HIFI_DSP_BLUETOOTH("hifi_dsp_bluetooth");

    companion object {
        fun fromKey(key: String?): CamryAudioMode =
            entries.firstOrNull { it.key == key } ?: HEAD_UNIT_401
    }
}

data class CamryAudioPipelinePlan(
    val mode: CamryAudioMode,
    val disableAudioOutput: Boolean,
    val displayOnlyMediaSession: Boolean,
    val initializeAudioStack: Boolean,
    val requestHeadUnit401Focus: Boolean,
    val silentHold401Slot: Boolean,
    val callsUseCarBluetoothHfp: Boolean,
    val audioClockTrimEnabled: Boolean,
)

object CamryAudioModePolicy {
    fun resolve(
        mode: CamryAudioMode,
        dspSilentHold401Slot: Boolean = false,
        preferHfpIn401Mode: Boolean = false,
    ): CamryAudioPipelinePlan = when (mode) {
        CamryAudioMode.HEAD_UNIT_401 -> CamryAudioPipelinePlan(
            mode = mode,
            disableAudioOutput = false,
            displayOnlyMediaSession = false,
            initializeAudioStack = true,
            requestHeadUnit401Focus = true,
            silentHold401Slot = false,
            callsUseCarBluetoothHfp = preferHfpIn401Mode,
            // Wired mode disables software clock trim resampling on i.MX6Q to save CPU and preserve quality.
            audioClockTrimEnabled = false,
        )
        CamryAudioMode.HIFI_DSP_BLUETOOTH -> CamryAudioPipelinePlan(
            mode = mode,
            disableAudioOutput = true,
            displayOnlyMediaSession = true,
            // Zero audio stack initialization in pure DSP bypass mode.
            initializeAudioStack = false,
            requestHeadUnit401Focus = false,
            silentHold401Slot = dspSilentHold401Slot,
            callsUseCarBluetoothHfp = true,
            audioClockTrimEnabled = false,
        )
    }
}
