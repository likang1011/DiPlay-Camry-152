package com.shilapi.xcertplay.pioneer

/**
 * Runtime guards for Camry 8.5G Pioneer head unit:
 * 1. Zero unrelated BYD/Geely ambient-light FFT, battery, or TPMS background polling threads.
 * 2. Local diagnostic/lab debug activities are strictly disabled in Release builds.
 */
object CamryRuntimeGuards {
    fun shouldStartThirdPartyVehiclePollers(): Boolean = !PioneerUsbPolicy.matchesDevice()

    fun isLocalDebugLabEnabled(): Boolean = BuildConfig.DEBUG_DIAGNOSTICS
}

/**
 * P1-2 Parking Video (VideoInCar) safety interlock skeleton (default OFF in P0).
 * Must remain locked until VehicleInfo.getShiftStatus() P-gear return code is 100% verified
 * on Camry 8.5G 1.000152_1 during Gate 5/6. Automatically pauses & hides on D/R/N gear.
 */
class P1ParkingVideoInterlock(
    private val featureEnabled: Boolean = false,
    private val shiftStatusVerifiedOnFirmware152: Boolean = false,
) {
    fun isPlaybackAllowed(isParkedGearP: Boolean): Boolean =
        featureEnabled && shiftStatusVerifiedOnFirmware152 && isParkedGearP
}
