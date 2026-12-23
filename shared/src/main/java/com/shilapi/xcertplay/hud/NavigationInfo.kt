package com.shilapi.xcertplay.hud

import com.shilapi.xcertplay.platform.HudDeliveryMode
import com.shilapi.xcertplay.platform.NavigationOwnershipState

enum class NavigationSource {
    AMAP,
    CARPLAY,
    TENCENT,
    NONE,
    UNKNOWN,
}

/**
 * Unified 12-field navigation contract (Q4 Plan B).
 * Note: Camry 8.5G 1.000152_1 MeterNaviInfo has NO road speed-limit field; [speedLimitKmh]
 * is retained internally only and MUST NEVER be fabricated onto the head-unit HUD.
 */
data class NavigationInfo(
    val source: NavigationSource,
    val maneuver: Int,
    val maneuverDistanceMeters: Int,
    val currentRoadName: String,
    val nextRoadName: String,
    val currentSpeedKmh: Float?,
    val speedLimitKmh: Int?,
    val remainingDistanceMeters: Int,
    val remainingTimeSeconds: Int,
    val destinationName: String,
    val timestamp: Long,
    val validity: Boolean,
) {
    companion object {
        fun clearFrame(nowMs: Long): NavigationInfo = NavigationInfo(
            source = NavigationSource.NONE,
            maneuver = 0,
            maneuverDistanceMeters = 0,
            currentRoadName = "",
            nextRoadName = "",
            currentSpeedKmh = null,
            speedLimitKmh = null,
            remainingDistanceMeters = 0,
            remainingTimeSeconds = 0,
            destinationName = "",
            timestamp = nowMs,
            validity = false,
        )
    }
}

sealed class HudDispatchDecision {
    data class WriteCarPlay(val info: NavigationInfo, val mode: HudDeliveryMode) : HudDispatchDecision()
    data class YieldToExternal(val owner: NavigationSource, val tencentConflict: Boolean) : HudDispatchDecision()
    data class ClearDisplay(val clearFrame: NavigationInfo, val callOnMapExit: Boolean) : HudDispatchDecision()
}

/**
 * Navigation ownership arbitration between CarPlay, factory AMap (AUTONAVI_STANDARD_BROADCAST_SEND),
 * and factory Tencent Map (com.tencent.wecarnavi).
 * - Never preempts AMap when AMap is ACTIVE or UNKNOWN.
 * - Enforces data freshness before writing.
 * - Always emits a full clear frame + onMapExit() on end/disconnect/timeout.
 */
class NavigationOwnershipStateMachine(
    private val freshnessTimeoutMs: Long = 10_000L,
) {
    var amapState: NavigationOwnershipState = NavigationOwnershipState.IDLE
        private set
    var tencentActiveOrUnknown: Boolean = false
        private set
    private var carPlayHasWritten: Boolean = false

    fun onAmapStateChanged(state: NavigationOwnershipState) {
        amapState = state
    }

    fun onTencentStateChanged(activeOrUnknown: Boolean) {
        tencentActiveOrUnknown = activeOrUnknown
    }

    fun evaluate(
        carPlayInfo: NavigationInfo?,
        nowMs: Long,
        fridaFilterActive: Boolean,
    ): HudDispatchDecision {
        // Yield whenever AMap is actively navigating or its state is unknown.
        if (amapState == NavigationOwnershipState.ACTIVE || amapState == NavigationOwnershipState.UNKNOWN) {
            carPlayHasWritten = false
            return HudDispatchDecision.YieldToExternal(NavigationSource.AMAP, tencentActiveOrUnknown)
        }
        if (tencentActiveOrUnknown) {
            carPlayHasWritten = false
            return HudDispatchDecision.YieldToExternal(NavigationSource.TENCENT, true)
        }
        val stale = carPlayInfo == null || !carPlayInfo.validity || (nowMs - carPlayInfo.timestamp) > freshnessTimeoutMs
        if (stale) {
            val needClear = carPlayHasWritten
            carPlayHasWritten = false
            return HudDispatchDecision.ClearDisplay(
                clearFrame = NavigationInfo.clearFrame(nowMs),
                callOnMapExit = needClear,
            )
        }
        carPlayHasWritten = true
        val deliveryMode = if (fridaFilterActive) HudDeliveryMode.FILTER_ACTIVE else HudDeliveryMode.FALLBACK_DIRECT
        return HudDispatchDecision.WriteCarPlay(carPlayInfo!!, deliveryMode)
    }
}
