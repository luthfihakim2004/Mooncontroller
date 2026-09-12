# RELEASING — 发版流程与 GPL-3.0 合规检查清单

本文件是 **Mooncontroller** 的发布手册。适用于「把构建产物（APK）分发出去」的场景，
例如在 GitHub 上发布 Release。

> **关键前提**：只要**向他人分发 APK**，就触发了 [GPL-3.0](LICENSE) 的全部义务。
> `git push` 到公开仓库、上传 Release 附件、把 APK 发给别人 —— 都属于 §6 所说的
> *convey*（分发）。**自己编译自己用不算**，无需履行任何额外义务。

---

## 0. 一页速查

```bash
# ① 版本号（app/build.gradle.kts 是唯一权威来源）
#    versionName = "alpha2.48"    versionCode = 288   ← 每次发版必须递增

# ② 构建
export JAVA_HOME="C:/Program Files/Zulu/zulu-17"
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>

# ③ 校验产物
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
sha256sum app/build/outputs/apk/release/app-release.apk

# ④ 打 tag（tag 名 == versionName，源码与二进制必须能对上）
git tag -a alpha2.48 -m "alpha2.48 (versionCode 288)"
git push origin main --follow-tags

# ⑤ 在 GitHub 上创建 Release，附上 APK + SHA256 + 源码链接
```

---

## 1. 发版前检查

- [ ] **工作区干净**：`git status` 无未提交改动
- [ ] **版本号已递增**：`app/build.gradle.kts` 里的 `versionName` 与 `versionCode`
      都已提升（`versionCode` **必须严格单调递增**，否则无法覆盖安装）
- [ ] **版本号三处一致**：
      - [ ] `app/build.gradle.kts` → `versionName` / `versionCode`（**唯一权威来源**）
      - [ ] `README.md` 与 `README.en.md` 头部
      - [ ] `CHANGELOG.md` 顶部新增本版条目
- [ ] **`NOTICE.md` 的修改声明已同步**：新增/删除/改名了源文件时，
      更新第 4.1 / 4.2 / 4.3 节（这是 GPL-3.0 §5(a) 的核心义务，别漏）
- [ ] **`LICENSE` 未被改动**（GPL-3.0 明确禁止修改许可证正文）
- [ ] **隐私扫描通过**（见第 5 节）

## 2. 版本号规范

沿用上游约定：`alpha.<里程碑>.<迭代>`

| | 何时递增 |
|---|---|
| `versionCode` | **每次发版必增**，且必须大于上一版（单调递增） |
| `alpha.x`（里程碑） | 形态级 / 架构级变更（如 `alpha2.42` 移除 LSPosed 形态） |
| `alpha.x.y`（迭代） | 功能修复、小功能、文档级变更 |

> `versionName` **必须**与 git tag 完全一致，这样用户能从 APK 版本号直接定位到源码 commit。

## 3. 构建与签名

### 3.1 签名密钥

- `app2.keystore` **不进版本库**（已被 `.gitignore` 覆盖），需自备。
- 首次生成：

  ```bash
  keytool -genkeypair -v -keystore app2.keystore -alias fxxk \
    -keyalg RSA -keysize 2048 -validity 10000
  ```

- 口令传递优先级：环境变量 `FXXK_KEYPASS` → Gradle 属性 `-PfxxkKeypass=`
- **妥善备份 keystore 与口令**。丢失后无法为已发布的应用签名新版本 ——
  用户只能卸载重装（而本应用 `allowBackup=false`，**卸载即清空数据**）。

### 3.2 构建命令

```bash
# Windows（PowerShell）
$env:JAVA_HOME="C:\Program Files\Zulu\zulu-17"
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>

# Linux / macOS / CI
export JAVA_HOME=/path/to/jdk-17
./gradlew :app:assembleRelease -PfxxkKeypass=<签名密码>
```

产物：`app/build/outputs/apk/release/app-release.apk`

### 3.3 产物校验

```bash
# 确认已签名（应看到 v2 / v3 方案与证书指纹）
apksigner verify --verbose --print-certs app/build/outputs/apk/release/app-release.apk

# 记录哈希，Release 说明里一并给出，便于用户校验下载完整性
sha256sum app/build/outputs/apk/release/app-release.apk
# Windows: Get-FileHash ... -Algorithm SHA256
```

- [ ] `apksigner verify` 通过（无 `DOES NOT VERIFY`）
- [ ] 证书指纹与上一版**一致**（否则老用户无法覆盖安装）
- [ ] 已记录 SHA-256

## 4. 打包发布

```bash
git add -A
git commit -m "release: alpha2.48 (versionCode 288)"
git tag -a alpha2.48 -m "alpha2.48 (versionCode 288)"
git push origin main --follow-tags
```

然后在 GitHub 上 **Draft a new release**：

- **Tag**：选刚推上去的 `alpha2.48`
- **Title**：`alpha2.48`
- **说明模板**：

  ```markdown
  ## Mooncontroller alpha2.48 (versionCode 288)

  ### 变更
  - …（与 CHANGELOG.md 中本版条目一致）

  ### 下载
  - `app-release.apk`（SHA-256: `…………`）

  ### 源码
  - 本版本对应源码：https://github.com/YOUR_GITHUB_USER/Mooncontroller/tree/alpha2.48
  - 基于上游 FxxkMoondrop（https://github.com/bqj6666/FxxkMoondrop），GPL-3.0 授权。
    完整版权与修改声明见 NOTICE.md。

  ### 安装提示
  - 无需 Root / LSPosed / Google Play 服务
  - 与上游同包名（`com.fxxkmoondrop.secret`）但签名不同：
    覆盖安装会报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，需先卸载旧版
    （本应用 `allowBackup=false`，卸载会清空应用数据）
  ```

- [ ] **勾选或取消 Pre-release**：`alpha.*` 属预发布，建议勾选 *Set as a pre-release*

## 5. GPL-3.0 合规检查清单

发布 APK 前逐项确认：

- [ ] **§5(a) 修改声明** —— `NOTICE.md` 第 4 节列明了修改内容与日期，
      并在其中声明"本作品是 FxxkMoondrop 的修改版"
- [ ] **§4 版权声明保留** —— 上游版权声明（`bqj6666` 及贡献者）在
      `NOTICE.md`、`README.md`、App 内「开源许可」页中均有保留，**未被删除或改写**
- [ ] **§6 对应源代码** —— Release 说明中给出了本 tag 的源码链接；
      仓库本身公开可访问；源码与二进制**版本一一对应**（tag == versionName）
- [ ] **§10 无附加限制** —— 未在本项目中加入任何"禁止商用""禁止再分发"
      等超出 GPL-3.0 的限制条款（**注意**：README/Release 说明里的免责声明
      不应写成对许可证的额外限制）
- [ ] **LICENSE 正文未被修改**（GPL-3.0 明令禁止修改许可证文本）
- [ ] **App 内「开源许可」页可达**（设置 → 开源许可），能读到 GPL 全文
- [ ] **第三方组件署名** —— `NOTICE.md` 第 6 节与 App 内许可页列出了
      Apache-2.0 组件的版权与许可，弥补构建时剔除 `META-INF/NOTICE*` 的影响
- [ ] **不包含他人隐私信息** —— 见第 6 节

## 6. 隐私检查（推送前必做）

本仓库公开后，历史与代码都会被人看到。提交前确认：

- [ ] **无真实蓝牙 MAC 地址**（示例一律用 `AA:BB:CC:11:22:33` 这类占位值）

  ```bash
  git grep -nE '(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}' -- . ':!*.png'
  ```

- [ ] **无个人路径 / 用户名**（`C:\Users\<你>`、`/home/<你>`、`D:\...`）
- [ ] **无 keystore、口令、token**：

  ```bash
  git grep -niE '(keystore|password|passwd|token|secret)' -- '*.gradle*' '*.properties'
  ```

- [ ] **无日志 ZIP / 截图泄露设备信息**（`FxxkMoondrop_logs_*.zip` 之类不要入库）
- [ ] **`git log` 历史里也没有** —— 若某个敏感值曾被提交，单改当前代码不够，
      它仍留在历史提交里。早期就把 `.gitignore` 配好，比事后清洗历史省事得多
- [ ] **`app2.keystore` / `*.jks` / `local.properties` 未被跟踪**：

  ```bash
  git ls-files | grep -E '(keystore|\.jks|local\.properties)'
  # 期望输出：为空
  ```

## 7. 常见问题

| 现象 | 原因与处理 |
|---|---|
| 用户报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | 与已安装版本签名不一致。上游版 / 他人编译的 debug 版签名都不同。**只能卸载重装**，并提醒用户数据会丢失 |
| 换电脑后编出的 debug 包装不上 | debug 包由各机器自己的 `~/.android/debug.keystore` 签名，天然不同。分发请一律用 release 包 |
| Release 构建失败，提示找不到 `app2.keystore` | 密钥不在仓库内，需自备（见 3.1） |
| 忘了传 `-PfxxkKeypass=` | 口令为空 → 签名失败。本地可用环境变量 `FXXK_KEYPASS` |
| CI 构建出的是 debug 包 | 仓库未配置 `KEYSTORE_B64` / `FXXK_KEYPASS` secrets。配置后 CI 才会产出 release 包 |
| 用户从上游迁移后设置丢失 | 同包名不同签名的必然结果（卸载重装）。应用内已做 `cfg.enable` 一次性迁移，但 SP 本身随卸载消失 |

## 8. 绝对不要提交的文件

`.gitignore` 已覆盖以下内容，但**务必确认**：

| 路径 | 原因 |
|---|---|
| `app2.keystore`、`*.jks`、`*.keystore` | 签名私钥，泄露等于身份被盗用 |
| `local.properties` | 含本机 SDK 绝对路径 |
| `build/`、`*.apk`、`*.idsig` | 构建产物，体积大且与源码重复 |
| `.gradle/` | Gradle 缓存 |
| `*_logs_*.zip` | 含设备信息与运行日志 |

---

## 9. 上游关系提醒

- 本项目**仅上传到 GitHub 源码仓库**，**不上架应用商店**，**不用于商业用途** ——
  这也是尊重上游 README 中「请勿用于任何商业用途」声明的做法。
- 若你打算把本项目用于商业目的，请**先联系上游作者
  [bqj6666](https://github.com/bqj6666) 取得明确许可**。
  详见 [NOTICE.md](NOTICE.md) 第 8 节。
- 修改上游代码后，**不要**试图向上游仓库推送本分支的内容（除非上游明确接受）。
