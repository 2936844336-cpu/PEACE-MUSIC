package com.peace.nativeapp.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 交叉淡化增益处理器（墙钟驱动 + PCM 采样点施加）。
 *
 * 关键教训（v428）：增益绝不能绑在"经过处理器的帧计数"上——副播放器在 play 初期
 * 会因为 buffer/seek 反复触发 onFlush()，帧计数被清零，淡入增益永远停在 0，
 * 表现就是"重叠期副歌一点声都没有，等主歌播完才硬切下一首"。
 *
 * 现在改为【墙钟时间驱动】：fadeIn/fadeOut 记录开始时刻与时长，queueInput 时按
 * (elapsedRealtime - startMs)/duration 计算进度 p，映射到 cos/sin 等功率曲线。
 * 这样无论音频流是否被打断，增益都严格按真实时间推进；只要副播放器一有声音，
 * 增益就已经处在正确位置，不会出现"从头淡入却一直静音"。
 *
 * 同时支持 16bit 与 float PCM，尽量不让处理器因格式不匹配被旁路（旁路会导致
 * 增益完全失效）。控制器里另有一条 volume 冗余通道，两条通道任一生效即可听到重叠。
 */
class CrossfadeProcessor : BaseAudioProcessor() {

    private companion object {
        const val MODE_NONE = 0
        const val MODE_FADE_OUT = 1
        const val MODE_FADE_IN = 2
    }

    @Volatile
    private var mode = MODE_NONE
    @Volatile
    private var curve = 0
    @Volatile
    private var startMs = 0L
    @Volatile
    private var durationMs = 8000L

    private var encoding = C.ENCODING_PCM_16BIT
    private var channels = 1

    /** 当前流立即淡出：从现在起 ms 毫秒内增益 1→0。 */
    fun fadeOut(ms: Int, curve: Int) {
        this.curve = curve
        this.durationMs = ms.toLong().coerceAtLeast(200)
        this.startMs = SystemClock.elapsedRealtime()
        this.mode = MODE_FADE_OUT
    }

    /** 当前流立即淡入：从现在起 ms 毫秒内增益 0→1。 */
    fun fadeIn(ms: Int, curve: Int) {
        this.curve = curve
        this.durationMs = ms.toLong().coerceAtLeast(200)
        this.startMs = SystemClock.elapsedRealtime()
        this.mode = MODE_FADE_IN
    }

    /** 恢复直通（无增益）。 */
    fun clear() {
        mode = MODE_NONE
    }

    /** 当前增益（0..1），供诊断日志读取。 */
    fun currentGain(): Float {
        val m = mode
        if (m == MODE_NONE) return 1f
        val p = ((SystemClock.elapsedRealtime() - startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        return gainAt(p, m, curve)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (inputAudioFormat.channelCount in 1..2 &&
            (enc == C.ENCODING_PCM_16BIT || enc == C.ENCODING_PCM_FLOAT)
        ) {
            encoding = enc
            channels = inputAudioFormat.channelCount
            return inputAudioFormat
        }
        return AudioProcessor.AudioFormat.NOT_SET
    }

    override fun isActive(): Boolean = true

    override fun onFlush() {
        // 墙钟驱动：flush 不改变增益时间轴，绝不能重置——这正是旧版淡入无声的根因。
    }

    override fun onReset() {
        mode = MODE_NONE
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        val m = mode
        if (m == MODE_NONE) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        // 按墙钟进度取一次增益（一个 buffer 内时间差 <20ms，足够精细）。
        val p = ((SystemClock.elapsedRealtime() - startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val g = gainAt(p, m, curve)

        if (encoding == C.ENCODING_PCM_FLOAT) {
            val sampleBytes = 4
            val frameBytes = channels * sampleBytes
            val frames = remaining / frameBytes
            if (frames <= 0) { out.put(inputBuffer); out.flip(); return }
            val pos = inputBuffer.position()
            var i = 0
            while (i < frames) {
                var c = 0
                while (c < channels) {
                    val s = inputBuffer.getFloat(pos + (i * channels + c) * sampleBytes)
                    out.putFloat(s * g)
                    c++
                }
                i++
            }
            inputBuffer.position(pos + frames * frameBytes)
        } else {
            val sampleBytes = 2
            val frameBytes = channels * sampleBytes
            val frames = remaining / frameBytes
            if (frames <= 0) { out.put(inputBuffer); out.flip(); return }
            val pos = inputBuffer.position()
            var i = 0
            while (i < frames) {
                var c = 0
                while (c < channels) {
                    val s = inputBuffer.getShort(pos + (i * channels + c) * sampleBytes).toInt()
                    out.putShort((s * g).toInt().coerceIn(-32768, 32767).toShort())
                    c++
                }
                i++
            }
            inputBuffer.position(pos + frames * frameBytes)
        }
        while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        out.flip()
    }

    /** 按归一化进度 p 与曲线生成增益；淡出/淡入互为镜像。 */
    private fun gainAt(p: Float, m: Int, cur: Int): Float {
        val shaped = when (cur) {
            1 -> p                              // 线性
            2 -> p * p * (3f - 2f * p)          // 平滑 smoothstep
            else -> sin(p * PI.toFloat() / 2f)  // 等功率 sin
        }
        val g = if (m == MODE_FADE_OUT) {
            if (cur == 0) cos(p * PI.toFloat() / 2f) else 1f - shaped  // 等功率淡出用 cos
        } else {
            shaped
        }
        return g.coerceIn(0f, 1f)
    }
}
