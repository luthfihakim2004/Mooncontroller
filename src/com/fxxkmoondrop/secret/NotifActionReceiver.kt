package com.fxxkmoondrop.secret

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 常驻通知上的按钮点击接收器。
 *
 * 生命周期很短：收到广播 -> 转发给对应处理器 -> 结束。
 * 这里不持有任何单例，避免把蓝牙会话绑在临时进程上；
 * 真正的 GAIA 下发与状态回传仍由常驻的 HeadsetDetectService + GaiaBleClient 负责。
 */
class NotifActionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "NotifActionReceiver"
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent == null) return
        when (intent.action) {
            NotifCenter.ACTION_SET_ANC -> {
                val mode = intent.getIntExtra(NotifCenter.EXTRA_MODE, -1)
                if (mode < 0) return
                Log.i(TAG, "通知快捷切换 ANC -> ui=$mode")
                try {
                    AncBridge.bind(context)      // 绑定广播 Context（后续状态刷新需要）
                    AncBridge.setAncMode(mode)   // 乐观更新 + 下发 GAIA，回包会反过来刷新通知高亮
                    NotifCenter.refresh(context) // 立即刷新高亮，不等下次轮询
                } catch (t: Throwable) {
                    Log.w(TAG, "setAncMode($mode) fail: $t")
                }
            }

            NotifCenter.ACTION_SET_SPATIAL -> {
                // 通知上的「空间音频 开/关」pill：乐观更新 + 下发 GAIA
                val state = intent.getIntExtra(NotifCenter.EXTRA_STATE, -1)
                if (state < 0) return
                Log.i(TAG, "通知快捷切换空间音频 -> ${state == 1}")
                try {
                    AncBridge.bind(context)
                    DeviceControlBridge.setSpatialEnabled(state == 1)
                    NotifCenter.refresh(context)
                } catch (t: Throwable) {
                    Log.w(TAG, "setSpatialEnabled($state) fail: $t")
                }
            }

            NotifCenter.ACTION_SET_TRACK -> {
                // 通知上的追踪档位（关闭追踪 / 30° / 全方位）
                val track = intent.getIntExtra(NotifCenter.EXTRA_TRACK, -1)
                if (track < 0) return
                Log.i(TAG, "通知快捷切换追踪档位 -> $track")
                try {
                    AncBridge.bind(context)
                    DeviceControlBridge.setTrackingMode(track)
                    NotifCenter.refresh(context)
                } catch (t: Throwable) {
                    Log.w(TAG, "setTrackingMode($track) fail: $t")
                }
            }

            NotifCenter.ACTION_STOP -> {
                // 空闲保活态通知上的「关闭监听」：彻底停掉自启与保活，不再自动拉起
                Log.i(TAG, "用户从通知关闭监听")
                try {
                    context.getSharedPreferences("cfg", Context.MODE_PRIVATE)
                        .edit().putBoolean("enable", false).apply()
                    AliveReceiver.cancel(context)
                    NotifCenter.hide(context)
                    context.stopService(Intent(context, HeadsetDetectService::class.java))
                } catch (t: Throwable) {
                    Log.w(TAG, "stop listening fail: $t")
                }
            }
        }
    }
}
