package com.peace.nativeapp.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 内置实时音质检测器（移植网站 detectAudioInfo / PMAndroid.probeAudioInfo）：
 * 用 HTTP Range 只读音频文件头部（前 256KB），解析容器头拿到真实采样率/位深/编码，
 * 不下载整首歌。FLAC 读 STREAMINFO，MP3 读帧头，M4A/AAC 读 ftyp。
 * 缓存已探测结果（按平台:歌名），切歌回来不重复请求。
 */
object AudioProbe {
    data class Info(
        val codec: String = "",
        val sampleRate: Int = 0,
        val bitDepth: Int = 0,
        val bitrateKbps: Int = 0,
    ) {
        /** 格式化成徽标文字：192kHz/24bit · FLAC / 44.1kHz · MP3 */
        fun badge(): String {
            if (codec.isEmpty()) return ""
            val sr = when {
                sampleRate >= 1000 -> {
                    val k = sampleRate / 1000.0
                    (if (sampleRate % 1000 == 0) k.toInt().toString() else String.format("%.1f", k)) + "kHz"
                }
                sampleRate > 0 -> "${sampleRate}Hz"
                else -> ""
            }
            return when (codec.uppercase()) {
                "FLAC" -> if (sr.isEmpty()) "FLAC"
                          else sr + (if (bitDepth > 0) "/${bitDepth}bit" else "") + " · FLAC"
                "MP3", "M4A", "AAC", "OGG", "OPUS" -> {
                    val label = if (codec.uppercase() == "M4A") "AAC" else codec.uppercase()
                    if (sr.isEmpty()) label else "$sr · $label"
                }
                else -> sr
            }
        }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val cache = ConcurrentHashMap<String, Info>()

    /** key = 平台:歌名，命中缓存直接返回 */
    fun cached(key: String): Info? = cache[key]

    /** 清除某曲的探测缓存：切换音质后强制重新探测真实音频参数。 */
    fun clear(key: String) { cache.remove(key) }

    suspend fun probe(url: String, cacheKey: String = ""): Info = withContext(Dispatchers.IO) {
        if (cacheKey.isNotEmpty()) cache[cacheKey]?.let { if (it.codec.isNotEmpty()) return@withContext it }
        val info = probeInternal(url)
        if (info.codec.isNotEmpty() && cacheKey.isNotEmpty()) cache[cacheKey] = info
        info
    }

    private fun probeInternal(url: String): Info {
        if (url.isEmpty()) return Info()
        try {
            val req = Request.Builder().url(url)
                .header("Range", "bytes=0-262143")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return Info()
                val buf = resp.body?.byteStream()?.readBytes() ?: return Info()
                if (buf.size < 4) return Info()
                val ascii = { a: Int, b: Int ->
                    if (b <= buf.size) String(buf, a, b - a, Charsets.US_ASCII) else ""
                }

                // FLAC: "fLaC" + metadata blocks，type=0 STREAMINFO 含采样率/位深
                if (ascii(0, 4) == "fLaC") {
                    var off = 4
                    while (off + 4 <= buf.size) {
                        val last = (buf[off].toInt() and 0x80) != 0
                        val type = buf[off].toInt() and 0x7f
                        val len = ((buf[off + 1].toInt() and 0xff) shl 16) or
                                  ((buf[off + 2].toInt() and 0xff) shl 8) or (buf[off + 3].toInt() and 0xff)
                        val body = off + 4
                        if (type == 0 && body + 18 <= buf.size) {
                            val sr = ((buf[body + 10].toInt() and 0xff) shl 12) or
                                     ((buf[body + 11].toInt() and 0xff) shl 4) or
                                     ((buf[body + 12].toInt() and 0xff) shr 4)
                            val ch = ((buf[body + 12].toInt() shr 1) and 0x7) + 1
                            val bd = (((buf[body + 12].toInt() and 0x1) shl 4) or
                                      ((buf[body + 13].toInt() and 0xff) shr 4)) + 1
                            return Info("FLAC", sr, bd)
                        }
                        if (last) break
                        off = body + len
                    }
                    return Info("FLAC", 0, 0)
                }

                // M4A/AAC: offset 4 为 "ftyp"
                if (ascii(4, 8) == "ftyp") return Info("M4A")

                // OGG/Opus
                if (ascii(0, 4) == "OggS") return Info("OGG")
                if (ascii(0, 4).lowercase() == "opus") return Info("OPUS")

                // MP3: 跳过 ID3v2，找 0xFF Ex 帧同步字
                var p = 0
                if (ascii(0, 3) == "ID3" && buf.size >= 10) {
                    p = 10 + (((buf[6].toInt() and 0x7f) shl 21) or
                              ((buf[7].toInt() and 0x7f) shl 14) or
                              ((buf[8].toInt() and 0x7f) shl 7) or (buf[9].toInt() and 0x7f))
                }
                while (p + 4 <= buf.size) {
                    if ((buf[p].toInt() and 0xff) == 0xFF && (buf[p + 1].toInt() and 0xE0) == 0xE0) {
                        val ver = (buf[p + 1].toInt() shr 3) and 0x3
                        val layer = (buf[p + 1].toInt() shr 1) and 0x3
                        val srIdx = (buf[p + 2].toInt() shr 2) and 0x3
                        val brIdx = (buf[p + 2].toInt() shr 4) and 0xF
                        if (ver == 1 || layer == 0 || srIdx == 3 || brIdx == 0 || brIdx == 15) { p++; continue }
                        val srTable = mapOf(3 to intArrayOf(44100, 48000, 32000),
                                            2 to intArrayOf(22050, 24000, 16000),
                                            0 to intArrayOf(11025, 12000, 8000))
                        val brTable = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
                        val sr = srTable[ver]?.getOrNull(srIdx) ?: 0
                        val br = if (ver == 3) brTable.getOrElse(brIdx) { 0 } else 0
                        return Info("MP3", sr, 16, br)
                    }
                    p++
                }
            }
        } catch (_: Exception) {}
        return Info()
    }
}
