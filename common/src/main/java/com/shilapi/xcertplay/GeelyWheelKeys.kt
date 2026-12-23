package com.shilapi.xcertplay

import android.content.Context

/**
 * Camry 8.5G Pioneer build: Geely/Lynk steering-wheel service is intentionally disabled
 * (zero third-party vehicle background bindings or AIDL stubs).
 */
internal object GeelyWheelKeys {
    @Synchronized
    fun start(@Suppress("UNUSED_PARAMETER") context: Context) = Unit

    @Synchronized
    fun stop() = Unit
}
