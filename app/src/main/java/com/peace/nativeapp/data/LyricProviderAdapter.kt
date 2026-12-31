package com.peace.nativeapp.data

import io.github.proify.cloudlyric.CloudLyrics
import io.github.proify.cloudlyric.LyricsResult
import io.github.proify.cloudlyric.ProviderLyrics
import io.github.proify.cloudlyric.SearchOptions

/**
 * cloud-lyric-engine 完整歌词引擎适配层。
 *
 * 把 LyricProvider 引擎（QQ 音乐 + LRCLIB 双源、逐字/翻译/罗马音）产出的
 * RichLyricLine 转成 PEACE-MUSIC 自己的 LyricLine / LyricData。
 *
 * 用法：在 loadLyric 里，当服务端 ApiClient.lyric 拿不到歌词时兜底调用
 *   val best = LyricProviderAdapter.fetchBest(song.name, song.artistText)
 *   best?.second  // List<LyricLine>，可直接塞 _lyrics.value
 */
object LyricProviderAdapter {

    private val engine = CloudLyrics()

    /**
     * 并发查 QQ 音乐 + LRCLIB，按完整度评分取最优一条。
     *
     * @param trackName  歌名（必填）
     * @param artistName 歌手，可为 null
     * @param albumName  专辑，可为 null
     * @return (来源结果, 转换后的行列表)；两个源都无结果时返回 null
     */
    suspend fun fetchBest(
        trackName: String,
        artistName: String? = null,
        albumName: String? = null
    ): Pair<LyricsResult, List<LyricLine>>? {
        val options = SearchOptions().apply {
            this.trackName = trackName.trim()
            this.artistName = artistName?.trim()?.takeIf { it.isNotEmpty() }
            this.albumName = albumName?.trim()?.takeIf { it.isNotEmpty() }
            this.perProviderLimit = 5
            this.maxTotalResults = 5
            // 有翻译的优先（外文歌价值更高）
            prefer(score = 15) { it.lyrics.rich.any { l -> !l.translation.isNullOrBlank() } }
            // 有罗马音/发音的再加分（日语/粤语歌价值高）
            prefer(score = 5) { it.lyrics.rich.any { l -> !l.roma.isNullOrBlank() } }
        }
        val best: ProviderLyrics = engine.search(options).firstOrNull() ?: return null
        return best.lyrics to toLyricLines(best.lyrics)
    }

    /**
     * RichLyricLine → PEACE-MUSIC LyricLine。
     * begin→startMs、duration→durationMs、text→text、
     * words→逐字、translation→translation、roma→phonetic。
     */
    fun toLyricLines(result: LyricsResult): List<LyricLine> =
        result.rich.map { line ->
            LyricLine(
                startMs = line.begin,
                durationMs = line.duration,
                text = line.text.orEmpty(),
                words = line.words.orEmpty().map { w ->
                    LyricWord(
                        char = w.text.orEmpty(),
                        startMs = w.begin,
                        durationMs = w.duration
                    )
                },
                translation = line.translation.orEmpty(),
                phonetic = line.roma.orEmpty()
            )
        }

    /** 兼容旧链路：生成标准 LRC 文本（用于 LyricCache 或调试查看）。 */
    fun toLrc(result: LyricsResult): String = result.rich.joinToString("\n") { line ->
        val t = line.begin
        "[%02d:%02d.%02d]%s".format(
            t / 60000,
            (t % 60000) / 1000,
            (t % 1000) / 10,
            line.text.orEmpty()
        )
    }

    /** 生成 LyricData（对齐现有 ApiClient.lyric 的返回结构，缓存用）。 */
    fun toLyricData(result: LyricsResult): LyricData = LyricData(
        lrc = toLrc(result),
        yrc = "",
        tlyric = "",
        roma = "",
        cover = "",
        source = "cloud-lyric-engine",
        ruby = ""
    )
}
