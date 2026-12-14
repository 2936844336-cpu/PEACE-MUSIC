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

            val syllables = if (line.words.isNotEmpty()) {
                var cursor = lineStart
                line.words.map { w ->
                    val s = w.startMs.coerceAtLeast(cursor)
                    val e = (w.startMs + w.durationMs).coerceAtLeast(s)
                    val syllable = KaraokeSyllable(
                        w.char,
                        s.toInt(),
                        e.toInt(),
                        null,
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

            // 库的 phonetic 通道在本项目不渲染，改用确定工作的 translation 通道同时承载两行：
            //   译文在上、罗马音在下，用 \n 分隔（SP 效果：两者可同时显示）。
            // 开关：翻译开→含译文；音译开→含罗马音；两个都开→两行都显示。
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
