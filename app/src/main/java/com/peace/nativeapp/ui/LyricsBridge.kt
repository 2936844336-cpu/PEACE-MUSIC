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

            // 主歌词逐字音节：保持原文，不掺杂任何罗马音（库的逐字渲染会忽略 syllable 内的 \n）
            val syllables = if (line.words.isNotEmpty()) {
                var cursor = lineStart
                line.words.map { w ->
                    val s = w.startMs.coerceAtLeast(cursor)
                    val e = (w.startMs + w.durationMs).coerceAtLeast(s)
                    val syllable = KaraokeSyllable(
                        w.char, s.toInt(), e.toInt(), null,
                        if (w.char.any { it.code in 0x4e00..0x9fff }) "zh-Hans" else "en",
                    )
                    cursor = e
                    syllable
                }
            } else {
                listOf(
                    KaraokeSyllable(
                        line.text, lineStart.toInt(), lineEnd.toInt(), null,
                        if (line.text.any { it.code in 0x4e00..0x9fff }) "zh-Hans" else "en",
                    )
                )
            }

            // 副行走 translation 通道。库的 translation 支持 \r\n|\r|\n 分行渲染
            // （prepareLine 里对 translation 做 split），所以译文/罗马音各占一行。
            // 行1译文、行2罗马音（对齐 SP/倾听：译文在上、罗马音在下）。
            // 两个开关独立控制：翻译开关→译文行、发音开关→罗马音行，互不影响，
            // 都能单独关闭（对齐 SP 的「显示翻译」「显示音译/罗马音」两个设置项）。
            val parts = mutableListOf<String>()
            if (showTranslation && line.translation.isNotBlank()) parts.add(line.translation)
            if (showPhonetic && line.phonetic.isNotBlank()) parts.add(line.phonetic)
            val sub = parts.joinToString("\n").ifEmpty { null }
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
