package com.peace.nativeapp.automix

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max

/**
 * BeatNet 推理器（纯 Kotlin 1:1 复现 Sonify 的 beatnet_native.cpp，无需 NDK/.so）。
 *
 * 网络：Conv(2ch×kernel10)→ReLU→MaxPool(2) → Dense(150×262) →
 *       2×LSTM(150单元/600门) → Output Dense(3) → Softmax(取前2维=beat/downbeat)。
 * 输入 1600帧×272特征，输出 1600帧×2。
 *
 * 权重：assets/beatnet_weights.bin（402325 个 float，小端），布局与 C++ GetWeights() 完全一致。
 * 推理较重（1600 帧 × 两层 LSTM），必须在后台线程调用；结果可缓存。
 */
class BeatNetInference(context: Context) {

    companion object {
        const val FRAMES = 1600
        const val FEATURES = 272
        const val OUTPUTS = 2

        private const val CONV_CHANNELS = 2
        private const val CONV_WIDTH = 263
        private const val POOLED_WIDTH = 131
        private const val PROJECTION = 150
        private const val CLASSES = 3
    }

    // 权重切片（FloatArray 视图，用 offset 避免拷贝）
    private val weights: FloatArray
    private val wConvW: Int; private val wConvB: Int
    private val wProjW: Int; private val wProjB: Int
    private val wL0W: Int; private val wL0R: Int; private val wL0B: Int
    private val wL1W: Int; private val wL1R: Int; private val wL1B: Int
    private val wOutW: Int; private val wOutB: Int

    init {
        val bytes = context.assets.open("beatnet_weights.bin").use { it.readBytes() }
        weights = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { fb ->
            FloatArray(fb.remaining()).also { fb.get(it) }
        }
        var p = 0
        fun take(count: Int): Int { val at = p; p += count; return at }
        wConvW = take(20)
        wConvB = take(2)
        wProjW = take(PROJECTION * (2 * POOLED_WIDTH))
        wProjB = take(PROJECTION)
        wL0W = take(600 * PROJECTION); wL0R = take(600 * PROJECTION); wL0B = take(1200)
        wL1W = take(600 * PROJECTION); wL1R = take(600 * PROJECTION); wL1B = take(1200)
        wOutW = take(PROJECTION * CLASSES); wOutB = take(CLASSES)
        require(p == weights.size) { "BeatNet weights layout mismatch: $p != ${weights.size}" }
    }

    /** 输出 1600×2 的扁平数组（beat, downbeat 概率）。 */
    fun predict(features: FloatArray): FloatArray {
        require(features.size == FRAMES * FEATURES) { "features=${features.size}" }
        val out = FloatArray(FRAMES * OUTPUTS)

        val projected = FloatArray(FRAMES * PROJECTION)
        val conv = FloatArray(CONV_CHANNELS * CONV_WIDTH)
        val pooled = FloatArray(CONV_CHANNELS * POOLED_WIDTH)

        for (frame in 0 until FRAMES) {
            val featBase = frame * FEATURES
            // Conv: 2 通道，每通道 kernel 10，输出 263 点，ReLU
            for (ch in 0 until CONV_CHANNELS) {
                val cw = wConvW + ch * 10
                val cb = wConvB + ch
                for (pos in 0 until CONV_WIDTH) {
                    var sum = weights[cb]
                    val f = featBase + pos
                    for (k in 0 until 10) sum += weights[cw + k] * features[f + k]
                    conv[ch * CONV_WIDTH + pos] = if (sum > 0f) sum else 0f
                }
                // MaxPool(2)：263 → 131（C++ 循环 0 until 131，取 pos*2 与 pos*2+1）
                for (pos in 0 until POOLED_WIDTH) {
                    val a = conv[ch * CONV_WIDTH + pos * 2]
                    val b = conv[ch * CONV_WIDTH + pos * 2 + 1]
                    pooled[ch * POOLED_WIDTH + pos] = max(a, b)
                }
            }
            // Dense: 150×(2*131=262) → projection
            dense(pooled, 0, wProjW, wProjB, PROJECTION, 2 * POOLED_WIDTH, projected, frame * PROJECTION)
        }

        val layer0 = FloatArray(FRAMES * PROJECTION)
        val layer1 = FloatArray(FRAMES * PROJECTION)
        lstm(projected, wL0W, wL0R, wL0B, layer0)
        lstm(layer0, wL1W, wL1R, wL1B, layer1)

        val logits = FloatArray(CLASSES)
        for (frame in 0 until FRAMES) {
            var maximum = Float.NEGATIVE_INFINITY
            for (c in 0 until CLASSES) {
                var sum = weights[wOutB + c]
                val lb = frame * PROJECTION
                // C++: output_w[index * kClasses + output]（列主序）
                for (i in 0 until PROJECTION) sum += layer1[lb + i] * weights[wOutW + i * CLASSES + c]
                logits[c] = sum
                if (sum > maximum) maximum = sum
            }
            var denom = 0f
            for (c in 0 until CLASSES) {
                val e = exp(logits[c] - maximum)
                logits[c] = e
                denom += e
            }
            out[frame * OUTPUTS] = logits[0] / denom
            out[frame * OUTPUTS + 1] = logits[1] / denom
        }
        return out
    }

    /** Dense: output[row] = bias[row] + Σ weights[row*cols+col]*input[inOff+col]。 */
    private fun dense(
        input: FloatArray, inOff: Int, wOff: Int, bOff: Int,
        rows: Int, cols: Int, output: FloatArray, outOff: Int
    ) {
        for (r in 0 until rows) {
            var sum = weights[bOff + r]
            val rowBase = wOff + r * cols
            for (c in 0 until cols) sum += weights[rowBase + c] * input[inOff + c]
            output[outOff + r] = sum
        }
    }

    /** 单层 LSTM：150 门×4，逐帧更新 hidden/cell，与 C++ LstmLayer 一致。 */
    private fun lstm(input: FloatArray, wOff: Int, rOff: Int, bOff: Int, output: FloatArray) {
        val hidden = FloatArray(PROJECTION)
        val cell = FloatArray(PROJECTION)
        val gates = FloatArray(4 * PROJECTION)
        for (frame in 0 until FRAMES) {
            val fBase = frame * PROJECTION
            for (g in 0 until 4 * PROJECTION) {
                var sum = weights[bOff + g] + weights[bOff + 4 * PROJECTION + g]
                val wx = wOff + g * PROJECTION
                val rh = rOff + g * PROJECTION
                for (i in 0 until PROJECTION) {
                    sum += weights[wx + i] * input[fBase + i] + weights[rh + i] * hidden[i]
                }
                gates[g] = sum
            }
            for (i in 0 until PROJECTION) {
                val ig = sigmoid(gates[i])
                val og = sigmoid(gates[PROJECTION + i])
                val fg = sigmoid(gates[2 * PROJECTION + i])
                val cg = tanhf(gates[3 * PROJECTION + i])
                cell[i] = fg * cell[i] + ig * cg
                hidden[i] = og * tanhf(cell[i])
                output[fBase + i] = hidden[i]
            }
        }
    }

    private inline fun sigmoid(x: Float): Float = 1f / (1f + exp(-x))
    private fun tanhf(x: Float): Float = kotlin.math.tanh(x)
}
