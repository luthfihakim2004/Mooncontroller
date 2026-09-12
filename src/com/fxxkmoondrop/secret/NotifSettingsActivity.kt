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

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * 常驻通知「显示项类别」编辑页。
 *
 * 这是 [NotifConfig] 的唯一写入方：本页只负责「开关类别」，不负责画通知。
 * 每次改动 → 写 SP → [NotifCenter.invalidate] 立刻重绘常驻通知，
 * 用户可以在通知栏实时看到自己配置的效果（未连接耳机时可先用设置页的「模拟连接」预览）。
 *
 * 结构：
 *   显示内容（设备名 / 电量行 / 左耳 / 右耳 / 充电盒）
 *   → 降噪快捷按钮（按钮栏总开关 / 收起时也显示 / 4 个档位）
 *   → 空间音频（控件总开关 / 追踪档位按钮开关 / 3 个追踪档位）
 *   → 保活（无连接时也常驻）
 *
 * 依赖联动：电量行关闭时，三个电量明细开关自动置灰；按钮栏关闭时，4 个档位自动置灰；
 * 空间音频总开关关闭时，追踪档位按钮与 3 个档位自动置灰。
 */
@Suppress("DEPRECATION")
class NotifSettingsActivity : Activity() {

    private lateinit var pal: ThemeUtil.Palette
    private var statusBarH = 0

    /** 内容容器：重建时整体清空重填（恢复默认后需要重算所有开关状态） */
    private lateinit var body: LinearLayout
    private lateinit var headTitle: TextView
    private lateinit var headSub: TextView

    // ── 依赖联动用的开关引用 ──
    private var swBatteryLine: MaterialSwitch? = null
    private var swModeBar: MaterialSwitch? = null
    private val batteryDetails = ArrayList<MaterialSwitch>(3)
    private val modeDetails = ArrayList<MaterialSwitch>(4)
    /** 空间音频总开关（关掉后追踪档位整块置灰） */
    private var swSpatial: MaterialSwitch? = null
    /** 追踪档位按钮总开关（关掉后 3 个档位置灰） */
    private var swTrackBtns: MaterialSwitch? = null
    private val trackDetails = ArrayList<MaterialSwitch>(NotifConfig.TRACK_COUNT)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        Lang.refresh(this)
        pal = ThemeUtil.Palette(this)

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT

        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) statusBarH = resources.getDimensionPixelSize(resId)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(pal.surface)
        root.setPadding(dp(16), statusBarH + dp(10), dp(16), dp(20))

        // ── 官方 Top Bar（64dp MaterialToolbar + 返回箭头）──
        root.addView(M3Ui.topBar(this, pal,
                Lang.t(this, "通知显示设置", "Notification display")) { finish() },
                LinearLayout.LayoutParams(-1, -2))
        root.addView(spacer(dp(8)))

        // ── tonal 状态头：实时汇总当前会显示哪些内容 ──
        val headCard = LinearLayout(this)
        headCard.orientation = LinearLayout.HORIZONTAL
        headCard.gravity = Gravity.CENTER_VERTICAL
        val headBg = GradientDrawable()
        headBg.setColor(pal.container)
        headBg.setCornerRadius(dp(20).toFloat())
        headCard.background = headBg
        headCard.setPadding(dp(16), dp(14), dp(16), dp(14))

        val iconBox = FrameLayout(this)
        val ibg = GradientDrawable()
        ibg.setCornerRadius(dp(16).toFloat())
        ibg.setColor((pal.onContainer and 0x00FFFFFF) or 0x14000000)
        iconBox.background = ibg
        val headIcon = ImageView(this)
        headIcon.setImageResource(R.drawable.ic_image)
        headIcon.imageTintList = ColorStateList.valueOf(pal.onContainer)
        val ilp = FrameLayout.LayoutParams(dp(24), dp(24))
        ilp.gravity = Gravity.CENTER
        iconBox.addView(headIcon, ilp)
        val iblp = LinearLayout.LayoutParams(dp(44), dp(44))
        iblp.marginEnd = dp(14)
        headCard.addView(iconBox, iblp)

        val hCol = LinearLayout(this)
        hCol.orientation = LinearLayout.VERTICAL
        headTitle = TextView(this)
        headTitle.textSize = 16f
        headTitle.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        headTitle.setTextColor(pal.onContainer)
        hCol.addView(headTitle, LinearLayout.LayoutParams(-2, -2))
        headSub = TextView(this)
        headSub.textSize = 12f
        headSub.setTextColor((pal.onContainer and 0x00FFFFFF) or 0x99000000.toInt())
        headSub.setPadding(0, dp(2), 0, 0)
        hCol.addView(headSub, LinearLayout.LayoutParams(-2, -2))
        headCard.addView(hCol, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(headCard, LinearLayout.LayoutParams(-1, -2))
        root.addView(spacer(dp(12)))

        // ── 可滚动的内容区 ──
        val sv = ScrollView(this)
        body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        sv.addView(body, FrameLayout.LayoutParams(-1, -2))
        root.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))

        // ── 底部：恢复默认（tonal）+ 提示 ──
        val hint = TextView(this)
        hint.text = Lang.t(this,
                "改动即时生效。未连接耳机时可在「设置 → 模拟连接」后预览通知效果。",
                "Changes apply immediately. Use Settings → Simulate connection to preview without real earbuds.")
        hint.textSize = 12f
        hint.setTextColor(pal.onVariant)
        hint.setPadding(dp(4), dp(6), dp(4), dp(10))
        root.addView(hint, LinearLayout.LayoutParams(-1, -2))

        val reset = tonalButton(Lang.t(this, "恢复默认", "Reset to defaults")) { confirmReset() }
        root.addView(reset, LinearLayout.LayoutParams(-1, -2))

        setContentView(root)

        M3Ui.fitSystemBars(this, pal)

        buildContent()
    }

    // ------------------------------------------------------------------
    // 内容构建
    // ------------------------------------------------------------------

    /** 整体重建（恢复默认后调用）：先把联动引用清空，避免旧引用泄漏 */
    private fun buildContent() {
        body.removeAllViews()
        batteryDetails.clear()
        modeDetails.clear()
        trackDetails.clear()
        swBatteryLine = null
        swModeBar = null
        swSpatial = null
        swTrackBtns = null

        val names = AncProfileLib.modeNames(this) // 4 档：关闭 / 降噪 / 透传 / 抗风（随语言）

        // ── ① 显示内容 ──
        val contentRows = ArrayList<View>(5)
        contentRows.add(boolRow(R.drawable.ic_info,
                Lang.t(this, "设备名称", "Device name"),
                Lang.t(this, "标题行显示当前连接的耳机名称", "Show the connected device name as title"),
                NotifConfig.K_SHOW_TITLE, true).first)

        val batLine = boolRow(R.drawable.ic_power,
                Lang.t(this, "电量行", "Battery line"),
                Lang.t(this, "电量信息总开关，关闭后下面三项一起隐藏", "Master switch for battery info"),
                NotifConfig.K_SHOW_BATTERY, true)
        swBatteryLine = batLine.second
        contentRows.add(batLine.first)

        contentRows.add(detailRow(Lang.t(this, "左耳电量", "Left battery"),
                NotifConfig.K_BAT_LEFT, true, batteryDetails))
        contentRows.add(detailRow(Lang.t(this, "右耳电量", "Right battery"),
                NotifConfig.K_BAT_RIGHT, true, batteryDetails))
        contentRows.add(detailRow(Lang.t(this, "充电盒电量", "Case battery"),
                NotifConfig.K_BAT_CASE, false, batteryDetails,
                Lang.t(this, "多数机型不上报盒电，默认关闭", "Most models don't report case battery")))
        addSection(Lang.t(this, "显示内容", "Content"), contentRows)

        // ── ② 降噪快捷按钮 ──
        val modeRows = ArrayList<View>(6)
        val barRow = boolRow(R.drawable.ic_settings,
                Lang.t(this, "快捷按钮栏", "Quick button bar"),
                Lang.t(this, "在通知上直接切换降噪模式", "Switch ANC mode right from the notification"),
                NotifConfig.K_SHOW_MODES, true)
        swModeBar = barRow.second
        modeRows.add(barRow.first)

        modeRows.add(boolRow(R.drawable.ic_image,
                Lang.t(this, "收起时也显示", "Show when collapsed"),
                Lang.t(this, "关闭后按钮只在展开通知时可见", "When off, buttons are only visible after expanding"),
                NotifConfig.K_EXPAND_BUTTONS, false).first)

        for (i in 0 until NotifConfig.MODE_COUNT) {
            val sw = makeSwitch()
            sw.isChecked = NotifConfig.getBool(this, NotifConfig.K_MODE_PREFIX + i, defaultMode(i))
            sw.setOnCheckedChangeListener { _, checked ->
                NotifConfig.setBool(this, NotifConfig.K_MODE_PREFIX + i, checked)
                afterChange()
            }
            modeDetails.add(sw)
            val row = M3Ui.listRow(this, pal, NotifCenter.MODE_ICONS[i], names[i], null, sw, null)
            indent(row)
            modeRows.add(row)
        }
        addSection(Lang.t(this, "降噪快捷按钮", "ANC quick buttons"), modeRows)

        // ── ③ 空间音频 ──
        // 仅支持空间音频的机型（如 GOLDEN AGES 2）在通知上才会出现这一块，
        // 但配置项对所有机型都可编辑，方便换机后立即生效。
        val spatialRows = ArrayList<View>(5)
        val spatialRow = boolRow(R.drawable.ic_spatial,
                Lang.t(this, "空间音频控件", "Spatial audio controls"),
                Lang.t(this, "在通知上直接开关空间音频", "Toggle spatial audio right from the notification"),
                NotifConfig.K_SHOW_SPATIAL, true,
                Lang.t(this, "仅支持空间音频的机型才会出现（如 Golden Ages 2）",
                        "Only shown for models that support it (e.g. Golden Ages 2)"))
        swSpatial = spatialRow.second
        spatialRows.add(spatialRow.first)

        val trackRow = boolRow(0,
                Lang.t(this, "追踪档位按钮", "Head-tracking buttons"),
                Lang.t(this, "显示关闭追踪 / 30° / 全方位三个档位按钮",
                        "Show Off / 30° / Surround tracking buttons"),
                NotifConfig.K_SPATIAL_TRACK_BTNS, true)
        swTrackBtns = trackRow.second
        indent(trackRow.first)
        spatialRows.add(trackRow.first)

        val tNames = trackLabels()
        for (i in 0 until NotifConfig.TRACK_COUNT) {
            val sw = makeSwitch()
            sw.isChecked = NotifConfig.getBool(this, NotifConfig.K_TRACK_PREFIX + i, true)
            sw.setOnCheckedChangeListener { _, checked ->
                NotifConfig.setBool(this, NotifConfig.K_TRACK_PREFIX + i, checked)
                afterChange()
            }
            trackDetails.add(sw)
            val row = M3Ui.listRow(this, pal, 0, tNames.getOrElse(i) { "" }, null, sw, null)
            indent(row)
            spatialRows.add(row)
        }
        addSection(Lang.t(this, "空间音频", "Spatial audio"), spatialRows)

        // ── ④ 保活 ──
        val aliveRows = ArrayList<View>(1)
        aliveRows.add(boolRow(R.drawable.ic_power,
                Lang.t(this, "无连接时也常驻", "Stay resident when idle"),
                Lang.t(this, "没有连接耳机时也顶成前台服务并保留一条低优先级通知",
                        "Keep a low-priority notification and foreground service even when idle"),
                NotifConfig.K_FG_IDLE, false, null, /* startListening = */ true).first)
        addSection(Lang.t(this, "保活", "Keep-alive"), aliveRows)

        syncEnabled()
        updateHead()
    }

    private fun addSection(title: String, rows: List<View>) {
        body.addView(M3Ui.sectionTitle(this, pal, title), LinearLayout.LayoutParams(-1, -2))
        body.addView(M3Ui.groupCard(this, pal, *rows.toTypedArray()),
                LinearLayout.LayoutParams(-1, -2))
        body.addView(spacer(dp(14)))
    }

    /** 主开关行：带图标，改动即存 + 重绘 */
    private fun boolRow(iconRes: Int, title: String, sub: String,
                        key: String, def: Boolean,
                        extraSub: String? = null,
                        startListening: Boolean = false): Pair<View, MaterialSwitch> {
        val sw = makeSwitch()
        sw.isChecked = NotifConfig.getBool(this, key, def)
        sw.setOnCheckedChangeListener { _, checked ->
            NotifConfig.setBool(this, key, checked)
            if (startListening && checked) startListeningService()
            afterChange()
        }
        val text = if (extraSub.isNullOrEmpty()) sub else sub + "\n" + extraSub
        val row = M3Ui.listRow(this, pal, iconRes, title, text, sw, null)
        return Pair(row, sw)
    }

    /** 明细行（无图标、缩进对齐）：开关引用收进 [sink] 以便联动置灰 */
    private fun detailRow(title: String, key: String, def: Boolean,
                          sink: MutableList<MaterialSwitch>,
                          extraSub: String? = null): View {
        val sw = makeSwitch()
        sw.isChecked = NotifConfig.getBool(this, key, def)
        sw.setOnCheckedChangeListener { _, checked ->
            NotifConfig.setBool(this, key, checked)
            afterChange()
        }
        sink.add(sw)
        val row = M3Ui.listRow(this, pal, 0, title, extraSub, sw, null)
        indent(row)
        return row
    }

    /** 任何开关改动后的统一善后：重绘通知 → 重算置灰 → 刷新头部汇总 */
    private fun afterChange() {
        NotifCenter.invalidate(this)
        syncEnabled()
        updateHead()
    }

    /** 依赖联动：父开关关闭时子开关置灰（保留状态，不清零） */
    private fun syncEnabled() {
        val batOn = swBatteryLine?.isChecked ?: true
        for (s in batteryDetails) setRowEnabled(s, batOn)
        val modeOn = swModeBar?.isChecked ?: true
        for (s in modeDetails) setRowEnabled(s, modeOn)

        // 空间音频：总开关关 → 追踪档位按钮置灰；追踪按钮关 → 3 个档位置灰
        val spatialOn = swSpatial?.isChecked ?: true
        val trackBtns = swTrackBtns
        if (trackBtns != null) setRowEnabled(trackBtns, spatialOn)
        val trackOn = spatialOn && (trackBtns?.isChecked ?: true)
        for (s in trackDetails) setRowEnabled(s, trackOn)
    }

    private fun setRowEnabled(sw: MaterialSwitch, enabled: Boolean) {
        sw.isEnabled = enabled
        sw.alpha = if (enabled) 1f else 0.4f
    }

    /** 头部汇总：一句话说明当前通知会显示什么 */
    private fun updateHead() {
        headTitle.text = Lang.t(this, "当前显示内容", "Currently displayed")
        val cfg = NotifConfig.load(this)
        val parts = ArrayList<String>(5)

        if (cfg.showTitle) parts.add(Lang.t(this, "设备名", "Name"))

        if (cfg.showBattery) {
            val b = ArrayList<String>(3)
            if (cfg.batLeft) b.add(Lang.t(this, "左耳", "L"))
            if (cfg.batRight) b.add(Lang.t(this, "右耳", "R"))
            if (cfg.batCase) b.add(Lang.t(this, "充电盒", "Case"))
            if (b.isNotEmpty()) {
                parts.add(Lang.t(this, "电量", "Battery") + "（" + b.joinToString("/") + "）")
            }
        }

        if (cfg.showModes) {
            val names = AncProfileLib.modeNames(this)
            val on = ArrayList<String>(4)
            for (i in 0 until NotifConfig.MODE_COUNT) {
                if (cfg.modeOn.getOrElse(i) { false }) on.add(names[i])
            }
            if (on.isNotEmpty()) {
                parts.add(Lang.t(this, "降噪 ", "ANC ") + on.joinToString("/"))
            }
        }

        if (cfg.showSpatial) {
            val tNames = trackLabels()
            val tk = ArrayList<String>(NotifConfig.TRACK_COUNT)
            if (cfg.trackBtns) {
                for (i in 0 until NotifConfig.TRACK_COUNT) {
                    if (cfg.trackOn.getOrElse(i) { false }) tk.add(tNames.getOrElse(i) { "" })
                }
            }
            parts.add(if (tk.isEmpty()) {
                Lang.t(this, "空间音频", "Spatial")
            } else {
                Lang.t(this, "空间音频 ", "Spatial ") + tk.joinToString("/")
            })
        }

        if (cfg.fgIdle) parts.add(Lang.t(this, "空闲常驻", "Idle resident"))

        if (parts.isEmpty()) {
            headTitle.text = Lang.t(this, "所有显示项已关闭", "All display items off")
            headSub.text = Lang.t(this,
                    "连接耳机后通知仍会出现，但只有一行最低内容",
                    "The notification will still appear with a minimal single line")
        } else {
            headSub.text = parts.joinToString(" · ")
        }
    }

    // ------------------------------------------------------------------
    // 恢复默认
    // ------------------------------------------------------------------

    private fun confirmReset() {
        val (dlg, box) = M3Ui.materialDialog(this, pal.primary, pal.card)
        box.addView(M3Ui.dialogTitle(this,
                Lang.t(this, "恢复默认显示设置？", "Reset display settings?"), pal.onSurface),
                LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(10)))
        val msg = TextView(this)
        msg.text = Lang.t(this,
                "将把通知显示项恢复为初始状态：设备名、左/右耳电量、降噪快捷按钮、空间音频与其三个追踪档位全部打开，充电盒与空闲常驻关闭。",
                "All display items return to their initial state: name, L/R battery, ANC buttons, spatial audio and its three tracking levels on; case battery and idle residency off.")
        msg.textSize = 14f
        msg.setTextColor(pal.onVariant)
        box.addView(msg, LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(20)))

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.END
        val cancel = textButton(Lang.t(this, "取消", "Cancel"), pal.onVariant) { dlg.dismiss() }
        val ok = textButton(Lang.t(this, "恢复默认", "Reset"), pal.primary) {
            NotifConfig.reset(this)
            dlg.dismiss()
            buildContent()
            NotifCenter.invalidate(this)
            toast(Lang.t(this, "已恢复默认", "Reset to defaults"))
        }
        btnRow.addView(cancel, LinearLayout.LayoutParams(-2, -2))
        btnRow.addView(spacer(dp(4)))
        btnRow.addView(ok, LinearLayout.LayoutParams(-2, -2))
        box.addView(btnRow, LinearLayout.LayoutParams(-1, -2))

        dlg.show()
    }

    // ------------------------------------------------------------------
    // 服务 / 开关辅助
    // ------------------------------------------------------------------

    /** 打开「无连接时也常驻」后立刻把服务顶成前台，无需等下一次心跳 */
    private fun startListeningService() {
        try {
            val svc = android.content.Intent(this, HeadsetDetectService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(svc)
            else startService(svc)
        } catch (t: Throwable) {
            // Android 12+ 后台启动前台服务受限；心跳（AliveReceiver）会补起，不必打扰用户
            android.util.Log.w("MoondropHeadset", "startListening failed: $t")
        }
    }

    private fun makeSwitch(): MaterialSwitch {
        val sw = MaterialSwitch(this)
        sw.setTrackTintList(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.primary, if (pal.dark) 0x33FFFFFF else 0x22000000)))
        sw.setThumbTintList(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.onPrimary, pal.onSurface)))
        return sw
    }

    /** 明细行缩进：与 groupCard 内主行的标题左缘对齐（16 + 24 图标 + 14 间距 ≈ 44） */
    private fun indent(row: View) {
        row.setPadding(dp(44), row.paddingTop, dp(16), row.paddingBottom)
    }

    private fun tonalButton(text: String, l: View.OnClickListener): MaterialButton {
        val b = MaterialButton(this)
        b.text = text
        b.textSize = 15f
        b.setTextColor(pal.onContainer)
        b.backgroundTintList = ColorStateList.valueOf(pal.container)
        b.setCornerRadius(dp(20))
        b.gravity = Gravity.CENTER
        b.setPadding(dp(26), dp(12), dp(26), dp(12))
        b.setOnClickListener(l)
        return b
    }

    private fun textButton(text: String, color: Int, l: View.OnClickListener): TextView {
        val b = TextView(this)
        b.text = text
        b.textSize = 14f
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(20), dp(10), dp(20), dp(10))
        val g = GradientDrawable()
        g.setColor(0x14000000)
        g.setCornerRadius(dp(20).toFloat())
        b.background = RippleDrawable(ColorStateList.valueOf(0x1F000000), g, null)
        b.setTextColor(color)
        b.setOnClickListener(l)
        return b
    }

    /** 追踪档位标签：优先用用户在设备控制页自定义过的名字，回退语言默认值 */
    private fun trackLabels(): Array<String> {
        val custom = try {
            DeviceControlBridge.trackingLabels()
        } catch (_: Throwable) {
            null
        }
        if (custom != null && custom.size == NotifConfig.TRACK_COUNT) return custom
        return try {
            AncProfileLib.trackingLabels(this)
        } catch (_: Throwable) {
            Array(NotifConfig.TRACK_COUNT) { "" }
        }
    }

    /** 抗风噪档位默认跟随既有的「显示抗风噪按钮」总开关（与 NotifConfig 默认保持一致） */
    private fun defaultMode(index: Int): Boolean =
            if (index == 3) NotifConfig.getBool(this, "show_wind", true) else true

    override fun onResume() {
        super.onResume()
        // 从设置页模拟连接后返回，配置可能被外部改动，刷新一下头部与置灰状态
        if (::body.isInitialized) {
            syncEnabled()
            updateHead()
            NotifCenter.invalidate(this)
        }
    }

    // ── UI 辅助 ──
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun spacer(h: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, h)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
