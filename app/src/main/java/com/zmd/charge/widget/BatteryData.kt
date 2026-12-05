package com.zmd.charge.widget

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

data class BatterySnapshot(
    val percent: Int,
    val charging: Boolean,
    val remainingMah: Int,
    val designMah: Int
)

object BatteryData {
    /**
     * @param chargingOverride 非空时强制使用该充电状态。
     *   用于插拔电广播到达瞬间（此时 sticky 电量广播可能还没更新，会读到旧状态导致响应迟滞）。
     */
    fun read(context: Context, chargingOverride: Boolean? = null): BatterySnapshot {
        val design = DeviceCapacity.lookup(context)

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

        // 剩余容量：以「设计容量 × 百分比」为基准值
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
        try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val counter = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            if (counter != Int.MIN_VALUE && counter > 0) {
                val measured = counter / 1000          // µAh -> mAh
                val singleHalf = measured * 2          // 双电芯只报单芯时的完整值
                remaining = when {
                    // 完整口径：与推算值接近（±35%）
                    expected > 0 && measured in (expected * 65 / 100)..(expected * 135 / 100) -> measured
                    // 单芯口径：翻倍后与推算值接近
                    expected > 0 && singleHalf in (expected * 65 / 100)..(expected * 135 / 100) -> singleHalf
                    // 都不像：信推算值（百分比本身来自系统，最可靠）
                    else -> expected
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
