# NOTICE — 版权、许可与修改声明

本文件是 **Mooncontroller**（原项目名 *FxxkMoondrop*）二次开发版的版权与修改声明。

依据 GNU GPL-3.0 **第 5(a) 条**，本仓库在此**显著地**声明：

> 本作品是 FxxkMoondrop 的**修改版**，修改内容与日期见下文第 4 节。

---

## 1. 上游项目

| 项 | 值 |
|---|---|
| 项目名 | FxxkMoondrop |
| 作者 | **bqj6666** |
| 仓库 | <https://github.com/bqj6666/FxxkMoondrop> |
| 许可证 | GNU General Public License v3.0 |
| 本分叉所基于的提交 | `24ecee0a3589cb64dda16277dd45d745352ec422` — *chore(module): bump version to alpha2.41.7 (versionCode 281)*，2026-09-07 |

---

## 2. 版权声明

- **上游部分**：Copyright (C) 2026 **bqj6666** 及 FxxkMoondrop 贡献者
- **本分叉新增与修改部分**：Copyright (C) 2026 **guwen777**

> 上游的原始版权声明、作者署名与许可证文本**均已完整保留**，未作任何删改。
> `LICENSE` 文件是 GPL-3.0 的**逐字原文**，未作修改（GPL-3.0 明确禁止修改许可证文本本身）。

---

## 3. 许可证

本仓库整体 —— 包括上游代码与本分叉的全部修改 —— 均以
**GNU General Public License v3.0** 授权发布。

- 全文见仓库根目录 [`LICENSE`](LICENSE)
- 也可在 App 内「**设置 → 开源许可**」中查看

你可以依据 GPL-3.0 的条款自由使用、研究、修改与再分发本程序。
**再分发时必须同样以 GPL-3.0 授权，并提供完整的对应源代码。**

---

## 4. 修改声明（GPL-3.0 §5(a)）

- **修改起始日期**：2026-09-12
- **修改的性质**：形态级重构。上游是「LSPosed/Xposed 模块 + 独立 App」双形态；
  本分叉**完全移除 LSPosed/Xposed 依赖**，转为**未 root 设备可直接使用的纯 App**。
- **当前版本**：`alpha2.50`（versionCode 290）
- **逐文件完整差异**：见 `git log`，或在 GitHub 上对比
  `bqj6666/FxxkMoondrop:main...guwen777:Mooncontroller:main`

### 4.1 被删除的上游文件

| 文件 | 原因 |
|---|---|
| `src/com/fxxkmoondrop/secret/XposedEntry.kt` | Xposed 模块入口，已无模块形态 |
| `src/com/fxxkmoondrop/secret/hook/FastPairHookEntry.kt` | 注入 GMS 的 Fast Pair Hook，已废弃 |
| `src/com/fxxkmoondrop/secret/HookHelper.kt` | Xposed Hook 反射辅助工具 |
| `src/com/fxxkmoondrop/secret/MoondropBooter.kt` | 模块作用域下的启动引导 |
| `src/com/fxxkmoondrop/secret/AboutActivity.kt`、`AboutFragment.kt` | 关于页（需求要求移除，改由「开源许可」页承担） |
| `src/com/fxxkmoondrop/secret/ControlPanel.kt`、`DeviceDetailsPanel.kt`、`CtrlBus.kt` | 系统蓝牙详情页注入面板（依赖 Xposed Hook） |
| `src/com/fxxkmoondrop/secret/PopupGate.kt` | Fast Pair 半屏弹窗控制（依赖 Hook） |
| `src/com/fxxkmoondrop/secret/PrefsProvider.kt` | 供 GMS 弹窗跨进程读取的 Provider（弹窗已移除） |
| `src/com/fxxkmoondrop/secret/SettingsActivity.kt` | 旧设置页壳，已并入 Fragment 架构 |
| `app/src/main/resources/META-INF/xposed/java_init.list`<br>`app/src/main/resources/META-INF/xposed/module.prop`<br>`app/src/main/resources/META-INF/xposed/scope.list` | Xposed 模块元信息 |
| `xposed-api-stub.jar` | 已改用 Maven 依赖，stub 不再需要 |
| `tools/post_edf.py` | EDF 注入 + 重签脚本，仅服务于模块形态 |
| `SCOPE`、`SOURCE_URL`、`SUMMARY`、`docs/module/README.md` | LSPosed 模块仓库（Xposed-Modules-Repo）专用元数据 |
| `screenshots/about.png`、`screenshots/fastpair.png` | 描绘的是已移除的「关于」页与 Fast Pair 弹窗，保留会误导读者 |
| `screenshots/home.png`、`screenshots/settings.png` | 摄于上游版本，界面含已移除的「关于」页与顶部运行提示条（本分支改为左上角圆点），保留会误导读者（`alpha2.50` 移除） |
| `CHANGELOG-alpha.md` | 上游内部日志，因含真实设备 MAC 而移除 |
| `app/src/main/res/drawable/ic_pause.xml`、`ic_stop.xml` | 上游遗留的播放/停止图标，对应的播放器交互已随弹窗一并移除，全仓库零引用（`alpha2.50` 后整理移除） |
| `app/src/main/assets/ga2_icon.png` | 上游遗留图片，全仓库零引用（`alpha2.50` 后整理移除） |
| `ARCHITECTURE.md` | 上游架构文档，其章节（GMS 进程 Hook 注入、LSPosed 模块入口路由、弹窗布局架构、蓝牙详情页控制面板注入）**绝大多数描述本分叉已删除的形态**，保留会误导读者（`alpha2.50` 后整理移除） |

### 4.2 新增的文件

| 文件 | 用途 |
|---|---|
| `src/com/fxxkmoondrop/secret/MoondropApp.kt` | Application 入口；承载 `cfg.enable` 一次性迁移 |
| `src/com/fxxkmoondrop/secret/NotifCenter.kt` | 常驻通知控制中心（电量 + ANC 四模式 + 空间音频） |
| `src/com/fxxkmoondrop/secret/NotifConfig.kt` | 通知显示项的**用户可编辑**配置模型与存储 |
| `src/com/fxxkmoondrop/secret/NotifSettingsActivity.kt` | 通知显示项编辑页 |
| `src/com/fxxkmoondrop/secret/NotifActionReceiver.kt` | 通知按钮的广播接收器 |
| `src/com/fxxkmoondrop/secret/LicensesActivity.kt` | 「开源许可」页（GPL 全文 + 署名 + 第三方依赖） |
| `app/src/main/res/layout/notif_ctrl.xml`、`notif_ctrl_compact.xml` | 通知的自定义布局 |
| `app/src/main/res/drawable/notif_btn_bg*.xml`、`ic_spatial.xml` | 通知按钮背景与空间音频图标 |
| `app/src/main/res/values/colors_notif.xml`、`values-night/colors_notif.xml`、`values/styles_notif.xml` | 通知主题色（随系统深浅色） |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`、`values/ic_launcher_background.xml`、`mipmap-*/ic_launcher_foreground.png` | 自适应图标 |
| `app/src/main/assets/gpl-3.0.txt` | GPL-3.0 全文副本，供 App 内「开源许可」页离线阅读 |
| `NOTICE.md` | 版权归属、许可证与逐项修改声明 |

### 4.3 修改的文件

**源码**（`src/com/fxxkmoondrop/secret/`）：

`GaiaBleClient.kt`、`GaiaConstants.kt`、`HeadsetDetectService.kt`、`HeadsetReceiver.kt`、
`GaiaCommands.kt`、`AncBridge.kt`、`DeviceControlBridge.kt`、`BatteryStore.kt`、
`AliveReceiver.kt`、`BootReceiver.kt`、`CapabilityProbe.kt`、`EnvProbe.kt`、
`DeviceMatcher.kt`、`LogCollector.kt`、`Lang.kt`、`M3Ui.kt`、`MainActivity.kt`、
`OverviewFragment.kt`、`SettingsFragment.kt`、`PermissionActivity.kt`、`PermissionChecker.kt`

主要改动内容：

1. **移除 LSPosed/Xposed 全链路**：删除模块声明、Hook 调用点、EDF 注入与模块元信息；
   包结构保持 `com.fxxkmoondrop.secret` 不变。
2. **移除 Fast Pair 弹窗**：不再注入 GMS 弹窗，也不再有悬浮卡片；改为
   **常驻通知控制中心**。
3. **GAIA 连接稳定性修复**：同一副耳机的 BR/EDR 与 LE 两个地址此前被误判为
   「断开 + 新设备接入」，导致链路每 10~11 秒被自行掐断一次。新增
   `GaiaBleClient.sameFamily()` / `isLinkBusyFor()`，所有设备身份判断统一改为
   比较 4 字节前缀（设备族）。
4. **GAIA 首连时延修复**：LE 地址解析此前会错选 LE Audio 绑定项，导致连接后约 20 秒
   才出现通知控件。
5. **探测链路加固**：profile proxy 注册自愈重试；广播兜底记录（`noteConnectedDevice`）；
   无名设备按设备族认领。
6. **后台监听改为默认开启**：原「停止后台监听」开关移除，改为
   `MoondropApp` 中的一次性迁移（`cfg.enable` → `true`）+ 设置页内开关。
7. **空间音频控制**加入常驻通知（开关 + 3 档头部追踪）。
8. **应用改名**为 *Mooncontroller*，替换启动图标。
9. **隐私清理**：示例注释中的真实耳机 MAC 地址替换为示例值 `AA:BB:CC:11:22:33`。

**构建与配置**：`app/build.gradle.kts`（版本号、release 签名链、packaging 规则）、
`app/src/main/AndroidManifest.xml`（移除模块声明与已废弃的 `.PopupActivity`，
登记 `MoondropApp`）、`gradle.properties`。

**资源**：`mipmap-*/ic_launcher.png`（全部密度的启动图标已替换）。

**CI**：`.github/workflows/android-ci.yml` 已改写 —— 移除 LSPosed 模块镜像同步步骤、
修正 Release 说明文案（去掉「EDF 注入」等模块形态描述，改为给出本版本对应的源码链接），
并把发布策略调整为「推送分支只出构建产物、打 tag 才发 Release」，避免每次提交都产生一个
预发布。原 `.github/workflows/sync-module-release.yml` 已删除：它镜像到上游作者的
`Xposed-Modules-Repo/com.fxxkmoondrop.secret` 仓库并依赖本分叉没有的 `MIRROR_TOKEN`，
保留只会导致每次打 tag 时 CI 失败。

**文档**：`README.md` / `README.en.md` 全面改写为纯 App 形态；`CHANGELOG.md` 顶部补充本
分叉条目；新增 `NOTICE.md`、`RELEASING.md`。本分叉**不予修改**的 `LICENSE` 保持原样。

### 4.4 后续版本增量改动（alpha2.48 之后）

4.1~4.3 是相对上游的**累计**改动；以下为本分叉自身版本推进的**增量**记录。

**alpha2.49**（versionCode 289，2026-09-12）

- **修复**：ANC 自定义映射在用户只修改部分档位时，未填写的档位回退到「名义默认映射」
  `[1,2,3,4]` 而非该型号的档案映射（如 Golden Ages 2 的 `[1,2,4,3]`）。由于设备码 3 与 4
  在不同型号上分别对应「抗风」与「透传」，该缺陷会导致部分机型上**透传与抗风两个按钮的功能互换**。
  现改为按型号档案回退，并新增一次性迁移（`anc_map_migrated_v3`）清除历史残留；
  设置页编辑任一档位时改为四档全量落库，避免其余档位被静默改写。
- **诊断**：连接、断连、重连恢复链路补全 `AppLog` 记录（此前仅写入 Logcat）。

**alpha2.50**（versionCode 290，2026-09-12）

- **优化**：GAIA 下行命令增加 **1 秒窗口去重**，抑制多个调用方叠加造成的重复查询
  （实测连接建立后 3.5 秒内曾发出 6 次 ANC 查询与 5 次电量查询）。
- **诊断**：断连恢复链路（候选地址切换、连接挂起超时、扫描超时等分支）全量落 `AppLog`；
  断开日志补充链路存活时长；后台轮询的「链路忙」日志改为 60 秒节流，避免日志被刷屏淹没。

**main 分支（仓库整理，未发版，2026-09-14）**

- 移除**零引用资源**：`app/src/main/res/drawable/ic_pause.xml`、`ic_stop.xml`、
  `app/src/main/assets/ga2_icon.png`（全仓库反查确认无任何代码/布局/manifest 引用）
- 移除 `ARCHITECTURE.md` —— 章节均描述本分支已删除的 LSPosed 形态，保留会误导
- 移除 `RELEASING.md` —— 维护者自用的发版 SOP，**非 GPL 合规所需文件**；
  其中对外部读者有用的构建/签名/校验命令已并入 `DEVELOPMENT.md`
- 按单进程纯 App 形态**重写** `DEVELOPMENT.md`（剔除 LSPosed 模块元信息等失效章节）

---

## 5. 如何获取对应源代码（GPL-3.0 §6）

GPL-3.0 要求：**分发目标代码（APK）时，必须一并提供对应的完整源代码。**

- 本分叉源码：**<https://github.com/guwen777/Mooncontroller>**
- 上游源码：<https://github.com/bqj6666/FxxkMoondrop>
- 每个 Release 对应的源码版本，请以上述仓库中**同名 git tag** 的提交为准。
  tag 与 APK 的 `versionName` 一一对应（如 tag `alpha2.47` ↔ APK `alpha2.47`）。

若你**只是自己编译使用**、不向他人分发，则不需要履行任何额外义务。

---

## 6. 第三方组件与许可

本 App 在运行时包含以下第三方库，其许可证与署名信息如下。

| 组件 | 版本 | 许可证 | 版权 |
|---|---|---|---|
| AndroidX（activity / appcompat / core / fragment / lifecycle / recyclerview / viewpager 等） | 见 `app/build.gradle.kts` | Apache License 2.0 | Copyright (C) The Android Open Source Project |
| Material Components for Android (`com.google.android.material`) | 1.12.0 | Apache License 2.0 | Copyright (C) The Android Open Source Project |
| Kotlin Standard Library (`org.jetbrains.kotlin:kotlin-stdlib`) | 1.9.22 | Apache License 2.0 | Copyright (C) JetBrains s.r.o. and Kotlin Programming Language contributors |
| Kotlin Coroutines (`org.jetbrains.kotlinx:kotlinx-coroutines-android`) | 1.7.3 | Apache License 2.0 | Copyright (C) JetBrains s.r.o. |
| JUnit (`junit:junit`，仅测试期) | 4.13.2 | Eclipse Public License 1.0 | Copyright (C) JUnit contributors |

**关于 Apache-2.0 署名**：Apache License 2.0 第 4(d) 条要求分发者保留
`NOTICE` 文件内容。本项目构建时通过 `packaging.resources.excludes` 剔除了
`META-INF/NOTICE*` 与 `META-INF/LICENSE*`（这些文件在合并时会大量冲突）。
为满足署名义务，本项目改为在 **本文件** 与 App 内
「**设置 → 开源许可**」页中**集中声明**上述组件的许可与版权信息 —— 效果等价且更易查阅。

---

## 7. 非官方声明

本项目是**第三方非官方项目**，与 **水月雨（Moondrop）** 及其关联公司
**没有任何隶属、合作、赞助或背书关系**。

- 「Moondrop」「水月雨」及具体产品型号名称为其各自权利人的商标，本项目仅作
  **指称性使用**（说明兼容的设备）。
- 本项目**不包含** Moondrop 官方 App 的任何代码、资源或反编译产物。
- 本项目借助 Moondrop 官方 App（`com.moondroplab.moondrop.moondrop_app`）所使用的
  私有蓝牙协议（GAIA / 9ECA0000）实现耳机控制与状态读取，**仅供学习与研究**。
- 使用本项目可能影响设备功能或导致保修失效，**风险自负**。

---

## 8. 关于上游「禁止商用」声明

上游 `README.md` 末尾写有「本项目仅供学习与研究……请勿用于任何商业用途」。

严格从许可证文本看，GPL-3.0 **第 10 条**禁止在分发时「附加任何进一步限制」，
而「禁止商用」不属于第 7 条允许附加的例外类型（第 7 条仅允许非商用之外的
特定限制，如商标、专利报复等）；且上游 `LICENSE` 文件为 GPL-3.0 标准全文，
**未附加任何 §7 条款**。因此从纯许可层面，GPL-3.0 授予你的权利（含商业性使用）
不应被该句 README 文字削减。

**但本分叉选择尊重上游作者的本意**：

- 本项目**不用于任何商业用途**，**不上架任何应用商店**，仅以源码形式发布在 GitHub。
- 如果你打算将本项目（或基于本项目的衍生作品）用于商业目的，请**先自行联系上游
  作者取得明确许可**。这是礼貌，也是最稳妥的做法。

---

## 9. 免责声明

本程序按「原样」提供，不附带任何明示或默示的担保，包括但不限于对
**适销性、特定用途适用性及非侵权性**的担保。在任何情况下，作者或版权持有人
均不对因本程序或本程序的使用而产生的任何索赔、损害或其他责任负责。

使用本程序造成的一切后果由使用者自行承担。
