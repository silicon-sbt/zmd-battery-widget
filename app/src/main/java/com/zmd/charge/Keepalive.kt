package com.zmd.charge

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.zmd.charge.chargepop.ChargePop
import com.zmd.charge.log.LogFile
import com.zmd.charge.settings.Prefs
import com.zmd.charge.widget.BatteryData

/**
 * 把「插电弹岛」从「依赖前台服务常驻」里解放出来，并尽量减轻冻结带来的影响。
 *
 * 背景：国产 ROM（尤其 vivo/OriginOS）会冻结静置进程，冻结期间广播收不到。
 * 真机实测（V2403A / OriginOS 6）结论：
 *  - 冻结中 ACTION_POWER_CONNECTED 会被 DEFERRED 挂起，收不到；
 *  - 冻结中 JobScheduler 即使 cmd jobscheduler run -f 强推，进程也不执行；
 *  - 一旦解冻（打开 App / 点组件），广播与 Job 立刻恢复正常。
 * 所以 JobScheduler 不是"免疫冻结"的通道，它的价值是在【未冻结】时兜底、
 * 以及在【刚解冻】时立刻恢复武装。
 *
 * 本类做三件事：
 *  1. 动态 ACTION_POWER_CONNECTED：进程活着时秒级响应插电（主路径）。
 *  2. JobScheduler 充电周期任务：未冻结时提供周期性兜底唤醒。
 *  3. rearm() 自愈：挂到所有能进进程的入口（开 App / 开机 / 点组件 / Job onStart /
 *     前台服务启动），每次进来都重新武装，幂等。
 */
object Keepalive {

    /** 周期性兜底任务：系统托管（充电时每 15 分钟给一次拉起机会）。 */
    private const val JOB_ID_PERIODIC = 1002
    private const val PERIODIC_INTERVAL_MS = 15 * 60 * 1000L
    private const val SETTLE_DELAY_MS = 3600L   // 息屏插电时避让系统充电动画
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 插拔电监听接收器（弹岛）。进程活着时动态注册即可，不依赖前台服务。 */
    private var powerReceiver: BroadcastReceiver? = null

    /**
     * 最近一次收到"拔电"广播的时刻。
     * 用途：拔电后 sticky BATTERY_CHANGED 可能还滞后报"充电中"，
     * 若此时某个入口（组件刷新/Job 唤醒）调 rearm，会误补弹一次岛。
     * 拔电后 DISCONNECT_GUARD_MS 内一律不补播。
     */
    private var lastDisconnectAt = 0L
    private const val DISCONNECT_GUARD_MS = 8_000L

    /** 息屏插电时排队等待弹出的任务；拔电或重复插电时要能取消，否则会在错误时机弹出来。 */
    private var pendingSettlePop: Runnable? = null

    /** 统一自愈入口：所有唤醒路径都调它，幂等。 */
    fun rearm(context: Context) {
        registerPower(context)      // 广播武装（进程活着才能收）
        schedulePeriodic(context)   // 周期性充电任务（未冻结时兜底）
        catchUpPopup(context, "rearm")   // 已在充电则补弹一次（解冻自愈后不必等下次插拔）
    }

    /**
     * 兜底补播：若当前正在充电且不在拔电冷却窗内，补弹一次岛。
     *
     * 用于所有"进程被重新唤醒"的入口（rearm / Job 唤醒）——
     * 解冻自愈后不必等用户下一次插拔。多个入口共用同一个一次性闸，避免连弹。
     */
    private fun catchUpPopup(context: Context, from: String) {
        // 先查最廉价的进程内闸/时间闸，再读 prefs 与电池状态 ——
        // 后两者都是 binder 往返，而绝大多数调用会在这里就被挡掉。
        if (isRearmPopupDone() || justDisconnected()) return
        try {
            if (Prefs.chargePop(context) && BatteryData.isCharging(context)) {
                if (markRearmPopupOnce()) {
                    LogFile.i("Keepalive", from + "：当前正在充电，补播一次插电动画")
                    ChargePop.show(context)
                }
            }
        } catch (t: Throwable) {
            LogFile.e("Keepalive", from + " 补播失败", t)
        }
    }

    /** rearm 补播闸：同一进程内只允许补播一次，避免多入口并发连弹。 */
    private var rearmPopupDone = false

    @Synchronized
    private fun isRearmPopupDone(): Boolean = rearmPopupDone

    @Synchronized
    private fun markRearmPopupOnce(): Boolean {
        if (rearmPopupDone) return false
        rearmPopupDone = true
        return true
    }

    /** 取消还在排队的延后弹岛。 */
    private fun cancelPendingPop() {
        pendingSettlePop?.let { mainHandler.removeCallbacks(it) }
        pendingSettlePop = null
    }

    /** 拔电后短时间内禁止补播（sticky 广播滞后会把"已拔电"误读成"充电中"）。 */
    @Synchronized
    private fun justDisconnected(): Boolean =
        lastDisconnectAt != 0L && SystemClock.elapsedRealtime() - lastDisconnectAt < DISCONNECT_GUARD_MS

    @Synchronized
    private fun resetRearmPopupGate() {
        rearmPopupDone = false
    }

    /**
     * 被 JobScheduler 唤醒时的入口：只重新武装广播 + 必要时补弹岛。
     * 刻意【不重排 any Job】—— 周期任务由系统自动重复触发，在这里重排会造成
     * "充电约束已满足→立刻再触发→再重排"的 hot loop（实测每秒数次）。
     */
    fun onWakeFromJob(context: Context) {
        registerPower(context)
        catchUpPopup(context, "Job 唤醒")
    }

    /** 插电事件统一入口（动态广播触发，真插电）。 */
    fun onChargeConnected(context: Context) {
        if (!Prefs.chargePop(context)) return
        // 真插电已经要播了，占住补播闸，避免紧接着 rearm/Job 因"正在充电"再补一次
        markRearmPopupOnce()
        LogFile.i("Keepalive", "插电事件到达，开始弹岛")
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            if (pm?.isInteractive != false) {
                ChargePop.show(context)
            } else {
                // 息屏插电：系统先播自己的充电动画（OriginOS FlashCharge 圆环盖住整屏），
                // 延后 3.6s 再弹，否则会被压在下面看不见。
                LogFile.i("Keepalive", "息屏插电，动画延后 " + SETTLE_DELAY_MS + "ms")
                cancelPendingPop()
                val task = Runnable { pendingSettlePop = null; ChargePop.show(context) }
                pendingSettlePop = task
                mainHandler.postDelayed(task, SETTLE_DELAY_MS)
            }
        } catch (t: Throwable) {
            LogFile.e("Keepalive", "插电弹岛失败", t)
        }
    }

    // ---------- 广播武装 ----------

    @Synchronized
    private fun registerPower(context: Context) {
        if (powerReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_POWER_CONNECTED -> {
                        LogFile.i("Keepalive", "收到插电广播")
                        onChargeConnected(c)
                    }
                    Intent.ACTION_POWER_DISCONNECTED -> {
                        lastDisconnectAt = SystemClock.elapsedRealtime()
                        // 拔电时取消还在排队的延后弹岛（息屏插电被延后 3.6s，期间拔掉了就不该再弹）
                        cancelPendingPop()
                        // 拔电后复位补播闸：下次插电（哪怕是解冻补播）还能正常补一次
                        resetRearmPopupGate()
                        LogFile.i("Keepalive", "收到拔电广播（拔电不弹岛）")
                    }
                }
            }
        }
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            context.registerReceiver(r, f)
            powerReceiver = r
            LogFile.i("Keepalive", "插拔电广播已注册（动态）")
        } catch (t: Throwable) {
            powerReceiver = null
            LogFile.e("Keepalive", "注册插拔电广播失败", t)
        }
    }

    // ---------- JobScheduler 充电唤醒（防冻结主通道） ----------

    /** 周期性兜底：由系统托管、不会被单次执行吃掉，进程被冻死也有稳定拉起机会。 */
    fun schedulePeriodic(context: Context) {
        try {
            val js = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            if (js.getPendingJob(JOB_ID_PERIODIC) != null) return  // 幂等：已排程就不重排
            val info = JobInfo.Builder(JOB_ID_PERIODIC, ComponentName(context, ChargeTriggerJobService::class.java))
                .setRequiresCharging(true)
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setPersisted(true)   // 重启后仍在（需 RECEIVE_BOOT_COMPLETED，已有）
                .build()
            val rc = js.schedule(info)
            LogFile.i("Keepalive", "已排程周期性充电兜底任务 result=" + rc)
        } catch (t: Throwable) {
            LogFile.e("Keepalive", "排程周期性充电任务失败", t)
        }
    }
}
