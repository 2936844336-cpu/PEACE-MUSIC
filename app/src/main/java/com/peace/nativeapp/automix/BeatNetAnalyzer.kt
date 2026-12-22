package com.peace.nativeapp.automix

import android.content.Context
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.LinkedHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/** 两首歌的节拍分析结果。 */
data class BeatNetPairAnalysis(
    val outgoing: BeatNetTrackAnalysis,
    val incoming: BeatNetTrackAnalysis,
)

/** 自动混音计划：从哪切、切多长、是否变速。 */
data class SmartAutoMixPlan(
    val outgoingStartMs: Long,
    val incomingStartMs: Long,
    val durationMs: Long,
    val outgoingEndRate: Float,
    val incomingStartRate: Float,
    val confidence: Double,
)

/**
 * BeatNet 节拍分析器（纯 Kotlin，无 NDK）。
 * 分析 32 秒窗口的音频，得出 BPM/节拍/强拍位置，再据此生成两曲交叉淡化计划。
 * 全部推理在后台线程；结果按 (uri, startMs) 缓存。
 */
class BeatNetAnalyzer(private val context: Context) : AutoCloseable {
    private data class CacheKey(val uri: String, val startMs: Long)

    private val inference by lazy { BeatNetInference(context) }
    private val audioDecoder = AndroidBeatNetDecoder(context)
    private val featureExtractor = BeatNetFeatureExtractor()
    private val analysisMutex = Mutex()
    private val cache = object : LinkedHashMap<CacheKey, BeatNetTrackAnalysis>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<CacheKey, BeatNetTrackAnalysis>?) = size > 8
    }

    /** 分析两首歌：outgoing 取尾部窗口，incoming 取头部窗口。uri 必须是可直接解码的音频地址。 */
    suspend fun analyzePair(
        outgoingUri: Uri,
        outgoingDurationMs: Long,
        incomingUri: Uri,
    ): BeatNetPairAnalysis = withContext(Dispatchers.Default) {
        analysisMutex.withLock {
            val start = (outgoingDurationMs - BEATNET_WINDOW_MS).coerceAtLeast(0)
            val outgoing = analyze(outgoingUri, start)
            val incoming = analyze(incomingUri, 0)
            BeatNetPairAnalysis(outgoing, incoming)
        }
    }

    /** 分析单曲（供 UI 展示 BPM 或补歌匹配用）。 */
    suspend fun analyze(uri: Uri, startMs: Long = 0): BeatNetTrackAnalysis = withContext(Dispatchers.Default) {
        analysisMutex.withLock { analyzeLocked(uri, startMs) }
    }

    private suspend fun analyzeLocked(uri: Uri, startMs: Long): BeatNetTrackAnalysis {
        val key = CacheKey(uri.toString(), startMs)
        synchronized(cache) { cache[key] }?.let { return it }
        val decoded = withContext(Dispatchers.IO) {
            audioDecoder.decode(uri, startMs, BEATNET_WINDOW_MS)
        }
        val features = featureExtractor.extract(decoded)
        currentCoroutineContext().ensureActive()
        val flattened = inference.predict(features)
        currentCoroutineContext().ensureActive()
        val activations = Array(BeatNetInference.FRAMES) { f ->
            floatArrayOf(flattened[f * 2], flattened[f * 2 + 1])
        }
        return BeatNetTemporalDecoder.decode(activations, startMs).also {
            synchronized(cache) { cache[key] = it }
        }
    }

    companion object {
        fun makePlan(
            pair: BeatNetPairAnalysis,
            outgoingDurationMs: Long,
            transitionBars: Int,
            tailCutBars: Int,
            tempoMatching: Boolean,
            maximumTempoAdjustmentPercent: Float,
        ): SmartAutoMixPlan? {
            val confidence = minOf(pair.outgoing.confidence, pair.incoming.confidence)
            if (!confidence.isFinite() || confidence < 0.08 ||
                pair.outgoing.beatsMs.isEmpty() || pair.incoming.beatsMs.isEmpty()) return null
            val outgoingBpm = pair.outgoing.bpm.takeIf { it.isFinite() && it > 0 } ?: return null
            val incomingBpm = pair.incoming.bpm.takeIf { it.isFinite() && it > 0 } ?: return null
            val alignedIncomingBpm = listOf(incomingBpm / 2, incomingBpm, incomingBpm * 2)
                .minBy { abs(it - outgoingBpm) }
            val requestedRate = outgoingBpm / alignedIncomingBpm
            val limit = maximumTempoAdjustmentPercent.coerceIn(0f, 8f) / 100.0
            val mayMatch = tempoMatching && abs(requestedRate - 1) <= limit + 1e-8
            val incomingRate = if (mayMatch) requestedRate.coerceIn(0.92, 1.08).toFloat() else 1f
            val outgoingRate = if (mayMatch) {
                (alignedIncomingBpm / outgoingBpm).coerceIn(1 - limit, 1 + limit).toFloat()
            } else 1f
            val outgoingBeatMs = 60_000.0 / outgoingBpm
            val incomingBeatMs = 60_000.0 / alignedIncomingBpm
            val requestedDuration = (transitionBars.coerceAtLeast(1) * 4 * (outgoingBeatMs + incomingBeatMs) / 2)
                .roundToInt().toLong().coerceIn(3_000L, 32_000L)
            val desiredEnd = (outgoingDurationMs - tailCutBars.coerceAtLeast(0) * 4 * outgoingBeatMs)
                .roundToInt().toLong().coerceAtLeast(requestedDuration)
            val targetStart = (desiredEnd - requestedDuration).coerceAtLeast(0L)
            val outgoingCandidates = if (pair.outgoing.downbeatsMs.isNotEmpty())
                pair.outgoing.downbeatsMs else pair.outgoing.beatsMs
            val outgoingStart = outgoingCandidates.minByOrNull { abs(it - targetStart) } ?: targetStart
            val incomingCandidates = if (pair.incoming.downbeatsMs.isNotEmpty())
                pair.incoming.downbeatsMs else pair.incoming.beatsMs
            val incomingStart = incomingCandidates.firstOrNull { it in 0L..8_000L } ?: 0L
            val duration = minOf(requestedDuration, (outgoingDurationMs - outgoingStart).coerceAtLeast(1_000L))
            return SmartAutoMixPlan(outgoingStart, incomingStart, duration, outgoingRate, incomingRate, confidence)
        }
    }

    override fun close() {
        synchronized(cache) { cache.clear() }
    }
}

/** 用 MediaExtractor/MediaCodec 解码 Uri 指定窗口的 PCM（22.05kHz 单声道），供 BeatNet 分析。 */
internal class AndroidBeatNetDecoder(private val context: Context) {
    suspend fun decode(uri: Uri, startMs: Long, durationMs: Long): FloatArray {
        val ctx = currentCoroutineContext()
        return try {
            runInterruptible(Dispatchers.IO) {
                val extractor = MediaExtractor()
                var codec: MediaCodec? = null
                var dataSource: MediaDataSource? = null
                try {
                    if (uri.scheme in setOf("http", "https")) {
                        // 网络音频：用轻量 URL MediaDataSource（支持 seek）
                        dataSource = UrlMediaDataSource(uri.toString())
                        extractor.setDataSource(dataSource)
                    } else {
                        extractor.setDataSource(context, uri, emptyMap())
                    }
                    val trackIndex = (0 until extractor.trackCount).firstOrNull { i ->
                        extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                    } ?: error("No audio track")
                    val inputFormat = extractor.getTrackFormat(trackIndex)
                    inputFormat.setInteger(MediaFormat.KEY_PRIORITY, 1)
                    val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Unknown codec")
                    extractor.selectTrack(trackIndex)
                    val startUs = startMs * 1_000L
                    val endUs = (startMs + durationMs) * 1_000L
                    extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                    codec = MediaCodec.createDecoderByType(mime)
                    codec.configure(inputFormat, null, null, 0)
                    codec.start()
                    val pcm = BeatNetPcmBuffer(durationMs)
                    var outRate = inputFormat.integerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100)
                    var outCh = inputFormat.integerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
                    var enc = android.media.AudioFormat.ENCODING_PCM_16BIT
                    var inputEnded = false
                    var outputEnded = false
                    val info = MediaCodec.BufferInfo()
                    while (!outputEnded) {
                        ctx.ensureActive()
                        if (!inputEnded) {
                            val ii = codec.dequeueInputBuffer(10_000)
                            if (ii >= 0) {
                                val buf = codec.getInputBuffer(ii) ?: error("No input buffer")
                                val st = extractor.sampleTime
                                val size = if (st < 0 || st >= endUs) -1 else extractor.readSampleData(buf, 0)
                                if (size < 0) {
                                    codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputEnded = true
                                } else {
                                    codec.queueInputBuffer(ii, 0, size, st, 0)
                                    extractor.advance()
                                }
                            }
                        }
                        when (val oi = codec.dequeueOutputBuffer(info, 10_000)) {
                            MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val fmt = codec.outputFormat
                                outRate = fmt.integerOrDefault(MediaFormat.KEY_SAMPLE_RATE, outRate)
                                outCh = fmt.integerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, outCh)
                                enc = fmt.integerOrDefault(MediaFormat.KEY_PCM_ENCODING, enc)
                            }
                            MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                            else -> if (oi >= 0) {
                                if (info.size > 0 && info.presentationTimeUs < endUs) {
                                    codec.getOutputBuffer(oi)?.let { out ->
                                        pcm.append(out, info.offset, info.size, info.presentationTimeUs,
                                            outCh, enc, outRate, startUs, endUs)
                                    }
                                }
                                outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                codec.releaseOutputBuffer(oi, false)
                            }
                        }
                    }
                    pcm.finish()
                    check(pcm.sampleCount > 0) { "No samples decoded" }
                    pcm.samples
                } finally {
                    runCatching { codec?.stop() }
                    runCatching { codec?.release() }
                    runCatching { extractor.release() }
                    runCatching { dataSource?.close() }
                }
            }
        } catch (e: Exception) {
            ctx.ensureActive()
            throw e
        }
    }
}

private fun MediaFormat.integerOrDefault(key: String, default: Int): Int =
    if (containsKey(key)) getInteger(key) else default
