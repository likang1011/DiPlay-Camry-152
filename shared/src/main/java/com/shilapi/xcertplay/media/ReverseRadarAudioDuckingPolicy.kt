package com.shilapi.xcertplay.media

/**
 * Automatically ducks or pauses CarPlay media audio when the Camry 8.5G head unit enters
 * reverse gear (R) or reverse camera view, so factory parking radar beeps remain clearly audible,
 * and restores media playback smoothly upon leaving reverse gear.
 */
enum class ReverseAudioDuckingAction {
    NONE,
    DUCK_OR_PAUSE,
    RESTORE,
}

class ReverseRadarAudioDuckingPolicy(
    private val enabledProvider: () -> Boolean = { true },
    private val dspBypassProvider: () -> Boolean = { false },
) {
    private var duckedByReverse = false
    private var wasPlayingBeforeReverse = false

    fun onReverseStateChanged(inReverse: Boolean, mediaCurrentlyPlaying: Boolean): ReverseAudioDuckingAction {
        if (!enabledProvider()) {
            if (duckedByReverse) {
                duckedByReverse = false
                wasPlayingBeforeReverse = false
                return ReverseAudioDuckingAction.RESTORE
            }
            return ReverseAudioDuckingAction.NONE
        }
        // In Hi-Fi DSP Bluetooth direct mode, iPhone audio bypasses the head unit 401 channel;
        // do not touch 401 AudioTrack, leave factory radar warnings mixed natively on head unit/DSP.
        if (dspBypassProvider()) {
            return ReverseAudioDuckingAction.NONE
        }
        return if (inReverse) {
            if (!duckedByReverse && mediaCurrentlyPlaying) {
                duckedByReverse = true
                wasPlayingBeforeReverse = true
                ReverseAudioDuckingAction.DUCK_OR_PAUSE
            } else {
                ReverseAudioDuckingAction.NONE
            }
        } else {
            if (duckedByReverse) {
                val shouldRestore = wasPlayingBeforeReverse
                duckedByReverse = false
                wasPlayingBeforeReverse = false
                if (shouldRestore) ReverseAudioDuckingAction.RESTORE else ReverseAudioDuckingAction.NONE
            } else {
                ReverseAudioDuckingAction.NONE
            }
        }
    }

    fun reset() {
        duckedByReverse = false
        wasPlayingBeforeReverse = false
    }
}
