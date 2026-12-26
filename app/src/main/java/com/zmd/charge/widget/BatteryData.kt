package com.zmd.charge.widget

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.zmd.charge.settings.Prefs

data class BatterySnapshot(
    val percent: Int,
    val charging: Boolean,
    val remainingMah: Int,
    /** 满充容量：优先取实际值（随电池老化变化），读不到时回落标称容量 */
    val fullMah: Int
)

object BatteryData {
    private const val SYSFS = "/sys/class/power_supply/battery"

    /**
     * 实际满充容量（mAh）。
     *
     * 系统百分比是相对「当前实际满充容量」算的，而电池用久了会衰减：实际满充容量通常
     * 比标称容量低几个百分点（实测 V2403A 约 5%）。如果一直拿标称容量去乘百分比，
     * 剩余 mAh 就会系统性偏高 —— 用户看到的就是"差 5%"。
     *
     * 所以优先读 sysfs 的 charge_full（电量岛那边本来就读它，两边这样才对得上）。
     * 单位是 µAh；若读不到、或数值明显不合理（不在标称的 70%~115%），回落到标称容量。
     * 用户手动强制了标称容量时尊重用户输入。
     */
    private fun actualFullMah(context: Context, nominal: Int): Int {
        if (nominal <= 0 || Prefs.forceCapacity(context)) return nominal
        val uah = runCatching {
            java.io.File(SYSFS, "charge_full").readText().trim().toLong()
        }.getOrDefault(-1L)
        if (uah <= 0) return nominal
        val mah = (uah / 1000).toInt()
        return if (mah in (nominal * 70 / 100)..(nominal * 115 / 100)) mah else nominal
    }

    /**
     * @param chargingOverride 非空时强制使用该充电状态。
     *   用于插拔电广播到达瞬间（此时 sticky 电量广播可能还没更新，会读到旧状态导致响应迟滞）。
     */
    fun read(context: Context, chargingOverride: Boolean? = null): BatterySnapshot {
        val design = actualFullMah(context, DeviceCapacity.lookup(context))

        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        var percent = 0
        var charging = false
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) percent = (level * 100 / scale).coerceIn(0, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
        }
        if (chargingOverride != null) charging = chargingOverride

        // 剩余容量：以「满充容量 × 百分比」为基准值
        val expected = design * percent / 100
        var remaining = expected

        // 若有更准的实测值（CHARGE_COUNTER），在合理区间内采用。
        //
        // 为什么不再用"固定 ±25% 才算数"：那样一旦实测值与基准偏差稍大就被整段丢弃，
        // 而双电芯机型（如 Neo9S Pro+ 5500mAh）常把 counter 报成单芯值（≈2750），
        // 会被误判为不合理而回落到纯推算。这里改成：
        //   ① counter 报的是完整容量 → 直接采用；
        //   ② counter 约为一半 → 判定为单芯报数，乘 2 后采用；
        //   ③ 两者都对不上 → 才回落到推算值。
        // 判据要落在「反推满容量」上，不能只看剩余值接不接近 ——
        // 实测踩坑：67% 时 counter 报 1410mAh（单芯），×2=2820 恰好落在
        // 「推算值 3685 的 ±35%」区间里，于是被误采纳，显示 2820/5500（=51%），与 67% 自相矛盾。
        // 换成反推：满容量 = counter / percent × 100，只有它接近设计容量才说明口径可用。
        try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            if (counter != Int.MIN_VALUE && counter > 0 && percent in 5..99 && design > 0) {
                val measured = counter / 1000              // µAh -> mAh
                fun plausible(mah: Int): Boolean {
                    val impliedFull = mah * 100 / percent  // 反推满容量
                    return impliedFull in (design * 85 / 100)..(design * 120 / 100)
                }
                remaining = when {
                    plausible(measured) -> measured
                    plausible(measured * 2) -> measured * 2   // 双电芯只报单芯
                    else -> expected                          // 口径都对不上：信系统百分比
                }.coerceIn(0, design)
            }
        } catch (_: Throwable) {}

        return BatterySnapshot(percent, charging, remaining, design)
    }

    fun isCharging(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (intent != null) {
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            return status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
        }
        return false
    }
}
