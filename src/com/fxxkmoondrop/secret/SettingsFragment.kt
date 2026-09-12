package com.fxxkmoondrop.secret

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 设置页（MainActivity 第二个 Tab，唯一权威实现）。
 *
 * 结构：
 *   外观 → 通用 → 通知 → 保活与自启动 → ANC/增益/空间音频映射 → 模拟测试
 *
 * 已移除的内容（随 LSPosed / GMS 弹窗形态一起下线）：
 *   · 「弹窗图标」条目（往 GMS 私有目录写图标，纯 Hook 用途）
 *   · 「模拟断开」按钮（已无断开弹窗）
 *   · Root 强依赖项之外的模块环境展示
 */
@Suppress("DEPRECATION")
class SettingsFragment : Fragment() {

    private lateinit var pal: ThemeUtil.Palette
    private var statusBarH = 0
    private var simConnBtn: MaterialButton? = null
    private val simRestoreHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val simRestoreRunnable = object : Runnable {
        override fun run() {
            simRestoreHandler.removeCallbacks(this)
            if (!GaiaBleClient.isSimConnected()) return
            GaiaBleClient.setSimConnected(false)
            BatteryStore.clearGaia(SIM_MAC)
            NotifCenter.refresh(requireContext())
        }
    }
    private var seedRow: LinearLayout? = null // 种子颜色行（动态取色关闭时显示；出现/消失动画）

    override fun onCreateView(inflater: LayoutInflater, containerView: ViewGroup?,
                              savedInstanceState: Bundle?): View? {
        super.onCreateView(inflater, containerView, savedInstanceState)
        Lang.refresh(requireContext())
        pal = ThemeUtil.Palette(requireContext())

        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) statusBarH = resources.getDimensionPixelSize(resId)

        val root = LinearLayout(requireContext())
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(pal.surface)
        root.setPadding(0, statusBarH, 0, 0)

        root.addView(M3Ui.topBarTitle(requireActivity(), pal, Lang.t("设置", "Settings")), LinearLayout.LayoutParams(-1, -2))
        root.addView(spacer(dp(8)))

        val sv = ScrollView(requireContext())
        val box = LinearLayout(requireContext())
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(16), 0, dp(16), dp(24))

        // ─────────────────────────────── 外观 ───────────────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("外观", "Appearance")))

        val appear = LinearLayout(requireContext())
        appear.orientation = LinearLayout.VERTICAL
        appear.setPadding(dp(14), dp(12), dp(14), dp(12))
        val appearBg = GradientDrawable()
        appearBg.setColor(pal.card)
        appearBg.setCornerRadius(dp(24).toFloat())
        appear.background = appearBg

        // 主题模式：跟随系统 / 浅色 / 深色（3 段 pill）
        val modeRow = LinearLayout(requireContext())
        modeRow.orientation = LinearLayout.HORIZONTAL
        modeRow.gravity = Gravity.CENTER
        val modeNames = arrayOf(Lang.t("跟随系统", "System"), Lang.t("浅色", "Light"), Lang.t("深色", "Dark"))
        val curMode = ThemeUtil.themeMode(requireContext())
        for (mi in 0 until 3) {
            val mb = TextView(requireContext())
            mb.text = modeNames[mi]
            mb.textSize = 12f
            mb.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            mb.gravity = Gravity.CENTER
            mb.setPadding(dp(8), dp(8), dp(8), dp(8))
            val mg = GradientDrawable()
            mg.setCornerRadius(dp(20).toFloat())
            mg.setColor(if (mi == curMode) pal.primary
            else if (pal.dark) 0x14FFFFFF else 0x0A000000)
            mb.background = mg
            mb.setTextColor(if (mi == curMode) pal.onPrimary else pal.onVariant)
            mb.setOnClickListener {
                getSP().edit().putInt("theme_mode", mi).commit()
                requireActivity().recreate()
            }
            modeRow.addView(mb, LinearLayout.LayoutParams(0, -2, 1f))
            if (mi < 2) modeRow.addView(spacer(dp(6)))
        }
        appear.addView(modeRow, LinearLayout.LayoutParams(-1, -2))
        appear.addView(spacer(dp(6)))
        appear.addView(makeAppearDivider(), appearDividerLp())

        val swDyn = makeSwitchRow(Lang.t("动态取色", "Dynamic color"),
                Lang.t("跟随壁纸调色；关闭后使用下方种子颜色", "Follow wallpaper; uses seed color below when off"),
                makeThemeSwitch("dynamic_color", true, Lang.t("动态取色", "Dynamic color")))
        appear.addView(swDyn, LinearLayout.LayoutParams(-1, -2))
        appear.addView(makeAppearDivider(), appearDividerLp())
        val swAmoled = makeSwitchRow(Lang.t("AMOLED 纯黑", "AMOLED pure black"),
                Lang.t("深色模式下使用纯黑背景", "Use pure black background in dark mode"), makeThemeSwitch("amoled", false, "AMOLED"))
        appear.addView(swAmoled, LinearLayout.LayoutParams(-1, -2))

        // 种子颜色（仅动态取色关闭时显示）：5 个官方种子色点
        seedRow = LinearLayout(requireContext())
        seedRow!!.orientation = LinearLayout.HORIZONTAL
        seedRow!!.gravity = Gravity.CENTER_VERTICAL
        val seedLabel = TextView(requireContext())
        seedLabel.text = Lang.t("种子颜色", "Seed color")
        seedLabel.textSize = 14f
        seedLabel.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        seedLabel.setTextColor(pal.onSurface)
        seedLabel.setPadding(0, 0, 0, 0)
        seedRow!!.addView(seedLabel, LinearLayout.LayoutParams(0, -2, 1f))
        val curSeed = ThemeUtil.seed(requireContext())
        for (si in ThemeUtil.SEEDS.indices) {
            val seedCol = ThemeUtil.SEEDS[si]
            val dot = View(requireContext())
            val dg = GradientDrawable()
            dg.shape = GradientDrawable.OVAL
            dg.setColor(seedCol)
            if (si == curSeed) dg.setStroke(dp(3), pal.onSurface)
            dot.background = dg
            val dlp = LinearLayout.LayoutParams(dp(26), dp(26))
            dlp.marginStart = dp(6)
            dot.setOnClickListener {
                // 选种子色 = 官方互斥：自动关闭动态取色，储存并即时重建
                getSP().edit().putInt("seed", si).putBoolean("dynamic_color", false).commit()
                requireActivity().recreate()
            }
            seedRow!!.addView(dot, dlp)
        }
        if (!ThemeUtil.dynColor(requireContext())) {
            appear.addView(makeAppearDivider(), appearDividerLp())
            appear.addView(seedRow, LinearLayout.LayoutParams(-1, -2))
            seedRow!!.alpha = 0f
            seedRow!!.translationY = dp(8).toFloat()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                seedRow!!.animate().alpha(1f).translationY(0f).setDuration(250).start()
            }, 120)
        }

        box.addView(appear, LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(14)))

        // ─────────────────────────────── 通用 ───────────────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("通用", "General")))
        box.addView(makeLangRow())

        val rowPerm = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_search, Lang.t("检查权限", "Check permissions"),
                Lang.t("蓝牙、通知、电池白名单、后台服务与运行环境", "Bluetooth, notification, battery whitelist, service & env"),
                M3Ui.chevron(requireActivity(), pal.onVariant)) {
            requireActivity().startActivity(Intent(requireContext(), PermissionActivity::class.java))
        }
        val rowLog = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_log, Lang.t("日志抓取（设备适配）", "Log capture (device adaptation)"),
                Lang.t("收集设备信息与运行日志，导出 ZIP（含隐私声明）", "Collect device info and logs, export ZIP (incl. privacy notice)"),
                M3Ui.chevron(requireActivity(), pal.onVariant)) { showLogDialog() }

        // alpha2.31: 通知显示设置（自定义类别编辑页）
        val rowNotif = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_image,
                Lang.t("通知显示设置", "Notification display"),
                Lang.t("自定义常驻通知显示哪些类别：设备名 / 电量明细 / 降噪快捷按钮",
                        "Choose which categories the persistent notification shows: name / battery / ANC buttons"),
                M3Ui.chevron(requireActivity(), pal.onVariant)) {
            requireActivity().startActivity(Intent(requireContext(), NotifSettingsActivity::class.java))
        }

        // alpha2.48: 开源许可（GPL-3.0 全文 + 版权署名 + 第三方依赖）
        val rowLicense = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_info,
                Lang.t("开源许可", "Open-source licenses"),
                Lang.t("GPL-3.0 全文、版权署名、对应源代码与第三方组件",
                        "Full GPL-3.0 text, credits, source code and third-party components"),
                M3Ui.chevron(requireActivity(), pal.onVariant)) {
            requireActivity().startActivity(Intent(requireContext(), LicensesActivity::class.java))
        }
        box.addView(M3Ui.groupCard(requireActivity(), pal, rowPerm, rowNotif, rowLog, rowLicense))

        box.addView(spacer(dp(14)))

        // ─────────────────────────────── 通知 ───────────────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("通知", "Notification")))

        // 显示抗风噪按钮（影响主界面 + 常驻通知的模式档位默认值）
        val swWind = makeTintedSwitch()
        swWind.isChecked = getSP().getBoolean("show_wind", true)
        val rowWind = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_ac_unit, Lang.t("显示抗风噪按钮", "Show wind-noise button"),
                Lang.t("在主界面显示抗风噪模式；关闭后仅显示 关闭/降噪/透传", "Show wind-noise mode in main UI; off shows only Off/ANC/Transparency"),
                swWind, null)
        swWind.setOnCheckedChangeListener { _, checked ->
            getSP().edit().putBoolean("show_wind", checked).commit()
        }

        // 无连接时也常驻（前台服务保活的开关）
        val swFgIdle = makeTintedSwitch()
        swFgIdle.isChecked = NotifConfig.getBool(requireContext(), NotifConfig.K_FG_IDLE, false)
        val rowFgIdle = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_power, Lang.t("无连接时也常驻", "Stay resident when idle"),
                Lang.t("没有连接耳机时也把服务顶成前台并保留一条低优先级通知，保活更稳（可划掉通知上的「关闭监听」退出）",
                        "Keep a low-priority notification and foreground service even when no earbuds are connected (tap “Stop listening” to exit)"),
                swFgIdle, null)
        swFgIdle.setOnCheckedChangeListener { _, checked ->
            NotifConfig.setBool(requireContext(), NotifConfig.K_FG_IDLE, checked)
            NotifCenter.invalidate(requireContext())
            if (checked) {
                // 立刻拉起服务让它自己顶前台
                try {
                    requireContext().startService(Intent(requireContext(), HeadsetDetectService::class.java))
                } catch (_: Exception) { }
            }
        }

        box.addView(M3Ui.groupCard(requireActivity(), pal, rowWind, rowFgIdle))
        box.addView(spacer(dp(14)))

        // ────────────────────────── 保活与自启动 ──────────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("保活与自启动", "Keep-alive & Auto-start")))

        // 后台监听总开关（enable）：服务自启 + BootReceiver + 保活心跳都遵循它。
        // alpha2.44: 原本主界面那个「开始/停止后台监听」按钮已移除，这里是唯一的开关，
        // 默认开启；关掉它等于彻底停止监听（也不再排 30s 保活心跳）。
        val swEnable = makeTintedSwitch()
        swEnable.isChecked = getSP().getBoolean("enable", true)
        val rowEnable = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_play, Lang.t("后台监听", "Background monitoring"),
                Lang.t("连接耳机后自动直连 GAIA 读电量 / 控降噪；关闭后不再自动监听，也不会开机自启或心跳保活",
                        "Auto-connect GAIA for battery & ANC on earphone connect; off disables auto-start and heartbeat keep-alive"),
                swEnable, null)
        swEnable.setOnCheckedChangeListener { _, checked ->
            getSP().edit().putBoolean("enable", checked).commit()
            if (checked) {
                AliveReceiver.scheduleNext(requireContext())
                try {
                    requireContext().startService(Intent(requireContext(), HeadsetDetectService::class.java))
                } catch (_: Exception) { }
            } else {
                AliveReceiver.cancel(requireContext())
                NotifCenter.hide(requireContext())
                try {
                    requireContext().stopService(Intent(requireContext(), HeadsetDetectService::class.java))
                } catch (_: Exception) { }
            }
        }

        // 启动应用时自动监听（auto_service）
        val swAuto = makeTintedSwitch()
        swAuto.isChecked = getSP().getBoolean("auto_service", true)
        val rowAuto = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_play, Lang.t("启动应用时自动监听", "Auto monitor on launch"),
                Lang.t("打开应用时自动开始监听；连接耳机后自动直连 GAIA 读电量与控制降噪",
                        "Start monitoring when the app opens; auto-connect GAIA on earphone connect"),
                swAuto, null)
        swAuto.setOnCheckedChangeListener { _, checked ->
            getSP().edit().putBoolean("auto_service", checked).commit()
        }

        // 后台隐藏（bg_hide）
        val swBg = makeTintedSwitch()
        swBg.isChecked = getSP().getBoolean("bg_hide", false)
        val rowBg = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_block, Lang.t("后台隐藏", "Hide in background"),
                Lang.t("切到后台自动隐藏主界面（不驻留最近任务）", "Auto-hide main UI when backgrounded (no recents task)"), swBg, null)
        swBg.setOnCheckedChangeListener { _, checked ->
            getSP().edit().putBoolean("bg_hide", checked).commit()
        }

        // Root 强力保活（可选增强，非必需）
        val swRoot = makeTintedSwitch()
        swRoot.isChecked = getSP().getBoolean("root_protect", false)
        val rowRoot = M3Ui.listRow(requireActivity(), pal, R.drawable.ic_power, Lang.t("Root 强力保活（可选）", "Root force keep-alive (optional)"),
                Lang.t("额外写入 Magisk 开机脚本 + 电池白名单；无 Root 时上面的机制已足够",
                        "Extra Magisk boot script + battery whitelist; the mechanisms above are enough without Root"),
                swRoot, null)
        swRoot.setOnCheckedChangeListener { _, checked ->
            if (checked) showRootWarnDialog(swRoot)
            else applyRootProtect(false)
        }

        box.addView(M3Ui.groupCard(requireActivity(), pal, rowEnable, rowAuto, rowBg, rowRoot))
        box.addView(spacer(dp(14)))

        // ───────────────────────── ANC 按钮映射 ─────────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("ANC 按钮映射", "ANC Button Mapping")))
        val ancDevName = GaiaBleClient.getInstance().getConnectedDeviceName()
        val ancMapProfile = AncProfileLib.matchedProfileName(ancDevName)
        val ancMapProfileMap = AncProfileLib.resolve(ancDevName, null)
        val ancMapHint = TextView(requireContext())
        ancMapHint.text = Lang.t(
                "自定义降噪按钮发送的设备码（0-5）。手动修改后即自定义映射并优先生效。\n当前型号档案："
                        + ancMapProfile + "（未手动修改的档位一律按档案发送）",
                "Device code (0-5) sent by the ANC button. Editing makes it a custom mapping with priority.\n"
                        + "Active profile: " + ancMapProfile + " (untouched levels follow the profile)")
        ancMapHint.textSize = 12f
        ancMapHint.setTextColor(pal.onVariant)
        ancMapHint.setPadding(dp(4), 0, dp(4), dp(6))
        box.addView(ancMapHint, LinearLayout.LayoutParams(-1, -2))
        val ancMapNames = AncProfileLib.modeNames(requireContext())
        val ancMapDefaults = GaiaBleClient.getInstance().getEffectiveAncMap()
        // alpha2.49: 编辑任意一格时，把全部 4 格按「当前生效映射」一起落库。
        // 旧实现只写被编辑的那一格 —— 未写过的格子会在读取时回退到**名义默认映射**
        // （GaiaBleClient.readAncMap 的老逻辑），于是在 GA2 上只要碰一个档位，
        // 透传/抗风就被悄悄换位（实测 anc_map_2=3 / anc_map_3=4 两格残留）。
        val ancMapCur = ancMapDefaults.copyOf()
        val ancMapRows = ArrayList<View>()
        for (i in 0..3) {
            val et = makeNumberField(ancMapCur[i].toString())
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    val v = s?.toString()?.trim()?.toIntOrNull()
                    if (v != null && v in 0..5) {
                        ancMapCur[i] = v
                        val ed = getSP().edit()
                        for (j in 0..3) ed.putInt("anc_map_" + j, ancMapCur[j])
                        ed.putInt("anc_map_custom", 1).commit()
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            ancMapRows.add(M3Ui.listRow(requireActivity(), pal, 0, ancMapNames[i],
                    Lang.t("发送的设备码（型号档案 ", "Device code (profile ") + ancMapProfileMap[i] + ")", et, null))
        }
        box.addView(M3Ui.groupCard(requireActivity(), pal, *ancMapRows.toTypedArray()))
        box.addView(spacer(dp(10)))

        // ───────────────────────── 增益按钮映射 ─────────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("增益按钮映射", "Gain Button Mapping")))
        val gainMapHint = TextView(requireContext())
        gainMapHint.text = Lang.t("自定义增益按钮发送的设备码（0-9）。留空或设为 -1 可隐藏对应档位。",
                "Device code (0-9) sent by gain button. Blank or -1 to hide that level.")
        gainMapHint.textSize = 12f
        gainMapHint.setTextColor(pal.onVariant)
        gainMapHint.setPadding(dp(4), 0, dp(4), dp(6))
        box.addView(gainMapHint, LinearLayout.LayoutParams(-1, -2))
        val gainLabels = DeviceControlBridge.gainLabels()
        val gainCount = DeviceControlBridge.gainCount()
        val gainDefaults = AncProfileLib.resolveDc(GaiaBleClient.getInstance().getConnectedDeviceName()).gainMap
        val gainMapRows = ArrayList<View>()
        for (i in 0 until gainCount) {
            val savedVal = getSP().getInt("gain_map_" + i, gainDefaults.getOrElse(i) { i })
            val et = makeNumberField(savedVal.toString())
            val labelIdx = i
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    val v = s?.toString()?.trim()?.toIntOrNull()
                    if (v != null && v in 0..9) {
                        getSP().edit().putInt("gain_map_" + labelIdx, v).commit()
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            gainMapRows.add(M3Ui.listRow(requireActivity(), pal, 0,
                    gainLabels.getOrElse(i) { Lang.t("档位 ", "Level ") + i },
                    Lang.t("发送的设备码（当前生效 ", "Device code (current active ") + gainDefaults.getOrElse(i) { i } + ")", et, null))
        }
        box.addView(M3Ui.groupCard(requireActivity(), pal, *gainMapRows.toTypedArray()))
        box.addView(spacer(dp(10)))

        // ──────────────────── 空间音频追踪标签 ────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("空间音频追踪标签", "Spatial Audio Tracking Labels")))
        val trackHint = TextView(requireContext())
        trackHint.text = Lang.t("自定义空间音频各追踪模式显示名称。", "Customize display names for each spatial audio tracking mode.")
        trackHint.textSize = 12f
        trackHint.setTextColor(pal.onVariant)
        trackHint.setPadding(dp(4), 0, dp(4), dp(6))
        box.addView(trackHint, LinearLayout.LayoutParams(-1, -2))
        val trackLabels = DeviceControlBridge.trackingLabels()
        val trackRows = ArrayList<View>()
        for (i in trackLabels.indices) {
            val et = makeTextField(getSP().getString("track_label_" + i, trackLabels[i]) ?: trackLabels[i])
            val labelIdx = i
            et.addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    val v = s?.toString()?.trim()
                    if (!v.isNullOrEmpty()) {
                        getSP().edit().putString("track_label_" + labelIdx, v).commit()
                    }
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            trackRows.add(M3Ui.listRow(requireActivity(), pal, 0,
                    Lang.t("模式 ", "Mode ") + i, Lang.t("默认名称：", "Default name: ") + trackLabels[i], et, null))
        }
        box.addView(M3Ui.groupCard(requireActivity(), pal, *trackRows.toTypedArray()))
        box.addView(spacer(dp(10)))

        // ──────────────────── 重置自定义映射 ────────────────────
        val resetBtn = makeM3Button(Lang.t("重置所有自定义映射", "Reset all custom mappings"), R.drawable.ic_settings,
                pal.container, pal.onContainer) {
            val editor = getSP().edit()
            for (i in 0..3) editor.remove("anc_map_" + i)
            editor.remove("anc_map_custom")
            for (i in 0 until gainCount) editor.remove("gain_map_" + i)
            for (i in trackLabels.indices) editor.remove("track_label_" + i)
            editor.commit()
            Toast.makeText(requireContext(), Lang.t("已重置所有自定义映射", "All custom mappings reset"), Toast.LENGTH_SHORT).show()
            requireActivity().recreate()
        }
        box.addView(resetBtn, LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(10)))

        // ──────────────────── 模拟测试 ────────────────────
        box.addView(M3Ui.sectionTitle(requireActivity(), pal, Lang.t("模拟测试", "Simulation Test")))
        val simBox = LinearLayout(requireContext())
        simBox.orientation = LinearLayout.VERTICAL
        simBox.setPadding(dp(14), dp(12), dp(14), dp(12))
        val simBg = GradientDrawable()
        simBg.setColor(pal.card)
        simBg.setCornerRadius(dp(24).toFloat())
        simBox.background = simBg

        val simHint = TextView(requireContext())
        simHint.text = Lang.t("用于预览常驻通知：开启后会立刻挂出一条模拟通知，30 秒后自动恢复。",
                "Preview the persistent notification: it appears immediately and auto-restores after 30s.")
        simHint.textSize = 12f
        simHint.setTextColor(pal.onVariant)
        simHint.setPadding(dp(4), 0, dp(4), dp(8))
        simBox.addView(simHint, LinearLayout.LayoutParams(-1, -2))

        simConnBtn = makeM3Button(Lang.t("模拟连接 耳机", "Simulate connect earbuds"), R.drawable.ic_bluetooth, pal.container, pal.onContainer) {
            // 模拟连接：GAIA 模拟态 + 左右耳模拟电量 + 默认降噪模式 + 刷新常驻通知（可重复点击）
            GaiaBleClient.setSimConnected(true)
            BatteryStore.setGaiaLevel(SIM_MAC, 1, 86)
            BatteryStore.setGaiaLevel(SIM_MAC, 2, 72)
            AncBridge.notifyAncMode(1)
            NotifCenter.invalidate(requireContext())
            simRestoreHandler.removeCallbacks(simRestoreRunnable)
            simRestoreHandler.postDelayed(simRestoreRunnable, 30000)
        }
        simBox.addView(simConnBtn, LinearLayout.LayoutParams(-1, -2))
        simBox.addView(spacer(dp(10)))

        val simDiscBtn = makeM3Button(Lang.t("模拟断开 耳机", "Simulate disconnect"), R.drawable.ic_bluetooth, pal.container, pal.onContainer) {
            simRestoreHandler.removeCallbacks(simRestoreRunnable)
            GaiaBleClient.setSimConnected(false)
            BatteryStore.clearGaia(SIM_MAC)
            NotifCenter.invalidate(requireContext())
        }
        simBox.addView(simDiscBtn, LinearLayout.LayoutParams(-1, -2))
        box.addView(simBox, LinearLayout.LayoutParams(-1, -2))

        sv.addView(box, FrameLayout.LayoutParams(-1, -2))
        root.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        return root
    }

    // ── UI 辅助 ──
    private fun getSP(): android.content.SharedPreferences =
            requireContext().getSharedPreferences("cfg", Context.MODE_PRIVATE)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun spacer(h: Int): View = View(requireContext()).apply {
        layoutParams = LinearLayout.LayoutParams(1, h)
    }

    /** 数字输入框（ANC / 增益映射用） */
    private fun makeNumberField(initial: String): android.widget.EditText {
        val et = android.widget.EditText(requireContext())
        et.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        et.setText(initial)
        et.textSize = 15f
        et.gravity = Gravity.CENTER
        et.setPadding(dp(8), dp(4), dp(8), dp(4))
        et.background = inputBg()
        return et
    }

    /** 文本输入框（追踪标签用） */
    private fun makeTextField(initial: String): android.widget.EditText {
        val et = android.widget.EditText(requireContext())
        et.setText(initial)
        et.textSize = 15f
        et.setSingleLine(true)
        et.setPadding(dp(8), dp(4), dp(8), dp(4))
        et.background = inputBg()
        return et
    }

    private fun inputBg(): GradientDrawable {
        val etBg = GradientDrawable()
        etBg.shape = GradientDrawable.RECTANGLE
        etBg.setStroke(dp(1), pal.outline)
        etBg.setColor(pal.surface)
        etBg.setCornerRadius(dp(8).toFloat())
        return etBg
    }

    private fun makeM3Button(text: String, iconRes: Int, bgColor: Int, textColor: Int,
                             l: View.OnClickListener): MaterialButton {
        val b = MaterialButton(requireContext())
        b.text = text
        b.textSize = 16f
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.setTextColor(textColor)
        b.isAllCaps = false
        b.gravity = Gravity.CENTER
        b.insetTop = 0
        b.insetBottom = 0
        b.minHeight = dp(52)
        b.setMinimumHeight(dp(52))
        b.setCornerRadius(dp(28))
        b.backgroundTintList = ColorStateList.valueOf(bgColor)
        if (iconRes != 0) {
            b.setIconResource(iconRes)
            b.setIconTint(ColorStateList.valueOf(textColor))
            b.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START)
            b.setIconPadding(dp(8))
            b.setIconSize(dp(22))
        }
        b.setOnClickListener(l)
        return b
    }

    private fun makeTintedSwitch(): MaterialSwitch {
        val sw = MaterialSwitch(requireContext())
        sw.setTrackTintList(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.primary, if (pal.dark) 0x33FFFFFF else 0x22000000)))
        sw.setThumbTintList(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.onPrimary, pal.onSurface)))
        return sw
    }

    /** 真实耳机已连接时禁用模拟按钮（与主页"连接后不可用"逻辑一致） */
    private fun updateSimState() {
        val real = HeadsetGate.getConnectedMac(requireContext()) != null
        simConnBtn?.let { setSimEnabled(it, !real) }
    }

    private fun setSimEnabled(b: MaterialButton, en: Boolean) {
        b.isEnabled = en
        b.alpha = if (en) 1f else 0.45f
        b.backgroundTintList = ColorStateList.valueOf(if (en) pal.container
        else if (pal.dark) 0x14FFFFFF else 0x0A000000)
        b.setTextColor(if (en) pal.onContainer else pal.onVariant)
    }

    override fun onResume() {
        super.onResume()
        updateSimState()
        // 从通知设置页返回时，配置可能已变，立刻按新配置重绘通知
        NotifCenter.invalidate(requireContext())
    }

    private fun makeMaterialTextButton(text: String, color: Int, l: View.OnClickListener): TextView {
        val b = TextView(requireContext())
        b.text = text
        b.textSize = 14f
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.gravity = Gravity.CENTER
        b.setPadding(dp(22), dp(11), dp(22), dp(11))
        val g = GradientDrawable()
        g.setColor(0x14000000)
        g.setCornerRadius(dp(22).toFloat())
        val rd = RippleDrawable(
                ColorStateList.valueOf(0x1F000000), g, null)
        b.background = rd
        b.setTextColor(color)
        b.setOnClickListener(l)
        return b
    }

    /** alpha2.38.10: 语言切换行（0=跟随系统 1=中文 2=English，三段 pill） */
    private fun makeLangRow(): LinearLayout {
        val boxl = LinearLayout(requireContext())
        boxl.orientation = LinearLayout.VERTICAL
        boxl.setPadding(dp(14), dp(12), dp(14), dp(12))
        val bg = GradientDrawable()
        bg.setColor(pal.card)
        bg.setCornerRadius(dp(24).toFloat())
        boxl.background = bg

        val title = TextView(requireContext())
        title.text = "语言 / Language"
        title.textSize = 14f
        title.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        title.setTextColor(pal.onSurface)
        boxl.addView(title, LinearLayout.LayoutParams(-1, -2))
        boxl.addView(spacer(dp(10)))

        val row = LinearLayout(requireContext())
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER
        val items = arrayOf("跟随系统", "中文", "English")
        val cur = Lang.mode(requireContext())
        for (mi in 0 until 3) {
            val mb = TextView(requireContext())
            mb.text = items[mi]
            mb.textSize = 12f
            mb.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            mb.gravity = Gravity.CENTER
            mb.setPadding(dp(8), dp(8), dp(8), dp(8))
            val mg = GradientDrawable()
            mg.setCornerRadius(dp(20).toFloat())
            mg.setColor(if (mi == cur) pal.primary
            else if (pal.dark) 0x14FFFFFF else 0x0A000000)
            mb.background = mg
            mb.setTextColor(if (mi == cur) pal.onPrimary else pal.onVariant)
            mb.setOnClickListener {
                getSP().edit().putInt("lang", mi).commit()
                requireActivity().recreate()
            }
            row.addView(mb, LinearLayout.LayoutParams(0, -2, 1f))
            if (mi < 2) row.addView(spacer(dp(6)))
        }
        boxl.addView(row, LinearLayout.LayoutParams(-1, -2))
        return boxl
    }

    /** 通用开关行（M3Ui 卡片行） */
    private fun makeSwitchRow(title: String, sub: String, sw: MaterialSwitch): LinearLayout =
            M3Ui.switchRow(requireActivity(), pal, title, sub, sw)

    /** 外观卡行间分隔线（与 groupCard 同款淡线） */
    private fun makeAppearDivider(): View {
        val d = View(requireContext())
        d.setBackgroundColor((pal.outline and 0x00FFFFFF) or 0x2E000000)
        return d
    }

    /** 分隔线布局参数（1dp 高，左右 16dp 边距，与 groupCard 对齐） */
    private fun appearDividerLp(): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(-1, dp(1))
        lp.marginStart = dp(16)
        lp.marginEnd = dp(16)
        return lp
    }

    /** 主题设置开关（MaterialSwitch），改动即存 SP + 重建 */
    private fun makeThemeSwitch(key: String, def: Boolean, label: String): MaterialSwitch {
        val sw = MaterialSwitch(requireContext())
        sw.isChecked = getSP().getBoolean(key, def)
        sw.contentDescription = label
        sw.setTrackTintList(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.primary, if (pal.dark) 0x33FFFFFF else 0x22000000)))
        sw.setThumbTintList(ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pal.onPrimary, pal.onSurface)))
        sw.setOnCheckedChangeListener { _, checked ->
            getSP().edit().putBoolean(key, checked).commit()
            if (key == "dynamic_color" && checked
                    && seedRow != null && seedRow!!.parent != null) {
                seedRow!!.animate().alpha(0f).translationY(dp(8).toFloat()).setDuration(200).start()
                android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed({ requireActivity().recreate() }, 550)
            } else {
                // 等 MaterialSwitch 动画播完再重建（立即 recreate 会吞掉开关动画）
                android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed({ requireActivity().recreate() }, 350)
            }
        }
        return sw
    }

    private fun toast(msg: String) {
        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
    }

    // ── Root 强力保活（可选增强；无 Root 时走上面的开机自启 + 心跳 + 前台服务）──
    private fun hasRoot(): Boolean {
        val out = runRoot("id")
        return out != null && out.contains("uid=0")
    }

    private fun runRoot(cmd: String): String? {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val br = BufferedReader(InputStreamReader(p.inputStream))
            val sb = StringBuilder()
            while (true) {
                val line = br.readLine() ?: break
                sb.append(line).append('\n')
            }
            sb.toString()
        } catch (_: Exception) {
            null
        }
    }

    private fun showRootWarnDialog(sw: MaterialSwitch) {
        val (d, box) = M3Ui.materialDialog(requireContext(), pal.primary, pal.card)
        box.addView(M3Ui.dialogTitle(requireContext(), Lang.t("⚠️  权限风险警告", "⚠️  Permission risk warning"), pal.onSurface),
                LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(14)))
        val msg = TextView(requireContext())
        msg.text = Lang.t(
                "开启后将使用 Root 权限执行系统命令：\n" +
                "• 将本应用加入系统电池优化白名单（防 Doze 杀后台）\n" +
                "• 允许后台运行，写入 Magisk 开机脚本实现开机自启\n\n" +
                "请确认：\n" +
                "• 设备已获取 Root 权限\n" +
                "• 你了解 Root 操作的风险\n" +
                "• 本应用来源可信",
                "This will run system commands with Root permission:\n" +
                "• Add this app to the battery optimization whitelist (prevent Doze killing background)\n" +
                "• Allow background run and write a Magisk boot script for auto-start\n\n" +
                "Please confirm:\n" +
                "• The device is rooted\n" +
                "• You understand the risk of Root operations\n" +
                "• This app source is trustworthy")
        msg.textSize = 14f
        msg.setTextColor(pal.onVariant)
        msg.setLineSpacing(dp(3).toFloat(), 1.3f)
        box.addView(msg, LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(24)))
        val btnRow = LinearLayout(requireContext())
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.END
        btnRow.addView(makeMaterialTextButton(Lang.t("取消", "Cancel"), pal.onVariant) {
            sw.isChecked = false
            d.dismiss()
        })
        btnRow.addView(spacer(dp(6)))
        btnRow.addView(makeMaterialTextButton(Lang.t("继续开启", "Continue"), pal.primary) {
            d.dismiss()
            applyRootProtect(true)
        })
        box.addView(btnRow, LinearLayout.LayoutParams(-1, -2))
        d.setCancelable(false)
        d.show()
    }

    private fun applyRootProtect(enable: Boolean) {
        if (enable) {
            if (!hasRoot()) {
                showSimpleDialog(Lang.t("未检测到 Root", "Root not detected"),
                        Lang.t("未检测到 Root 权限，无法启用强力保活。请确认设备已 root 且允许本应用使用 su。",
                                "Root not detected. Cannot enable force keep-alive. Confirm rooted & allow su."))
                getSP().edit().putBoolean("root_protect", false).commit()
                return
            }
            val script = "#!/system/bin/sh\n" +
                    "dumpsys deviceidle whitelist +com.fxxkmoondrop.secret\n" +
                    "appops set com.fxxkmoondrop.secret RUN_IN_BACKGROUND allow\n" +
                    "appops set com.fxxkmoondrop.secret RUN_ANY_IN_BACKGROUND allow\n" +
                    "appops set com.fxxkmoondrop.secret START_FOREGROUND allow\n"
            runRoot("mkdir -p /data/adb/service.d && echo '" + script +
                    "' > /data/adb/service.d/50-moondrop-keepalive.sh && chmod 755 " +
                    "/data/adb/service.d/50-moondrop-keepalive.sh")
            val out = runRoot("dumpsys deviceidle whitelist +com.fxxkmoondrop.secret; " +
                    "appops set com.fxxkmoondrop.secret RUN_IN_BACKGROUND allow; " +
                    "appops set com.fxxkmoondrop.secret RUN_ANY_IN_BACKGROUND allow; " +
                    "appops set com.fxxkmoondrop.secret START_FOREGROUND allow; echo DONE")
            getSP().edit().putBoolean("root_protect", true).commit()
            toast(if (out != null && out.contains("DONE")) Lang.t("✅ 已启用：电池白名单 + 开机脚本", "✅ Enabled: battery whitelist + boot script")
            else Lang.t("已写入配置，请重启后生效", "Config written, restart to take effect"))
        } else {
            runRoot("rm -f /data/adb/service.d/50-moondrop-keepalive.sh; " +
                    "dumpsys deviceidle whitelist -com.fxxkmoondrop.secret; " +
                    "appops set com.fxxkmoondrop.secret RUN_IN_BACKGROUND default; " +
                    "appops set com.fxxkmoondrop.secret RUN_ANY_IN_BACKGROUND default; " +
                    "appops set com.fxxkmoondrop.secret START_FOREGROUND default; echo DONE")
            getSP().edit().putBoolean("root_protect", false).commit()
            toast(Lang.t("已关闭 Root 强力保活", "Root force keep-alive disabled"))
        }
    }

    // ── 日志抓取：Material 隐私声明弹窗 → 后台收集 → 显示路径 ──
    private fun showLogDialog() {
        showMaterialConfirm(Lang.t("日志抓取 · 隐私声明", "Log capture · Privacy notice"),
                LogCollector.privacyNotice(requireContext()),
                Lang.t("同意并抓取", "Agree and capture")) {
            toast(Lang.t("⏳ 正在收集日志…", "⏳ Collecting logs…"))
            Thread {
                val path = LogCollector.collect(requireContext())
                requireActivity().runOnUiThread {
                    showSimpleDialog(Lang.t("日志已保存", "Log saved"),
                            Lang.t("已打包为 ZIP（含 6 条分类日志：系统/应用/蓝牙/环境/logcat/运行日志）。\n\n路径：\n",
                                    "Packaged as ZIP (6 log categories: system/app/bluetooth/env/logcat/run).\n\nPath:\n") + path +
                                    Lang.t("\n\n您可自行将文件分享给开发者进行设备适配分析。",
                                            "\n\nYou can share it with the developer for device adaptation."))
                }
            }.start()
        }
    }

    /** Material 风格确认弹窗（深浅色自适应，pal 色板），ok 回调在主线程。 */
    private fun showMaterialConfirm(t: String, m: String, okText: String, onOk: Runnable) {
        val (d, box) = M3Ui.materialDialog(requireContext(), pal.primary, pal.card)
        box.addView(M3Ui.dialogTitle(requireContext(), t, pal.onSurface),
                LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(10)))
        val msg = TextView(requireContext())
        msg.text = m
        msg.textSize = 14f
        msg.setTextColor(pal.onVariant)
        msg.setLineSpacing(dp(3).toFloat(), 1.3f)
        box.addView(msg, LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(20)))
        val btnRow = LinearLayout(requireContext())
        btnRow.gravity = Gravity.END
        btnRow.addView(makeMaterialTextButton(Lang.t("取消", "Cancel"), pal.onVariant) { d.dismiss() })
        btnRow.addView(spacer(dp(10)))
        btnRow.addView(makeMaterialTextButton(okText, pal.primary) { d.dismiss(); onOk.run() })
        box.addView(btnRow, LinearLayout.LayoutParams(-1, -2))
        d.show()
    }

    private fun showSimpleDialog(t: String, m: String) {
        val (d, box) = M3Ui.materialDialog(requireContext(), pal.primary, pal.card)
        box.addView(M3Ui.dialogTitle(requireContext(), t, pal.onSurface),
                LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(10)))
        val msg = TextView(requireContext())
        msg.text = m
        msg.textSize = 14f
        msg.setTextColor(pal.onVariant)
        msg.setLineSpacing(dp(3).toFloat(), 1.3f)
        box.addView(msg, LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(20)))
        val btnRow = LinearLayout(requireContext())
        btnRow.gravity = Gravity.END
        btnRow.addView(makeMaterialTextButton(Lang.t("知道了", "Got it"), pal.primary) { d.dismiss() })
        box.addView(btnRow, LinearLayout.LayoutParams(-1, -2))
        d.show()
    }

    companion object {
        private const val SIM_MAC = "AA:BB:CC:DD:EE:FF"
    }
}
