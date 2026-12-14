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

            // 副行内容二选一：翻译开→译文；翻译关→罗马音/粤拼/韩语罗马音。
            val subText = when {
                showTranslation && line.translation.isNotBlank() -> line.translation
                !showTranslation && line.phonetic.isNotBlank() -> line.phonetic
                else -> null
            }
            // 库的副行（translation/phonetic 通道）在本项目始终不稳定，
            // 改用【主行内嵌】：把副行作为 "\n"+文本 追加到最后一个音节的内容里，
            // 主行渲染是确定工作的（日文原文一直显示），因此副行一定被画出来。
            // 追加的音节时间点设在行末（lineEnd-1..lineEnd），不影响前面逐字高亮。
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
                if (!subText.isNullOrBlank()) {
                    ws.add(KaraokeSyllable("\n" + subText, (lineEnd - 1).coerceAtLeast(lineStart).toInt(),
                        lineEnd.toInt(), null, "sub"))
                }
                ws.toList()
            } else {
                val base = line.text
                val tail = if (!subText.isNullOrBlank()) "\n" + subText else ""
                listOf(KaraokeSyllable(base + tail, lineStart.toInt(), lineEnd.toInt(), null,
                    if (line.text.any { it.code in 0x4e00..0x9fff }) "zh-Hans" else "en"))
            }
            KaraokeLine.MainKaraokeLine(
                syllables = syllables,
                translation = null, // 副行已内嵌到主行文本，避免重复显示
                alignment = KaraokeAlignment.Start,
                start = lineStart.toInt(),
                end = lineEnd.toInt(),
                phonetic = null,
            )
        }
    )
}
