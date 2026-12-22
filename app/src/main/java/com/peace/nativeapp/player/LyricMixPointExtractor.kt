package com.peace.nativeapp.player

import com.peace.nativeapp.data.LyricLine

/**
 * 一首歌用于智能混音的两个关键时间轴锚点（毫秒）。
 *
 * 设计目标：解决在线歌词前几行是「歌名 - 歌手 / 作词 / 作曲」这类元数据、
 * 末行没有 endMs 的老问题——若直接取第 0 行 / 末行，会把切入点算到开头或片尾，
 * 导致「切到前奏开头报错」「尾奏静音还在空等」。
 */
data class SongMixPoints(
    val firstVocalStartMs: Long?, // 真正第一句人声开始时间
    val lastVocalEndMs: Long?     // 真正最后一句人声结束时间
)

object LyricMixPointExtractor {

    // 常见非人声元数据行的前缀（作词/作曲/编曲/歌手/混音……及英文）。
    private val metadataRegex = Regex(
        """^\s*(作词|作曲|编曲|制作人|演唱|歌手|主唱|混音|母带|录音|吉他|贝斯|鼓|和声|监制|出品|发行|策划|统筹|词|曲|编|唱|OP|SP|Original|Lyricist|Composer|Arranger|Producer|Vocal|Mixing|Mastering|Recoder)\s*[:：]\s*""",
        RegexOption.IGNORE_CASE
    )

    /**
     * @param lines 从 LyricParser 解析出的歌词行列表（含 startMs / durationMs / text）。
     */
    fun extract(lines: List<LyricLine>): SongMixPoints {
        val vocalLines = lines.filter { line ->
            val clean = line.text.trim()
            clean.isNotEmpty() &&
                !clean.contains("纯音乐", ignoreCase = true) &&
                !clean.contains("伴奏", ignoreCase = true) &&
                !metadataRegex.containsMatchIn(clean) &&
                // 排除「歌名 - 歌手」标题行（通常出现在开头，用 '-'/'—'/'－' 且较短）
                !(looksLikeTitle(clean))
        }

        // LyricLine 可能为逐字行：text 为空但 words 有字。补一层判断。
        val effective = if (vocalLines.isEmpty()) {
            lines.filter { it.words.isNotEmpty() && !metadataRegex.containsMatchIn(it.text) }
        } else vocalLines

        if (effective.isEmpty()) return SongMixPoints(null, null)

        val firstStart = effective.first().startMs.takeIf { it >= 0L }
        val last = effective.last()
        val rawEnd = last.startMs + last.durationMs
        // LRC 末行常无 duration（=0），此时按 startMs + 3s 兜底，避免切点算在末行起始瞬间。
        val lastEnd = (if (rawEnd > last.startMs) rawEnd else last.startMs + 3000L).takeIf { it > 0L }

        return SongMixPoints(firstStart, lastEnd)
    }

    /** 兼容用户示例中的 Triple(startMs, endMs, text) 入参。 */
    fun extractTriples(lines: List<Triple<Long, Long, String>>): SongMixPoints {
        val vocal = lines.filter { (_, _, text) ->
            val clean = text.trim()
            clean.isNotEmpty() &&
                !clean.contains("纯音乐", ignoreCase = true) &&
                !metadataRegex.containsMatchIn(clean) &&
                !looksLikeTitle(clean)
        }
        if (vocal.isEmpty()) return SongMixPoints(null, null)
        val firstStart = vocal.first().first.takeIf { it >= 0L }
        val last = vocal.last()
        val lastEnd = (if (last.second > 0L) last.second else last.first + 3000L).takeIf { it > 0L }
        return SongMixPoints(firstStart, lastEnd)
    }

    private fun looksLikeTitle(text: String): Boolean {
        if (text.length >= 40) return false
        val hasDash = text.contains(" - ") || text.contains(" — ") || text.contains(" － ")
        // 「xx - xx」且两侧都不长，视为标题/署名行；纯歌词里较少见短横线结构。
        return hasDash && text.split(Regex("""\s+[-—－]\s+""")).size == 2
    }
}
