# FxxkMoondrop Adaptation Notes

> This document records the protocol knowledge, lessons learned, and real-device test data gathered while adapting the FxxkMoondrop project to Moondrop headphones.

## Devices and Connectivity

| Item | Description |
|---|---|
| Target devices | All Moondrop Qualcomm QCC earphones (GAIA V3/V4) + Bluetrum-based headphones (9ECA) |
| Tested | 梦回2 / Golden Ages 2 (GA2), TWS-01 custom SoC; 布丁 PUDDING (MD-TWS-056); 太空漫游2 / Space Travel 2 (Bluetrum BT8932F) |
| Connection method | GA2: direct BLE GATT; Pudding: Classic Bluetooth RFCOMM / SPP; Space Travel 2: direct BLE GATT |
| Application protocol | Qualcomm GAIA V3 over BLE (GA2) / GAIA V4 over RFCOMM (Pudding) / GAIA V3 (ANC) + private 9ECA protocol (Space Travel 2) |
| Package name | `com.fxxkmoondrop.secret` |

### BLE GATT Service and Characteristic UUIDs

| Purpose | UUID |
|---|---|
| GAIA Service | `00001100-d102-11e1-9b23-00025b00a5a5` |
| Command (write) | `00001101-d102-11e1-9b23-00025b00a5a5` |
| Response (notify) | `00001102-d102-11e1-9b23-00025b00a5a5` |
| Data (notify) | `00001103-d102-11e1-9b23-00025b00a5a5` |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb` |

> Note: GA2 has a dual-address problem. The PUBLIC address used for system pairing cannot be used directly for BLE GATT; the real LE random address must be discovered. See "Connection Strategy" below.

## GAIA V3 Packet Format

```
[vendor 2B BE][commandValue 2B BE][payload...]
```

- `vendor = 0x001D` (Qualcomm)
- `commandValue = (feature << 9) | (type << 7) | command`
- type: `0 = COMMAND`, `1 = NOTIFICATION`, `2 = RESPONSE`

Example: query the current ANC V2 mode (feature=32, cmd=3, type=COMMAND)
```
TX: 00 1D 40 03
RX: 00 1D C0 03 <mode>
```

## Noise Control

### Three ANC Paths

FxxkMoondrop detects at runtime which ANC path the headphones support, without hardcoding models:

| Path | Feature ID | Detection condition | GET command | SET command |
|---|---|---|---|---|
| ANC V1 | 2 | BASIC feature bitmap has bit1 | cmd=1 (GET_ANC_STATE) | cmd=2 (SET_ANC_STATE) |
| AudioCuration | 8 | BASIC feature bitmap has bit3 | cmd=3 (GET_CURRENT_MODE) | cmd=4 (SET_MODE) |
| ANC V2 | 32 | BASIC feature bitmap has bit5 | cmd=3 (GET_CURRENT_MODE) | cmd=4 (SET_CURRENT_MODE) |

Detection flow: connection succeeds → query `BASIC.GET_SUPPORTED_FEATURES` → evaluate the bitmap → lock in ancPath → all later reads and writes use that path. Detection state is reset on disconnect and on every new GATT session, and the query self-heals by resending on timeout.

### Measured GA2 ANC Device Code Mapping

> ⚠️ The SET and GET mappings are **different**! This is special behavior in the GA2 firmware. Using the nominal AudioCuration encoding directly will scramble the buttons.

**SET direction (UI → device code):**

| UI mode | Device code |
|---|---|
| Off | 1 |
| Noise cancellation | 2 |
| Transparency | 4 |
| Anti-wind | 3 |

**GET direction (device code → UI):**

The firmware returns a **0-based** value directly, unlike the 1-based enum used by SET:

| Device code | UI mode |
|---|---|
| 0 | Off |
| 1 | Noise cancellation |
| 2 | Transparency |
| 3 | Anti-wind |

### ANC V2 Mode Enum (official app's AncV2Handler)

| Mode | Value |
|---|---|
| OFF | 0 |
| ON | 1 |
| TRANSPARENT | 2 |
| ANTI_WIND | 3 |
| ADAPTIVE | 4 |
| LIVE | 5 |

### Advanced AudioCuration Commands

Besides basic GET/SET_MODE, AudioCuration includes many sub-functions (some are not reliably supported on GA2):

| Command | ID | Description |
|---|---|---|
| GET_AC_STATE | 0 | AC on/off state |
| SET_AC_STATE | 1 | Turn AC on/off |
| GET_MODES_COUNT | 2 | Number of available modes |
| GET_CURRENT_MODE | 3 | Current mode ← **stable on GA2** |
| SET_MODE | 4 | Set mode ← **stable on GA2** |
| GET_GAIN | 5 | Transparency gain |
| SET_GAIN | 6 | Set transparency gain |
| GET_TOGGLE_CONFIGURATION | 8 | Touch toggle configuration |
| SET_TOGGLE_CONFIGURATION | 9 | Set touch toggle configuration |
| GET_WIND_NOISE_DETECTION_STATE | 23 | Wind noise detection state |
| SET_WIND_NOISE_DETECTION_STATE | 24 | Set wind noise detection |
| GET_CURRENT_ANC_SWITCH_CONF | 41 | Current ANC switch configuration ← **unstable replies on GA2, not recommended** |
| SET_ANC_SWITCH_CONF | 42 | Set ANC switch configuration |

> Pitfall: GA2 replies to cmd=41 (GET_CURRENT_ANC_SWITCH_CONF) unreliably, which leaves ancPath stuck at -1. alpha2.25 fixed this by reverting to cmd=3 (GET_MODE).

### Model Profile Library (AncProfileLib)

Untested models fall back to the default mapping (nominal AC encoding: 1=off / 2=noise cancellation / 3=transparency / 4=anti-wind). Once a new model has been verified on a real device, it is appended to `AncProfileLib.PROFILES` and matched by device-name keyword. Users can define a custom mapping on the settings page, which takes highest priority.

`SPACE TRAVEL 2` profile (added in alpha2.41.0; verified in both directions on a real device on 2026-09-01): Bluetrum BT8932F main chip (9ECA), no spatial audio, three gain levels; ANC goes through the AudioCuration channel with mapping `[1,2,4,3]` (same as GA2: device code 1=off / 2=NC / 3=anti-wind / 4=transparency); gain `gainMap=[2,1,0]` (gainLabels=`["低","中","高"]`, i.e. low/medium/high; device code 0=high / 1=medium / 2=low, the reverse of identity mapping; fixed in alpha2.41.5).

## Battery

### GAIA V3 Battery Query

```
TX: feature=13 (BATTERY), cmd=1 (GET_BATTERY_LEVELS), payload=[1, 2]
```

The `[1, 2]` in the payload requests the left earbud (1) and right earbud (2).

| Battery ID | Meaning |
|---|---|
| 1 | Left earbud |
| 2 | Right earbud |
| 3 | Charging case |

Each byte in the reply is the battery percentage for the corresponding batteryId. In testing, GA2 returns only the left and right earbuds, not the charging case.

> GA2 does not report battery level through Android's `BluetoothBattery` API; it must be read directly over GAIA.

## Moondrop Private Protocol (9ECA0000 BleSourceSwitch)

> Applies to headphones with Bluetrum main chips (猫饼 NEKOCAKE / 太空漫游2 Space Travel 2 / 音乐胶囊 Music Capsule, etc.).

### BLE GATT Service

| Purpose | UUID |
|---|---|
| Service | `9eca0000-7f3a-4f32-9a38-a91b2c6e0100` |
| Command (write) | `9eca0001-...` |
| Response (notify) | `9eca0002-...` |
| Notification (notify) | `9eca0003-...` |
| Capability (direct read) | `9eca0004-...` |
| Firmware Info (direct read) | `9eca0005-...` |

### Frame Format

```
[0xA5][0x01][frameType][commandId][seq][payloadLen][payload ≤ 14 bytes]
```

| Field | Description |
|---|---|
| Magic | `0xA5`, fixed |
| Version | `0x01`, fixed |
| frameType | 1=COMMAND, 2=RESPONSE, 3=NOTIFICATION |
| seq | Sequence number, used to match requests with replies |
| payloadLen | Maximum 14 bytes |

### Command List

| Command | ID | Description |
|---|---|---|
| GET_AUDIO_SOURCE | 1 | Query current audio source |
| SET_AUDIO_SOURCE | 2 | Switch audio source (sourceId + options + fadeSec) |
| GET_CAPABILITY | 3 | Query capability page |
| GET_FW_VERSION | 4 | Query firmware version |
| GET_DEVICE_VOLUME | 5 | Query device volume |
| SET_DEVICE_VOLUME | 6 | Set volume (left, right, mute) |
| GET_PRESET_EQ | 7 | Query preset EQ list |
| SET_PRESET_EQ | 8 | Set preset EQ |
| GET_PEQ_CONFIG | 9 | Query PEQ configuration |
| SET_PEQ_PREGAIN | 10 | Set PEQ pre-gain |
| GET_PEQ_POINT | 11 | Query PEQ point |
| SET_PEQ_POINT | 12 | Set PEQ point |
| COMMIT_PEQ | 13 | Commit PEQ |
| GET_MIC_GAIN | 14 | Query microphone gain |
| SET_MIC_GAIN | 15 | Set microphone gain |
| PING | 127 | Heartbeat |

### Audio Source IDs

| Audio source | ID |
|---|---|
| Bluetooth | 0 |
| USB audio | 1 |
| 2.4G wireless | 2 |
| AUX Line-In | 3 |
| Optical SPDIF | 4 |
| Coaxial | 5 |
| HDMI ARC | 6 |
| Local playback | 7 |
| Auto select | 127 |
| No signal | 254 |

### Coexistence of 9ECA and GAIA

The 9ECA and GAIA services can coexist on the same GATT connection. After connecting, FxxkMoondrop probes for both services; if 9ECA is present, it initializes `BleSourceSwitchClient`, reusing the same GATT connection. The two protocols do not interfere with each other.

## Connection Strategy

### The Dual-Address Problem

GA2 (DUAL mode) has two Bluetooth addresses:
- **PUBLIC address**: used for system pairing; goes through Classic BT profiles (A2DP/HFP)
- **LE random address**: must be used for BLE GATT communication

The system's `BluetoothAdapter.getBondedDevices()` returns the PUBLIC address. Initiating a GATT connection with it directly ends up waiting until the background advertising timeout.

### Dynamic LE Address Discovery

FxxkMoondrop hardcodes no LE address and uses a self-healing loop:

```
No cache → request GMS scan → GMS BLE scan finds the headphones' LE address → push it to the app
→ connection succeeds → write back to cache file/SharedPreferences → instant connection next time
→ automatically rediscover if the address changes
```

### GMS Scan Injection (LSPosed Module)

The LSPosed module hooks the `com.google.android.gms` process and injects a BroadcastReceiver to receive scan-request broadcasts from the app. On receiving a request, it calls GMS's own `BluetoothLeScanner` to run a BLE scan, filters results by device name, and returns the discovered LE address to the app.

Scan throttling: only one scan request is allowed every 30 seconds, to prevent frequent wake-ups.

Scan results are matched by name against the keyword `moondrop` (case-insensitive). On a match, the address is persisted to the app's private directory.

## Fast Pair Popup Integration

### Google Fast Pair Half-Sheet

By hooking GMS's `HalfSheetActivity`, a custom device name and icon are injected:

1. Hook the `dtes.f(Context)` method to modify the device name fields (`dtok.l` / `dtok.i`)
2. Hook the `dthi.O(ImageView, dtok)` method to inject a custom device icon Bitmap
3. Hook the `HalfSheetActivity` lifecycle to inject ANC control buttons after the popup appears

### Built-in Floating Card (Deprecated)

Does not depend on Xposed; adds a TYPE_APPLICATION_OVERLAY window via `WindowManager`. The settings page can switch between the two modes.

## LSPosed Module Architecture

### Entry Point

- Entry class: `com.fxxkmoondrop.secret.XposedEntry`
- Extends `XposedModule` (libxposed API 102, LSPosed ≥ 2.1.1)
- Resource declarations: `META-INF/xposed/{java_init.list, module.prop, scope.list}`

### Scope

| Package | Purpose |
|---|---|
| `com.google.android.gms` | Fast Pair popup injection + borrowing its BLE scanning capability |
| `com.android.settings` | Inject a headphone entry into Settings (planned) |
| `com.android.bluetooth` | Monitor A2DP connection state |
| `com.moondroplab.moondrop.moondrop_app` | Hook the official app's ANC control path (reverse-engineering reference) |

### Module Functions

| Hook target | Function |
|---|---|
| GMS `dtes.f` | Modify the popup's device name |
| GMS `dthi.O` | Inject the popup's device icon |
| GMS `HalfSheetActivity` | Inject ANC buttons into the popup |
| Settings `AdvancedConnectedDeviceDashboardFragment` | Inject a headphone entry into Settings |
| Bluetooth A2DP state | Silently launch the app on connect / stop the process on disconnect |
| Moondrop App `AncV2Handler` | Reverse-engineering reference for the official ANC control path |

## Issue Log

### 1. ANC jumps back to Off on refresh (alpha2.23-2.29)

Symptom: after setting an ANC mode and refreshing, the button state jumps back to Off.

Root cause: when `connectedDeviceName` is empty, `AncProfileLib.resolve()` falls back to the default mapping, and GA2's default mapping differs from its measured mapping (3 and 4 are swapped). In addition, GET is 0-based, unlike the 1-based SET.

Fix: ensure `connectedDeviceName` is assigned correctly after connecting; separate the GET and SET mappings.

### 2. Capability detection stuck at ancPath=-1 (alpha2.19)

Symptom: ANC is completely unavailable after the first connection; `ancPath` stays at -1.

Root cause: once set, the detection flag was never reset, so detection was skipped on reconnection.

Fix: reset detection state on disconnect and on every new GATT session; automatically resend the detection command on timeout.

### 3. Unstable replies to cmd=41 (alpha2.25)

Symptom: when querying ANC state with `GET_CURRENT_ANC_SWITCH_CONF` (cmd=41), GA2 replies unreliably.

Fix: revert to `GET_MODE` (cmd=3); GA2 replies to cmd=3 reliably.

### 4. False connection (alpha2.18)

Symptom: the headphones are physically disconnected, but the app still shows "Connected".

Root cause: stale GATT cache + dual-address self-feedback (a PUBLIC address connecting to a PUBLIC address).

Fix: clear all cached addresses on disconnect; after connecting, verify that the GATT services include the GAIA Service UUID.

### 5. GA2 12-second connection timeout (alpha2.20-2.21)

Symptom: after opening the case, connecting takes 12 seconds and often times out.

Root cause: the GATT connection was initiated with the bonded PUBLIC address, rotating only after the background advertising timeout.

Fix: prefer the previously learned LE random address; if none is cached, discover the real LE address via GMS scan.

## Known Limitations

- GA2 cannot report charging case battery level (GAIA replies contain only the left and right earbuds)
- No gain control or indicator light control (GA2 firmware does not expose these features)
- The 9ECA protocol client is implemented but not verified on real hardware
- The Fast Pair popup depends on a full GMS installation; ColorOS requires an extra module

---

## 布丁 PUDDING (MD-TWS-056) Adaptation

> Adapted based on the protocol documentation of the [PuddingPods](https://github.com/lingbai-rong/PuddingPods) project.

### Connection Method

The key difference between Pudding and GA2 is the **transport layer**:

| Item | GA2 | 布丁 PUDDING |
|---|---|---|
| Transport | BLE GATT | Classic BT RFCOMM / SPP |
| Protocol | GAIA V3 | GAIA V4 |
| UUID | `00001100-...` (GATT Service) | `00001101-0000-1000-8000-00805f9b34fb` (SPP) |
| Dual address | Yes (PUBLIC + LE random) | No (direct Classic BT connection) |

The GAIA packet format is the same as V3: `[vendor 2B BE][commandValue 2B BE][payload...]`, with `vendor = 0x001D`.

### ANC Noise Control

Pudding uses the ANC V2 path (feature=32 / 0x20), the same feature ID as GA2, but with a richer mode enum (5 levels):

**SET direction (TX: `00 1D 40 04 <mode>`, RX: `00 1D 41 04 <mode>`):**

| Function | mode |
|---|---|
| Off | 0x00 |
| Adaptive noise cancellation | 0x01 |
| Transparency | 0x02 |
| Wind noise reduction | 0x03 |
| Basic noise cancellation | 0x04 |

> Difference from GA2: GA2 has only 4 levels (off / NC / transparency / anti-wind). Pudding adds "adaptive noise cancellation" and makes "basic noise cancellation" a separate 0x04.

### Battery

Pudding reports three battery levels (including the charging case); GA2 reports only the left and right earbuds:

- Query: `00 1D 1A 00` or `00 1D 1A 01 01 02`
- Reply: `00 1D 1B ...`
- Type 1 = left earbud, type 2 = right earbud, type 3 = charging case
- When a single reply omits a component, the last valid value is kept

### Gain Control

| Command | Frame |
|---|---|
| Query | `00 1D 1E 01` |
| Set | `00 1D 1E 02 <level>` |

level: 0x00 = low, 0x01 = medium, 0x02 = high

### Indicator Light Control

| Command | Frame |
|---|---|
| Query | `00 1D 26 01` |
| Set | `00 1D 26 02 <state>` |

state: 0x00 = off, 0x01 = on

### AncProfileLib Profile

Pudding needs its own entry in `AncProfileLib.PROFILES`, with a 5-level SET mapping:

```
UI[off, NC, transparency, anti-wind, adaptive] → dev: [0, 4, 2, 3, 1]
```

> Note that Pudding has more ANC modes (5) than GA2 (4), so the UI needs to accommodate a fifth "Adaptive" button.
