package com.peace.nativeapp.automix

import android.content.Context
import android.net.Uri

/**
 * 自动混音控制器（PEACE 版）：管理 BeatNet 分析器 + 混音配置 + 智能补歌匹配。
 *
 * 与 SP 的差异：SP 用双 ExoPlayer 做真交叉淡化；PEACE 保持单播放器的稳定架构，
 * 用 BeatNet 做「节奏匹配的智能补歌」+「按小节/跳尾奏的切歌时机」，并在切歌处做淡入过渡。
 * 分析内核（CNN+BiLSTM 推理、特征提取、节拍解码）与 SP 完全一致。
 */
object AutoMixController {
    private var analyzer: BeatNetAnalyzer? = null

    fun get(context: Context): BeatNetAnalyzer {
        return analyzer ?: synchronized(this) {
            analyzer ?: BeatNetAnalyzer(context.applicationContext).also { analyzer = it }
        }
    }

    /** 当前混音配置（持久化在 AppSettings）。 */
    fun config(): AutoMixConfig {
        val s = com.peace.nativeapp.data.AppSettings
        return AutoMixConfig(
            smart = s.autoMixEnabled,
            durationMs = s.autoMixDurationSec * 1000L,
            fadeCurve = when (s.autoMixFadeCurve) {
                "平滑" -> AutoMixFadeCurve.Smooth
                "线性" -> AutoMixFadeCurve.Linear
                else -> AutoMixFadeCurve.EqualPower
            },
            tempoMatching = s.autoMixTempoMatching,
            maxTempoPercent = s.autoMixMaxTempoPercent,
            bars = s.autoMixBars,
            tailBars = s.autoMixTailBars,
        )
    }

    /**
     * 智能补歌：从候选里选出与当前曲 BPM 最接近的一首。
     * 需要已分析出当前曲 BPM；候选曲若未分析则回退到第一个。
     */
    fun pickNextByTempo(
        currentBpm: Double,
        candidates: List<TempoCandidate>,
    ): TempoCandidate? {
        if (candidates.isEmpty()) return null
        // 允许 ±1 倍/2 倍音程对齐（同类节拍）
        return candidates.minByOrNull { c ->
            val bpm = c.bpm ?: return@minByOrNull Double.MAX_VALUE
            listOf(bpm / 2, bpm, bpm * 2).minBy { kotlin.math.abs(it - currentBpm) }.let {
                kotlin.math.abs(it - currentBpm)
            }
        }
    }

    data class TempoCandidate(val key: String, val bpm: Double?, val uri: Uri? = null)

    fun release() {
        analyzer?.close()
        analyzer = null
    }
}
