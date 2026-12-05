package com.zmd.charge.log

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.zmd.charge.R

/** 运行日志查看器：可分享 / 复制 / 清空，方便把现场证据发回来定位问题。 */
class LogActivity : AppCompatActivity() {

    private lateinit var logText: TextView
    private lateinit var logMeta: TextView
    private lateinit var scroller: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_log)

        logText = findViewById(R.id.log_text)
        logMeta = findViewById(R.id.log_meta)
        scroller = findViewById(R.id.log_scroll)

        findViewById<TextView>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<TextView>(R.id.btn_refresh).setOnClickListener { load() }
        findViewById<TextView>(R.id.btn_share).setOnClickListener { share() }
        findViewById<TextView>(R.id.btn_copy).setOnClickListener { copyToClipboard() }
        findViewById<TextView>(R.id.btn_export).setOnClickListener { exportFile() }
        findViewById<TextView>(R.id.btn_clear).setOnClickListener { confirmClear() }

        load()
    }

    private fun load() {
        try {
            logText.text = LogFile.read()
        } catch (t: Throwable) {
            logText.text = "读取日志失败：" + t.message
        }
        logMeta.text = "共 " + LogFile.lineCount() + " 行 · " + (LogFile.sizeBytes() / 1024) + " KB"
        Handler(Looper.getMainLooper()).post {
            try { scroller.fullScroll(ScrollView.FOCUS_DOWN) } catch (_: Throwable) {}
        }
    }

    private fun body(): String = try { LogFile.read() } catch (t: Throwable) { "日志不可用" }

    private fun share() {
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "终末地电量 · 运行日志")
                putExtra(Intent.EXTRA_TEXT, body())
            }
            startActivity(Intent.createChooser(send, "分享日志"))
        } catch (t: Throwable) {
            Toast.makeText(this, "分享失败：" + t.message, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 导出成 .txt 文件再分享。
     *
     * 为什么不直接 ACTION_SEND 纯文本：Intent 的文本有大小上限（约 96KB 起会被系统截断），
     * 真正的长日志会被静默砍掉，而用户以为拿到了完整证据。走文件就没有这个问题。
     */
    private fun exportFile() {
        try {
            val src = java.io.File(filesDir, "zmd-log.txt")
            if (!src.exists() || src.length() == 0L) {
                Toast.makeText(this, "暂无日志可导出", Toast.LENGTH_SHORT).show()
                return
            }
            // 复制成带时间戳的副本，避免分享过程中日志继续写、对方拿到半截文件
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                .format(java.util.Date())
            val outDir = java.io.File(cacheDir, "export").apply { mkdirs() }
            val out = java.io.File(outDir, "zmd-log-" + stamp + ".txt")
            src.copyTo(out, overwrite = true)

            val uri = androidx.core.content.FileProvider.getUriForFile(
                this, packageName + ".fileprovider", out
            )
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "终末地电量 · 运行日志 " + stamp)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "导出日志"))
            LogFile.i("Log", "已导出日志：" + out.name + " (" + out.length() + " 字节)")
        } catch (t: Throwable) {
            Toast.makeText(this, "导出失败：" + t.message, Toast.LENGTH_SHORT).show()
            LogFile.e("Log", "导出日志失败", t)
        }
    }

    private fun copyToClipboard() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("zmd-log", body()))
            Toast.makeText(this, "日志已复制到剪贴板", Toast.LENGTH_SHORT).show()
        } catch (t: Throwable) {
            Toast.makeText(this, "复制失败：" + t.message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("清空日志？")
            .setMessage("会删除当前记录的全部运行日志。")
            .setPositiveButton("清空") { _, _ ->
                LogFile.clear()
                load()
                Toast.makeText(this, "已清空", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
