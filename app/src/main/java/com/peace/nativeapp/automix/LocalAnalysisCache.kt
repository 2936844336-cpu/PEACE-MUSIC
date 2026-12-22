package com.peace.nativeapp.automix

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.security.MessageDigest

/**
 * 分析专用本地音频缓存。
 *
 * 与播放器用的 AudioCache（分片缓存、播放时边播边填）不同，这里为「前奏/尾奏精确分析」
 * 把整首歌【顺序 GET】下载到私有 cacheDir —— 顺序读取完全不依赖 HTTP Range，
 * 因此那些「服务器不允许拖进度」的音源也能拿到完整 PCM，本地文件可任意 seek，
 * 分析的尾奏/前奏点因此精确。
 *
 * 下载在后台进行，失败返回 null，调用方回退实时旁路兜底，绝不卡播放。
 */
object LocalAnalysisCache {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(20_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()

    private const val MAX_BYTES = 32L * 1024 * 1024  // 单曲最多 32MB，超长/超大流截断
    private const val MAX_FILES = 24                  // 最多保留 24 首，超出按最久未用清理

    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private var dir: File? = null

    private fun dirOf(ctx: Context): File {
        dir?.let { return it }
        val d = File(ctx.cacheDir, "pm_analysis").apply { if (!exists()) mkdirs() }
        dir = d
        return d
    }

    private fun keyOf(url: String): String {
        val md5 = MessageDigest.getInstance("MD5").digest(url.toByteArray())
        return md5.joinToString("") { "%02x".format(it) }
    }

    /** 已缓存则返回本地 file:// Uri；否则后台顺序下载整首后返回。失败 null。 */
    suspend fun ensureLocal(ctx: Context, url: String): String? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        val d = dirOf(ctx)
        val key = keyOf(url)
        val file = File(d, "$key.audio")
        if (file.exists() && file.length() > 0) {
            file.setLastModified(System.currentTimeMillis())
            return@withContext android.net.Uri.fromFile(file).toString()
        }
        if (!inFlight.add(url)) {
            // 正在下载，短暂等待后复查（最多 ~4s）
            for (i in 0 until 40) {
                kotlinx.coroutines.delay(100)
                if (file.exists() && file.length() > 0)
                    return@withContext android.net.Uri.fromFile(file).toString()
                if (!inFlight.contains(url)) break
            }
            return@withContext if (file.exists() && file.length() > 0)
                android.net.Uri.fromFile(file).toString() else null
        }
        try {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body ?: return@withContext null
                val tmp = File(d, "$key.part")
                var total = 0L
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(32 * 1024)
                    val input = body.byteStream()
                    var len: Int
                    while (input.read(buf).also { len = it } != -1) {
                        if (total + len > MAX_BYTES) break
                        out.write(buf, 0, len)
                        total += len
                    }
                }
                if (total <= 0) { tmp.delete(); return@withContext null }
                if (tmp.renameTo(file)) {
                    trim(d)
                    return@withContext android.net.Uri.fromFile(file).toString()
                }
                tmp.delete()
            }
            null
        } catch (t: Throwable) {
            null
        } finally {
            inFlight.remove(url)
        }
    }

    /** 只保留最近 MAX_FILES 个文件，清理最旧的（按最后修改时间）。 */
    private fun trim(d: File) {
        try {
            val files = d.listFiles { f -> f.name.endsWith(".audio") }?.toList() ?: return
            if (files.size <= MAX_FILES) return
            files.sortedBy { it.lastModified() }
                .take(files.size - MAX_FILES)
                .forEach { it.delete() }
        } catch (_: Throwable) {}
    }

    fun clear(ctx: Context) {
        try { dirOf(ctx).listFiles()?.forEach { it.delete() } } catch (_: Throwable) {}
        dir = null
    }
}
