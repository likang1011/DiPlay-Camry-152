package com.shilapi.xcertplay

import org.json.JSONObject
import java.io.File

/**
 * One-tap local JSON backup/restore for all Camry preferences under /sdcard/Download/DiPlay/.
 * Allows 1-second preference recovery after APK reinstall or rollback.
 */
data class CamryPreferencesBackup(
    val audioMode: String = "head_unit_401",
    val dspSilentHold401Slot: Boolean = false,
    val videoFps: Int = 30,
    val widthPhysicalMm: Int = 200,
    val usbChargingCurrent: String = "one_amp",
    val voiceKeyMode: String = "short_press_siri",
    val hudFilterEnabled: Boolean = true,
    val dayNightOverride: String = "follow_debounced",
    val reverseAudioDuckingEnabled: Boolean = true,
    val hideShortcutBar: Boolean = true,
) {
    fun toJson(): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("audioMode", audioMode)
        put("dspSilentHold401Slot", dspSilentHold401Slot)
        put("videoFps", videoFps)
        put("widthPhysicalMm", widthPhysicalMm)
        put("usbChargingCurrent", usbChargingCurrent)
        put("voiceKeyMode", voiceKeyMode)
        put("hudFilterEnabled", hudFilterEnabled)
        put("dayNightOverride", dayNightOverride)
        put("reverseAudioDuckingEnabled", reverseAudioDuckingEnabled)
        put("hideShortcutBar", hideShortcutBar)
    }.toString(2)

    companion object {
        const val SCHEMA_VERSION = 1
        const val DEFAULT_DIR = "/sdcard/Download/DiPlay"
        const val DEFAULT_FILE_NAME = "camry-preferences-backup.json"

        fun defaultFile(): File = File(DEFAULT_DIR, DEFAULT_FILE_NAME)

        fun fromJson(raw: String): CamryPreferencesBackup {
            val obj = JSONObject(raw)
            return CamryPreferencesBackup(
                audioMode = obj.optString("audioMode", "head_unit_401"),
                dspSilentHold401Slot = obj.optBoolean("dspSilentHold401Slot", false),
                videoFps = obj.optInt("videoFps", 30).coerceIn(20, 30),
                widthPhysicalMm = obj.optInt("widthPhysicalMm", 200).coerceIn(150, 260),
                usbChargingCurrent = obj.optString("usbChargingCurrent", "one_amp"),
                voiceKeyMode = obj.optString("voiceKeyMode", "short_press_siri"),
                hudFilterEnabled = obj.optBoolean("hudFilterEnabled", true),
                dayNightOverride = obj.optString("dayNightOverride", "follow_debounced"),
                reverseAudioDuckingEnabled = obj.optBoolean("reverseAudioDuckingEnabled", true),
                hideShortcutBar = obj.optBoolean("hideShortcutBar", true),
            )
        }
    }
}
