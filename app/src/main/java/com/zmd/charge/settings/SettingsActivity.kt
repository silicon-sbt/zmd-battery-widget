package com.zmd.charge.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import com.zmd.charge.LiveService
import com.zmd.charge.R
import com.zmd.charge.chargepop.ChargePop
import com.zmd.charge.chargepop.ChargePopOverlay
import com.zmd.charge.log.LogActivity
import com.zmd.charge.log.LogFile
import com.zmd.charge.widget.BatteryWidgetProvider
import com.zmd.charge.widget.CapacityStore
import com.zmd.charge.widget.DeviceCapacity
import com.zmd.charge.widget.WidgetMetrics

/**
 * 设置页：不用 androidx.preference，全部自绘。
 *
 * 为什么放弃偏好框架：它的行布局把字号写死成平台属性 ?android:attr/textAppearanceLarge
 * （22sp），改主题、改 style、改 titleTextAppearance 都无效，最后只能整份替换布局文件，
 * 而且 SeekBarPreference 还要求行布局里必须带它自己的 seekbar_value，一换就 NPE。
 * 与其跟它搏斗，不如自己用 LinearLayout 拼——分组卡片、行高、字号、状态文案全可控。
 *
 * 组织原则：卡片分组，每组 3~5 行；每行标题一句话，摘要只留真正需要解释的那半句。
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var content: LinearLayout
    private lateinit var sp: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())
    private var checking = false

    /** key -> 行摘要 / 行右侧值，onResume 时统一刷新。 */
    private val summaryViews = HashMap<String, TextView>()
    private val valueViews = HashMap<String, TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        // NoActionBar + edge-to-edge：把状态栏高度补在根布局上，
        // 这样滚动内容不会钻到状态栏底下（补在头部没用，滚起来照样压上去）
        val sbId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val sbH = if (sbId > 0) resources.getDimensionPixelSize(sbId) else (24 * resources.displayMetrics.density).toInt()
        findViewById<View>(android.R.id.content).setPadding(0, sbH, 0, 0)
        sp = PreferenceManager.getDefaultSharedPreferences(this)
        content = findViewById(R.id.settings_content)

        buildHeader()
        buildWidgetSection()
        buildCapacitySection()
        buildChargePopSection()
        buildBackgroundSection()
        buildAboutSection()

        startServiceIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        // 任一"需要常驻"的开关开着，就顺手把服务拉起来（重装 / 被杀后自愈）
        if (sp.getBoolean("live_service", false) || sp.getBoolean("charge_pop", false)) {
            try {
                ContextCompat.startForegroundService(this, Intent(this, LiveService::class.java))
            } catch (t: Throwable) {
                LogFile.e("Settings", "拉起前台服务失败", t)
            }
        }
    }

    // ==================== 搭界面 ====================

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildHeader() {
        content.addView(layoutInflater.inflate(R.layout.settings_header, content, false))
    }

    /** 开一个卡片分组，返回卡片容器。 */
    private fun beginSection(title: String): LinearLayout {
        val sectionHeader = layoutInflater.inflate(R.layout.item_section, content, false)
        sectionHeader.findViewById<TextView>(R.id.section_title).text = title
        content.addView(sectionHeader)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.bg_card)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(16); marginEnd = dp(16) }
            clipToOutline = true
        }
        content.addView(card)
        return card
    }

    /** 收尾：隐藏最后一行底部的分隔线。 */
    private fun endSection(card: LinearLayout) {
        if (card.childCount == 0) return
        card.getChildAt(card.childCount - 1).findViewById<View>(R.id.row_divider)?.visibility = View.GONE
    }

    private fun inflateRow(card: LinearLayout, layout: Int): View {
        val row = layoutInflater.inflate(layout, card, false)
        card.addView(row)
        return row
    }

    private fun bindTitleSummary(row: View, title: String, summary: String?) {
        row.findViewById<TextView>(R.id.row_title).text = title
        val sum = row.findViewById<TextView>(R.id.row_summary)
        if (summary.isNullOrBlank()) sum.visibility = View.GONE else sum.text = summary
    }

    /**
     * 开关行。
     * @param onToggle 切换后的副作用（启停服务、权限申请等）
     */
    private fun addSwitch(
        card: LinearLayout,
        key: String,
        title: String,
        summary: String?,
        default: Boolean = false,
        onToggle: ((Boolean) -> Unit)? = null,
    ) {
        val row = inflateRow(card, R.layout.item_row_switch)
        bindTitleSummary(row, title, summary)
        val sw = row.findViewById<SwitchCompat>(R.id.row_switch)
        sw.isChecked = sp.getBoolean(key, default)
        sw.setOnCheckedChangeListener { _, checked ->
            sp.edit().putBoolean(key, checked).apply()
            LogFile.i("Settings", "设置变更 key=" + key + " -> " + checked)
            onToggle?.invoke(checked)
            BatteryWidgetProvider.refresh(this)
        }
        summaryViews[key] = row.findViewById(R.id.row_summary)
    }

    /**
     * 可点行：右侧显示当前值（可选）+ 箭头。valueProvider 为 null 时只显示标题/摘要。
     */
    private fun addAction(
        card: LinearLayout,
        key: String,
        title: String,
        summary: String?,
        valueProvider: (() -> String)? = null,
        onClick: () -> Unit,
    ) {
        val row = inflateRow(card, R.layout.item_row_value)
        bindTitleSummary(row, title, summary)
        val value = row.findViewById<TextView>(R.id.row_value)
        if (valueProvider == null) {
            value.visibility = View.GONE
        } else {
            value.text = valueProvider()
            valueViews[key] = value
        }
        row.findViewById<View>(R.id.row_click).setOnClickListener { onClick() }
        summaryViews[key] = row.findViewById(R.id.row_summary)
    }

    /** 滑杆行。 */
    private fun addSlider(
        card: LinearLayout,
        key: String,
        title: String,
        summary: String?,
        min: Int,
        max: Int,
        default: Int,
        onChange: ((Int) -> Unit)? = null,
    ) {
        val row = inflateRow(card, R.layout.item_row_slider)
        bindTitleSummary(row, title, summary)
        val valueText = row.findViewById<TextView>(R.id.row_value)
        val seek = row.findViewById<SeekBar>(R.id.row_seek)
        val current = sp.getInt(key, default).coerceIn(min, max)
        seek.max = max - min
        seek.progress = current - min
        valueText.text = current.toString()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress + min
                valueText.text = v.toString()
                if (fromUser) {
                    sp.edit().putInt(key, v).apply()
                    onChange?.invoke(v)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                BatteryWidgetProvider.refresh(this@SettingsActivity)
            }
        })
        summaryViews[key] = row.findViewById(R.id.row_summary)
        valueViews[key] = valueText
    }

    // ==================== 各组内容 ====================

    private fun buildWidgetSection() {
        val card = beginSection("组件")

        addSwitch(card, "show_remaining", "显示剩余容量", "在组件上显示当前剩余电量 (mAh)", true)

        addAction(
            card, "widget_columns", "组件宽度",
            "不填自动按桌面宽度铺满",
            valueProvider = { columnLabel() }
        ) { pickColumns() }

        addAction(
            card, "background", "组件背景",
            null,
            valueProvider = { if (Prefs.background(this) == "transparent") "透明" else "实心" }
        ) { pickBackground() }

        addSlider(
            card, "low_battery_threshold", "低电量阈值",
            "低于此电量时文字变红", 5, 40, 20
        ) { BatteryWidgetProvider.refresh(this) }

        endSection(card)
    }

    private fun buildCapacitySection() {
        val card = beginSection("容量")

        addAction(
            card, "capacity_fallback", "标称容量",
            "未识别到机型时用这个值；填实际满充容量可校准剩余 mAh",
            valueProvider = { DeviceCapacity.lookup(this).toString() + " mAh" }
        ) { editCapacity() }

        addSwitch(card, "force_capacity", "始终使用上方数值", "忽略内置与云端容量表", false)

        addAction(
            card, "capacity_update", "容量表更新",
            capacityBrief()
        ) { refreshCapacityTable() }

        endSection(card)
    }

    private fun buildChargePopSection() {
        val card = beginSection("插电动画")

        addSwitch(card, "charge_pop", "插电弹出电量岛", "插上充电器时在状态栏下方浮出", false) { on ->
            toggleChargePop(on)
        }

        addSlider(
            card, "charge_pop_alpha", "不透明度",
            null, 30, 100, 100
        ) { BatteryWidgetProvider.refresh(this) }

        addAction(card, "preview_charge_pop", "预览动画", null) {
            ChargePop.showNow(this)
        }

        addAction(
            card, "overlay_perm", "悬浮窗权限",
            "不授权则岛只在应用内可见"
        ) { openOverlayPermission() }

        endSection(card)
    }

    private fun buildBackgroundSection() {
        val card = beginSection("后台")

        addSwitch(card, "live_service", "实时刷新", "常驻静默通知，毫秒级刷新组件", false) { on ->
            toggleLiveService(on)
        }

        addAction(card, "keepalive_check", "后台保活自检", keepaliveBrief()) {
            showKeepaliveDialog()
        }

        addAction(card, "battery_opt", "电池优化", batteryOptSummary()) { requestBatteryOptExemption() }

        addAction(card, "high_usage", "后台高耗电管理", "系统的冻结开关，插电不弹岛多半卡在这") {
            openHighUsage()
        }

        addAction(card, "autostart", "应用详情 / 自启动", "在系统设置里允许自启动与后台运行") {
            openAppDetails()
        }

        endSection(card)
    }

    private fun buildAboutSection() {
        val card = beginSection("关于")

        addAction(card, "open_log", "运行日志", LogFile.summary()) {
            try {
                startActivity(Intent(this, LogActivity::class.java))
            } catch (_: Throwable) {}
        }

        addAction(card, "check_update", "检查更新", "点此检查是否有新版本") {
            runUpdateCheck(manual = true)
        }

        endSection(card)
    }

    // ==================== 状态刷新 ====================

    private fun refreshStatus() {
        try {
            summaryViews["capacity_update"]?.text = capacityBrief()
            summaryViews["keepalive_check"]?.text = keepaliveBrief()
            summaryViews["battery_opt"]?.text = batteryOptSummary()
            summaryViews["open_log"]?.text = LogFile.summary()
            valueViews["capacity_fallback"]?.text = DeviceCapacity.lookup(this).toString() + " mAh"
            valueViews["widget_columns"]?.text = columnLabel()
            valueViews["background"]?.text = if (Prefs.background(this) == "transparent") "透明" else "实心"
        } catch (t: Throwable) {
            LogFile.e("Settings", "刷新状态失败", t)
        }
        runUpdateCheck(manual = false)
    }

    /** 保活自检的短结论：细节留给点进去的弹窗，行里只说有没有风险。 */
    private fun keepaliveBrief(): String = try {
        val ignoring = BackgroundGuard.ignoringBatteryOptimizations(this)
        val bucket = BackgroundGuard.standbyBucket(this)
        if (!ignoring || bucket >= 40) "有被系统冻结的风险" else "状态正常"
    } catch (_: Throwable) {
        "点此检查"
    }

    /** 容量表摘要：只留条数与更新时间，去掉版本号和括注。 */
    private fun capacityBrief(): String = try {
        val d = CapacityStore.describe(this)
        val n = Regex("(\\d+)\\s*条").find(d)?.value
        val t = Regex("(\\d{2}-\\d{2} \\d{2}:\\d{2})").find(d)?.value
        listOfNotNull(n, t).joinToString(" · ").ifBlank { d }
    } catch (_: Throwable) {
        "点此更新"
    }

    private fun batteryOptSummary(): String {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return if (pm.isIgnoringBatteryOptimizations(packageName)) "已允许后台运行"
        else "未允许，点此授权"
    }

    private fun columnLabel(): String {
        val raw = sp.getString("widget_columns", "auto") ?: "auto"
        val n = if (raw.startsWith("col")) raw.substring(3).toIntOrNull() else null
        return if (n == null || n <= 0) "自动" else n.toString() + " 格"
    }

    // ==================== 交互 ====================

    private fun pickColumns() {
        val labels = arrayOf("自动", "1 格", "2 格", "3 格", "4 格", "5 格", "6 格")
        val values = arrayOf("auto", "col1", "col2", "col3", "col4", "col5", "col6")
        val current = sp.getString("widget_columns", "auto") ?: "auto"
        val idx = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this, R.style.Theme_ZmdCharge_Dialog)
            .setTitle("组件宽度")
            .setSingleChoiceItems(labels, idx) { dialog, which ->
                sp.edit().putString("widget_columns", values[which]).apply()
                valueViews["widget_columns"]?.text = columnLabel()
                BatteryWidgetProvider.refresh(this)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickBackground() {
        val labels = arrayOf("实心", "透明")
        val values = arrayOf("solid", "transparent")
        val idx = if (Prefs.background(this) == "transparent") 1 else 0
        AlertDialog.Builder(this, R.style.Theme_ZmdCharge_Dialog)
            .setTitle("组件背景")
            .setSingleChoiceItems(labels, idx) { dialog, which ->
                sp.edit().putString("background", values[which]).apply()
                valueViews["background"]?.text = labels[which]
                BatteryWidgetProvider.refresh(this)
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun editCapacity() {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(DeviceCapacity.lookup(this@SettingsActivity).toString())
            setSelection(text.length)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            // 弹窗是深底，输入框必须显式给亮色文字，否则默认黑字看不见
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_tertiary))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(context, R.color.accent_yellow_green)
            )
            androidx.core.content.res.ResourcesCompat.getFont(context, R.font.harmonyos_sans_sc_regular)
                ?.let { typeface = it }
        }
        AlertDialog.Builder(this, R.style.Theme_ZmdCharge_Dialog)
            .setTitle("标称容量 (mAh)")
            .setView(android.widget.FrameLayout(this).apply {
                setPadding(dp(20), dp(4), dp(20), dp(4))
                addView(input, android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                ))
            })
            .setPositiveButton("保存") { _, _ ->
                val v = input.text.toString().trim().toIntOrNull()
                if (v == null || v !in 500..30000) {
                    Toast.makeText(this, "请输入 500~30000 之间的数字", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                // 手填即视为"以我为准"，顺手把开关打开，省得再教一次
                sp.edit().putString("capacity_fallback", v.toString())
                    .putBoolean("force_capacity", true).apply()
                valueViews["capacity_fallback"]?.text = v.toString() + " mAh"
                BatteryWidgetProvider.refresh(this)
                LogFile.i("Settings", "手填容量 " + v + " mAh，已自动切换为手填优先")
                Toast.makeText(this, "已改用 " + v + " mAh", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshCapacityTable() {
        try {
            CapacityStore.refreshAsync(this, force = true)
            Toast.makeText(this, "正在更新容量表…", Toast.LENGTH_SHORT).show()
            handler.postDelayed({
                summaryViews["capacity_update"]?.text = CapacityStore.describe(this)
            }, 5000)
        } catch (t: Throwable) {
            LogFile.e("Settings", "更新容量表失败", t)
        }
    }

    private fun openOverlayPermission() {
        try {
            startActivity(ChargePopOverlay.requestPermissionIntent(this))
        } catch (t: Throwable) {
            Toast.makeText(this, "打开悬浮窗授权页失败，请到系统设置里手动允许", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showKeepaliveDialog() {
        BackgroundGuard.logState(this)
        val desc = BackgroundGuard.describe(this)
        AlertDialog.Builder(this, R.style.Theme_ZmdCharge_Dialog)
            .setTitle("后台保活自检")
            .setMessage(desc)
            .setPositiveButton("去开启白名单") { _, _ ->
                try {
                    startActivity(BackgroundGuard.batteryOptIntent(this))
                } catch (t: Throwable) {
                    try {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Throwable) {}
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun requestBatteryOptExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "已允许后台运行", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + packageName)))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {}
        }
    }

    private fun openHighUsage() {
        if (BackgroundGuard.isVivoFamily()) {
            try {
                startActivity(BackgroundGuard.vivoHighUsageIntent())
                return
            } catch (t: Throwable) {
                LogFile.e("Guard", "打开后台高耗电管理失败，回落通用设置", t)
            }
        }
        AlertDialog.Builder(this, R.style.Theme_ZmdCharge_Dialog)
            .setTitle("后台高耗电管理")
            .setMessage(
                "你的机型不是 vivo/iQOO，或没有这个页面。\n\n" +
                    "通用做法：在系统设置里找到本应用，把「电池」设为「不限制」，并允许「自启动」。"
            )
            .setPositiveButton("去应用详情") { _, _ -> openAppDetails() }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
        } catch (_: Exception) {}
    }

    // ==================== 服务开关 ====================

    private fun toggleLiveService(on: Boolean) {
        if (on) {
            ensureNotificationPermission(101)
            try {
                ContextCompat.startForegroundService(this, Intent(this, LiveService::class.java))
            } catch (_: Throwable) {}
            Toast.makeText(this, "已开启实时刷新", Toast.LENGTH_SHORT).show()
        } else {
            // 插电动画也挂在同一个服务上，别一起关掉
            if (!Prefs.chargePop(this)) {
                try { stopService(Intent(this, LiveService::class.java)) } catch (_: Throwable) {}
            }
            Toast.makeText(this, "已关闭实时刷新", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleChargePop(on: Boolean) {
        if (on) {
            ensureNotificationPermission(102)
            try {
                ContextCompat.startForegroundService(this, Intent(this, LiveService::class.java))
            } catch (_: Throwable) {}
            Toast.makeText(this, "已开启：插电时弹出电量岛", Toast.LENGTH_SHORT).show()
        } else {
            if (!sp.getBoolean("live_service", false)) {
                try { stopService(Intent(this, LiveService::class.java)) } catch (_: Throwable) {}
            }
            Toast.makeText(this, "已关闭插电动画", Toast.LENGTH_SHORT).show()
        }
    }

    private fun ensureNotificationPermission(reqCode: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), reqCode)
        }
    }

    private fun startServiceIfNeeded() {
        if (sp.getBoolean("live_service", false)) {
            try {
                ContextCompat.startForegroundService(this, Intent(this, LiveService::class.java))
            } catch (_: Throwable) {}
        }
    }

    // ==================== 检查更新 ====================

    private fun runUpdateCheck(manual: Boolean) {
        if (checking) return
        checking = true
        Thread {
            val info = UpdateChecker.check()
            val current = UpdateChecker.currentVersion(this)
            handler.post {
                checking = false
                val sum = summaryViews["check_update"]
                when {
                    info == null -> sum?.text = if (manual) "检查失败，请检查网络" else "点此检查是否有新版本"
                    UpdateChecker.isNewer(info.latest, current) -> {
                        sum?.text = "有新版本 v" + info.latest + "，点此更新"
                        if (manual) showUpdateDialog(info)
                    }
                    else -> sum?.text = "已是最新 v" + current
                }
            }
        }.start()
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        AlertDialog.Builder(this, R.style.Theme_ZmdCharge_Dialog)
            .setTitle("发现新版本 v" + info.latest)
            .setMessage(info.notes.ifBlank { "有新版本可用" })
            .setPositiveButton("去下载") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.url)))
            }
            .setNegativeButton("稍后", null)
            .show()
    }
}
