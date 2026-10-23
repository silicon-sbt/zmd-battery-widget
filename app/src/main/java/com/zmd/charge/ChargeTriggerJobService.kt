package com.zmd.charge

import android.app.job.JobParameters
import android.app.job.JobService
import com.zmd.charge.log.LogFile
import com.zmd.charge.widget.BatteryWidgetProvider

/**
 * JobScheduler 充电唤醒任务：system_server 判定"正在充电"时拉起本组件，
 * 从而绕过"进程被厂商冻结=收不到插电广播"的死结。
 *
 * 触发流程：充电接通 → JobSchedulerService 判定充电约束满足 → 拉起本服务进程 →
 * onStartJob → Keepalive.onWakeFromJob（重注册广播 + 检测"正在充电则补弹岛"）+ 刷新组件。
 *
 * 说明：充电动画的真正触发在 Keepalive.onChargeConnected（不依赖本任务）——
 * 本任务只是当动态广播因进程被冻结而收不到时，靠 system_server 拉起进程补播。
 * 厂商可能延迟数秒～数十秒触发，但总好过完全收不到。
 */
class ChargeTriggerJobService : JobService() {

    override fun onStartJob(params: JobParameters?): Boolean {
        LogFile.i("Job", "充电任务触发（system_server 拉起进程）")
        try {
            // 不在这里重排 Job（理由见 Keepalive.onWakeFromJob 的 KDoc）
            Keepalive.onWakeFromJob(this)
            // 不在这里 refresh 组件：BatteryWidgetProvider 的 60 秒周期闹钟最多 60s 内会刷，
            // 这里再全量重绘一次是重复的 sticky 读 + 容量表扫描 + RemoteViews 构建
        } catch (t: Throwable) {
            LogFile.e("Job", "充电任务执行失败", t)
        }
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        return false  // 不重试
    }
}
