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
            // 下一行歌词开始时刻（行级行兜底用）。
            val nextLineStart = lines.getOrNull(index + 1)?.startMs ?: -1L

            // 对齐 SP（Sonify 正确实现 LyricRenderCache.toKaraokeLine）的间奏判定：
            // 库的 LyricsPlaybackTimeline 用「本行 start - 上一行 end > 5000ms」判定间奏
            // 并插入三点动画 + leadingHeight。Spotify/SP 的做法是【完全忠实歌词原始时间戳】：
            //   逐字行 end = 最后一个字的真实结束时刻；
            //   行级行 end = 下一行 start（兜底）。
            // 绝不为"制造/暴露"间隙而人为改动 end —— 那正是误判的根源（把普通行之间
            // 的正常留白放大成假间奏，三点乱冒并把后续歌词撑到列表尾部）。
            // 忠实原始数据后：只有真正的长留白（如《世间美好》15.3s、79.9s 两处）才触发三点。
            val lastWordEnd = if (line.words.isNotEmpty()) {
                line.words.last().let { it.startMs + it.durationMs }
            } else -1L
            val lineEnd = if (lastWordEnd > lineStart) {
                // 逐字行：末字真实结束时刻，忠实原始时间戳
                lastWordEnd
            } else {
                // 行级行（LRC / 无逐字）：用下一行 start 兜底（库要求 end > start 才建焦点行）
                if (nextLineStart > lineStart) nextLineStart
                else if (line.durationMs > 0) lineStart + line.durationMs
                else lineStart + 3000L
            }

            // 主歌词逐字音节：起点 = 上一个字结束时间（SP 同款），保证逐字高亮与人声对齐；
            // 保持原文，不掺杂任何罗马音（库的逐字渲染会忽略 syllable 内的 \n）。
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
