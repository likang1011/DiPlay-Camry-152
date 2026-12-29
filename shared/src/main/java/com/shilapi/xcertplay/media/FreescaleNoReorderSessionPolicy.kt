package com.shilapi.xcertplay.media

/**
 * Per-session Freescale VPU `disreorder=1` fallback policy.
 *
 * Lives in `:shared` with no dependency on `:pioneer-adapter` so each VideoDecoder session owns
 * its own fallback flag and a transient failure never poisons future CarPlay sessions.
 */
internal class FreescaleNoReorderSessionPolicy {
    @Volatile
    var allowed: Boolean = true
        private set

    fun shouldApply(tuned: Boolean, codecName: String?): Boolean =
        allowed && tuned && codecName?.contains("Freescale", ignoreCase = true) == true

    fun disableForSession(): Boolean {
        if (!allowed) return false
        allowed = false
        return true
    }

    fun onRuntimeCodecFailure(
        configuredWithNoReorder: Boolean,
        stage: String,
        running: Boolean,
        hasOutputSurface: Boolean,
        error: Throwable,
    ): Boolean {
        if (!configuredWithNoReorder || !allowed || !running || !hasOutputSurface) return false
        if (stage == "SurfaceChanged" || stage == "DetachSurface") return false
        if (error !is IllegalStateException) return false
        return disableForSession()
    }
}
