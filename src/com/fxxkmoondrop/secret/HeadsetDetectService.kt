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

        /** alpha2.45: 广播记下的「最近确认在连的 Moondrop」记录最长有效期。
         *  正常断连时 [HeadsetReceiver] 会立刻清掉，这个上限只是防漏网。 */
        private const val BROADCAST_RECORD_FRESH_MS = 180000L
        /** alpha2.45: profile proxy 未就绪时的自愈重试间隔 / 次数 */
        private const val PROXY_RETRY_MS = 8000L
        private const val PROXY_MAX_RETRY = 6

        /** alpha2.45: 最近一次由系统广播确认连接的 Moondrop 设备。
         *  ColorOS/OPPO 上 `BluetoothManager.getConnectedDevices()` 会抛
         *  IllegalArgumentException("Profile not supported")，服务持有的 profile proxy 也可能
         *  给出空的 connectedDevices —— 探测链路整个失效时就是「不识别耳机」。
         *  系统广播（ACL / A2DP / HFP 连接）是最可信的信号，这里留一份兜底记录。 */
        @JvmField @Volatile var sLastConnectedAddr: String? = null
        @JvmField @Volatile var sLastConnectedName: String? = null
        @JvmField @Volatile var sLastConnectedAt = 0L

        @JvmStatic
        fun noteConnectedDevice(name: String?, addr: String?) {
            if (name == null || addr == null) return
            sLastConnectedAddr = addr
            sLastConnectedName = name
            sLastConnectedAt = System.currentTimeMillis()
        }

        @JvmStatic
        fun noteDisconnectedDevice(addr: String?) {
            if (addr == null) return
            val cur = sLastConnectedAddr ?: return
            // 同一副耳机在系统里会有 BR/EDR 与 LE 两个地址，前三段相同（如 AA:BB:CC:11:xx:xx）。
            // 断开广播带来的可能是「另一个」地址，只比全等会漏掉，记录不清就会一直兜底成"仍在线"。
            val same = cur.equals(addr, ignoreCase = true) ||
                    (cur.length >= 12 && addr.length >= 12 &&
                            cur.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true))
            if (same) {
                sLastConnectedAddr = null
                sLastConnectedName = null
                sLastConnectedAt = 0L
            }
        }

        /** 广播记录是否仍可信（未过期） */
        @JvmStatic
        fun broadcastRecordFresh(): Boolean {
            val a = sLastConnectedAddr ?: return false
            if (sLastConnectedName == null) return false
            val age = System.currentTimeMillis() - sLastConnectedAt
            if (age in 0..BROADCAST_RECORD_FRESH_MS) return true
            // GAIA 还连着 = 设备一定还在。此时不能因为「记录过期」就把它当成已断开，
            // 否则探测链路本来就失效的情况下，会在连接中途把 GAIA 主动掐掉。
            return try {
                GaiaBleClient.getInstance().isConnected()
            } catch (_: Throwable) {
                false
            }
        }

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
    private var lastNoMatchLogMs = 0L // alpha2.45: 「一轮没找到耳机」诊断日志节流
    private var proxyRetryCount = 0   // alpha2.45: profile proxy 自愈重试计数

    /** alpha2.45: profile proxy 长时间没就绪就重新 getProfileProxy。
     *  探测链路的 A2DP/HFP proxy 是 ColorOS 上唯一可用的来源，一旦首次注册失败就再也没有
     *  兜底，表现为「完全不识别耳机」—— 这里主动自愈。 */
    private val proxyRetry = object : Runnable {
        override fun run() {
            if (a2dpReady || headsetReady) {
                AppLog.i(TAG, "profile proxy ready (a2dp=$a2dpReady hfp=$headsetReady)")
                return
            }
            if (proxyRetryCount >= PROXY_MAX_RETRY) {
                AppLog.w(TAG, "profile proxy never became ready after $PROXY_MAX_RETRY retries")
                return
            }
            proxyRetryCount++
            AppLog.w(TAG, "profile proxy not ready, retry #$proxyRetryCount")
            registerProfileProxies()
            handler.postDelayed(this, PROXY_RETRY_MS)
        }
    }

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

        registerProfileProxies()

        // alpha2.45: profile proxy 自愈 —— 首次 getProfileProxy 回调丢失时（ColorOS 上偶发），
        // A2DP/HFP 两个来源就永远是 null，此后每轮 poll 都拿不到任何设备，表现为「不识别耳机」。
        proxyRetryCount = 0
        handler.postDelayed(proxyRetry, PROXY_RETRY_MS)

        // alpha2.43: 服务一起来就立刻做首轮探测，不再空等一个 POLL_MS(5s)。
        // pollRunnable 末尾会自行按 POLL_MS 续排，所以这里 post 一次即可。
        handler.post(pollRunnable)
    }

    /**
     * alpha2.45: 注册 A2DP / HFP 两个 profile proxy。
     * 抽成方法是为了让 [proxyRetry] 能在长时间未就绪时重新注册。
     */
    private fun registerProfileProxies() {
        if (!hasBtPermission()) return
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return
        try {
            adapter.getProfileProxy(this, profileListener, BluetoothProfile.A2DP)
            adapter.getProfileProxy(this, profileListener, BluetoothProfile.HEADSET)
        } catch (e: Exception) {
            Log.e(TAG, "proxy failed: $e")
            AppLog.w(TAG, "getProfileProxy failed: $e")
        }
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
        handler.removeCallbacks(proxyRetry)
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
    /** alpha2.49: 「gaia link busy」日志节流时刻（原来每轮×每个地址各打一次，会淹掉真正有用的记录）。 */
    private var lastLinkBusyLogMs = 0L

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
            // alpha2.44: 连接后 2s 再补刷一次通知 —— 能力探测（ANC 路径 / 空间音频支持位）
            // 大约要 1.5~3.5s 才收口，早刷的那次可能还没拿到「支持/不支持」的结论，
            // 控件（尤其空间音频那一块）就会一直等到下一个 5s 轮询才出现。
            handler.postDelayed({ if (GaiaBleClient.getInstance().isConnected()) refreshUi() }, 2000)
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
            var gattCount = 0
            var a2dpCount = 0
            var hfpCount = 0
            val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            if (bm != null) {
                try {
                    val l = bm.getConnectedDevices(BluetoothProfile.GATT)
                    gattCount = l.size
                    all.addAll(l)
                } catch (e: Exception) {
                    gattCount = -1   // ColorOS: Profile not supported
                }
            }
            val ap = a2dpProxy
            if (a2dpReady && ap != null) {
                try {
                    val l = ap.connectedDevices
                    a2dpCount = l.size
                    all.addAll(l)
                } catch (_: Exception) { a2dpCount = -1 }
            }
            val hp = headsetProxy
            if (headsetReady && hp != null) {
                try {
                    val l = hp.connectedDevices
                    hfpCount = l.size
                    all.addAll(l)
                } catch (_: Exception) { hfpCount = -1 }
            }

            val now = HashSet<String>()
            val seenAddr = HashSet<String>()
            val moons = ArrayList<BluetoothDevice>()
            // alpha2.45: 广播兜底拿到的地址可能并不在配对表里（GAIA 真端点常常如此），
            // 这种 BluetoothDevice 的 .name 是 null。下面的循环原本以 dev.name 为门槛，
            // 会把兜底设备直接 continue 掉、兜底等于没做 —— 所以单独留一份地址→名字。
            val nameByAddr = HashMap<String, String>()
            for (d in all) {
                var n = d.name
                val da = d.address
                // alpha2.46: 部分机型上 profile proxy 给出的 BluetoothDevice 名字是 null
                // （名字没缓存、或只是链路对象）。日志实证过「hfp=1 但一轮没有任何 Moondrop」
                // 的情况 —— 耳机确实连着，却因为「没名字」被整轮忽略。
                // 这时用系统广播确认过的地址族来认领它。
                if (n == null && da != null && sLastConnectedName != null &&
                        GaiaBleClient.sameFamily(da, sLastConnectedAddr)) {
                    n = sLastConnectedName
                    Log.i(TAG, "poll: adopt unnamed profile device " + da + " as " + n + " (broadcast record)")
                }
                if (n != null && DeviceMatcher.isMoondrop(n)) {
                    now.add(da + "|" + n)
                    if (da != null && seenAddr.add(da)) {
                        moons.add(d)
                        nameByAddr[da.uppercase()] = n
                    }
                }
            }

            // alpha2.45: 广播兜底 —— profile 探测什么都没给出来，但系统广播刚刚确认过
            // Moondrop 在连（探测链路在 ColorOS 上可能整个失效），就把该地址补进来。
            if (moons.isEmpty() && broadcastRecordFresh()) {
                val fAddr = sLastConnectedAddr
                val fName = sLastConnectedName
                if (fAddr != null && fName != null) {
                    try {
                        val dev = adapter.getRemoteDevice(fAddr)
                        moons.add(dev)
                        nameByAddr[fAddr.uppercase()] = fName
                        now.add(fAddr + "|" + fName)
                        AppLog.i(TAG, "poll: profile probes gave no Moondrop, use broadcast record $fName $fAddr")
                    } catch (e: Exception) {
                        Log.w(TAG, "broadcast fallback failed: $e")
                    }
                }
            } else if (moons.isEmpty()) {
                // alpha2.45: 诊断 —— 原来这里完全静默，导致「不识别耳机」只能靠猜。
                // 记录各来源的设备数量，节流 30s 一条。
                val t = System.currentTimeMillis()
                if (t - lastNoMatchLogMs > 30000) {
                    lastNoMatchLogMs = t
                    AppLog.i(TAG, "poll: no Moondrop found (sources=" + all.size +
                            " gatt=" + gattCount + " a2dp=" + (if (a2dpReady) a2dpCount else -1) +
                            " hfp=" + (if (headsetReady) hfpCount else -1) + ")")
                }
            }
            // alpha2.44: 自身就是 LE 类型的连接条目优先处理 —— 它的地址就是系统此刻实际在用的
            // LE 链路地址。原来按 HashSet 迭代顺序处理时，常常先连上 BR/EDR 条目，再由名称
            // 猜出一个错误的 LE 地址（ColorOS 上会命中 "-LEA" 绑定），一轮就白白耗掉十几秒。
            moons.sortBy { if (it.type == BluetoothDevice.DEVICE_TYPE_LE) 0 else 1 }

            var hasMoondrop = false
            for (dev in moons) {
                val addr = dev.address ?: continue
                // dev.name 在「广播兜底设备未配对」时为 null，回退到记录里的名字
                val nm = dev.name ?: nameByAddr[addr.uppercase()] ?: continue
                hasMoondrop = true
                // alpha2.18: 同族设备（前缀12位相同）GAIA 已连时不重复发起（双地址自我反馈防护）
                // alpha2.46: 判据从 isConnected() 放宽到「链路忙」—— 服务发现那段窗口里
                // isConnected() 还是 false，但链路已经在跑；此时再对另一个地址调 connect()
                // 会 disconnectInternal() 把刚连上的 GATT 拆掉（实测 10s 一次的 status=19）。
                val gaia = GaiaBleClient.getInstance()
                if (gaia.isLinkBusyFor(addr)) {
                    // alpha2.49: 这条原先每轮 POLL_MS(5s) × 每个地址（正常 2 个）各打一次 ——
                    // 22 分钟的日志就能刷出 500+ 行，把真正有用的记录全淹了。改为 60s 节流一次。
                    val busyNow = System.currentTimeMillis()
                    if (busyNow - lastLinkBusyLogMs > 60000) {
                        lastLinkBusyLogMs = busyNow
                        AppLog.i(TAG, "gaia link busy (" + gaia.deviceAddress + "), skip reconnect (" + addr + ")")
                    }
                    continue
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
            // alpha2.46: 差集必须按「设备族」比，不能比完整地址。同一副耳机在
            // BR/EDR(AA:BB:CC:11:22:33) 与 LE(AA:BB:CC:11:33:44) 两个地址间摆动，而 profile 探测与广播兜底
            // 报的地址并不总是同一个 —— 按全等比较会把「这一轮换了地址」误判成
            // 「设备断开了」，于是对刚建立的 GAIA 调 disconnect()，自己把自己掐断。
            val nowFamilies = HashSet<String>()
            for (k in now) {
                val a = k.substringBefore('|')
                nowFamilies.add(if (a.length >= 12) a.substring(0, 12).uppercase() else a.uppercase())
            }
            // alpha2.47: 同一台设备的两个地址会各留一条 lastSeen，去重后只处理一次，
            // 否则会连着调两次 disconnect()，第二次还带着空地址回调（日志里
            // 「GAIA disconnected: 」那种空地址就是这么来的）。
            val goneFamilies = HashSet<String>()
            for (key in lastSeen) {
                if (now.contains(key)) continue
                val idx = key.indexOf('|')
                val addr = key.substring(0, idx)
                val nm = key.substring(idx + 1)
                val fam = if (addr.length >= 12) addr.substring(0, 12).uppercase() else addr.uppercase()
                if (nowFamilies.contains(fam)) {
                    AppLog.i(TAG, "headset still present via other addr (family " + fam + "): " + nm + " " + addr)
                    continue
                }
                if (!goneFamilies.add(fam)) continue
                AppLog.w(TAG, "headset disconnected: " + nm + " " + addr)
                GaiaBleClient.getInstance().disconnect()
                BatteryStore.clearGaia(addr)
                HeadsetGate.clearConnectedMac(this)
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
            // alpha2.47: 原来只写 Logcat。真机日志包里 AppLog 才是唯一可靠来源
            // （logcat 只有 tail 1000，且普通应用读不到系统侧），
            // 静默失败会让「某段时间完全没有 poll 记录」无法区分「没跑」和「跑挂了」。
            Log.e(TAG, "poll failed: $e")
            AppLog.e(TAG, "poll failed: $e")
        }
    }
}
