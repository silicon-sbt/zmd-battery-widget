package com.zmd.charge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import com.zmd.charge.log.LogFile
import com.zmd.charge.widget.BatteryWidgetProvider

/**
 * 开机、以及应用被覆盖安装（升级）后，重新武装保活并刷新组件。
 *
 * 升级后必须自己推一次 RemoteViews：否则桌面上的组件会一直停在系统占位卡片，
 * 要等用户手动打开一次应用才会恢复。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED
        val upgraded = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!boot && !upgraded) return
        LogFile.init(context)
        LogFile.i("Boot", if (boot) "开机广播收到" else "应用升级完成，刷新组件")
        if (upgraded) BatteryWidgetProvider.refresh(context)
        // 防冻结：开机即武装弹岛广播 + 充电 Job（不依赖是否开启"实时刷新"前台服务）
        Keepalive.rearm(context)
        val on = PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean("live_service", false)
        if (on) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, LiveService::class.java))
            } catch (t: Throwable) {
                LogFile.e("Boot", "开机拉起前台服务失败", t)
            }
        }
    }
}
