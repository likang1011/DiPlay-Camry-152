# DiPlay-Camry-152

> **基于 [DiPlay](https://github.com/shihabal3amri/DiPlay)（`v0.2.22` 起步并持续精选合入 `v0.2.23` 及后续上游稳定性补丁）针对 2021 款丰田凯美瑞（8.5 代先锋 A 导航 / 152 固件）深度适配与优化的 CarPlay 专版。**

[上游英文说明](docs/UPSTREAM-README.md) · [上游中文说明](docs/UPSTREAM-README.zh-CN.md) · [安装指南](docs/INSTALL.md) · [兼容性说明](docs/COMPATIBILITY.md) · [构建说明](docs/BUILD.md) · [第三方许可](docs/THIRD_PARTY_NOTICES.md)

---

## 一、目标车机与实证硬件基线

| 项目 | 已验证硬件 / 系统基线 |
|---|---|
| 车型 / 主机 | 2021 款丰田凯美瑞 2.5G 豪华版（XV70 8.5 代）/ 原厂先锋 A 导航（`jp.pioneer.ceam.*`） |
| 车机软件版本 / 构建 | `1.000152_1`（152 固件）/ `2.0.0-rfp-rc6`（`user` / `release-keys`） |
| SoC / CPU 架构 | NXP i.MX6 四核 Cortex-A9（仅 32 位 `armeabi-v7a` / `armeabi`，无 64 位） |
| 系统 / 屏幕 | Android 7.1.2（API 25）/ 1280×720（160 dpi） |
| 权限基线 | 普通应用权限（**无永久 `su` / root**），所有高级功能均支持无感降级 |
| 视频解码 | Freescale VPU 硬解 H.264；**无 HEVC 硬解**（`SurfaceView` 直通默认开启） |
| 安装包名槽位 | 默认 `com.tencent.mm`（替换原车白名单中无用 CarLife 槽位，**严禁覆盖** `com.gtmc.app.fengyunyx.b819` 丰云悦享） |

> 本仓库仅面向上述凯美瑞先锋 A 导航 152 固件车机；其他丰田先锋主机（亚洲龙、RAV4 等）或其他固件版本不保证开箱兼容。

---

## 二、相对上游 DiPlay 的全部修改与定制总览

### 1. 先锋 A 导航平台与凯美瑞 152 底层适配
- **USB 传输与 `IPODPlayer` 驱动解绑**：
  - 原生层（`pioneer-adapter/src/main/cpp/`）实现 `pioneer_usb`（自动解绑原车 `IPODPlayer` 对 iPhone 接口的占用）与 `pioneer_vpn`（异步多 URB 收发管线），配合 `UsbBulkTransfer` DirectBuffer 零拷贝批量传输与 `Ntb16Codec`（2048 字节上限）降低弱 CPU GC 停顿。
  - CMake 严格按 `ANDROID_ABI STREQUAL "armeabi-v7a"` 隔离 `-mtune=cortex-a9 -mfpu=neon` 编译参数，保证非 ARMv7 架构也能正常编译。
- **用户态网络栈与加解密优化**：
  - 内置 `128 KB` 用户态 lwIP 2.2.1 IPv6 协议栈（`UserspaceLwip*` / `Ipv6NcmBridge`）绕过 Android 7.x 车机内核 TUN 限制；锁定 BoringSSL NEON ChaCha20 硬件加速路径。
- **音频通道、401 媒体槽与麦克风仲裁**：
  - 对接先锋音源管理、401 媒体槽激活、蓝牙/USB 音源切换及音频焦点重申（`PioneerMediaRoute` / `PioneerMediaSource` / `PioneerBluetoothRoute` / `PioneerUsbRoute`），适配原车后区功放行为与 `disreorder=1`、PCM 包预算（`withPcmPacketBudget()`）。
  - 会话级麦克风角色锁定（`PioneerMicrophoneRole` / `PioneerRecordFocus`），防止原车语音助手在通话或 Siri 期间抢占录音输入，支持 2 声道 / 48 kHz 音频塑形与静音间隙功放保活。
  - `StereoPcmConverter`：每音频工作线程复用 PCM 与 401 输出缓冲，按流保留相位与前帧，跨包流式转换零额外分配。
- **视频解码与显示适配**：
  - `loadDirectVideoOutput`（`SurfaceView` 直通）默认开启，规避 Vivante GPU 在 `TextureView` 下的降帧；保留 FFmpeg 7.1.1 H.264 软解兜底（`FfmpegVideoDecoder` / `HevcSupport`）与 20/25/30 fps 帧率选项。
  - 适配隐藏底栏箭头、有线 1 A 默认充电电流回退，以及基于无障碍服务的 USB 授权弹窗自动确认。
- **方向盘按键与仪表/HUD 联动**：
  - 支持先锋有线方向盘 Seek / Siri / MODE 键映射（`WheelKeyService` / `CarPlayMediaKeys`）。
  - 对接先锋 `MeterServer` / `SettingServer` 仪表导航指引与歌名元数据（`CeamInstrumentMediaSink` / `setAudioIQTInfo`）；**严格遵守本车 `MeterNaviInfo` 无道路限速字段的实证基线，不伪造限速**。
  - **可降级 HUD 所有权机制**：保留可选的增强过滤路径，但在无 root / 过滤不可用时移除硬阻断门禁，支持自动无感降级为普通权限直写；`PioneerHudMapOwnership.snapshot()` 在 `fallback_direct` 模式下 `"held"` 字段与 `mayClear()` 严格对齐。
- **安全与白名单槽位保护**：
  - `mobile/build.gradle.kts` 锁定 `com.tencent.mm` 白名单槽位并内置防误覆盖 `com.gtmc.app.fengyunyx.b819` 的构建期校验。

### 2. 外部 DSP / 车机蓝牙直连双模架构与显隐门控
- **双模式音频架构（`CamryAudioMode`）**：
  - **车机标准出声（401 模式，默认）**：CarPlay 音乐与导航由车机 401 原厂通道输出，开箱即用。
  - **外部 DSP / 蓝牙直连（`HIFI_DSP_BLUETOOTH`）**：CarPlay 走 Display-Only 模式，由 iPhone 直连外部 DSP 蓝牙；支持可选的 **401 媒体槽静音占位**（`settings_dsp_silent_hold_401`），保活仪表盘歌名元数据与方向盘切歌。
- **显隐门控（`shouldShowDspControls`）**：默认保持首页与设置简洁，仅在用户开启「车机蓝牙出声」后解锁显示首页 DSP 切换胶囊、侧边栏快捷切换、iOS 快捷指令指引与音频链路状态。
- **Siri 按键旁路提示**：DSP 旁路模式下按方向盘语音键会弹出引导横幅（`dsp_voice_key_bypass_hint`），Activity 销毁时自动清理定时回调。

### 3. 本仓库深度优化（B2 / B3 / B4 / B5：视频预算、双导航仲裁、静默启动、保电与连接稳定性）
- **视频收流与解码队列边界控制**：
  - 新增 `ScreenInbox` 将读取中、排队及解密中的消息纳入统一内存预算，正常 EOF 保序排空，主动取消立即唤醒等待方，并拦截负数包长。
  - `VideoDecodeQueue` 维持 60 帧 / 8 MiB 上限，上溢时主动请求重同步，防止弱 CPU 车机内存膨胀与延迟累积。
- **双导航仲裁与高德状态机（`AmapRouteState` / `AmapRouteMonitor`）**：
  - 在 `CamryNavigation.kt` 与 `CamryNavigationRuntime.kt` 实现显式高德状态机（`UNKNOWN` / `IDLE` / `ACTIVE` / `ENDED` / `STALE`）与原子只读快照 `NavigationStateSnapshot`（含 `hadConfirmedActive`、`lastEvidenceSource`、`lastAutoStatusCode`、`directAllowReason`），消除跨线程非原子复合读。
  - 高德广播严格过滤巡航包，仅在 `KEY_TYPE=10001` 同时具备有效剩余距离、总距离与真实转向图标，或 `KEY_TYPE=10019` 且 `EXTRA_STATE=8` 时判定为正式导航（`ACTIVE`）；主动探测使用 `AUTONAVI_STANDARD_BROADCAST_RECV` / `KEY_TYPE=10061`（`LastAutoStatusAction`）。
  - **冷启动 `UNKNOWN` 退出边界**：无 root/无 Frida 车机冷启动全程未开高德时，CarPlay 开始导航先发 `10061` 查询广播，2 秒内无高德活跃回执则转 `IDLE`（`cold_start_unanswered`）放行降级直写 HUD，避免日常纯 CarPlay 主力场景卡死。
  - **已确认高德防误抢与分级释放**：曾确认正式导航（`hadConfirmedActive = true`）后，超过 30 秒无有效 `10001` 转 `STALE` 并周期复核 `10061`（避免 `LastAutoStatus` 被夜间模式 `38`、后台 `4` 覆盖后 3 秒内误踢高德），仅在收到明确结束/退出/巡航码（`9/39/308/24/2`）或达到长直路安全静默上限（180 秒）时释放；401 路径在 `CamryGuidance.suppressPhone` 生效时同步跳过 PCM 写入、`NavigationPlayback.played` 上报且不申请音频焦点。
  - **HUD 首帧有界重试与 Filter 就绪唤醒**：`PioneerHudFilter` 在 `ready()` 由 `false → true` 时于锁外回调 `onFeedback`，`PioneerNavigationBridge` 接线覆盖 `acquire() == false` 等待窗口，并对首帧瞬时发送失败增加单调时间截止的有界快速重试（`200 ms × 15 / 3 s`，带 `navStartSessionEpoch` 会话隔离）及 `camryArbitration` 诊断字段。
  - **双选弹窗生命周期修复**：`CamryNavigationRuntime` 与 `CamryRecovery` 在 `Activity.onPause()` 时仅 `dismiss()` 临时隐藏窗口、**保留挂起请求与原 15 秒绝对截止时间**，`onResume()` 按剩余时间恢复（防倒车影像/车机弹窗误取消）；按键动作重构为 `ChoiceKeyAction` 枚举；全部中文弹窗文案迁移至全 11 国 `strings.xml`（`camry_*`）。
- **轻量静默启动协调与 12V 电瓶熄屏保电**：
  - `CamryBootService`：在 API 25 凯美瑞适配环境默认启用轻量限时协调（保留用户显式关闭设置，非凯美瑞设备仍默认关闭）；`onCreate()` 与 `evaluate()` 检查 `PowerManager.isInteractive != true`（熄屏或状态未知即退），通话/中断暂缓，15s/45s 共用起点、90s 绝对上限，打开任意其他用户应用即取消抢屏；调用真实 `UsageStatsManager.queryEvents()` 前先经 `AppOpsManager.checkOpNoThrow(OPSTR_GET_USAGE_STATS)` 校验授权，未授权时回退 `HomeScreenMonitor` 实时事件而不误取消；提供 `videoConfigReady()`（避免等渲染首帧与 Activity Surface 死锁）及 `VehicleInterruptPort` 适配缝（未证实实车挡位源前保持未绑定）。
  - `SessionPowerDeadline` & `DiPlaySessionService`：监听 `ACTION_SCREEN_OFF` / `ACTION_SCREEN_ON` 与 `ACTION_USB_DEVICE_DETACHED`；熄屏 20 秒内亮屏复用会话，超时按 `elapsedRealtime` 补判并硬释放后台资源；USB 拔出区分已开数据通道（立即断开）与建连/角色切换期（10 秒有界宽限，既不误杀 iPhone 正常 USB 角色切换，又防止建连前拔线导致前台服务滞留）。
  - `AirPlayPersistence.saveAutoStartOnBoot()` 先修改 `BootReceiver` 组件状态，失败时绝不写入偏好，保证设置页状态与系统组件强一致；`BootReceiver` 凯美瑞成功路径补齐 `StartupDiagnosticSnapshot.launchResult`。
- **弱性能车机稳定性增强（B4）**：
  - **NTP 接收异常退避（`NtpClock`）**：UDP `receive()` 异常时固定 `250 ms` 退避，防止网络闪断下 Cortex-A9 紧循环空转；保留 `InterruptedException` 恢复中断标志并退出线程，确保 `close()` 及时停止。
  - **Freescale VPU `disreorder=1` 会话级真实回退（`FreescaleNoReorderSessionPolicy`）**：在 `shared` 层按 `VideoDecoder` 会话实例独立维护回退状态（不反向依赖 `:pioneer-adapter`），同时匹配解析后的实际硬件解码器名；`configure()`/`start()` 抛 `IllegalStateException` 时单次无 `disreorder` 重试，运行期排除 Surface 切换/退役误杀，下次新会话恢复尝试。
  - **仪表歌名单调时钟主动单槽重试（`CeamInstrumentMediaSink`）**：改用 `SystemClock.elapsedRealtime()` 单调时钟（免疫 `0x4E0B` 离线校时回拨），瞬时失败按指数退避（`2s..60s`，单曲最多 6 次）**主动调度重试**（无需等待下一次切歌），切歌立即取消旧任务，仅 `ClassNotFoundException`/`NoSuchMethodException` 永久停止；有线音频默认缓冲保持 `300 ms` 不变。
  - **Root Helper 启动加速与兼容回退（`PioneerRootSession`）**：`app_process` 默认优先带 `-Xnodex2oat` 避免 APK 更新后卡在长时间编译；仅在 `$token.err` 明确报不支持该选项时执行单次兼容回退，并输出 `skipDex2OatAttempted`、`usedDex2OatFallback`、`lastBootstrapDurationMs` 诊断。
- **有线全链路闭环与生命周期稳定性（B5）**：
  - **USB 无 `ATTACH` 重枚举目标保护（`ReenumeratedIphoneSelection`）**：切换前采集节点名、可选序列号与其他已存在设备快照；优先序列号与原节点，明确冲突的 USB 序列号不降级匹配，排除预存其他设备后仅在唯一新增 iPhone 时接管，多台新增不明设备时拒绝盲选；空轮询上限 `30 s`，超时退回被动等待并清空旧目标快照，广播和轮询共用身份快照及一次性权限认领，派发与授权时复核目标（权限广播校验单次非空请求标识）。切换中的旧节点由轮询到期后复查，失效认领可在同一次新设备广播内替换。
  - **有线 `0x4301` 统一发送预算与双阶段重发（`WiredStartAgain` / `Iap2WiredControlClient`）**：统一跟踪 `firstSentAtNanos`、`lastSentAtNanos`、`availabilityReplies`（上限 `3`）、`closedLinkRetrySent`、`openLinkRetrySent` 与 `totalSent`（全局硬上限 `4`，有线重复被动应答距上次成功发送至少 2 秒）；闭链 `18 s` 补偿仅在未收到重复 `0x4300` 时发送且不重置 `WiredStartWatchdog`（确保死锁闭链 `45 s` 准时超时），开链重发在 `totalSent > 1` 时强制 `10 s` 冷却观察期，`tcpAccepted`/TCP `SYN`/会话激活立即终止。
  - **有线旧控制器跨 Activity 关闭保护（`WiredTeardownGuard`）**：保留未完成退出的有线控制器并阻断新旧抢占，`restart` 关闭等待窗口 `20 s`（`shutdown` 保持 `4 s`），`closeSetupStep` 异常隔离并保留既有 `Ipv6NcmBridge` 用户态 NDP，补齐 11 语言 `wired_teardown_pending` 提示。
  - **后台接管与普通异常重连预算（`BackgroundAdoptionRetryBudget` / `GenericReconnectBudget`）**：未持有会话时重试走接管或首次启动，菜单延期恢复不重复计费，执行前复核连接是否已经自行恢复。后台会话接管改为单任务 + 代次 + `30 s` 截止窗口；普通异常重连独立计数（上限 `12` 次，仅稳定运行 `60 s` 后清零，与无线启动预算隔离；手动重试、重插 USB 自动触发恢复、切换连接模式或目标手机/MFi 时重置）。

### 4. 无线蓝牙串口稳定性与离线车机校时
- **无线蓝牙串口增强（`shared/src/p1Wireless/`）**：多配对手机 `0x80` Apple 串口位清理（`PioneerAppleSerialProfilePolicy`）、HFP/A2DP 稳定窗口等待（`PioneerBluetoothReadiness.awaitStable`）、`index0` 异常占用释放（`PioneerSerialConnection` / `PioneerCallbackRepair`），全程受 `CamryAdaptation` 门禁保护。
- **离线车机 iAP2 自动校时（`0x4E0B`）**：在有线/无线 iAP2 识别、MFi 鉴权与主循环接入 `DeviceTimeUpdate (0x4E0B)` 解码（`Iap2DeviceTime`），锚定 `TrustedWallClock` 并联动 `CarPlayNightModeController`，解决离线车机 RTC 偏差导致日夜模式不自动切换的问题。
- **导航显示组件长度声明与有界 `0x5200` 重试**：补齐 `MaxDestinationNameLength`（64）与 `MaxManeuverDescriptionLength`（128），新增 `Iap2RouteGuidanceRefresh`（2.5 秒间隔、最多 5 次、收到 `0x5201`/`0x5202`/`0x5204` 即停），仅在有线与 Wi-Fi 运行期隧道（`RUNTIME_TUNNEL`）启用。

### 5. 精选合入的上游 DiPlay（`v0.2.23` 及后续）稳定性补丁
- **`#1471` / `#1465`**：`MicrophoneLifecycleWorker` 异步管理麦克风启停、`MicrophoneUplink` 关闭防抖、`CarPlayMediaEngine` 按 session 清理 `pendingMicrophone`。
- **`#1463`**：NCM USB 初期状态读取超时提高至 `300 ms`、`16 KiB` 池化缓冲防 ART GC 钉住阻塞，接入 `ncmLinkOpening` / `ncmStatusNotification` 诊断。
- **`#1425` / `#1426`**：AirPlay 配对前 `470` 状态门禁、`AirPlayConnectionLimits` 与 `prePairWatchdog`（`settings_limit_control_connections`，默认关闭）。
- **`#1468` / `#1419`**：`CarPlayFrontWindow` 后台重连保持前台全屏窗口、设置菜单复用、`iconExecutor` 异步解码自定义车标（`CustomAirPlayIconRollback`）。
- **`#1460` / `#1411` / `#1458`**：`CarHomeStart` 返回桌面诊断、`WirelessPermissions`、`AudioChannel.reportName()`（`PHONE` 记为 `"CALL"`）、加解密耗时与 `VideoStats` 帧间距指标（`shownGap` / `bunched`）。
- **`#1478`**：`Iap2LinkChannel.close()` 与 `combineFailures()` 异常循环自抑制保护（`hasCycle`）。
- **`#1480`**：`AndroidCarPlayLocationProvider` 实时定位回调改用 `SystemClock.elapsedRealtimeNanos()` 单调时钟判定新鲜度，避免离线车机 RTC 偏差误杀 GPS。
- **`#1479`**：`ExistingWifiManager.onLost()` 3 秒瞬断宽限期、关闭时立即中断唤醒线程，并在锁内结合 `lossRevision` 校验，不重置原宽限截止时间。
- **B5 协议安全、无线保活与实时音频补静音**：
  - `Iap2LinkEngine`：收到首包正常数据前对完全匹配的重复 `SYN+ACK` 重新回复 `ACK`（覆盖有线零应答、无线与序号回绕）。
  - `Iap2FileTransferReceiver`：封面传输改为按到达数据扩容，并限制跨未完成传输累计缓冲上限。
  - `Iap2WireCodec` + 有线 `0x4300` / 无线 `0x4e0e` 诊断解析：拒绝 CSM 字符串内嵌 NUL，异常载荷改用 `catch (Exception)` 防中断控制循环；`Iap2CsmChannel` / `Iap2LinkChannel` 控制消息队列上限提至 `1024`（保留 `1 MiB` 字节上限）。
  - `ScreenStream` (`ScreenCodec`)：以减法判断 NAL 长度前缀防 `0x7FFFFFFF` 整数溢出越界。
  - `Iap2Endpoint` + `Iap2FrameFormatter`：iAP2 诊断日志对 Wi-Fi 密码字段与对应 `raw-body` 脱敏（保留本地 `group(30)` 导航长度声明）。
  - `WirelessAirPlayHandshake` (`SetupKeepAliveWatch`)：无线 `CarPlayStartSession` + TCP accept + `deviceID` SETUP 后收到 RFCOMM EOF 时保活 Wi-Fi 隧道（`5 s` 超时守卫，含 `closed` 关闭前防起线程保护）。
  - `LostMusicFill` + `RtpSequenceGap`：仅针对无线非缓冲非 LPCM 实时音乐流启用丢包补静音（显式排除有线 LPCM/压缩流与缓冲流 `103`，以源帧字节 `pcmChannels * 2` 计算解码帧与静音写入），`AudioRenderer.close()` 补充 `queue.clear()`。

### 6. 默认配置与 Release 零开销门控
| 配置项 | 默认值 | 说明 |
|---|---|---|
| 连接方式 | **有线 USB** | 已验证主力路径；无线默认关闭 |
| 视频渲染 | **SurfaceView 直通** | 默认开启，适配 i.MX6 Freescale VPU H.264 硬解 |
| 音频路由 | **401 车机媒体槽** | 开箱即用；开启「车机蓝牙出声」后解锁外部 DSP 双模控件 |
| 开机自启 | **凯美瑞默认静默协调（非凯美瑞默认关）** | 仅在 API 25 凯美瑞适配下默认开启轻量限时协调（保留用户显式关闭设置，禁止无条件弹主页）；`PhoneBluetoothReceiver` 仍默认 `enabled="false"` |
| 调试与探针 | **Release 零开销** | `VideoPipelineTrace.enabled = false`；`DebugBridge` 仅在 `FLAG_DEBUGGABLE` 构建下允许启用 |

---

## 三、构建与验证门禁

与上游一致（详见 [docs/BUILD.md](docs/BUILD.md)），本仓库额外约定：
- 使用 JDK 21 + Gradle 9.5 + NDK `27.2.12479018`（或 CI 指定版本）+ CMake；
- 遵循 **先全量单测与 Lint、再构建 ARMv7 APK** 的门禁分离原则（见 `.github/workflows/android.yml` 与 `AGENTS.md`）：
  ```sh
  # 1. 全量单元测试与 Lint
  ./gradlew -PdiplaySourceOnly=true -PdiplayCarAbiOnly=true \
    :shared:testDebugUnitTest :common:testDebugUnitTest :home:testDebugUnitTest :pioneer-adapter:testDebugUnitTest \
    :mobile:lintDebug :home:lintDebug :maphost:lintDebug

  # 2. 全部通过后再单独构建 32 位 ARMv7 源码校验包
  ./gradlew -PdiplaySourceOnly=true -PdiplayCarAbiOnly=true :mobile:assembleDebug
  ```
- 本仓库不包含任何签名证书（`.jks`）、车机实采隐私日志或私有 MFi 认证资产。

---

## 四、参考文档与外部技术标准

### 1. 仓库内上游文档
- [上游英文说明](docs/UPSTREAM-README.md) · [上游中文说明](docs/UPSTREAM-README.zh-CN.md)
- [安装与连接指南](docs/INSTALL.md) · [兼容性与排障](docs/COMPATIBILITY.md) · [连接可靠性说明](docs/CONNECTION_RELIABILITY.md)
- [同局域网 / 现有 Wi-Fi 连接](docs/EXISTING_WIFI.md) · [无线流畅度优化](docs/SMOOTH_WIRELESS.md) · [无线诊断](docs/WIRELESS_DIAGNOSTICS.md)
- [缓冲音频说明](docs/BUFFERED_AUDIO.md) · [方向盘导航音量](docs/NAVIGATION_WHEEL_VOLUME.md) · [仪表歌名卡片](docs/CLUSTER_MUSIC_CARD.md)
- [启动器集成接口](docs/LAUNCHER_INTEGRATION.md) · [构建说明](docs/BUILD.md) · [测试指南](docs/TESTING.md) · [隐私声明](docs/PRIVACY.md) · [第三方开源许可](docs/THIRD_PARTY_NOTICES.md)

### 2. 外部技术标准与平台文档
- **Android 7.1.2（API 25）官方开发文档**：`MediaCodec`、`AudioTrack`、`AudioManager`（Audio Focus）、`UsbManager`、`VpnService`、`PowerManager`、`UsageStatsManager` 与 `AccessibilityService`。
- **高德地图车机版标准广播协议**：`AUTONAVI_STANDARD_BROADCAST_SEND` / `AUTONAVI_STANDARD_BROADCAST_RECV`（`KEY_TYPE=10001` 引导信息、`KEY_TYPE=10019` 状态通知与查询）。
- **底层开源协议与编解码组件**：[lwIP 2.2.1](https://savannah.nongnu.org/projects/lwip/)、[BoringSSL](https://boringssl.googlesource.com/boringssl/)、[FFmpeg 7.1.1](https://ffmpeg.org/)。
- **目标车机硬件基线**：2021 款丰田凯美瑞（XV70 8.5 代）NXP i.MX6Q Cortex-A9 / Freescale VPU / 先锋 A 导航（152 固件）实车只读基线。

---

## 五、致谢与许可

- 本项目基于 [DiPlay](https://github.com/shihabal3amri/DiPlay)（**GPL-3.0**）与 [xcertplay](https://github.com/shilapi/xcertplay)（**GPL-3.0**），首页与设置界面适配自 [DiAuto](https://github.com/shihabal3amri/DiAuto)（**AGPL-3.0**，详见 `docs/licenses/`）。
- **免责声明**：本软件非 Apple 认证产品，按原样提供（AS-IS），不提供任何担保；请勿在行车过程中操作设置界面。
