package com.fxxkmoondrop.secret

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager

/**
 * App 运行所需权限与环境自检清单。
 *
 * 本分支已移除 LSPosed / Root 依赖，因此清单只覆盖「未 root 安卓直接可用」所需的项：
 *   1. 蓝牙权限（Android 12+ 运行时）
 *   2. 通知权限（Android 13+ 运行时）—— 常驻通知控制中心必需
 *   3. 电池优化白名单 —— 后台保活必需（建议项，可在系统设置里豁免）
 *   4. 后台监听服务 —— 运行健康检查（服务是否在跑 / 用户是否关掉了自动监听）
 *   5. Root / 特权环境 —— 纯展示（本分支不再依赖 Root，仅用于说明当前环境）
 *   6. GAIA 直连 —— 依赖蓝牙开关的内置 BLE 自扫链路
 */
class PermissionChecker {
    companion object {
        // 跳转动作类型
        const val ACTION_NONE = 0      // 仅提示
        const val ACTION_RUNTIME = 1   // 运行时权限（requestPermissions）
        const val ACTION_BATTERY = 2   // 电池优化白名单

        /** 返回全部检查项 */
        @JvmStatic
        fun checkAll(ctx: Context): List<Item> {
            val list = ArrayList<Item>()

            // 1. 蓝牙权限（Android 12+ 运行时）
            val btOk = Build.VERSION.SDK_INT < 31 ||
                    (ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED &&
                    ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) ==
                    PackageManager.PERMISSION_GRANTED)
            list.add(Item(Lang.t(ctx, "蓝牙权限", "Bluetooth permission"),
                    btOk,
                    if (btOk) Lang.t(ctx, "已授予", "Granted")
                    else Lang.t(ctx, "未授予，无法扫描 / 连接耳机", "Not granted, cannot scan / connect earbuds"),
                    ACTION_RUNTIME, 1))

            // 2. 通知权限（Android 13+ 运行时）—— 常驻通知控制中心依赖它
            val notifOk = Build.VERSION.SDK_INT < 33 ||
                    ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            list.add(Item(Lang.t(ctx, "通知权限", "Notification permission"),
                    notifOk,
                    if (notifOk) Lang.t(ctx, "已授予", "Granted")
                    else Lang.t(ctx, "未授予，常驻通知控制中心将无法显示", "Not granted, the persistent control notification won't show"),
                    ACTION_RUNTIME, 2))

            // 3. 电池优化白名单（保活的关键，建议开启）
            val battOk = try {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm != null && pm.isIgnoringBatteryOptimizations(ctx.packageName)
            } catch (_: Exception) {
                true
            }
            list.add(Item(Lang.t(ctx, "电池优化白名单", "Battery optimization whitelist"),
                    battOk,
                    if (battOk) Lang.t(ctx, "已加入，后台监听可长期存活", "Exempted, background monitoring can survive")
                    else Lang.t(ctx, "未加入，系统可能在息屏后杀掉后台监听", "Not exempted, the system may kill background monitoring"),
                    ACTION_BATTERY, 0))

            // 4. 后台监听服务（运行健康检查）
            val autoOn = try {
                ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("enable", true)
            } catch (_: Exception) {
                true
            }
            val running = HeadsetDetectService.RUNNING
            val svcOk = autoOn && running
            val svcDetail = when {
                !autoOn -> Lang.t(ctx, "已在设置 / 通知里关闭，不会自动监听", "Turned off in settings / notification")
                running -> Lang.t(ctx, "运行中；连接耳机后将自动读取电量与降噪模式", "Running; battery & ANC will be read on connect")
                else -> Lang.t(ctx, "未在运行，可能刚被系统回收（30 秒内会自动重试）", "Not running, likely just reclaimed (retries within 30s)")
            }
            list.add(Item(Lang.t(ctx, "后台监听服务", "Background service"), svcOk, svcDetail,
                    ACTION_NONE, 0))

            // 5. Root / 特权环境（纯展示；本分支不再依赖 Root）
            val rooted = EnvProbe.isRooted()
            list.add(Item(Lang.t(ctx, "Root / 特权环境", "Root / privileged env"), true,
                    if (rooted) Lang.t(ctx, "已检测到 Root（非必需，全部功能无需 Root）", "Root detected (optional, all features work without it)")
                    else Lang.t(ctx, "未检测到（正常，本应用无需 Root 即可使用）", "Not detected (normal, this app needs no Root)"),
                    ACTION_NONE, 0))

            // 6. GAIA 直连链路（内置 BLE 自扫 + GATT 直连，不依赖任何模块）
            val adapter = try {
                BluetoothAdapter.getDefaultAdapter()
            } catch (_: Exception) {
                null
            }
            val gaiaOk = adapter != null && adapter.isEnabled
            val gaiaDetail = when {
                adapter == null -> Lang.t(ctx, "本机无蓝牙适配器", "No Bluetooth adapter on this device")
                !adapter.isEnabled -> Lang.t(ctx, "蓝牙未开启，请打开蓝牙后重新检查", "Bluetooth is off, turn it on and re-check")
                else -> Lang.t(ctx, "内置 BLE 自扫可用：自动发现 LE 地址并直连 GAIA", "Built-in BLE self-scan ready: auto-discover LE address and connect GAIA")
            }
            list.add(Item(Lang.t(ctx, "GAIA 直连", "GAIA direct link"), gaiaOk, gaiaDetail, ACTION_NONE, 0))

            return list
        }

        /** 缺失项数量 */
        @JvmStatic
        fun countMissing(items: List<Item>): Int {
            var n = 0
            for (it in items) if (!it.ok) n++
            return n
        }
    }

    class Item(
        @JvmField val name: String,
        @JvmField val ok: Boolean,
        @JvmField val detail: String,
        @JvmField val action: Int,       // 缺失时的修复动作
        @JvmField val requestCode: Int   // 运行时权限请求码
    )
}
