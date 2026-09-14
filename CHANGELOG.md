# Mooncontroller 更新日志（Changelog）

> 版本号格式沿用上游约定：`alpha.x.y` —— `x` 为里程碑，`y` 为迭代。`versionCode` 单调递增。
> **本分支（Mooncontroller）是 [FxxkMoondrop](https://github.com/bqj6666/FxxkMoondrop) 的二次开发版**，
> 已移除 LSPosed/Xposed 形态，转为未 root 可用的纯 App。版权与修改声明见 [NOTICE.md](NOTICE.md)。
> 时间线：`alpha2.42` 起为本分支条目；`alpha2.41.6` 及更早为**上游**条目（原文保留）。

---

## 未发布（main 分支）

### 仓库精简：移除零引用资源与过时文档

纯仓库整理，**不改动任何功能**，无版本号变更。

- **删除零引用资源**（全仓库反查确认无任何代码/布局/manifest 引用）：
  - `app/src/main/res/drawable/ic_pause.xml`、`ic_stop.xml` —— 上游遗留的播放/停止图标，
    对应的播放器交互已随弹窗一并移除
  - `app/src/main/assets/ga2_icon.png` —— 上游遗留图片
- **删除 `ARCHITECTURE.md`** —— 其章节（GMS 进程 Hook 注入、LSPosed 模块入口路由、
  弹窗布局架构、蓝牙详情页控制面板注入）绝大多数描述本分支**已删除**的形态，保留会误导读者。
  README / README.en 的目录树与「文档状态」表已同步。
- **重写 `DEVELOPMENT.md`** —— 剔除已失效章节（LSPosed 模块元信息、EDF 作用域注入、
  弹窗布局修改、设备详情页注入、`PrefsProvider` 跨进程、GMS 进程日志 Tag），
  并按当前单进程纯 App 形态补齐：真实依赖清单、真实组件表（4 Activity / 1 Service /
  3 Receiver / 0 ContentProvider）、真实日志 Tag、ANC 映射回退铁律。
- **删除 `RELEASING.md`** —— 它是**维护者自用的发版 SOP**，对任何外部读者都没有价值，
  且已失修（示例版本号停在 `alpha2.48`、要求同步早就不存在的「README 头部版本号」）。
  其中对外部读者有用的部分（`keytool` 生成密钥库、`apksigner verify` 校验）已并入
  `DEVELOPMENT.md`；GPL-3.0 合规要点本就落在 `NOTICE.md`。
  README / README.en 的目录树与「文档状态」表、`NOTICE.md` §4.2 已同步。
- `NOTICE.md` §4.1 已登记上述被删除文件（GPL-3.0 §5(a) 持续义务）

## alpha2.50 (290)
### 下行命令去重 + 断连恢复链路全量落 AppLog
- **GAIA 下行命令 1 秒窗口去重**：`writeCommand()` 按 `(feature, command, payload)` 完全相同的
  请求去重，抑制多个调用方叠加造成的重复查询——实测连接建立后 3.5 秒内曾发出 6 次 ANC 查询
  与 5 次电量查询。只去重完全相同的请求（`SET` 与随后的 `GET` 是不同 command；载荷不同的
  `SET` 不会被误吃）。
- **断连恢复链路全量落 `AppLog`**：此前仅写 logcat，而真机日志包里的 logcat 并不包含本应用
  TAG，导致 `status=8` 之后约 18 秒的重连失败过程**完全不可观测**。现补齐候选地址切换、
  连接挂起超时（含 limit 与 verified）、扫描超时等全部分支。
- **断开日志补充 `upForMs`**（链路存活时长），用于区分「刚连上就断」与「稳定运行后断」。
- **后台轮询「链路忙」日志 60 秒节流**：原为每 5 秒 × 每轮 2 个地址 = 每 5 秒两条，
  22 分钟刷 500+ 行，是 `AppLog` 被淹没的主因。
- **文档整理**：README 的「版本历史」补全至 `alpha2.50` 并改为紧凑表格；移除 `screenshots/`
  目录及 README 中对它的引用（那两张图摄于上游版本，上游有「关于」页与顶部运行提示条，
  与本分支界面不符，保留会误导）。
- 版本号升至 **alpha2.50**（versionCode 290）

## alpha2.49 (289)
### 修复「抗风 / 透传按钮相反」+ 补齐断连诊断
- **根因**：`readAncMap()` 组装自定义映射时，**用户未填写过的档位回退到「名义默认映射」
  `[1,2,3,4]`，而不是该型号的档案映射**（Golden Ages 2 为 `[1,2,4,3]`）。设备码 3 与 4 在
  不同型号上分别对应「抗风」与「透传」，因此该回退会把二者对调。而设置页「改任意一格即置
  `anc_map_custom=1`」的设计，使得用户只要碰过一个档位，其余三格就会被静默改写。
- **修复**：未填写的档位改为按型号档案回退；新增一次性迁移 `healStaleCustomAncMap()`
  （标记 `anc_map_migrated_v3`）清除历史残留；设置页编辑时改为四档全量落库。
- **可观测性**：GAIA 下行写入、`setSpatial` / `setHeadTracking` / `setGain` / `setLed` 的
  用户动作与链路状态全部落 `AppLog`；断连日志补充链路存活时长。
- 真机验证：`anc SET ui=2 -> dev=4`（点「透传」发出设备码 4）、`anc SET ui=1 -> dev=2`
  （点「降噪」发出设备码 2），与 Golden Ages 2 的型号档案一致。
- 版本号升至 **alpha2.49**（versionCode 289）

## alpha2.48 (288)
### GitHub 分发收尾：GPL-3.0 合规与文档整理
- **新增 [`NOTICE.md`](NOTICE.md)**：版权归属、许可证，以及本分叉的**逐项修改声明**
  （GPL-3.0 §5(a) 的核心义务），含被删除 / 新增 / 修改的文件清单与修改日期。
- **新增 `RELEASING.md`**（后被移除，见顶部「未发布」条目）：GitHub 场景的发版流程、
  GPL-3.0 合规检查清单、推送前的隐私检查命令、签名冲突等常见问题处理。
- **新增 App 内「开源许可」页**（设置 → 开源许可）：GPL-3.0 全文离线阅读（随包携带
  `assets/gpl-3.0.txt`）、完整版权署名（含上游作者 bqj6666）、本版本对应源代码链接、
  第三方组件清单与免责声明。一并对冲了构建期剔除 `META-INF/NOTICE*` 导致的
  Apache-2.0 §4(d) 署名缺失问题。
- **README 全面改写**（`README.md` / `README.en.md`）：改为纯 App 形态描述，新增
  「⚠️ 非官方项目」声明与「与上游的关键区别」对照表、GPL-3.0 与对应源代码链接；
  移除 LSPosed 模块、Fast Pair 弹窗、7 项权限检查等已过时的内容。
- **隐私清理**：源码注释中的真实耳机 MAC 地址替换为示例值 `AA:BB:CC:11:22:33`；
  对全部 git 跟踪文件扫描确认无个人路径、无 MAC 地址、无个人邮箱。
- **删除上游 LSPosed 残留**：`SCOPE` / `SOURCE_URL` / `SUMMARY` / `docs/module/README.md`
  四个模块仓库元数据、LSPosed 模块镜像 workflow（`.github/workflows/sync-module-release.yml`）、
  以及描绘已移除功能的 `screenshots/about.png` 与 `screenshots/fastpair.png`。
- **CI 调整**：推送分支只产出构建 artifact，打 tag 才发布 Release，避免每次提交都刷出一个预发布。
- 为分叉新增的源码文件补 GPL-3.0 许可头（含 SPDX 标识与上游出处）。
- 版本号升至 **alpha2.48**（versionCode 288）

## alpha2.47 (287)
### 断开差集按设备族去重 + poll 失败落 AppLog
- **`pollConnected()` 的 catch 补 `AppLog.e`**：此前异常只写 logcat，导致日志里出现
  「某段时间完全没有 poll 记录」时无法区分「没跑」和「跑挂了」。
- **断开差集按设备族去重**：同一副耳机在系统里同时存在 BR/EDR 与 LE 两个地址，
  两个 `lastSeen` 条目会在断开时各触发一次 `disconnect()`，第二次因 `deviceAddress`
  已被置 null 而留下 `GAIA disconnected: `（空地址）噪声。现按 4 字节前缀（设备族）
  去重后再断开。
- 版本号升至 **alpha2.47**（versionCode 287）

## alpha2.46 (286)
### 修复 GAIA 连接每 10~11 秒被「自己掐断」的抖动 + 后台监听开关一次性迁移
- **根因（三处串联）**：
  1. `pollConnected` 的 `lastSeen` 差集按**完整地址**比较，耳机在 `AA:BB:CC:11:22:33`
     与 `AA:BB:CC:11:33:44` 两个地址间摆动时被误判为「断开」→ 对刚建立的 GAIA 调 `disconnect()`。
  2. 同一副耳机的 BR/EDR 与 LE 两个条目各调一次 `connect()`，第二个地址不相等时走
     `disconnectInternal()`，拆掉刚连上 / 正在 service discovery 的 GATT。
  3. `BluetoothDevice.name` 为 null 时整轮跳过（日志实证 `hfp=1` 却无 Moondrop 命中）。
- **修复**：新增 `GaiaBleClient.sameFamily()` 与 `isLinkBusyFor()`，所有「是否同一设备」
  的判断统一改为比较 4 字节前缀；`isLinkBusyFor` 带超时（已验证 12s / 未验证 6s）避免
  卡死在坏地址；无名设备按设备族认领广播记录。实测连接稳定 96 秒无断开（上一版 10~11s 断一次）。
- **`cfg.enable` 一次性迁移**：新增 `MoondropApp`，将存量用户的 `cfg.enable` 置为 `true`
  并写入 `enable_migrated_v2` 标记，确保老用户升级后默认开启后台监听。
- **补 release 签名链**：`signingConfigs.release` 增加环境变量 / Gradle 属性双通道取值。
- 版本号升至 **alpha2.46**（versionCode 286）

## alpha2.45 (285)
### 探测链路加固：proxy 自愈 + 广播兜底记录
- **profile proxy 注册自愈**：`registerProfileProxies()` 抽为独立方法，`onCreate` 后
  每 8 秒重试一次（最多 6 次），解决部分机型上 `getProfileProxy` 异步返回慢 / 回调丢失
  导致 A2DP/HFP 列表始终为空的问题。日志可见 `profile proxy not ready, retry #1` → `ready`。
- **广播兜底记录**：新增 `noteConnectedDevice()` / `noteDisconnectedDevice()` /
  `broadcastRecordFresh()`。当 profile 探测与 GATT 都拿不到设备时，用 `ACL_CONNECTED`
  广播记下的设备兜底（3 分钟新鲜度窗口，或 GAIA 仍连着即视为在线），实测 2.3s 完成重连。
- **无名设备认领**：部分机型上 profile proxy 给出的 `BluetoothDevice.name` 为 null，
  现按设备族用广播记录中的名字认领。
- **版本号修正**：`versionName` 此前长期停留在 `alpha2.41.7`（而代码实际已到 alpha2.44），
  本次一并修正并同步 `versionCode`。

## alpha2.44 (284)
### 修复连接后约 20 秒才出现通知控件
- **根因**：LE 地址解析时错选了耳机的 **LE Audio 绑定**（`-lea` / `LE Audio` 后缀的
  广播设备），而非 GAIA 服务所在的那个 LE 端点，导致要先等一次扫描超时才能落到正确地址。
- **修复**：`resolveLeAddress()` 优先选择暴露 GAIA 服务的设备，LE Audio 绑定降级为兜底
  （`leAudioFallback`）。实测连接后到 GAIA 就绪由约 20s 缩短至 1.34s。

## alpha2.43 (283)
### 常驻通知加入空间音频 + 改名 Mooncontroller + 首连时延优化
- **常驻通知**新增**空间音频开关 + 3 档头部追踪**切换；通知显示项可自定义。
- 应用更名为 **Mooncontroller**，替换启动图标为自适应图标（含前景层）。
- GAIA 首连时延优化：减少不必要的候选轮换与超时等待。

## alpha2.42 (282)
### 移除 LSPosed/Xposed 形态，转为未 root 可用的纯 App
- **删除模块形态**：移除 `XposedEntry` / `FastPairHookEntry` / `HookHelper` /
  `MoondropBooter` / `xposed-api-stub.jar` / `tools/post_edf.py` 与
  `META-INF/xposed/*` 元信息。
- **删除 Fast Pair 弹窗**：不再注入 GMS 的 `HalfSheetActivity`，也不再提供悬浮卡片；
  相关文件 `PopupGate` / `ControlPanel` / `DeviceDetailsPanel` / `CtrlBus` /
  `PrefsProvider` 一并移除。
- **新增常驻通知控制中心**：`NotifCenter` / `NotifConfig` / `NotifSettingsActivity` /
  `NotifActionReceiver`——通知内直接显示电量、切换降噪四模式，点击打开应用。
- **权限检查页缩减为 6 项**：移除悬浮窗权限检查（弹窗已不存在）。
- **非 root 保活**：开机自启广播 + 30 秒心跳自检 + 电池白名单引导，替代原模块形态的保活链。
- 取消发布不再需要的 LSPosed 模块镜像工作流。

---

## 上游历史（FxxkMoondrop）

> 上游项目为 **LSPosed/Xposed 模块**，注入 GMS（`com.google.android.gms`）Hook 高通
> GAIA 蓝牙协议 + Moondrop 私有 `9ECA0000` 协议。以下条目中的模块 / 弹窗 / 注入等内容
> **仅描述上游历史**，不适用于本分支。

<details>
<summary><b>展开查看 alpha2.41.6 及更早的上游更新日志</b>（原文保留）</summary>

---
## alpha2.41.6 (280)
### 首次关闭弹窗后 GAIA 就绪不再二次弹窗
- **根因**：弹窗有两条触发通道都汇聚到 `postShow` 防重，但首次弹窗走 ACL 通道（FastPairHook 直接弹，设备名未写入 `connectedShown`）；用户关闭后走 PopupGate 通道，`pollConnected` 每轮对同一设备反复 `tryShowConnectedDeferred` 重建 pending，旧 `cancelPending()` 只清一次，等 GAIA 就绪再次弹窗。旧 12s 窗口 + 关一次 pending 治标不治本。
- **修复（3 文件）**：
  - `PopupGate.kt`：新增 `userClosedKeys` 集合；`tryShowConnectedDeferred`/`tryShowConnected` 入口加"用户已关闭则跳过"拦截；新增 `markUserClosed()` 登记设备并清除 pending；断开时清除登记（`tryShowDisconnected`），允许下次连接再弹。
  - `FastPairHookEntry.kt`：HalfSheet onDestroy 发 `SHEET_CLOSED` 广播时 `sLastShowMs = System.currentTimeMillis()`（让 postShow 12s 防重窗口生效）并带出设备名。
  - `HeadsetReceiver.kt`：`SHEET_CLOSED` 分支取设备名/地址调 `PopupGate.markUserClosed()`。
- **行为**：仅在"用户关闭弹窗"这条路径增加拦截，不影响正常连接与其他型号（GA2/布丁/猫咖/MOCA）回归；断开清除登记，下次连接仍正常弹窗。
- 版本号升至 **alpha2.41.6**（versionCode 280）

## alpha2.41.5 (279)
### Space Travel 2 映射写库 + 弹窗防重
- **设备库**：Space Travel 2 加入 PROFILES（ANC AudioCuration 映射 `[1,2,4,3]`：关=1/降噪=2/透传=4/抗风=3，与 GOLDEN AGES 2 一致），实测不再需手动设置设备码；DcProfile 增益 `gainMap` 修正为 `[2,1,0]`（真机实测 0x00=高/0x01=中/0x02=低 反向），档位名不再颠倒。
- **弹窗防重**：`postShow` 增加统一防重——弹窗还开着（`sHalfSheetActivity != null`）或距上次显示低于 12s 不再弹新窗，ACL 与 PopupGate 两条通道汇聚到 postShow 后不会弹两次；弹窗关闭（HalfSheet onDestroy）时应用侧 `cancelPending()` 取消排队连接弹窗，GAIA 就绪/超时不再二次弹。行为：连上只弹一次，等待 GAIA 就绪后同一弹窗刷新为可控制，或关闭后改在 App 操作。
- **文档**：README 版本头与版本历史同步至 alpha2.41.5。

## alpha2.41.4 (278)
### RFCOMM 帧切分重构 + 能力探测响应驱动降级
- **新增 GaiaRfcommFramer 流式状态机**：SPP 流按官方 TransportProtocol 精确切帧——FF 传输帧按 Len 字段切、裸 PDU（00 1D）按下一帧起始/ burst 结束切、半截帧跨 burst 保留续读；修复设备对每个响应双发（裸 PDU + FF 帧各一遍）时粘包错切、device info 串乱码尾巴的问题，GaiaRfcommTransport readLoop 改为逐 PDU 分发。
- **CapabilityProbe 响应驱动能力降级**：不回能力位图的设备（如 Space Travel 2 走 RFCOMM）由真实回包驱动——新增 onFeatureResponseSeen()（DAC/LED/空间音频任何响应都标记能力，无硬编码）、onBasicAlive()（BASIC 版本/型号响应证明链路活着，超时"无 ANC"结论可信）；GaiaPacketHandler 处理 BASIC cmd0（GET_GAIA_VERSION）。
- **探测节流防重连风暴**：startProbes() 8 秒内重复调用（RFCOMM 抖动重连风暴）只轻量补发 cmd1/cmd4，跳过 ANC 阶梯与超时重发链，探测循环不再叠加刷屏；reset() 清零节流基准。
- TX 路径零改动：仍发裸 PDU，GA2/布丁等已验证设备行为不变。
## alpha2.41.3 (277)
- **运行时权限申请补 BLUETOOTH_SCAN**：OverviewFragment.requestNeededPermissions/fixPermission 与 PermissionActivity.fixPermission 把 BLUETOOTH_CONNECT 申请数组扩为 CONNECT+SCAN（与官方 Moondrop App 一致）；PermissionChecker 蓝牙权限改为同时检测 CONNECT 与 SCAN。实测 Space Travel 2 依赖 BLE(9ECA0000) 控制，LE 扫描缺 BLUETOOTH_SCAN 抛 SecurityException 导致 BLE 通道挂掉、App 被逼回退 RFCOMM、GAIA 能力不完整的问题。

## alpha2.41.2 (276)
### 连接稳定性增强：MOCA 等 dual-mode 设备 RFCOMM/SPP 兜底
- 单候选分支做 LE → TRANSPORT_AUTO → RFCOMM 三级升级兜底（默认，所有设备）
- LE 与 TRANSPORT_AUTO 均失败(status=147)时，主动尝试 RFCOMM/SPP，解决 MOCA(猫咖) 等 LEE GATT 被 BR/EDR 挤掉无法建立 GAIA 控制通道的问题
- 新增 rfcommFallbackTried 标志：每次连接会话重置，RFCOMM 失败不再刷屏，等 detect 下轮 re-scan
- 防护：useRfcomm 已连时直接复用，避免 detect 轮询的 connect() 断开 RFCOMM
- 日志增强：`LogCollector` 在系统信息一节补充设备 OS 详情——`Build.VERSION.CODENAME`/`INCREMENTAL`/`SECURITY_PATCH`（安全补丁）、`Build.VERSION.BASE_OS`/`PREVIEW_SDK_INT`、`Build.DISPLAY`（如 ColorOS 完整版本串）、内核版本 `System.getProperty("os.version")`，便于适配与定位问题。
## alpha2.41.1 (2026-08-31)
- **修复日志导出 EACCES（Permission denied）**：部分 ColorOS 系统上 `getExternalFilesDir` 返回的 `/Android/data/.../files/Download/logs/` 路径在写 ZIP 时被存储策略拦截，日志抓取报「保存失败」。`LogCollector` 打包目录改为应用内部 `filesDir`（绝对可写），导出链调整为 Root 复制公共根 → MediaStore 写入系统公共下载（Android 10+ 免存储权限）→ 兜底内部目录，确保日志 ZIP 任何 ROM / 有无 Root 都能保存并分享。

---
## alpha2.41.0 (2026-08-31)
- **蓝讯系连接稳定性 + 太空漫游2（Space Travel 2）适配**：
  - `GaiaBleClient`：dual-mode TWS（BR/EDR+LE）在服务发现阶段易被 LE 连接挤掉（status=147）；新增 `lastConnectedAddr` + `transportAutoTried`，纯 LE 持续失败时 `transportFor()` 回退 `TRANSPORT_AUTO`，单候选断连时记录地址延迟重连同一地址（900ms），成功发现 GAIA/9ECA service 时重置标记。
  - `AncProfileLib`：新增 `SPACE TRAVEL 2`（BT8932F，中科蓝讯）DC 档案——无空间音频、三档增益、恒等映射（0=低 / 1=中 / 2=高）；为 `DC_PROFILES` 列表里的 PUDDING 条目结尾补逗号以容纳新档案。
  - 说明：太空漫游2 ANC 走标准 GAIA ANC_V2 恒等映射（关=00 / 降噪=01 / 透传=02），无需 AudioCuration 映射表；ANC 能否切换取决于连接链路能否探测到 ANC_V2，本次连接稳定性修复即为其前置。
- 版本号升至 **alpha2.41.0**（versionCode 274）


## alpha2.40.1 (2026-08-30)
- **Fast Pair 弹窗「设置」按钮改为跳转系统蓝牙设备详情页**：不再跳转软件主界面 MainActivity。
  - 新增 `resolveMoondropAddress()`：从 `BluetoothAdapter` 已配对设备里用 `DeviceMatcher.isMoondrop()` 动态匹配 Moondrop 耳机蓝牙地址（**不硬编码 MAC**），找不到返回 null
  - 匹配到地址时，用 `:settings:show_fragment` + `:settings:show_fragment_args`(device_address) 打开 `Settings$BluetoothDeviceDetailActivity` 的 `BluetoothDeviceDetailsFragment`，进入系统蓝牙设备详情页（路径从 SettingsActivity 反编译确认）
  - **兜底逻辑**：动态匹配不到 Moondrop 地址时才回退到原 MainActivity，避免异常
- 版本号升至 **alpha2.40.1**（versionCode 273）

## alpha2.40.0 (2026-08-30)
- **控制面板搬进蓝牙设备详情页**：在 Settings 蓝牙设备详情页（BluetoothDeviceDetailsFragment）注入**降噪控制** 与 **功能控制**（空间音频 / 追踪 / 增益 / 指示灯）面板。
  - 纯注入 UI 组件（ControlPanel / DeviceDetailsPanel / CtrlBus），只调用回调，不持有 BLE / Gaia 单例引用，不动主界面 OverviewFragment / Moondrop 链路
  - **空间音频开关**：未连接时三重禁用（`isEnabled` + `isClickable` + `isFocusable` 均按 `state.connected` 置 false），配合 `safeCommand` 命令拦截，彻底避免未连接时能点击 / 切换
  - **降噪控制标题**：加 `topMargin = dp(16)`，不再紧贴卡片顶边
- 版本号升至 **alpha2.40.0**（versionCode 272）

## alpha2.38.10 (2026-08-29)

- **显示层中英文切换补全**：新增语言偏好（跟随系统 / 中文 / English，`cfg` 的 `lang` 键）。
  - **降噪面板**：ANC 模式按钮（关闭 / 降噪 / 透传 / 抗风 + 自适应 / 直播）与设置页 ANC 按钮映射行标签随语言切换
  - **日志弹窗**：日志抓取隐私声明弹窗、进度提示、保存路径提示、日志 ZIP 内分类文件名随语言切换
  - **检查权限页**：权限检测标题、状态头、权限项名称与详情、缺失提示、跳转失败提示随语言切换
  - 纯显示层改动，不改蓝牙 / ANC / 图标 / 逻辑；GMS 原生按钮（确定 / 关闭）保持不动
- 语言偏好通过 exported ContentProvider 供 GMS 进程弹窗跨进程读取

## alpha2.38.9 (2026-08-29)
- **显示层中英文切换（首批）**：概览 / 设置 / 关于 主界面三 Tab 顶部导航与标题、设置项标题与描述、关于页内容随语言切换
- 弹窗电量文字（左耳 / 右耳 / 充电盒 / 电量）随语言切换

## alpha2.38.8 (2026-08-27)
- **布丁 PUDDING（MD-TWS-056）适配**：借助 [PuddingPods](https://github.com/lingbai-rong/PuddingPods) 协议文档完成
  - GAIA v4 over Classic BT RFCOMM/SPP 连接（UUID `00001101-0000-1000-8000-00805f9b34fb`）
  - 5 档 ANC：关闭(0x00) / 自适应降噪(0x01) / 通透(0x02) / 抗风噪(0x03) / 基础降噪(0x04)
  - 三路电量：左耳 + 右耳 + 充电盒（GA2 仅左右耳）
  - 增益控制：低 / 中 / 高三档
  - 指示灯开关控制

## alpha2.38.7 (2026-08-27)
- **修复弹窗电量文字定位**：电量恢复写进 GMS 原生 `subhead`（耳机名副标题），位置天然在名称下方、图标上方，样式系统原生、无自绘背景
- 移除 alpha2.38.5 自绘 overlay + 硬编码 `batteryTopPx=1080`（导致电量跑到屏幕中央并带圆角胶囊背景）
- 电量文字格式恢复 `左耳 X% · 右耳 Y%`；仅当 `subhead` 缺失时才兜底自绘，且回退位置从 `PopupProfile` 屏幕布局库读取，不再散落魔法数字

- **修复弹窗电量显示丢失**：模式条从硬编码坐标改回动态定位（追踪 central_btn），不再覆盖原生 subhead 文本
- **修复弹窗降噪按钮无响应**：模式条动态定位后不再与设置按钮 overlay 重叠拦截触摸
- 模式条定位算法：central_btn 上方 → 设置按钮高度 + gap → 模式条底边，确保三层不重叠
- 修复工作目录整理后 aapt2/qemu 路径断裂（创建 symlink 恢复）



## alpha2.38.4 (2026-08-27)
- 弹窗图标+模式面板整体上抬 140px（6.1寸 icon 1520 / modeBar 1910；6.3寸 1576 / 1979），给设置按钮腾出空间，修复设置按钮与降噪面板重叠

## alpha2.38.3（2026-08-26，versionCode 263）——设置按钮完全克隆确定按钮 + 上方对齐

- 设置按钮恢复克隆 `minHeight`/`minWidth`，确保与确定按钮（`central_btn`）尺寸完全一致。
- 设置按钮改为放在确定按钮**正上方**，`schedulePlace` 动态获取确定按钮屏幕坐标后定位：`width=ref.width`、`height=ref.height`、`leftMargin` 同左对齐、`topMargin = ref.top - ref.height - 8dp gap`。
- padding 完全克隆（不再缩放 0.6f），视觉与确定按钮一致。

## alpha2.38.2（2026-08-26，versionCode 262）——弹窗布局按屏幕分档硬编码 PopupProfile

- 新增 `PopupProfile` 数据类 + `PROFILE_61`/`PROFILE_63` 两档配置，按屏幕分辨率+density 自动选档。
- 6.1 寸档（1216×2640 / density 3.0 / 460dpi）：图标 340px@top1660、模式条 top2050。
- 6.3 寸档（等比占位，待真机精调）：图标 352px@top1716、模式条 top2119。
- 图标、模式条、模式项图标/按钮/标签尺寸全部从 Profile 读取，不再散落魔法数字。
- 移除 `injectIconIntoTree` 调用（overlay 方案下不再需要遍历树注入原生 ImageView，避免双图标）。

## alpha2.38.1（2026-08-26，versionCode 261）——设置按钮修复 + 移除 SIM 断连

- 修复设置按钮注入逻辑（overlay 方案替代 parent.addView）。
- 移除 SIM 卡断连检测逻辑（误触发）。

## alpha2.38（2026-08-26，versionCode 260）——移除 PopupOverlay + 全部硬编码 UI 值修复

- 移除旧的动态 PopupOverlay 追踪逻辑，改为屏幕绝对坐标 overlay。
- 新增 `screenXY()`（`getLocationOnScreen`）跨窗口坐标系工具 + `schedulePlace()` 轮询等待 ref 布局完成。
- 设置按钮从 parent 插入改为 decor overlay，不再依赖 central_btn 的父容器。

## alpha2.37（2026-08-26，versionCode 259）——弹窗设置按钮对齐 + DC 自定义设置

- 弹窗设置按钮与确定按钮同行对齐（克隆样式插入父容器）。
- 扩展设备控制（DC）设置页新增自定义选项。

## alpha2.36.1（2026-08-26，versionCode 256）——修复 BLE 写队列死锁

- 修复 BLE writeCommand 队列在特定时序下死锁导致命令无法发出。

## alpha2.36（2026-08-26，versionCode 255）——BLE 写队列 + 连接状态读回

- 新增 BLE writeCommand 单路径写队列，避免并发写冲突。
- 连接成功后正确读回当前 ANC 模式状态（而非乐观更新残留值）。

## alpha2.35.3（2026-08-25，versionCode 254）——消除全部硬编码标签/映射

- 所有 ANC 模式标签、设备码映射统一收归 `AncProfileLib`，不再在 UI 代码中硬编码。

## alpha2.35.2（2026-08-25，versionCode 254）——移除 DeviceControlBridge 硬编码 gainMap

- 增益映射改用 `AncProfileLib.DEFAULT_DC`，不再在 Bridge 中硬编码。

## alpha2.35.1（2026-08-25，versionCode 254）——修复 gainMap [0,1,2]→[2,1,0]

- 设备值 0=高增益、2=低增益，映射顺序修正。

## alpha2.35（2026-08-25，versionCode 254）——SET 响应为 ACK 非状态

- SET 响应是 ACK 确认而非当前状态值，拆分 GET/SET 路由避免误解析。

## alpha2.34.1（2026-08-26，versionCode 261）——增益映射修复 + 空间音频开关 + 动态 gainCount

- 修复增益映射 + 空间音频总开关/子模式 + 动态 gainCount。

## alpha2.34（2026-08-26，versionCode 261）——DC callback 架构修复 + DcProfile 增益映射

- 修复扩展设备控制 callback 架构 + DcProfile 增益映射。

## alpha2.33（2026-08-26，versionCode 260）——DC 命令解锁 + 空间音频总开关

- 修复 DC 命令被 feature bitmap guard 误拦 + MaterialSwitch tint + 空间音频总开关与子模式重构。

## alpha2.31（2026-08-26，versionCode 258）——扩展设备控制 + libxposed API 102 迁移

- 新增增益/LED/空间音频扩展设备控制 + 电量缺失保留。
- 迁移到 libxposed API 102（LSPosed 2.1.1 兼容）。

## alpha2.30（2026-08-25，versionCode 257）——修复 getMap null

- 修复 customSet=true 时 getMap 返回 null 导致降噪解析失败。

## alpha2.29（2026-08-25，versionCode 256）——修复 ANC 刷新回到关闭

- 修复 connectedDeviceName 空值导致 ANC 刷新时模式跳回关闭 + 诊断日志。

## alpha2.28（2026-08-25，versionCode 255）——BLE 扫描统一 + M3Ui 弹窗构建器

- BLE 扫描统一 + writeCommand 单路径 + M3Ui 弹窗构建器 + 性能优化。

## alpha2.27（2026-08-25，versionCode 254）——GaiaBleClient 拆分 + 跨进程电量广播

- GaiaBleClient 拆分为 4 模块（GaiaBleClient/GaiaCommands/AncProfileLib/DeviceControlBridge）+ 跨进程电量广播。

---

## alpha2.26.10（2026-08-25，versionCode 253）——GET/SET 双向映射分离（GA2 固件读回 0-based 直传）

- **背景**：真机抓包发现 GA2 固件 **GET_MODE(cmd=3) 读回值**是 0-based 直传（0=关/1=降/2=透/3=抗），与 **SET_MODE(cmd=4) 的 1-based 枚举**（1=关/2=降/4=透/3=抗）是两套编码；旧代码用 SET 映射 indexOf 反查读回值，读到 0 时解析失败（ui=-1）导致按钮状态卡死。
- **实测证据**：SET [2]→读回[1]、SET [4]→读回[2]、读回稳定 [2,1,0,0]（payload[0]=mode 值，官方 Mode.java 同解析）。
- **改动**：`AncProfileLib.Profile` 增加独立 `getMap` 字段（GA2: [0,1,2,3]）+ `resolveGetMap()`；`GaiaCommands.ancUiFromDev` 支持档案 getMap，未命中档案/自定义映射回退 indexOf 反查（不影响其他机型）；`GaiaBleClient.readAncGetMap()` 传入解析。
- **验证**：编译 BUILD SUCCESSFUL，scope 注入 VERIFY OK，vc253 已装机；四按钮 SET→读回→UI 全链路实测闭环。
- **其他**：设置页 ANC 映射提示精简（移除 GA2 实测文案）；诊断日志扩充——LogCollector 新增「ANC 映射状态」小节（设备名/档案/生效 SET 映射）、GaiaBleClient 补 AppLog（ancSetMap/ancGetMap/ancModeParse），logcat 抓取 600→1000 行。

## alpha2.26.9（2026-08-24，versionCode 252）——ANC 型号档案库 AncProfileLib


- **背景**：GA2（梦回二）官方 App 实测设备码 **1=关闭 / 2=降噪 / 3=抗风 / 4=透传**，与 AudioCuration 名义编码（1=关/2=降/3=透/4=抗）中 3、4 顺序相反，默认映射导致透传与抗风互串。
- **新增 `AncProfileLib.kt` 型号档案库**：按设备名自动匹配实测映射（`GOLDEN AGES 2` → UI[关,降,透,抗] = dev[1,2,4,3]），每次连接自动套用；未实测型号回退 AC 名义默认映射。
- **生效优先级**：用户自定义（设置页编辑即标记 `anc_map_custom=1`）> 型号档案 > 默认映射。
- **协议隔离**：档案库仅 GAIA AudioCuration 路径（ancPath=8）生效；蓝讯/中科 9ECA（BleSourceSwitch）无任何 ANC 逻辑，绝不混用。
- 连接日志打印 `connected name=xxx ancProfile=...` 可实时验证档案命中；设置页自定义映射显示「当前生效」设备码。
- **验证**：编译 BUILD SUCCESSFUL；已打包签名装机 vc252。

## alpha2.26.8（2026-08-24，versionCode 251）——连接修复装机

- `leAddrVerified`：仅扫描确认过的 LE 地址才持久化，防 DUAL 设备 BR/EDR 地址误存为 LE 导致直连 GATT 超时；连接成功先刷新 GATT 缓存再发现服务（对齐官方 App refreshDeviceCache）。
- 真机听感验证：AC 1-based 映射（关/降/透）全部正确。

## alpha2.26.7（2026-08-24，versionCode 250）——回退 UNKNOWN→AudioCuration 违规链

- 全量审查发现 3 处把 `ANC_PATH_UNKNOWN` 当 AudioCuration 误发跨路径命令，违反「未知/未就绪绝不当特定能力」铁律；全部回退为不发送并提示原因。

## alpha2.26.6（2026-08-24，versionCode 249）——弹窗电量模拟残留修复

## alpha2.26.5（2026-08-24，versionCode 248）——弹窗抗风按钮可隐藏 + 去开关 toast

## alpha2.26.4（2026-08-24，versionCode 247）——连接链路提速 + 弹窗按钮恢复

## alpha2.26.3（2026-08-24，versionCode 246）——抗风按钮可隐藏 + Material Experience 界面

## alpha2.26.2（2026-08-24，versionCode 245）——ANC 按钮映射可配置化

- 设置页新增自定义降噪按钮设备码（0-5）编辑，SP cfg `anc_map_0..3` 覆盖默认映射。
- 默认映射按 GA2 实测改为 AC 1-based `[1,2,3,4]`。

## alpha2.26 / alpha2.26.1（2026-08-24，versionCode 243/244）——降噪控制重构按钮错乱修复

- AudioCuration 路径映射对齐 fxxk_alpha226 装机版；`fetchAncMode` 真正改用 `cmd=3(GET_MODE)`（此前文档已写但源码实为 cmd=41）；官方面板/主界面补齐第 4 模式「抗风」。

## alpha2.25（2026-08-24，versionCode 242 / versionName alpha2.25）——能力探测回退 cmd=41→3

- **背景**：alpha2.24 起降噪探测定为「能力位图未回时主动发 AudioCuration 只读探测定路径」，并按官方 App 逆向改用 `cmd=41(GET_CURRENT_ANC_SWITCH_CONF)` 读 GA2 降噪；实测 GA2 对 cmd=41 回包不稳，导致 `fetchAncMode` 读降噪路径判定不理想。
- **修改（GaiaBleClient.kt，以装机版 `fxxk_alpha226.apk` 反编译为准）**：
  1. `fetchAncMode` 的 AudioCuration 路径（`ANC_PATH_AUDIO_CURATION`）**回退到 `cmd=3(GET_MODE)`**：`writeCommand(F_AUDIO_CURATION, CMD_AC_GET_MODE, …)`；`else` 兜底分支同样发 `cmd=3`。
  2. `setAncMode`：`ancPath==-1(UNKNOWN)` 时规整为 8 后走 `ancDevFromUi`，再按 `i==2(ANC_V2)→writeCommand(2,2)`、`i==8→writeCommand(8,4)`、`i==32(ANC_V1)→writeCommand(32,4)` 发送。
  3. 关键常量：`CMD_AC_GET_MODE=0x03`、`CMD_AC_GET_SWITCH_CONF=0x29(41)`、`CMD_AC_SET_MODE=0x04`。
- **产物**：`fxxk_alpha226.apk`（已装机验证）。LSPosed 中「启用模块」+ 作用域 `com.google.android.gms` 已勾选。
- **验证**：真机 GA2（Golden Ages 2）装机，LSPosed 激活 + GMS 作用域重启（先关蓝牙），GMS 进程换新 pid 重新注入 hook。降噪读回 cmd=3。

## alpha2.24（2026-08-24，versionCode 241）——官方 App 逆向证据落地：GA2 走 ANC_V2

- **背景**：需要确认 GA2 降噪到底走哪条 ANC 协议路径，不硬编码型号。
- **逆向证据**：官方 MOONDROP App 用 **QTIL AudioCuration(feature=0x08) + `cmd=41(GET_CURRENT_ANC_SWITCH_CONF)`** 读 GA2 降噪（GA2 走 ANC_V2，而非 AudioCuration）。
- **修改（GaiaBleClient.kt）**：回退探测发相同命令，靠真实回包确认走向 AudioCuration 路径；`handlePacket` 增加 `RX raw` 原始字节日志；按回包 `feature` 判定 ANC 路径（GA2 走 ANC_V2 0x20，兼容 AudioCuration 0x08）。
- **验证**：实机确认 GA2 走 ANC_V2（0x20）。

## alpha2.23（2026-08-24，versionCode 240）——降噪刷新「跳回关闭」bug 修复（恒等映射 + ancPath 显式化）

- **背景**：降噪控制切换后刷新又跳回「关闭」，ANC 路径映射错乱。
- **修改（GaiaBleClient.kt / GaiaCommands.kt）**：ANC 路径恒等映射；`ancPath` 显式化；降噪读取改用 `cmd=41(GET_CURRENT_ANC_SWITCH_CONF)`（GA2 等新协议耳机不回 V1 cmd=3）；`cmd=41/42` 返回 settledActions 字节流，在实测确认映射前仅记录原始字节做证据，不调用 V1 `parseAncMode`。
- **验证**：已装机验证。

## alpha2.22（2026-08-24，versionCode 239）——取消乐观更新 + 官方高通协议（AudioCuration）落地

- **背景**：按官方协议重构 GAIA 连接，取消「乐观更新」，改为以设备真实回包为准。
- **修改（跨 GaiaBleClient / GaiaCommands / AncBridge / FastPairHookEntry / HeadsetReceiver / OverviewFragment）**：
  1. 能力位图截断检测（payload 长度非 4 的倍数 → 保持 UNKNOWN，宁降级为无 ANC 也不误发错命令）。
  2. 能力探测终态 `capabilityProbeDone / capabilityProbeTruncated / ancAcProbeActive`；断开与每次新 GATT 会话均重置。
  3. 主动只读探测：GA2 只回电池不回能力位图时，超时后主动发 AudioCuration `GET_MODE` 探测，靠真实回包定路径。
  4. `AncBridge.sendAncStatus()` 广播能力状态给 GMS 弹窗，驱动降噪按钮三态。
  5. ANC_V2 恒等映射；`cachedLe` 记录设备名 `cachedLeName` 防多台串扰。
  6. `setAncMode` 区分「能力未就绪/无 ANC」与「该路径不支持此模式」，均不发送防误发。

## alpha2.21（2026-08-24，versionCode 238）——连接锁到已学习 LE 地址，GA2 秒连

- **修改（GaiaBleClient.kt）**：`retryConnect` 优先用已学习 LE 地址（cachedLe），日志显示真实候选索引。
- **效果**：GA2 开盖 1.8s 秒连 GAIA 通道，不再 12s 超时轮换。

## alpha2.20（2026-08-24，versionCode 237）——已学习 LE 地址优先于 bonded 主地址

- **修改（GaiaBleClient.kt）**：连接候选里已学习 LE 地址优先于 bonded 中的 BR/EDR PUBLIC 主地址。
- **效果**：避免拿 PUBLIC 地址走 LE 后台等广播导致 12s 超时。

## alpha2.19（2026-08-23，versionCode 236）——修复降噪「时好时坏」

- **修改（GaiaBleClient.kt）**：能力探测标志断开/每次新 GATT 会话均重置，超时自愈重发。
- **效果**：修复 `ancPath` 卡死在 -1 导致的降噪控制时好时坏。

## alpha2.18（2026-08-23，versionCode 235）——修复「耳机已断开仍显示已连接」

- **根因**：LE 缓存丢失后 resolve 无法找回；init 环境决策有缺陷；`startScanForLe` 权限异常路径未复位扫描；`getConnectedMac` 主线程未命中仍返回 SP 陈旧缓存；`pollConnected` 同族双地址并发重复连接。
- **修复**：env 决策仅 hookOk 走 GMS 桥否则自扫兜底；`requestRemoteScan` 增加铁证日志；`startScanForLe` 所有失败路径复位；`getConnectedMac` 实时探测未命中即作废陈旧缓存；`pollConnected` 同族设备 GAIA 已连时 skip reconnect；Manifest 增加 `usesPermissionFlags="neverForLocation"`。
- **验证**：force-stop 后重启，cachedLe=9C:39 加载 → GAIA connected → 双耳 100%，双地址去重生效。


## alpha2.17（2026-08-23，versionCode 234）——修复 GA2（DUAL）连接不上（方案C）
- **根因**：GA2 是 DUAL 设备，bonded 里只有 BR/EDR PUBLIC 地址，真实 LE 地址（独立身份地址，前缀 12 位相同）只能靠 BLE 扫描广播获取；`resolveLeAddress` 只匹配 bonded 中 type=LE 同名设备 → 永远解析不出 → 拿 PUBLIC 地址走 `connectGatt(auto=true, TRANSPORT_LE)` 后台等广播 → 12s 超时死循环。
- **修改（GaiaBleClient.kt，全动态无硬编码）**：
  1. `connectGatt` 的 autoConnect 由 `true` 改 `false`（direct connect，4 处调用点）——配对已知地址立即直连，失败快速回调进入候选轮换/扫描兜底。
  2. resolve 不到 LE 地址且无缓存时，接线 `startScanForLe(device)`（按设备名 BLE 扫描发现独立 LE 广播地址，幂等）。
  3. 扫描命中后改用 `doConnectLe(ScanResult)`——用原始设备（保留 PUBLIC/RANDOM 地址类型，避免 getRemoteDevice 错配）。
- **验证**：assembleRelease + testDebugUnitTest 全绿（65 项）。

## alpha2.16.1（2026-08-23，versionCode 233）——运行日志导出 hotfix

- **修改（AppLog.kt / LogCollector.kt）**：新增 `dumpAll()`（runtime.log 全文 + runtime.1.log + 内存未落盘条目合并去重）；`init()` 加固（mkdirs 失败显式置 dir=null 记录失败原因）；`06_运行日志.txt` 改用 `dumpAll()`。
- **验证**：跨进程重启历史保留通过，内存增量去重正确。

## alpha2.16（2026-08-23，versionCode 232）——全链路运行日志（支持发给他人无 Root 手机测试）

- **新增 AppLog.kt**：内存环形缓冲 2000 条 + 文件 `filesDir/appslog/runtime.log`（≤512KB 自动轮转），线程安全、init 幂等、`hex()` 帧工具。
- **接入点（全链路）**：GaiaBleClient（连接/扫描/GATT/服务发现/协议识别/GAIA RX 帧）、BleSourceSwitchClient（9ECA 帧）、HeadsetDetectService（BT_EVENT/连接决策）。
- **LogCollector.kt**：新增 `06_运行日志.txt`；设置页文案 5→6 条。
- **验证**：testDebugUnitTest 全绿（65 项）。

## alpha2.15（2026-08-23，versionCode 231）——蓝讯 9ECA0000 完整协议客户端接入 + 自动识别协议

- **协议层（新，Java 自包含）**：`BleSourceProtocol.java`（帧 [A5][01][type][msgId][seq][len][payload]，命令/响应/通知，全套载荷编码与解析）+ `BleSourceSwitchClient.java`（事务层：单 pending + seq 匹配 + 超时 + 直读 + 语义化 API）。
- **自动识别协议（GaiaBleClient.kt）**：按 GATT 服务指纹路由（GAIA=QCC 系，9ECA0000=蓝讯系），不依赖型号名；onServicesDiscovered 改 GAIA optional。
- **修正生态位 bug（GaiaCommands.kt）**：SRC_FRAME_* / SRC_NOTIF_* 常量对齐官方值。
- **验证**：testDebugUnitTest 全绿（76 项），混编通过。

## alpha2.14（2026-08-23，versionCode 230）——开源发布（GitHub）基础版

- 首个开源 GitHub 版本（repo 起点），含 README、LICENSE、支持设备适配清单。

## alpha2.13（2026-08-23，versionCode 229）——Kotlin 迁移 28/28 完成 + Gradle/AGP 工程化

- 纯 Kotlin 源码（28 个 `.kt`，零 Java）；Gradle 8.9 + AGP 8.5.2 + Kotlin 1.9.22；clean 全量构建验证通过。
- 修复设置/关于页标题与状态栏重叠；修复切换 AMOLED 触发 recreate 后页面丢失。

## alpha2.12（2026-08-23，versionCode 228）——M3 三页 Fragment 架构

- 主页 / 设置 / 关于三页 Fragment 架构，全部 Material 3 组件化。

## alpha2.0（2026-08-23，versionCode 200）——官方 Material 3 组件化重构

- UI 全面迁移到官方 Material 3 组件；版本号 alpha1.40 → alpha2.0（vc 140 → 200）；Hook/GAIA/蓝牙链路零改动。
- 新 M3 构建链（tools/build_m3.py）：aapt2 → gen_lib_rtxt → javac → D8 → 打包 → apksigner v3。

---

> **备注**：更早的 alpha1.x（vc 100-140，单体 Activity + 旧打包链）不在本仓库。上述版本历史含开发主区 alpha_src 迭代记录。
> **逆向声明**：本项目不包含 Moondrop App 任何代码/资源/反编译产物；hook 目标类名仅以字符串引用，仅供学习研究。

</details>
