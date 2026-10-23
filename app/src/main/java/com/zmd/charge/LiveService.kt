package com.zmd.charge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.zmd.charge.log.LogFile
import com.zmd.charge.settings.Prefs
import com.zmd.charge.settings.SettingsActivity
import com.zmd.charge.widget.BatteryWidgetProvider

/**
 * 前台服务：常驻以保证进程存活，并让 App 处于前台状态（广播走前台队列），
 * 从而使电量刷新稳定在毫秒级。
 * 通知为【静默】：IMPORTANCE_LOW、无声音、无震动、不显示角标。
 *
 * 插拔电广播与弹岛已统一交给 Keepalive 管理，本服务不再自己注册。
 */
class LiveService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, SettingsActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val popOn = Prefs.chargePop(this)
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("终末地电量")
            .setContentText(if (popOn) "插电动画待命" else "实时刷新中")
            .setSmallIcon(R.drawable.ic_bolt)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            LogFile.i("Service", "前台服务已启动（静默通知），插电动画=" + popOn)
        } catch (t: Throwable) {
            LogFile.e("Service", "startForeground 失败", t)
        }
        // 不在这里调 rearm —— onStartCommand 必然紧跟 onCreate，统一在那边武装一次即可
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LogFile.i("Service", "onStartCommand flags=" + flags)
        BatteryWidgetProvider.refresh(this)
        Keepalive.rearm(this)  // 启动服务也从这里武装（幂等）
        return START_STICKY
    }

    override fun onDestroy() {
        LogFile.i("Service", "前台服务已停止")
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(CHANNEL_ID, "实时刷新", NotificationManager.IMPORTANCE_LOW)
                ch.setShowBadge(false)
                ch.setSound(null, null)
                ch.enableVibration(false)
                ch.lockscreenVisibility = Notification.VISIBILITY_SECRET
                nm.createNotificationChannel(ch)
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "zmd_live"
        const val NOTIF_ID = 1001
    }
}
