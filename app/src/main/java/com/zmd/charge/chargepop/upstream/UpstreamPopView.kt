package com.zmd.charge.chargepop.upstream

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.os.BatteryManager
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout

/**
 * 上游适配层：把参考实现的 EndfieldHudView + HudTimeline 接到本项目里。
 *
 * 与复刻版一致，做成"岛"：**背景全透明**，HUD 贴在状态栏下方居中，
 * 不占满屏幕、不遮挡下面的内容。
 *
 * 来源：NingmengLemon/EndfieldChargingAnim（2026-10 起 MIT，其 LICENSE 注明动画移植自 zmd-charge/MIT）。
 * 保留出处即可自由使用（见同目录 README-UPSTREAM.md）。
 */
class UpstreamPopView(
    context: Context,
    level: Int,
    plugged: Int,
    capacityMah: Int,
    /** 用户主动收起时回调（上滑 / 点击）。为空则不可交互。 */
    private val onDismiss: (() -> Unit)? = null,
) : FrameLayout(context) {

    private val hud = EndfieldHudView(context, context.assets)
    val timeline = HudTimeline()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = timeline.durationMillis
        interpolator = LinearInterpolator()
        addUpdateListener { a ->
            hud.render(timeline.evaluateCharge((a.animatedValue as Float).toDouble()))
        }
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        hud.setSnapshot(
            BatterySnapshot(
                level = level,
                plugged = plugged,
                status = BatteryManager.BATTERY_STATUS_CHARGING,
                voltageUv = 0L,
                chargeFullUah = capacityMah * 1000L,
                chargeCounterRaw = capacityMah * 1000L * level / 100,
            )
        )
        val topMargin = HudMetrics.topMarginPx(context, 6)
        // 宽度铺满 View（HUD 内部按 w/560 算缩放），高度按 560:90 留足，否则 B 态会被裁
        val w = context.resources.displayMetrics.widthPixels
        val hudH = (w * 90f / 560f).toInt()  // 设计比例 560:90
        addView(
            hud,
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                hudH,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply { this.topMargin = topMargin }
        )
        animator.start()
        installDismissGesture()
        Log.i("UpstreamPop", "island start topMarginPx=" + topMargin + " hudW=" + w + " hudH=" + hudH + " durationMs=" + timeline.durationMillis)
    }

    /**
     * 收起手势：上滑或轻点立刻收起岛。
     * 只在"岛"这块矩形内生效（窗口按内容高度开、不铺满屏幕），
     * 下方区域照常落到下面的应用，不影响正常点击。
     */
    private fun installDismissGesture() {
        val callback = onDismiss ?: return
        val threshold = (24f * resources.displayMetrics.density).toInt()
        val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        var downY = 0f
        var moved = false
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downY = e.rawY; moved = false; true }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dy = downY - e.rawY
                    if (dy > touchSlop) {
                        moved = true
                        v.translationY = -dy.coerceAtMost(threshold * 3f)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val dy = downY - e.rawY
                    if (moved && dy > threshold) callback()
                    else v.animate().translationY(0f).setDuration(120).start()
                    true
                }
                android.view.MotionEvent.ACTION_CANCEL -> {
                    v.animate().translationY(0f).setDuration(120).start(); true
                }
                else -> false
            }
        }
        isClickable = true
        setOnClickListener { callback() }
    }

    val durationMillis: Long get() = timeline.durationMillis

    fun stop() {
        if (animator.isRunning) animator.cancel()
    }
}
