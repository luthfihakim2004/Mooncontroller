package com.fxxkmoondrop.secret

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * GAIA V3 over BLE GATT 客户端（自实现，不依赖官方 App）。
 * 协议逆向自官方 App 内置高通 gaiaclient：
 *  - Service: 00001100-d102-11e1-9b23-00025b00a5a5
 *  - Command: 00001101-... (write) / Response: 00001102-... (notify) / Data: 00001103-... (notify)
 *  - 包格式: [vendor 2B BE][commandValue 2B BE][payload]  (官方 BytesUtils.setUINT16 = Big Endian)
 *  - commandValue = (feature << 9) | (type << 7) | command
 *  - vendor=0x1D, BATTERY feature=0x0D, ANC_V2 feature=0x20
 *
 * alpha2.27 架构重构：
 *  - 常量提取到 GaiaConstants.kt
 *  - 能力探测提取到 CapabilityProbe.kt
 *  - 包解析提取到 GaiaPacketHandler.kt
 *  - 本类保留：连接管理 + GATT 回调 + 公开 API 门面
 */
class GaiaBleClient private constructor() {

    interface Callback {
        fun onConnected(address: String)
        fun onDisconnected(address: String)
        fun onBatteryLevel(batteryId: Int, level: Int)
        fun onAncMode(mode: Int)
        fun onError(message: String)
    }

    interface AncControlCallback {
        fun onAncModeResult(mode: Int)
        fun onAncError(message: String)
    }

    /** alpha2.31: 扩展设备控制回调（增益/LED/空间音频） */
    interface DeviceControlCallback {
        fun onGainResult(level: Int) {}
        fun onLedResult(state: Int) {}
        fun onSpatialResult(state: Int) {}
        fun onHeadTrackingResult(state: Int) {}
        fun onDeviceControlError(message: String) {}
    }

    private var context: Context? = null
    private var callback: Callback? = null
    private var gatt: BluetoothGatt? = null
    private var cmdChar: BluetoothGattCharacteristic? = null
    private var respChar: BluetoothGattCharacteristic? = null
    private var dataChar: BluetoothGattCharacteristic? = null
    private var srcCmdChar: BluetoothGattCharacteristic? = null
    private var srcRespChar: BluetoothGattCharacteristic? = null
    private var srcNotifyChar: BluetoothGattCharacteristic? = null
    private var srcCapChar: BluetoothGattCharacteristic? = null
    private var srcInfoChar: BluetoothGattCharacteristic? = null
    private var srcClient: BleSourceSwitchClient? = null
    var deviceAddress: String? = null
    @Volatile private var connectedDeviceName: String? = null
    private var connected = false
    /** alpha2.49: 本次 GAIA 链路建立时刻，用于在断开时输出存活时长（区分「刚连上就被拆」与「跑了很久才掉」）。 */
    private var linkedSince = 0L

    /** alpha2.50: 下行请求去重表 —— key="feature:cmd:payload"，value=上次真正发出的时刻。 */
    private val lastTxAtByKey = HashMap<String, Long>()
    /** alpha2.50: 去重窗口；见 writeCommand() 注释。 */
    private val DUP_TX_WINDOW_MS = 1000L
    // alpha2.38.9: RFCOMM/SPP transport (for Classic BT devices like Pudding)
    @Volatile private var useRfcomm = false
    private var rfcommTransport: GaiaRfcommTransport? = null
    private var ancCallback: AncControlCallback? = null
    private var dcBridge: DeviceControlCallback? = null

    // alpha2.36: BLE write queue - Android only allows one write at a time
    private val gaiaWriteQueue = ArrayDeque<ByteArray>()
    @Volatile private var isGaiaWriting = false
    private val gaiaWriteDelayMs = 120L

    fun setDcBridge(cb: DeviceControlCallback?) { this.dcBridge = cb }  // alpha2.31
    private val handler = Handler(Looper.getMainLooper())

    // alpha2.27: 能力探测委托给独立状态机
    private val probe = CapabilityProbe(
        handler,
        { connected },
        { gatt != null || useRfcomm },
        { f, c, p -> writeCommand(f, c, p) }
    )

    // alpha2.27: 包解析委托给独立处理器
    private val packetHandler = GaiaPacketHandler(
        handler,
        { callback },
        { ancCallback },
        probe,
        { readAncMap() },
        { readAncGetMap() },
        { left, right -> onBatteryParsed(left, right) },
        { dcBridge }
    )

    // BLE 扫描
    private var leScanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    @Volatile private var scanning = false
    private var gattPendingSince = 0L
    @Volatile private var leAddrVerified = false
    @Volatile private var candidates: Array<String>? = null
    @Volatile private var candidateIdx = 0
    @Volatile private var attemptCount = 0
    @Volatile private var everConnected = false
    private val scanHits = CopyOnWriteArrayList<ScanResult>()
    @Volatile private var forceDirectConnect = false
    @Volatile private var lastConnectedAddr: String? = null
    @Volatile private var transportAutoTried = false
    @Volatile private var rfcommFallbackTried = false

    private val scanTimeout = object : Runnable {
        override fun run() {
            stopScan()
            // alpha2.50: 连接超时也落 AppLog（原来只写 Logcat，真机包里等于没有）
            val m = "recover: scan timeout, fallback to original address"
            Log.w(GaiaConstants.TAG, m); AppLog.w(GaiaConstants.TAG, m)
            retryConnect()
        }
    }

    /**
     * alpha2.43: 当前 startLeScan 的超时 Runnable。
     * 旧实现把它写成匿名 lambda，stopScan() 无法取消 —— 上一轮扫描的 8s 超时会掐掉
     * 新一轮扫描（宽限快速重扫后命中率大增，这个隐患会被放大），故显式持有引用。
     */
    private var scanTimeoutRunnable: Runnable? = null

    /** alpha2.43: 首次自扫的「就绪即开扫」重试计数（替代原固定 4.3s 延迟） */
    private var bringUpTries = 0

    /**
     * alpha2.43: 应用启动后的首次 LE 自扫引导。
     * 原逻辑固定 postDelayed(4300) 等蓝牙协议栈就绪，实测大多早已就绪，纯属白等；
     * 改为「就绪即开扫」——adapter 可用且 scanner 非空就立刻扫，否则每 350ms 重试，
     * 上限 BRINGUP_MAX_TRIES 次（≈8.4s，仍覆盖原 4.3s 的保守场景）。
     */
    private val bringUpScan = object : Runnable {
        override fun run() {
            if (connected || scanning) return
            val ready = try {
                val adapter = BluetoothAdapter.getDefaultAdapter()
                adapter != null && adapter.isEnabled && adapter.bluetoothLeScanner != null
            } catch (_: Throwable) {
                false
            }
            if (ready) {
                AppLog.i(GaiaConstants.TAG,
                        "env: built-in BLE self-scan (ready after " + bringUpTries * BRINGUP_RETRY_MS + "ms)")
                startGenericScan()
                return
            }
            if (bringUpTries >= BRINGUP_MAX_TRIES) {
                AppLog.w(GaiaConstants.TAG, "bluetooth not ready after " +
                        bringUpTries * BRINGUP_RETRY_MS + "ms, defer to poll detect")
                return
            }
            bringUpTries++
            handler.postDelayed(this, BRINGUP_RETRY_MS)
        }
    }

    /** alpha2.43: 通用扫描「已命中」标记，保证宽限定时器只挂一次 */
    private var graceArmed = false

    /**
     * alpha2.43: 通用扫描宽限连接。
     * 只要扫到任意一个 Moondrop 命中，就等 GENERIC_SCAN_GRACE_MS 收集候选（可能还有
     * 已配对 / 信号更好的广播）后立即停扫开连，不再死等满 SCAN_DURATION_MS(8s)。
     */
    private val graceConnect = object : Runnable {
        override fun run() {
            synchronized(this@GaiaBleClient) {
                if (!scanning) return
                Log.d(GaiaConstants.TAG,
                        "generic scan hit, grace elapsed -> connect now (hits=" + scanHits.size + ")")
                stopScan()
                connectFromScanHits()
            }
        }
    }

    @Synchronized
    private fun armGraceConnect() {
        if (graceArmed) return
        graceArmed = true
        handler.postDelayed(graceConnect, GENERIC_SCAN_GRACE_MS)
    }

    companion object {
        /** alpha2.43: 首次自扫重试间隔 */
        private const val BRINGUP_RETRY_MS = 350L
        /** alpha2.43: 首次自扫最多重试次数（350ms × 24 ≈ 8.4s） */
        private const val BRINGUP_MAX_TRIES = 24
        /** alpha2.43: 通用扫描首个命中后的宽限窗口（收集候选用，随后立即开连） */
        private const val GENERIC_SCAN_GRACE_MS = 1200L

        @JvmStatic @Synchronized
        fun getInstance(): GaiaBleClient {
            if (instance == null) instance = GaiaBleClient()
            return instance!!
        }

        @JvmStatic fun setSimConnected(v: Boolean) { simConnected = v }
        @JvmStatic fun isSimConnected(): Boolean = simConnected

        /**
         * alpha2.44: 判断配对名是否为 LE Audio（LEA）绑定条目。
         *
         * ColorOS / OPPO 上配对表里会同时存在
         *   "Moondrop Golden Ages 2"       （BR/EDR 地址，系统 A2DP 用）
         *   "Moondrop Golden Ages 2-LEA" × N （LE Audio 绑定，地址常是历史遗留的）
         * GAIA 控制通道只在前者对应的真实 LE 链路上，LEA 条目连上去必然失败。
         */
        @JvmStatic
        fun isLeAudioBond(name: String?): Boolean {
            if (name == null) return false
            val n = name.lowercase(Locale.ROOT)
            return n.endsWith("-lea") || n.endsWith(" lea") || n.contains("-lea ")
                    || n.contains("le audio") || n.contains("leaudio")
        }

        /**
         * alpha2.46: 两个地址是否属于「同一台设备」。
         * 同一副耳机在系统里同时有 BR/EDR 与 LE 两个地址，前三段相同
         * （如 AA:BB:CC:11:22:33 与 AA:BB:CC:11:33:44）。凡是拿地址判断
         * 「是不是同一台设备」的地方都必须用它，不能比全等 —— 否则地址一变
         * 就会被当成「断开 + 新设备接入」，实测会让我方主动掐掉刚建好的 GAIA 链路。
         */
        @JvmStatic
        fun sameFamily(a: String?, b: String?): Boolean {
            if (a == null || b == null) return false
            if (a.equals(b, ignoreCase = true)) return true
            if (a.length < 12 || b.length < 12) return false
            return a.substring(0, 12).equals(b.substring(0, 12), ignoreCase = true)
        }

        /** alpha1.4: 解析设备 LE 地址 */
        @JvmStatic
        fun resolveLeAddress(adapter: BluetoothAdapter?, device: BluetoothDevice?): String? {
            try {
                if (device == null || adapter == null) return null
                if (device.type == BluetoothDevice.DEVICE_TYPE_LE) return device.address
                val name = device.name
                val lower = (name ?: "").lowercase()
                try {
                    val sb = StringBuilder("resolveLeAddress scan: dev=" + device.address +
                            " type=" + device.type + " name=" + name + " | bonded:")
                    for (d in adapter.bondedDevices) {
                        sb.append(" [").append(d.address).append(" type=").append(d.type)
                                .append(" name=").append(d.name).append("]")
                    }
                    Log.d(GaiaConstants.TAG, sb.toString())
                } catch (_: Exception) { }
                var leAudioFallback: String? = null
                for (d in adapter.bondedDevices) {
                    if (d.type != BluetoothDevice.DEVICE_TYPE_LE) continue
                    val dn = d.name ?: continue
                    if (name != null && name == dn) {
                        Log.d(GaiaConstants.TAG, "resolveLeAddress: " + device.address + " -> " + d.address)
                        return d.address
                    }
                    // alpha2.44: 模糊匹配前先排除 LE Audio 绑定 —— 否则会把 GAIA 连到 LEA 地址上，
                    // connect() 又把它当唯一候选锁死，实测空转约 18s 才靠兜底路径接上。
                    // alpha2.45: 但只做「降级」不做「丢弃」—— 实测 LEA 绑定地址有时确实是可用的
                    // GAIA 端点，若直接返回 null 会让 connect() 退化成 25s 的盲扫，比猜错更慢。
                    if (isLeAudioBond(dn)) {
                        if (leAudioFallback == null) leAudioFallback = d.address
                        Log.d(GaiaConstants.TAG, "resolveLeAddress: de-prioritise LE Audio bond " + d.address + " (" + dn + ")")
                        continue
                    }
                    if (DeviceMatcher.isMoondrop(lower) && DeviceMatcher.isMoondrop(dn)) {
                        Log.d(GaiaConstants.TAG, "resolveLeAddress: " + device.address + " -> " + d.address + " (name match)")
                        return d.address
                    }
                }
                if (leAudioFallback != null) {
                    Log.w(GaiaConstants.TAG, "resolveLeAddress: no non-LEA candidate, fall back to LE Audio bond " + leAudioFallback)
                    return leAudioFallback
                }
            } catch (e: SecurityException) {
                Log.e(GaiaConstants.TAG, "resolveLeAddress permission denied", e)
            } catch (e: Exception) {
                Log.e(GaiaConstants.TAG, "resolveLeAddress failed", e)
            }
            return null
        }

        @JvmField @Volatile var instance: GaiaBleClient? = null
        @JvmField @Volatile var cachedLeAddress: String? = null
        @JvmField @Volatile var cachedLeName: String? = null
        @JvmField @Volatile var simConnected = false

        /** alpha2.49: SP 里按「设备族」（地址前 12 位）记住的设备名，键前缀 */
        private const val DEV_NAME_PREFIX = "dev_name_"
    }

    private fun transportFor(d: BluetoothDevice): Int {
        // alpha2.40.x: dual-mode TWS (BR/EDR+LE) 在服务发现阶段易被 LE 连接挤掉(status=147)。
        // 当纯 LE 持续失败时回退 TRANSPORT_AUTO 让系统自动选择；纯 LE 机型仍优先 LE。
        return if (transportAutoTried) BluetoothDevice.TRANSPORT_AUTO else BluetoothDevice.TRANSPORT_LE
    }

    @Synchronized
    fun init(ctx: Context) {
        this.context = ctx.applicationContext
        if (!hasKnownLeAddr()) {
            // 本分支已移除 LSPosed / GMS 桥接：应用内置 BLE 自扫成为 LE 地址发现的唯一路径。
            // alpha2.43: 原逻辑固定等 4.3s「让蓝牙协议栈就绪」，实测绝大多数情况下协议栈早已可用，
            // 这段等待直接转化成首连延迟。改为 bringUpScan 就绪即开扫（未就绪每 350ms 重试，上限 ~8.4s）。
            bringUpTries = 0
            handler.removeCallbacks(bringUpScan)
            handler.post(bringUpScan)
        }
    }

    @Synchronized
    private fun hasKnownLeAddr(): Boolean {
        if (cachedLeAddress != null) return true
        val ctx = context ?: return false
        try {
            val f = File(ctx.filesDir, "gaia_le_addr.txt")
            if (f.exists() && f.length() > 10) return true
        } catch (_: Throwable) { }
        try {
            val v = ctx.getSharedPreferences("cfg", 0).getString("gaia_le_addr", null)
            if (v != null && v.length > 10) return true
        } catch (_: Throwable) { }
        return false
    }

    @Synchronized
    fun isConnected(): Boolean = simConnected || (connected && (gatt != null || useRfcomm))

    /**
     * alpha2.46: 这台设备（含 BR/EDR / LE 双地址）此刻是否已经有链路在建立或已建立。
     *
     * pollConnected 会对同一副耳机的两个地址条目各调一次 connect()。第二个地址与
     * [deviceAddress] 不相等时，connect() 会走 disconnectInternal() —— 把刚刚连上、
     * 甚至正在 service discovery 的 GATT 自己拆掉，随后对端回 status=19 / services(0)。
     * 用本方法在调用前拦掉，避免「自己拆自己」。
     *
     * 注意：链路 pending 超过各自的超时后**返回 false**，把控制权交回 connect()，
     * 让它走自己的 advanceCandidate() / 通用扫描兜底 —— 否则会卡死在坏地址上。
     */
    @Synchronized
    fun isLinkBusyFor(address: String?): Boolean {
        if (address == null) return false
        val cur = deviceAddress ?: return false
        if (!sameFamily(cur, address)) return false
        if (connected || useRfcomm) return true
        if (gatt == null) return false
        val limit = if (leAddrVerified) GaiaConstants.GATT_PENDING_TIMEOUT_MS
                    else GaiaConstants.GATT_PENDING_TIMEOUT_UNVERIFIED_MS
        return gattPendingSince <= 0 || System.currentTimeMillis() - gattPendingSince <= limit
    }

    fun setCallback(cb: Callback?) { this.callback = cb }

    @Synchronized
    fun connect(ctx: Context, address: String?): Boolean {
        if (address == null) return false
        AppLog.i(GaiaConstants.TAG, "connect() addr=" + address + " cachedLe=" + cachedLeAddress)
        simConnected = false
        if (context == null) context = ctx.applicationContext
        if (cachedLeAddress == null && context != null) {
            try {
                val fd = context!!.filesDir
                Log.d(GaiaConstants.TAG, "filesDir=" + fd.absolutePath + " exists=" + fd.exists() +
                        " list=" + fd.list().contentToString())
                val f = File(fd, "gaia_le_addr.txt")
                if (f.exists()) {
                    val b = ByteArray(f.length().toInt())
                    val input = FileInputStream(f)
                    input.read(b)
                    input.close()
                    val v = String(b, Charsets.UTF_8).trim()
                    if (v.length > 0) cachedLeAddress = v
                    Log.d(GaiaConstants.TAG, "load le addr from file: exists=" + f.exists() +
                            " len=" + b.size + " val=" + cachedLeAddress)
                } else {
                    Log.d(GaiaConstants.TAG, "load le addr file absent: " + f.absolutePath)
                }
            } catch (e: Exception) {
                Log.e(GaiaConstants.TAG, "load le addr file failed", e)
            }
            if (cachedLeAddress == null) {
                try {
                    cachedLeAddress = context!!.getSharedPreferences("cfg", 0)
                            .getString("gaia_le_addr", null)
                    if (cachedLeAddress != null) Log.d(GaiaConstants.TAG, "loaded cached LE addr: " + cachedLeAddress)
                } catch (_: Exception) { }
            }
        }
        // alpha2.42: RFCOMM/SPP 已连时直接复用，避免 detect 轮询的 connect() 断开 RFCOMM
        if (useRfcomm && connected) return true
        // alpha2.46: 这里改为按「设备族」比较。同一副耳机 BR/EDR 与 LE 两个地址轮流送进来时，
        // 按全等比较会把「同设备的另一个地址」当成新目标 -> disconnectInternal() 拆掉现存链路。
        if (connected && sameFamily(address, deviceAddress)) return true
        if (!connected && gatt != null && sameFamily(address, deviceAddress)) {
            // alpha2.44: 「猜出来的」地址（未经扫描命中验证）耐心更短 —— 它很可能根本不是
            // GAIA 端点，多等一秒都是白等。扫描命中的地址（leAddrVerified）保留原超时。
            val pendingLimit = if (leAddrVerified) GaiaConstants.GATT_PENDING_TIMEOUT_MS
                               else GaiaConstants.GATT_PENDING_TIMEOUT_UNVERIFIED_MS
            if (gattPendingSince > 0 && System.currentTimeMillis() - gattPendingSince > pendingLimit) {
                // alpha2.50: 连接挂起超时是「重连卡住」的主路径，必须落 AppLog
                val pm = "recover: gatt pending timeout on " + address + " (limit=" + pendingLimit +
                        "ms verified=" + leAddrVerified + "), advance candidate"
                Log.w(GaiaConstants.TAG, pm); AppLog.w(GaiaConstants.TAG, pm)
                attemptCount++
                val candNow = candidates
                if (candNow == null || candNow.size <= 1 || attemptCount >= candNow.size * 2) {
                    val gm = "recover: all candidates failed, start generic moondrop scan"
                    Log.w(GaiaConstants.TAG, gm); AppLog.w(GaiaConstants.TAG, gm)
                    clearCachedLe()
                    candidates = null
                    candidateIdx = 0
                    attemptCount = 0
                    handler.removeCallbacks(scanTimeout)
                    handler.postDelayed({ startGenericScan() }, 1000)
                } else {
                    advanceCandidate()
                }
            } else {
                return true
            }
        }
        // alpha2.42: 每次新连接尝试重置 RFCOMM 标志（默认兜底；detect 每5s触发一次 connect）
        rfcommFallbackTried = false
        disconnectInternal()
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return false
            var device = adapter.getRemoteDevice(address)
            val resolved = resolveLeAddress(adapter, device)
            var addr = address
            if (resolved != null) {
                // alpha2.44: 解析结果也放进候选表，而不是单点锁死。
                // 名称匹配猜出来的地址可能不是 GAIA 端点（例如命中 LEA 绑定），
                // 单点锁死时只会一直重试同一个坏地址，要等 GATT pending 超时才回退 ——
                // 实测 ColorOS 上这样要空转约 18s。有候选表就能快速 advance。
                buildCandidates(resolved.uppercase())
                val built = candidates
                if (built != null && built.isNotEmpty()) {
                    val ordered = LinkedHashSet<String>()
                    ordered.add(resolved.uppercase())
                    for (c in built) { if (c != null) ordered.add(c.uppercase()) }
                    candidates = ordered.toTypedArray()
                } else {
                    candidates = arrayOf(resolved.uppercase())
                }
                candidateIdx = 0
                device = adapter.getRemoteDevice(resolved)
                addr = resolved
                Log.d(GaiaConstants.TAG, "using resolved LE address " + addr +
                        " (candidates=" + (candidates?.size ?: 0) + ")")
            } else {
                val targetName = device?.name
                val canUseCachedLe = cachedLeAddress != null &&
                        (cachedLeName == null || cachedLeName.equals(targetName, ignoreCase = true))
                val cand2 = candidates
                if (cand2 == null || cand2.isEmpty()) {
                    buildCandidates(addr)
                    if (canUseCachedLe && candidates != null && candidates!!.isNotEmpty()) {
                        val le = cachedLeAddress!!.uppercase()
                        val first = candidates!![0]
                        if (first != null && first.equals(le, true) && !addr.equals(le, true)) {
                            addr = le
                            device = adapter.getRemoteDevice(le)
                            Log.d(GaiaConstants.TAG, "buildCandidates->le first " + addr)
                        }
                    }
                } else {
                    var start = candidateIdx
                    if (canUseCachedLe) {
                        val le = cachedLeAddress!!.uppercase()
                        val reordered = LinkedHashSet<String>()
                        reordered.add(le)
                        for (c in cand2) { if (c != null) reordered.add(c.uppercase()) }
                        candidates = reordered.toTypedArray()
                        start = 0
                    }
                    if (start >= candidates!!.size) start = 0
                    val target = candidates!![start]
                    if (target != null && !target.equals(addr, ignoreCase = true)) {
                        device = adapter.getRemoteDevice(target)
                        addr = target
                        Log.d(GaiaConstants.TAG, "using candidate[" + start + "] " + addr)
                    }
                }
            }
            deviceAddress = addr
            leAddrVerified = false
            if (cachedLeAddress == null && resolved == null && !scanning) {
                Log.d(GaiaConstants.TAG, "no LE addr known, start name scan for " + (device.name ?: address))
                handler.removeCallbacks(scanTimeout)
                startScanForLe(device)
            }
            gattPendingSince = System.currentTimeMillis()
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, transportFor(device))
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            val candIdxForLog = candidates?.indexOfFirst { it != null && it.equals(addr, ignoreCase = true) } ?: -1
            Log.d(GaiaConstants.TAG, "connectGatt(auto) " + addr + " (cand " + candIdxForLog + "/" +
                    (candidates?.size ?: 0) + ")")
            return gatt != null
        } catch (e: SecurityException) {
            Log.e(GaiaConstants.TAG, "no BLUETOOTH_CONNECT permission", e)
            AppLog.e(GaiaConstants.TAG, "connect SecurityException(no BLUETOOTH_CONNECT): " + e)
            callback?.onError("缺少蓝牙权限")
            return false
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "connect failed", e)
            return false
        }
    }

    @Synchronized
    private fun prefixMatchesBonded(address: String?): Boolean {
        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || address == null || address.length < 12) return false
            val pre = address.substring(0, 12).uppercase()
            for (d in adapter.bondedDevices) {
                val n = d.name
                if (n == null || !DeviceMatcher.isMoondrop(n)) continue
                val da = d.address
                if (da != null && da.length >= 12 &&
                        da.substring(0, 12).uppercase() == pre) return true
            }
            false
        } catch (_: Exception) { false }
    }

    @Synchronized
    private fun enumKnownDevices(): MutableList<BluetoothDevice> {
        val out = ArrayList<BluetoothDevice>()
        try {
            val mgr = context?.getSystemService(Context.BLUETOOTH_SERVICE)
            if (mgr == null) return out
            val states = intArrayOf(BluetoothProfile.STATE_CONNECTED, BluetoothProfile.STATE_CONNECTING,
                    BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_DISCONNECTING)
            val r = (mgr as BluetoothManager)
                    .getDevicesMatchingConnectionStates(BluetoothProfile.GATT, states)
            if (r is List<*>) {
                for (o in r) { if (o is BluetoothDevice) out.add(o) }
            }
            Log.d(GaiaConstants.TAG, "known devices via getDevicesMatchingConnectionStates: " + out.size)
            for (d in out) {
                try { Log.d(GaiaConstants.TAG, "  known: " + d.address + " type=" + d.type + " name=" + d.name) }
                catch (_: Exception) { }
            }
        } catch (t: Throwable) { Log.d(GaiaConstants.TAG, "known devices enum failed: " + t) }
        return out
    }

    @Synchronized
    private fun addKnownMoondropCandidates(set: LinkedHashSet<String>) {
        try {
            for (d in enumKnownDevices()) {
                val n = d.name
                if (n == null || !DeviceMatcher.isMoondrop(n)) continue
                val a = d.address
                if (a != null) set.add(a.uppercase())
            }
        } catch (_: Exception) { }
    }

    /** alpha2.28: unified BLE scan (merged startScanForLe + startGenericScan) */
    @Synchronized
    private fun startLeScan(
            matcher: (String?, String, ScanResult) -> Boolean,
            onHitImmediate: Boolean,
            timeoutMs: Long,
            onScanDone: () -> Unit
    ): Boolean {
        try {
            if (scanning) return true
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null || !adapter.isEnabled) return false
            leScanner = adapter.bluetoothLeScanner
            if (leScanner == null) return false
            val settings = ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanCallback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (!scanning || result == null || result.device == null) return
                    var n = result.scanRecord?.deviceName
                    if (n == null) n = result.device.name
                    val addr = result.device.address
                    if (matcher(n, addr, result)) {
                        if (onHitImmediate) {
                            stopScan()
                            cachedLeAddress = addr
                            try {
                                if (context != null) {
                                    context!!.getSharedPreferences("cfg", 0)
                                            .edit().putString("gaia_le_addr", addr).commit()
                                    saveLeAddrFile(addr)
                                    Log.d(GaiaConstants.TAG, "LE address cached: " + addr)
                                }
                            } catch (_: Exception) { }
                            doConnectLe(result)
                        } else {
                            scanHits.add(result)
                        }
                    }
                }
                override fun onScanFailed(errorCode: Int) {
                    Log.w(GaiaConstants.TAG, "scan failed code=" + errorCode)
                    stopScan()
                    retryConnect()
                }
            }
            scanning = true
            leScanner!!.startScan(null, settings, scanCallback)
            // alpha2.43: 显式持有超时 Runnable，stopScan() 才能取消掉，避免旧超时掐掉新一轮扫描
            val to = Runnable {
                if (!scanning) return@Runnable
                stopScan()
                onScanDone()
            }
            scanTimeoutRunnable = to
            handler.postDelayed(to, timeoutMs)
            return true
        } catch (e: SecurityException) {
            Log.e(GaiaConstants.TAG, "scan permission denied", e)
            scanning = false
            scanCallback = null
            leScanner = null
            return false
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "scan start failed", e)
            scanning = false
            scanCallback = null
            leScanner = null
            if (!onHitImmediate) retryConnect()
            return false
        }
    }

    /** Scan for LE address by target device name/prefix (connect on first hit) */
    @Synchronized
    private fun startScanForLe(target: BluetoothDevice): Boolean {
        val targetName = target.name
        val ta = target.address
        return startLeScan(
                matcher = { n, addr, _ ->
                    var match = false
                    if (n != null && targetName != null) {
                        match = n == targetName ||
                                (DeviceMatcher.isMoondrop(n) &&
                                        DeviceMatcher.isMoondrop(targetName))
                    }
                    if (!match && ta.length == 17 && addr.length == 17 &&
                            ta.substring(0, 12).equals(addr.substring(0, 12), ignoreCase = true)) {
                        match = true
                    }
                    if (match) {
                        Log.d(GaiaConstants.TAG, "scan result: " + addr + " name=" + n)
                        AppLog.d("Scan", "hit " + addr + " name=" + n + " rssi=0")
                    }
                    match
                },
                onHitImmediate = true,
                timeoutMs = 25000,
                onScanDone = { retryConnect() }
        )
    }

    /** Generic Moondrop device scan (collect all hits, pick best on timeout) */
    @Synchronized
    private fun startGenericScan() {
        scanHits.clear()
        graceArmed = false
        handler.removeCallbacks(graceConnect)
        val ok = startLeScan(
                matcher = { n, addr, result ->
                    var hit = false
                    if (!n.isNullOrEmpty() && (DeviceMatcher.isMoondrop(n) || AncProfileLib.isMoondrop(n))) {
                        hit = true
                    } else if (n.isNullOrEmpty()) {
                        if (addr.length >= 14 && prefixMatchesBonded(addr)) hit = true
                    }
                    if (hit) {
                        Log.d(GaiaConstants.TAG, "generic scan hit: " + addr + " name=" + n + " rssi=" + result.rssi)
                        // alpha2.43: 一命中就开始宽限倒计时，到点立刻开连（不必等满 8s 超时）
                        armGraceConnect()
                    }
                    hit
                },
                onHitImmediate = false,
                timeoutMs = GaiaConstants.SCAN_DURATION_MS,
                onScanDone = {
                    Log.d(GaiaConstants.TAG, "generic scan done, hits=" + scanHits.size)
                    connectFromScanHits()
                }
        )
        if (ok) Log.d(GaiaConstants.TAG, "generic moondrop scan started")
        else retryConnect()
    }

    @Synchronized
    private fun connectFromScanHits() {
        if (scanHits.isEmpty()) {
            retryConnect()
            return
        }
        val sorted = ArrayList(scanHits)
        val adapter = BluetoothAdapter.getDefaultAdapter()
        sorted.sortWith { a, b -> scoreHit(b, adapter) - scoreHit(a, adapter) }
        candidates = Array(sorted.size) { sorted[it].device.address.uppercase() }
        candidateIdx = 0
        attemptCount = 0
        doConnectLe(sorted[0])
    }

    private fun scoreHit(r: ScanResult, adapter: BluetoothAdapter?): Int {
        return try {
            var sc = 0
            if (!r.scanRecord?.deviceName.isNullOrEmpty()) sc += 50
            if (adapter != null) {
                val addr = r.device.address
                for (d in adapter.bondedDevices) {
                    if (d.address.equals(addr, ignoreCase = true)) { sc += 30; break }
                }
            }
            sc
        } catch (_: Exception) { 0 }
    }

    private fun refreshGattCache(g: BluetoothGatt) {
        try {
            g.javaClass.getMethod("refresh").invoke(g)
        } catch (_: Exception) {
            try {
                val m = g.javaClass.getDeclaredMethod("refresh")
                m.isAccessible = true
                m.invoke(g)
            } catch (_: Exception) { }
        }
    }

    @Synchronized
    private fun stopScan() {
        handler.removeCallbacks(scanTimeout)
        // alpha2.43: 同时取消本轮扫描的超时与宽限连接，防止旧回调掐掉新一轮扫描
        scanTimeoutRunnable?.let { handler.removeCallbacks(it) }
        scanTimeoutRunnable = null
        handler.removeCallbacks(graceConnect)
        graceArmed = false
        if (scanning && leScanner != null) {
            try { scanCallback?.let { leScanner!!.stopScan(it) } } catch (_: Exception) { }
        }
        scanning = false
        scanCallback = null
        leScanner = null
    }

    private fun doConnectLe(result: ScanResult) {
        try {
            if (result == null || result.device == null) return
            val device = result.device
            val leAddress = device.address
            disconnectInternal()
            leAddrVerified = true
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, transportFor(device))
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            deviceAddress = leAddress
            connected = false
            cachedLeAddress = leAddress
            cachedLeName = device.name
            try {
                context?.getSharedPreferences("cfg", 0)
                        ?.edit()?.putString("gaia_le_addr", leAddress)?.commit()
                saveLeAddrFile(leAddress)
            } catch (_: Exception) { }
            gattPendingSince = System.currentTimeMillis()
            Log.d(GaiaConstants.TAG, "connectGatt(scan-result) " + leAddress)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "doConnectLe(scan) failed", e)
        }
    }

    private fun doConnectLe(leAddress: String) {
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return
            val device = adapter.getRemoteDevice(leAddress)
            leAddrVerified = false
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            deviceAddress = leAddress
            connected = false
            cachedLeAddress = leAddress
            cachedLeName = device.name
            saveLeAddrFile(leAddress)
            candidates = arrayOf(leAddress.uppercase())
            candidateIdx = 0
            attemptCount = 0
            Log.d(GaiaConstants.TAG, "connectGatt(LE) " + leAddress)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "doConnectLe failed", e)
        }
    }

    private fun retryConnect() {
        var addr: String? = null
        if (cachedLeAddress != null) {
            val useCached = cachedLeName == null || deviceAddress == null || cachedLeName.equals(
                    deviceAddress.let { runCatching { BluetoothAdapter.getDefaultAdapter()
                            ?.getRemoteDevice(it)?.name }.getOrNull() }, ignoreCase = true)
            if (useCached) addr = cachedLeAddress
        }
        if (addr == null && candidates != null && candidates!!.isNotEmpty()) addr = candidates!![0]
        if (addr == null) addr = deviceAddress
        if (addr == null) return
        try {
            val adapter = BluetoothAdapter.getDefaultAdapter()
            if (adapter == null) return
            val device = adapter.getRemoteDevice(addr)
            if (Build.VERSION.SDK_INT >= 23) {
                gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                gatt = device.connectGatt(context, true, gattCallback)
            }
            Log.d(GaiaConstants.TAG, "connectGatt(fallback-auto) " + addr)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "retryConnect failed", e)
        }
        handler.postDelayed({
            val a = deviceAddress
            if (a == null || connected) return@postDelayed
            synchronized(this) { disconnectInternal() }
            connect(context!!, a)
        }, 15000)
    }

    @Synchronized
    private fun buildCandidates(bondedAddr: String?) {
        val set = LinkedHashSet<String>()
        if (cachedLeAddress != null) set.add(cachedLeAddress!!.uppercase())
        if (bondedAddr != null) set.add(bondedAddr.uppercase())
        for (r in scanHits) {
            if (r != null && r.device != null) set.add(r.device.address.uppercase())
        }
        addKnownMoondropCandidates(set)
        candidates = set.toTypedArray()
        if (candidateIdx >= candidates!!.size) candidateIdx = 0
        Log.d(GaiaConstants.TAG, "GAIA candidates: " + candidates!!.contentToString())
    }

    @Synchronized
    private fun advanceCandidate() {
        if (candidates == null || candidates!!.isEmpty()) { candidateIdx = 0; return }
        candidateIdx = (candidateIdx + 1) % candidates!!.size
        Log.d(GaiaConstants.TAG, "advance candidate -> " + candidates!![candidateIdx])
    }

    private fun saveLeAddrFile(addr: String?) {
        try {
            val ctx = context
            if (ctx == null || addr == null) return
            val f = File(ctx.filesDir, "gaia_le_addr.txt")
            val out = FileOutputStream(f)
            out.write((addr.trim() + "\n").toByteArray(Charsets.UTF_8))
            out.close()
            Log.d(GaiaConstants.TAG, "LE addr file saved: " + addr)
        } catch (e: Exception) {
            Log.e(GaiaConstants.TAG, "save le addr file failed", e)
        }
    }

    private fun removeLeAddrFile() {
        try { if (context == null) return; File(context!!.filesDir, "gaia_le_addr.txt").delete() }
        catch (_: Exception) { }
    }

    @Synchronized
    private fun clearCachedLe() {
        cachedLeAddress = null
        cachedLeName = null
        try {
            context?.getSharedPreferences("cfg", 0)?.edit()?.remove("gaia_le_addr")?.commit()
            removeLeAddrFile()
        } catch (_: Exception) { }
        Log.d(GaiaConstants.TAG, "LE address cache cleared")
    }

    @Synchronized
    fun forceReconnect(ctx: Context, address: String?) {
        disconnectInternal()
        deviceAddress = null
        connected = false
        connect(ctx, address)
    }

    @Synchronized
    fun disconnect() {
        val addr = deviceAddress
        disconnectInternal()
        deviceAddress = null
        connected = false
        try { DeviceControlBridge.reset() } catch (_: Exception) { }
        callback?.onDisconnected(addr ?: "")
    }

    private fun disconnectInternal() {
        gatt?.let {
            try { it.disconnect(); it.close() } catch (_: Exception) { }
        }
        gatt = null
        rfcommTransport?.disconnect()
        rfcommTransport = null
        useRfcomm = false
        cmdChar = null
        respChar = null
        dataChar = null
        srcCmdChar = null
        srcRespChar = null
        srcNotifyChar = null
        srcCapChar = null
        srcInfoChar = null
        srcClient?.clear()
        srcClient = null
        probe.reset()
    }

    // alpha2.38.9: RFCOMM/SPP fallback for Classic BT devices (e.g. Pudding MD-TWS-056)
    private fun tryRfcommFallback(device: BluetoothDevice) {
        gatt?.let { try { it.disconnect(); it.close() } catch (_: Exception) {} }
        gatt = null
        Thread {
            val transport = GaiaRfcommTransport(
                handler,
                { packet -> packetHandler.handlePacket(packet) },
                {
                    connected = false
                    useRfcomm = false
                    rfcommTransport = null
                    try { DeviceControlBridge.reset() } catch (_: Exception) {}
                    callback?.onDisconnected(deviceAddress ?: "")
                },
                { msg -> handler.post { callback?.onError(msg) } }
            )
            if (transport.connect(device)) {
                handler.post {
                    rfcommTransport = transport
                    useRfcomm = true
                    connected = true
                    connectedDeviceName = device.name ?: connectedDeviceName
                    Log.i(GaiaConstants.TAG, "RFCOMM connected: " + connectedDeviceName)
                    AppLog.i(GaiaConstants.TAG, "protocol: RFCOMM/SPP connected (" + connectedDeviceName + ")")
                    probe.reset()
                    probe.startProbes()
                    callback?.onConnected(deviceAddress ?: "")
                    handler.postDelayed({
                        if (connected) fetchBatteryLevels()
                        if (connected) {
                            try { AncBridge.fetchAncMode() } catch (_: Exception) {}
                            try { DeviceControlBridge.applyProfile(AncProfileLib.resolveDc(connectedDeviceName)); DeviceControlBridge.fetchAll() } catch (_: Exception) {}
                        }
                    }, 1200)
                    handler.postDelayed({
                        if (connected) {
                            try { DeviceControlBridge.fetchAll() } catch (_: Exception) {}
                        }
                    }, 4000)
                }
            } else {
                handler.post { callback?.onError("device unsupported (GAIA/9ECA/RFCOMM)") }
            }
        }.start()
    }

    fun fetchBatteryLevels() {
        if (simConnected) return
        val payload = byteArrayOf(GaiaConstants.BATTERY_LEFT.toByte(), GaiaConstants.BATTERY_RIGHT.toByte())
        writeCommand(GaiaConstants.FEATURE_BATTERY, GaiaConstants.CMD_GET_BATTERY_LEVELS, payload)
    }

    // alpha2.31: 扩展设备控制 API
    fun hasGainSupport(): Boolean = probe.hasFeature(GaiaCommands.F_DAC_GAIN)
    fun hasLedSupport(): Boolean = probe.hasFeature(GaiaCommands.F_LED)
    fun hasSpatialSupport(): Boolean = probe.hasFeature(GaiaCommands.F_SPATIAL_AUDIO)

    fun fetchGain() {
        if (simConnected) { dcBridge?.onGainResult(1); return }
        writeCommand(GaiaConstants.FEATURE_DAC_GAIN, GaiaConstants.CMD_DAC_GET_GAIN, ByteArray(0))
    }

    fun setGain(level: Int) {
        if (simConnected) { dcBridge?.onGainResult(level); return }
        AppLog.i(GaiaConstants.TAG, "DC SET gain=" + level + " linked=" + connected)
        writeCommand(GaiaConstants.FEATURE_DAC_GAIN, GaiaConstants.CMD_DAC_SET_GAIN, byteArrayOf(level.toByte()))
    }

    fun fetchLed() {
        if (simConnected) { dcBridge?.onLedResult(0); return }
        writeCommand(GaiaConstants.FEATURE_LED, GaiaConstants.CMD_LED_GET_STATE, ByteArray(0))
    }

    fun setLed(state: Int) {
        if (simConnected) { dcBridge?.onLedResult(state); return }
        AppLog.i(GaiaConstants.TAG, "DC SET led=" + state + " linked=" + connected)
        writeCommand(GaiaConstants.FEATURE_LED, GaiaConstants.CMD_LED_SET_STATE, byteArrayOf(state.toByte()))
    }

    fun fetchSpatial() {
        if (simConnected) { dcBridge?.onSpatialResult(0); return }
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_GET_STATE, ByteArray(0))
    }

    fun setSpatial(state: Int) {
        if (simConnected) { dcBridge?.onSpatialResult(state); return }
        // alpha2.49: 用户动作 + 当时链路状态一起落 AppLog —— 排查「调空间音频即断连」时
        // 必须能看出「点了哪个开关 / 链路当时是否健在」。
        AppLog.i(GaiaConstants.TAG, "DC SET spatial=" + state + " linked=" + connected +
                " addr=" + deviceAddress)
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_SET_STATE, byteArrayOf(state.toByte()))
    }

    fun fetchHeadTracking() {
        if (simConnected) { dcBridge?.onHeadTrackingResult(0); return }
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_GET_HEAD_TRACKING, ByteArray(0))
    }

    fun setHeadTracking(state: Int) {
        if (simConnected) { dcBridge?.onHeadTrackingResult(state); return }
        AppLog.i(GaiaConstants.TAG, "DC SET headTracking=" + state + " linked=" + connected +
                " addr=" + deviceAddress)
        writeCommand(GaiaConstants.FEATURE_SPATIAL_AUDIO, GaiaConstants.CMD_SPATIAL_SET_HEAD_TRACKING, byteArrayOf(state.toByte()))
    }

    fun fetchAncMode(cb: AncControlCallback?) {
        this.ancCallback = cb
        if (simConnected) {
            val m = AncBridge.getCurrentMode()
            cb?.onAncModeResult(if (m >= 0) m else 1)
            return
        }
        Log.d(GaiaConstants.TAG, "fetchAncMode path=" + probe.ancPath +
                " devName=" + connectedDeviceName +
                " profile=" + AncProfileLib.matchedProfileName(connectedDeviceName))
        when (probe.ancPath) {
            GaiaCommands.ANC_PATH_ANC_V2 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V2, GaiaConstants.CMD_GET_CURRENT_MODE, ByteArray(0))
            GaiaCommands.ANC_PATH_ANC_V1 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V1, GaiaConstants.CMD_ANC1_GET_ANC_STATE, ByteArray(0))
            GaiaCommands.ANC_PATH_AUDIO_CURATION ->
                writeCommand(GaiaConstants.F_AUDIO_CURATION, GaiaConstants.CMD_AC_GET_MODE, ByteArray(0))
            else -> cb?.onAncError("ANC 能力未就绪")
        }
    }

    fun ancCapabilityStatus(): Int = probe.status()

    private fun readAncMap(): IntArray {
        val sp = context?.getSharedPreferences("cfg", 0)
        // alpha2.49: 型号档案映射（忽略用户自定义）—— 它才是「用户没改过的格子」的正确回退基准。
        // 原来这里回退的是名义默认映射 DEFAULT_MAP，于是只要用户在设置页改了任意一格，
        // 其余三格就被静默改写成名义顺序 —— GA2/太空漫游2 上恰好表现为「透传/抗风互换」。
        val profileMap = AncProfileLib.resolve(connectedDeviceName, null)
        healStaleCustomAncMap(sp, profileMap)
        val custom: IntArray? = if ((sp?.getInt("anc_map_custom", 0) ?: 0) == 1) {
            val m = IntArray(4)
            for (i in 0..3) {
                val v = sp?.getInt("anc_map_" + i, profileMap[i]) ?: profileMap[i]
                m[i] = if (v in 0..5) v else profileMap[i]
            }
            m
        } else null
        val map = custom ?: profileMap
        val src = if (custom != null) "custom" else if (AncProfileLib.matchedProfileName(connectedDeviceName) != "默认") "profile" else "default"
        AppLog.d(GaiaConstants.TAG, "ancSetMap src=" + src + " map=" + map.contentToString() +
                " profile=" + AncProfileLib.matchedProfileName(connectedDeviceName))
        return if (map.any { it !in 0..5 }) AncProfileLib.DEFAULT_MAP else map
    }

    /**
     * alpha2.49 一次性修复：旧版本的自定义映射里，「用户从未输入过的格子」回退的是名义默认
     * 映射（DEFAULT_MAP）而不是型号档案，于是 GA2 上凭空出现「透传↔抗风互换」——用户在设置页
     * 只碰了两格（real 实测 anc_map_2=3 / anc_map_3=4），另外两格被隐式写成了名义顺序。
     *
     * 特征签名：重建出的自定义映射恰好 == DEFAULT_MAP，而当前型号档案 != DEFAULT_MAP。
     * 这种组合只可能是该缺陷的产物（在 GA2 上真心想要名义顺序本身就是错的），清掉交回档案。
     * 仅在设备名已知（档案可信）时执行，且只跑一次（anc_map_migrated_v3）。
     */
    private fun healStaleCustomAncMap(sp: android.content.SharedPreferences?, profileMap: IntArray) {
        if (sp == null) return
        if (connectedDeviceName.isNullOrEmpty()) return
        if (sp.getInt("anc_map_migrated_v3", 0) == 1) return
        val ed = sp.edit().putInt("anc_map_migrated_v3", 1)
        if (sp.getInt("anc_map_custom", 0) != 1) { ed.commit(); return }
        val rebuilt = IntArray(4) { sp.getInt("anc_map_" + it, AncProfileLib.DEFAULT_MAP[it]) }
        val artifact = rebuilt.contentEquals(AncProfileLib.DEFAULT_MAP) &&
                !profileMap.contentEquals(AncProfileLib.DEFAULT_MAP)
        if (artifact) {
            for (i in 0..3) ed.remove("anc_map_" + i)
            ed.remove("anc_map_custom")
            AppLog.w(GaiaConstants.TAG, "ancMap: 清除旧版部分自定义残留 " + rebuilt.contentToString() +
                    " -> 型号档案 " + profileMap.contentToString() +
                    " (profile=" + AncProfileLib.matchedProfileName(connectedDeviceName) + ")")
        }
        ed.commit()
    }

    private fun readAncGetMap(): IntArray? {
        val sp = context?.getSharedPreferences("cfg", 0)
        val customSet = (sp?.getInt("anc_map_custom", 0) ?: 0) == 1
        Log.d(GaiaConstants.TAG, "readAncGetMap devName=" + connectedDeviceName +
                " customSet=" + customSet + " ctx=" + (context != null))
        val m = AncProfileLib.resolveGetMap(connectedDeviceName, customSet)
        AppLog.d(GaiaConstants.TAG, "ancGetMap " + (m?.contentToString() ?: "null(fallback indexOf)") +
                " customSet=" + customSet)
        return m
    }

    fun getEffectiveAncMap(): IntArray = readAncMap()

    /**
     * alpha2.49: 当前连接的设备名。
     *
     * 这个名字是 **ANC 型号档案与 DC（空间音频/增益/LED）型号档案的唯一输入**：
     * 为空或不匹配 ⇒ `AncProfileLib` 静默退化成默认档案 ⇒
     *   ① ANC 设备码用默认顺序（GA2 的透传/抗风会错位）
     *   ② 主界面空间音频 / 增益控件整块消失
     *
     * 上游靠注入 GMS 的 FastPairHook 把耳机名推进应用；本分支移除 Hook 后只剩
     * `g.device.name` 一条来源，而它在部分 ROM 上对 LE 设备返回 null。
     * 所以这里做**惰性自愈**：取不到就按可信度依次兜底，解析到就缓存下来。
     */
    fun getConnectedDeviceName(): String? {
        val cur = connectedDeviceName
        if (!cur.isNullOrEmpty()) return cur
        val fixed = resolveConnectedName()
        if (!fixed.isNullOrEmpty()) {
            connectedDeviceName = fixed
            rememberDeviceName(fixed)
            val msg = "connected name repaired -> " + fixed + " (addr=" + deviceAddress + ")"
            Log.i(GaiaConstants.TAG, msg)
            AppLog.i(GaiaConstants.TAG, msg)
        }
        return connectedDeviceName
    }

    /**
     * alpha2.49: 尽力解析当前连接的设备名，按可信度依次尝试。
     *
     * 全程用 [sameFamily] 而非完整地址比较 —— 同一副耳机在系统里同时存在 BR/EDR 与 LE
     * 两个地址（前三段相同），比对全等会漏掉另一条地址上的信息。
     */
    @Synchronized
    private fun resolveConnectedName(): String? {
        val addr = deviceAddress

        // 1) 系统的设备名（配对表 / 缓存），失败时 getRemoteDevice 会抛异常
        try {
            if (!addr.isNullOrEmpty()) {
                val n = BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(addr)?.name
                if (!n.isNullOrEmpty()) return n
            }
        } catch (_: Throwable) { }

        // 2) 扫描缓存（按设备族匹配）
        for (hit in scanHits) {
            if (addr.isNullOrEmpty() || sameFamily(hit.device.address, addr)) {
                val n = hit.scanRecord?.deviceName
                        ?: runCatching { hit.device.name }.getOrNull()
                if (!n.isNullOrEmpty()) return n
            }
        }

        // 3) LE 缓存名
        cachedLeName?.let { if (it.isNotEmpty()) return it }

        // 4) 广播记录：HeadsetDetectService 从系统 ACL_CONNECTED 广播里记下的名字
        try {
            val bn = HeadsetDetectService.sLastConnectedName
            if (!bn.isNullOrEmpty() && sameFamily(HeadsetDetectService.sLastConnectedAddr, addr)) {
                return bn
            }
        } catch (_: Throwable) { }

        // 5) 上次连接时按设备族记住的名字
        rememberedDeviceName()?.let { if (it.isNotEmpty()) return it }

        return null
    }

    /** alpha2.49: 把解析到的设备名按「设备族」写进 SP，供下次连接兜底。 */
    private fun rememberDeviceName(name: String?) {
        val n = name?.trim()
        if (n.isNullOrEmpty()) return
        val addr = deviceAddress
        if (addr == null || addr.length < 12) return
        try {
            context?.getSharedPreferences("cfg", 0)?.edit()
                    ?.putString(DEV_NAME_PREFIX + addr.substring(0, 12).uppercase(), n)
                    ?.apply()
        } catch (_: Throwable) { }
    }

    /** alpha2.49: 读取按设备族记住的设备名。 */
    private fun rememberedDeviceName(): String? {
        val addr = deviceAddress
        if (addr == null || addr.length < 12) return null
        return try {
            context?.getSharedPreferences("cfg", 0)
                    ?.getString(DEV_NAME_PREFIX + addr.substring(0, 12).uppercase(), null)
        } catch (_: Throwable) { null }
    }

    fun getContext(): android.content.Context? = context

    fun setAncMode(mode: Int, cb: AncControlCallback?) {
        this.ancCallback = cb
        if (simConnected) { cb?.onAncModeResult(mode); return }
        val path = probe.ancPath
        val dev = GaiaCommands.ancDevFromUi(path, mode, readAncMap())
        if (dev < 0) {
            val reason = if (path == GaiaCommands.ANC_PATH_UNKNOWN)
                "ANC 能力尚未就绪或无 ANC 能力" else "该设备不支持此模式"
            Log.w(GaiaConstants.TAG, "setAncMode: mode " + mode + " not allowed on path " + path)
            cb?.onAncError(reason)
            return
        }
        Log.d(GaiaConstants.TAG, "setAncMode ui=" + mode + " path=" + path + " dev=" + dev)
        // alpha2.49: 落 AppLog —— 「哪个按钮发了哪个设备码」是排查模式错位的决定性证据。
        // 设备名解析失败时会静默回退默认映射，只有这一行能看出来。
        // UI 下标语义：0=关闭 1=降噪 2=透传 3=抗风。
        AppLog.i(GaiaConstants.TAG, "anc SET ui=" + mode + " -> dev=" + dev +
                " path=" + path +
                " map=" + readAncMap().contentToString() +
                " profile=" + AncProfileLib.matchedProfileName(connectedDeviceName) +
                " devName=" + connectedDeviceName)
        when (path) {
            GaiaCommands.ANC_PATH_ANC_V2 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V2, GaiaConstants.CMD_SET_CURRENT_MODE, byteArrayOf(dev.toByte()))
            GaiaCommands.ANC_PATH_ANC_V1 ->
                writeCommand(GaiaConstants.FEATURE_ANC_V1, GaiaConstants.CMD_ANC1_SET_ANC_STATE, byteArrayOf(dev.toByte()))
            GaiaCommands.ANC_PATH_AUDIO_CURATION ->
                writeCommand(GaiaConstants.F_AUDIO_CURATION, GaiaConstants.CMD_AC_SET_MODE, byteArrayOf(dev.toByte()))
            else -> Log.w(GaiaConstants.TAG, "setAncMode: no write, path=" + path)
        }
    }

    /** alpha2.28: writeCommand delegates to sendGaia (single write path) */
    @Synchronized
    private fun writeCommand(feature: Int, command: Int, payload: ByteArray) {
        // alpha2.50: 相同 (feature, cmd, payload) 的请求在 1s 内只发一次。
        // 实测连接刚建立时 3.5s 内发了 6 次 ANC 查询 + 5 次电量查询（多个调用方叠加），
        // 全是重复请求 —— 在本来就脆弱的固件上纯属增加下行压力，也把日志刷满。
        // 只按「完全相同」去重：SET 与紧随其后的 GET 是不同 cmd，不会互相抑制；
        // 载荷不同的 SET（如 spatial 0/1）也不会被吃掉。
        val key = Integer.toHexString(feature) + ":" + Integer.toHexString(command) + ":" +
                payload.contentToString()
        val nowMs = System.currentTimeMillis()
        val prevAt = lastTxAtByKey[key]
        if (prevAt != null && nowMs - prevAt < DUP_TX_WINDOW_MS) {
            Log.d(GaiaConstants.TAG, "TX suppressed (dup " + (nowMs - prevAt) + "ms) " + key)
            return
        }
        lastTxAtByKey[key] = nowMs
        if (lastTxAtByKey.size > 64) lastTxAtByKey.clear()   // 防无界增长（键总数本来就很少）
        val packet = GaiaCommands.v3Packet(feature, command, payload)
        val msg = "TX feature=0x" + Integer.toHexString(feature) +
                " cmd=0x" + Integer.toHexString(command) + " " + payload.contentToString()
        Log.d(GaiaConstants.TAG, msg)
        // alpha2.49: 下行写入必须落 AppLog —— 真机包里 AppLog 才是唯一可靠来源。
        // 此前所有 DC/空间音频写入都只进 Logcat（tail 1000 很容易翻不到），
        // 导致「调空间音频时偶发断连」无法与具体写了什么、写了多少对齐时间线。
        AppLog.d(GaiaConstants.TAG, msg)
        sendGaia(packet)
    }

    @Synchronized
    fun sendGaia(packet: ByteArray) {
        if (useRfcomm) {
            rfcommTransport?.send(packet)
            return
        }
        val g = gatt; val ch = cmdChar
        if (g == null || ch == null) { callback?.onError("GAIA 未连接"); return }
        gaiaWriteQueue.add(packet)
        if (!isGaiaWriting) {
            isGaiaWriting = true
            drainGaiaQueue()
        }
    }

    private fun drainGaiaQueue() {
        val packet = synchronized(this) { gaiaWriteQueue.poll() } ?: run {
            isGaiaWriting = false
            return
        }
        val g = gatt; val ch = cmdChar
        if (g == null || ch == null) {
            synchronized(this) { gaiaWriteQueue.clear() }
            isGaiaWriting = false
            return
        }
        try {
            ch.value = packet
            ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            g.writeCharacteristic(ch)
            Log.d(GaiaConstants.TAG, "TX gaia " + packet.contentToString())
        } catch (e: SecurityException) { Log.e(GaiaConstants.TAG, "gaia write denied", e)
        } catch (e: Exception) { Log.e(GaiaConstants.TAG, "gaia write failed", e) }
        handler.postDelayed({ drainGaiaQueue() }, gaiaWriteDelayMs)
    }

    fun getSrcClient(): BleSourceSwitchClient? = srcClient
    fun hasSrcService(): Boolean = srcClient != null && srcClient!!.isPresent()

    fun activeProtocol(): String {
        if (useRfcomm) return "RFCOMM"
        val gaia = cmdChar != null
        val src = srcClient != null && srcClient!!.isPresent()
        return when {
            gaia && src -> "GAIA+9ECA"
            src -> "9ECA"
            gaia -> "GAIA"
            else -> "NONE"
        }
    }

    @Synchronized
    fun sendSrc(frame: ByteArray) {
        val g = gatt; val ch = srcCmdChar
        if (g == null || ch == null) { callback?.onError("设备不支持 BleSourceSwitch 服务"); return }
        try {
            ch.value = frame
            ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            g.writeCharacteristic(ch)
            Log.d(GaiaConstants.TAG, "TX src " + frame.contentToString())
            AppLog.d(GaiaConstants.TAG, "SRC TX " + AppLog.hex(frame))
        } catch (e: SecurityException) { Log.e(GaiaConstants.TAG, "src write denied", e)
        } catch (e: Exception) { Log.e(GaiaConstants.TAG, "src write failed", e) }
    }

    /** alpha2.27: broadcast battery update to GMS process */
    private fun onBatteryParsed(left: Int, right: Int) {
        // 本分支已移除 LSPosed / GMS 弹窗形态：原先这里是把电量广播给 GMS 进程刷新弹窗，
        // 现在唯一需要同步的外部展示面是常驻通知，交给 NotifCenter 重绘即可。
        NotifCenter.refresh(context)
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.d(GaiaConstants.TAG, "gatt connected, discovering services")
                connectedDeviceName = g.device?.name
                if (connectedDeviceName.isNullOrEmpty()) {
                    // alpha2.49: 按【设备族】匹配，不能比完整地址。
                    // 扫描命中的是 LE 地址，而这里连上的可能是 BR/EDR 地址（同一副耳机两个
                    // 地址，前三段相同）—— 原来比全等 ⇒ 几乎必然查不中 ⇒ 设备名落空 ⇒
                    // ANC 型号档案与 DC 控件（空间音频/增益）一起静默失效。
                    connectedDeviceName = scanHits.firstOrNull {
                        sameFamily(it.device.address, g.device?.address ?: deviceAddress)
                    }?.scanRecord?.deviceName
                }
                // alpha2.29: fallback to scan-cached name (direct reconnect may have null g.device.name)
                if (connectedDeviceName.isNullOrEmpty()) {
                    connectedDeviceName = cachedLeName
                }
                // alpha2.49: 最后一层兜底（系统名 / 广播记录 / 上次记住的名字）
                if (connectedDeviceName.isNullOrEmpty()) {
                    connectedDeviceName = resolveConnectedName()
                }
                // 解析成功就按设备族记下来，下次同名耳机连接可直接复用
                rememberDeviceName(connectedDeviceName)
                val nameLog = "connected name=" + connectedDeviceName +
                        " addr=" + deviceAddress +
                        " ancProfile=" + AncProfileLib.matchedProfileName(connectedDeviceName) +
                        " dcProfile=" + AncProfileLib.resolveDc(connectedDeviceName).nameKey
                Log.d(GaiaConstants.TAG, nameLog)
                AppLog.i(GaiaConstants.TAG, nameLog)
                refreshGattCache(g)
                AppLog.i(GaiaConstants.TAG, "GATT connected " + deviceAddress + " -> discovering services")
                gattPendingSince = 0
                linkedSince = System.currentTimeMillis()
                if (deviceAddress != null) lastConnectedAddr = deviceAddress
                if (leAddrVerified) deviceAddress?.let {
                    saveLeAddrFile(it)
                    try {
                        context?.getSharedPreferences("cfg", 0)
                                ?.edit()?.putString("gaia_le_addr", it)?.commit()
                    } catch (_: Exception) { }
                }
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val upMs = if (linkedSince > 0) System.currentTimeMillis() - linkedSince else -1L
                linkedSince = 0L
                Log.d(GaiaConstants.TAG, "gatt disconnected status=" + status)
                // alpha2.49: 带上「存活时长 + 断开码」。status=8 是 GATT 连接超时（链路层没等到对端响应，
                // 进程被 ROM 冻结期间最典型），status=19 是远端主动断开 —— 两者含义完全不同，
                // 此前日志里只有一行 status，无法区分「刚连上就被自己拆了」还是「跑了几分钟才掉」。
                AppLog.w(GaiaConstants.TAG, "GATT disconnected status=" + status + " addr=" + deviceAddress +
                        " upForMs=" + upMs)
                connected = false
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    attemptCount++
                    val dmsg = "unexpected disconnect, attemptCount=" + attemptCount +
                            " candidates=" + (candidates?.size ?: 0) + " idx=" + candidateIdx
                    Log.d(GaiaConstants.TAG, dmsg)
                    AppLog.w(GaiaConstants.TAG, dmsg)
                    if (candidates != null && candidateIdx < candidates!!.size - 1) {
                        advanceCandidate()
                        val target = candidates!![candidateIdx]
                        // alpha2.50: 恢复链路的每一步都必须落 AppLog —— 真机包里 logcat 不含本应用 TAG，
                        // 只写 Logcat 等于什么都没记。上次 status=8 断开后 18s 重连失败的过程就是这样丢掉的。
                        val m = "recover: try next candidate " + target +
                                " (idx=" + candidateIdx + "/" + (candidates!!.size - 1) + ")"
                        Log.d(GaiaConstants.TAG, m); AppLog.w(GaiaConstants.TAG, m)
                        connect(context!!, target)
                    } else if (attemptCount >= 2 && candidates != null) {
                        val m = "recover: all candidates failed, start generic moondrop scan"
                        Log.w(GaiaConstants.TAG, m); AppLog.w(GaiaConstants.TAG, m)
                        clearCachedLe()
                        candidates = null
                        candidateIdx = 0
                        attemptCount = 0
                        handler.removeCallbacks(scanTimeout)
                        handler.postDelayed({ startGenericScan() }, 500)
                    } else {
                        // alpha2.40.x: 单候选或无候选时，服务发现阶段断连(如 status=147) 不能静默卡住。
                        // 记录地址并延迟重连同一地址；首次失败后回退 TRANSPORT_AUTO（dual-mode TWS 更稳）。
                        val retryAddr = lastConnectedAddr ?: deviceAddress
                        if (retryAddr != null) {
                            if (!transportAutoTried) {
                                // alpha2.40.x: 首次失败 -> 回退 TRANSPORT_AUTO（dual-mode TWS 更稳）
                                val m = "recover: solo/single-candidate disconnect(status=" + status +
                                        "), retry same addr=" + retryAddr + " -> TRANSPORT_AUTO"
                                Log.w(GaiaConstants.TAG, m); AppLog.w(GaiaConstants.TAG, m)
                                transportAutoTried = true
                                handler.removeCallbacks(scanTimeout)
                                handler.postDelayed({
                                    if (!connected) connect(context!!, retryAddr)
                                }, 900)
                            } else if (!rfcommFallbackTried) {
                                // alpha2.42: LE + TRANSPORT_AUTO 仍失败 -> 主动尝试 RFCOMM/SPP 兜底（默认，所有设备）
                                rfcommFallbackTried = true
                                Log.w(GaiaConstants.TAG, "LE/AUTO still failing(status=" + status +
                                        "), try RFCOMM/SPP fallback (default) " + retryAddr)
                                AppLog.w(GaiaConstants.TAG, "protocol: LE/TRANSPORT_AUTO failed, trying RFCOMM/SPP fallback (default)")
                                try {
                                    val remote = BluetoothAdapter.getDefaultAdapter()?.getRemoteDevice(retryAddr)
                                    if (remote != null) {
                                        tryRfcommFallback(remote)
                                    } else {
                                        handler.removeCallbacks(scanTimeout)
                                        handler.postDelayed({ if (!connected) connect(context!!, retryAddr) }, 900)
                                    }
                                } catch (e: Exception) {
                                    Log.e(GaiaConstants.TAG, "RFCOMM fallback fail: " + e)
                                    handler.removeCallbacks(scanTimeout)
                                    handler.postDelayed({ if (!connected) connect(context!!, retryAddr) }, 900)
                                }
                            } else {
                                // alpha2.42: RFCOMM 已试过仍失败 -> 本连接会话不再重试，等 detect 下轮 re-scan
                                // alpha2.50: 必须落 AppLog，否则「什么都不再做」这段是黑盒（上次就是这样丢了 18s）
                                val m = "recover: LE/AUTO + RFCOMM 均已失败，本会话不再重试，等待 detect 下一轮扫描"
                                Log.d(GaiaConstants.TAG, m); AppLog.w(GaiaConstants.TAG, m)
                            }
                        }
                    }
                }
                try { context?.let { HeadsetGate.clearConnectedMac(it) } }
                catch (e: Exception) { Log.d(GaiaConstants.TAG, "clearConnectedMac fail: " + e) }
                callback?.onDisconnected(deviceAddress ?: "")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(GaiaConstants.TAG, "service discovery failed status=" + status)
                callback?.onError("GAIA 服务发现失败")
                return
            }
            try {
                AppLog.i(GaiaConstants.TAG, "GATT services(" + (g.services?.size ?: 0) + "): " +
                        (g.services?.joinToString(" ") { it.uuid.toString() } ?: "?"))
                val service = g.getService(GaiaConstants.UUID_SERVICE)
                val hasGaia = service != null
                if (hasGaia) {
                    AppLog.i(GaiaConstants.TAG, "protocol: GAIA service present (QCC 系)")
                    transportAutoTried = false
                    if (deviceAddress != null) lastConnectedAddr = deviceAddress
                    cmdChar = service.getCharacteristic(GaiaConstants.UUID_COMMAND)
                    respChar = service.getCharacteristic(GaiaConstants.UUID_RESPONSE)
                    dataChar = service.getCharacteristic(GaiaConstants.UUID_DATA)
                    if (cmdChar == null) {
                        Log.w(GaiaConstants.TAG, "GAIA service 存在但缺 command 特征")
                    } else {
                        enableNotification(respChar)
                        enableNotification(dataChar)
                    }
                } else {
                    Log.d(GaiaConstants.TAG, "GAIA service not present（疑为蓝讯 9ECA 设备）")
                }
                var hasSrc9 = false
                try {
                    val srcSvc = g.getService(UUID.fromString(GaiaCommands.SRC_SERVICE))
                    if (srcSvc != null) {
                        srcCmdChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_COMMAND))
                        srcRespChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_RESPONSE))
                        srcNotifyChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_NOTIFICATION))
                        srcCapChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_CAPABILITY))
                        srcInfoChar = srcSvc.getCharacteristic(UUID.fromString(GaiaCommands.SRC_FW_INFO))
                        srcClient = BleSourceSwitchClient(handler, null)
                        srcClient?.bind(g, srcCmdChar, srcRespChar, srcNotifyChar, srcCapChar, srcInfoChar)
                        enableNotification(srcRespChar)
                        enableNotification(srcNotifyChar)
                        hasSrc9 = true
                        transportAutoTried = false
                        if (deviceAddress != null) lastConnectedAddr = deviceAddress
                        Log.d(GaiaConstants.TAG, "BleSourceSwitch(9ECA) service ready, srcClient bound")
                        AppLog.i(GaiaConstants.TAG, "protocol: 9ECA(9ECA0000) service present (蓝讯系) -> srcClient bound")
                        try { if (srcCapChar != null) g.readCharacteristic(srcCapChar) } catch (_: Exception) { }
                        try { if (srcInfoChar != null) g.readCharacteristic(srcInfoChar) } catch (_: Exception) { }
                    } else {
                        Log.d(GaiaConstants.TAG, "BleSourceSwitch service not present on this device")
                    }
                } catch (e: Exception) { Log.e(GaiaConstants.TAG, "src service lookup failed", e) }
                if (!hasGaia && !hasSrc9) {
                    Log.d(GaiaConstants.TAG, "no GATT services found, trying RFCOMM/SPP fallback")
                    AppLog.i(GaiaConstants.TAG, "protocol: no GATT services, trying RFCOMM/SPP fallback")
                    tryRfcommFallback(g.device)
                    return
                }
                connected = true
                probe.reset()
                val okAddr = deviceAddress
                if (okAddr != null) {
                    everConnected = true
                    if (leAddrVerified) {
                        cachedLeAddress = okAddr
                        try {
                            context?.getSharedPreferences("cfg", 0)
                                    ?.edit()?.putString("gaia_le_addr", okAddr)?.commit()
                        } catch (_: Exception) { }
                    }
                    cachedLeName = runCatching { g.getDevice()?.name }.getOrNull()
                    candidates = arrayOf(okAddr.uppercase())
                    candidateIdx = 0
                    attemptCount = 0
                    Log.d(GaiaConstants.TAG, "GAIA locked to " + okAddr)
                }
                Log.d(GaiaConstants.TAG, "GAIA ready")
                // alpha2.27: 能力探测委托给 CapabilityProbe
                probe.startProbes()
                callback?.onConnected(okAddr ?: "")
                // alpha2.26: 延迟发电池查询（等 descriptor 写完成）
                handler.postDelayed({
                    if (connected && gatt != null) fetchBatteryLevels()
                    if (connected && gatt != null) {
                        try { AncBridge.fetchAncMode() } catch (_: Exception) { }
                        try { setDcBridge(DeviceControlBridge); DeviceControlBridge.applyProfile(AncProfileLib.resolveDc(connectedDeviceName)); DeviceControlBridge.fetchAll() } catch (_: Exception) { }
                    }
                }, 1200)
                // alpha2.36: probe may take up to 3.5s; re-fetch DC state after probe completes
                handler.postDelayed({
                    if (connected && gatt != null) {
                        try { DeviceControlBridge.fetchAll() } catch (_: Exception) { }
                    }
                }, 4000)
            } catch (e: Exception) {
                Log.e(GaiaConstants.TAG, "onServicesDiscovered error", e)
            }
        }

        private fun enableNotification(ch: BluetoothGattCharacteristic?) {
            if (ch == null) return
            try {
                gatt?.setCharacteristicNotification(ch, true)
                val d = ch.getDescriptor(GaiaConstants.UUID_CCCD)
                if (d != null) {
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    gatt?.writeDescriptor(d)
                }
            } catch (e: SecurityException) { Log.e(GaiaConstants.TAG, "notify enable denied", e) }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val value = ch.value
            if (value == null || value.size < 2) return
            if (ch === srcRespChar || ch === srcNotifyChar) {
                val sc = srcClient
                if (sc != null) sc.onCharacteristicChanged(ch, value) else packetHandler.handleSrcPacket(value)
            } else if (ch === srcCapChar || ch === srcInfoChar) {
                srcClient?.onCharacteristicRead(ch, BluetoothGatt.GATT_SUCCESS, value)
            } else {
                packetHandler.handlePacket(value)
            }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val value = ch.value ?: return
            if (srcClient != null && (ch === srcCapChar || ch === srcInfoChar || ch === srcRespChar)) {
                srcClient?.onCharacteristicRead(ch, status, value)
                return
            }
            if (value.size >= 4) packetHandler.handlePacket(value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            Log.d(GaiaConstants.TAG, "char write status=" + status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            Log.d(GaiaConstants.TAG, "descriptor write status=" + status)
        }
    }
}
