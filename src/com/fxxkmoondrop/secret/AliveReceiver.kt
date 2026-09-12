package com.fxxkmoondrop.secret

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * 非 root 保活心跳：30 秒一次自检，服务不在就把它拉起来，然后排下一次。
 *
 * 为什么用 `setAndAllowWhileIdle` 而不是 `setExact*`：
 *   · 无需 SCHEDULE_EXACT_ALARM / USE_EXACT_ALARM 权限，也不受国产 ROM 的精确闹钟白名单限制
 *   · 在 Doze 下仍可投递（系统会限频到约每 9 分钟一次，这正好符合「心跳」而非「精确定时」的语义）
 *
 * 这个闹钟是**补充手段**，主力保活是 HeadsetDetectService 在耳机在连时顶成的前台服务。
 * 用户从通知上「关闭监听」后会置 cfg.enable=false，本心跳随即停摆，不再自动拉起。
 */
class AliveReceiver : BroadcastReceiver() {

    override fun onReceive(c: Context, i: Intent?) {
        if (i == null || ACTION != i.action) return
        // 用户主动停止过监听：不再拉起，也不排下一次
        if (!c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("enable", true)) {
            Log.i(TAG, "keepalive skipped (user stopped)")
            return
        }
        try {
            val svc = Intent(c, HeadsetDetectService::class.java)
            // 开了「无连接时也常驻」时服务一定会走前台，用 startForegroundService 才不会被后台限制拦住
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                NotifConfig.getBool(c, NotifConfig.K_FG_IDLE, false)) {
                c.startForegroundService(svc)
            } else {
                c.startService(svc)
            }
            Log.i(TAG, "keepalive: service ensured")
        } catch (e: Exception) {
            // 服务已在运行（startService 不会报错）或后台启动被系统拒绝，都不影响下一次心跳
            Log.w(TAG, "keepalive start failed: $e")
        }
        scheduleNext(c)
    }

    companion object {
        private const val TAG = "MoondropHeadset"
        private const val ACTION = "com.fxxkmoondrop.secret.KEEPALIVE"
        private const val INTERVAL_MS = 30000L

        @JvmStatic
        fun cancel(c: Context) {
            try {
                val am = c.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val pi = pendingIntent(c, PendingIntent.FLAG_NO_CREATE) ?: return
                am.cancel(pi)
                Log.i(TAG, "keepalive alarm cancelled")
            } catch (e: Exception) {
                Log.e(TAG, "alarm cancel failed: $e")
            }
        }

        @JvmStatic
        fun scheduleNext(c: Context) {
            try {
                val am = c.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                val pi = pendingIntent(c, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
                val at = SystemClock.elapsedRealtime() + INTERVAL_MS
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
                Log.i(TAG, "keepalive alarm scheduled (+${INTERVAL_MS / 1000}s)")
            } catch (e: Exception) {
                Log.e(TAG, "alarm schedule failed: $e")
            }
        }

        private fun pendingIntent(c: Context, flags: Int): PendingIntent? {
            val i = Intent(c, AliveReceiver::class.java).setAction(ACTION)
            return PendingIntent.getBroadcast(
                c, 0, i,
                flags or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
