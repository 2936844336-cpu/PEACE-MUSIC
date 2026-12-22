package com.peace.nativeapp.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.peace.nativeapp.automix.UrlMediaDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 下一首「头部 PCM」解码器 —— 对应文档 §6.2 AuraMixHeadSource。
 *
 * 【v447】直接解码成【目标采样率的真立体声】交错 FloatArray：
 *  旧版先降到 22.05k mono 再复制到左右（左右完全相同、带宽只有 11k），
 *  与 helper 实时播放的 192k 真立体声混在一起时音色严重不匹配 →「不和谐、卡顿感」。
 *  现在按目标采样率/声道解码 + 线性重采样，head 与 helper 音色一致，交叉才和谐。
 */
class HeadPcmDecoder(private val context: Context) {

    data class Result(
        val pcm: FloatArray,
        val sampleRate: Int,
        val channels: Int,
        val frames: Int,
    )

    suspend fun decode(
        uri: Uri,
        startMs: Long,
        durationMs: Long,
        targetRate: Int,
        targetChannels: Int,
    ): Result {
        val ctx = currentCoroutineContext()
        return runInterruptible(Dispatchers.IO) {
            val extractor = MediaExtractor()
            var codec: MediaCodec? = null
            var dataSource: MediaDataSource? = null
            try {
                if (uri.scheme in setOf("http", "https")) {
                    dataSource = UrlMediaDataSource(uri.toString())
                    extractor.setDataSource(dataSource)
                } else {
                    extractor.setDataSource(context, uri, emptyMap())
                }
                val track = (0 until extractor.trackCount).firstOrNull { i ->
                    extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                } ?: error("no audio track")
                val fmt = extractor.getTrackFormat(track)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: error("no mime")
                extractor.selectTrack(track)
                val startUs = startMs * 1_000L
                val endUs = (startMs + durationMs) * 1_000L
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(fmt, null, null, 0)
                codec.start()

                val outFrames = ((durationMs * targetRate + 999) / 1_000).toInt()
                val outCh = targetChannels.coerceIn(1, 2)
                // 真立体声交错缓冲（目标采样率），直接作为 head PCM
                val pcm = FloatArray(outFrames * outCh)
                var pcmCount = 0
                var srcRate = fmt.integerOrDefault(MediaFormat.KEY_SAMPLE_RATE, 44_100)
                var srcCh = fmt.integerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, 2)
                var srcEnc = fmt.integerOrDefault(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                var written = 0L
                var prevL = 0f
                var prevR = 0f
                var inputEnded = false
                var outputEnded = false
                val info = MediaCodec.BufferInfo()

                while (!outputEnded) {
                    ctx.ensureActive()
                    if (!inputEnded) {
                        val ii = codec.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = codec.getInputBuffer(ii) ?: break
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
                            val of = codec.outputFormat
                            srcRate = of.integerOrDefault(MediaFormat.KEY_SAMPLE_RATE, srcRate)
                            srcCh = of.integerOrDefault(MediaFormat.KEY_CHANNEL_COUNT, srcCh)
                            srcEnc = of.integerOrDefault(MediaFormat.KEY_PCM_ENCODING, srcEnc)
                        }
                        MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                        else -> if (oi >= 0) {
                            if (info.size > 0 && info.presentationTimeUs < endUs) {
                                codec.getOutputBuffer(oi)?.let { out ->
                                    val relStartUs = (info.presentationTimeUs - startUs).coerceAtLeast(0)
                                    val r = appendStereo(
                                        out, info.offset, info.size, srcCh, srcEnc, srcRate,
                                        targetRate, outCh, relStartUs, pcm, { pcmCount }, { pcmCount = it },
                                        written, prevL, prevR,
                                    )
                                    written = r.first; prevL = r.second; prevR = r.third
                                }
                            }
                            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            codec.releaseOutputBuffer(oi, false)
                        }
                    }
                }
                check(pcmCount > targetRate / 2) { "head pcm too short ($pcmCount)" }
                Result(pcm, targetRate, outCh, outFrames)
            } finally {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                runCatching { extractor.release() }
                runCatching { dataSource?.close() }
            }
        }
    }

    /**
     * 把一个 codec 输出 buffer 追加到【目标采样率立体声】缓冲，按时间戳定位、线性重采样保持跨 buffer 连续。
     * 保留左右声道（不再降到 mono），使 head 与 helper 实时播放音色一致。
     */
    private fun appendStereo(
        buf: ByteBuffer,
        offset: Int,
        size: Int,
        srcCh: Int,
        enc: Int,
        srcRate: Int,
        targetRate: Int,
        outCh: Int,
        relStartUs: Long,
        pcm: FloatArray,
        getCount: () -> Int,
        setCount: (Int) -> Unit,
        startWritten: Long,
        startPrevL: Float,
        startPrevR: Float,
    ): Triple<Long, Float, Float> {
        val bytesPer = when (enc) {
            AudioFormat.ENCODING_PCM_FLOAT, AudioFormat.ENCODING_PCM_32BIT -> 4
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> 2
        }
        val frameBytes = bytesPer * srcCh
        val frames = size / frameBytes
        val relStartFrames = (relStartUs * srcRate / 1_000_000L).toInt().coerceAtLeast(0)
        val dup = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var written = startWritten
        var prevL = startPrevL
        var prevR = startPrevR
        var f = 0
        while (f < frames) {
            var l = 0f
            var r = 0f
            var c = 0
            while (c < srcCh) {
                val s = dup.readSample(enc, offset + f * frameBytes + c * bytesPer)
                if (c == 0) l = s
                if (c == 1) r = s
                if (srcCh == 1) r = s
                c++
            }
            val srcFrame = relStartFrames + f
            val targetFrame = srcFrame.toLong() * targetRate / srcRate
            while (written <= targetFrame && getCount() < pcm.size / outCh) {
                val srcIdx = written * srcRate / targetRate
                val frac = (srcIdx - srcFrame).toFloat()
                val vl = if (written == 0L) l else prevL + (l - prevL) * frac
                val vr = if (written == 0L) r else prevR + (r - prevR) * frac
                val base = getCount() * outCh
                pcm[base] = vl.coerceIn(-1f, 1f)
                if (outCh > 1) pcm[base + 1] = vr.coerceIn(-1f, 1f)
                setCount(getCount() + 1)
                written++
            }
            prevL = l
            prevR = r
            if (getCount() >= pcm.size / outCh) break
            f++
        }
        return Triple(written, prevL, prevR)
    }

    companion object {
        private fun MediaFormat.integerOrDefault(key: String, default: Int): Int =
            if (containsKey(key)) getInteger(key) else default
    }
}

private fun ByteBuffer.readSample(enc: Int, pos: Int): Float = when (enc) {
    AudioFormat.ENCODING_PCM_FLOAT -> getFloat(pos)
    AudioFormat.ENCODING_PCM_8BIT -> (get(pos).toInt() and 0xff).minus(128) / 128f
    AudioFormat.ENCODING_PCM_16BIT -> getShort(pos) / 32768f
    AudioFormat.ENCODING_PCM_32BIT -> getInt(pos) / 2147483648f
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
        val v = (get(pos).toInt() and 0xff) or
            ((get(pos + 1).toInt() and 0xff) shl 8) or
            ((get(pos + 2).toInt() and 0xff) shl 16)
        v / 8388608f
    }
    else -> 0f
}
