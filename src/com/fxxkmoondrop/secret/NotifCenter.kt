/*
 * Mooncontroller — Moondrop 耳机助手（FxxkMoondrop 二次开发版）
 * Copyright (C) 2026 YOUR_NAME
 * SPDX-License-Identifier: GPL-3.0-or-later
 *
 * 本文件由 Mooncontroller 分叉新增，上游：bqj6666/FxxkMoondrop（GPL-3.0）。
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A
 * PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with
 * this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.fxxkmoondrop.secret

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * 常驻通知控制中心（纯 App 侧实现，不依赖 LSPosed / GMS 注入）。
 *
 * 两种形态共用同一个通知 ID 与渠道：
 *   1. **连接态**：显示设备名 + 电量明细 + 降噪模式快捷按钮，点通知本体打开 App。
 *   2. **空闲态**（可选，由「保活」开关控制）：只显示「监听中」，用于把服务顶成前台服务防杀。
 *
 * 显示哪些类别，完全由 [NotifConfig] 决定（在 NotifSettingsActivity 里编辑），
 * 本文件只负责「按配置把类别画出来」，不自己决定该显示什么。
 *
 * 设计要点：
 *   1. **单一出口**：[refresh] 是唯一的刷新入口，调用方只管喊刷新，不各自拼装通知。
 *   2. **内容指纹去重**：状态 + 配置 + 语言合成的指纹不变就不重发，防止轮询时通知闪烁。
 *   3. **随时可退**：未连接且未开保活时静默 [hide]，不残留幽灵通知。
 */
object NotifCenter {

    private const val TAG = "NotifCenter"

    /** 通知渠道；IMPORTANCE_LOW 保证常驻但不响铃不弹横幅 */
    const val CHANNEL_ID = "moondrop_ctrl"

    /** 通知 ID（0x4D44 = "MD"） */
    const val NOTIF_ID = 0x4D44

    /** 通知按钮点击广播：由 NotifActionReceiver 接收 */
    const val ACTION_SET_ANC = "com.fxxkmoondrop.secret.NOTIF_SET_ANC"
    const val ACTION_SET_SPATIAL = "com.fxxkmoondrop.secret.NOTIF_SET_SPATIAL"
    const val ACTION_SET_TRACK = "com.fxxkmoondrop.secret.NOTIF_SET_TRACK"
    const val ACTION_STOP = "com.fxxkmoondrop.secret.NOTIF_STOP"
    const val EXTRA_MODE = "mode"
    const val EXTRA_STATE = "state"
    const val EXTRA_TRACK = "track"

    /** 4 档模式对应的图标（顺序与 AncProfileLib.modeNames 一致：关闭/降噪/透传/抗风） */
    @JvmField
    val MODE_ICONS = intArrayOf(
        R.drawable.ic_volume_off,
        R.drawable.ic_headphones,
        R.drawable.ic_hearing,
        R.drawable.ic_ac_unit
    )

    /** 上次渲染的内容指纹（状态 + 配置 + 语言）：不变就不重发 */
    @Volatile
    private var lastKey: String? = null

    /** 通知当前是否已挂出 */
    @Volatile
    private var posted = false

    // ------------------------------------------------------------------
    // 对外 API
    // ------------------------------------------------------------------

    /**
     * 按当前真实状态 + 用户配置刷新常驻通知。这是唯一的刷新入口。
     *
     * 调用时机：GAIA 连接 / 断开、电量回包、ANC 模式变化、服务轮询、通知设置页改完配置。
     * 未连接且未开启「无连接时也常驻」时自动收起通知。
     */
    @JvmStatic
    fun refresh(ctx: Context?) {
        val app = ctx?.applicationContext ?: return
        try {
            val r = render(app)
            if (r == null) {
                hide(app)
                return
            }
            if (r.key == lastKey && posted) return
            val nm = NotificationManagerCompat.from(app)
            if (!nm.areNotificationsEnabled()) {
                Log.w(TAG, "通知权限未开启，跳过（可到「检查权限」页开启通知）")
                lastKey = null
                posted = false
                return
            }
            nm.notify(NOTIF_ID, r.notification)
            posted = true
            lastKey = r.key
        } catch (t: Throwable) {
            Log.w(TAG, "refresh fail: $t")
        }
    }

    /**
     * 把服务顶成前台服务（Android 8+ 后台服务保活的关键）。
     * 内容为空（未连接且未开保活）时返回 false，调用方应保持普通后台服务。
     */
    @JvmStatic
    fun promoteForeground(svc: Service): Boolean {
        return try {
            ensureChannel(svc)
            // render() 为 null 只可能发生在「未连接且未开保活」，那种情况本来也不该走前台；
            // 但既然调用方要求前台，就兜底造一条最小内容，避免 startForegroundService 的 5 秒超时崩溃。
            val r = render(svc) ?: run {
                val cfg = NotifConfig.load(svc)
                Lang.refresh(svc)
                Rendered("fg-idle", build(svc, cfg, false, null, -1, -1, -1, -1, false,
                        false, false, -1))
            }
            svc.startForeground(NOTIF_ID, r.notification)
            posted = true
            lastKey = r.key
            Log.i(TAG, "service promoted to foreground")
            true
        } catch (t: Throwable) {
            // Android 12+ 后台启动前台服务受限时会抛 ForegroundServiceStartNotAllowedException
            Log.w(TAG, "promoteForeground fail: $t")
            false
        }
    }

    /** 退出前台（断开且未开保活时调用），同时移除通知 */
    @JvmStatic
    fun demoteForeground(svc: Service) {
        try {
            svc.stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            Log.w(TAG, "stopForeground fail: $t")
        }
        posted = false
        lastKey = null
    }

    /** 收起通知（断开 / 服务销毁时调用） */
    @JvmStatic
    fun hide(ctx: Context?) {
        val app = ctx?.applicationContext ?: return
        if (!posted && lastKey == null) return
        try {
            NotificationManagerCompat.from(app).cancel(NOTIF_ID)
        } catch (t: Throwable) {
            Log.w(TAG, "cancel fail: $t")
        }
        posted = false
        lastKey = null
    }

    /** 通知是否已挂出（供设置页 / 调试判断） */
    @JvmStatic
    fun isPosted(): Boolean = posted

    /** 配置改动后强制重绘（编辑页保存时调用；清指纹绕过去重） */
    @JvmStatic
    fun invalidate(ctx: Context?) {
        lastKey = null
        refresh(ctx)
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    private class Rendered(val key: String, val notification: Notification)

    /**
     * 采集状态 + 配置，产出「指纹 + 通知」。返回 null 表示当前不该有通知。
     * 所有读取都在这里做一次，避免 refresh 与 promoteForeground 两条路径不一致。
     */
    private fun render(ctx: Context): Rendered? {
        val cfg = NotifConfig.load(ctx)
        Lang.refresh(ctx)

        val gaia = try {
            GaiaBleClient.getInstance()
        } catch (_: Throwable) {
            null
        }
        val connected = gaia?.isConnected() == true
        if (!connected && !cfg.fgIdle) return null

        // 模拟连接态（设置页的「模拟连接」按钮）也视为可展示，且当作 ANC 可用，
        // 这样用户可以立刻预览自己的通知显示配置。
        val sim = try {
            GaiaBleClient.isSimConnected()
        } catch (_: Throwable) {
            false
        }

        val name = if (connected) {
            gaia?.getConnectedDeviceName()?.takeIf { it.isNotBlank() } ?: "Moondrop"
        } else null
        val addr = gaia?.deviceAddress
        val left = if (connected) BatteryStore.getGaiaLeft(addr) else -1
        val right = if (connected) BatteryStore.getGaiaRight(addr) else -1
        val case = if (connected) BatteryStore.getGaiaCase(addr) else -1
        val ancMode = if (connected) AncBridge.getCurrentMode() else -1
        val ancReady = connected && (gaia?.ancCapabilityStatus() == 1 || sim) // 1=有 ANC；0=探测中 2=无 ANC

        // 空间音频：只有能力探测确认支持才显示整块控件（模拟态放开，便于预览配置）
        val spatialSupported = connected && (gaia?.hasSpatialSupport() == true || sim)
        val spatialOn = spatialSupported && DeviceControlBridge.isSpatialOn()
        val trackMode = if (spatialOn) DeviceControlBridge.spatialUiMode() else -1

        val key = cfg.fingerprint() + "|" + connected + "|" + name + "|" + left + "|" +
                right + "|" + case + "|" + ancMode + "|" + ancReady + "|" +
                spatialSupported + "|" + spatialOn + "|" + trackMode + "|" + Lang.isZh(ctx)
        return Rendered(key, build(ctx, cfg, connected, name, left, right, case, ancMode, ancReady,
                spatialSupported, spatialOn, trackMode))
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        try {
            val ch = NotificationChannel(
                CHANNEL_ID,
                Lang.t(ctx, "耳机控制", "Headset controls"),
                NotificationManager.IMPORTANCE_LOW
            )
            ch.description = Lang.t(
                ctx,
                "常驻显示耳机电量与降噪模式快捷切换",
                "Shows earbud battery and ANC quick switch"
            )
            ch.setShowBadge(false)
            ch.enableVibration(false)
            ch.enableLights(false)
            ch.setSound(null, null)
            nm.createNotificationChannel(ch)
        } catch (t: Throwable) {
            Log.w(TAG, "createChannel fail: $t")
        }
    }

    /** 电量文案：按配置逐个拼接「左耳 92% · 右耳 88% · 盒 70%」；未连接时给等待提示 */
    private fun batteryLine(
        ctx: Context,
        cfg: NotifConfig.Snapshot,
        connected: Boolean,
        left: Int,
        right: Int,
        case: Int,
        ancReady: Boolean
    ): String? {
        if (!connected) return Lang.t(ctx, "等待耳机连接…", "Waiting for earbuds…")
        if (!cfg.showBattery) return null
        val parts = ArrayList<String>(3)
        if (cfg.batLeft) parts.add(Lang.t(ctx, "左耳 ", "L ") + pct(left))
        if (cfg.batRight) parts.add(Lang.t(ctx, "右耳 ", "R ") + pct(right))
        if (cfg.batCase) parts.add(Lang.t(ctx, "盒 ", "Case ") + pct(case))
        if (parts.isEmpty()) return null
        var line = parts.joinToString("　·　")
        if (!ancReady) line += "　·　" + Lang.t(ctx, "降噪不可用", "ANC n/a")
        return line
    }

    private fun pct(v: Int): String = if (v >= 0) "$v%" else "--"

    private fun build(
        ctx: Context,
        cfg: NotifConfig.Snapshot,
        connected: Boolean,
        name: String?,
        left: Int,
        right: Int,
        case: Int,
        ancMode: Int,
        ancReady: Boolean,
        spatialSupported: Boolean,
        spatialOn: Boolean,
        trackMode: Int
    ): Notification {
        ensureChannel(ctx)

        // 点通知本体 -> 打开 App 主界面
        val openPi = PendingIntent.getActivity(
            ctx, 1,
            Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val titleText = if (cfg.showTitle && !name.isNullOrBlank()) {
            name
        } else if (connected) {
            Lang.t(ctx, "Moondrop 耳机", "Moondrop earbuds")
        } else {
            Lang.t(ctx, "Moondrop 监听中", "Moondrop listening")
        }
        val batteryText = batteryLine(ctx, cfg, connected, left, right, case, ancReady)

        val full = RemoteViews(ctx.packageName, R.layout.notif_ctrl)
        val compact = RemoteViews(ctx.packageName, R.layout.notif_ctrl_compact)

        // 两套布局都含同名 id，文本一次设置两处
        for (cv in arrayOf(full, compact)) {
            cv.setTextViewText(R.id.notif_title, titleText)
            if (batteryText == null) {
                cv.setViewVisibility(R.id.notif_battery, View.GONE)
            } else {
                cv.setViewVisibility(R.id.notif_battery, View.VISIBLE)
                cv.setTextViewText(R.id.notif_battery, batteryText)
            }
            cv.setOnClickPendingIntent(R.id.notif_title, openPi)
        }

        // 高亮 / 常态两种图标色，模式栏与空间音频栏共用
        val cOn = ctx.getColor(R.color.notif_icon_on)
        val cOff = ctx.getColor(R.color.notif_icon)

        // ── 模式按钮栏：按配置逐档显隐 ──
        val showBar = connected && cfg.showModes && cfg.anyModeOn() && ancReady
        if (!showBar) {
            full.setViewVisibility(R.id.notif_mode_bar, View.GONE)
        } else {
            full.setViewVisibility(R.id.notif_mode_bar, View.VISIBLE)
            val labels = AncProfileLib.modeNames(ctx) // 4 档：关闭/降噪/透传/抗风
            val btnIds = intArrayOf(R.id.notif_btn_0, R.id.notif_btn_1, R.id.notif_btn_2, R.id.notif_btn_3)
            val iconIds = intArrayOf(R.id.notif_icon_0, R.id.notif_icon_1, R.id.notif_icon_2, R.id.notif_icon_3)
            val labelIds = intArrayOf(R.id.notif_label_0, R.id.notif_label_1, R.id.notif_label_2, R.id.notif_label_3)

            for (i in 0 until NotifConfig.MODE_COUNT) {
                if (!cfg.modeOn.getOrElse(i) { false }) {
                    full.setViewVisibility(btnIds[i], View.GONE)
                    continue
                }
                full.setViewVisibility(btnIds[i], View.VISIBLE)
                val active = ancMode == i
                full.setImageViewResource(iconIds[i], MODE_ICONS.getOrElse(i) { MODE_ICONS[0] })
                full.setInt(iconIds[i], "setColorFilter", if (active) cOn else cOff)
                full.setTextViewText(labelIds[i], labels.getOrElse(i) { "" })
                full.setTextColor(labelIds[i], if (active) cOn else cOff)
                full.setInt(
                    btnIds[i], "setBackgroundResource",
                    if (active) R.drawable.notif_btn_bg_on else R.drawable.notif_btn_bg
                )
                full.setOnClickPendingIntent(btnIds[i], modePendingIntent(ctx, i))
            }
        }

        // ── 空间音频：开/关 pill + 3 档追踪（仅设备支持时出现）──
        if (!connected || !cfg.showSpatial || !spatialSupported) {
            full.setViewVisibility(R.id.notif_spatial_bar, View.GONE)
            full.setViewVisibility(R.id.notif_track_bar, View.GONE)
        } else {
            full.setViewVisibility(R.id.notif_spatial_bar, View.VISIBLE)
            full.setImageViewResource(R.id.notif_spatial_icon, R.drawable.ic_spatial)
            full.setInt(R.id.notif_spatial_icon, "setColorFilter", if (spatialOn) cOn else cOff)
            full.setTextViewText(R.id.notif_spatial_label, if (spatialOn) {
                Lang.t(ctx, "空间音频 · 开", "Spatial · On")
            } else {
                Lang.t(ctx, "空间音频 · 关", "Spatial · Off")
            })
            full.setTextColor(R.id.notif_spatial_label, if (spatialOn) cOn else cOff)
            full.setInt(
                R.id.notif_spatial_btn, "setBackgroundResource",
                if (spatialOn) R.drawable.notif_btn_bg_on else R.drawable.notif_btn_bg
            )
            // 点一下切换相反状态
            full.setOnClickPendingIntent(R.id.notif_spatial_btn, spatialPendingIntent(ctx, !spatialOn))

            // 追踪档位：空间音频关着、用户关掉追踪按钮、或所有档位都被关时整行隐藏
            if (!cfg.trackBtns || !cfg.anyTrackOn() || !spatialOn) {
                full.setViewVisibility(R.id.notif_track_bar, View.GONE)
            } else {
                full.setViewVisibility(R.id.notif_track_bar, View.VISIBLE)
                val labels = trackLabels(ctx)
                val tBtn = intArrayOf(R.id.notif_track_btn_0, R.id.notif_track_btn_1, R.id.notif_track_btn_2)
                val tLabel = intArrayOf(R.id.notif_track_label_0, R.id.notif_track_label_1, R.id.notif_track_label_2)
                for (i in 0 until NotifConfig.TRACK_COUNT) {
                    if (!cfg.trackOn.getOrElse(i) { false }) {
                        full.setViewVisibility(tBtn[i], View.GONE)
                        continue
                    }
                    full.setViewVisibility(tBtn[i], View.VISIBLE)
                    val active = trackMode == i
                    full.setTextViewText(tLabel[i], labels.getOrElse(i) { "" })
                    full.setTextColor(tLabel[i], if (active) cOn else cOff)
                    full.setInt(
                        tBtn[i], "setBackgroundResource",
                        if (active) R.drawable.notif_btn_bg_on else R.drawable.notif_btn_bg
                    )
                    full.setOnClickPendingIntent(tBtn[i], trackPendingIntent(ctx, i))
                }
            }
        }

        val b = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_headphones)
            .setContentTitle(titleText)
            .setContentText(batteryText ?: "")
            .setContentIntent(openPi)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)   // 更新不响铃
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCustomContentView(if (cfg.expandButtons) full else compact)
            .setCustomBigContentView(full)

        if (connected) {
            b.setOngoing(true) // 连接期间不可划掉
        } else {
            // 空闲保活态：允许划掉，并提供一个明确的「关闭监听」出口
            b.setOngoing(false)
            b.addAction(0, Lang.t(ctx, "关闭监听", "Stop listening"), stopPendingIntent(ctx))
        }
        return b.build()
    }

    /**
     * 追踪档位显示名：优先用「设置 → 空间音频追踪标签」里的自定义名称
     * （与 App 主界面同一来源，避免两处不一致），异常时回退到语言默认。
     */
    private fun trackLabels(ctx: Context): Array<String> {
        val custom = try {
            DeviceControlBridge.trackingLabels()
        } catch (_: Throwable) {
            null
        }
        if (custom != null && custom.size == NotifConfig.TRACK_COUNT) return custom
        return try {
            AncProfileLib.trackingLabels(ctx)
        } catch (_: Throwable) {
            Array(NotifConfig.TRACK_COUNT) { "" }
        }
    }

    /** 「切换空间音频开/关」的点击 PendingIntent（state: true=开） */
    private fun spatialPendingIntent(ctx: Context, state: Boolean): PendingIntent {
        val intent = Intent(ctx, NotifActionReceiver::class.java).apply {
            action = ACTION_SET_SPATIAL
            putExtra(EXTRA_STATE, if (state) 1 else 0)
        }
        return PendingIntent.getBroadcast(
            ctx,
            200,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 「切到第 track 档追踪模式」的点击 PendingIntent（requestCode 每档不同，否则 extras 会被复用） */
    private fun trackPendingIntent(ctx: Context, track: Int): PendingIntent {
        val intent = Intent(ctx, NotifActionReceiver::class.java).apply {
            action = ACTION_SET_TRACK
            putExtra(EXTRA_TRACK, track)
        }
        return PendingIntent.getBroadcast(
            ctx,
            300 + track,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 生成「切到第 mode 档」的点击 PendingIntent。
     * requestCode 必须每档不同，否则 PendingIntent 会因 extras 相同而被复用导致全部切到同一档。
     */
    private fun modePendingIntent(ctx: Context, mode: Int): PendingIntent {
        val intent = Intent(ctx, NotifActionReceiver::class.java).apply {
            action = ACTION_SET_ANC
            putExtra(EXTRA_MODE, mode)
        }
        return PendingIntent.getBroadcast(
            ctx,
            100 + mode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 空闲态「关闭监听」：停服务 + 取消保活闹钟 + 收起通知 */
    private fun stopPendingIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, NotifActionReceiver::class.java).apply { action = ACTION_STOP }
        return PendingIntent.getBroadcast(
            ctx,
            199,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
