package com.peace.nativeapp.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/** 歌曲下载：流式写入公共「下载」目录（MediaStore，Android 10+ 无需存储权限） */
object SongDownloader {
    /**
     * 下载音频到 Downloads/PEACE-Music/文件名，返回是否成功。
     * onProgress: 0..1；带 X-PM-Token 鉴权。
     */
    suspend fun download(
        context: Context,
        url: String,
        token: String,
        fileName: String,
        onProgress: (Float) -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder().build()
            val req = Request.Builder().url(url).apply {
                if (token.isNotEmpty()) header("X-PM-Token", token)
            }.build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext false
                val body = resp.body ?: return@withContext false
                val ct = resp.header("Content-Type") ?: ""
                if (ct.contains("application/json")) return@withContext false

                // 按真实扩展名设 MIME，避免系统给 .flac 文件再补一个 .mp3
                val lower = fileName.lowercase()
                val mime = when {
                    lower.endsWith(".flac") -> "audio/flac"
                    lower.endsWith(".m4a") -> "audio/mp4"
                    lower.endsWith(".ogg") -> "audio/ogg"
                    else -> "audio/mpeg"
                }

                var outputUri: android.net.Uri? = null
                val customDir = AppSettings.downloadDirUri
                val out: OutputStream = when {
                    // 用户自定义目录（SAF tree URI）：在所选文件夹内创建文件，真正存到那里
                    customDir.isNotBlank() -> {
                        val treeUri = android.net.Uri.parse(customDir)
                        val parent = try {
                            android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                treeUri,
                                android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                            )
                        } catch (_: Exception) { null }
                        val doc = if (parent != null) {
                            try {
                                android.provider.DocumentsContract.createDocument(
                                    context.contentResolver, parent, mime, fileName
                                )
                            } catch (_: Exception) { null }
                        } else null
                        outputUri = doc
                        doc?.let { context.contentResolver.openOutputStream(it) } ?: return@withContext false
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                            put(MediaStore.MediaColumns.MIME_TYPE, mime)
                            put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/PEACE-Music")
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val uri = context.contentResolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                        ) ?: return@withContext false
                        outputUri = uri
                        context.contentResolver.openOutputStream(uri) ?: return@withContext false
                    }
                    else -> {
                        val dir = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "PEACE-Music"
                        ).apply { mkdirs() }
                        FileOutputStream(File(dir, fileName))
                    }
                }

                val total = body.contentLength()
                var downloaded = 0L
                val buf = ByteArray(16384)
                var ioOk = true
                out.use { o ->
                    val input = body.byteStream()
                    var len: Int
                    try {
                        while (input.read(buf).also { len = it } != -1) {
                            o.write(buf, 0, len)
                            downloaded += len
                            if (total > 0) onProgress((downloaded.toFloat() / total).coerceIn(0f, 1f))
                        }
                    } catch (e: Exception) { ioOk = false }
                }
                if (!ioOk) return@withContext false

                // 关键：用 insert 时保存的 uri 直接解除 pending。
                // 不能用 query(DISPLAY_NAME=fileName) —— IS_PENDING=1 时系统会把名字改成
                // ".pending-<时间戳>-<文件名>"，导致按原名查不到、pending 永远清不掉、文件名一直带前缀。
                val isMediaStoreUri = outputUri?.authority == "media"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && outputUri != null && isMediaStoreUri) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.IS_PENDING, 0)
                        // 显式把显示名写回干净文件名，去掉系统临时前缀
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    }
                    try { context.contentResolver.update(outputUri!!, values, null, null) } catch (e: Exception) {}
                }
                true
            }
        } catch (e: Exception) { false }
    }
}
