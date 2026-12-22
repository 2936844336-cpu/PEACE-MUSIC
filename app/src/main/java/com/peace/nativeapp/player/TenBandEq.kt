package com.peace.nativeapp.player

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * 十段图形均衡器 DSP 核心（纯 Kotlin，无外部依赖）。
 * BiQuad / ParametricEQ 算法移植自 Halcyon（原出处 RawS-Music，Apache-2.0）。
 * 为 Peace Music 播放链路精简：只保留 peaking 滤波器 + 总增益 + 频响计算。
 */

/** 单声道二阶 IIR（BiQuad），RBJ peaking 系数，双精度算系数、浮点跑状态。 */
internal class BiQuadFilter {
    private var b0 = 1.0f
    private var b1 = 0.0f
    private var b2 = 0.0f
    private var a1 = 0.0f
    private var a2 = 0.0f

    // [channel][x1, x2, y1, y2]
    private val state = Array(2) { FloatArray(4) }

    fun reset() { state.forEach { it.fill(0f) } }

    /** RBJ peaking EQ：以 [frequency] 为中心、带宽由 [q]、增益 [gainDb] 决定。 */
    fun setPeakEQ(sampleRate: Float, frequency: Float, q: Float, gainDb: Float) {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = (2.0 * PI * frequency / sampleRate).coerceIn(0.00000001, 3.0013)
        val sinW0 = sin(w0)
        val cosW0 = cos(w0)
        val alpha = sinW0 / (2.0 * q.coerceAtLeast(0.00000001f).toDouble())
        setCoeffs(
            1.0 + alpha * a, -2.0 * cosW0, 1.0 - alpha * a,
            1.0 + alpha / a, -2.0 * cosW0, 1.0 - alpha / a
        )
    }

    private fun setCoeffs(b0d: Double, b1d: Double, b2d: Double, a0d: Double, a1d: Double, a2d: Double) {
        b0 = (b0d / a0d).toFloat()
        b1 = (b1d / a0d).toFloat()
        b2 = (b2d / a0d).toFloat()
        a1 = (a1d / a0d).toFloat()
        a2 = (a2d / a0d).toFloat()
    }

    fun processSample(input: Float, channel: Int): Float {
        val s = state[channel]
        val out = b0 * input + b1 * s[0] + b2 * s[1] - a1 * s[2] - a2 * s[3]
        s[1] = s[0]; s[0] = input
        s[3] = s[2]; s[2] = out
        return out
    }

    /** 该滤波器在给定频点的幅频响应（dB），用于频响曲线绘制。与运行时 state 无关。 */
    fun magnitudeDbAt(freqHz: Float, sampleRate: Float): Float {
        if (freqHz <= 0f) return (20.0 * log10(b0.coerceAtLeast(0.000001f).toDouble())).toFloat()
        val w = (2.0 * PI * freqHz / sampleRate).coerceIn(0.00000001, 3.14159)
        val c1 = cos(w); val s1 = sin(w)
        val c2 = cos(2 * w); val s2 = sin(2 * w)
        // H(e^jw) = (b0 + b1 e^-jw + b2 e^-j2w) / (1 + a1 e^-jw + a2 e^-j2w)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = -(b1 * s1 + b2 * s2)
        val dr = 1.0 + a1 * c1 + a2 * c2
        val di = -(a1 * s1 + a2 * s2)
        val num = sqrt(nr * nr + ni * ni).toDouble()
        val den = sqrt(dr * dr + di * di).toDouble()
        return (20.0 * log10((num / den).coerceAtLeast(0.000001))).toFloat()
    }
}

/** 参数均衡器：若干 peaking 滤波器串联，处理交错 PCM。 */
internal class ParametricEqualizer(sampleRate: Int, private val channels: Int, bands: List<Float>) {
    private val sr = sampleRate.toFloat()
    private val freqs = bands.toList()
    private val filters = Array(bands.size) { BiQuadFilter() }
    private val gains = FloatArray(bands.size)
    private var enabled = false
    private var q = DEFAULT_Q

    init {
        filters.indices.forEach { i -> filters[i].setPeakEQ(sr, freqs[i], q, 0f) }
    }

    fun setEnabled(v: Boolean) { enabled = v }
    fun isEnabled(): Boolean = enabled

    fun setBandGain(index: Int, gainDb: Float) {
        if (index !in gains.indices) return
        gains[index] = gainDb
        filters[index].setPeakEQ(sr, freqs[index], q, gainDb)
    }
    fun getBandGain(index: Int): Float = gains.getOrNull(index) ?: 0f

    fun setGlobalQ(value: Float) {
        val safe = value.coerceIn(0.3f, 10f)
        if (safe == q) return
        q = safe
        filters.indices.forEach { i -> filters[i].setPeakEQ(sr, freqs[i], safe, gains[i]) }
    }

    fun reset() { filters.forEach { it.reset() } }

    fun process(samples: FloatArray, frames: Int) {
        if (!enabled) return
        for (i in 0 until frames) {
            for (ch in 0 until channels) {
                val idx = i * channels + ch
                var s = samples[idx]
                for (f in filters.indices) s = filters[f].processSample(s, ch)
                samples[idx] = s
            }
        }
    }

    /** 整条 EQ 链在 [freqHz] 的合成响应（dB）。 */
    fun magnitudeDbAt(freqHz: Float): Float {
        var sum = 0f
        for (f in filters.indices) sum += filters[f].magnitudeDbAt(freqHz, sr)
        return sum
    }

    companion object { const val DEFAULT_Q = 1.414f }
}

/** 标准 ISO 倍频程十段：31/62/125/250/500/1k/2k/4k/8k/16k Hz。 */
class TenBandEqualizer(sampleRate: Int, channels: Int) {
    private val core = ParametricEqualizer(sampleRate, channels, CENTER_FREQUENCIES.map { it.toFloat() })

    fun setEnabled(v: Boolean) = core.setEnabled(v)
    fun isEnabled(): Boolean = core.isEnabled()
    fun setBandGain(index: Int, gainDb: Float) = core.setBandGain(index, gainDb)
    fun getBandGain(index: Int): Float = core.getBandGain(index)
    fun setGlobalQ(q: Float) = core.setGlobalQ(q)
    fun reset() = core.reset()
    fun process(samples: FloatArray, frames: Int) = core.process(samples, frames)
    fun magnitudeDbAt(freqHz: Float): Float = core.magnitudeDbAt(freqHz)

    companion object {
        val CENTER_FREQUENCIES = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        const val BAND_COUNT = 10
        const val MAX_GAIN_DB = 12f
        const val MIN_GAIN_DB = -12f
    }
}
