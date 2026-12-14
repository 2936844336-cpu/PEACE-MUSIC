package com.peace.nativeapp.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/** APK 下载与安装（检查更新用） */
object ApkInstaller {
    /** 下载 APK 到 cacheDir/apk/，返回本地文件；onProgress 回调 0..1 */
    suspend fun download(context: Context, url: String, fileName: String,
                         onProgress: (Float) -> Unit): File? = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder().build()
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body ?: return@withContext null
                val dir = File(context.cacheDir, "apk").apply { mkdirs() }
                val file = File(dir, fileName)
                val total = body.contentLength()
                var downloaded = 0L
                FileOutputStream(file).use { out ->
                    val buf = ByteArray(8192)
                    var len: Int
                    while (body.byteStream().read(buf).also { len = it } != -1) {
                        out.write(buf, 0, len)
                        downloaded += len
                        if (total > 0) onProgress(downloaded.toFloat() / total)
                    }
                }
                file
            }
        } catch (e: Exception) { null }
    }

    /** 调起系统安装器 */
    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
