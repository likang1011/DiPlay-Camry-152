package com.shilapi.xcertplay.pioneer

enum class CamryDayNightOverride(val key: String) {
    FOLLOW_HEADLIGHTS_DEBOUNCED("follow_debounced"),
    FORCE_LIGHT("force_light"),
    FORCE_DARK("force_dark");

    companion object {
        fun fromKey(key: String?): CamryDayNightOverride =
            entries.firstOrNull { it.key == key } ?: FOLLOW_HEADLIGHTS_DEBOUNCED
    }
}

/**
 * 2.5–3.0 s debounce filter for Camry headlight/light-sensor transitions so brief shadows
 * under trees or overpasses never flicker CarPlay day/night theme.
 */
class CamryDayNightDebounce(
    private val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
) {
    private var committedNight: Boolean? = null
    private var pendingNight: Boolean? = null
    private var pendingSinceMs: Long = 0L

    fun onSensorReading(
        rawNight: Boolean,
        nowMs: Long,
        override: CamryDayNightOverride = CamryDayNightOverride.FOLLOW_HEADLIGHTS_DEBOUNCED,
    ): Boolean {
        when (override) {
            CamryDayNightOverride.FORCE_LIGHT -> return false
            CamryDayNightOverride.FORCE_DARK -> return true
            CamryDayNightOverride.FOLLOW_HEADLIGHTS_DEBOUNCED -> Unit
        }
        val current = committedNight
        if (current == null) {
            committedNight = rawNight
            pendingNight = null
            return rawNight
        }
        if (rawNight == current) {
            pendingNight = null
            return current
        }
        if (pendingNight != rawNight) {
            pendingNight = rawNight
            pendingSinceMs = nowMs
            return current
        }
        if (nowMs - pendingSinceMs >= debounceMs) {
            committedNight = rawNight
            pendingNight = null
            return rawNight
        }
        return current
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 2800L
    }
}
