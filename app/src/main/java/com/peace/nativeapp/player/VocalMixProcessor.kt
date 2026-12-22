package com.peace.nativeapp.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 本地音轨分离 DSP（纯软件 mid/side 分频处理，无 AI 模型、无相位 artifact）。
 *
 * 立体声分解：mid=(L+R)/2（中置，人声为主）、side=(L-R)/2（两侧，伴奏/空间为主）。
 * 与旧版「整段 mid 线性衰减」不同，新版把 mid 用一阶滤波器拆成三段，只削人声最集中的中频：
 *  - 低频 mid（≈<200Hz：贝斯、底鼓）→ 去人声时【完整保留】，伴奏不再空灵、有厚度；
 *  - 中频 mid（≈200Hz~4kHz：人声基频与谐波）→ 按强度衰减，这才是要消掉的部分；
 *  - 高频 mid（≈>4kHz：空气感、镲片泛音）→【完整保留】，声音不发闷、不干瘪。
 *
 * 两个方向（strength 0..1，0=原声，1=最强）：
 *  - mode=0 去人声（保留伴奏）：中频 mid 衰减，低/高频 mid 与全部 side 保留；
 *  - mode=1 去伴奏（保留人声）：side 衰减但留 8% 底噪维持立体声空间感，mid 全保留。
 *
 * 滤波器为一阶因果 IIR（无前回声/相位错位），strength=0 时 mid/side 往返数学精确还原原声。
 * 只接管 16bit 立体声；其它格式返回 NOT_SET 直通，任何异常都降级为原样拷贝，绝不断流。
 */
class VocalMixProcessor : BaseAudioProcessor() {

    companion object {
        /** 分离强度 0..1（相对中点的偏差）。0=原声，1=最强分离。 */
        @Volatile
        var strength: Float = 0f

        /** 0=去人声（衰减中频 mid，留伴奏）；1=去伴奏（衰减 side，留人声）。 */
        @Volatile
        var mode: Int = 0

        fun isEnabled(): Boolean = strength > 0.001f

        fun effectiveStrength(): Float = strength
    }

    // 一阶低通状态：lp200 提取 mid 低频，lp4k 用于推导 mid 高频
    private var lp200 = 0f
    private var lp4k = 0f
    private var a200 = 0.026f   // 200Hz @ 48kHz 的默认值，onConfigure 会按真实采样率重算
    private var a4k = 0.39f     // 4000Hz @ 48kHz

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT ||
            inputAudioFormat.channelCount != 2
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        // one-pole: alpha = 1 - exp(-2π * fc / sr)
        a200 = (1.0 - exp(-2.0 * Math.PI * 200.0 / sr)).toFloat().coerceIn(0.004f, 0.5f)
        a4k = (1.0 - exp(-2.0 * Math.PI * 4000.0 / sr)).toFloat().coerceIn(0.05f, 0.9f)
        return inputAudioFormat
    }

    /** 常驻处理链；strength=0 时 mid/side 往返精确还原原声，关闭态无需重建音频链。 */
    override fun isActive(): Boolean = true

    override fun onFlush() { lp200 = 0f; lp4k = 0f }
    override fun onReset() { lp200 = 0f; lp4k = 0f }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        val frameBytes = 4 // 16bit 立体声：L、R 各 2 字节
        val wholeBytes = remaining - (remaining % frameBytes)
        val out = replaceOutputBuffer(remaining)
        val s = strength.coerceIn(0f, 1f)
        val keep = 1f - s
        val removeMid = mode == 0
        // 去伴奏时 side 的保底增益：维持一丝立体声空间，避免纯单声道发闷
        val sideGain = 0.08f + 0.92f * keep
        var p200 = lp200
        var p4k = lp4k
        try {
            var i = 0
            while (i < wholeBytes) {
                val l = inputBuffer.getShort().toInt()
                val r = inputBuffer.getShort().toInt()
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f

                if (removeMid) {
                    // 一阶低通分解 mid 三段
                    p200 += a200 * (mid - p200)      // 低频分量
                    p4k += a4k * (mid - p4k)         // 用于推导高频
                    val midLow = p200
                    val midHigh = mid - p4k          // 高频分量
                    val midMid = p4k - p200           // 中频（人声）分量
                    // 只衰减中频，低/高频完整保留
                    val keptMid = midLow + midMid * keep + midHigh
                    out.putShort((keptMid + side).roundToInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((keptMid - side).roundToInt().coerceIn(-32768, 32767).toShort())
                } else {
                    // 去伴奏：mid 全保留，side 衰减（保底维持空间感）
                    out.putShort((mid + side * sideGain).roundToInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((mid - side * sideGain).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                i += frameBytes
            }
            lp200 = p200
            lp4k = p4k
            // 不足一帧的尾字节原样拷出
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        } catch (t: Throwable) {
            lp200 = p200
            lp4k = p4k
            // 任何异常：把剩余输入原样搬过去，保证音频不断流
            while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        }
        out.flip()
    }
}
