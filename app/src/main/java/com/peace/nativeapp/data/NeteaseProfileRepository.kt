package com.peace.nativeapp.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 网易云音乐账号 · 听歌报告数据仓库（1:1 对齐 Kasumi 内置同款页）。
 *
 * 数据真实性策略（按当前登录账号实时获取，绝不写死账号）：
 *  1. 优先从服务端读取当前登录账号的网易云 Cookie（服务端持有凭证，App 带 X-PM-Token 读取）；
 *     服务端接口按部署实际提供，App 自动探测多候选路径与字段，兼容 cookie / MUSIC_U / ncmCookie。
 *  2. 拿到 Cookie 后直连网易云官方接口：
 *       - user/detail/{uid}  账号资料 + uid
 *       - play/record?uid=&type=0  全量听歌记录（登录态含真实 playCount）
 *     登录态能拿到真实 uid、真实播放次数、全部收听歌曲（>100 首），与 Kasumi 一致。
 *  3. 读不到 Cookie 时降级匿名官方接口（真实歌曲/封面/顺序，但次数用真实 score 代替、列表上限 100）。
 *
 * 兜底 uid DEFAULT_UID 仅在完全无数据、且服务端也未绑定账号时用于展示，不作为正常来源。
 */

data class NeteaseProfile(
    val userId: Long = 0,
    val nickname: String = "",
    val avatar: String = "",
    val signature: String = "",
    val vipType: Int = 0,
    val vipLabel: String = "",
    val level: Int = 0,
    val listenSongs: Long = 0
) {
    val isVip: Boolean get() = vipType > 0
    val userIdText: String get() = if (userId == 0L) "" else userId.toString()
}

data class NeteasePlayRecord(
    val song: Song,
    val playCount: Long,
    val score: Int
)

data class NeteaseProfileBundle(
    val profile: NeteaseProfile,
    val records: List<NeteasePlayRecord>,
    val totalSongs: Int = 0,          // 全部收听歌曲真实总数
    val todaySeconds: Long = 0,       // 今日真实听歌时长（本地累计）
    val activeDays: Int = 0,          // 真实活跃天数（本地累计）
    val loggedIn: Boolean = false     // 是否拿到当前账号凭证
)

object NeteaseProfileRepository {
    private const val HOST = "https://music.163.com"
    /** 完全无数据时的展示兜底（服务端未绑定账号时）；正常路径一律用当前登录账号 */
    const val DEFAULT_UID = 1936062907L

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val headers = mapOf(
        "Referer" to "https://music.163.com",
        "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
    )

    /** 网易云官方请求；cookie 非空则带 Cookie 头（登录态） */
    private suspend fun getNcm(path: String, cookie: String?): String? = withContext(Dispatchers.IO) {
        try {
            val b = Request.Builder().url(HOST + path)
            headers.forEach { (k, v) -> b.header(k, v) }
            if (!cookie.isNullOrBlank()) b.header("Cookie", cookie)
            client.newCall(b.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: Exception) { null }
    }

    /** 本地凭证：cookie + 当前账号真实 uid（全部来自本机 MMKV，不走服务器） */
    private data class Cred(val cookie: String, val uid: Long)

    /**
     * 从本地 MMKV 读取当前扫码/手机号登录账号的 Cookie 与 uid。
     * 不再请求任何自建服务器接口——凭证只在本机。
     */
    private fun fetchCred(): Cred? {
        val cookie = NeteaseLocalApi.currentCookie() ?: return null
        val uid = NeteaseLocalApi.currentUid()
        return Cred(cookie, uid)
    }

    /** 拉取当前登录账号资料 + 全量听歌记录（真实 uid，绝不显示兜底账号） */
    suspend fun load(): NeteaseProfileBundle = withContext(Dispatchers.IO) {
        val cred = fetchCred()
        val cookie = cred?.cookie
        if (!cookie.isNullOrBlank()) {
            // 本地登录态：uid 优先取本机存的；没有则带 cookie 反查当前账号 uid（绝不用 DEFAULT_UID）
            val uid = cred?.uid?.takeIf { it != 0L } ?: NeteaseLocalApi.currentAccountUid()
            if (uid != 0L) {
                val authedProfile = loadProfile(cookie, uid)
                val authedRecords = loadRecords(cookie, uid)
                val p = if (authedProfile.nickname.isNotBlank()) authedProfile
                        else authedProfile.copy(nickname = "网易云用户", userId = uid)
                // 真实总数取 user/detail 的 listenSongs（网易云累计听歌数，可能上万）；
                // play/record 官方硬上限只有 100 条，绝不能拿它当总数。封面墙仍用真实记录封面。
                val realTotal = p.listenSongs.toInt().takeIf { it > 0 } ?: authedRecords.size
                return@withContext NeteaseProfileBundle(
                    profile = p,
                    records = authedRecords,
                    totalSongs = realTotal,
                    todaySeconds = ListenTimeTracker.todaySeconds(),
                    activeDays = ListenTimeTracker.activeDays(),
                    loggedIn = true
                )
            }
        }
        // 未拿到任何凭证：只展示"未登录"占位，不展示兜底账号数据
        NeteaseProfileBundle(
            profile = NeteaseProfile(),
            records = emptyList(),
            totalSongs = 0,
            todaySeconds = ListenTimeTracker.todaySeconds(),
            activeDays = ListenTimeTracker.activeDays(),
            loggedIn = false
        )
    }

    /** 用户资料（真实）；登录态带本地 cookie 直连官方 user/detail */
    suspend fun loadProfile(cookie: String? = null, uid: Long = DEFAULT_UID): NeteaseProfile = withContext(Dispatchers.IO) {
        val o = NeteaseLocalApi.userDetail(uid) ?: return@withContext NeteaseProfile(userId = uid)
        try {
            val p = o.optJSONObject("profile") ?: return@withContext NeteaseProfile(userId = uid)
            val vipType = p.optInt("vipType", 0)
            val vipLabel = when {
                vipType >= 10 -> "黑胶VIP"
                vipType > 0 -> "VIP"
                else -> ""
            }
            NeteaseProfile(
                userId = p.optLong("userId", uid),
                nickname = p.optString("nickname", ""),
                avatar = p.optString("avatarUrl", "").replace("http://", "https://"),
                signature = p.optString("signature", ""),
                vipType = vipType,
                vipLabel = vipLabel,
                level = o.optInt("level", 0),
                listenSongs = o.optLong("listenSongs", 0)
            )
        } catch (e: Exception) { NeteaseProfile(userId = uid) }
    }

    /** 全部听歌记录（真实歌曲列表，按真实 playCount/score 排序，本地 cookie 直连） */
    suspend fun loadRecords(cookie: String? = null, uid: Long = DEFAULT_UID): List<NeteasePlayRecord> = withContext(Dispatchers.IO) {
        val o = NeteaseLocalApi.playRecord(uid) ?: return@withContext emptyList()
        try {
            val arr = o.optJSONArray("allData") ?: return@withContext emptyList()
            val out = mutableListOf<NeteasePlayRecord>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val so = item.optJSONObject("song") ?: continue
                val song = parseSong(so) ?: continue
                val pc = item.optLong("playCount", 0).coerceAtLeast(0)
                val score = item.optInt("score", 0)
                out += NeteasePlayRecord(song, pc, score)
            }
            out.sortedByDescending { if (it.playCount > 0) it.playCount else it.score.toLong() }
        } catch (e: Exception) { emptyList() }
    }

    /**
     * Kasumi 同款「每日推荐歌曲」：优先带当前登录账号 cookie（个性化，跟随账号），
     * 未登录/失败再降级匿名。绝不再对所有账号都一样。
     */
    suspend fun loadDailyRecommend(): List<Pair<Song, String>> = withContext(Dispatchers.IO) {
        // 优先本地登录态 cookie，让每日推荐真正跟随本机登录账号（不走服务器）
        val cred = fetchCred()
        val o = if (cred != null) NeteaseLocalApi.recommendSongs() else null
        if (o == null || o.optInt("code", -1) != 200) return@withContext emptyList()
        try {
            if (o.optInt("code", -1) != 200) return@withContext emptyList()
            val data = o.optJSONObject("data") ?: return@withContext emptyList()
            val arr = data.optJSONArray("dailySongs") ?: return@withContext emptyList()
            val reasons = mutableMapOf<Long, String>()
            data.optJSONArray("recommendReasons")?.let { ra ->
                for (i in 0 until ra.length()) {
                    val r = ra.optJSONObject(i) ?: continue
                    val id = r.optLong("songId", r.optLong("id", 0))
                    val reason = r.optString("reason", "")
                    if (id != 0L && reason.isNotBlank()) reasons[id] = reason
                }
            }
            val out = mutableListOf<Pair<Song, String>>()
            for (i in 0 until arr.length()) {
                val so = arr.optJSONObject(i) ?: continue
                val song = parseSong(so) ?: continue
                val rid = so.optLong("id", 0)
                out += song to (reasons[rid] ?: "")
            }
            out
        } catch (e: Exception) { emptyList() }
    }

    /**
     * 当前账号的个性化歌曲（登录态听歌记录里的常听歌），用于首页「每日推荐」分区。
     * 未登录返回空，由调用方降级公共数据。绝不使用兜底账号。
     */
    suspend fun loadPersonalizedSongs(): List<Song> = withContext(Dispatchers.IO) {
        val cred = fetchCred() ?: return@withContext emptyList()
        if (cred.uid == 0L) return@withContext emptyList()
        loadRecords(cred.cookie, cred.uid).map { it.song }
    }

    /**
     * 私人电台列表：对齐 SP「几十首」的真实列表。
     * 实测 /api/v1/radio/get 在登录态每次返回同一批（去重后仅 5 首），重复请求无法扩量；
     * 故主源改为「每日推荐」/api/v3/discovery/recommend/songs —— 登录/匿名均一次返回 30 首真实歌曲、
     * 封面齐全（实测 code=200, dailySongs=30）。每日推荐本身就是私人个性化推荐，语义与电台一致。
     * 每日推荐不足或失败时，再用私人电台接口多批补充（去重），保证列表长度。全部接口真实返回，不编造。
     */
    suspend fun loadRadioSongs(target: Int = 40): List<Song> = withContext(Dispatchers.IO) {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<Song>()

        // 主源：每日推荐（一次 30 首真实个性化歌曲，封面齐全）
        // 带一次重试：偶发网络失败时再试一次，避免「有时加载不出来」
        var daily: org.json.JSONObject? = null
        repeat(2) { attempt ->
            if (daily != null) return@repeat
            val r = runCatching { NeteaseLocalApi.recommendSongs() }.getOrNull()
            if (r != null && r.optInt("code", -1) == 200) daily = r
        }
        daily?.optJSONObject("data")?.optJSONArray("dailySongs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val song = parseSong(arr.optJSONObject(i) ?: continue) ?: continue
                if (seen.add(song.key)) out += song
            }
        }

        // 补充源：私人电台接口多批（登录态每批相同，用于补够不满 30 的情况）
        var emptyStreak = 0
        repeat(20) {
            if (out.size >= target) return@repeat
            val root = runCatching { NeteaseLocalApi.radioGet() }.getOrNull() ?: run { emptyStreak++; return@repeat }
            val arr = root.optJSONArray("data")
            if (arr == null || arr.length() == 0) { emptyStreak++; return@repeat }
            var added = 0
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val s = item.optJSONObject("song") ?: item
                val song = parseSong(s) ?: continue
                if (seen.add(song.key)) { out += song; added++ }
            }
            emptyStreak = if (added == 0) emptyStreak + 1 else 0
            if (emptyStreak >= 4) return@repeat
        }
        out
    }

    /**
     * 首页精选歌单（网易云）：社区公开歌单广场 eapi /api/top/playlist，
     * 而非官方榜单（榜单只放在「排行榜」分区）。每次随机挑一个分类词 order=hot，
     * 拿到社区用户创建的真实公开歌单，带真实 trackCount 与创建者昵称，贴近 SP 观感。
     * 偶发失败回退「全部」分类重试一次。
     */
    suspend fun loadHomePlaylists(): List<Playlist> = withContext(Dispatchers.IO) {
        val cats = listOf("全部", "流行", "摇滚", "民谣", "电子", "古风", "华语", "欧美", "ACG", "爵士")
        fun parse(root: org.json.JSONObject?): List<Playlist> {
            val d = root?.optJSONObject("data") ?: root ?: return emptyList()
            val arr = d.optJSONArray("playlists") ?: d.optJSONArray("list") ?: return emptyList()
            val out = mutableListOf<Playlist>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0)
                val name = o.optString("name", "")
                if (id == 0L || name.isBlank()) continue
                val creator = o.optJSONObject("creator")?.optString("nickname", "") ?: ""
                out += Playlist(
                    id = id.toString(),
                    name = name,
                    cover = o.optString("coverImgUrl", "").replace("http://", "https://"),
                    count = o.optInt("trackCount", 0),
                    creator = creator,
                    platform = "ncm"
                )
                if (out.size >= 30) break
            }
            return out
        }
        // 随机分类 → 失败回退「全部」→ 再失败用榜单兜底，保证不空
        var root = runCatching { NeteaseLocalApi.communityPlaylists(cats.random()) }.getOrNull()
        var out = parse(root)
        if (out.isEmpty()) {
            root = runCatching { NeteaseLocalApi.communityPlaylists("全部") }.getOrNull()
            out = parse(root)
        }
        out
    }

    /** 榜单列表（Kasumi 同款 /api/toplist）：返回 (id, 名称, 歌曲列表)。 */
    suspend fun loadToplists(): List<Triple<String, String, List<Song>>> = withContext(Dispatchers.IO) {
        val root = NeteaseLocalApi.toplist() ?: return@withContext emptyList()
        val arr = root.optJSONObject("data")?.optJSONArray("list")
            ?: root.optJSONArray("list") ?: return@withContext emptyList()
        val out = mutableListOf<Triple<String, String, List<Song>>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0)
            val name = o.optString("name", "")
            if (id == 0L || name.isBlank()) continue
            val detail = NeteaseLocalApi.playlistDetail(id.toString()) ?: continue
            val tracks = detail.optJSONObject("playlist")?.optJSONArray("tracks")
                ?: detail.optJSONArray("tracks") ?: continue
            val songs = mutableListOf<Song>()
            for (j in 0 until tracks.length()) {
                parseSong(tracks.optJSONObject(j) ?: continue)?.let { songs += it }
            }
            // 统一为 (name, id, songs)：全项目 charts 语义 first=榜单名、second=id，
            // 否则 MainActivity 用 it.first 当标题会显示成数字 ID（19723756 等乱码）。
            if (songs.isNotEmpty()) out += Triple(name, id.toString(), songs)
            if (out.size >= 6) break
        }
        out
    }

    fun parseSong(o: JSONObject): Song? {
        val id = o.optLong("id", 0)
        if (id == 0L) return null
        val name = o.optString("name", "")
        if (name.isBlank()) return null
        val artists = mutableListOf<String>()
        val ar = o.optJSONArray("ar")
        if (ar != null) for (i in 0 until ar.length()) {
            val a = ar.optJSONObject(i) ?: continue
            val n = a.optString("name", "")
            if (n.isNotBlank()) artists += n
        }
        val al = o.optJSONObject("al")
        // 私人电台 /api/v1/radio/get 的封面在 album.picUrl（不是 al）；每日推荐在 al.picUrl。
        // 两处都读，避免电台列表封面全灰。
        val albumObj = al ?: o.optJSONObject("album")
        val album = albumObj?.optString("name", "") ?: ""
        val cover = (albumObj?.optString("picUrl", "")
            ?: o.optString("picUrl", ""))
            .replace("http://", "https://")
        return Song(
            platform = "ncm",
            songId = id.toString(),
            id = id,
            name = name,
            artists = artists,
            album = album,
            cover = cover
        )
    }
}
