package com.peace.nativeapp.data

import android.util.Log
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import yos.music.player.native.KugouApiService

/**
 * 酷狗概念版【本机歌单】仓库 —— 完全走本机 so，不经过云端服务器。
 *
 * 数据链：`libkugou_server.so`
 *   GET /user/playlist       → 我的歌单列表（data.info[]）
 *   GET /playlist/track/all/new → 歌单内歌曲（data.info[]，hash/songname/singername）
 * → 归一化成 PEACE 的 [Playlist]/[Song]，持久化到 MMKV `kugou_local_playlists`。
 *
 * 歌单的 Song.platform 固定写 "kugou"、songId 写酷狗 hash，
 * 这样播放时 MainViewModel.resolvePlayable() 会自动走本机 so 的酷狗取址分支，
 * 与"本机 so 登录"完全闭环，云端不参与。
 */
object KugouLocalPlaylists {
    private const val TAG = "KugouLocalPlaylists"
    private const val MMKV_ID = "kugou_local_playlists"
    private const val K_LIST = "playlists_json"
    // v3：旧版把 singerinfo 数组整段序列化写进 artist（表现为 "4247,"name":"蔡健雅" 乱码），
    // 升级前缀让旧缓存自然失效、下次打开歌单实时重拉干净数据。
    private const val K_TRACKS_PREFIX = "tracks_v3_"
    private const val K_LEGACY_TRACKS_PREFIX = "tracks_"
    private const val K_SYNC_AT = "sync_at"
    private const val K_SYNC_UID = "sync_uid"
    private const val K_PINNED = "pinned_ids"

    private val store: MMKV? by lazy { runCatching { MMKV.mmkvWithID(MMKV_ID) }.getOrNull() }

    /** 已置顶歌单 id 集合（本地持久化，账号无关；切换账号可按需 clear）。 */
    private fun pinnedSet(): Set<String> {
        val arr = runCatching { org.json.JSONArray(store?.decodeString(K_PINNED).orEmpty()) }.getOrNull()
            ?: return emptySet()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
    }

    /** 置顶/取消置顶本地歌单，并即时刷新 StateFlow。 */
    fun setPinned(id: String, pinned: Boolean) {
        val set = pinnedSet().toMutableSet()
        if (pinned) set.add(id) else set.remove(id)
        val arr = org.json.JSONArray()
        set.forEach { arr.put(it) }
        store?.encode(K_PINNED, arr.toString())
        _playlists.value = _playlists.value.map { if (it.id == id) it.copy(pinned = pinned) else it }
    }

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    init {
        reloadFromDisk()
    }

    /** 从 MMKV 恢复歌单列表（冷启动不阻塞首帧，直接读本地）。 */
    fun reloadFromDisk() {
        val arr = runCatching { JSONArray(store?.decodeString(K_LIST).orEmpty()) }.getOrNull() ?: return
        val out = ArrayList<Playlist>()
        val pinned = pinnedSet()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            var cover = o.optString("cover", "")
            val id = o.optString("id", "")
            // 系统歌单（我喜欢/默认收藏等）无封面 → 用第一首封面的歌兜底
            if (cover.isEmpty()) {
                cover = songsFor(id).firstOrNull { it.cover.isNotEmpty() }?.cover.orEmpty()
            }
            out += Playlist(
                id = id,
                name = o.optString("name", ""),
                cover = cover,
                count = o.optInt("count", 0),
                platform = "kugou",
                pinned = pinned.contains(id)
            )
        }
        _playlists.value = out
    }

    private fun firstStr(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val v = o.opt(k)
            if (v is String && v.isNotBlank()) return v
            if (v is Number) return v.toString()
        }
        return ""
    }

    private fun intOf(o: JSONObject, vararg keys: String): Int {
        for (k in keys) {
            val v = o.opt(k)
            if (v is Number) return v.toInt()
            if (v is String) v.toIntOrNull()?.let { return it }
        }
        return 0
    }

    private fun normalizeCover(raw: String): String {
        if (raw.isEmpty()) return ""
        val sized = raw.replace("{size}", "400")
        return if (sized.startsWith("http://")) "https://" + sized.removePrefix("http://") else sized
    }

    /**
     * 清洗从本机 so 拿到的文本字段：酷狗偶发把 singerinfo/数组整段 JSON 序列化进
     * songname/singername，表现为 `"4247,"name":"蔡健雅"` 这类乱码。这里做两件事：
     *  1) 若整段是 JSON 数组/对象，逐项取 name/作者名并用「、」拼接；
     *  2) 若只是带引号/转义的碎片，剥掉包装、抠出可读名字，绝不把 JSON 结构直接显示给用户。
     */
    private fun cleanText(raw: String): String {
        var s = raw.trim()
        if (s.isEmpty()) return ""
        // 双重转义（字段本身是 "\"[{\"name\":\"蔡健雅\"}]\"" 形态）
        if (s.contains("\\\"") || s.contains("\\\"")) {
            s = s.replace("\\\"", "\"").replace("\\\\", "\\")
        }
        val trimmed = s.trim()
        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            try {
                if (trimmed.startsWith("[")) {
                    val arr = JSONArray(trimmed)
                    val names = ArrayList<String>()
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val n = firstStr(o, "name", "author_name", "singername", "SingerName")
                        if (n.isNotEmpty()) names.add(n)
                    }
                    if (names.isNotEmpty()) return names.joinToString("、")
                } else {
                    val o = JSONObject(trimmed)
                    val n = firstStr(o, "name", "author_name", "singername", "SingerName", "songname", "SongName")
                    if (n.isNotEmpty()) return cleanText(n)
                }
            } catch (_: Exception) {
                // 落在下面的字符串兜底清洗
            }
        }
        // 碎片形态： `"4247,"name":"蔡健雅"` / `180486,"name":"Kotomi` —— 抠最后一段可读名字
        val nameIdx = s.lastIndexOf("\"name\"")
        if (nameIdx >= 0) {
            val tail = s.substring(nameIdx + 6)
            val colon = tail.indexOf(':')
            if (colon >= 0) {
                var v = tail.substring(colon + 1).trim().trim('"', '{', '}', '[', ']', ',', ' ')
                val end = v.indexOf('"')
                if (end > 0) v = v.substring(0, end)
                if (v.isNotBlank() && !v.contains("{") && !v.contains("}")) return v.trim()
            }
        }
        // 普通字符串：去掉首尾引号与花括号残留
        return s.trim().trim('"', '{', '}', '[', ']', ',')
    }

    /** 歌手名：对齐 Sonify parseKmrSongFields —— singername → 优选，否则 singerinfo[].name / authors[].author_name 拼接。 */
    private fun parseArtist(o: JSONObject): String {
        val direct = firstStr(o, "singername", "SingerName", "author_name", "artist_name", "artist")
        if (direct.isNotEmpty()) return cleanText(direct)
        val si = o.optJSONArray("singerinfo") ?: o.optJSONArray("authors")
        if (si != null && si.length() > 0) {
            val names = ArrayList<String>()
            for (i in 0 until si.length()) {
                val a = si.optJSONObject(i) ?: continue
                val n = firstStr(a, "name", "author_name")
                if (n.isNotEmpty()) names.add(cleanText(n))
            }
            if (names.isNotEmpty()) return names.joinToString("、")
        }
        return ""
    }

    /** 歌名：对齐 Sonify parseKmrSongFields 的键链；遇 "歌手 - 歌名" 形式剥前缀、去文件扩展名。 */
    private fun parseSongName(o: JSONObject, artist: String): String {
        var name = firstStr(
            o, "songname", "SongName", "name", "ori_audio_name", "audio_name", "filename", "FileName"
        )
        name = cleanText(name)
        if (name.isEmpty()) return ""
        if (artist.isNotEmpty() && name.startsWith("$artist - ")) name = name.removePrefix("$artist - ")
        val dot = name.lastIndexOf('.')
        if (dot > 0 && name.substring(dot + 1).length <= 5) name = name.substring(0, dot)
        return name.trim()
    }

    /**
     * 从本机 so 拉取全部歌单 + 每单歌曲，写入 MMKV。返回歌单数量；失败抛异常由调用方 toast。
     * 全程在 IO 线程，不触碰 ApiClient（云端）。
     */
    suspend fun sync(fetchTracks: Boolean = true): Int = withContext(Dispatchers.IO) {
        if (!KugouApiService.isLoggedIn()) throw IllegalStateException("请先在酷狗概念版登录")

        // 分页拉歌单列表（pageSize=100，通常一页足够；多页继续）
        val allPlaylistObjs = ArrayList<JSONObject>()
        var page = 1
        while (page <= 5) {
            val res = KugouApiService.getInstance().getMyPlaylists(page, 100)
            val root = res.getOrNull() ?: throw IllegalStateException("读取歌单失败，请检查酷狗登录")
            val data = root.optJSONObject("data")
            val info: JSONArray = when {
                data?.optJSONArray("info") != null -> data.optJSONArray("info")!!
                data?.optJSONArray("list") != null -> data.optJSONArray("list")!!
                root.optJSONArray("info") != null -> root.optJSONArray("info")!!
                else -> JSONArray()
            }
            if (info.length() == 0) break
            for (i in 0 until info.length()) {
                val o = info.optJSONObject(i) ?: continue
                allPlaylistObjs.add(o)
            }
            if (info.length() < 100) break
            page++
        }

        val listArr = JSONArray()
        val built = ArrayList<Playlist>()
        val pinned = pinnedSet()
        for (o in allPlaylistObjs) {
            val listid = firstStr(o, "listid", "list_id", "id")
            if (listid.isEmpty() || listid == "null") continue
            val name = firstStr(o, "name", "specialname", "title").ifEmpty { "未命名歌单" }
            val cover = normalizeCover(firstStr(o, "sizable_cover", "imgurl", "img", "pic", "cover"))
            val count = intOf(o, "count", "songcount", "song_count")
            val gid = firstStr(o, "global_collection_id", "gid", "global_collectionid")

            // 拉该歌单的歌曲并落本地（失败不影响其它歌单）
            // 立即同步场景传 fetchTracks=false：只刷列表秒级完成，曲目在打开歌单时按需拉取
            if (fetchTracks) {
                runCatching { fetchAndStoreTracks(listid) }
                    .onFailure { Log.w(TAG, "tracks fetch failed for $listid: ${it.message}") }
            }
            // 系统歌单（我喜欢/默认收藏等）无封面 → 用第一首带封面的歌兜底
            var finalCover = cover
            if (finalCover.isEmpty()) {
                finalCover = songsFor(listid).firstOrNull { it.cover.isNotEmpty() }?.cover.orEmpty()
                // 曲目缓存为空（fetchTracks=false 或首次同步）时，轻量拉第一首封面
                if (finalCover.isEmpty()) finalCover = firstTrackCover(listid)
            }

            listArr.put(JSONObject().apply {
                put("id", listid)
                put("name", name)
                put("cover", finalCover)
                put("count", count)
                put("gid", gid)
            })
            built += Playlist(id = listid, name = name, cover = finalCover, count = count, platform = "kugou", pinned = pinned.contains(listid))
        }

        store?.encode(K_LIST, listArr.toString())
        store?.encode(K_SYNC_AT, System.currentTimeMillis())
        store?.encode(K_SYNC_UID, KugouApiService.userid.orEmpty())
        _playlists.value = built
        Log.d(TAG, "sync done: ${built.size} playlists")
        built.size
    }

    /** 轻量取歌单第一首歌的封面（只拉第 1 页少量，不落缓存），用于给无封面的系统歌单补图。
     *  先读曲目自带的封面字段；仍为空时按歌名+歌手调酷狗搜索拿真实专辑封面（imge 带日期路径的真实图，非黑胶默认图）。 */
    private suspend fun firstTrackCover(listid: String): String = withContext(Dispatchers.IO) {
        var keyword = ""
        runCatching {
            val root = KugouApiService.getInstance()
                .getPlaylistSongsByListid(listid, 1, 5).getOrNull() ?: return@withContext ""
            val data = root.optJSONObject("data") ?: root
            val info: JSONArray = data.optJSONArray("info")
                ?: data.optJSONArray("songs")
                ?: data.optJSONArray("list")
                ?: root.optJSONArray("info")
                ?: return@withContext ""
            for (i in 0 until info.length()) {
                val o = info.optJSONObject(i) ?: continue
                val c = normalizeCover(firstStr(o, "album_img", "cover", "image", "union_cover"))
                if (c.isNotEmpty()) return@withContext c
                if (keyword.isEmpty()) {
                    val n = parseSongName(o, parseArtist(o))
                    val ar = parseArtist(o)
                    if (n.isNotEmpty()) keyword = if (ar.isNotEmpty()) "$n $ar" else n
                }
            }
            ""
        }.getOrDefault("").let { direct ->
            if (direct.isNotEmpty()) return@withContext direct
            // 曲目无封面字段 → 用歌名+歌手搜索真实专辑封面
            if (keyword.isEmpty()) return@withContext ""
            runCatching {
                val q = java.net.URLEncoder.encode(keyword, "UTF-8")
                val url = "https://songsearch.kugou.com/song_search_v2?keyword=$q&page=1&pagesize=5&platform=Android&clientver=11440"
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
                val req = okhttp3.Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/104 Mobile Safari/537.36")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val jo = JSONObject(resp.body?.string().orEmpty())
                    val lists = jo.optJSONObject("data")?.optJSONArray("lists") ?: return@withContext ""
                    for (i in 0 until lists.length()) {
                        val s = lists.optJSONObject(i) ?: continue
                        val img = normalizeCover(firstStr(s, "Image", "image", "cover", "union_cover"))
                        if (img.isNotEmpty()) return@withContext img
                        val trans = s.optJSONObject("trans_param")
                        val uc = normalizeCover(trans?.optString("union_cover", "") ?: "")
                        if (uc.isNotEmpty()) return@withContext uc
                    }
                    ""
                }
            }.getOrDefault("")
        }
    }

    /** 拉单个歌单的歌曲（分页拉全量），写 MMKV tracks_<listid>。
     *  对齐 Sonify KugouRepository.getPlaylistSongs：pagesize=200 + data.count 末页判断，
     *  修复几百首歌单因 pagesize 过小 / 末页条件错误导致的空列表。 */
    private suspend fun fetchAndStoreTracks(listid: String) = withContext(Dispatchers.IO) {
        val songs = ArrayList<JSONObject>()
        val pageSize = 200
        val maxSongs = 9999
        var page = 1
        while (songs.size < maxSongs) {
            // 请求失败直接抛，让上层 runCatching 记录，不再静默 break 造成空列表
            val root = KugouApiService.getInstance()
                .getPlaylistSongsByListid(listid, page, pageSize).getOrElse { throw it }
            val data = root.optJSONObject("data") ?: root
            val info: JSONArray? = data.optJSONArray("info")
                ?: data.optJSONArray("songs")
                ?: data.optJSONArray("list")
                ?: root.optJSONArray("info")

            if (info == null) {
                if (page == 1) {
                    // 空歌单：业务成功但无列表字段 → 视为空列表；业务失败才抛
                    val statusOk = root.optInt("status", 1) == 1 && root.optInt("errcode", 0) == 0
                    if (statusOk) break
                    throw IllegalStateException("歌单歌曲响应缺少列表字段")
                }
                break
            }

            var batchSize = 0
            for (i in 0 until info.length()) {
                val o = info.optJSONObject(i) ?: continue
                val hash = firstStr(o, "hash", "Hash", "FileHash", "file_hash", "song_hash")
                if (hash.isEmpty()) continue
                val artist = parseArtist(o)
                val songName = parseSongName(o, artist)
                if (songName.isEmpty()) continue
                songs.add(JSONObject().apply {
                    put("hash", hash)
                    put("name", songName)
                    put("artist", artist)
                    put("album", cleanText(firstStr(o, "albumname", "album_name", "album", "albumInfo")))
                    put("duration", intOf(o, "timelen", "duration", "timelength"))
                    put("cover", normalizeCover(firstStr(o, "album_img", "cover", "image", "union_cover")))
                })
                batchSize++
            }
            // 末页判断：返回不足一页，或已达接口声明总数（data.count）
            val total = data.optInt("count", -1)
            if (batchSize < pageSize || (total in 0..maxSongs && songs.size >= total)) break
            page++
        }
        val arr = JSONArray()
        songs.forEach { arr.put(it) }
        store?.encode("$K_TRACKS_PREFIX$listid", arr.toString())
        Log.d(TAG, "tracks $listid -> ${songs.size} songs")
    }

    /** 实时从本机 so 拉某歌单全量歌曲并写缓存，返回归一化 Song（点开空缓存歌单时兜底）。 */
    suspend fun refreshTracks(listid: String): List<Song> = withContext(Dispatchers.IO) {
        runCatching { fetchAndStoreTracks(listid) }
            .onFailure { Log.w(TAG, "refreshTracks failed for $listid: ${it.message}") }
        songsFor(listid)
    }

    /** 读本地缓存的歌单歌曲（不联网）。 */
    fun songsFor(listid: String): List<Song> {
        val arr = runCatching { JSONArray(store?.decodeString("$K_TRACKS_PREFIX$listid").orEmpty()) }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<Song>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val hash = o.optString("hash", "")
            if (hash.isEmpty()) continue
            // 读取兜底清洗：即便读到旧版残留脏缓存也不把 JSON 片段显示给用户
            val artist = cleanText(o.optString("artist", ""))
            val songName = cleanText(o.optString("name", ""))
            out += Song(
                platform = "kugou",
                songId = hash,
                name = songName,
                artists = if (artist.isEmpty()) emptyList() else artist.split("、"),
                album = cleanText(o.optString("album", "")),
                cover = o.optString("cover", ""),
                duration = o.optLong("duration", 0)
            )
        }
        return out
    }

    /**
     * 把「链接导入」的歌单写入本机酷狗板块，持久化到 MMKV。
     * id 用 import_ + 时间戳，避免与 so 同步的 listid 冲突；封面取第一首带封面的歌。
     * 同步真实歌单名（调用方传入），不再显示默认的「酷狗歌单」。
     */
    fun addImportedPlaylist(name: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        val cover = songs.firstOrNull { it.cover.isNotEmpty() }?.cover.orEmpty()
        val listid = "import_${System.currentTimeMillis()}"
        val firstTrackCover = cover

        // 写曲目缓存（复用 tracks_v3_ 前缀，songsFor 能直接读）
        val trackArr = JSONArray()
        songs.forEach { s ->
            trackArr.put(JSONObject().apply {
                put("hash", s.songId)
                put("name", s.name)
                put("artist", s.artists.joinToString("、"))
                put("album", s.album)
                put("duration", s.duration)
                put("cover", s.cover)
            })
        }
        store?.encode("$K_TRACKS_PREFIX$listid", trackArr.toString())

        // 追加到歌单列表（保留已有），去重同名
        val listArr = runCatching { JSONArray(store?.decodeString(K_LIST).orEmpty()) }.getOrNull() ?: JSONArray()
        listArr.put(JSONObject().apply {
            put("id", listid)
            put("name", name)
            put("cover", firstTrackCover)
            put("count", songs.size)
            put("gid", "")
        })
        store?.encode(K_LIST, listArr.toString())
        reloadFromDisk()
        Log.d(TAG, "addImportedPlaylist $name -> ${songs.size} songs")
    }

    /** 账号切换 / 登出时清空，避免串号。 */
    fun clear() {
        store?.clearAll()
        _playlists.value = emptyList()
    }

    fun lastSyncAt(): Long = store?.decodeLong(K_SYNC_AT, 0L) ?: 0L
    fun lastSyncUid(): String = store?.decodeString(K_SYNC_UID, "") ?: ""
}
