package com.fxxkmoondrop.secret

import android.Manifest
import android.app.Service
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.util.HashSet

/**
 * 后台监听服务（非 root 形态）：
 *   · 蓝牙连接事件 + 5 秒轮询双路发现 Moondrop 耳机
 *   · 发现后直连 GAIA BLE 读电量 / 降噪模式 / 空间音频等
 *   · 耳机在连时把自身顶成前台服务（foregroundServiceType=connectedDevice）防杀
 *   · 无连接时按用户配置决定是否继续前台常驻，否则 30 秒自动休眠
 *
 * 保活链路（全部不依赖 root）：
 *   BOOT_COMPLETED / MY_PACKAGE_REPLACED → [BootReceiver] 起服务
 *   蓝牙连接事件 → [HeadsetReceiver] 起服务
 *   精确闹钟 30s 自检 → [AliveReceiver] 续命
 *   耳机在连 → 前台服务（系统不会轻易回收）
 */
@Suppress("DEPRECATION")
class HeadsetDetectService : Service() {
    companion object {
        @JvmField
        @Volatile
        var RUNNING = false

        private const val TAG = "MoondropHeadset"
        private const val POLL_MS = 5000L
        private const val SLEEP_MS = 30000L // 自动休眠：无连接 30 秒后自停

        /** alpha2.43: 启动服务时带这个 extra，服务会立即做一轮探测（不等下一个 POLL_MS）。
         *  蓝牙连接广播 → [HeadsetReceiver] 走这条路，可省下最多 5 秒的轮询空等。 */
        const val EXTRA_KICK = "kick_poll"

        /** alpha1.17: 静态共享（服务进程与主界面同进程），供 HeadsetGate 复用已连接的 proxy
         *  ColorOS 上 BluetoothManager.getConnectedDevices(A2DP/HEADSET) 抛
         *  IllegalArgumentException("Profile not supported")，但 profile proxy 可用。 */
        @JvmField
        var sSharedA2dp: BluetoothProfile? = null
        @JvmField
        var sSharedHeadset: BluetoothProfile? = null

        /** alpha1.17: 用服务已连接的 profile proxy 查找 Moondrop 耳机 MAC（ColorOS 兼容，
         *  resolveLeAddress 同款路径，pollConnected 实测可用）。find 顺序 A2DP->HEADSET。 */
        @JvmStatic
        fun findMoondropMacWithProxy(): String? {
            try {
                sSharedA2dp?.let {
                    val m = scanProxy(it.connectedDevices)
                    if (m != null) return m
                }
                sSharedHeadset?.let {
                    val m = scanProxy(it.connectedDevices)
                    if (m != null) return m
                }
            } catch (e: Exception) {
                Log.w(TAG, "findMoondropMacWithProxy fail: $e")
            }
            return null
        }

        private fun scanProxy(devs: List<BluetoothDevice>?): String? {
            if (devs == null) return null
            for (d in devs) {
                val n = d.name
                if (n != null && DeviceMatcher.isMoondrop(n)) return d.address
            }
            return null
        }
    }

    private var receiver: HeadsetReceiver? = null
    private var registered = false
    private val handler = Handler(Looper.getMainLooper())
    private var a2dpProxy: BluetoothA2dp? = null
    private var headsetProxy: BluetoothHeadset? = null
    private var a2dpReady = false
    private var headsetReady = false
    private var lastSeen = HashSet<String>()
    private var lastMoondropMs = 0L // 上次检测到 Moondrop 连接的时间戳
    private var foreground = false  // 当前是否已顶成前台服务

    private val sleepCheck = Runnable {
        if (lastMoondropMs > 0 && System.currentTimeMillis() - lastMoondropMs > SLEEP_MS) {
            Log.i(TAG, "no Moondrop for 30s, auto-sleep")
            if (foreground) {
                NotifCenter.demoteForeground(this)
                foreground = false
            }
            RUNNING = false
            stopSelf()
        }
    }

    private val profileListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = proxy as BluetoothA2dp
                a2dpReady = true
                sSharedA2dp = proxy
            } else if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = proxy as BluetoothHeadset
                headsetReady = true
                sSharedHeadset = proxy
            }
            // alpha2.43: profile proxy 就绪通常只要几百毫秒，比首轮 POLL_MS 早得多。
            // 这里补一次探测，让「耳机已连着 + 应用刚启动」的场景几乎立刻建 GAIA 连接。
            handler.post { pollConnected() }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = null
                a2dpReady = false
                sSharedA2dp = null
            } else if (profile == BluetoothProfile.HEADSET) {
                headsetProxy = null
                headsetReady = false
                sSharedHeadset = null
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        RUNNING = true
        Log.i(TAG, "service created (multi-path detect)")
        AppLog.init(this)
        AppLog.i(TAG, "HeadsetDetectService created (multi-path detect)")
        AncBridge.bind(this) // alpha1.20: 绑定广播 Context（模式状态同步通道）
        GaiaBleClient.getInstance().init(this) // alpha1.32: 注册 LE 地址 receiver + 无缓存时请求发现

        receiver = HeadsetReceiver()
        val f = IntentFilter()
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        f.addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
        f.addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
        f.addAction("android.bluetooth.device.action.BATTERY_LEVEL_CHANGED")
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(receiver, f, Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(receiver, f)
            }
            registered = true
            Log.i(TAG, "receiver registered")
        } catch (e: Exception) {
            Log.e(TAG, "register failed: $e")
        }

        if (hasBtPermission()) {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null) {
                try {
                    adapter.getProfileProxy(this, profileListener, BluetoothProfile.A2DP)
                    adapter.getProfileProxy(this, profileListener, BluetoothProfile.HEADSET)
                } catch (e: Exception) {
                    Log.e(TAG, "proxy failed: $e")
                }
            }
        }

        // alpha2.43: 服务一起来就立刻做首轮探测，不再空等一个 POLL_MS(5s)。
        // pollRunnable 末尾会自行按 POLL_MS 续排，所以这里 post 一次即可。
        handler.post(pollRunnable)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "onStartCommand")
        // 用户主动关闭过监听：不再自启、不排闹钟，直接退出
        if (!isEnabled()) {
            Log.i(TAG, "service start ignored (listening disabled by user)")
            stopSelf()
            return START_NOT_STICKY
        }
        // 保活：每 30s 精确闹钟自检一次（服务被杀后可被闹钟拉起）
        AliveReceiver.scheduleNext(this)
        // 能顶前台就先顶前台（耳机在连 / 用户开了无连接常驻）
        syncForeground()
        // 常驻通知：服务一起来先按真实状态同步一次
        NotifCenter.refresh(this)
        // alpha2.43: 蓝牙连接广播带来的「立即探测」——不必再等最多 5s 的轮询
        if (intent?.getBooleanExtra(EXTRA_KICK, false) == true) {
            handler.post { pollConnected() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        RUNNING = false
        if (foreground) {
            NotifCenter.demoteForeground(this)
            foreground = false
        }
        NotifCenter.hide(this)
        if (!isEnabled()) {
            AliveReceiver.cancel(this)
        }
        handler.removeCallbacks(pollRunnable)
        handler.removeCallbacks(sleepCheck)
        if (registered) {
            try { unregisterReceiver(receiver) } catch (_: Exception) { }
            registered = false
        }
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter != null) {
                val ap = a2dpProxy
                if (a2dpReady && ap != null) adapter.closeProfileProxy(BluetoothProfile.A2DP, ap)
                val hp = headsetProxy
                if (headsetReady && hp != null) adapter.closeProfileProxy(BluetoothProfile.HEADSET, hp)
            }
        } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun isEnabled(): Boolean =
        getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("enable", true)

    private fun hasBtPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                    PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    /**
     * 同步前台服务状态。
     * 需要前台的场景：GAIA 已连接（正在控制耳机），或用户开启了「无连接时也常驻」。
     * 两者都不满足时就退回普通后台服务，由 30s 闹钟 + 开机广播继续保活。
     */
    private fun syncForeground() {
        val wantFg = try {
            GaiaBleClient.getInstance().isConnected() ||
                    NotifConfig.getBool(this, NotifConfig.K_FG_IDLE, false)
        } catch (_: Throwable) {
            false
        }
        if (wantFg && !foreground) {
            foreground = NotifCenter.promoteForeground(this)
            if (!foreground) Log.w(TAG, "promote to foreground rejected, stay background")
        } else if (!wantFg && foreground) {
            NotifCenter.demoteForeground(this)
            foreground = false
        }
    }

    /** 刷新通知 + 同步前台状态（两件事总是一起发生） */
    private fun refreshUi() {
        syncForeground()
        NotifCenter.refresh(this)
    }

    private var lastGaiaFetchMs = 0L

    private val gaiaCallback = object : GaiaBleClient.Callback {
        override fun onConnected(address: String) {
            Log.i(TAG, "GAIA connected: $address")
            AppLog.i(TAG, "GAIA connected: " + address + " protocol=" + GaiaBleClient.getInstance().activeProtocol())
            lastGaiaFetchMs = 0
            // 常驻通知：连上就挂出（此时电量还没回来，先显示 --，回包后再刷新），并顶成前台服务
            refreshUi()
            // alpha1.4: 延迟等 notification descriptor 写完后请求电量/降噪模式
            // alpha2.43: 800ms → 500ms 提前首刷；并加一次 3.5s 兜底重查 —— 首包若被丢，
            // 原来要等满 30s 的轮询窗口才会补上电量，用户体感就是「通知不及时」。
            handler.postDelayed({
                GaiaBleClient.getInstance().fetchBatteryLevels()
                AncBridge.fetchAncMode()
                refreshUi()
            }, 500)
            handler.postDelayed({ refetchIfBatteryMissing(address) }, 3500)
        }

        override fun onDisconnected(address: String) {
            Log.i(TAG, "GAIA disconnected: $address")
            AppLog.w(TAG, "GAIA disconnected: " + address)
            refreshUi()
        }

        override fun onBatteryLevel(batteryId: Int, level: Int) {
            val addr = GaiaBleClient.getInstance().deviceAddress ?: return
            BatteryStore.setGaiaLevel(addr, batteryId, level)
            // 电量变化 -> 刷新常驻通知
            NotifCenter.refresh(this@HeadsetDetectService)
            // alpha1.4: 通知主界面刷新电量显示
            try {
                val bi = Intent("com.fxxkmoondrop.secret.STATE_UPDATED")
                bi.setPackage("com.fxxkmoondrop.secret")
                sendBroadcast(bi)
            } catch (_: Exception) { }
        }

        override fun onAncMode(mode: Int) {
            AncBridge.notifyAncMode(mode) // 内部会刷新常驻通知
            // alpha1.4: 通知主界面刷新降噪高亮
            try {
                val bi = Intent("com.fxxkmoondrop.secret.STATE_UPDATED")
                bi.setPackage("com.fxxkmoondrop.secret")
                sendBroadcast(bi)
            } catch (_: Exception) { }
        }

        override fun onError(message: String) {
            Log.w(TAG, "GAIA error: $message")
        }
    }

    /**
     * alpha2.43: 连接后 3.5s 仍未拿到左右耳电量时补发一次查询。
     * 首包丢失在拥挤的 2.4G 环境下并不罕见，补一次可以避免通知长时间显示 "--"。
     */
    private fun refetchIfBatteryMissing(address: String) {
        try {
            val gaia = GaiaBleClient.getInstance()
            if (!gaia.isConnected()) return
            val addr = gaia.deviceAddress ?: address
            val l = BatteryStore.getGaiaLeft(addr)
            val r = BatteryStore.getGaiaRight(addr)
            if (l >= 0 && r >= 0) return
            Log.i(TAG, "battery still unknown after 3.5s (l=$l r=$r), re-request")
            AppLog.i(TAG, "battery re-request (first packet missed?)")
            gaia.fetchBatteryLevels()
        } catch (t: Throwable) {
            Log.w(TAG, "refetchIfBatteryMissing fail: $t")
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            pollConnected()
            // alpha1.0: GAIA 已连接时周期性刷新电量
            // alpha2.43: 周期 30s → 20s，并顺带查一次 ANC 模式 —— 用户在耳机上
            // 用触控/App 改了降噪，常驻通知的高亮原来要等到重连才会变，现在最多 20s 内跟上。
            val gaia = GaiaBleClient.getInstance()
            if (gaia.isConnected()) {
                val now = System.currentTimeMillis()
                if (now - lastGaiaFetchMs > 20000) {
                    lastGaiaFetchMs = now
                    gaia.fetchBatteryLevels()
                    try { AncBridge.fetchAncMode() } catch (_: Throwable) { }
                }
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    private fun pollConnected() {
        try {
            if (!hasBtPermission()) return
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) return

            val all = ArrayList<BluetoothDevice>()
            val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            if (bm != null) {
                try { all.addAll(bm.getConnectedDevices(BluetoothProfile.GATT)) } catch (_: Exception) { }
            }
            val ap = a2dpProxy
            if (a2dpReady && ap != null) {
                try { all.addAll(ap.connectedDevices) } catch (_: Exception) { }
            }
            val hp = headsetProxy
            if (headsetReady && hp != null) {
                try { all.addAll(hp.connectedDevices) } catch (_: Exception) { }
            }

            val now = HashSet<String>()
            for (d in all) {
                val n = d.name
                if (n != null && DeviceMatcher.isMoondrop(n)) {
                    now.add(d.address + "|" + n)
                }
            }

            var hasMoondrop = false
            for (key in now) {
                val idx = key.indexOf('|')
                val addr = key.substring(0, idx)
                val nm = key.substring(idx + 1)
                hasMoondrop = true
                // alpha2.18: 同族设备（前缀12位相同）GAIA 已连时不重复发起（双地址自我反馈防护）
                val gaia = GaiaBleClient.getInstance()
                if (gaia.isConnected()) {
                    val cur = gaia.deviceAddress
                    if (cur != null && cur.length >= 12 && addr.length >= 12 &&
                            cur.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true)) {
                        AppLog.i(TAG, "gaia already connected to " + cur + ", skip reconnect (" + addr + ")")
                        continue
                    }
                }
                // alpha1.0: 直连 GAIA BLE 读左右耳电量 / ANC（不再依赖官方 App）
                // alpha1.4: 优先解析 LE 地址（GAIA over BLE），避免连 BR/EDR 地址失败
                var gaiaAddr: String? = null
                try { gaiaAddr = GaiaBleClient.resolveLeAddress(adapter, adapter.getRemoteDevice(addr)) } catch (_: Exception) { }
                if (gaiaAddr == null) gaiaAddr = addr
                AppLog.i(TAG, "detect: headset " + nm + " " + addr + " -> gaia conn " + gaiaAddr)
                // alpha1.4: 已连接/等待连接中不重复发起（地址比较在 LE 缓存下会误判）
                if (!gaia.isConnected() && gaia.deviceAddress == null) {
                    gaia.setCallback(gaiaCallback)
                    gaia.connect(this, gaiaAddr)
                } else if (!gaia.isConnected()) {
                    gaia.setCallback(gaiaCallback)
                    gaia.connect(this, gaia.deviceAddress)
                }
            }

            // 断开时断开 GAIA 直连并清缓存
            for (key in lastSeen) {
                if (!now.contains(key)) {
                    val idx = key.indexOf('|')
                    val addr = key.substring(0, idx)
                    val nm = key.substring(idx + 1)
                    AppLog.w(TAG, "headset disconnected: " + nm + " " + addr)
                    GaiaBleClient.getInstance().disconnect()
                    BatteryStore.clearGaia(addr)
                    HeadsetGate.clearConnectedMac(this)
                }
            }

            // 更新 Moondrop 连接时间戳，用于自动休眠检测
            if (hasMoondrop) {
                lastMoondropMs = System.currentTimeMillis()
                handler.removeCallbacks(sleepCheck)
                // 真实耳机在位 -> 退出 GAIA 模拟态（防模拟连接遗留导致降噪/电量假更新）
                GaiaBleClient.setSimConnected(false)
            } else if (lastMoondropMs > 0) {
                handler.postDelayed(sleepCheck, SLEEP_MS)
            }
            lastSeen = now
            refreshUi()
        } catch (e: Exception) {
            Log.e(TAG, "poll failed: $e")
        }
    }
}
