package com.peace.nativeapp.player

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 尾奏/交接点智能分析 —— 移植自 Moonbase59/autocue（Liquidsoap 生态）的成熟 cue 算法，
 * 经 autocue-rs `cue_engine.rs` 逐行对照（§compute_cues / calc_ending）。
 *
 * 不再用「固定 8 秒」拍脑袋：
 *  - cueOut（音乐结束点）：从后往前找最后一帧响度 > 整合响度−42LU 的位置（跳过尾部静音）；
 *  - crossStart（下一首该渐入点 = overlay）：从后往前找最后一帧响度 > 整合−8LU 的位置；
 *  - longtail：crossStart 到 cueOut 超 15s 时用更低阈值（−8−12=−20LU）重找；
 *  - sustained：尾部没真正衰减（drop<40%）时用结束段平均响度重算阈值。
 *
 * 输入是每 100ms 一帧的响度（dBFS，近似 LUFS）；输出绝对媒体时间（ms）。
 */
object OutroAnalyzer {

    data class Frame(val tMs: Long, val db: Double)   // tMs=帧起点(ms)，db=该帧响度(dBFS)

    data class Cue(
        val cueOutMs: Long,       // 音乐真正结束（跳过尾部静音）
        val crossStartMs: Long,   // 下一首该开始渐入的位置（尾奏渐入点）
        val integratedDb: Double, // 整合响度
    )

    // autocue 默认阈值
    private const val SILENCE_LU = -42.0
    private const val OVERLAY_LU = -8.0
    private const val LONGTAIL_SEC = 15.0
    private const val LONGTAIL_EXTRA_LU = -12.0
    private const val SUSTAINED_DROP_PCT = 40.0

    /**
     * @param frames 全曲每 100ms 一帧响度（dBFS）；静音帧用 -120.0
     * @param frameMs 每帧时长（ms），默认 100
     */
    fun analyze(frames: List<Frame>, frameMs: Long = 100L): Cue? {
        if (frames.isEmpty()) return null
        val n = frames.size

        // 基线响度：取尾段非静音帧的 85 分位（文档 §4.2 OutroDetector baseline），比 70 分位更稳。
        val sorted = frames.map { it.db }.filter { it > -100.0 }.sorted()
        if (sorted.isEmpty()) return null
        val integrated = sorted[(sorted.size * 0.85).toInt().coerceIn(0, sorted.size - 1)]
        val silenceLevel = integrated + SILENCE_LU
        val overlayLevel = integrated + OVERLAY_LU

        // cue_in：第一帧响度 > silence
        var start = 0
        for (i in 0 until n) {
            if (frames[i].db > silenceLevel) { start = i; break }
        }

        // cue_out：从后往前找最后一帧 > silence，跳过尾部静音
        var end = n
        var cueOutMs = 0L
        for (i in (start until n).reversed()) {
            if (frames[i].db > silenceLevel) {
                cueOutMs = frames[i].tMs + frameMs
                end = i + 1
                break
            }
        }

        // cross_start_next（overlay）：从后往前找最后一帧 > overlay
        var startNextLevel = overlayLevel
        var crossStartMs = 0L
        var startNextIdx = end
        for (i in (start until end).reversed()) {
            if (frames[i].db > startNextLevel) {
                crossStartMs = frames[i].tMs
                startNextIdx = i
                break
            }
        }

        // sustained ending：尾部衰减不足（drop<40%）→ 用结束段平均响度重算阈值
        var crossStartSustained = 0L
        if (startNextIdx < end) {
            val seg = frames.subList(startNextIdx, end)
            val (dropPct, endAvg) = calcEnding(seg)
            if (dropPct < SUSTAINED_DROP_PCT) {
                startNextLevel = endAvg.coerceAtLeast(integrated + OVERLAY_LU + LONGTAIL_EXTRA_LU)
                for (i in (start until end).reversed()) {
                    if (frames[i].db > startNextLevel) { crossStartSustained = frames[i].tMs; break }
                }
            }
        }

        // longtail：crossStart 到 cueOut 超 15s → 用更低阈值重找
        var crossStartLongtail = 0L
        if ((cueOutMs - crossStartMs) > (LONGTAIL_SEC * 1000).toLong()) {
            startNextLevel = integrated + OVERLAY_LU + LONGTAIL_EXTRA_LU
            for (i in (start until end).reversed()) {
                if (frames[i].db > startNextLevel) { crossStartLongtail = frames[i].tMs; break }
            }
        }

        val usedCross = maxOf(crossStartMs, crossStartSustained, crossStartLongtail)
        return Cue(cueOutMs, usedCross, integrated)
    }

    /** 照搬 autocue calc_ending：把区间分两半，算响度下降比例与结束段平均响度。 */
    private fun calcEnding(elems: List<Frame>): Pair<Double, Double> {
        val l = elems.size
        if (l == 0) return Double.NEGATIVE_INFINITY to 0.0
        val l2 = l / 2
        val p1 = elems.subList(0, l2)
        val p2 = elems.subList(l2 + l % 2, l)
        val y1 = if (p1.isNotEmpty()) p1.map { it.db }.average() else elems[0].db
        val y2 = if (p2.isNotEmpty()) p2.map { it.db }.average() else elems[l - 1].db
        // dB 域的下降比例（autocue 用 LUFS 线性值，这里 dB 近似）
        val dropPct = if (y2 != 0.0) ((y1 - y2) / kotlin.math.abs(y2)) * 100.0 else Double.NEGATIVE_INFINITY
        return dropPct to y2
    }

    /** 从交错 PCM 算每 100ms 一帧的 RMS→dBFS。 */
    fun framesFromPcm(pcm: FloatArray, channels: Int, frameMs: Long = 100L, sampleRate: Int): List<Frame> {
        val ch = channels.coerceAtLeast(1)
        val hop = (sampleRate.toLong() * frameMs / 1000L).toInt().coerceAtLeast(1)
        val frames = mutableListOf<Frame>()
        var pos = 0
        var t = 0L
        while (pos + hop * ch <= pcm.size) {
            var sum = 0.0
            var count = 0
            var i = pos
            while (i < pos + hop * ch) {
                val s = pcm[i].toDouble()
                sum += s * s
                count++
                i++
            }
            val rms = if (count > 0) sqrt(sum / count) else 0.0
            val db = if (rms > 1e-6) 20.0 * log10(rms) else -120.0
            frames.add(Frame(t, db))
            t += frameMs
            pos += hop * ch
        }
        return frames
    }
}
