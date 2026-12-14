package com.peace.nativeapp.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 本地音乐曲目 */
data class LocalTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uri: String,
    val path: String,
    var coverUrl: String = "",
    var coverPath: String = "",   // 已缓存到本地的封面文件路径（离线可用）
    var lyric: String = "",
    val enriched: Boolean = false // 是否已联网补全并缓存过
)

/**
 * 本地音乐扫描引擎（参考 anra / Flamingo 的实现思路）：
 * 1. 只扫描用户通过 SAF 授权的文件夹（不扫全盘）；
 * 2. 联网用文件名/歌手请求服务器 api/search + api/lyric 模糊匹配封面、歌词；
 * 3. 匹配结果（封面图片 + 歌词）缓存到本地，离线可直接使用，更新一遍即可。
 */
object LocalMusicEngine {
    private const val PREF = "local_music"
    private const val KEY_FOLDERS = "folders"
    private const val COVER_DIR = "local_cover"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private fun coverDir(ctx: Context): File = File(ctx.filesDir, COVER_DIR).apply { if (!exists()) mkdirs() }
    /** 缓存 key：文件名的 MD5（同名文件共用一份缓存，稳定且不涉及隐私路径） */
    private fun cacheKey(path: String): String {
        val md5 = MessageDigest.getInstance("MD5").digest(path.toByteArray())
        return md5.joinToString("") { "%02x".format(it) }
    }

    /** 自定义文件夹（SAF tree URI 集合，空=未选择） */
    fun getFolders(ctx: Context): Set<String> = sp(ctx).getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()

    fun addFolder(ctx: Context, path: String) {
        val set = getFolders(ctx).toMutableSet(); set.add(path)
        sp(ctx).edit().putStringSet(KEY_FOLDERS, set).apply()
    }

    fun removeFolder(ctx: Context, path: String) {
        val set = getFolders(ctx).toMutableSet(); set.remove(path)
        sp(ctx).edit().putStringSet(KEY_FOLDERS, set).apply()
    }

    fun clearFolders(ctx: Context) { sp(ctx).edit().putStringSet(KEY_FOLDERS, emptySet()).apply() }

    /** 读取某首歌的本地缓存（歌词 + 封面）。返回 null 表示未缓存过 */
    private fun readCache(ctx: Context, path: String): Triple<String, String, String>? {
        val raw = sp(ctx).getString("cache_${cacheKey(path)}", null) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            Triple(o.optString("lyric", ""), o.optString("coverUrl", ""), o.optString("coverPath", ""))
        }.getOrNull()
    }

    /** 写入本地缓存（歌词 + 封面 URL + 封面本地路径） */
    private fun writeCache(ctx: Context, path: String, lyric: String, coverUrl: String, coverPath: String) {
        val o = JSONObject().apply {
            put("lyric", lyric); put("coverUrl", coverUrl); put("coverPath", coverPath)
        }
        sp(ctx).edit().putString("cache_${cacheKey(path)}", o.toString()).apply()
    }

    /** 扫描用户所选文件夹（SAF tree）内的音频；未选择文件夹时不扫全盘、返回空 */
    suspend fun scan(ctx: Context): List<LocalTrack> = withContext(Dispatchers.IO) {
        val result = mutableListOf<LocalTrack>()
        val folders = getFolders(ctx)
        if (folders.isEmpty()) return@withContext result // 只扫所选文件夹，不扫全盘
        var seq = 0L
        folders.forEach { uriStr ->
            runCatching {
                val treeUri = Uri.parse(uriStr)
                val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, treeUri) ?: return@runCatching
                fun walk(dir: androidx.documentfile.provider.DocumentFile, depth: Int) {
                    if (depth > 8) return
                    dir.listFiles().forEach { doc ->
                        if (doc.isDirectory) { walk(doc, depth + 1); return@forEach }
                        val name = doc.name.orEmpty()
                        val lower = name.lowercase()
                        val isAudio = (doc.type ?: "").startsWith("audio/") ||
                            listOf(".mp3", ".flac", ".m4a", ".aac", ".wav", ".ogg", ".opus", ".wma").any { lower.endsWith(it) }
                        if (!isAudio) return@forEach
                        val title = name.substringBeforeLast('.')
                        val (artist, songName) = parseName(title)
                        // 用 MediaMetadataRetriever 读时长（SAF URI 可直接读）
                        var dur = 0L
                        runCatching {
                            val mmr = android.media.MediaMetadataRetriever().apply { setDataSource(ctx, doc.uri) }
                            dur = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                            mmr.release()
                        }
                        // 读取本地缓存（歌词 + 封面），离线直接可用
                        val cache = readCache(ctx, name)
                        val coverLocal = cache?.third?.takeIf { File(it).exists() } ?: ""
                        result.add(
                            LocalTrack(
                                id = ++seq,
                                title = songName.ifEmpty { title },
                                artist = artist.ifEmpty { "未知歌手" },
                                album = "",
                                durationMs = dur,
                                uri = doc.uri.toString(),
                                path = name,
                                coverUrl = cache?.second ?: "",
                                coverPath = coverLocal,
                                lyric = cache?.first ?: "",
                                enriched = cache != null,
                            )
                        )
                    }
                }
                walk(root, 0)
            }
        }
        result.sortBy { it.title }
        result
    }

    /** 从文件 displayName 提取"歌手 - 歌名" */
    fun parseName(title: String): Pair<String, String> {
        val clean = title.substringBeforeLast('.')
        val sep = when {
            clean.contains(" - ") -> " - "
            clean.contains("-") -> "-"
            clean.contains("_") -> "_"
            else -> return Pair("", clean.trim())
        }
        val parts = clean.split(sep, limit = 2)
        return if (parts.size == 2) Pair(parts[0].trim(), parts[1].trim()) else Pair("", clean.trim())
    }

    /**
     * 联网补全：用「歌名 + 歌手」模糊匹配在线歌曲，补封面、歌词，并【缓存到本地】。
     * 已缓存（enriched）的曲目直接跳过，不重复联网。封面图片下载到 filesDir，歌词存 SharedPreferences。
     */
    suspend fun enrich(track: LocalTrack): LocalTrack = withContext(Dispatchers.IO) {
        val ctx = currentContext ?: return@withContext track
        if (track.enriched) return@withContext track // 已缓存，直接用，不再联网
        // 二次确认：即使 enriched=false，若本地已有缓存也直接读取（防止重启后状态丢失）
        readCache(ctx, track.path)?.let { (lyric, coverUrl, coverPath) ->
            val local = coverPath.takeIf { File(it).exists() } ?: ""
            return@withContext track.copy(lyric = lyric, coverUrl = coverUrl, coverPath = local, enriched = true)
        }

        var t = track
        val nameNorm = normalize(t.title)
        val artistNorm = normalize(t.artist)
        var matched: Song? = null
        // 1) 模糊匹配在线歌曲（歌名 + 歌手）
        runCatching {
            val q = if (t.artist.isNotEmpty() && t.artist != "未知歌手") "${t.artist} ${t.title}" else t.title
            val songs = ApiClient.search(q, "qq", 12)
            matched = songs.firstOrNull { s ->
                normalize(s.name) == nameNorm && (artistNorm.isEmpty() || normalize(s.artistText).contains(artistNorm) || artistNorm.contains(normalize(s.artistText)))
            } ?: songs.firstOrNull { s ->
                val sn = normalize(s.name)
                sn.isNotEmpty() && (sn.contains(nameNorm) || nameNorm.contains(sn))
            }
        }
        // 2) 补封面并下载到本地
        var coverUrl = ""
        var coverPath = ""
        if (matched != null && matched!!.cover.isNotEmpty()) {
            coverUrl = ApiClient.imageUrl(matched!!.cover)
            val downloaded = downloadCover(ctx, cacheKey(t.path), coverUrl)
            if (!downloaded.isNullOrEmpty()) coverPath = downloaded
            t = t.copy(coverUrl = coverUrl, coverPath = coverPath)
        }
        // 3) 补歌词：用匹配到的 songId/artist 请求，未匹配则用本地歌名兜底
        if (t.lyric.isEmpty()) {
            val data = if (matched != null) {
                val s = matched!!
                ApiClient.lyric(s.name, s.platform, s.songId, s.artistText)
            } else {
                ApiClient.lyric(t.title, "qq", "", if (t.artist == "未知歌手") "" else t.artist)
            }
            val lrcList = listOf(data.lrc, data.yrc).filter { it.isNotBlank() }
            if (lrcList.isNotEmpty()) t = t.copy(lyric = lrcList.maxBy { it.length })
        }
        // 4) 写入本地缓存（下次离线可用，不再联网）
        writeCache(ctx, t.path, t.lyric, coverUrl, coverPath)
        t.copy(enriched = true)
    }

    /** 下载封面到本地文件，返回本地路径；失败返回 null */
    private fun downloadCover(ctx: Context, key: String, url: String): String? {
        if (url.isEmpty()) return null
        return runCatching {
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").build()
            val resp: okhttp3.Response = client.newCall(req).execute()
            val bytes: ByteArray? = resp.body?.bytes()
            resp.close()
            if (bytes != null && bytes.isNotEmpty()) {
                val f = File(coverDir(ctx), "$key.jpg")
                f.writeBytes(bytes)
                f.absolutePath
            } else null
        }.getOrNull()
    }

    /** 当前 Context（由 MainActivity 在启动时注入，供 enrich 使用） */
    @Volatile private var currentContext: Context? = null
    fun bindContext(ctx: Context) { currentContext = ctx.applicationContext }

    /** 归一化：小写 + 去空格/标点，用于模糊比对 */
    private fun normalize(s: String): String {
        val drop = setOf(' ', '　', '-', '_', '(', ')', '（', '）', '[', ']', '【', '】', '·', '.', ',', '\'', '"', '!', '?')
        return s.lowercase().filter { it !in drop }.trim()
    }
}
