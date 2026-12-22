package com.peace.nativeapp.automix

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Legato 式「前奏结束 / 尾奏开始」实时检测（能量包络驱动）。
 *
 * 移植自 Nefyra/Legato 的 BeatAnalyzer：
 *  - energyEnvelope：500ms 一帧的 RMS 能量包络
 *  - detectMixOut：尾部窗口里「最后一个仍处主体响度的块」之后 = 尾奏开始点
 *  - detectIntroEnd：头部窗口里「能量达到半峰值并保持」= 前奏结束点
 *
 * 解码复用项目已有的 [AndroidBeatNetDecoder]（22.05kHz 单声道 Float PCM，支持网络 Range seek）。
 * 结果按 uri+kind 做 LRU 缓存，避免同一首重复解码。
 *
 * 全部为纯音频特征计算，无外部依赖；任何失败都返回 null，由调用方回退到固定窗口逻辑。
 */
object LegatoFadeAnalyzer {
    /** 能量包络分帧步长（ms），与 Legato 一致。 */
    private const val ENERGY_BLOCK_MS = 500L
    /** 尾奏分析窗口（ms）。 */
    private const val TAIL_WINDOW_MS = 24_000L
    /** 前奏分析窗口（ms）。 */
    private const val HEAD_WINDOW_MS = 16_000L
    /** 前奏最多跳过的时长，超过则视为无意义前奏。 */
    private const val MAX_INTRO_SKIP_MS = 20_000L
    /** 尾奏最多裁剪的时长，避免砍掉过多正文。 */
    private const val MAX_OUTRO_CUT_MS = 45_000L

    data class TailStructure(
        /** 尾奏开始点（相对曲首，ms）；null 表示一直响到结尾或分析失败。 */
        val mixOutMs: Long?,
        /** 从混出点到曲尾的归一化能量包络（[0,1]，500ms 一帧），供淡出曲线跟随。 */
        val fadeOutEnvelope: FloatArray?,
    )

    data class HeadStructure(
        /** 前奏结束点（相对曲首，ms）；null 表示热启动或分析失败。 */
        val introEndMs: Long?,
    )

    private var decoder: AndroidBeatNetDecoder? = null
    private fun decoder(context: Context): AndroidBeatNetDecoder =
        decoder ?: synchronized(this) {
            decoder ?: AndroidBeatNetDecoder(context.applicationContext).also { decoder = it }
        }

    private val cache = object : LinkedHashMap<String, Any>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean = size > 16
    }

    /**
     * 精确分析入口：优先把整首顺序下载到本地（不依赖 Range），从本地文件任意 seek 解码PCM，
     * 尾奏/前奏点因此精确；本地下载失败才回退网络 Range（对不支持拖进度的源会失败，交由实时兜底）。
     * @param downloadIfNeeded 是否尝试本地下载（切歌预缓冲阶段=true，实时兜底阶段=false 避免频繁下载）
     */
    suspend fun analyzeTailPrecise(context: Context, uri: String, durationMs: Long,
                                   downloadIfNeeded: Boolean = true): TailStructure? =
        withContext(Dispatchers.IO) {
            if (uri.isEmpty() || durationMs < 20_000L) return@withContext null
            val key = "tail:$uri"
            synchronized(cache) { cache[key] as? TailStructure }?.let { return@withContext it }
            // 本地优先：整首顺序下载，规避不支持 Range 的音源
            val decodeUri = if (downloadIfNeeded) {
                LocalAnalysisCache.ensureLocal(context, uri) ?: uri
            } else uri
            try {
                val windowMs = minOf(TAIL_WINDOW_MS, durationMs)
                val startMs = durationMs - windowMs
                val pcm = decoder(context).decode(Uri.parse(decodeUri), startMs, windowMs)
                val env = energyEnvelope(pcm, BeatNetPcmBuffer.SAMPLE_RATE, BLOCK_MS_PRECISE)
                val mixOut = detectMixOutPrecise(env, startMs, durationMs, BLOCK_MS_PRECISE)
                val fromIdx = if (mixOut != null) {
                    ((mixOut - startMs) / BLOCK_MS_PRECISE).toInt().coerceIn(0, env.size - 1)
                } else 0
                val slice = if (env.size > 0) env.copyOfRange(fromIdx, env.size) else env
                val fadeEnv = normalizeEnvelope(slice)
                val result = TailStructure(mixOut, fadeEnv)
                    .also { synchronized(cache) { cache[key] = it } }
                com.peace.nativeapp.player.PlaybackDiag.log(
                    "STRUCT", "TAIL precise mixOut=${mixOut} dur=$durationMs local=${decodeUri != uri}")
                result
            } catch (t: Throwable) {
                com.peace.nativeapp.player.PlaybackDiag.log("STRUCT", "TAIL precise fail: ${t.message}")
                null
            }
        }

    suspend fun analyzeHeadPrecise(context: Context, uri: String,
                                   downloadIfNeeded: Boolean = true): HeadStructure? =
        withContext(Dispatchers.IO) {
            if (uri.isEmpty()) return@withContext null
            val key = "head:$uri"
            synchronized(cache) { cache[key] as? HeadStructure }?.let { return@withContext it }
            val decodeUri = if (downloadIfNeeded) {
                LocalAnalysisCache.ensureLocal(context, uri) ?: uri
            } else uri
            try {
                val windowMs = HEAD_WINDOW_MS
                val pcm = decoder(context).decode(Uri.parse(decodeUri), 0L, windowMs)
                val env = energyEnvelope(pcm, BeatNetPcmBuffer.SAMPLE_RATE, BLOCK_MS_PRECISE)
                val introEnd = detectIntroEndPrecise(normalizeEnvelope(env))
                val result = HeadStructure(introEnd)
                    .also { synchronized(cache) { cache[key] = it } }
                com.peace.nativeapp.player.PlaybackDiag.log(
                    "STRUCT", "HEAD precise introEnd=$introEnd local=${decodeUri != uri}")
                result
            } catch (t: Throwable) {
                com.peace.nativeapp.player.PlaybackDiag.log("STRUCT", "HEAD precise fail: ${t.message}")
                null
            }
        }

    /**
     * 从已下载到本地的文件精确重算尾奏，并把结果按原 uri 写入缓存（供后续命中）。
     * @return Pair(mixOutMs, fadeOutEnvelope)
     */
    suspend fun reanalyzeFromLocal(context: Context, localUri: String,
                                   originalUri: String, durationMs: Long): Pair<Long?, FloatArray?>? =
        withContext(Dispatchers.IO) {
            if (durationMs < 20_000L) return@withContext null
            try {
                val windowMs = minOf(TAIL_WINDOW_MS, durationMs)
                val startMs = durationMs - windowMs
                val pcm = decoder(context).decode(Uri.parse(localUri), startMs, windowMs)
                val env = energyEnvelope(pcm, BeatNetPcmBuffer.SAMPLE_RATE, BLOCK_MS_PRECISE)
                val mixOut = detectMixOutPrecise(env, startMs, durationMs, BLOCK_MS_PRECISE)
                val fromIdx = if (mixOut != null) {
                    ((mixOut - startMs) / BLOCK_MS_PRECISE).toInt().coerceIn(0, env.size - 1)
                } else 0
                val slice = if (env.size > 0) env.copyOfRange(fromIdx, env.size) else env
                val fadeEnv = normalizeEnvelope(slice)
                synchronized(cache) { cache["tail:$originalUri"] = TailStructure(mixOut, fadeEnv) }
                Pair(mixOut, fadeEnv)
            } catch (t: Throwable) {
                null
            }
        }

    /** 兼容旧调用：analyzeTail/analyzeHead 保留，内部转精确分析。 */
    suspend fun analyzeTail(context: Context, uri: String, durationMs: Long): TailStructure? =
        analyzeTailPrecise(context, uri, durationMs, downloadIfNeeded = true)

    suspend fun analyzeHead(context: Context, uri: String): HeadStructure? =
        analyzeHeadPrecise(context, uri, downloadIfNeeded = true)

    fun clearCache() { synchronized(cache) { cache.clear() } }

    // ── 以下算法逐行对齐 Legato BeatAnalyzer ──────────────────────────

    /** 每 500ms 一帧的 RMS 能量（旧算法保留）。 */
    private fun energyEnvelope(samples: FloatArray, sampleRate: Int): FloatArray =
        energyEnvelope(samples, sampleRate, ENERGY_BLOCK_MS)

    /** 按指定步长（ms）分帧的 RMS 能量，步长越小定位越精确。 */
    private fun energyEnvelope(samples: FloatArray, sampleRate: Int, blockMs: Long): FloatArray {
        val blockSize = (sampleRate * blockMs / 1000L).coerceAtLeast(1).toInt()
        val numBlocks = samples.size / blockSize
        val env = FloatArray(numBlocks)
        for (b in 0 until numBlocks) {
            var sum = 0f
            val offset = b * blockSize
            for (i in 0 until blockSize) {
                val s = samples[offset + i]
                sum += s * s
            }
            env[b] = sqrt(sum / blockSize)
        }
        return env
    }

    /** 按自身峰值归一到 [0,1]，跨平台响度可比。 */
    private fun normalizeEnvelope(env: FloatArray): FloatArray {
        if (env.isEmpty()) return env
        var mx = 0f
        for (v in env) if (v > mx) mx = v
        if (mx <= 0f) mx = 1f
        return FloatArray(env.size) { env[it] / mx }
    }

    private fun percentile(values: FloatArray, p: Float): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.size - 1)]
    }

    /**
     * 尾奏开始点：尾部窗口里「最后一个仍达到主体响度(0.75分位的一半)的块」之后。
     * 若一直响到结尾（剩余不足 3s）或需要裁剪超过上限，则返回边界值/放弃。
     */
    private fun detectMixOut(env: FloatArray, windowStartMs: Long, durationMs: Long): Long? {
        if (env.size < 8 || durationMs <= 0) return null
        val ref = percentile(env, 0.75f)
        if (ref <= 0f) return null
        var lastLoudBlock = -1
        for (i in env.indices.reversed()) {
            if (env[i] >= 0.5f * ref) { lastLoudBlock = i; break }
        }
        if (lastLoudBlock < 0) return null
        val mixOutMs = windowStartMs + (lastLoudBlock + 1L) * ENERGY_BLOCK_MS
        if (durationMs - mixOutMs < 3_000L) return null
        return max(mixOutMs, durationMs - MAX_OUTRO_CUT_MS)
    }

    /**
     * 前奏结束点：归一化包络里「第一个达到半峰值并保持」的块。
     * 热启动（开头即响）或包络过短/过平则返回 null。
     */
    private fun detectIntroEnd(env: FloatArray): Long? {
        if (env.size < 4) return null
        val maxV = env.maxOrNull() ?: return null
        if (maxV <= 1e-4f) return null
        val threshold = 0.5f * maxV
        for (i in 0 until env.size - 1) {
            if (env[i] >= threshold && env[i + 1] >= 0.6f * threshold) {
                val ms = i * ENERGY_BLOCK_MS
                if (ms <= MAX_INTRO_SKIP_MS) return ms
                return null
            }
        }
        return null
    }

    // ── 精确算法（细帧 + 稳态判定，配合本地整曲解码）──────────────────

    /** 精确分析分帧步长：250ms，比旧 500ms 定位更准。 */
    private const val BLOCK_MS_PRECISE = 250L

    /**
     * 精确尾奏开始点：尾部窗口平滑能量里，从后往前找「最后一个仍达到主体能量的块」，
     * 之后即为尾奏。用 3 帧滑动均值抗抖动，阈值相对本曲高分位，跨响度可比。
     */
    private fun detectMixOutPrecise(env: FloatArray, windowStartMs: Long,
                                    durationMs: Long, blockMs: Long): Long? {
        if (env.size < 8 || durationMs <= 0) return null
        val smooth = FloatArray(env.size) { i ->
            val from = (i - 1).coerceAtLeast(0)
            val to = (i + 1).coerceAtMost(env.size - 1)
            var s = 0f; var n = 0
            for (k in from..to) { s += env[k]; n++ }
            s / n.coerceAtLeast(1)
        }
        val ref = percentile(smooth, 0.75f)
        if (ref <= 0f) return null
        var lastLoud = -1
        for (i in smooth.indices.reversed()) {
            if (smooth[i] >= 0.38f * ref) { lastLoud = i; break }
        }
        if (lastLoud < 0) return null
        // 至少保留 2 帧尾奏余量，避免把正文尾巴砍掉
        val mixOutMs = windowStartMs + (lastLoud + 2L) * blockMs
        if (durationMs - mixOutMs < 3_000L) return null
        return max(mixOutMs, durationMs - MAX_OUTRO_CUT_MS)
    }

    /**
     * 精确前奏结束点：归一化能量首次连续 2 帧达到「主体稳态」的 0.42 且之后保持上升/稳定。
     * 用动态阈值（高分位）而非固定半峰值，避免响尾前奏被误判。
     */
    private fun detectIntroEndPrecise(env: FloatArray): Long? {
        if (env.size < 6) return null
        val peak = percentile(env, 0.9f)
        if (peak <= 1e-4f) return null
        val threshold = 0.42f * peak
        // 主体稳态：从第 3 帧起的中位，作为"正常音量"参考
        val bodyStart = 2.coerceAtMost(env.size - 1)
        val body = env.copyOfRange(bodyStart, env.size)
        val bodyRef = percentile(body, 0.5f).coerceAtLeast(threshold)
        for (i in 0 until env.size - 2) {
            if (env[i] >= threshold && env[i + 1] >= threshold &&
                env[i + 2] >= 0.7f * bodyRef) {
                val ms = i * BLOCK_MS_PRECISE
                if (ms <= MAX_INTRO_SKIP_MS) return ms
                return null
            }
        }
        return null
    }
}
