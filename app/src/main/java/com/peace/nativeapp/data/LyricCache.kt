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
        // v3 前缀：升级后旧缓存(QQ roma/无 roma)自动失效，重新下载网易云标准 roma
        val raw = "v3|" + if (songId.isNotBlank()) "$platform:$songId"
                  else "$name|$artist|$platform"
        return try {
            val md5 = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
            md5.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) { raw.hashCode().toString() }
    }

    fun get(key: String): LyricData? {
        val json = sp?.getString(key, null) ?: return null
        return try {
            val j = JSONObject(json)
            LyricData(
                lrc = j.optString("lrc"),
                yrc = j.optString("yrc"),
                tlyric = j.optString("tlyric"),
                roma = j.optString("roma"),
                cover = j.optString("cover"),
                source = j.optString("source"),
            )
        } catch (e: Exception) { null }
    }

    fun save(key: String, d: LyricData) {
        if (d.yrc.isBlank() && d.lrc.isBlank()) return // 空歌词不缓存
        try {
            val j = JSONObject().apply {
                put("lrc", d.lrc); put("yrc", d.yrc); put("tlyric", d.tlyric)
                put("roma", d.roma); put("cover", d.cover); put("source", d.source)
            }
            sp?.edit()?.putString(key, j.toString())?.apply()
        } catch (e: Exception) {}
    }

    /** 是否已缓存（且含歌词正文） */
    fun has(key: String): Boolean = get(key)?.let { it.yrc.isNotBlank() || it.lrc.isNotBlank() } ?: false

    fun clearAll() { sp?.edit()?.clear()?.apply() }

    fun count(): Int = sp?.all?.size ?: 0
}
