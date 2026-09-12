package com.fxxkmoondrop.secret

import android.app.Application
import android.content.Context
import android.util.Log

/**
 * 进程入口。目前只承担一件事：跑「后台监听总开关」的一次性迁移。
 *
 * alpha2.46 背景：新版把后台监听定为**默认开启**，首页那个「开始/停止监听」主按钮
 * 也已经删除，唯一的开关挪到了「设置 → 保活与自启动 → 后台监听」。但存量用户里
 * 有人点过常驻通知上的「关闭监听」（会把 `cfg.enable` 置 false），升级后仍停留在
 * 不监听状态 —— 既与新版的默认行为矛盾，用户也很难意识到要去设置里重新打开。
 *
 * 因此这里做一次性迁移：只在「从未迁移过」时把 `enable` 置回 true 并落一个标记，
 * 之后完全尊重用户自己的选择（用户在设置里关掉不会被反复打开）。
 *
 * 之所以放在 Application 而不是 MainActivity：服务可能由 BootReceiver /
 * AliveReceiver 直接拉起，整个流程根本不经过任何 Activity。
 */
class MoondropApp : Application() {

    override fun onCreate() {
        super.onCreate()
        runEnableMigrationOnce()
    }

    private fun runEnableMigrationOnce() {
        try {
            AppLog.init(this)
            val sp = getSharedPreferences("cfg", Context.MODE_PRIVATE)
            if (sp.getBoolean(KEY_ENABLE_MIGRATED, false)) return
            val wasDisabled = !sp.getBoolean("enable", true)
            sp.edit()
                    .putBoolean("enable", true)
                    .putBoolean(KEY_ENABLE_MIGRATED, true)
                    .commit()
            if (wasDisabled) {
                Log.i(TAG, "cfg.enable one-time migration: false -> true")
                AppLog.i(TAG, "cfg.enable one-time migration: false -> true (后台监听改为默认开启)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "enable migration failed: $t")
        }
    }

    companion object {
        private const val TAG = "MoondropHeadset"

        /** 迁移标记：打过之后永不再改用户的 enable 选择 */
        private const val KEY_ENABLE_MIGRATED = "enable_migrated_v2"
    }
}
