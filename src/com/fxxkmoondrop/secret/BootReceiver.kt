package com.fxxkmoondrop.secret

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * 开机自启入口（非 root 形态）。
 *
 * 触发场景：
 *   · BOOT_COMPLETED         —— 开机完成后
 *   · MY_PACKAGE_REPLACED    —— App 覆盖安装 / 升级后（否则升级会把监听一并停掉）
 *
 * 行为：把后台监听服务拉起来 + 排下第一次保活心跳。
 * 用户在设置页关掉「启动自动监听」，或从通知上点过「关闭监听」，都会把 cfg.enable 置 false，
 * 这里会直接跳过，尊重用户意愿。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(c: Context, i: Intent?) {
        val action = i?.action ?: return
        Log.i(TAG, "BootReceiver: $action")
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> startListening(c)
        }
    }

    private fun startListening(c: Context) {
        if (!c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("enable", true)) {
            Log.i(TAG, "auto-start skipped (listening disabled by user)")
            return
        }
        try {
            val svc = Intent(c, HeadsetDetectService::class.java)
            // 开机广播本身给了一次临时白名单，startService 合法；
            // 开了「无连接时也常驻」则直接用 startForegroundService（服务会立刻走前台）。
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                NotifConfig.getBool(c, NotifConfig.K_FG_IDLE, false)) {
                c.startForegroundService(svc)
            } else {
                c.startService(svc)
            }
            Log.i(TAG, "service started on boot")
        } catch (e: Exception) {
            Log.e(TAG, "start failed: $e")
        }
        // 无论服务是否起来，都先排一次心跳，给被杀后一个恢复机会
        AliveReceiver.scheduleNext(c)
    }

    companion object {
        private const val TAG = "MoondropHeadset"
    }
}
