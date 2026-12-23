package com.shilapi.xcertplay.pioneer

/**
 * Non-blocking privilege degradation policy for Camry 8.5G 1.000152_1 (D-Q1 Plan B).
 *
 * Replaces all hard-blocking root gates across the 4 privileged chains:
 * 1. HUD Frida filter -> falls back to direct MeterServiceController.setNaviInfo + 500ms refresh listener.
 * 2. Silent USB permission -> falls back to UsbAutoConfirmService accessibility or system dialog.
 * 3. Tencent Map toggle -> degrades to read-only status + adb pm enable/disable hint.
 * 4. Idle AMap hibernate -> degrades to gentle diagnostic card hint only (never blocks CarPlay).
 */
enum class PrivilegedChain {
    HUD_FRIDA_FILTER,
    USB_SILENT_PERMISSION,
    TENCENT_MAP_TOGGLE,
    IDLE_AMAP_HIBERNATE,
}

enum class RootDispatchOutcome {
    SUCCESS,
    DENIED,
    TIMEOUT,
    EXCEPTION,
}

enum class DegradedChainState {
    FILTER_ACTIVE,
    FALLBACK_DIRECT,
    SILENT_USB_GRANTED,
    FALLBACK_USB_ACCESSIBILITY_OR_DIALOG,
    TENCENT_TOGGLE_APPLIED,
    TENCENT_READ_ONLY_HINT,
    AMAP_IDLE_HIBERNATED,
    AMAP_DIAGNOSTIC_HINT_ONLY,
}

data class DegradationDecision(
    val chain: PrivilegedChain,
    val state: DegradedChainState,
    val showErrorDialog: Boolean,
    val blocksCarPlay: Boolean,
    val diagnosticMessageZh: String,
    val refreshThrottleMs: Long = 0L,
)

object PioneerRootDegradationPolicy {
    const val FALLBACK_HUD_REFRESH_THROTTLE_MS = 500L

    fun evaluate(
        chain: PrivilegedChain,
        dispatch: () -> RootDispatchOutcome,
    ): DegradationDecision {
        val outcome = try {
            dispatch()
        } catch (_: Throwable) {
            RootDispatchOutcome.EXCEPTION
        }
        return when (chain) {
            PrivilegedChain.HUD_FRIDA_FILTER -> if (outcome == RootDispatchOutcome.SUCCESS) {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.FILTER_ACTIVE,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "HUD 拦截器已激活（Frida 过滤原车空闲心跳）",
                )
            } else {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.FALLBACK_DIRECT,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "HUD 已无感降级为普通权限直写 + 500ms 补发（不影响 CarPlay）",
                    refreshThrottleMs = FALLBACK_HUD_REFRESH_THROTTLE_MS,
                )
            }
            PrivilegedChain.USB_SILENT_PERMISSION -> if (outcome == RootDispatchOutcome.SUCCESS) {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.SILENT_USB_GRANTED,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "USB 静默授权已生效",
                )
            } else {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.FALLBACK_USB_ACCESSIBILITY_OR_DIALOG,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "USB 静默提权未启用，已自动回退无障碍/系统弹窗确认",
                )
            }
            PrivilegedChain.TENCENT_MAP_TOGGLE -> if (outcome == RootDispatchOutcome.SUCCESS) {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.TENCENT_TOGGLE_APPLIED,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "原车腾讯地图状态切换已生效",
                )
            } else {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.TENCENT_READ_ONLY_HINT,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "当前固件未开放包管理提权，仅展示只读状态；如需恢复请使用 pm enable 命令",
                )
            }
            PrivilegedChain.IDLE_AMAP_HIBERNATE -> if (outcome == RootDispatchOutcome.SUCCESS) {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.AMAP_IDLE_HIBERNATED,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "空闲原车高德已休眠释放内存",
                )
            } else {
                DegradationDecision(
                    chain = chain,
                    state = DegradedChainState.AMAP_DIAGNOSTIC_HINT_ONLY,
                    showErrorDialog = false,
                    blocksCarPlay = false,
                    diagnosticMessageZh = "后台高德处于空闲态，当前无提权权限（仅作诊断提示，不影响 CarPlay）",
                )
            }
        }
    }
}
