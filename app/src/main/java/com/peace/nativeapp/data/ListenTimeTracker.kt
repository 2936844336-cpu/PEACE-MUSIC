package com.peace.nativeapp.data

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/**
 * 本地真实听歌时长累计器。
 *
 * Kasumi 的听歌日历「3分钟 / 已听 N 天」来自 App 本地播放统计（local_listening_*），
 * 并非网易云接口。这里对齐其机制：播放中(playing=true)按真实时间每秒累加，
 * 按自然日记录活跃天数，持久化到 SharedPreferences。因此听歌时长/天数是本 App 的真实数据，
 * 不是写死的假界面。
 */
object ListenTimeTracker {
    private const val PREF = "listen_time_tracker"
    private const val KEY_DATE = "date"
    private const val KEY_TODAY_MS = "today_ms"
    private const val KEY_TOTAL_MS = "total_ms"
    private const val KEY_DAYS = "active_days"

    private var sp: SharedPreferences? = null

    fun init(context: Context) {
        if (sp == null) sp = context.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        rolloverIfNeeded()
    }

    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())

    private fun rolloverIfNeeded() {
        val s = sp ?: return
        val saved = s.getString(KEY_DATE, "") ?: ""
        val now = today()
        if (saved != now) {
            // 新的一天：重新开始计今日时长；若昨天有听歌则活跃天数已在 tick 中计过
            s.edit().putString(KEY_DATE, now).putLong(KEY_TODAY_MS, 0L).apply()
        }
    }

    /** 播放中每秒调用一次，累加真实时长 */
    fun tick(deltaMs: Long) {
        val s = sp ?: return
        rolloverIfNeeded()
        val todayMs = s.getLong(KEY_TODAY_MS, 0L) + deltaMs
        val totalMs = s.getLong(KEY_TOTAL_MS, 0L) + deltaMs
        val wasActive = s.getLong(KEY_TODAY_MS, 0L) > 0L
        val days = s.getInt(KEY_DAYS, 0) + if (!wasActive && todayMs > 0L) 1 else 0
        s.edit()
            .putLong(KEY_TODAY_MS, todayMs)
            .putLong(KEY_TOTAL_MS, totalMs)
            .putInt(KEY_DAYS, days)
            .apply()
    }

    /** 今日真实听歌秒数 */
    fun todaySeconds(): Long {
        rolloverIfNeeded()
        return (sp?.getLong(KEY_TODAY_MS, 0L) ?: 0L) / 1000
    }

    /** 累计真实听歌秒数 */
    fun totalSeconds(): Long = (sp?.getLong(KEY_TOTAL_MS, 0L) ?: 0L) / 1000

    /** 活跃天数（有听歌的自然日数） */
    fun activeDays(): Int = sp?.getInt(KEY_DAYS, 0) ?: 0

    /** 把秒格式化为 Kasumi 同款文案：<60s=不足一分钟；<1h=X分钟；否则 X小时Y分钟 */
    fun format(seconds: Long): String = when {
        seconds < 60 -> "不足 1 分钟"
        seconds < 3600 -> "${seconds / 60} 分钟"
        else -> "${seconds / 3600} 小时 ${(seconds % 3600) / 60} 分钟"
    }
}
