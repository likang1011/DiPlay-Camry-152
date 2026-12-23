package com.shilapi.xcertplay

import android.app.Activity
import android.os.Bundle
import com.shilapi.xcertplay.airplay.VideoInCar

/**
 * P0 stub when parking video (P1) is stripped (-PdiplayEnableParkingVideo=false).
 * Keeps zero androidx.media3 dependencies in the P0 Camry build.
 */
class CarPlayVideoActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }

    fun load() = Unit

    fun applyRate() = Unit

    fun applySeek() = Unit

    fun skip(@Suppress("UNUSED_PARAMETER") deltaMillis: Int) = Unit

    fun state(): VideoInCar.PlayerState = VideoInCar.PlayerState(false, false, 0.0, 0.0, 0.0)
}
