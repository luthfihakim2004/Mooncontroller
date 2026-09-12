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

import android.content.Context

/**
 * 常驻通知「显示项类别」配置（纯 App 侧，无 root / 无 LSPosed 依赖）。
 *
 * 数据全部落在 SharedPreferences("cfg")，由两个地方读写：
 *   · 写：NotifSettingsActivity（自定义通知显示设置的编辑页）
 *   · 读：NotifCenter（渲染通知前 [load] 一次快照，按类别决定显示什么）
 *
 * 设计原则：**配置只描述"显示什么"，不描述"怎么画"**。
 * 渲染逻辑全部集中在 NotifCenter，编辑页只负责开关，避免两端各自拼装导致不一致。
 */
object NotifConfig {

    // ── 类别开关 key ──
    /** 无连接时也保持前台常驻（保活加强；会多留一条低优先级通知） */
    const val K_FG_IDLE = "notif_fg_idle"
    /** 设备名称（标题行） */
    const val K_SHOW_TITLE = "notif_show_title"
    /** 电量行总开关 */
    const val K_SHOW_BATTERY = "notif_show_battery"
    /** 电量明细：左耳 / 右耳 / 充电盒 */
    const val K_BAT_LEFT = "notif_bat_left"
    const val K_BAT_RIGHT = "notif_bat_right"
    const val K_BAT_CASE = "notif_bat_case"
    /** 降噪模式快捷按钮栏总开关 */
    const val K_SHOW_MODES = "notif_show_modes"
    /** 收起状态下也显示按钮栏（关闭则收起时只有文字，需展开才能点） */
    const val K_EXPAND_BUTTONS = "notif_expand_buttons"
    /** 单个模式档位开关前缀：notif_mode_0..3（关闭/降噪/透传/抗风） */
    const val K_MODE_PREFIX = "notif_mode_"

    /** 通知可配置的 4 个模式档位（与 AncProfileLib.modeNames 顺序一致） */
    const val MODE_COUNT = 4

    // ── 空间音频（仅设备支持时才有内容可显示）──
    /** 空间音频控件区总开关（开关按钮 + 追踪档位按钮） */
    const val K_SHOW_SPATIAL = "notif_show_spatial"
    /** 追踪档位按钮总开关（关闭后只保留一个 空间音频 开/关 按钮） */
    const val K_SPATIAL_TRACK_BTNS = "notif_spatial_track_btns"
    /** 单个追踪档位开关前缀：notif_track_0..2（关闭追踪 / 30° / 全方位） */
    const val K_TRACK_PREFIX = "notif_track_"

    /** 空间音频追踪档位数（与 AncProfileLib.trackingLabels 顺序一致） */
    const val TRACK_COUNT = 3

    /** 一次性读取的配置快照，避免渲染过程中反复读 SP 产生不一致 */
    data class Snapshot(
        val fgIdle: Boolean,
        val showTitle: Boolean,
        val showBattery: Boolean,
        val batLeft: Boolean,
        val batRight: Boolean,
        val batCase: Boolean,
        val showModes: Boolean,
        val expandButtons: Boolean,
        val modeOn: BooleanArray,
        val showSpatial: Boolean,
        val trackBtns: Boolean,
        val trackOn: BooleanArray
    ) {
        /** 至少有一个档位可用，按钮栏才值得渲染 */
        fun anyModeOn(): Boolean = modeOn.any { it }

        /** 至少有一个追踪档位可用，追踪按钮栏才值得渲染 */
        fun anyTrackOn(): Boolean = trackOn.any { it }

        /** 指纹用：配置变化必须触发通知重绘 */
        fun fingerprint(): String =
            "$fgIdle|$showTitle|$showBattery|$batLeft|$batRight|$batCase|$showModes|$expandButtons|" +
                    (0 until MODE_COUNT).joinToString("") { if (modeOn.getOrElse(it) { false }) "1" else "0" } +
                    "|$showSpatial|$trackBtns|" +
                    (0 until TRACK_COUNT).joinToString("") { if (trackOn.getOrElse(it) { false }) "1" else "0" }
    }

    @JvmStatic
    fun load(ctx: Context): Snapshot {
        val sp = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        return Snapshot(
            fgIdle = sp.getBoolean(K_FG_IDLE, false),
            showTitle = sp.getBoolean(K_SHOW_TITLE, true),
            showBattery = sp.getBoolean(K_SHOW_BATTERY, true),
            // 单耳电量默认开，充电盒默认关（多数机型不上报盒电，避免常驻一行 "--"）
            batLeft = sp.getBoolean(K_BAT_LEFT, true),
            batRight = sp.getBoolean(K_BAT_RIGHT, true),
            batCase = sp.getBoolean(K_BAT_CASE, false),
            showModes = sp.getBoolean(K_SHOW_MODES, true),
            expandButtons = sp.getBoolean(K_EXPAND_BUTTONS, false),
            modeOn = BooleanArray(MODE_COUNT) { i ->
                sp.getBoolean(K_MODE_PREFIX + i, defaultModeOn(sp, i))
            },
            // 空间音频默认全部开启；不支持该功能的机型由 NotifCenter 自动隐藏整块
            showSpatial = sp.getBoolean(K_SHOW_SPATIAL, true),
            trackBtns = sp.getBoolean(K_SPATIAL_TRACK_BTNS, true),
            trackOn = BooleanArray(TRACK_COUNT) { i -> sp.getBoolean(K_TRACK_PREFIX + i, true) }
        )
    }

    /** 抗风噪档位默认跟随既有的「显示抗风噪按钮」总开关，其它档位默认开 */
    private fun defaultModeOn(sp: android.content.SharedPreferences, index: Int): Boolean =
        if (index == 3) sp.getBoolean("show_wind", true) else true

    @JvmStatic
    fun getBool(ctx: Context, key: String, def: Boolean): Boolean =
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean(key, def)

    @JvmStatic
    fun setBool(ctx: Context, key: String, value: Boolean) {
        ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean(key, value).apply()
    }

    /** 恢复全部默认（编辑页「恢复默认」按钮） */
    @JvmStatic
    fun reset(ctx: Context) {
        val e = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
        e.remove(K_FG_IDLE)
        e.remove(K_SHOW_TITLE)
        e.remove(K_SHOW_BATTERY)
        e.remove(K_BAT_LEFT)
        e.remove(K_BAT_RIGHT)
        e.remove(K_BAT_CASE)
        e.remove(K_SHOW_MODES)
        e.remove(K_EXPAND_BUTTONS)
        for (i in 0 until MODE_COUNT) e.remove(K_MODE_PREFIX + i)
        e.remove(K_SHOW_SPATIAL)
        e.remove(K_SPATIAL_TRACK_BTNS)
        for (i in 0 until TRACK_COUNT) e.remove(K_TRACK_PREFIX + i)
        e.apply()
    }
}
