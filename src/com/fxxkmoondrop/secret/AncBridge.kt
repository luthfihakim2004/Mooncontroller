package com.fxxkmoondrop.secret

import android.content.Context
import android.util.Log

/**
 * 降噪控制桥（直连 GAIA 版）：
 * 通过 GaiaBleClient 直接发送 GAIA V3 ANC 命令，不依赖 Moondrop 官方 App。
 *
 * 本分支已移除 LSPosed / GMS 弹窗形态，因此不再有跨进程 FASTPAIR_* 广播；
 * 模式变化只做两件事：更新进程内缓存 + 刷新常驻通知控制中心。
 */
class AncBridge {
    companion object {
        private const val TAG = "AncBridge"

        @JvmField
        val MODE_NAMES = AncProfileLib.ANC_MODE_NAMES_FULL

        /** 广播用 Context（由 MainActivity / HeadsetDetectService 绑定，取 applicationContext） */
        @Volatile
        private var sCtx: Context? = null

        @JvmStatic
        fun bind(ctx: Context?) {
            if (ctx != null) sCtx = ctx.applicationContext
        }

        /** 供 NotifCenter 等只读方取 Context */
        @JvmStatic
        fun context(): Context? = sCtx

        /** 最新 ANC 模式缓存 */
        @Volatile
        private var currentMode = -1
        @Volatile
        private var currentModeVersion = 0 // 用于 UI 刷新

        /** 获取当前缓存的 ANC 模式（-1 表示未知） */
        @JvmStatic
        fun getCurrentMode(): Int = currentMode

        @JvmStatic
        fun getCurrentModeVersion(): Int = currentModeVersion

        /** 由 GaiaBleClient 回调调用，更新模式 */
        @JvmStatic
        fun notifyAncMode(mode: Int) {
            if (mode >= 0 && mode < MODE_NAMES.size) {
                currentMode = mode
                currentModeVersion++
                Log.d(TAG, "ANC mode updated: $mode (${MODE_NAMES[mode]})")
                NotifCenter.refresh(sCtx) // 常驻通知：模式变化同步高亮（含从 App 主界面切换）
            }
        }

        /** 设置 ANC 模式（UI：0=关闭 1=降噪 2=透传 3=抗风 4=自适应 5=直播）
         *  UI 模式直传 GaiaBleClient，由能力探测结果选择协议路径
         *  （AudioCuration / ANC V2 / ANC V1），设备枚举映射在 GaiaCommands.ancDevFromUi */
        @JvmStatic
        fun setAncMode(mode: Int) {
            if (mode < 0 || mode > 5) return
            Log.d(TAG, "setAncMode ui=$mode (path 由能力探测自动选择)")
            // alpha1.21: 乐观更新——GA2 AudioCuration 设备不回 ACK，不能依赖回调刷新
            // 缓存/通知高亮；先立即确认缓存并广播（设备真回包仍以设备为准覆盖）
            val prevMode = currentMode
            notifyAncMode(mode)
            GaiaBleClient.getInstance().setAncMode(mode, object : GaiaBleClient.AncControlCallback {
                override fun onAncModeResult(m: Int) {
                    notifyAncMode(m)
                }

                override fun onAncError(message: String) {
                    // alpha2.22: 发送被拒（能力未就绪/无ANC/不支持）时回滚乐观高亮，
                    // 让用户明确看到按钮没真正生效，避免"假高亮"误导
                    Log.w(TAG, "setAncMode error: $message -> rollback highlight")
                    notifyAncMode(prevMode)
                }
            })
        }

        /** 查询当前 ANC 模式 */
        @JvmStatic
        fun fetchAncMode() {
            GaiaBleClient.getInstance().fetchAncMode(object : GaiaBleClient.AncControlCallback {
                override fun onAncModeResult(mode: Int) {
                    notifyAncMode(mode)
                }

                override fun onAncError(message: String) {
                    Log.w(TAG, "fetchAncMode error: $message")
                }
            })
        }
    }
}
