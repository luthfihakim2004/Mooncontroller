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
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton

/**
 * 「开源许可」页 —— GPL-3.0 合规在 App 内的落点（设置 → 开源许可）。
 *
 * 本页承担四件事：
 *   ① 声明本应用的许可证与**完整版权归属**（含上游作者 bqj6666）；
 *   ② 指出**对应源代码**的获取位置（GPL-3.0 §6：分发目标代码须能拿到源码）；
 *   ③ 列出第三方组件及其许可证 —— 抵消 `packaging.resources.excludes` 里
 *      剔除 `META-INF/NOTICE*` 造成的 Apache-2.0 §4(d) 署名缺失；
 *   ④ 提供 GPL-3.0 **全文**的离线阅读（assets/gpl-3.0.txt，无需联网）。
 *
 * 页面结构：应用信息 / 版权与源代码 / 第三方组件 / 免责声明 + 操作按钮。
 * 「GPL-3.0 全文」用一个全屏覆盖层展示，不新开 Activity（避免多注册一个清单项）。
 */
@Suppress("DEPRECATION")
class LicensesActivity : Activity() {

    private lateinit var pal: ThemeUtil.Palette
    private var statusBarH = 0

    /** 根容器（覆盖层挂在这里） */
    private lateinit var root: LinearLayout
    /** GPL 全文覆盖层；null 表示当前未展开 */
    private var overlay: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        Lang.refresh(this)
        pal = ThemeUtil.Palette(this)

        window.setBackgroundDrawable(ColorDrawable(pal.surface))
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT

        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resId > 0) statusBarH = resources.getDimensionPixelSize(resId)

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(pal.surface)
        root.setPadding(dp(16), statusBarH + dp(10), dp(16), dp(16))
        root.addView(M3Ui.topBar(this, pal,
                Lang.t(this, "开源许可", "Open-source licenses")) { finish() },
                LinearLayout.LayoutParams(-1, -2))
        root.addView(spacer(dp(8)))

        val sv = ScrollView(this)
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        sv.addView(body, FrameLayout.LayoutParams(-1, -2))
        root.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))

        buildAppInfo(body)
        buildCredits(body)
        buildThirdParty(body)
        buildDisclaimer(body)

        setContentView(root)
        M3Ui.fitSystemBars(this, pal)
    }

    // ------------------------------------------------------------------
    // ① 应用信息
    // ------------------------------------------------------------------

    private fun buildAppInfo(body: LinearLayout) {
        val rows = ArrayList<View>(4)
        rows.add(infoRow(R.drawable.ic_info,
                Lang.t(this, "应用名称", "App name"), "Mooncontroller"))
        rows.add(infoRow(0,
                Lang.t(this, "版本", "Version"), versionString()))
        rows.add(infoRow(0,
                Lang.t(this, "包名", "Package"), packageName))
        rows.add(infoRow(R.drawable.ic_check,
                Lang.t(this, "许可证", "License"),
                "GNU General Public License v3.0 (GPL-3.0)"))

        addSection(body, Lang.t(this, "应用信息", "App info"), rows)

        // 许可证正文：App 内离线查看 + 联网查看
        val btn = tonalButton(Lang.t(this, "查看 GPL-3.0 许可证全文",
                "View the full GPL-3.0 license text")) { showTextPage() }
        body.addView(btn, LinearLayout.LayoutParams(-1, -2))
        body.addView(spacer(dp(8)))

        val hint = TextView(this)
        hint.text = Lang.t(this,
                "全文随应用一同打包（assets/gpl-3.0.txt），可离线阅读；" +
                        "仓库根目录的 LICENSE 文件内容与之完全一致。",
                "The full text ships with the app (assets/gpl-3.0.txt) and can be read " +
                        "offline; the LICENSE file at the repo root is identical.")
        hint.textSize = 12f
        hint.setTextColor(pal.onVariant)
        hint.setPadding(dp(4), 0, dp(4), 0)
        body.addView(hint, LinearLayout.LayoutParams(-1, -2))
        body.addView(spacer(dp(16)))
    }

    // ------------------------------------------------------------------
    // ② 版权与源代码
    // ------------------------------------------------------------------

    private fun buildCredits(body: LinearLayout) {
        val copyright = TextView(this)
        copyright.text = Lang.t(this,
                "Copyright (C) 2026 bqj6666 及 FxxkMoondrop 贡献者（上游部分）\n" +
                        "Copyright (C) 2026 " + FORK_AUTHOR + "（本分叉新增与修改部分）",
                "Copyright (C) 2026 bqj6666 and FxxkMoondrop contributors (upstream)\n" +
                        "Copyright (C) 2026 " + FORK_AUTHOR + " (this fork's additions and changes)")
        copyright.textSize = 13f
        copyright.setTextColor(pal.onSurface)
        copyright.setPadding(dp(4), 0, dp(4), dp(8))
        body.addView(copyright, LinearLayout.LayoutParams(-1, -2))

        val note = TextView(this)
        note.text = Lang.t(this,
                "本应用是 FxxkMoondrop 的修改版。依据 GPL-3.0 第 5(a) 条，" +
                        "修改内容与日期已在仓库的 NOTICE.md 中逐项声明。",
                "This app is a modified version of FxxkMoondrop. Under GPL-3.0 §5(a), the " +
                        "modifications and their dates are itemized in the repository's NOTICE.md.")
        note.textSize = 12f
        note.setTextColor(pal.onVariant)
        note.setPadding(dp(4), 0, dp(4), dp(10))
        body.addView(note, LinearLayout.LayoutParams(-1, -2))

        val rows = ArrayList<View>(3)
        rows.add(linkRow(R.drawable.ic_info,
                Lang.t(this, "上游项目 FxxkMoondrop", "Upstream: FxxkMoondrop"),
                UPSTREAM_URL, UPSTREAM_URL))
        rows.add(linkRow(R.drawable.ic_info,
                Lang.t(this, "上游作者 bqj6666", "Upstream author: bqj6666"),
                "@bqj6666", "https://github.com/bqj6666"))
        rows.add(linkRow(R.drawable.ic_log,
                Lang.t(this, "本应用的对应源代码", "Corresponding source code"),
                FORK_SOURCE_URL, FORK_SOURCE_URL))

        addSection(body, Lang.t(this, "版权与源代码", "Copyright & source code"), rows)

        val gpl6 = TextView(this)
        gpl6.text = Lang.t(this,
                "GPL-3.0 第 6 条：分发本应用的目标代码时，必须一并提供对应的完整源代码。" +
                        "上述仓库中的同名 git tag 即为每个版本对应的源码。",
                "GPL-3.0 §6: distributing this app's object code requires providing the " +
                        "corresponding complete source. The identically named git tag in the " +
                        "repository above is the source for each release.")
        gpl6.textSize = 12f
        gpl6.setTextColor(pal.onVariant)
        gpl6.setPadding(dp(4), 0, dp(4), 0)
        body.addView(gpl6, LinearLayout.LayoutParams(-1, -2))
        body.addView(spacer(dp(16)))
    }

    // ------------------------------------------------------------------
    // ③ 第三方组件
    // ------------------------------------------------------------------

    private fun buildThirdParty(body: LinearLayout) {
        val rows = ArrayList<View>(6)
        rows.add(componentRow("AndroidX (activity / appcompat / core / fragment / lifecycle 等)"))
        rows.add(componentRow("Material Components for Android 1.12.0"))
        rows.add(componentRow("Kotlin Standard Library 1.9.22"))
        rows.add(componentRow("Kotlin Coroutines (kotlinx-coroutines-android) 1.7.3"))
        rows.add(componentRow("JUnit 4.13.2（仅测试期）"))

        addSection(body, Lang.t(this, "第三方组件 · Apache-2.0",
                "Third-party components · Apache-2.0"), rows)

        val t = TextView(this)
        t.text = Lang.t(this,
                "上述组件均以 Apache License 2.0 授权，Copyright (C) The Android Open Source " +
                        "Project / JetBrains s.r.o.。为满足该许可证第 4(d) 条的署名要求，" +
                        "本应用在构建时剔除了会大量冲突的 META-INF/NOTICE 文件，" +
                        "改由本页与仓库的 NOTICE.md 集中声明，效果等价。\n\n" +
                        "JUnit 以 Eclipse Public License 1.0 授权，不随应用分发。",
                "All components above are licensed under Apache License 2.0, Copyright (C) The " +
                        "Android Open Source Project / JetBrains s.r.o. To satisfy §4(d) of that " +
                        "license, this app excludes the heavily-conflicting META-INF/NOTICE files " +
                        "at build time and declares the attributions here and in NOTICE.md " +
                        "instead — an equivalent effect.\n\n" +
                        "JUnit is licensed under the Eclipse Public License 1.0 and is not " +
                        "distributed with the app.")
        t.textSize = 12f
        t.setTextColor(pal.onVariant)
        t.setPadding(dp(4), 0, dp(4), 0)
        body.addView(t, LinearLayout.LayoutParams(-1, -2))
        body.addView(spacer(dp(16)))
    }

    // ------------------------------------------------------------------
    // ④ 免责声明
    // ------------------------------------------------------------------

    private fun buildDisclaimer(body: LinearLayout) {
        addSection(body, Lang.t(this, "免责声明", "Disclaimer"), ArrayList<View>())

        val t = TextView(this)
        t.text = Lang.t(this,
                "本应用是第三方非官方项目，与水月雨（Moondrop）及其关联公司没有任何隶属、" +
                        "合作、赞助或背书关系；「Moondrop」「水月雨」及产品型号名称为其各自权利人的" +
                        "商标，此处仅作指称性使用。本应用不包含 Moondrop 官方 App 的任何代码、" +
                        "资源或反编译产物。\n\n" +
                        "本应用按「原样」提供，不附带任何明示或默示的担保，包括但不限于对适销性、" +
                        "特定用途适用性及非侵权性的担保。本应用仅供学习与研究使用，请勿用于任何" +
                        "商业用途。使用造成的一切后果由使用者自行承担。",
                "This app is a third-party, unofficial project. It is not affiliated with, " +
                        "endorsed by, sponsored by, or connected to Moondrop. \"Moondrop\" and " +
                        "product model names are trademarks of their respective owners and are " +
                        "used only for descriptive reference. This app contains no code, assets, " +
                        "or decompiled artifacts from the official Moondrop app.\n\n" +
                        "This app is provided \"as is\", without warranty of any kind, including " +
                        "but not limited to the warranties of merchantability, fitness for a " +
                        "particular purpose and non-infringement. It is intended for study and " +
                        "research only; do not use it commercially. Any consequences of use are " +
                        "borne by the user.")
        t.textSize = 12f
        t.setTextColor(pal.onVariant)
        t.setPadding(dp(4), 0, dp(4), dp(16))
        body.addView(t, LinearLayout.LayoutParams(-1, -2))
    }

    // ------------------------------------------------------------------
    // GPL 全文覆盖层
    // ------------------------------------------------------------------

    private fun showTextPage() {
        if (overlay != null) return
        val text = try {
            assets.open("gpl-3.0.txt").bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            android.util.Log.w("MoondropHeadset", "read gpl asset failed: $t")
            Lang.t(this, "无法读取许可证文件，请到仓库根目录查看 LICENSE。",
                    "Failed to read the license file; see LICENSE at the repo root.") + "\n\n" + t
        }

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundColor(pal.surface)
        box.setPadding(dp(16), statusBarH + dp(10), dp(16), dp(16))
        box.addView(M3Ui.topBar(this, pal,
                Lang.t(this, "GNU GPL-3.0 全文", "GNU GPL-3.0 full text")) { hideTextPage() },
                LinearLayout.LayoutParams(-1, -2))
        box.addView(spacer(dp(6)))

        val tv = TextView(this)
        tv.text = text
        tv.textSize = 10.5f
        tv.typeface = Typeface.MONOSPACE
        tv.setTextColor(pal.onSurface)
        tv.setTextIsSelectable(true)
        tv.setLineSpacing(dp(2).toFloat(), 1f)

        val sv = ScrollView(this)
        sv.addView(tv, FrameLayout.LayoutParams(-1, -2))
        box.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))

        overlay = box
        root.addView(box, LinearLayout.LayoutParams(-1, -1))
    }

    private fun hideTextPage() {
        val v = overlay ?: return
        overlay = null
        root.removeView(v)
    }

    override fun onBackPressed() {
        // 覆盖层展开时，返回键先收起全文，而不是直接退出页面
        if (overlay != null) {
            hideTextPage()
            return
        }
        super.onBackPressed()
    }

    // ------------------------------------------------------------------
    // 行 / 辅助
    // ------------------------------------------------------------------

    private fun addSection(body: LinearLayout, title: String, rows: List<View>) {
        body.addView(M3Ui.sectionTitle(this, pal, title), LinearLayout.LayoutParams(-1, -2))
        if (rows.isNotEmpty()) {
            body.addView(M3Ui.groupCard(this, pal, *rows.toTypedArray()),
                    LinearLayout.LayoutParams(-1, -2))
        }
        body.addView(spacer(dp(14)))
    }

    /** 只读信息行：右侧显示值，无点击 */
    private fun infoRow(iconRes: Int, title: String, value: String): View =
            M3Ui.listRow(this, pal, iconRes, title, value, null, null)

    /** 可点击外链行：副标题显示 URL，点击用浏览器打开 */
    private fun linkRow(iconRes: Int, title: String, sub: String, url: String): View =
            M3Ui.listRow(this, pal, iconRes, title, sub,
                    M3Ui.chevron(this, pal.onVariant)) { openUrl(url) }

    /** 第三方组件行：组件名 + 固定许可证标签 */
    private fun componentRow(name: String): View {
        val tag = TextView(this)
        tag.text = "Apache-2.0"
        tag.textSize = 11f
        tag.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        tag.setTextColor(pal.onContainer)
        val bg = GradientDrawable()
        bg.setColor(pal.container)
        bg.setCornerRadius(dp(8).toFloat())
        tag.background = bg
        tag.setPadding(dp(8), dp(3), dp(8), dp(3))
        return M3Ui.listRow(this, pal, 0, name, null, tag, null)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            android.util.Log.w("MoondropHeadset", "open url failed: $t")
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }

    private fun versionString(): String = try {
        val pi = packageManager.getPackageInfo(packageName, 0)
        pi.versionName + " (" + pi.versionCode + ")"
    } catch (t: Throwable) {
        "—"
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    private fun spacer(h: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, h)
    }

    companion object {
        // TODO: 发布前替换为你自己的 GitHub 用户名与署名
        private const val FORK_AUTHOR = "YOUR_NAME"
        private const val FORK_SOURCE_URL = "https://github.com/YOUR_GITHUB_USER/Mooncontroller"
        private const val UPSTREAM_URL = "https://github.com/bqj6666/FxxkMoondrop"
    }
}
