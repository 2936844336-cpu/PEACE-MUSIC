package com.peace.nativeapp.ui

import com.mocharealm.accompanist.lyrics.core.model.SyncedLyrics
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeAlignment
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeLine
import com.mocharealm.accompanist.lyrics.core.model.karaoke.KaraokeSyllable
import com.peace.nativeapp.data.LyricLine

/**
 * 把 App 的歌词数据（LyricLine + words）转成 Sonify 同款歌词渲染库的数据结构 SyncedLyrics。
 * - 逐字行（YRC words）→ KaraokeLine.MainKaraokeLine(syllables)，每字一个 syllable
 * - 整行（LRC）→ 单个 syllable 覆盖整行时长
 * - 翻译挂到对应行 translation
 * 库的排版器会按字号正确计算行高，放大歌词也不会叠加/裁切（修复自绘 Canvas 的老问题）。
 */
fun List<LyricLine>.toSyncedLyrics(
    showTranslation: Boolean = true,
    showPhonetic: Boolean = false,
): SyncedLyrics {
    val lines = this
    return SyncedLyrics(
        lines.mapIndexed { index, line ->
            val lineStart = line.startMs
            val lineEnd = if (line.durationMs > 0) {
                lineStart + line.durationMs
            } else if (line.words.isNotEmpty()) {
                line.words.last().let { it.startMs + it.durationMs }.coerceAtLeast(lineStart + 1000)
            } else {
                lines.getOrNull(index + 1)?.startMs?.coerceAtLeast(lineStart + 1000)
                    ?: (lineStart + 5000)
            }

            // 译文走 translation 通道（样式正确、已验证能显示）；
            // 罗马音内嵌到主行末尾作为独立 syllable（库 phonetic 通道在本项目不渲染，
            // 而主行渲染是确定工作的），languageTag="romaji" 让库按拉丁文字 profile 处理。
            val romajiTail = if (showPhonetic && line.phonetic.isNotBlank()) "\n♪ " + line.phonetic else ""
            val syllables = if (line.words.isNotEmpty()) {
                var cursor = lineStart
                val ws = line.words.map { w ->
                    val s = w.startMs.coerceAtLeast(cursor)
                    val e = (w.startMs + w.durationMs).coerceAtLeast(s)
                    val syllable = KaraokeSyllable(
                        w.char, s.toInt(), e.toInt(), null,
                        if (w.char.any { it.code in 0x4e00..0x9fff }) "zh-Hans" else "en",
                    )
                    cursor = e
                    syllable
                }.toMutableList()
                if (romajiTail.isNotEmpty()) {
                    ws.add(KaraokeSyllable(romajiTail,
                        (lineEnd - 1).coerceAtLeast(lineStart).toInt(), lineEnd.toInt(), null, "romaji"))
                }
                ws.toList()
            } else {
                listOf(
                    KaraokeSyllable(line.text + romajiTail, lineStart.toInt(), lineEnd.toInt(), null,
                        if (line.text.any { it.code in 0x4e00..0x9fff }) "zh-Hans" else "en")
                )
            }

            val sub = if (showTranslation && line.translation.isNotBlank()) line.translation else null
            KaraokeLine.MainKaraokeLine(
                syllables = syllables,
                translation = sub,
                alignment = KaraokeAlignment.Start,
                start = lineStart.toInt(),
                end = lineEnd.toInt(),
                phonetic = null,
            )
        }
    )
}
