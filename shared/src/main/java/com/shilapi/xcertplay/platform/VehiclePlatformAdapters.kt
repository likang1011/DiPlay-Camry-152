package com.shilapi.xcertplay.platform

/**
 * Platform isolation contracts between upstream DiPlay core (:shared)
 * and head-unit adapters (:pioneer-adapter).
 *
 * Upstream core MUST NOT import any OEM packages (e.g., jp.pioneer.*).
 */
interface VehiclePlatformAdapter {
    val platformId: String
    fun isSupportedHeadUnit(): Boolean
}

interface AudioRouteAdapter {
    fun prepareRoute(dspBypassMode: Boolean): RoutePreparationResult
    fun releaseRoute()
}

data class RoutePreparationResult(
    val ready: Boolean,
    val detail: String,
)

enum class NavigationOwnershipState {
    ACTIVE,
    IDLE,
    UNKNOWN,
    ENDED,
}

enum class HudDeliveryMode {
    FILTER_ACTIVE,
    FALLBACK_DIRECT,
    OWNERSHIP_YIELDED,
}

interface NavigationOutputAdapter {
    fun currentMode(): HudDeliveryMode
    fun clearDisplay()
}

interface SteeringWheelAdapter {
    fun register()
    fun unregister()
}

interface PioneerHudBridgeDelegate {
    fun onAppOpened(context: android.content.Context)
    fun start(context: android.content.Context)
    fun onFrame(frame: com.shilapi.xcertplay.iap2.wire.Iap2Frame)
    fun end()
}

object PlatformRegistry {
    @Volatile
    var pioneerHudDelegate: PioneerHudBridgeDelegate? = null
}
