# Mooncontroller

> **Language**：[简体中文](README.md) ｜ [English](README.en.md)

> **Mooncontroller** ｜ A fork of [FxxkMoondrop](https://github.com/bqj6666/FxxkMoondrop)
> ｜ Version: **alpha2.48** (versionCode 288) ｜ License: **[GPL-3.0](LICENSE)**

> ## ⚠️ Unofficial project
>
> This is a **third-party, unofficial project**. It is **not affiliated with,
> endorsed by, sponsored by, or connected to Moondrop** or any of its affiliates.
> "Moondrop" and product model names are trademarks of their respective owners and
> are used here **only for descriptive reference**. This project contains **no code,
> assets, or decompiled artifacts** from the official Moondrop app.

> **AI-assisted development notice**: Parts of this project were **written with AI
> assistance**. The code has been human-reviewed and tested on real hardware, but
> logical errors, security flaws, or compatibility issues may remain. **Please review
> the code before use.** Use at your own risk.
>
> **Reverse-engineering notice**: This project drives the earbuds through the private
> Bluetooth protocols used by the official Moondrop app
> (`com.moondroplab.moondrop.moondrop_app`) — Qualcomm **GAIA** and Moondrop's
> proprietary **`9ECA0000`** — **for study and research purposes only**.

---

## What is this

**Mooncontroller** is an **Android companion app for Moondrop Bluetooth earbuds**.
When the earbuds connect, the app talks to them directly over the **GAIA BLE
protocol** to read left/right battery levels and control ANC and spatial audio, and
keeps a **persistent notification control center** in the status bar.

### Key differences from upstream FxxkMoondrop

| | Upstream FxxkMoondrop | **This fork (Mooncontroller)** |
|---|---|---|
| Project form | LSPosed / Xposed **module** + companion app | **Plain app** |
| Root / LSPosed required | **Yes** (enable in LSPosed and pick scopes) | **No — not required at all** |
| Google Play services required | Yes (hooks GMS BLE scanning + popup) | **No** |
| On-connect interaction | Google Fast Pair **half-sheet popup** | **Persistent notification control center** |
| System Bluetooth page injection | Yes (hooks `com.android.settings`) | No — removed |
| "About" page | Yes | Removed (replaced by an in-app "Open-source licenses" page) |
| Package name | `com.fxxkmoondrop.secret` | **Unchanged**: `com.fxxkmoondrop.secret` |

> Because the package name is unchanged, **the two builds cannot coexist**: they are
> signed with different keys, so installing this over the upstream build fails with
> `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. Uninstall the old build first. This app sets
> `allowBackup=false`, so **uninstalling wipes its data** (including the learned
> earbud LE-address cache).

---

## Features

- **Bluetooth monitoring + direct GAIA link** — connects to the earbuds over BLE GATT,
  reads battery levels, controls ANC
- **Persistent notification control center** — a resident status-bar notification showing
  battery, ANC mode switching (Off / ANC / Wind noise / Transparency) and **spatial
  audio** (on-off + 3 tracking levels); tap to open the app
- **Notification display settings page** — choose which categories appear in the
  notification: device name / battery detail / ANC shortcut buttons / spatial audio
- **On-device BLE self-scanning** — discovers the earbuds' LE address without any hook
  and connects directly; re-discovers automatically when the address changes
  (**fully dynamic address discovery**)
- **ANC profile library** (`AncProfileLib`) — applies empirically measured device-code
  mappings by device name (e.g. GA2: 1=Off/2=ANC/3=Wind/4=Transparency), falling back to
  defaults for unverified models; custom mappings can be set in Settings and take
  priority
- **Extended device control (DC)** — spatial audio / head tracking / gain / LED, with
  per-model mappings from `AncProfileLib.DcProfile`
- **Automatic three-protocol detection** — GAIA V3 (BLE) / GAIA V4 (RFCOMM/SPP, e.g.
  PUDDING) / Moondrop proprietary `9ECA0000`, routed automatically; dual-mode devices
  fall back to RFCOMM/SPP when BLE fails
- **9ECA proprietary client** — audio source switching / EQ / MIC / serial number
  (shares the same GATT connection, coexists with GAIA)
- **Non-root keep-alive and auto-start** — boot receiver + 30-second heartbeat +
  battery-whitelist guidance; an optional "Root force keep-alive" exists but is not
  needed
- **Permission check page** — live status for Bluetooth permission, notification
  permission, battery-optimization whitelist, background service, Root environment and
  the GAIA direct link (**6 items**), each with a one-tap fix
- **Log capture** — bundles system info, app settings, Bluetooth state, environment,
  logcat and in-app logs into a ZIP for reporting device-adaptation issues
- **Material 3 UI** — Overview page (status dot + hero card + battery panel + ANC
  controls) and Settings page; follows system light/dark, Material You dynamic color,
  optional AMOLED pure black
- **Chinese / English switching** — language preference (System / Chinese / English)
  applies to the UI and notification text
- **Simulation mode** — "Simulate connect / disconnect" in Settings lets you preview the
  notification without real earbuds

## Screenshots

> ⚠️ The screenshots in this repo were taken from the **upstream** build and **differ**
> from this fork (upstream has an "About" tab and a top run-status banner; this fork has
> removed the former and replaced the latter with a small dot in the top-left corner).

| Overview | Settings |
|---|---|
| ![Overview](screenshots/home.png) | ![Settings](screenshots/settings.png) |

## Tech stack

| Item | Value |
|---|---|
| Language | **Kotlin** |
| Build chain | Gradle 8.9 (pinned wrapper) + AGP 8.5.2 + Kotlin 1.9.22, JDK 17 |
| UI | Material 3, `Theme.Material3.DayNight.NoActionBar` + dynamic color, two-tab Fragment architecture |
| min / target SDK | minSdk 26 (Android 8.0) / targetSdk 36 |
| Package name | `com.fxxkmoondrop.secret` |
| Runtime dependencies | AndroidX + Material Components + Kotlin stdlib/coroutines only (**no third-party SDKs**) |

## Building

```bash
# 1) Prepare a release keystore (not included in the repo)
keytool -genkeypair -v -keystore app2.keystore -alias fxxk \
  -keyalg RSA -keysize 2048 -validity 10000

# 2) Release build (store password passed as a Gradle property)
./gradlew :app:assembleRelease -PfxxkKeypass=<store-password>
# Output: app/build/outputs/apk/release/app-release.apk

# Or a debug build (no keystore needed)
./gradlew :app:assembleDebug
```

**On Windows**:

```powershell
$env:JAVA_HOME="C:\Program Files\Zulu\zulu-17"
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat :app:assembleDebug
```

> The first build needs `build-tools;34.0.0` and `platforms;android-34`. If you install
> build-tools manually, note that the extracted directory must be named `34.0.0`.

- Signing: `signingConfigs.release` in `app/build.gradle.kts` reads `app2.keystore`; the
  password comes from the `FXXK_KEYPASS` environment variable or the `-PfxxkKeypass=`
  Gradle property (CI uses repository secrets)
- Release procedure and compliance checklist: [RELEASING.md](RELEASING.md)

## Installation

1. Download and install the APK (you may need to allow "install unknown apps")
2. Open the app and go to **Settings → Check permissions**, then grant:
   - **Bluetooth** permissions (required: `BLUETOOTH_CONNECT` + `BLUETOOTH_SCAN`)
   - **Notification** permission (needed for the persistent control center)
   - **Battery-optimization whitelist** (otherwise the system may kill background
     monitoring when the screen is off)
3. Open the earbuds case; the app discovers and connects automatically and the
   persistent notification appears

> **No Root, no LSPosed, no Google Play services required.**

Some Chinese OEM ROMs (ColorOS / MIUI / HyperOS, etc.) aggressively freeze background
processes. If the earbuds connect but the app doesn't reconnect automatically, enable
**"Allow background activity" / "Autostart" / "Unrestricted battery"** for this app, and
turn on **Settings → Keep-alive & Auto-start → Stay resident when idle** inside the app.

> ## More real-device testing is needed
>
> Most "theoretically supported" and "unknown" models below are inferred at the chip
> level and have not been verified individually. If you own one of them, please
> **connect once and report the result in
> [Issues](https://github.com/YOUR_GITHUB_USER/Mooncontroller/issues)**.

## Supported devices

> Compatibility is determined by **Bluetooth transport and service fingerprints**, not
> by model name:
>
> - Earbuds exposing Qualcomm **GAIA** over BLE GATT → GAIA V3
> - Earbuds exposing Qualcomm **GAIA** over Classic BT RFCOMM/SPP → GAIA V4 (e.g. PUDDING)
> - Earbuds exposing Moondrop's proprietary **`9ECA0000`** service → proprietary protocol
>   (audio source / EQ / MIC / serial number)
>
> So any earbud whose SoC is **Qualcomm QCC** or **Bluetrum (中科蓝讯)** should work in
> principle.

| Status | Model | SoC / protocol | Basis |
|---|---|---|---|
| Verified | Golden Ages 2 (GA2) | TWS-01 custom SoC (GAIA) | Tested (ANC codes 1=Off/2=ANC/3=Wind/4=Transparency) |
| Theoretical | ALICE | QCC5151 (GAIA) | Chip-level |
| Theoretical | SPARKS | QCC3040 (GAIA) | Chip-level |
| Theoretical | VOYAGER (neckband) | QCC5144 (GAIA) | Chip-level |
| Theoretical | Golden Ages (1979) | Same platform as GA2 (GAIA) | Chip-level |
| Theoretical | NEKOCAKE | BT8922E (9ECA) | Chip-level |
| Verified | Space Travel 2 | BT8932F (9ECA) | Tested (ANC 1/2/3/4; gain 0=High/1=Mid/2=Low) |
| Theoretical | PILL | BT8932F (9ECA) | Chip-level |
| Theoretical | ULTRASONIC | BT8952F (9ECA) | Chip-level |
| Theoretical | Robin | BT8952F (9ECA) | Chip-level |
| Unknown | Space Travel (1st gen) | Suspected Bluetrum | Needs testing |
| Unknown | MOCA | Suspected Bluetrum (BT 5.4 / LC3) | Needs testing |
| Unknown | BLOCK | Suspected BT8922 series | Needs testing |
| Should work | PUDDING (MD-TWS-056) | Domestic SoC (GAIA V4, RFCOMM/SPP) | Adapted using the [PuddingPods](https://github.com/lingbai-rong/PuddingPods) protocol docs; 5-level ANC + 3-way battery + gain + LED |
| Unknown | Space Travel 2 ULTRA | Domestic SoC (undisclosed) | Needs testing |
| Unknown | EDGE / EDGE2 | Domestic SoC (undisclosed) | Needs testing |

## Repository layout

```
Mooncontroller/
├── app/                  # Gradle application module (sourceSets point to ../src)
│   └── src/main/         # AndroidManifest.xml / res / assets
├── src/                  # All Kotlin / Java sources (package com.fxxkmoondrop.secret)
├── screenshots/          # Screenshots used by the README (taken from upstream)
├── gradle/               # Gradle wrapper (8.9)
├── NOTICE.md             # Copyright, license and modification notice
├── RELEASING.md          # Release compliance checklist
├── ADAPTATION.md         # Device adaptation notes
├── ARCHITECTURE.md       # Architecture document
├── DEVELOPMENT.md        # Development guide
└── CHANGELOG.md          # Changelog
```

> `src/` is the **single authoritative source directory** — code is not duplicated under
> `app/src/main/java/`. Add new `.kt` files directly under
> `src/com/fxxkmoondrop/secret/`.

## Documentation status

| Document | Content | Applicability to this fork |
|---|---|---|
| [ADAPTATION.md](ADAPTATION.md) | Protocol notes, pitfalls, measurements, BLE/9ECA frame formats, ANC code maps | Protocol sections **still valid**; connection-strategy sections partly outdated |
| [ARCHITECTURE.md](ARCHITECTURE.md) | Process model, IPC, popup layout, protocol architecture | ⚠️ **Partly outdated** — written for the LSPosed dual-process form; popup/hook sections no longer apply |
| [DEVELOPMENT.md](DEVELOPMENT.md) | Build environment, signing, layout, versioning, debugging, release checklist | Build & versioning **still valid**; module metadata sections no longer apply |
| [CHANGELOG.md](CHANGELOG.md) | Per-version entries | ✅ Valid (fork entries added at the top) |
| [NOTICE.md](NOTICE.md) | Copyright, license, **itemized modification notice for this fork** | ✅ Valid |
| [RELEASING.md](RELEASING.md) | Release procedure + GPL-3.0 compliance checklist | ✅ Valid |

## License and credits

Released under the **[GNU GPL-3.0](LICENSE)**. Full copyright and modification notices
are in [NOTICE.md](NOTICE.md), and also viewable in-app under
**Settings → Open-source licenses**.

### Upstream and credits

- **[bqj6666/FxxkMoondrop](https://github.com/bqj6666/FxxkMoondrop)** — the upstream
  project. Upstream reverse-engineered the GAIA / 9ECA0000 protocols and built the device
  profiles; this fork inherits nearly all of its protocol layer.
  **Copyright (C) 2026 bqj6666 and FxxkMoondrop contributors.**
- **[lingbai-rong/PuddingPods](https://github.com/lingbai-rong/PuddingPods)** — its
  protocol documentation enabled PUDDING (MD-TWS-056) support.
- **[JingMatrix](https://github.com/JingMatrix)** and the LSPosed ecosystem — upstream's
  UI style was inspired by LSPosed Manager; this fork removed the LSPosed dependency but
  keeps the credit.
- Various AI tools assisted development.

### Third-party components

The app bundles AndroidX, Material Components, Kotlin stdlib and coroutines — all
Apache-2.0. See section 6 of [NOTICE.md](NOTICE.md) for the full list, versions and
copyright.

## Changelog

This fork's changes are logged at the top of [CHANGELOG.md](CHANGELOG.md); upstream
history follows later in the same file.

- **alpha2.48** — GitHub distribution wrap-up: added `NOTICE.md` (modification notice),
  `RELEASING.md` (release compliance checklist) and an in-app "Open-source licenses"
  page; README fully rewritten; real MAC addresses and other private data scrubbed;
  leftover LSPosed module metadata and workflow removed
- **alpha2.47** — `pollConnected` failures now logged to `AppLog`; disconnect diff
  de-duplicated by device family, fixing empty-address `GAIA disconnected:` calls
- **alpha2.46** — fixed GAIA link being torn down by the app itself every 10–11 s;
  one-time migration of the background-monitoring switch; release signing chain added
- **alpha2.45** — self-healing profile-proxy registration; broadcast fallback record for
  connected devices; unnamed devices adopted by device family
- **alpha2.44** — fixed ~20 s delay before the notification controls appeared
  (LE address resolution picked the wrong LE Audio binding)
- **alpha2.43** — spatial audio controls added to the notification; renamed to
  **Mooncontroller**; new launcher icon; faster first GAIA connection
- **alpha2.42** — **removed the LSPosed/Xposed form**, converting to a plain app usable
  without root; removed the Fast Pair popup and system Bluetooth page injection; added
  the persistent notification control center
- Earlier versions: see [CHANGELOG.md](CHANGELOG.md) and the upstream repository

## Disclaimer

This program is provided "as is", without warranty of any kind. It is intended **for
study and research** into Android reverse engineering and Bluetooth protocols only.
**Do not use it for any commercial purpose** or to infringe the rights of others. Any
consequences of using this project are borne by the user.

If you intend to use this project commercially, please contact the upstream author for
explicit permission first — see section 8 of [NOTICE.md](NOTICE.md).
