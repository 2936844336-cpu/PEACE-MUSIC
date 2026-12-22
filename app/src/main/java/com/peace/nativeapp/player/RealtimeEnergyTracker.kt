package com.peace.nativeapp.player

import android.media.AudioFormat
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import java.nio.ByteBuffer
import java.util.ArrayDeque
import kotlin.math.sqrt

/**
 * 实时能量追踪器：通过 [TeeAudioProcessor] 旁路拿到【正在播放】的 PCM，边播边算短时能量，
 * 实时判定「尾奏开始」——完全不依赖 HTTP Range seek，因此任何不能拖进度的网络音源都能用。
 *
 * 设计要点（避免交叉淡化时两首歌的能量混在一起）：
 *  - [acceptInput] 由 PlaybackService 门控：只有当前主播放器单独出声时才为 true；
 *    crossfade 期间置 false，丢弃副播放器的旁路数据。
 *  - 切歌 / seek / 扶正后由 Service 显式调用 [resetSong]，不依赖 AudioProcessor.flush
 *    （因为主副播放器共用同一个 sink 实例，副的 flush 会误清主的状态）。
 *  - 全部计算在音频渲染线程完成，对外暴露的字段用 @Volatile，供主线程 tick 轮询。
 */
object RealtimeEnergyTracker {
    /** 门控：只有主播放器单独出声时才收集数据。 */
    @Volatile var acceptInput: Boolean = false
    /** 当前歌总时长（ms），由 Service 在元数据就绪时写入，用于限制过早判定。 */
    @Volatile var songDurationMs: Long = 0L

    /** 是否已实时判定进入尾奏。 */
    @Volatile var tailDetected: Boolean = false
        private set
    /** 判定尾奏时已播放的进度（ms），供日志验证。 */
    @Volatile var tailAtMs: Long = 0L
        private set
    /** 最近一次能量基线（用于验证日志）。 */
    @Volatile var baseline: Float = 0f
        private set
    /** 最近的短时能量（用于验证日志）。 */
    @Volatile var currentEnergy: Float = 0f
        private set

    private const val BUCKET_MS = 100L
    private const val MAX_BUCKETS = 600            // 最多保留 60 秒能量历史
    private const val MIN_PROGRESS_RATIO = 0.45f   // 不过半不判尾奏，避开间奏误判
    private const val LOW_RATIO = 0.58f            // 能量低于基线的该比例视为进入尾奏
    private const val SUSTAIN_BUCKETS = 6          // 连续 6 桶（约 0.6s）走低才确认

    private var sampleRate = 48_000
    private var encoding = AudioFormat.ENCODING_PCM_16BIT
    private var bucketFrames = 4_800
    private var accSumSq = 0.0
    private var accFrames = 0
    private val energies = ArrayDeque<Float>()
    private var elapsedMs = 0L
    private var lowStreak = 0

    /** 交给 TeeAudioProcessor 的旁路 sink（全局单例，主副播放器共用实例、靠门控区分）。 */
    val sink = object : TeeAudioProcessor.AudioBufferSink {
        override fun flush(sampleRateHz: Int, channelCount: Int, pcmEncoding: Int) {
            // 不在这里 reset：副播放器 flush 会误清主状态。重置完全交给 Service 显式调用。
            sampleRate = if (sampleRateHz > 0) sampleRateHz else 48_000
            encoding = pcmEncoding
            bucketFrames = (sampleRate * BUCKET_MS / 1000L).coerceAtLeast(1).toInt()
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (!acceptInput) return
            try {
                val frames = buffer.remaining() / 2 // 按 16bit 单声道近似；浮点同样是每样本 2 字节的背景噪声量级
                if (frames <= 0) return
                val isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
                if (isFloat) {
                    val fb = buffer.asFloatBuffer()
                    val n = fb.remaining()
                    var i = 0
                    while (i < n) {
                        val s = fb.get(i)
                        accSumSq += s.toDouble() * s
                        accFrames++
                        if (accFrames >= bucketFrames) closeBucket()
                        i++
                    }
                } else {
                    val bb = buffer.asShortBuffer()
                    val n = bb.remaining()
                    var i = 0
                    while (i < n) {
                        val s = bb.get(i).toInt() / 32768f
                        accSumSq += s.toDouble() * s
                        accFrames++
                        if (accFrames >= bucketFrames) closeBucket()
                        i++
                    }
                }
            } catch (_: Throwable) {
                // 旁路分析绝不能影响播放
            }
        }
    }

    private fun closeBucket() {
        val rms = if (accFrames > 0) sqrt(accSumSq / accFrames).toFloat() else 0f
        accSumSq = 0.0
        accFrames = 0
        elapsedMs += BUCKET_MS
        energies.addLast(rms)
        while (energies.size > MAX_BUCKETS) energies.removeFirst()
        currentEnergy = rms

        if (tailDetected || songDurationMs <= 0) return
        // 不过半不判尾奏
        if (elapsedMs < songDurationMs * MIN_PROGRESS_RATIO) return
        if (energies.size < SUSTAIN_BUCKETS + 4) return
        // 基线取已播放部分的中高分位，避免被尾奏拉低
        val sorted = energies.sorted()
        val base = sorted[(sorted.size * 0.70f).toInt().coerceIn(0, sorted.size - 1)]
        baseline = base
        if (base <= 1e-5f) return
        // 最近连续若干桶都低于基线阈值 → 判定尾奏
        var low = true
        for (i in energies.size - SUSTAIN_BUCKETS until energies.size) {
            if (i < 0) continue
            if (energies.elementAt(i) >= base * LOW_RATIO) { low = false; break }
        }
        if (low) {
            tailDetected = true
            tailAtMs = elapsedMs
        }
    }

    /** 切歌/seek/扶正后重置一首歌的检测状态。 */
    fun resetSong(durationMs: Long = songDurationMs) {
        accSumSq = 0.0
        accFrames = 0
        elapsedMs = 0L
        lowStreak = 0
        energies.clear()
        tailDetected = false
        tailAtMs = 0L
        baseline = 0f
        currentEnergy = 0f
        songDurationMs = durationMs
    }

    /** 验证日志载荷。 */
    fun diag(): String =
        "RT elapsed=${elapsedMs}ms dur=${songDurationMs}ms base=%.4f cur=%.4f tail=$tailDetected@${tailAtMs}ms"
            .format(baseline, currentEnergy)
}
