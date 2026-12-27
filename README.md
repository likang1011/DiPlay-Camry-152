# DiPlay-Camry-152

> **基于 [DiPlay](https://github.com/shihabal3amri/DiPlay)（`v0.2.22` + `v0.2.23` 精选补丁）针对 2021 款丰田凯美瑞（8.5 代先锋 A 导航 / 152 固件）深度适配的 CarPlay 专版。**

[上游英文说明](docs/UPSTREAM-README.md) · [上游中文说明](docs/UPSTREAM-README.zh-CN.md) · [构建说明](docs/BUILD.md) · [第三方许可](docs/THIRD_PARTY_NOTICES.md)

---

## 目标车机与验证基线

| 项目 | 已验证硬件 / 系统基线 |
|---|---|
| 车型 / 主机 | 2021 款丰田凯美瑞 2.5G 豪华版（XV70 8.5 代）/ 原厂先锋 A 导航（`jp.pioneer.ceam.*`） |
| 软件版本 / 构建 | `1.000152_1`（152 固件）/ `2.0.0-rfp-rc6` |
| SoC / 架构 | NXP i.MX6 四核 Cortex-A9（仅 32 位 `armeabi-v7a` / `armeabi`） |
| 系统 / 分辨率 | Android 7.1.2（API 25）/ 1280×720（160 dpi） |
| 视频解码 | Freescale VPU 硬解 H.264；**无 HEVC 硬解**（`loadDirectVideoOutput` 默认开启直通） |
| 安装包名槽位 | 默认 `com.tencent.mm`（替换原车无用 CarLife 槽位，**严禁覆盖** `com.gtmc.app.fengyunyx.b819` 丰云悦享） |

> 本仓库仅适配上述凯美瑞先锋 A 导航车机；其他车型或固件版本不保证兼容性。

---

## 本仓库修改内容总览

### 1. 先锋 A 导航平台核心适配
- **原车音频通道与 401 媒体槽**：对接先锋音源管理与音频焦点重申（`PioneerMediaRoute` / `PioneerMediaSource`），支持 401 媒体槽激活与媒体时钟微调（`wiredAudioClockTrimEnabled`、`disreorder=1`）。
- **麦克风抢占与通话保活**：会话级麦克风角色锁定（`PioneerMicrophoneRole` / `PioneerRecordFocus`），防止原车语音助手在通话/Siri 期间抢占输入通道，并保留 PCM 包预算控制（`withPcmPacketBudget()`）。
- **有线 USB 与用户态 IPv6 协议栈**：采用 DirectBuffer 批量传输（`UsbBulkTransfer`）与 NTB16 组包（`Ntb16Codec`）减少弱 CPU GC 停顿；内置用户态 lwIP 2.2.1 IPv6 桥接（`UserspaceLwip*` / `Ipv6NcmBridge`）绕过 Android 7.x 内核 TUN 限制。
- **视频与方向盘按键**：内置 FFmpeg 7.1.1 软解兜底（`FfmpegVideoDecoder`）与方向盘 Seek / Siri / MODE 按键映射，同时保留导航输出过滤守卫。

### 2. 外部 DSP / 车机蓝牙直连模式与显隐门控
- **双模式音频架构（`CamryAudioMode`）**：
  - **车机标准出声（401 模式，默认）**：CarPlay 音乐与导航由车机原厂通道输出，开箱即用。
  - **外部 DSP / 蓝牙直连（`HIFI_DSP_BLUETOOTH`）**：不提供 CarPlay 音频输出，由 iPhone 直连外部 DSP 蓝牙；支持可选的 **401 媒体槽静音占位**（`settings_dsp_silent_hold_401`），在外部 DSP 模式下保活仪表盘歌名元数据与方向盘切歌。
- **显隐门控（`shouldShowDspControls`）**：默认保持首页与设置界面简洁，仅在开启「车机蓝牙出声」后解锁显示首页 DSP 切换胶囊、侧边栏快捷切换、iOS 快捷指令指引与音频链路状态。
- **Siri 按键旁路提示**：DSP 旁路无 CarPlay 麦时，按方向盘语音键会弹出提示引导使用手机语音或切回车机出声（`dsp_voice_key_bypass_hint`）。

### 3. 无线蓝牙串口稳定性增强
- 在 `shared/src/p1Wireless/` 隔离区增加多配对手机 `0x80` Apple 串口位清理（`PioneerAppleSerialProfilePolicy`）、HFP/A2DP 稳定窗口等待（`PioneerBluetoothReadiness.awaitStable`）及 `index0` 异常占用释放逻辑（`PioneerSerialConnection` / `PioneerCallbackRepair`），并保留 `CamryAdaptation` 门禁。

### 4. 离线车机 iAP2 自动校时（`0x4E0B`）
- 在有线/无线 iAP2 识别声明、MFi 鉴权与主控制循环接入 `DeviceTimeUpdate (0x4E0B)` 解码（`Iap2DeviceTime`），锚定 `TrustedWallClock.localCalendar()` 并在 `CarPlayNightModeController` 注册监听，解决离线车机 RTC 停在旧日期或时区偏差时「跟随 CarPlay 日夜模式」不自动切换的问题。

### 5. `DiPlay v0.2.23` 稳定性与体验补丁
- **麦克风异步生命周期（`#1471` / `#1465`）**：引入 `MicrophoneLifecycleWorker` 异步管理启停，在 `MicrophoneUplink` 增加 `closed` 退出防抖并在 `CarPlayMediaEngine` 按 session 清理 `pendingMicrophone`。
- **NCM USB 状态轮询与诊断（`#1463`）**：连接初期状态读取超时提高至 `300 ms`、使用 `16 KiB` 大对象池缓冲避免 ART GC 钉住阻塞，并接通 `ncmLinkOpening` 与 `ncmStatusNotification` 诊断。
- **AirPlay 控制连接限流与配对前门禁（`#1425` / `#1426`）**：增加未配对前 `470` 状态门禁；新增 `AirPlayConnectionLimits` 与 `prePairWatchdog`（可在「设置 → 高级 → 连接」通过 `settings_limit_control_connections` 开启，默认关闭）。
- **后台重连窗口与设置性能（`#1468` / `#1419`）**：后台重连保持前台全屏窗口尺寸（`CarPlayFrontWindow`）；缓存并复用设置菜单视图、`iconExecutor` 异步解码自定义车标（`CustomAirPlayIconRollback`）消除卡顿。
- **其他体验与诊断（`#1460` / `#1411` / `#1458`）**：完善返回车机桌面诊断（`CarHomeStart`）、无线权限请求（`WirelessPermissions`）、`AudioChannel.reportName()`（`PHONE` 统一记为 `"CALL"`）、加解密耗时与 `VideoStats` 帧间距指标（`shownGap` / `bunched`）。

### 6. 2026-12-26 稳定性与导航订阅补充修复
- **iAP2 通道关闭异常循环抑制保护（`#1478`）**：在 `Iap2LinkChannel.close()` 与 `combineFailures()` 中增加 `hasCycle` 检测，避免读取失败与关闭失败互相抑制引发 `StackOverflowError`。
- **离线车机单调时钟定位新鲜度（`#1480`）**：`AndroidCarPlayLocationProvider` 对实时定位回调改用 `SystemClock.elapsedRealtimeNanos()` 单调时钟判定新鲜度（跨休眠不暂停），避免车机 RTC 偏差误杀实时 GPS（缓存的 `lastKnownLocation` 仍沿用时间戳比对并按时间戳择优）。
- **同局域网 / 热点瞬断宽限期（`#1479`）**：`ExistingWifiManager.onLost()` 增加默认 3 秒宽限期（轮询间隔 200 ms，关闭时立即中断唤醒），同一链路瞬时重建时平滑接管而不触发无谓断线重连。
- **导航显示组件完整长度声明与有界 `0x5200` 订阅重试**：补齐 `RouteGuidanceDisplayComponent` 的 `MaxDestinationNameLength`（64）与 `MaxManeuverDescriptionLength`（128），新增 `Iap2RouteGuidanceRefresh`（每 2.5 s 重试、最多 5 次、收到 `0x5201`/`0x5202`/`0x5204` 即停止），并限定仅在有线与 Wi-Fi 运行期隧道（`RUNTIME_TUNNEL`）启用，不干扰蓝牙引导链路。

### 7. 安全与 Release 零开销门控
- `BootReceiver` 与 `PhoneBluetoothReceiver` 默认 `enabled="false"`；
- `VideoPipelineTrace.enabled = false`；
- `DebugBridge` 仅在 `FLAG_DEBUGGABLE` 构建下允许启动，Release 构建零额外调试开销。

---

## 构建说明

与上游一致（详见 [docs/BUILD.md](docs/BUILD.md)），本仓库额外说明：
- 使用 NDK `27.2.12479018` + CMake 构建原生库；
- `local.properties` 需配置 `sdk.dir`（Android SDK），仅构建车机 32 位 ABI 与源码校验可执行：
  ```sh
  ./gradlew -PdiplaySourceOnly=true -PdiplayCarAbiOnly=true :mobile:lintDebug :mobile:assembleDebug
  ```
- Git 仓库不包含任何签名证书（`.jks`）、个人车机隐私日志或私有 MFi 资产。

---

## 致谢与许可

- 本项目基于 [DiPlay](https://github.com/shihabal3amri/DiPlay)（**GPL-3.0**）与 [xcertplay](https://github.com/shilapi/xcertplay)（**GPL-3.0**），首页与设置界面适配自 [DiAuto](https://github.com/shihabal3amri/DiAuto)（**AGPL-3.0**，见 `docs/licenses/`）。
- **免责声明**：本软件非 Apple 认证产品，按原样提供（AS-IS），不提供任何担保；请勿在行车过程中操作设置界面。
