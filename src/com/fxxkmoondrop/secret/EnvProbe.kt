package com.fxxkmoondrop.secret

import java.io.File

/**
 * 运行环境探测 —— 本分支只保留 **Root 检测**。
 *
 * 历史背景：alpha1.34 曾用它决定「FastPairHook(LSPosed) GMS 桥接」与「应用内置 BLE 自扫」
 * 二选一。LSPosed 形态已被整体移除，桥接不再存在，因此 Hook 探测（ping/pong 广播）一并删除，
 * 内置自扫成为唯一路径。
 *
 * Root 检测仍保留，用于两处纯展示 / 提示场景：
 *   · 「检查权限」页显示当前是否处于特权环境
 *   · 「日志抓取」导出的环境信息
 * 检测方式只做文件存在性判断（不执行 su，零副作用，可主线程调用）。
 */
object EnvProbe {

    @Volatile
    private var sRooted: Boolean? = null

    /** 是否检测到 Root（结果进程内缓存；无阻塞，可主线程调用） */
    @JvmStatic
    fun isRooted(): Boolean {
        sRooted?.let { return it }
        val r = detectRoot()
        sRooted = r
        return r
    }

    private fun detectRoot(): Boolean {
        // 1) 动态遍历 PATH 目录（不硬编码具体设备路径，仅处理系统惯例位置）
        val dirs = ArrayList<String>()
        try {
            val path = System.getenv("PATH")
            if (path != null) {
                for (d in path.split(":")) {
                    if (d.isNotBlank()) dirs.add(d.trim())
                }
            }
        } catch (_: Throwable) { }
        // 2) 惯例位置（su / Magisk 常见安装点）
        dirs.add("/sbin")
        dirs.add("/su/bin")
        dirs.add("/system/bin")
        dirs.add("/system/xbin")
        dirs.add("/system/sbin")
        dirs.add("/system/bin/magisk")
        dirs.add("/data/adb")
        dirs.add("/data/adb/magisk")
        for (d in dirs) {
            try {
                if (File(d, "su").exists()) return true
                if (File(d, "magisk").exists()) return true
                if (File(d, "magisk64").exists()) return true
            } catch (_: Throwable) { }
        }
        return false
    }
}
