package com.shilapi.xcertplay.pioneer

/**
 * In-car resource relief toggles linked with system-tune/:
 * 1. Factory Tencent Map (com.tencent.wecarnavi): pm disable-user / pm enable toggle.
 * 2. Idle factory AMap (com.autonavi.amapauto): force-stop ONLY when confirmed IDLE (NEVER pm disable).
 * Both degrade gracefully via [PioneerRootDegradationPolicy] when 152 rejects privilege escalation.
 */
object CamrySystemTuneToggles {
    const val PKG_TENCENT_MAP = "com.tencent.wecarnavi"
    const val PKG_AMAP_AUTO = "com.autonavi.amapauto"

    fun toggleTencentMap(
        enable: Boolean,
        dispatcher: (command: String) -> RootDispatchOutcome,
    ): DegradationDecision {
        val cmd = if (enable) {
            "pm enable $PKG_TENCENT_MAP"
        } else {
            "pm disable-user --user 0 $PKG_TENCENT_MAP"
        }
        return PioneerRootDegradationPolicy.evaluate(PrivilegedChain.TENCENT_MAP_TOGGLE) {
            dispatcher(cmd)
        }
    }

    fun hibernateIdleAmapIfSafe(
        amapConfirmedIdle: Boolean,
        dispatcher: (command: String) -> RootDispatchOutcome,
    ): DegradationDecision {
        // Hard safety rule: NEVER force-stop AMap if it is navigating or its state is unknown.
        if (!amapConfirmedIdle) {
            return DegradationDecision(
                chain = PrivilegedChain.IDLE_AMAP_HIBERNATE,
                state = DegradedChainState.AMAP_DIAGNOSTIC_HINT_ONLY,
                showErrorDialog = false,
                blocksCarPlay = false,
                diagnosticMessageZh = "高德正在导航或状态未知，已跳过休眠保护原车导航",
            )
        }
        return PioneerRootDegradationPolicy.evaluate(PrivilegedChain.IDLE_AMAP_HIBERNATE) {
            // Only am force-stop; NEVER pm disable so tapping AMap on head unit always relaunches normally.
            dispatcher("am force-stop $PKG_AMAP_AUTO")
        }
    }
}
