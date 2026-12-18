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

/**
 * 网易云【本机歌单】仓库 —— 完全走本机 cookie + eapi，不经过云端服务器。
 *
 * 背景：网易云已改为本机 cookie 登录（账号凭证只存本机 MMKV），服务端不再持有
 * 网易云凭证，因此"立即同步"里的服务端 /api/playlists/sync 会返回"请先登录网易云账号"。
 * 本仓库对齐酷狗 KugouLocalPlaylists，走本机接口把账号歌单同步进资料库：
 *   eapi /api/user/playlist       → 我的歌单列表（playlist[]）
 *   eapi /api/v6/playlist/detail  → 歌单曲目（playlist.tracks[]）
 * → 归一化成 PEACE 的 [Playlist]/[Song]，持久化到 MMKV `netease_local_playlists`。
 *
 * Song.platform 固定写 "ncm"、songId 写网易云数字 id，
 * 这样播放时 MainViewModel.resolvePlayable() 会按既有 ncm 分支取址。
 */
object NeteaseLocalPlaylists {
    private const val TAG = "NeteaseLocalPlaylists"
    private const val MMKV_ID = "netease_local_playlists"
    private const val K_LIST = "playlists_json"
    private const val K_TRACKS_PREFIX = "tracks_"
    private const val K_SYNC_AT = "sync_at"
    private const val K_SYNC_UID = "sync_uid"
    private const val K_PINNED = "pinned_ids"

    private val store: MMKV? by lazy { runCatching { MMKV.mmkvWithID(MMKV_ID) }.getOrNull() }

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    /** 已置顶歌单 id 集合（本地持久化）。 */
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

    init {
        reloadFromDisk()
    }

    /** 从 MMKV 恢复歌单列表（冷启动不阻塞首帧）。 */
    fun reloadFromDisk() {
        val arr = runCatching { JSONArray(store?.decodeString(K_LIST).orEmpty()) }.getOrNull() ?: return
        val out = ArrayList<Playlist>()
        val pinned = pinnedSet()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += Playlist(
                id = o.optString("id", ""),
                name = o.optString("name", ""),
                cover = o.optString("cover", ""),
                count = o.optInt("count", 0),
                platform = "ncm",
                creator = o.optString("creator", ""),
                pinned = pinned.contains(o.optString("id", ""))
            )
        }
        _playlists.value = out
    }

    private fun normalizeCover(raw: String): String {
        if (raw.isEmpty()) return ""
        val sized = raw.replace("{size}", "400")
        return if (sized.startsWith("http://")) "https://" + sized.removePrefix("http://") else sized
    }

    /**
     * 从本机 eapi 拉取当前账号全部歌单 + 每单歌曲，写入 MMKV。返回歌单数量；失败抛异常由调用方 toast。
     * 全程在 IO 线程，不触碰 ApiClient（云端）。
     */
    suspend fun sync(fetchTracks: Boolean = true): Int = withContext(Dispatchers.IO) {
        if (!NeteaseLocalApi.isLoggedIn()) throw IllegalStateException("请先在网易云登录账号")

        var uid = NeteaseLocalApi.currentUid()
        if (uid == 0L) uid = NeteaseLocalApi.currentAccountUid()
        if (uid == 0L) throw IllegalStateException("无法获取网易云账号 uid，请重新登录")

        // 账号切换：uid 变了先清空旧缓存，避免把上一个账号的歌单带进新账号
        val prevUid = lastSyncUid()
        if (prevUid.isNotBlank() && prevUid != uid.toString()) clear()

        val root = NeteaseLocalApi.userPlaylists(uid, 200)
        if (root == null || root.optInt("code", -1) != 200) {
            throw IllegalStateException("读取网易云歌单失败，请检查登录状态")
        }
        // 实测字段名为 playlist（不是 playlists）
        val arr = root.optJSONArray("playlist") ?: root.optJSONArray("playlists") ?: JSONArray()

        val listArr = JSONArray()
        val built = ArrayList<Playlist>()
        val pinned = pinnedSet()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0)
            if (id == 0L) continue
            val name = o.optString("name", "").ifEmpty { "未命名歌单" }
            val cover = normalizeCover(o.optString("coverImgUrl", "").ifEmpty { o.optString("cover", "") })
            val count = o.optInt("trackCount", 0)
            val creator = (o.optJSONObject("creator") ?: o.optJSONObject("creatorDetail"))
                ?.optString("nickname", "") ?: ""

            listArr.put(JSONObject().apply {
                put("id", id)
                put("name", name)
                put("cover", cover)
                put("count", count)
                put("creator", creator)
            })
            built += Playlist(
                id = id.toString(), name = name, cover = cover, count = count,
                creator = creator, platform = "ncm", pinned = pinned.contains(id.toString())
            )

            // 拉该歌单的歌曲并落本地（失败不影响其它歌单）
            // 立即同步场景传 fetchTracks=false：只刷列表秒级完成，曲目在打开歌单时按需拉取
            if (fetchTracks) {
                runCatching { fetchAndStoreTracks(id.toString()) }
                    .onFailure { Log.w(TAG, "tracks fetch failed for $id: ${it.message}") }
            }
        }

        store?.encode(K_LIST, listArr.toString())
        store?.encode(K_SYNC_AT, System.currentTimeMillis())
        store?.encode(K_SYNC_UID, uid.toString())
        _playlists.value = built
        Log.d(TAG, "sync done: ${built.size} playlists (uid=$uid)")
        built.size
    }

    /** 拉单个歌单的歌曲并写缓存（用 playlistDetail，n=1000 一次拿全量）。 */
    private suspend fun fetchAndStoreTracks(id: String) = withContext(Dispatchers.IO) {
        val root = NeteaseLocalApi.playlistDetail(id, 1000)
            ?: throw IllegalStateException("歌单详情为空")
        val pl = root.optJSONObject("playlist") ?: root
        val tracks = pl.optJSONArray("tracks") ?: JSONArray()
        val out = JSONArray()
        for (i in 0 until tracks.length()) {
            val o = tracks.optJSONObject(i) ?: continue
            val s = NeteaseProfileRepository.parseSong(o) ?: continue
            out.put(JSONObject().apply {
                put("id", s.songId)
                put("name", s.name)
                put("artist", s.artists.joinToString("、"))
                put("album", s.album)
                put("cover", s.cover)
            })
        }
        store?.encode("$K_TRACKS_PREFIX$id", out.toString())
        Log.d(TAG, "tracks $id -> ${out.length()} songs")
    }

    /** 实时从本机 eapi 拉某歌单全量歌曲并写缓存，返回归一化 Song。 */
    suspend fun refreshTracks(id: String): List<Song> = withContext(Dispatchers.IO) {
        runCatching { fetchAndStoreTracks(id) }
            .onFailure { Log.w(TAG, "refreshTracks failed for $id: ${it.message}") }
        songsFor(id)
    }

    /** 读本地缓存的歌单歌曲（不联网）。 */
    fun songsFor(id: String): List<Song> {
        val arr = runCatching { JSONArray(store?.decodeString("$K_TRACKS_PREFIX$id").orEmpty()) }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<Song>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val songId = o.optString("id", "")
            if (songId.isEmpty()) continue
            val artist = o.optString("artist", "")
            out += Song(
                platform = "ncm",
                songId = songId,
                id = songId.toLongOrNull(),
                name = o.optString("name", ""),
                artists = if (artist.isEmpty()) emptyList() else artist.split("、"),
                album = o.optString("album", ""),
                cover = o.optString("cover", "")
            )
        }
        return out
    }

    /** 账号切换 / 登出时清空，避免串号。 */
    fun clear() {
        store?.clearAll()
        _playlists.value = emptyList()
    }

    fun lastSyncAt(): Long = store?.decodeLong(K_SYNC_AT, 0L) ?: 0L
    fun lastSyncUid(): String = store?.decodeString(K_SYNC_UID, "") ?: ""
}
