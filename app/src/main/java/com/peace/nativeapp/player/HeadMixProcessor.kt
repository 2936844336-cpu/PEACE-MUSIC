package com.peace.nativeapp.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * 主播放器内的「头部混音」处理器 —— 严格按 AliveSmusic v95 §6.4（eqFusion 三频融合）。
 *
 * 这是「像一首歌」的核心：重叠期下一首前奏不是靠两台播放器音量对推（那是渐隐渐出），
 * 而是把下一首 head PCM 与当前曲尾奏在【采样点级、按频段错开】融合：
 *  - 三频 1-pole 分频（~180Hz / ~2400Hz），A 轨=当前曲输入，B 轨=head PCM；
 *  - eqFusion：高频先换（bHighMix 从 p=0.14 起）、中低频依次，A 轨频段对称淡出；
 *  - env-follow（fast 12ms / slow 180ms）算 transient → glue 侧链，让鼓点衔接更黏；
 *  - fusionBreath 轻微呼吸（-0.7dB），final limiter 压 true peak 到 0.90，杜绝破音。
 *
 * 增益全部按 p（帧计数 / fadeFrames）推进，无音量塌陷；fade 之后进入桥接段
 * （纯 B head），为 helper 扶正争取缓冲时间，全程无静音空档、不切断。
 */
class HeadMixProcessor : BaseAudioProcessor() {

    private data class Mix(
        val head: FloatArray,     // 交错 PCM，归一化 -1..1
        val channels: Int,
        val fadeFrames: Int,      // 交叉段帧数
        val totalFrames: Int,     // head 总帧数（含桥接段）
        val style: Float,         // styleDistance 0..1
    )

    @Volatile private var mix: Mix? = null
    @Volatile private var progressFrames: Int = 0
    // ── 文档 §6.4 handoff gate：交接期对本处理器输出做线性 1→0 门控 ──
    @Volatile private var handoffGateGain = 1f    // 交接门控增益（外部按 ramp 统一时钟设置）

    private var encoding = C.ENCODING_PCM_16BIT
    private var channels = 1
    private var sampleRate = 48_000

    // ── 三频分频器状态（1-pole），每个声道一组，A/B 两轨各自独立 ──
    private var aLow = FloatArray(2)
    private var aMid = FloatArray(2)
    private var bLow = FloatArray(2)
    private var bMid = FloatArray(2)
    // env-follow（对 B 原始样本），fast 12ms / slow 180ms
    private var envFast = 0f
    private var envSlow = 0f
    // final limiter 增益（attack 0.5ms / release 150ms）
    private var tpGain = 1f

    private var coefLow = 0f
    private var coefMid = 0f
    private var coefEnvFast = 0f
    private var coefEnvSlow = 0f
    private var coefTpAttack = 0f
    private var coefTpRelease = 0f

    val configuredSampleRate: Int get() = sampleRate
    val configuredChannels: Int get() = channels

    /** 装载 head PCM 并开始融合。@param styleDistance 风格距离 0..1，缺省 0.5 中性。 */
    fun arm(head: FloatArray, fadeMs: Long, styleDistance: Float = 0.5f) {
        val fadeFrames = (fadeMs * sampleRate / 1000L).toInt().coerceAtLeast(1)
        val total = head.size / channels.coerceAtLeast(1)
        this.mix = Mix(head, channels, fadeFrames, total, styleDistance.coerceIn(0f, 1f))
        this.progressFrames = 0
        resetDspState()
    }

    private fun resetDspState() {
        aLow = FloatArray(2); aMid = FloatArray(2)
        bLow = FloatArray(2); bMid = FloatArray(2)
        envFast = 0f; envSlow = 0f; tpGain = 1f
        handoffGateGain = 1f
    }

    /**
     * 文档 §6.4 handoff gate：交接期把本处理器输出 1→0 淡出，与 helper volume 0→1 互补。
     * 增益由外部 ramp 用【与 helper 相同的时钟】直接设置，保证严格互补、无时钟偏差。
     */
    fun setHandoffGateGain(gain: Float) {
        handoffGateGain = gain.coerceIn(0f, 1f)
    }

    private fun gateGain(): Float = handoffGateGain

    fun isFadeCompleted(): Boolean {
        val m = mix ?: return false
        return progressFrames >= m.fadeFrames
    }

    fun isDrained(): Boolean {
        val m = mix ?: return false
        return progressFrames >= m.totalFrames
    }

    fun progress(): Float {
        val m = mix ?: return 0f
        return (progressFrames.toFloat() / m.fadeFrames.toFloat()).coerceIn(0f, 1f)
    }

    fun isArmed(): Boolean = mix != null

    fun clear() {
        mix = null
        progressFrames = 0
        handoffGateGain = 1f
        resetDspState()
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if (inputAudioFormat.channelCount in 1..2 &&
            (enc == C.ENCODING_PCM_16BIT || enc == C.ENCODING_PCM_FLOAT)
        ) {
            encoding = enc
            channels = inputAudioFormat.channelCount
            sampleRate = inputAudioFormat.sampleRate
            // 一阶低通：alpha = 1 - exp(-2π·fc/sr)
            coefLow = (1f - exp(-2f * PI.toFloat() * 180f / sampleRate)).coerceIn(0f, 1f)
            coefMid = (1f - exp(-2f * PI.toFloat() * 2400f / sampleRate)).coerceIn(0f, 1f)
            coefEnvFast = (1f - exp(-1000f / (12f * sampleRate))).coerceIn(0f, 1f)
            coefEnvSlow = (1f - exp(-1000f / (180f * sampleRate))).coerceIn(0f, 1f)
            coefTpAttack = (1f - exp(-1000f / (0.5f * sampleRate))).coerceIn(0f, 1f)
            coefTpRelease = (1f - exp(-1000f / (150f * sampleRate))).coerceIn(0f, 1f)
            resetDspState()
            return inputAudioFormat
        }
        return AudioProcessor.AudioFormat.NOT_SET
    }

    override fun isActive(): Boolean = true

    override fun onFlush() {
        // 帧计数不因 flush 重置：过渡窗口内主播放器不 seek 到别的媒体项。
    }

    override fun onReset() {
        // 不在此清 mix：切媒体项会触发 sink reset，若此处清空，桥接段被提前掐断→静音空档。
        // mix 生命周期完全由 clear() 控制。
    }

    private fun smooth01(v: Float): Float {
        val x = v.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        val m = mix
        if (m == null) {
            val isFloatRaw = encoding == C.ENCODING_PCM_FLOAT
            while (inputBuffer.hasRemaining()) {
                if (isFloatRaw) out.putFloat(inputBuffer.float) else out.putShort(inputBuffer.short)
            }
            out.flip()
            return
        }

        val ch = channels
        val isFloat = encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = ch * if (isFloat) 4 else 2
        val frames = remaining / frameBytes
        val style = m.style
        val fadeFrames = m.fadeFrames

        var f = 0
        while (f < frames) {
            val idx = progressFrames
            val p = (idx.toFloat() / fadeFrames.toFloat()).coerceIn(0f, 1f)
            val bridging = idx >= fadeFrames   // fade 完成 → 纯 head 桥接

            // ── eqFusion 曲线（文档 §6.4，系数逐字对照）──
            val bHighMix = smooth01((p - 0.14f) / (0.56f - 0.05f * style))
            val bMidMix  = smooth01((p - (0.60f + 0.04f * style)) / (0.36f - 0.04f * style))
            val bLowMix  = smooth01((p - (0.66f + 0.02f * style)) / 0.26f)
            val aLowThin = 1f - 0.22f * smooth01((p - 0.10f) / 0.34f)
            val aLowMix  = aLowThin * (1f - smooth01((p - (0.60f + 0.02f * style)) / (0.34f - 0.04f * style)))
            val aHighMix = 1f - smooth01((p - (0.36f - 0.04f * style)) / (0.48f - 0.06f * style))
            val aMidMix  = 1f - smooth01((p - (0.56f - 0.04f * style)) / 0.40f)

            // B 频段增益 = sin(mix·π/2)；A 频段增益 = mix
            val gBLow  = sin(bLowMix  * PI.toFloat() / 2f)
            val gBMid  = sin(bMidMix  * PI.toFloat() / 2f)
            val gBHigh = sin(bHighMix * PI.toFloat() / 2f)
            val gALow  = aLowMix
            val gAMid  = aMidMix
            val gAHigh = aHighMix

            val glueGate = smooth01((p - 0.16f) / 0.14f) * (1f - smooth01((p - 0.86f) / 0.10f))
            val fusionBreath = 1f - 0.08f * sin(PI.toFloat() * smooth01((p - 0.44f) / 0.44f))

            val base = idx * ch
            val aGain = if (bridging) 0f else 1f
            var c = 0
            while (c < ch) {
                val a = if (isFloat) inputBuffer.float else inputBuffer.short / 32768f
                val b = if (base + c < m.head.size) m.head[base + c] else 0f

                // env-follow on B → transient → glue 侧链
                val ab = abs(b)
                envFast += coefEnvFast * (ab - envFast)
                envSlow += coefEnvSlow * (ab - envSlow)
                val transient = (envFast - envSlow).coerceAtLeast(0f)
                val glueDepth = (0.08f + 0.08f * style) * glueGate *
                    (0.35f + 0.65f * (envSlow / (envSlow + 0.04f)))
                val glue = 1f - glueDepth * (transient / 1.15f).coerceIn(0f, 1f)
                val gALowC  = gALow  * (1f - (1f - glue) * 0.45f)
                val gAMidC  = gAMid  * glue
                val gAHighC = gAHigh * glue

                // 三频 1-pole 分频：A 轨（当前曲）
                aLow[c] += coefLow * (a - aLow[c])
                val aHp = a - aLow[c]
                aMid[c] += coefMid * (aHp - aMid[c])
                val aHigh = aHp - aMid[c]

                // 三频 1-pole 分频：B 轨（head PCM）
                bLow[c] += coefLow * (b - bLow[c])
                val bHp = b - bLow[c]
                bMid[c] += coefMid * (bHp - bMid[c])
                val bHigh = bHp - bMid[c]

                var mixed =
                    (aLow[c] * gALowC + aMid[c] * gAMidC + aHigh * gAHighC) * aGain +
                    (bLow[c] * gBLow + bMid[c] * gBMid + bHigh * gBHigh)
                mixed *= fusionBreath
                // 【v452】混音中段响度补偿（填谷）：eqFusion 在 p≈0.3~0.6 时 A 高频已淡出、
                // B 中低频尚未进入，能量集中高频 → 响度塌陷（录屏实测谷底 -44dB，比前后低约 10dB），
                // 听感像"声音轻了一下"。这条平滑 makeup 曲线在中段补 +3.5dB，两端保持 1.0，
                // 不改融合时序/不跳前奏；后面的 final limiter 兜底，补完不会破音。
                val makeup = 1f + 0.42f * smooth01((p - 0.08f) / 0.22f) *
                    (1f - smooth01((p - 0.62f) / 0.30f))
                mixed *= makeup
                // 文档 §6.4 handoff gate：交接期整体 1→0 线性淡出，
                // 与 helper volume 0→1 互补（同一首 B、同一位置），消除硬切卡顿。
                mixed *= gateGain()

                // final limiter：true peak → 0.90，attack 0.5ms / release 150ms
                val peak = abs(mixed)
                val required = if (peak > 0.9f) (0.9f / peak).coerceAtMost(1f) else 1f
                val k = if (required < tpGain) coefTpAttack else coefTpRelease
                tpGain += k * (required - tpGain)
                mixed = (mixed * tpGain).coerceIn(-1f, 1f)

                if (isFloat) out.putFloat(mixed)
                else out.putShort((mixed * 32768f).toInt().coerceIn(-32768, 32767).toShort())
                c++
            }
            progressFrames = idx + 1
            f++
        }
        while (inputBuffer.hasRemaining()) {
            if (isFloat) out.putFloat(inputBuffer.float) else out.putShort(inputBuffer.short)
        }
        out.flip()
    }
}
