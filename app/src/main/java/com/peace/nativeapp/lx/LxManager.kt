package com.peace.nativeapp.lx

import android.content.Context
import android.util.Log
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 本地 LX 音源全局管理器（单例）。
 * 维护一个长生命周期的 LXEngine（WebView/V8），加载 files/lx 下已启用插件。
 * 云端搜索/播放失败时，用本地插件兜底。
 */
object LxManager {
    private const val TAG = "LxManager"
    // 插件 inited 的 sources 在部分真机上读不到（诊断 sources= 空），播放不依赖它：
    // sources 为空时用这份常见源集合硬试，插件内部会拒绝不支持的 source（throw → 跳过）。
    private val FALLBACK_SOURCES = listOf("kw", "wy", "tx", "kg", "mg", "qs")
    private fun effectiveSources(p: LXEngine.Plugin): List<String> =
        if (p.sources.isNotEmpty()) p.sources else FALLBACK_SOURCES
    private var ctx: Context? = null
    private var engine: LXEngine? = null
    private val plugins = mutableListOf<LXEngine.Plugin>()
    private var loaded = false

    fun init(context: Context) { ctx = context.applicationContext }

    private fun lxDir(): File = File(ctx!!.filesDir, "lx")

    /** 清理历史遗留的内置插件（曾自动塞入、会返回错歌/翻唱）。App 不再内置任何插件，完全由用户导入决定。 */
    private fun cleanupLegacy(ctx: android.content.Context, dir: File) {
        val legacyNames = listOf("PEACE内置聚合音源.js")
        for (n in legacyNames) {
            val f = File(dir, n)
            if (f.exists()) { try { f.delete() } catch (e: Exception) {} }
        }
    }

    /** 懒加载/重载所有已启用的插件 */
    suspend fun ensureLoaded(force: Boolean = false) = withContext(Dispatchers.Main) {
        if (loaded && !force) return@withContext
        val c = ctx ?: return@withContext
        try {
            engine?.close()
            engine = LXEngine(c, lxDir())
            plugins.clear()
            val disabled = AppSettings.disabledLxPlugins.split(",").filter { it.isNotBlank() }.toSet()
            val dir = lxDir()
            if (!dir.exists()) dir.mkdirs()
            // 清理历史遗留的坏内置插件；App 不再自动塞任何插件，完全由用户导入决定
            cleanupLegacy(c, dir)
            val files = dir.takeIf { it.exists() }?.listFiles()?.filter {
                it.isFile && it.name.endsWith(".js", true) && it.name !in disabled
            }?.sortedWith(compareByDescending<File> { it.name.contains("PEACE专属") }.thenBy { it.name }) ?: emptyList()
            for (f in files) {
                val p = engine!!.loadPlugin(f)
                if (p != null) plugins.add(p)
            }
            loaded = true
            Log.d(TAG, "loaded ${plugins.size} plugins")
        } catch (e: Exception) {
            Log.e(TAG, "ensureLoaded: ${e.message}", e)
        }
    }

    fun hasPlugins(): Boolean = plugins.isNotEmpty()

    /** 诊断：强制重载插件，跑一次搜索+取址，返回可读报告（供音源管理页展示/复制）。
     *  用 IO 调度避免阻塞主线程/被 UI 重组干扰；插件 WebView 调用在子函数内自行切 Main。 */
    suspend fun diagnose(): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            sb.append("本地音源开关: ${if (AppSettings.localSourceEnabled) "开" else "关"}\n")
            ensureLoaded(force = true)
            sb.append("已加载插件数: ${plugins.size}\n")
            for (p in plugins) sb.append("  插件[${p.index}] ${p.file} sources=${p.sources.joinToString(",")}\n")
            if (plugins.isEmpty()) { sb.append("结论: 没有可用插件，请导入 JS 插件\n"); return@withContext sb.toString() }
            // 测搜索
            val songs = search("晴天")
            sb.append("\n搜索'晴天'结果数: ${songs.size}\n")
            songs.take(3).forEach { sb.append("  ${it.name} / ${it.artistText} [${it.platform}] ${it.songId.take(30)}\n") }
            // 测取址：用第一个搜索结果
            val first = songs.firstOrNull()
            if (first != null) {
                val url = if (first.platform.startsWith("lx_")) resolveUrl(first, "320k")
                          else resolveByKeyword(first.name, first.artistText, "320k")
                sb.append("\n取址'${first.name}': ${if (url.isNullOrEmpty()) "失败" else "成功"}\n")
                if (!url.isNullOrEmpty()) sb.append("  URL: ${url.take(90)}\n")
            }
        } catch (e: Exception) { sb.append("异常: ${e.message}\n") }
        sb.toString()
    }

    /** 翻唱/改编标记正则 */
    private val COVER_RE = Regex("翻唱|cover|女声版|男声版|钢琴版|伴奏|纯音乐|dj|remix|现场版|ktv|饭制|重制", RegexOption.IGNORE_CASE)
    private fun normKw(s: String) = s.replace(Regex("[\\s（）()\\[\\]【】]"), "").lowercase()

    /**
     * 内置搜索：直接调服务端 /api/search，酷狗优先（原唱版权全）、歌手匹配、过滤翻唱。
     * 完全用 Kotlin 实现，不依赖 WebView 插件引擎的 sources/异步时序（真机上该通道不稳定）。
     * 返回的 Song 标记为 lx_ 平台，播放走内置 resolveById/resolveUrl（服务端按ID精确取原唱）。
     */
    suspend fun search(keyword: String): List<Song> = withContext(Dispatchers.IO) {
        if (!AppSettings.localSourceEnabled) return@withContext emptyList()
        val kw = keyword.trim()
        if (kw.isEmpty()) return@withContext emptyList()
        // 拆"歌名 歌手"
        val parts = kw.split(Regex("\\s+"))
        val artistKey = if (parts.size >= 2) normKw(parts.last()) else ""
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(18, TimeUnit.SECONDS).build()
        val out = mutableListOf<Song>()
        // 平台顺序：酷狗（原唱全）→ QQ → 网易
        for (plat in listOf("kugou", "qq", "ncm")) {
            try {
                val u = com.peace.nativeapp.data.ApiClient.BASE + "api/search?q=" +
                    java.net.URLEncoder.encode(kw, "UTF-8") + "&platform=$plat&limit=30"
                val body = client.newCall(okhttp3.Request.Builder().url(u).build()).execute().use { it.body?.string() ?: "" }
                val arr = JSONObject(body).optJSONArray("items") ?: continue
                val all = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                if (all.isEmpty()) continue
                // 过滤翻唱标记
                var cands = if (COVER_RE.containsMatchIn(kw)) all
                            else all.filter { !COVER_RE.containsMatchIn(it.optString("name", "")) }
                // 歌手严格匹配
                if (artistKey.isNotEmpty()) {
                    val strict = cands.filter { s ->
                        val a = s.optJSONArray("artists")
                        val artistStr = (0 until (a?.length() ?: 0)).joinToString(" ") { a!!.optString(it) }
                        val na = normKw(artistStr)
                        na.contains(artistKey) || artistKey.contains(na)
                    }
                    if (strict.isNotEmpty()) cands = strict
                }
                for (s in cands) {
                    val id = s.optString("songId", "").ifEmpty { s.optString("id", "") }
                    val name = s.optString("name", "")
                    if (id.isEmpty() || name.isEmpty()) continue
                    val a = s.optJSONArray("artists")
                    val artists = (0 until (a?.length() ?: 0)).map { a!!.optString(it) }.filter { it.isNotEmpty() }
                    out.add(Song(
                        platform = "lx_$plat",
                        songId = "$id|$plat|0",
                        name = name,
                        artists = artists,
                        album = s.optString("album", ""),
                        cover = s.optString("cover", "")
                    ))
                }
                if (out.isNotEmpty()) break // 酷狗出结果就够（优先原唱）
            } catch (e: Exception) { /* 换平台 */ }
        }
        return@withContext out.distinctBy { it.name + it.artistText }
    }

    /**
     * 按 songId 解析真实播放地址（把服务端云端音源链搬到本地 App）。
     * 内置服务端同款星海 gdstudio 聚合接口，按 ID 精确取原唱（不翻唱、可覆盖 VIP 完整版），
     * 稳定可播；失败再退回自有服务端官方接口。导入的第三方插件接口多已失效，仅作补充。
     */
    suspend fun resolveById(platform: String, songId: String, quality: String, name: String = "", artist: String = ""): String? = withContext(Dispatchers.IO) {
        if (!AppSettings.localSourceEnabled || songId.isEmpty()) return@withContext null
        val plat = when (platform.lowercase()) {
            "wy", "netease" -> "ncm"
            "tx" -> "qq"
            else -> platform.lowercase()
        }
        val client = okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true).build()

        // 通道1：自有服务端 /api/play（复刻全平台播放策略，官方CDN链 GET 实测可播、不翻唱）—— 优先
        try {
            val lv = when (lxQuality(quality)) { "flac" -> "lossless"; "320k" -> "exhigh"; else -> "standard" }
            val u = com.peace.nativeapp.data.ApiClient.BASE + "api/play?platform=$plat" +
                "&songId=" + java.net.URLEncoder.encode(songId, "UTF-8") +
                "&name=" + java.net.URLEncoder.encode(name, "UTF-8") +
                "&artist=" + java.net.URLEncoder.encode(artist, "UTF-8") +
                "&level=$lv"
            val body = client.newCall(okhttp3.Request.Builder().url(u).build()).execute().use { it.body?.string() ?: "" }
            val j = JSONObject(body)
            val url = j.optString("url", "").takeIf { it.startsWith("http") }
            if (!url.isNullOrEmpty()) return@withContext url
        } catch (e: Exception) { /* 换通道 */ }

        // 通道2：星海 gdstudio 兜底（HEAD 会被防盗链放行，必须用 GET Range 校验真假）
        if (plat == "ncm") {
            val brOrder = when (lxQuality(quality)) {
                "flac" -> listOf("999", "740", "320", "128")
                "320k" -> listOf("320", "128")
                else -> listOf("128", "320")
            }
            for (br in brOrder) {
                try {
                    val u = "https://music-api.gdstudio.xyz/api.php?types=url&source=netease&id=" +
                        java.net.URLEncoder.encode(songId, "UTF-8") + "&br=$br"
                    val body = client.newCall(okhttp3.Request.Builder().url(u).build()).execute().use { it.body?.string() ?: "" }
                    val j = try { JSONObject(body) } catch (e: Exception) { continue }
                    val url = j.optString("url", "").takeIf { it.startsWith("http") } ?: continue
                    // GET Range 校验：能拿到真实数据才算可播（HEAD 不可靠）
                    try {
                        val req = okhttp3.Request.Builder().url(url).header("Range", "bytes=0-1024").build()
                        val resp = client.newCall(req).execute().use { it.code to (it.body?.contentLength() ?: 0) }
                        if (resp.first in 200..299 && resp.second > 0) return@withContext url
                    } catch (e: Exception) { /* 换档 */ }
                } catch (e: Exception) { /* 换档 */ }
            }
        }
        return@withContext null
    }

    /** 歌手/歌名归一化：去空白、括号内容与常见后缀，转小写，用于宽松匹配 */
    private fun normLx(s: String): String = s.lowercase()
        .replace(Regex("[\\s（）()\\[\\]【】·、,，/]"), "")
        .replace(Regex("(feat\\.?|ft\\.?).*"), "")

    /** 把 App 音质档位映射成 LX 插件通用的 128k/320k/flac */
    private fun lxQuality(q: String): String = when (q.lowercase()) {
        "standard", "128", "128k" -> "128k"
        "high", "exhigh", "320", "320k" -> "320k"
        else -> "flac" // lossless/hires/master/jymaster 等一律求无损，插件内部再按能力降级
    }

    /** 从 musicUrl 结果里提取 url（插件可能直接返回字符串 / {url} / {data:[{url}]}） */
    private fun extractUrl(ur: JSONObject?): String? {
        if (ur == null) return null
        ur.optString("url", "").takeIf { it.isNotEmpty() }?.let { return it }
        ur.optJSONArray("data")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                o.optString("url", "").takeIf { it.isNotEmpty() }?.let { return it }
            }
            arr.optString(0, "").takeIf { it.startsWith("http") }?.let { return it }
        }
        ur.optString("data", "").takeIf { it.startsWith("http") }?.let { return it }
        return null
    }

    /**
     * 按歌名用本地音源解析播放 URL（用于云端搜到的普通歌，导入音源后强制本地解析）。
     * 遍历所有插件/音源（不再只取前2个——搜索能力通常在 kw/mg），先搜到完整歌曲信息，再取 musicUrl。
     */
    suspend fun resolveByKeyword(name: String, artist: String, quality: String): String? = withContext(Dispatchers.Main) {
        if (!AppSettings.localSourceEnabled) return@withContext null
        ensureLoaded()
        val deadline = System.currentTimeMillis() + 15000
        val lq = lxQuality(quality)
        for (p in plugins.toList().take(6)) {
            if (System.currentTimeMillis() > deadline) break
            for (src in effectiveSources(p)) {
                if (System.currentTimeMillis() > deadline) break
                try {
                    val sr = engine?.search(p, src, name, 1) ?: continue
                    val arr = sr.optJSONArray("data") ?: continue
                    if (arr.length() == 0) continue
                    // 歌名匹配 + 歌手校验：避免"错位时空"这类独占歌在酷我/咪咕命中翻唱版冒充原唱
                    val hits = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    val singerOf = { h: JSONObject ->
                        h.optString("singer", "").ifEmpty { h.optString("artist", "") }
                    }
                    val artistOk = { h: JSONObject ->
                        if (artist.isBlank()) true
                        else {
                            val a = normLx(artist); val s = normLx(singerOf(h))
                            s.isEmpty() || s == a || s.contains(a) || a.contains(s)
                        }
                    }
                    val nameOk = { h: JSONObject ->
                        val n = h.optString("name", "")
                        n.equals(name, true) || n.contains(name, true) || name.contains(n, true)
                    }
                    // 排除明显的翻唱/改编标记（除非歌名本身就带这些字样）
                    val coverMark = Regex("原唱|翻唱|cover|女声版|男声版|钢琴版|伴奏|dj|remix|现场版|live", RegexOption.IGNORE_CASE)
                    val notCover = { h: JSONObject ->
                        val n = h.optString("name", "")
                        !coverMark.containsMatchIn(n) || coverMark.containsMatchIn(name)
                    }
                    val first = hits.firstOrNull { nameOk(it) && artistOk(it) && notCover(it) }
                        ?: continue // 没有完全匹配的就跳过该音源，交给服务端官方按ID兜底，绝不拿翻唱凑数
                    // 用搜索返回的完整歌曲信息作为 musicInfo（含 id/meta/singer/albumName），插件据此取播放地址
                    val ur = engine?.musicUrl(p, src, JSONObject(first.toString()), lq) ?: continue
                    val url = extractUrl(ur)
                    if (!url.isNullOrEmpty()) return@withContext url
                } catch (e: Exception) { /* 跳过该音源 */ }
            }
        }
        null
    }

    /** GET Range 校验 URL 是否真能拿到音频数据（星海的母带档链常返回 502 坏链，必须校验） */
    private suspend fun isUrlPlayable(url: String): Boolean = withContext(Dispatchers.IO) {
        if (!url.startsWith("http")) return@withContext false
        try {
            val c = okhttp3.OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS).followRedirects(true).build()
            val req = okhttp3.Request.Builder().url(url).header("Range", "bytes=0-2048").build()
            c.newCall(req).execute().use { r ->
                val code = r.code
                val ct = r.header("Content-Type") ?: ""
                // 2xx 且不是 json 错误体才算可播（403/502 + json = 坏链）
                return@withContext code in 200..299 && !ct.contains("json", true)
            }
        } catch (e: Exception) { return@withContext false }
    }

    /** 本地解析播放 URL：song.songId = "id|platform|0"
     *  策略：优先用用户导入的插件引擎按 ID 精确取址（像落雪App一样），取到的链必须 GET 校验可播；
     *  母带档坏链会自动降级到较低音质重试；插件全失败再用内置服务端兜底。 */
    suspend fun resolveUrl(song: Song, quality: String): String? = withContext(Dispatchers.Main) {
        if (!AppSettings.localSourceEnabled) return@withContext null
        if (!song.platform.startsWith("lx_")) return@withContext null
        val parts = song.songId.split("|")
        if (parts.isEmpty()) return@withContext null
        val id = parts[0]
        val plat = parts.getOrNull(1)?.removePrefix("lx_") ?: "ncm"
        ensureLoaded()
        // 音质尝试顺序：用户选的档 → 逐级降到能播的常见档（母带常坏，降 flac→320k→128k）
        val qOrder = when (lxQuality(quality)) {
            "flac" -> listOf("flac", "320k", "128k")
            "320k" -> listOf("320k", "128k")
            else -> listOf("128k", "320k")
        }
        val deadline = System.currentTimeMillis() + 25000
        // === 优先：遍历已启用插件 × 各 source × 各音质，取到可播链才返回 ===
        for (lq in qOrder) {
            if (System.currentTimeMillis() > deadline) break
            for (plg in plugins.toList().take(8)) {
                if (System.currentTimeMillis() > deadline) break
                for (src in effectiveSources(plg)) {
                    if (System.currentTimeMillis() > deadline) break
                    try {
                        val info = JSONObject()
                            .put("id", id).put("songmid", id).put("hash", id)
                            .put("name", song.name).put("singer", song.artistText)
                            .put("albumName", song.album).put("source", src)
                        val r = engine?.musicUrl(plg, src, info, lq) ?: continue
                        val url = extractUrl(r) ?: continue
                        // 关键：GET Range 校验，坏链(502/403)直接跳过
                        if (isUrlPlayable(url)) {
                            Log.d(TAG, "resolveUrl 插件取址成功[${plg.name}/$src/$lq]: ${url.take(80)}")
                            return@withContext url
                        } else {
                            Log.d(TAG, "resolveUrl 坏链跳过[${plg.name}/$src/$lq]: ${url.take(60)}")
                        }
                    } catch (e: Exception) { /* 换下一个 */ }
                }
            }
        }
        // === 兜底：插件全失败 → 内置服务端按 ID 解析（原唱、可播）===
        val p = when (plat) {
            "kugou" -> "kugou"
            "qq", "tx" -> "qq"
            else -> "ncm"
        }
        val url = resolveById(p, id, quality, song.name, song.artistText)
        if (!url.isNullOrEmpty()) return@withContext url
        return@withContext resolveByKeyword(song.name, song.artistText, quality)
    }
}
