package com.peace.nativeapp.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.security.MessageDigest

/**
 * 歌词完整数据本地缓存：把在线歌词(yrc/lrc) + 罗马音(roma) + 翻译(tlyric) 一次性下载后
 * 整个存到本地，之后直接从本地加载，彻底绕开每次联网匹配的不确定性。
 * 缓存随「清理缓存」一起清除。
 */
object LyricCache {
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        sp = ctx.applicationContext.getSharedPreferences("lyric_cache_v3", Context.MODE_PRIVATE)
    }

    /** 生成稳定 key：平台+songId，缺省用 名|歌手 的 MD5 */
    fun key(name: String, platform: String, songId: String, artist: String): String {
        // v10 前缀：废弃 v9 缓存。服务端已给网易云(仅 lrc、无 yrc)也生成 kuromoji ruby，
        // 升到 v10 强制重新联网，让网易云独有、酷狗/QQ 没有的歌也能拿到 ruby 汉字读音兜底。
        val raw = "v10|" + if (songId.isNotBlank()) "$platform:$songId"
                  else "$name|$artist|$platform"
        return try {
            val md5 = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            md5.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) { raw.hashCode().toString() }
    }

    /** 乱码歌词检测：网易云部分 songId 返回二进制密文，解码后含大量 U+FFFD，读缓存时直接判废 */
    private fun isGarbled(s: String): Boolean {
        if (s.length < 8) return false
        var bad = 0
        for (c in s) if (c == '\uFFFD') bad++
        return bad > 3 || (s.length > 20 && bad.toFloat() / s.length > 0.02f)
    }

    fun get(key: String): LyricData? {
        val json = sp?.getString(key, null) ?: return null
        return try {
            val j = JSONObject(json)
            val d = LyricData(
                lrc = j.optString("lrc"),
                yrc = j.optString("yrc"),
                tlyric = j.optString("tlyric"),
                roma = j.optString("roma"),
                cover = j.optString("cover"),
                source = j.optString("source"),
                ruby = j.optString("ruby"),
            )
            // 乱码缓存视为未命中，触发重新联网（根治"暂无歌词"）
            if (isGarbled(d.yrc) || isGarbled(d.lrc)) return null
            // 截断脏数据检测：正文非空但只有 0~1 行有效歌词（正常歌曲至少数行），
            // 多为服务端返回半截/被截断后写入的坏缓存。判废触发重新联网，避免永久显示截断歌词。
            val raw = if (d.yrc.isNotBlank()) d.yrc else d.lrc
            if (raw.isNotBlank() && countLyricLines(raw) < 2) return null
            d
        } catch (e: Exception) { null }
    }

    /** 统计带时间戳的有效歌词行数（兼容 YRC [n,n] 与 LRC [mm:ss.xx]） */
    private fun countLyricLines(raw: String): Int {
        val re = Regex("""\[\d+(?::\d+(?:\.\d+)?)?,\d+\]|\[\d+:\d+(?:\.\d+)?\]""")
        return raw.lines().count { re.containsMatchIn(it) }
    }

    fun save(key: String, d: LyricData) {
        if (d.yrc.isBlank() && d.lrc.isBlank()) return // 空歌词不缓存
        try {
            val j = JSONObject().apply {
                put("lrc", d.lrc); put("yrc", d.yrc); put("tlyric", d.tlyric)
                put("roma", d.roma); put("cover", d.cover); put("source", d.source); put("ruby", d.ruby)
            }
            sp?.edit()?.putString(key, j.toString())?.apply()
        } catch (e: Exception) {}
    }

    /** 是否已缓存（且含歌词正文） */
    fun has(key: String): Boolean = get(key)?.let { it.yrc.isNotBlank() || it.lrc.isNotBlank() } ?: false

    fun clearAll() { sp?.edit()?.clear()?.apply() }

    fun count(): Int = sp?.all?.size ?: 0
}
