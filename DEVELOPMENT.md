# Mooncontroller 开发文档

> 版本：alpha2.50 ｜ 更新日期：2026-09-14
>
> 本分支已**完全移除 LSPosed / Xposed 模块形态**，是单进程纯 App。
> 上游 `DEVELOPMENT.md` 中与模块元信息、EDF 注入、弹窗布局、详情页注入相关的章节已删除。

## 构建环境

| 项 | 要求 |
|---|---|
| JDK | 17 |
| Gradle | 8.9（wrapper 固定） |
| AGP | 8.5.2 |
| Kotlin | 1.9.22 |
| Android SDK | compileSdk 34, build-tools 34.0.0 |
| minSdk / targetSdk | 26 / 36 |

## 构建命令

```bash
# Release 构建（需要自备签名密钥，见下节「签名配置」）
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>
# 产物：app/build/outputs/apk/release/app-release.apk

# Debug 构建（无需 keystore）
./gradlew :app:assembleDebug
```

### 签名配置

`app/build.gradle.kts` 中 `signingConfigs.release` 从以下来源读取密码：

- 环境变量 `FXXK_KEYPASS`
- Gradle property `-PfxxkKeypass=`
- 密钥库文件 `app2.keystore` 需放在**项目根目录**

仓库**不包含** keystore（`.gitignore` 已排除 `*.keystore`），需自备。首次生成：

```bash
keytool -genkeypair -v -keystore app2.keystore -alias fxxk \
  -keyalg RSA -keysize 2048 -validity 10000
```

> ⚠️ **务必备份 keystore 与口令**。丢失后无法为已发布的应用签名新版本 ——
> 用户只能卸载重装，而本应用 `allowBackup=false`，**卸载即清空数据**。

### 产物校验

```bash
# 确认已签名（应看到 v2 / v3 方案与证书指纹）
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk
# 记录哈希，便于用户校验下载完整性
sha256sum app/build/outputs/apk/release/app-release.apk
# Windows: Get-FileHash <apk> -Algorithm SHA256
```

证书指纹必须与上一版**一致**，否则老用户无法覆盖安装。

## 目录结构

```
Mooncontroller/
├── app/                          # Gradle 应用模块
│   ├── build.gradle.kts          # AGP 配置 + 签名
│   └── src/main/
│       ├── AndroidManifest.xml   # 组件声明（唯一权威）
│       ├── res/                  # 资源（布局 / 图标 / 主题 / 通知样式）
│       └── assets/               # gpl-3.0.txt（App 内「开源许可」页离线阅读）
├── src/                          # 全部 Kotlin / Java 源码（单一权威源）
│   └── com/fxxkmoondrop/secret/
├── gradle/wrapper/               # Gradle 8.9 wrapper
├── build.gradle.kts              # 根项目配置
├── settings.gradle.kts           # 模块声明
├── README.md / README.en.md
├── CHANGELOG.md
├── ADAPTATION.md                 # 协议适配文档（GAIA / 9ECA / ANC 映射 / 踩坑）
├── NOTICE.md                     # 版权、许可与逐项修改声明
└── DEVELOPMENT.md                # 本文档
```

> 源码目录 `src/` 在 `app/build.gradle.kts` 中通过 `sourceSets.java.srcDirs("../src")` 引用，
> **不复制到** `app/src/main/java/`。新增 `.kt` 直接放进 `src/com/fxxkmoondrop/secret/`。

## 版本号规范

| 项 | 格式 | 当前值 |
|---|---|---|
| versionName | `alpha{里程碑}.{迭代}` | `alpha2.50` |
| versionCode | 单调递增整数 | `290` |

`app/build.gradle.kts` 是版本号的**唯一权威来源**（manifest 里不写）。

发版时同步更新三处：

1. `app/build.gradle.kts` — `versionCode` + `versionName`
2. `CHANGELOG.md` — 顶部追加新条目
3. `README.md` / `README.en.md` — 「版本历史」表格

提交信息格式：`alpha{版本}: {简要描述}`

## 依赖清单

| 依赖 | 版本 | 用途 |
|---|---|---|
| `com.google.android.material:material` | 1.12.0 | Material 3 组件 |
| `androidx.appcompat:appcompat` | 1.7.0 | AppCompat 兼容层 |
| `androidx.fragment:fragment` | 1.7.1 | Fragment 导航 |
| `androidx.core:core` | 1.13.1 | AndroidX 核心 |
| `androidx.recyclerview:recyclerview` | 1.3.2 | 列表组件 |
| `androidx.lifecycle:*` | 2.7.0 | 生命周期组件 |
| `org.jetbrains.kotlin:kotlin-stdlib` | 1.9.22 | Kotlin 标准库 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.7.3 | 协程 |
| `junit:junit` | 4.13.2 | 单元测试（仅 JVM） |

> 上表为主要依赖；完整清单见 `app/build.gradle.kts` 的 `dependencies` 块。
> 本分支**不再依赖** `io.github.libxposed:api`（模块形态已移除）。

## Android 组件

以 `app/src/main/AndroidManifest.xml` 为准。

### Application / Service

| 类 | exported | 说明 |
|---|---|---|
| `MoondropApp` | — | 唯一的 `Application` 类；承载需要「任何组件启动前生效」的一次性迁移 |
| `HeadsetDetectService` | false | 前台服务（`connectedDevice`）；蓝牙监听 + GAIA 直连 + ANC 轮询 |

### Activity

| 类 | exported | 说明 |
|---|---|---|
| `MainActivity` | true | 主界面（三页 Fragment + 底部导航），launcher |
| `PermissionActivity` | false | 权限申请与检测 |
| `NotifSettingsActivity` | false | 通知显示项设置（类别开关 + 排序） |
| `LicensesActivity` | false | 开源许可（GPL-3.0 全文 / 版权署名 / 源码链接 / 第三方组件） |

### Receiver

| 类 | exported | 说明 |
|---|---|---|
| `BootReceiver` | true | `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` 自启 |
| `AliveReceiver` | false | 保活心跳（精确闹钟到点自检并续期） |
| `NotifActionReceiver` | false | 常驻通知快捷按钮（由显式组件 Intent 唤起） |
| `HeadsetReceiver` | — | 动态注册的蓝牙状态监听（不在 manifest 声明） |

> 本分支是**单进程**架构，**没有 ContentProvider** —— 上游为 GMS 弹窗跨进程读配置而设的
> `PrefsProvider` 已随模块形态一并移除。

## 开发注意事项

### ANC 映射

`AncProfileLib` 管理 GET / SET 双向映射。新型号实测后：

1. 在 `AncProfileLib.PROFILES` 中按设备名关键字添加条目
2. SET 方向（UI → 设备码）与 GET 方向（设备码 → UI）**分开填写**
3. 用户自定义映射优先级最高，会覆盖档案库
4. ⚠️ **未写入的格子必须按「型号档案」回退，绝不能按 `DEFAULT_MAP` 回退** ——
   否则碰一个档位就会把其余档位静默改写成名义顺序（`alpha2.49` 修的「透传 ↔ 抗风互换」缺陷）
5. 设置页编辑时**必须 4 格一起落库**，从源头杜绝部分写入
6. 布丁 PUDDING 为 5 档 ANC（多一个「自适应降噪」），SET 映射 `[0,4,2,3,1]`，
   UI 侧需适配第 5 档按钮

### 状态同步（跨组件）

- ANC 模式走 `AncBridge`
- 空间音频 / 增益 / 指示灯走 `DeviceControlBridge`（其 `notifyStateChanged()` 是 DC 状态变化的**统一出口**）
- 自定义广播 Action 前缀统一为 `com.fxxkmoondrop.secret.`

### LE 地址发现

不要硬编码任何 MAC 地址。注意**同一副耳机在系统里同时存在 BR/EDR 与 LE 两个地址**，
任何判断「是否同一台设备 / 是否还在线」的地方都必须用 `GaiaBleClient.sameFamily()`
比 12 位地址前缀，**不能比全等**（否则「地址变了」会被误判成「断开 + 新设备接入」）。
细节见 `ADAPTATION.md`「双地址问题」。

### CapabilityProbe 探测

- 断连和每次新 GATT 会话均需 `reset()` 探测状态
- 探测超时 3500 ms，超时后自动重发
- `ancPath` 锁定后不再重复探测，直到断连

## 调试技巧

### 日志 Tag

| Tag | 用途 |
|---|---|
| `MoondropHeadset` | 主体链路（服务、广播、Application） |
| `AncBridge` | ANC 模式桥接 |
| `DeviceControlBridge` | 空间音频 / 增益 / 指示灯 |
| `CapabilityProbe` | ANC 路径探测 |
| `GaiaBleClient` / `GaiaPacketHandler` / `GaiaRfcomm` | GAIA 链路 |
| `HeadsetGate` | 设备识别与缓存 |
| `BleSourceSwitch` | 9ECA0000 私有协议（蓝讯系） |
| `NotifCenter` / `NotifActionReceiver` | 常驻通知 |

### 日志抓取

App 内置日志收集（设置页 → 收集日志），打包**六类**日志为 ZIP：

1. 系统信息　2. 应用与设置　3. 蓝牙信息　4. 运行环境　5. logcat　6. 运行日志（`AppLog`）

> ⚠️ 日志包里的 logcat **不含本应用的 Tag**（只含应用进程，且多为 ROM 框架噪音）。
> 排查一律以「**运行日志（AppLog）**」为准 —— 因此关键路径（尤其断连恢复链）
> 必须写 `AppLog`，只写 Logcat 等于没记。
