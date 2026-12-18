package com.peace.nativeapp.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import yos.music.player.native.KugouApiService

/**
 * 酷狗概念版【首页实时数据】仓库 —— 完全走本机 so，不经过云端服务器。
 *
 * 与网易云/QQ 的服务端 api/recommend（QQ+网易云混合）彻底独立：
 *   - 每日推荐   GET /recommend/songs        → data.song_list[]
 *   - VIP 专属   GET /top/card/youth?3006     → 通用歌曲列表
 *   - 小众宝藏   GET /top/card/youth?3004     → 通用歌曲列表
 *   - 榜单       GET /rank/list + /rank/audio → data.songlist[]
 *
 * 全部归一化成 PEACE 的 [Song]，platform 固定 "kugou"、songId 写酷狗 hash，
 * 播放时 MainViewModel.resolvePlayable() 自动走本机 so 酷狗取址分支，实时拉取、
 * 每次刷新都是最新数据（不落缓存）。
 */
object KugouHomeRepository {
    private const val TAG = "KugouHomeRepo"
    private const val CARD_VIP = 3006
    private const val CARD_NICHE = 3004

    /** 榜单分区：id / 展示名（rankid 由 /rank/list 动态返回，不硬编码）。 */
    data class ChartSpec(val id: String, val name: String, val cid: Int = 0)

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

    /** 1:1 对齐 Sonify normalizeKugouImageUrl：{size}→400、http→https。 */
    private fun normalizeCover(raw: String): String {
        val v = raw.trim()
        if (v.isEmpty() || v == "null") return ""
        val sized = v.replace("{size}", "400")
        return if (sized.startsWith("http://")) "https://" + sized.removePrefix("http://") else sized
    }

    /**
     * 官方专辑封面优先（1:1 对齐 Sonify KugouRepository 字段链）：
     * album_sizable_cover 优先于 pic/cover——酷狗 /top/card/youth 的 pic 常为随机竖屏配图或蓝色默认图。
     * 同时兼容嵌套 album_info / trans_param.union_cover。
     */
    private fun resolveCover(o: org.json.JSONObject): String {
        fun field(key: String) = firstStr(o, key)
        val albumInfo = runCatching { o.optJSONObject("album_info") ?: o.optJSONObject("albumInfo") }.getOrNull()
        val trans = runCatching { o.optJSONObject("trans_param") }.getOrNull()
        val audioInfo = runCatching { o.optJSONObject("audio_info") }.getOrNull()
        val raw = field("album_sizable_cover")
            .ifEmpty { field("sizable_cover") }
            .ifEmpty { field("Image") }
            .ifEmpty { field("ImgUrl") }
            .ifEmpty { field("album_img") }
            .ifEmpty { field("img") }
            .ifEmpty { field("cover_url") }
            .ifEmpty { field("coverurl") }
            .ifEmpty { field("albumcover") }
            .ifEmpty { albumInfo?.let { firstStr(it, "sizable_cover", "cover", "imgurl", "album_sizable_cover", "cover_url") }.orEmpty() }
            .ifEmpty { trans?.let { firstStr(it, "union_cover", "album_cover") }.orEmpty() }
            .ifEmpty { audioInfo?.let { firstStr(it, "union_cover", "cover", "imgurl") }.orEmpty() }
            .ifEmpty { field("cover") }
            .ifEmpty { field("pic") } // pic 兜底：可能是蓝色默认图，故放最后
            .ifEmpty { deepScanCover(o) } // 递归挖接口藏在冷门 key/嵌套层里的真实封面 URL
        return normalizeCover(raw)
    }

    /**
     * 递归扫描歌曲 JSON 里任意层级的字符串，挑出酷狗图床的真实封面 URL。
     * 解决 card 推荐里部分歌曲封面 key 不固定、导致 resolveCover 为空的问题。
     * 明确排除已知的默认运营图（youthimgbssdl 的固定 banner hash），避免误用。
     */
    private fun deepScanCover(node: Any?, depth: Int = 0): String {
        if (depth > 5) return ""
        when (node) {
            is org.json.JSONObject -> {
                // 优先看语义化 key
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k.contains("cover", true) || k.contains("img", true) || k.equals("pic", true)) {
                        val v = node.opt(k)
                        if (v is String) {
                            val url = normalizeCover(v)
                            if (isValidCoverUrl(url)) return url
                        }
                    }
                }
                // 再递归所有层级（重新取迭代器，Iterator 无 reset）
                val keys2 = node.keys()
                while (keys2.hasNext()) {
                    val v = node.opt(keys2.next())
                    if (v is org.json.JSONObject || v is org.json.JSONArray) {
                        val found = deepScanCover(v, depth + 1)
                        if (found.isNotEmpty()) return found
                    }
                }
            }
            is org.json.JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = deepScanCover(node.opt(i), depth + 1)
                    if (found.isNotEmpty()) return found
                }
            }
        }
        return ""
    }

    /** 真实封面 URL 判定：必须是 http(s) 图片且不是已知的默认运营占位图。 */
    private fun isValidCoverUrl(url: String): Boolean {
        if (url.isEmpty()) return false
        val low = url.lowercase()
        if (!low.startsWith("http")) return false
        // 已知的酷狗默认 banner/运营图（截图里的黑胶图来源之一），排除
        if (low.contains("6e9cdcef8d163d06225d8cbeaa2f1ece")) return false
        // 必须是酷狗图床或含图片路径
        val isKugouImg = low.contains("kugou.com") && (
            low.contains("imge.") || low.contains("youthimg") || low.contains("singerimg") ||
            low.contains("album") || low.contains("stdmusic") || low.contains("/upload"))
        val hasImgExt = low.contains(".jpg") || low.contains(".jpeg") || low.contains(".png") || low.contains("{size}")
        return isKugouImg || hasImgExt
    }

    /** 通用歌曲数组提取：容忍 data.song_list / songs / list / info / 顶层平铺。 */
    private fun extractArray(root: JSONObject): JSONArray {
        val data = root.optJSONObject("data")
        return data?.optJSONArray("song_list")
            ?: data?.optJSONArray("songs")
            ?: data?.optJSONArray("list")
            ?: data?.optJSONArray("info")
            ?: root.optJSONArray("song_list")
            ?: root.optJSONArray("songs")
            ?: root.optJSONArray("list")
            ?: root.optJSONArray("info")
            ?: JSONArray()
    }

    /**
     * 从 KMR 歌曲对象解析成 Song（多 key 兜底，和 Sonify parseKmrSongFields 等价的宽松版）。
     * @param allowHashCover 是否允许用 hash 拼 stdmusic 图床兜底。card 推荐类接口须传 false：
     *        实测无效 hash 会让 imge.kugou.com/stdmusic/{size}/{hash}.jpg 返回一张默认黑胶唱片图（非专辑封面）。
     */
    private fun parseSong(o: JSONObject, allowHashCover: Boolean = true): Song? {
        val hash = firstStr(
            o, "hash", "FileHash", "Hash128", "SQFileHash", "HQFileHash",
            "file_hash", "song_hash"
        ).ifEmpty {
            val tp = o.optJSONObject("trans_param")
            val ai = o.optJSONObject("audio_info")
            firstStr(tp ?: JSONObject(), "ogg_128_hash").ifEmpty {
                firstStr(ai ?: JSONObject(), "hash")
            }
        }
        if (hash.isEmpty() || hash == "null") return null

        var artist = firstStr(o, "author_name", "SingerName", "artist_name", "singername", "author")
        if (artist.isEmpty()) {
            val si = o.optJSONArray("singerinfo") ?: o.optJSONArray("authors")
            if (si != null && si.length() > 0) {
                artist = (0 until si.length()).mapNotNull { j ->
                    val s = si.optJSONObject(j) ?: return@mapNotNull null
                    firstStr(s, "name", "author_name").takeIf { it.isNotEmpty() }
                }.joinToString("、")
            }
        }

        var name = firstStr(o, "songname", "SongName", "name", "ori_audio_name", "FileName", "filename")
        val sep = name.indexOf(" - ")
        if (sep > 0) {
            val rest = name.substring(sep + 3)
            if (rest.isNotBlank()) {
                if (artist.isEmpty()) artist = name.substring(0, sep)
                name = rest
            }
        }
        if (name.isEmpty()) return null

        val album = firstStr(o, "album_name", "albumname", "album", "AlbumName")
        // 封面兜底：/personal/fm 累加批次常不带封面字段，用 hash 拼酷狗官方 CDN（实测 200 可加载）
        var cover = resolveCover(o)
        if (cover.isEmpty() && hash.isNotEmpty() && allowHashCover) {
            cover = "https://imge.kugou.com/stdmusic/500/$hash.jpg"
        }
        val durSec = intOf(o, "duration", "timelen", "timelength")
        val durMs = intOf(o, "duration_ms", "DurationMs")

        return Song(
            platform = "kugou",
            songId = hash,
            name = name,
            artists = if (artist.isEmpty()) emptyList() else artist.split("、"),
            album = album,
            cover = cover,
            duration = (if (durSec > 0) durSec.toLong() else durMs / 1000L)
        )
    }

    private fun parseList(root: JSONObject, allowHashCover: Boolean = true): List<Song> =
        extractArray(root).let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                runCatching { arr.optJSONObject(i)?.let { parseSong(it, allowHashCover) } }.getOrNull()
            }
        }

    /**
     * 用酷狗公开搜索接口补全缺失的真实专辑封面。
     * card 推荐（/top/card/youth）部分歌曲只给 hash、不给封面字段，
     * 直接拼 stdmusic/{hash}.jpg 会被 CDN 当无效 hash 返回一张默认黑胶唱片图（非专辑封面）。
     * song_search_v2 无需签名，返回真实 Image / trans_param.union_cover（imge.kugou.com/stdmusic/日期/xxx.jpg）。
     */
    private suspend fun fillCoversFromSearch(songs: List<Song>): List<Song> = withContext(Dispatchers.IO) {
        if (songs.isEmpty()) return@withContext songs
        val needy = songs.mapIndexed { i, s -> i to s }.filter { it.second.cover.isBlank() }
        if (needy.isEmpty()) return@withContext songs
        val result = songs.toMutableList()
        // 限量并发，避免一次卡推荐触发几十个请求
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        coroutineScope {
            for ((idx, song) in needy.take(12)) {
                launch {
                    val found = runCatching { searchRealCover(client, song.name, song.artists.firstOrNull().orEmpty()) }
                        .getOrDefault("")
                    if (found.isNotEmpty()) result[idx] = song.copy(cover = found)
                }
            }
        }
        result.toList()
    }

    /** 调 songsearch 取真实封面 URL；匹配歌名（大小写/下划线不敏感），优先取 Image 字段。 */
    private fun searchRealCover(client: okhttp3.OkHttpClient, name: String, artist: String): String {
        val keyword = if (artist.isNotBlank()) "$name $artist" else name
        val url = "https://songsearch.kugou.com/song_search_v2?keyword=" +
            java.net.URLEncoder.encode(keyword, "UTF-8") +
            "&page=1&pagesize=8&platform=Android&clientver=11440"
        val req = okhttp3.Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/104 Mobile Safari/537.36")
            .build()
        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (body.isBlank()) return ""
            val root = JSONObject(body)
            val lists = root.optJSONObject("data")?.optJSONArray("lists") ?: return ""
            val normName = normalizeSongName(name)
            for (i in 0 until lists.length()) {
                val o = lists.optJSONObject(i) ?: continue
                val sn = firstStr(o, "SongName", "songname", "OriSongName", "FileName")
                // 歌名必须基本一致，避免拿错封面
                if (normName.isNotEmpty() && normalizeSongName(sn) != normName && !normalizeSongName(sn).contains(normName)) continue
                val img = firstStr(o, "Image", "image", "album_img")
                    .ifEmpty { o.optJSONObject("trans_param")?.let { firstStr(it, "union_cover") }.orEmpty() }
                val cover = normalizeCover(img)
                if (isValidCoverUrl(cover)) return cover
            }
        }
        return ""
    }

    /** 歌名归一化：去空白/符号、日文カ/カ 统一、小写，用于宽松匹配。 */
    private fun normalizeSongName(s: String): String = s.lowercase()
        .replace(Regex("[\\s　]"), "")
        .replace("ヶ", "カ")

    /** 是否酷狗已登录（本机 so）。未登录时酷狗首页多数接口回退通用推荐，仍可拉。 */
    fun isReady(): Boolean = runCatching { KugouApiService.isLoggedIn() }.getOrDefault(false)

    suspend fun dailyRecommend(): List<Song> = withContext(Dispatchers.IO) {
        val res = KugouApiService.getInstance().getRecommendDailySongs().getOrNull()
            ?: return@withContext emptyList<Song>()
        val parsed = parseList(res, allowHashCover = false)
        fillCoversFromSearch(parsed).also { Log.d(TAG, "daily=${it.size}") }
    }

    suspend fun vipRecommend(): List<Song> = withContext(Dispatchers.IO) {
        val res = KugouApiService.getInstance().getTopCardYouth(CARD_VIP, 30).getOrNull()
            ?: return@withContext emptyList<Song>()
        val parsed = parseList(res, allowHashCover = false)
        fillCoversFromSearch(parsed).also { Log.d(TAG, "vip=${it.size}") }
    }

    suspend fun nicheTreasure(): List<Song> = withContext(Dispatchers.IO) {
        val res = KugouApiService.getInstance().getTopCardYouth(CARD_NICHE, 30).getOrNull()
            ?: return@withContext emptyList<Song>()
        val parsed = parseList(res, allowHashCover = false)
        fillCoversFromSearch(parsed).also { Log.d(TAG, "niche=${it.size}") }
    }

    /** 从 /rank/list 动态取真实榜单（前 3 个），rankid 为真实值。 */
    private suspend fun fetchChartSpecs(): List<ChartSpec> = withContext(Dispatchers.IO) {
        val root = KugouApiService.getInstance().getRankList().getOrNull()
            ?: return@withContext emptyList<ChartSpec>()
        val data = root.optJSONObject("data") ?: root
        val arr = data.optJSONArray("info")
            ?: data.optJSONArray("list")
            ?: data.optJSONArray("ranks")
            ?: return@withContext emptyList<ChartSpec>()
        val out = ArrayList<ChartSpec>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = firstStr(o, "rankid", "id", "rank_id")
            val name = firstStr(o, "rankname", "name")
            if (id.isEmpty() || name.isEmpty() || id == "null") continue
            out += ChartSpec(id, name)
            if (out.size >= 3) break
        }
        out
    }

    /** 拉取单个酷狗榜单：返回 (名, 副标题, 歌曲)。 */
    private suspend fun chart(spec: ChartSpec): Triple<String, String, List<Song>> = withContext(Dispatchers.IO) {
        val res = KugouApiService.getInstance()
            .getRankAudio(spec.id, 1, 30, spec.cid).getOrNull()
        val songs = if (res != null) parseList(res) else emptyList()
        Triple(spec.name, "酷狗概念版 · 实时榜单", songs)
    }

    /** 首页酷狗榜单：动态拉榜单列表 + 各自歌曲，全部实时。 */
    suspend fun allCharts(): List<Triple<String, String, List<Song>>> = withContext(Dispatchers.IO) {
        val specs = fetchChartSpecs()
        if (specs.isEmpty()) return@withContext emptyList()
        specs.map { chart(it) }.filter { it.third.isNotEmpty() }
    }

    /**
     * 私人电台：SP 同款本机 so GET /personal/fm?mode=normal&action=play。
     * 上游每批约 5 首，绕 apicache 保证「换一批」拿到新歌；无需额外接口。
     */
    suspend fun personalFm(hash: String = ""): List<Song> = withContext(Dispatchers.IO) {
        val res = runCatching {
            KugouApiService.getInstance().getPersonalFm(mode = "normal", hash = hash, action = "play").getOrNull()
        }.getOrNull() ?: return@withContext emptyList<Song>()
        parseList(res).also { Log.d(TAG, "personalFm=${it.size}") }
    }

    /**
     * 私人电台·累加版：上游每批约 5 首，按上一批末尾 hash 推进换批，多批去重累加到几十首，
     * 对齐 SP 电台列表长度。全部为 /personal/fm 实时真实数据。
     */
    suspend fun personalFmFeed(target: Int = 40, rounds: Int = 12): List<Song> = withContext(Dispatchers.IO) {
        val seen = LinkedHashSet<String>()
        val out = mutableListOf<Song>()
        var cursorHash = ""
        var emptyStreak = 0
        repeat(rounds) {
            if (out.size >= target) return@repeat
            val batch = personalFm(cursorHash)
            if (batch.isEmpty()) { emptyStreak++; return@repeat }
            var added = 0
            for (s in batch) if (seen.add(s.key)) { out += s; added++ }
            // 用本批最后一首 hash 作为下一批游标；若整批重复也强制推进，避免死循环拿同一批
            cursorHash = batch.lastOrNull()?.songId?.ifEmpty { cursorHash } ?: cursorHash
            emptyStreak = if (added == 0) emptyStreak + 1 else 0
            if (emptyStreak >= 4) return@repeat
        }
        Log.d(TAG, "personalFmFeed=${out.size}")
        out
    }

    /**
     * 社区随机热榜歌单：SP 同款本机 so GET /top/playlist?page=（data.special_list[]）。
     * global_collection_id 是字符串集合串，作为 Playlist.id 透传给 getCommunityPlaylistSongs。
     */
    suspend fun communityPlaylists(page: Int = 1): List<Playlist> = withContext(Dispatchers.IO) {
        val res = runCatching { KugouApiService.getInstance().getTopPlaylist(page).getOrNull() }.getOrNull()
            ?: return@withContext emptyList<Playlist>()
        val data = res.optJSONObject("data") ?: res
        val arr = data.optJSONArray("special_list")
            ?: data.optJSONArray("list")
            ?: data.optJSONArray("plist")
            ?: return@withContext emptyList<Playlist>()
        val out = ArrayList<Playlist>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val gcid = firstStr(o, "global_collection_id", "globalCollectionId", "gid")
            val name = firstStr(o, "specialname", "name", "special_name").replace(Regex("</?em[^>]*>", RegexOption.IGNORE_CASE), "")
            if (gcid.isEmpty() || name.isEmpty()) continue
            val cover = normalizeCover(firstStr(o, "imgurl", "flexible_cover", "cover", "pic"))
            val count = intOf(o, "songcount", "song_count", "count")
            out += Playlist(
                id = gcid, name = name, cover = cover, count = count,
                creator = firstStr(o, "nickname", "creator", "userid"),
                platform = "kugou"
            )
        }
        // /top/playlist 的 songcount 字段经常缺失（实测大量歌单为 0），
        // 对缺失数量的歌单用曲目接口 data.count 补真实歌曲数（并发，避免串行拖慢首屏）。
        val needCount = out.mapIndexedNotNull { idx, pl -> if (pl.count <= 0) idx to pl.id else null }
        if (needCount.isNotEmpty()) {
            coroutineScope {
                val defs = needCount.map { (idx, id) ->
                    idx to async(Dispatchers.IO) {
                        runCatching {
                            val r = KugouApiService.getInstance().getPlaylistSongsByGcid(id, 1, 1).getOrNull()
                            val d = r?.optJSONObject("data")
                            d?.optInt("count", 0) ?: 0
                        }.getOrDefault(0)
                    }
                }
                defs.forEach { (idx, def) ->
                    val c = def.await()
                    if (c > 0) out[idx] = out[idx].copy(count = c)
                }
            }
        }
        Log.d(TAG, "communityPlaylists=${out.size}")
        out
    }

    /** 社区歌单全量曲目：GET /playlist/track/all?global_collection_id=... */
    suspend fun communityPlaylistSongs(gcid: String, page: Int = 1, pageSize: Int = 200): List<Song> = withContext(Dispatchers.IO) {
        val res = runCatching {
            KugouApiService.getInstance().getPlaylistSongsByGcid(gcid, page, pageSize).getOrNull()
        }.getOrNull() ?: return@withContext emptyList<Song>()
        parseList(res).also { Log.d(TAG, "communityPlaylistSongs=$gcid -> ${it.size}") }
    }

    // ==================== 歌单链接导入（本机 so，不经服务端）====================

    /** 歌单链接导入结果：歌单名 + 真实曲目。 */
    data class ImportedPlaylist(val name: String, val songs: List<Song>)

    // H5 加密 gcid 解码（对齐 LX Music decodeGcid → t.kugou.com/v1/songlist/batch_decode）
    private const val KG_DECODE_KEY = "OIlwieks28dk2k092lksi2UIkp"
    private val kgDecodeParams = "dfid=-&appid=1005&mid=0&clientver=20109&clienttime=640612895&uuid=-"

    /** 酷狗签名：params 按 & 拆开字典序排序后拼接，key + 排序参数 + body + key 再 md5。 */
    private fun kgSignature(params: String, body: String = ""): String {
        val sorted = params.split("&").sorted().joinToString("")
        return NeteaseCrypto.md5(KG_DECODE_KEY + sorted + body + KG_DECODE_KEY)
    }

    /**
     * 把 H5 分享的加密 gcid（如 _3zr8ph6lzwz076）解成明文 global_collection_id。
     * 实测：请求时 id 必须去掉开头下划线；返回 data.list[0].global_collection_id。
     * 同时把酷狗返回的歌单名/info 一并返回，供导入时同步真实歌单名。
     */
    private suspend fun decodeEncryptedGcid(gcid: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val id = gcid.removePrefix("_")
        val body = JSONObject().apply {
            put("ret_info", 1)
            put("data", JSONArray().put(JSONObject().apply {
                put("id", id); put("id_type", 2)
            }))
        }.toString()
        val sig = kgSignature(kgDecodeParams, body)
        val url = "https://t.kugou.com/v1/songlist/batch_decode?$kgDecodeParams&signature=$sig"
        try {
            val client = okhttp3.OkHttpClient.Builder()
                .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
            val req = okhttp3.Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; HUAWEI HMA-AL00) AppleWebKit/537.36 Chrome/83.0.4103.106 Mobile Safari/537.36")
                .header("Referer", "https://m.kugou.com/")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                val root = JSONObject(text)
                val item = root.optJSONObject("data")?.optJSONArray("list")?.optJSONObject(0)
                    ?: return@withContext Pair("", "")
                val globalId = item.optString("global_collection_id", "")
                if (globalId.isEmpty()) return@withContext Pair("", "")
                val info = item.optJSONObject("info")
                // batch_decode 的 info 里没有歌单名，只有 specialid/listid。
                // 用 specialid 调 special/info 拿真实歌单名（specialname），失败则退回 info 里的 name。
                var name = info?.optString("name", "")
                    ?.ifEmpty { info.optString("specialname", "") } ?: ""
                val specialId = info?.optString("specialid", "") ?: ""
                if (name.isEmpty() && specialId.isNotEmpty() && specialId != "0") {
                    name = runCatching {
                        val infoUrl = "http://mobilecdnbj.kugou.com/api/v5/special/info?specialid=$specialId"
                        val infoReq = okhttp3.Request.Builder().url(infoUrl)
                            .header("User-Agent", "Mozilla/5.0 (Linux; Android 10; HUAWEI HMA-AL00) AppleWebKit/537.36 Chrome/83.0.4103.106 Mobile Safari/537.36")
                            .header("Referer", "https://m.kugou.com/")
                            .build()
                        client.newCall(infoReq).execute().use { ir ->
                            val jo = JSONObject(ir.body?.string().orEmpty())
                            jo.optJSONObject("data")?.optString("specialname", "") ?: ""
                        }
                    }.getOrDefault("")
                }
                Log.d(TAG, "decodeEncryptedGcid $gcid -> $globalId, name=$name")
                Pair(globalId, name)
            }
        } catch (e: Exception) {
            Log.w(TAG, "decodeEncryptedGcid failed: ${e.message}")
            Pair("", "")
        }
    }

    /**
     * 从酷狗分享链接/文案/明文 gcid 中提取 global_collection_id。
     * 支持：
     *  - 短链 https://t4.kugou.com/xxxx  → OkHttp 跟随 302 后从最终 URL 的 query 取
     *  - 长链 https://m.kugou.com/share/zlist.html?...&global_collection_id=collection_3_x_x_x
     *  - 新版分享链 https://m.kugou.com/songlist/gcid=_xxxx  → 取 gcid= 参数（下划线开头的加密 gcid）
     *  - 分享文案里的 http(s) 链接（自动抠出第一段 URL，忽略前面的中文引导语）
     *  - 用户直接粘贴的明文 gcid（collection_数字_数字_数字_数字 或 _加密串）
     * 纯数字 specialid 不可用（酷狗只认明文 gcid），故不做数字兜底，避免给无效结果。
     */
    private suspend fun resolveKugouGcid(raw: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val s = raw.trim()
        // 1) 直接就是明文 gcid
        if (isGcid(s)) return@withContext Pair(s, "")

        // 2) 从文案里抠出第一段 URL
        val url = Regex("https?://[^\\s\\u4e00-\\u9fff\"'，,）)]+").find(s)?.value ?: s

        // 3) 短链/长链：跟随重定向拿最终 URL，并顺带读页面里的真实歌单名
        var finalUrl = url
        var pageName = ""
        try {
            val client = okhttp3.OkHttpClient.Builder()
                .followRedirects(true).followSslRedirects(true)
                .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val req = okhttp3.Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 15_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Safari/604.1")
                .build()
            client.newCall(req).execute().use { resp ->
                finalUrl = resp.request.url.toString()
                val html = try { resp.body?.string().orEmpty() } catch (_: Exception) { "" }
                if (html.isNotEmpty()) pageName = extractListName(html)
            }
        } catch (e: Exception) {
            Log.w(TAG, "resolveKugouGcid follow redirect failed: ${e.message}")
            // 跟随失败仍在原串里找
        }

        // 4) 从最终 URL（或原文本）里提取 gcid，兼容新旧两种格式/参数名
        val candidates = listOf(finalUrl, s)
        for (c in candidates) {
            // 旧格式参数名 global_collection_id=collection_x_x_x_x
            Regex("global_collection_id=([A-Za-z0-9_]+)").find(c)?.let { return@withContext Pair(it.groupValues[1], pageName) }
            Regex("\"global_collection_id\"\\s*:\\s*\"([A-Za-z0-9_]+)\"").find(c)?.let { return@withContext Pair(it.groupValues[1], pageName) }
            // 新分享链接：m.kugou.com/songlist/gcid=_xxxx（下划线开头的加密 gcid）
            Regex("[?&/]gcid=([A-Za-z0-9_]+)").find(c)?.let { return@withContext Pair(it.groupValues[1], pageName) }
            // 裸 gcid 串（旧 collection 格式 或 新加密格式）
            Regex("collection_\\d+_\\d+_\\d+_\\d+").find(c)?.let { return@withContext Pair(it.value, pageName) }
            Regex("(?<![A-Za-z0-9])_[A-Za-z0-9]{8,}(?![A-Za-z0-9])").find(c)?.let { return@withContext Pair(it.value, pageName) }
        }
        Pair("", pageName)
    }

    /** 从分享页 window.$output 里抠歌单名（listinfo.name / specialname）。 */
    private fun extractListName(html: String): String {
        val pats = listOf(
            Regex("\"name\"\\s*:\\s*\"([^\"]{1,60})\"[\\s\\S]{0,200}?\"count\""),
            Regex("\"listname\"\\s*:\\s*\"([^\"]{1,60})\""),
            Regex("\"specialname\"\\s*:\\s*\"([^\"]{1,60})\"")
        )
        for (p in pats) {
            val m = p.find(html) ?: continue
            val n = m.groupValues[1]
                .replace("\\u4e00", "").trim()
            if (n.isNotBlank() && !n.contains("{") && !n.contains("\\")) return n
        }
        return ""
    }

    private fun isGcid(s: String): Boolean =
        Regex("^collection_\\d+_\\d+_\\d+_\\d+$").matches(s) ||   // 旧格式 collection_x_x_x_x
        Regex("^_[A-Za-z0-9]{8,}$").matches(s)                      // 新格式加密 gcid，如 _3zspgkc2z82z0c0


    /**
     * 按酷狗分享链接导入歌单：解析 gcid → 本机 so 分页拉全量曲目 → 返回真实数据。
     * 全部为酷狗官方接口真实返回，不编造；song.platform="kugou" 直接可播放。
     */
    suspend fun importFromKugouLink(input: String): ImportedPlaylist = withContext(Dispatchers.IO) {
        var (gcid, pageName) = resolveKugouGcid(input)
        if (gcid.isEmpty()) throw IllegalStateException("无法识别酷狗歌单链接，请复制完整分享链接（含 m.kugou.com/.../gcid=）或明文编号")

        // H5 加密 gcid（_ 开头，非 collection_ 明文）必须先经 batch_decode 解成明文 global_collection_id，
        // 否则 so 的 /playlist/track/all 会返回 20010「查无此物」。解码同时拿到酷狗真实歌单名。
        if (gcid.startsWith("_") && !gcid.startsWith("collection_")) {
            val (plain, decodedName) = decodeEncryptedGcid(gcid)
            if (plain.isNotEmpty()) {
                gcid = plain
                if (pageName.isEmpty()) pageName = decodedName
            }
        }

        val songs = ArrayList<Song>()
        val pageSize = 200
        var page = 1
        while (page <= 20 && songs.size < 1000) {
            val root = runCatching {
                KugouApiService.getInstance().getPlaylistSongsByGcid(gcid, page, pageSize).getOrNull()
            }.getOrNull() ?: break
            val batch = parseList(root)
            if (batch.isEmpty()) break
            songs += batch
            if (batch.size < pageSize) break
            page++
        }
        if (songs.isEmpty()) throw IllegalStateException("已识别歌单编号（$gcid）但未取到歌曲，可能是该歌单需登录或酷狗临时限制，请稍后重试或换一个公开歌单")

        val name = pageName.ifEmpty { "酷狗歌单" }
        Log.d(TAG, "importFromKugouLink $gcid -> ${songs.size} songs, name=$name")
        ImportedPlaylist(name, songs)
    }
}
