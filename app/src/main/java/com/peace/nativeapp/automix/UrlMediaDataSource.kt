package com.peace.nativeapp.automix

import android.media.MediaDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 基于 OkHttp Range 请求的可 seek 网络 MediaDataSource，供 MediaExtractor 分析在线音频。
 * 只读取 BeatNet 分析所需的 32 秒窗口，不做整曲缓存。
 */
internal class UrlMediaDataSource(private val url: String) : MediaDataSource() {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private var stream: java.io.InputStream? = null
    private var connection: okhttp3.Response? = null
    private var currentStart = -1L
    private var currentEnd = -1L
    private var currentPos = -1L
    private var contentLength = -1L

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position != currentPos) openRange(position)
        val s = stream ?: return -1
        val available = (currentEnd - currentPos).toInt().coerceAtMost(size)
        if (available <= 0) return -1
        var read = 0
        while (read < available) {
            val n = s.read(buffer, offset + read, available - read)
            if (n < 0) break
            read += n
        }
        currentPos += read
        return read
    }

    @Synchronized
    override fun getSize(): Long {
        if (contentLength < 0) {
            try {
                val resp = client.newCall(Request.Builder().url(url).head().build()).execute()
                resp.use { contentLength = it.body?.contentLength() ?: -1L }
            } catch (_: Exception) {}
        }
        return contentLength
    }

    private fun openRange(position: Long) {
        closeCurrent()
        val req = Request.Builder().url(url)
            .header("Range", "bytes=$position-").build()
        val resp = try {
            client.newCall(req).execute()
        } catch (e: IOException) { throw e }
        val body = resp.body ?: throw IOException("Empty response")
        if (resp.code !in 200..299) {
            resp.close()
            throw IOException("HTTP ${resp.code}")
        }
        connection = resp
        stream = body.byteStream()
        currentStart = position
        currentPos = position
        // 长度取剩余；若服务器忽略 Range 从头返回（200），需要跳过差值
        val len = body.contentLength()
        currentEnd = if (resp.code == 206) {
            if (len > 0) position + len else Long.MAX_VALUE
        } else {
            // 200 全量返回：丢弃从头到 position 的字节
            var skip = position
            val buf = ByteArray(8192)
            while (skip > 0) {
                val n = stream?.read(buf, 0, minOf(skip, buf.size.toLong()).toInt()) ?: -1
                if (n < 0) break
                skip -= n
            }
            Long.MAX_VALUE
        }
        if (contentLength < 0 && resp.code == 206) {
            val cr = resp.header("Content-Range")
            if (cr != null && cr.contains("/")) {
                contentLength = cr.substringAfterLast('/').toLongOrNull() ?: -1L
            }
        }
    }

    private fun closeCurrent() {
        try { stream?.close() } catch (_: Exception) {}
        try { connection?.close() } catch (_: Exception) {}
        stream = null
        connection = null
    }

    @Synchronized
    override fun close() {
        closeCurrent()
    }
}
