package com.peace.nativeapp.data

import com.tencent.mmkv.MMKV
import org.json.JSONArray
import org.json.JSONObject

/**
 * 私人电台列表本机持久化。
 *
 * 背景：网易云每日推荐 / 酷狗 /personal/fm 冷启动只给少量歌，"换一批"累加到几十首。
 * 过去累加结果只存在页面内存里，退出重进就丢、首页卡片也跟着回到旧数据。
 * 本仓储把电台列表按平台落盘到 MMKV，作为首页卡片与二级页的唯一共享数据源，
 * 保证退出重进保留、首页卡片实时跟随。
 */
object FmRadioStore {
    private const val MMKV_ID = "fm_radio_store"
    private const val K_PREFIX = "fm_songs_"   // + platform，分平台存，避免串台

    private val store: MMKV? by lazy { runCatching { MMKV.mmkvWithID(MMKV_ID) }.getOrNull() }

    fun load(platform: String): List<Song> {
        val json = store?.decodeString(K_PREFIX + platform, "") ?: return emptyList()
        if (json.isEmpty()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Song>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = o.optString("songId", "")
            if (sid.isEmpty()) continue
            val artistsArr = o.optJSONArray("artists")
            val artists = ArrayList<String>()
            if (artistsArr != null) {
                for (j in 0 until artistsArr.length()) artists += artistsArr.optString(j)
            }
            out += Song(
                platform = o.optString("platform", platform),
                songId = sid,
                name = o.optString("name", ""),
                artists = artists,
                album = o.optString("album", ""),
                cover = o.optString("cover", ""),
                duration = o.optLong("duration", 0)
            )
        }
        return out
    }

    fun save(platform: String, songs: List<Song>) {
        val arr = JSONArray()
        for (s in songs) {
            val o = JSONObject()
            o.put("platform", s.platform)
            o.put("songId", s.songId)
            o.put("name", s.name)
            val artistsArr = JSONArray()
            s.artists.forEach { artistsArr.put(it) }
            o.put("artists", artistsArr)
            o.put("album", s.album)
            o.put("cover", s.cover)
            o.put("duration", s.duration)
            arr.put(o)
        }
        store?.encode(K_PREFIX + platform, arr.toString())
    }
}
