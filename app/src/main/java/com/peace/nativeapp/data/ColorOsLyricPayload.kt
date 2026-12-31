package com.peace.nativeapp.data

import com.google.gson.JsonObject

/**
 * ColorOS / OPPO 锁屏逐字歌词 —— 播放器主动发布 lyricInfo 协议构造器。
 *
 * 协议来源：ColorOS-Live-Lyrics-Bridge 4.0《播放器主动发布 lyricInfo 接入协议》。
 * 做法：把当前歌曲的完整歌词时间轴构造成 JSON 字符串，写进本 App 平台 MediaSession
 * 的 MediaMetadata["lyricInfo"]。ColorOS SystemUI 原生读取该字段渲染锁屏歌词，
 * 逐字扫光进度取自 PlaybackState，不需要逐行改写 title。
 *
 * 三条 lane（全部用绝对播放时间 mm:ss.mmm）：
 *  - lyric            逐行 LRC，原生系统列表必需
 *  - rawLyric         逐字增强 LRC：<绝对ms>字，供卡拉OK逐字扫光；无逐字数据则省略
 *  - translationLyric 逐行翻译，起点对齐主句；罗马音/粤拼不是翻译，禁止写入
 */
object ColorOsLyricPayload {

    private const val TAG = "ColorOsLyric"

    /** payload 上限 256KiB（协议建议），超限放弃注入，避免撑爆 Binder/Parcel */
    private const val MAX_JSON_BYTES = 256 * 1024

    /**
     * 构造 lyricInfo JSON。
     * @param lines      已解析的歌词（可能含逐字 words、translation、phonetic）
     * @param name       歌名
     * @param artist     歌手
     * @param songId     稳定歌曲 ID（本 App 用 platform:songId）
     * @param album      专辑名
     * @param generation 换曲单调递增代次，用于拒绝迟到的旧 payload
     * @return JSON 字符串；无有效歌词行时返回 null
     */
    fun build(
        lines: List<LyricLine>,
        name: String,
        artist: String,
        songId: String,
        album: String,
        generation: Int
    ): String? {
        // 过滤空行，保证行起点非递减（协议要求）
        val valid = lines.filter { it.text.isNotBlank() && it.startMs >= 0 }
            .sortedBy { it.startMs }
        if (valid.isEmpty()) return null

        val lyricSb = StringBuilder()
        val rawSb = StringBuilder()
        val transSb = StringBuilder()
        val romaSb = StringBuilder()
        var hasWordTiming = false
        var hasTranslation = false
        var hasRoma = false

        for (line in valid) {
            val head = fmt(line.startMs)
            // 逐行 lane
            lyricSb.append('[').append(head).append(']').append(line.text).append('\n')

            // 逐字 lane：仅当该行有真实逐字时间
            if (line.words.isNotEmpty()) {
                rawSb.append('[').append(head).append(']')
                var lastEnd = line.startMs
                var lineHasWord = false
                for (w in line.words) {
                    if (w.startMs < 0) continue
                    rawSb.append('<').append(fmt(w.startMs)).append('>').append(w.char)
                    lastEnd = w.startMs + w.durationMs
                    lineHasWord = true
                }
                // 末尾标签：标记最后一个字的视觉结束点（协议建议）
                if (lineHasWord) {
                    val end = if (lastEnd > line.startMs) lastEnd
                              else line.startMs + line.durationMs
                    if (end > 0) rawSb.append('<').append(fmt(end)).append('>')
                    rawSb.append('\n')
                    hasWordTiming = true
                }
            }

            // 翻译 lane：只放真实翻译，绝不放罗马音/粤拼
            if (line.translation.isNotBlank()) {
                transSb.append('[').append(head).append(']').append(line.translation).append('\n')
                hasTranslation = true
            }

            // 罗马音 lane（HyperLyric 读 roma 字段显示罗马音/粤拼）
            if (line.phonetic.isNotBlank()) {
                romaSb.append('[').append(head).append(']').append(line.phonetic).append('\n')
                hasRoma = true
            }
        }

        val root = JsonObject().apply {
            addProperty("songName", name)
            addProperty("artist", artist)
            addProperty("songId", songId)
            addProperty("album", album)
            addProperty("lyricType", 0)
            addProperty("lyric", lyricSb.toString())
            if (hasWordTiming) addProperty("rawLyric", rawSb.toString())
            if (hasTranslation) addProperty("translationLyric", transSb.toString())
            if (hasRoma) addProperty("roma", romaSb.toString())
            addProperty("provider", "com.peace.nativeapp")
            addProperty("source", "peace-music-4.0.3")
            addProperty("trackKey", "$songId|$name|$artist|${lines.size}")
            addProperty("sessionGeneration", generation)
            addProperty("noLyric", false)
        }
        val json = root.toString()
        return if (json.toByteArray(Charsets.UTF_8).size <= MAX_JSON_BYTES) json else null
    }

    /** 毫秒 → mm:ss.mmm */
    private fun fmt(ms: Long): String {
        val safe = ms.coerceAtLeast(0)
        val m = safe / 60_000
        val s = (safe % 60_000) / 1000
        val milli = safe % 1000
        return "%02d:%02d.%03d".format(m, s, milli)
    }
}
