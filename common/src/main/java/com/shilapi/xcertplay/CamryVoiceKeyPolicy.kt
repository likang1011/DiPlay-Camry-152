package com.shilapi.xcertplay

/**
 * Steering-wheel voice key policy for Camry 8.5G:
 * - Default ([SHORT_PRESS_SIRI]): in CarPlay foreground, short press triggers Siri (intercepted
 *   so factory Tencent Voice cannot hijack the microphone); when CarPlay leaves foreground,
 *   control returns completely to factory Tencent Voice.
 * - Optional ([LONG_PRESS_SIRI]): long press triggers Siri, short press stays with factory Tencent Voice.
 */
enum class CamryVoiceKeyMode(val key: String) {
    SHORT_PRESS_SIRI("short_press_siri"),
    LONG_PRESS_SIRI("long_press_siri");

    companion object {
        fun fromKey(key: String?): CamryVoiceKeyMode =
            entries.firstOrNull { it.key == key } ?: SHORT_PRESS_SIRI
    }
}

enum class VoiceKeyAction {
    TRIGGER_SIRI,
    PASS_TO_FACTORY_VOICE,
}

object CamryVoiceKeyPolicy {
    fun resolve(
        carPlayInForeground: Boolean,
        isLongPress: Boolean,
        mode: CamryVoiceKeyMode = CamryVoiceKeyMode.SHORT_PRESS_SIRI,
    ): VoiceKeyAction {
        if (!carPlayInForeground) return VoiceKeyAction.PASS_TO_FACTORY_VOICE
        return when (mode) {
            CamryVoiceKeyMode.SHORT_PRESS_SIRI -> VoiceKeyAction.TRIGGER_SIRI
            CamryVoiceKeyMode.LONG_PRESS_SIRI ->
                if (isLongPress) VoiceKeyAction.TRIGGER_SIRI else VoiceKeyAction.PASS_TO_FACTORY_VOICE
        }
    }
}
