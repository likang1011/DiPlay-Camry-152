package com.shilapi.xcertplay

/**
 * First-launch onboarding checklist & cable/Bluetooth hygiene tips for Camry 8.5G.
 * - Verifies RECORD_AUDIO permission (mandatory for 401 mode; clarifies boundary for DSP bypass).
 * - Provides clear Chinese hardware/Bluetooth hygiene guidance before first connection.
 */
data class CamryOnboardingState(
    val microphoneGranted: Boolean,
    val dspBypassMode: Boolean,
    val microphoneActionRequired: Boolean,
    val titleZh: String,
    val hygieneTipsZh: List<String>,
)

object CamryOnboardingGuide {
    val HYGIENE_TIPS_ZH = listOf(
        "线材建议：请使用 ≤0.8–1 米优质 USB-A 转 USB-C 数据线（忌三合一纯充电线或松动转接头）；快充请走 12V 点烟器车充，车机 USB 口默认 1.0A 仅作数据与稳压。",
        "蓝牙避冲突：请在 iPhone 蓝牙中忽略/断开原车普通蓝牙音频配对，避免与 CarPlay 或改装 DSP 蓝牙自动回连抢夺通道。",
        "排障建议：若首次连线异常或网络卡顿，可临时关闭手机 VPN 后重试。",
    )

    fun evaluate(microphoneGranted: Boolean, dspBypassMode: Boolean): CamryOnboardingState {
        val actionRequired = !microphoneGranted && !dspBypassMode
        val title = when {
            actionRequired -> "请先授予麦克风权限（401 车机模式必开，缺失会导致音频暂停或切回手机扬声器）"
            !microphoneGranted && dspBypassMode -> "当前为 DSP 蓝牙旁路模式（来电走原车 HFP/手机）；如需切回 401 模式请授予麦克风权限"
            else -> "麦克风权限已就绪，可插线进入 CarPlay"
        }
        return CamryOnboardingState(
            microphoneGranted = microphoneGranted,
            dspBypassMode = dspBypassMode,
            microphoneActionRequired = actionRequired,
            titleZh = title,
            hygieneTipsZh = HYGIENE_TIPS_ZH,
        )
    }
}
