package com.zmd.charge.settings

import android.content.Context
import androidx.preference.PreferenceManager

object Prefs {
    fun showRemaining(c: Context) =
        PreferenceManager.getDefaultSharedPreferences(c).getBoolean("show_remaining", true)

    fun background(c: Context): String =
        PreferenceManager.getDefaultSharedPreferences(c).getString("background", "solid") ?: "solid"

    fun lowThreshold(c: Context): Int =
        PreferenceManager.getDefaultSharedPreferences(c).getInt("low_battery_threshold", 20)

    /**
     * 组件宽度覆盖值：0=自动（按桌面实测），>0=用户指定的格数。
     * 存的是 "auto" / "col4" 这类非纯数字字符串（纯数字会被 AAPT2 编译成 int，
     * 导致 ListPreference 取到 null 直接崩溃），这里同时兼容可能存在的纯数字历史值。
     */
    fun widgetColumns(c: Context): Int {
        val v = PreferenceManager.getDefaultSharedPreferences(c)
            .getString("widget_columns", "auto") ?: "auto"
        val digits = if (v.startsWith("col")) v.substring(3) else v
        return digits.toIntOrNull()?.coerceIn(0, 8) ?: 0
    }

    /** 岛屿不透明度 30..100（%），默认 100。 */
    fun chargePopAlpha(c: Context): Int {
        val v = PreferenceManager.getDefaultSharedPreferences(c).getInt("charge_pop_alpha", 100)
        return v.coerceIn(30, 100)
    }

    /** true=插电时弹出充电动画（依赖前台服务常驻）。 */
    fun chargePop(c: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(c).getBoolean("charge_pop", false)

    /** true=忽略内置容量表，强制使用手填容量（机型被表误判时的逃生口）。 */
    fun forceCapacity(c: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(c).getBoolean("force_capacity", false)

    fun capacityFallback(c: Context): Int =
        PreferenceManager.getDefaultSharedPreferences(c).getString("capacity_fallback", "5500")
            ?.toIntOrNull() ?: 5500

    /**
     * 「本次插电弹岛的时间戳」——必须跨进程存活，不能用内存变量。
     *
     * 为什么持久化：守卫原本是进程内 boolean，但进程会被杀/重启（组件每 60s 唤醒、
     * 切换前台应用触发 onUpdate、系统回收都会重启进程）。一重启标志就归零，
     * rearm 又看到"正在充电"→ 再弹一次，表现就是「充电期间切换应用会莫名弹出岛」。
     *
     * 存时间戳而不是布尔，是为了兜住「拔电时进程已死、收不到广播」的情况：
     * 否则标志永远为 true，下次插电就再也不弹了。超过过期窗口自动视为新一轮。
     */
    fun chargePopShownAt(c: Context): Long =
        PreferenceManager.getDefaultSharedPreferences(c).getLong("charge_pop_shown_at", 0L)

    fun setChargePopShownAt(c: Context, at: Long) {
        try {
            PreferenceManager.getDefaultSharedPreferences(c).edit()
                .putLong("charge_pop_shown_at", at).apply()
        } catch (_: Throwable) {}
    }

    /** 清除"本次已弹"记录（拔电时调用，表示进入新一轮插电周期）。 */
    fun clearChargePopShown(c: Context) = setChargePopShownAt(c, 0L)
}
