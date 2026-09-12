package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 系统蓝牙事件接收器（HeadsetDetectService 运行期注册）。
 *
 * 职责已按「移除 LSPosed / 移除弹窗」后的形态收敛为三件事：
 *   1. ACL / A2DP / HFP 连接 → 拉起后台监听服务，并刷新常驻通知
 *   2. ACL / A2DP / HFP 断开 → 清 HeadsetGate 的 MAC 缓存，收起常驻通知
 *   3. 系统电量广播 → 写入 BatteryStore，刷新常驻通知
 *
 * 不再有任何 FASTPAIR_* / GMS 弹窗相关分支。
 */
@Suppress("DEPRECATION")
class HeadsetReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        if (i == null || i.action == null) return
        val action = i.action
        Log.i(TAG, "BR: $action")
        // 静态 receiver 可能拉起进程（应用未运行时），确保广播通道 Context 可用
        AncBridge.bind(c)

        val dev = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
        var name = dev?.name
        if (name == null) name = i.getStringExtra("android.bluetooth.device.extra.NAME")
        var address = dev?.address
        if (address == null) address = i.getStringExtra("android.bluetooth.device.extra.ADDRESS")

        // 电量广播：与系统蓝牙设置同源（ACTION_BATTERY_LEVEL_CHANGED）
        if ("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED" == action) {
            val level = i.getIntExtra("android.bluetooth.device.extra.BATTERY_LEVEL", -1)
            if (address != null && level >= 0) {
                BatteryStore.set(address, level)
                Log.i(TAG, "battery $name ($address) = $level%")
                NotifCenter.refresh(c)
            }
            return
        }

        var connected = false
        var disconnected = false
        when {
            BluetoothDevice.ACTION_ACL_CONNECTED == action -> connected = true
            BluetoothDevice.ACTION_ACL_DISCONNECTED == action -> disconnected = true
            BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED == action ||
                    BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED == action -> {
                val state = i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                connected = state == BluetoothProfile.STATE_CONNECTED
                disconnected = state == BluetoothProfile.STATE_DISCONNECTED
            }
            else -> return
        }

        if (name == null) name = "蓝牙设备"
        Log.i(TAG, "device: $name ($address) connected=$connected disconnected=$disconnected")

        if (connected && DeviceMatcher.isMoondrop(name)) {
            // alpha2.45: 记下「系统广播确认在连」的设备。ColorOS 上 BluetoothManager /
            // profile proxy 的 connectedDevices 可能给不出任何东西，探测链路整个失效，
            // 此时轮询就靠这份记录兜底，否则表现为「完全不识别耳机」。
            HeadsetDetectService.noteConnectedDevice(name, address)
            // 连接事件是「非 root 保活」的第二个入口（第一个是开机自启）。
            // 后台启动服务在 Android 8+ 受限，失败不影响已有实例继续跑，故静默兜底。
            try {
                // alpha2.43: 带上 EXTRA_KICK，服务收到后立即探测一轮，省下最多 5s 的轮询空等
                c.startService(Intent(c, HeadsetDetectService::class.java)
                        .putExtra(HeadsetDetectService.EXTRA_KICK, true))
            } catch (e: Exception) {
                Log.w(TAG, "startService on connect failed: $e")
            }
            NotifCenter.refresh(c)
        } else if (disconnected && DeviceMatcher.isMoondrop(name)) {
            // alpha2.45: 断开即销掉广播记录，避免轮询继续拿它兜底、把已断开的耳机当在线
            HeadsetDetectService.noteDisconnectedDevice(address)
            // 系统层断开（ACL/A2DP/HFP）立即清 HeadsetGate MAC 缓存，
            // 主界面降噪面板/模拟区随真实状态刷新（GATT 断开由 GaiaBleClient 负责）
            HeadsetGate.clearConnectedMac(c)
            NotifCenter.refresh(c)
        }
    }

    companion object {
        private const val TAG = "MoondropHeadset"
    }
}
