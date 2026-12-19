package com.peace.nativeapp.player

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 通知栏按钮诊断日志（内存 + 落盘双写）。
 * 目的：把「系统媒体面板点击 → Session 收到命令 → ForwardingPlayer 执行 → PlayerController 切歌」
 * 这条链路的每一步都记下来，方便在 App 内直接查看/上传，无需 adb logcat。
 *
 * 保留最近 MAX 行；进程被系统回收后重启，仍能从文件恢复历史日志。
 */
object PlaybackDiag {
    private const val MAX = 400
    private val sdf = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    private val lines = java.util.Collections.synchronizedList(ArrayList<String>())
    private var file: File? = null
    private var initialized = false

    fun init(ctx: Context) {
        if (initialized) return
        initialized = true
        try {
            file = File(ctx.applicationContext.filesDir, "playback_diag.log")
            // 恢复历史（最近 MAX 行）
            file?.takeIf { it.exists() }?.readLines()?.takeLast(MAX)?.let { lines.addAll(it) }
        } catch (_: Throwable) {}
    }

    @Synchronized
    fun log(tag: String, msg: String) {
        val line = try { "${sdf.format(Date())} [$tag] $msg" } catch (_: Throwable) { "[$tag] $msg" }
        lines.add(line)
        while (lines.size > MAX) lines.removeAt(0)
        try {
            file?.appendText(line + "\n")
            // 文件超过约 200KB 时截断到最近 MAX 行
            if ((file?.length() ?: 0) > 200_000) {
                file?.writeText(lines.joinToString("\n") + "\n")
            }
        } catch (_: Throwable) {}
    }

    /** 返回全部日志文本（从旧到新），供页面显示 / 复制 / 上传 */
    @Synchronized
    fun dump(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        try { file?.writeText("") } catch (_: Throwable) {}
    }
}
