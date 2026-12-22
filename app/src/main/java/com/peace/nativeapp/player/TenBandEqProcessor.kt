package com.peace.nativeapp.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow

/**
 * 十段图形均衡器 AudioProcessor（纯软件 DSP，不依赖系统 Equalizer）。
 *
 * 常驻音频链（格式匹配时 isActive 恒 true），由静态 [State] 提供实时设置：
 * - UI 滑块写 [State] 的增益/开关，DSP 线程每个 buffer 读一次快照，实时生效；
 * - 关闭或全 0 增益时 biquad 为单位响应，听感等同原声；
 * - 只接管 16bit PCM（单/双声道），其它格式 onConfigure 返回 NOT_SET 直通，绝不导致播放异常。
 */
class TenBandEqProcessor : BaseAudioProcessor() {

    data class Settings(
        val enabled: Boolean,
        val bandsDb: FloatArray,
        val masterGainDb: Float = 0f
    )

    /** 跨线程共享的设置快照（UI 写、DSP 读），AtomicReference 保证可见性与原子替换。 */
    object State {
        private val ref = AtomicReference(Settings(false, FloatArray(10)))

        fun get(): Settings = ref.get()
        fun set(enabled: Boolean, bandsDb: FloatArray, masterGainDb: Float = 0f) {
            ref.set(Settings(enabled, bandsDb.copyOf(), masterGainDb))
        }
        fun setEnabled(enabled: Boolean) {
            val cur = ref.get()
            ref.set(Settings(enabled, cur.bandsDb.copyOf(), cur.masterGainDb))
        }
        fun isActive(): Boolean = ref.get().enabled
        fun bands(): FloatArray = ref.get().bandsDb.copyOf()
    }

    private var equalizer: TenBandEqualizer? = null
    private var temp = FloatArray(0)
    private var lastSettings: Settings? = null
    private var currentMasterLinear = 1f
    private var customOut: ByteBuffer? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT &&
            inputAudioFormat.channelCount in 1..2
        ) {
            equalizer = TenBandEqualizer(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
            lastSettings = null
            currentMasterLinear = 1f
            inputAudioFormat
        } else {
            equalizer = null
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    /** 格式匹配即常驻；开关由 DSP 内部 bypass，避免中途改设置重建音频链。 */
    override fun isActive(): Boolean = equalizer != null

    private fun applySettings(eq: TenBandEqualizer) {
        val s = State.get()
        val same = lastSettings?.let {
            it.enabled == s.enabled && it.masterGainDb == s.masterGainDb && it.bandsDb.contentEquals(s.bandsDb)
        } == true
        if (same) return
        eq.setEnabled(s.enabled)
        s.bandsDb.forEachIndexed { i, g -> eq.setBandGain(i, g) }
        currentMasterLinear = masterLinear(s.masterGainDb)
        lastSettings = Settings(s.enabled, s.bandsDb.copyOf(), s.masterGainDb)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val eq = equalizer
        if (eq == null) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }
        applySettings(eq)

        val ch = inputAudioFormat.channelCount
        val frames = remaining / (ch * 2)
        val need = frames * ch
        if (temp.size < need) temp = FloatArray(need)

        val pos = inputBuffer.position()
        for (i in 0 until need) {
            temp[i] = inputBuffer.getShort(pos + i * 2).toInt() / 32768f
        }

        val s = State.get()
        if (s.enabled) {
            eq.process(temp, frames)
            if (kotlin.math.abs(s.masterGainDb) > 0.001f) {
                val target = masterLinear(s.masterGainDb)
                val start = currentMasterLinear
                for (frame in 0 until frames) {
                    val g = if (frames <= 1) target else start + (target - start) * ((frame + 1f) / frames)
                    val off = frame * ch
                    for (c in 0 until ch) temp[off + c] *= g
                }
                currentMasterLinear = target
            }
        }

        val out = replaceOutputBuffer(remaining)
        out.order(ByteOrder.nativeOrder())
        for (i in 0 until need) {
            val v = temp[i].coerceIn(-1f, 1f)
            out.putShort((if (v < 0) v * 32768f else v * 32767f).toInt().toShort())
        }
        val consumed = need * 2
        inputBuffer.position(pos + consumed)
        while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        out.flip()
    }

    private fun masterLinear(db: Float): Float =
        10.0.pow(db.coerceIn(-12f, 12f) / 20.0).toFloat()

    override fun onFlush() {
        equalizer?.reset()
        lastSettings = null
        currentMasterLinear = 1f
        // BaseAudioProcessor.flush() 已把 inputAudioFormat 设为待处理格式；重建滤波器清历史
        val f = inputAudioFormat
        if (f != AudioProcessor.AudioFormat.NOT_SET &&
            f.encoding == C.ENCODING_PCM_16BIT && f.channelCount in 1..2
        ) {
            equalizer = TenBandEqualizer(f.sampleRate, f.channelCount)
        }
    }

    override fun onReset() {
        equalizer = null
        lastSettings = null
        currentMasterLinear = 1f
        customOut = null
    }
}
