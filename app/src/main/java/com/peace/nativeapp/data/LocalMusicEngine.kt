package com.peace.nativeapp.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    var lyric: String = ""
)

/**
 * 本地音乐扫描引擎（参考 anra 的实现思路）：
 * 1. MediaStore 扫描全盘音频；
 * 2. 支持自定义文件夹（保存路径前缀，扫描时只保留这些目录下的文件）；
 * 3. 联网用文件名/歌手请求服务器 api/search 匹配封面、api/lyric 补歌词。
 */
object LocalMusicEngine {
    private const val PREF = "local_music"
    private const val KEY_FOLDERS = "folders"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 自定义文件夹（路径前缀集合，空=全盘） */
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
                        result.add(
                            LocalTrack(
                                id = ++seq,
                                title = songName.ifEmpty { title },
                                artist = artist.ifEmpty { "未知歌手" },
                                album = "",
                                durationMs = dur,
                                uri = doc.uri.toString(),
                                path = name,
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
     * 联网补全：用「歌名 + 歌手」模糊匹配在线歌曲，补封面、歌词、正式元信息。
     * - 先按 "歌手 歌名" 搜索，挑歌名最相近的候选（忽略大小写/空格/标点）；
     * - 用匹配到的 songId + artist 请求歌词智能接口，避免同名翻唱串歌词；
     * - 把封面/歌词/正式歌名歌手/专辑回写，供播放页展示。
     */
    suspend fun enrich(track: LocalTrack): LocalTrack = withContext(Dispatchers.IO) {
        var t = track
        val nameNorm = normalize(t.title)
        val artistNorm = normalize(t.artist)
        var matched: Song? = null
        // 1) 模糊匹配在线歌曲（歌名 + 歌手）
        runCatching {
            val q = if (t.artist.isNotEmpty() && t.artist != "未知歌手") "${t.artist} ${t.title}" else t.title
            val songs = ApiClient.search(q, "qq", 12)
            // 优先：歌名相同且歌手相近；其次：歌名包含关系
            matched = songs.firstOrNull { s ->
                normalize(s.name) == nameNorm && (artistNorm.isEmpty() || normalize(s.artistText).contains(artistNorm) || artistNorm.contains(normalize(s.artistText)))
            } ?: songs.firstOrNull { s ->
                val sn = normalize(s.name)
                sn.isNotEmpty() && (sn.contains(nameNorm) || nameNorm.contains(sn))
            }
        }
        // 2) 补封面 + 正式元信息
        if (matched != null) {
            val s = matched!!
            if (s.cover.isNotEmpty()) t = t.copy(coverUrl = ApiClient.imageUrl(s.cover))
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
        t
    }

    /** 归一化：小写 + 去空格/标点，用于模糊比对 */
    private fun normalize(s: String): String {
        val drop = setOf(' ', '　', '-', '_', '(', ')', '（', '）', '[', ']', '【', '】', '·', '.', ',', '\'', '"', '!', '?')
        return s.lowercase().filter { it !in drop }.trim()
    }
}
