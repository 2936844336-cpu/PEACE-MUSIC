package com.peace.nativeapp.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import org.json.JSONArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** 实时榜单：id / 名称 / 副标题 / 歌曲列表（QQ+网易云混合） */
data class RealtimeChart(val id: String, val name: String, val subtitle: String, val songs: List<Song>)

/**
 * 网站数据客户端 —— 所有数据都从用户网站(findstars.lnjzzyh.xyz/music)获取，
 * 与网页端同一套 API。对齐网页机制：token 持久化 + 响应本地缓存 + 15s 超时，
 * 断网/慢网时先用缓存秒开，再后台刷新。
 */
object ApiClient {
    const val BASE = "https://findstars.lnjzzyh.xyz/music/"

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private var sp: SharedPreferences? = null
    /** 需要本地缓存的 GET 路径（列表类数据） */
    private val CACHE_PATHS = setOf(
        "api/hot", "api/recommend", "api/favorites", "api/history/list",
        "api/playlist?id=3778678", "api/playlist?id=19723756", "api/playlist?id=3779629"
    )

    fun init(ctx: Context) {
        sp = ctx.applicationContext.getSharedPreferences("peace_native", Context.MODE_PRIVATE)
        // 恢复上次登录态，避免每次启动都重新登录（网页端同款 localStorage 机制）
        token = sp?.getString("token", "") ?: ""
        // 一次性迁移：清除旧版本内置的 2936844336 登录态，升级后回到未登录、显示登录/注册页。
        // 用标记位保证只清一次，不影响用户此后正常登录。
        if (sp?.getBoolean("auth_reset_v2", false) != true) {
            token = ""
            sp?.edit()?.putString("token", "")?.putBoolean("auth_reset_v2", true)?.apply()
        }
    }

    /** 缓存按用户隔离：登录用户各自一套，避免 A 的数据串给 B */
    private fun ckey(path: String) = "cache_" + (token.ifEmpty { "anon" }) + "_" + path
    fun cached(path: String): String? = sp?.getString(ckey(path), null)
    private fun saveCache(path: String, text: String) {
        sp?.edit()?.putString(ckey(path), text)?.apply()
    }

    /** 清除所有网络缓存（保留 token/设置等），供设置页「清理缓存」调用 */
    fun clearCache() {
        val editor = sp?.edit() ?: return
        sp?.all?.keys?.filter { it.startsWith("cache_") }?.forEach { editor.remove(it) }
        editor.apply()
    }

    var token: String = ""
        set(value) { field = value; sp?.edit()?.putString("token", value)?.apply() }

    /** 最近一次 auth 请求服务器返回的原始错误文案（用于注册/登录失败时精确提示） */
    var lastAuthError: String = ""

    private suspend fun get(path: String): String? = request(path, null)
    private suspend fun post(path: String, body: String): String? = request(path, body)

    /** 带当前 PEACE token 的原始 GET（供网易云听歌报告读取服务端代理凭证/数据，不写本地缓存） */
    suspend fun rawGet(path: String): String? = withContext(Dispatchers.IO) {
        try {
            val builder = Request.Builder().url(BASE + path)
            if (token.isNotEmpty()) builder.header("X-PM-Token", token)
            client.newCall(builder.build()).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        } catch (e: Exception) { null }
    }

    private suspend fun request(path: String, body: String?): String? = withContext(Dispatchers.IO) {
        // 对齐网页端 api()：15s 超时、不重试，避免上游偶发慢时长时间卡住
        try {
            val builder = Request.Builder().url(BASE + path)
            if (token.isNotEmpty()) builder.header("X-PM-Token", token)
            if (body == "__DELETE__") {
                builder.delete()
            } else if (body != null) {
                builder.post(body.toRequestBody("application/json".toMediaTypeOrNull()))
            }
            client.newCall(builder.build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val text = resp.body?.string()
                    if (text != null) {
                        // 列表类 GET 成功即写缓存（下次秒开 + 断网兜底）
                        if (body == null && path in CACHE_PATHS) saveCache(path, text)
                        return@withContext text
                    }
                }
            }
        } catch (e: Exception) { /* 落到下方缓存兜底 */ }
        // 网络失败/超时：列表类 GET 读本地缓存（按当前用户隔离），其余返回 null
        if (body == null && path in CACHE_PATHS) cached(path) else null
    }

    /** 登录，成功返回 token */
    suspend fun login(username: String, password: String): String? {
        val body = "{\"username\":\"$username\",\"password\":\"$password\"}"
        val json = post("api/auth/login", body) ?: return null
        return try {
            val o = JSONObject(json)
            if (o.optInt("code", -1) == 0) o.optString("token", null)
            else { lastAuthError = o.optString("msg", ""); null }
        } catch (e: Exception) { null }
    }

    /** 注册并登录，成功返回 token；失败返回 null（可再读 registerError） */
    suspend fun register(username: String, password: String): String? {
        val body = "{\"username\":\"$username\",\"password\":\"$password\"}"
        val json = post("api/auth/register", body) ?: return null
        return try {
            val o = JSONObject(json)
            if (o.optInt("code", -1) == 0) {
                o.optString("token", null)
            } else {
                lastAuthError = o.optString("msg", "")
                null
            }
        } catch (e: Exception) { null }
    }

    /** 退出登录（对齐网页：仅本地清 token，无服务端接口） */
    fun logout() { token = "" }

    /** 生成歌曲分享短链（对齐网页 api/share），返回 https://music.lnjzzyh.xyz/xxxxxxxx */
    suspend fun shareUrl(song: com.peace.nativeapp.data.Song): String? {
        val body = org.json.JSONObject().apply {
            put("platform", song.platform); put("songId", song.songId)
            put("name", song.name)
            put("artists", org.json.JSONArray(song.artists))
            put("album", song.album); put("cover", song.cover)
        }.toString()
        val json = post("api/share", body) ?: return null
        return try {
            val o = JSONObject(json)
            if (o.optInt("code", -1) == 0) o.optString("url", null) else null
        } catch (e: Exception) { null }
    }

    /** 探测下载真实格式（对齐网页 api/download/info），返回 ext（flac/mp3/m4a） */
    suspend fun downloadInfo(song: com.peace.nativeapp.data.Song, level: String): String? {
        val q = "platform=${java.net.URLEncoder.encode(song.platform, "UTF-8")}" +
                "&songId=${java.net.URLEncoder.encode(song.songId, "UTF-8")}" +
                "&name=${java.net.URLEncoder.encode(song.name, "UTF-8")}" +
                "&artists=${java.net.URLEncoder.encode(song.artists.joinToString("/"), "UTF-8")}" +
                "&level=${java.net.URLEncoder.encode(level, "UTF-8")}"
        val json = get("api/download/info?$q") ?: return null
        return try {
            val o = JSONObject(json)
            if (o.optInt("code", -1) == 0) o.optString("ext", null) else null
        } catch (e: Exception) { null }
    }

    /** 拼下载直链（网页 PMAndroid.downloadDirect 用的同一 URL） */
    fun downloadUrl(song: com.peace.nativeapp.data.Song, level: String): String {
        val q = "platform=${java.net.URLEncoder.encode(song.platform, "UTF-8")}" +
                "&songId=${java.net.URLEncoder.encode(song.songId, "UTF-8")}" +
                "&name=${java.net.URLEncoder.encode(song.name, "UTF-8")}" +
                "&artists=${java.net.URLEncoder.encode(song.artists.joinToString("/"), "UTF-8")}" +
                "&level=${java.net.URLEncoder.encode(level, "UTF-8")}"
        return BASE + "api/download?$q"
    }

    // ===== 音乐平台绑定：网易云/QQ 扫码 + 手机号；其余平台凭证导入 =====

    /** 网易云扫码：创建，返回 qrContent（文本，本地生成二维码） */
    suspend fun ncmQrCreate(): String? {
        val json = post("api/ncm/qr/create", "{}") ?: return null
        return try { JSONObject(json).optString("qrContent", null) } catch (e: Exception) { null }
    }

    /** 扫码轮询：返回 code（801 等待 / 802 已扫 / 0 成功 / 800 过期） */
    suspend fun qrCheck(platform: String): Int {
        val path = if (platform == "qq") "api/qq/qr/check" else "api/ncm/qr/check"
        val json = post(path, "{}") ?: return -1
        return try { JSONObject(json).optInt("code", -1) } catch (e: Exception) { -1 }
    }

    /** QQ扫码：创建，返回 Pair(qrcodeImage base64, qrcodeID) */
    suspend fun qqQrCreate(): Pair<String, String>? {
        val json = post("api/qq/qr/create", "{}") ?: return null
        return try {
            val o = JSONObject(json)
            if (o.optInt("code", -1) != 0) null
            else (o.optString("qrcodeImage", "") to o.optString("qrcodeID", ""))
        } catch (e: Exception) { null }
    }

    /** 手机号发送验证码；返回 state（sent / captcha）与 jumpUrl */
    suspend fun phoneSend(platform: String, phone: String): JSONObject? {
        val path = if (platform == "qq") "api/qq/phone/send" else "api/ncm/phone/send"
        val json = post(path, "{\"phone\":\"$phone\"}") ?: return null
        return try { JSONObject(json) } catch (e: Exception) { null }
    }

    /** 手机号登录；返回 code（0 成功）与 msg */
    suspend fun phoneLogin(platform: String, phone: String, code: String): JSONObject? {
        val path = if (platform == "qq") "api/qq/phone/login" else "api/ncm/phone/login"
        val json = post(path, "{\"phone\":\"$phone\",\"code\":\"$code\"}") ?: return null
        return try { JSONObject(json) } catch (e: Exception) { null }
    }

    /** 导入平台凭证（酷狗/酷我/汽水/波点/JOOX），cookie 传空串=退出该平台 */
    suspend fun saveCred(platform: String, cookie: String, nickname: String = ""): JSONObject? {
        val body = org.json.JSONObject().apply {
            put("platform", platform); put("cookie", cookie)
            if (nickname.isNotEmpty()) put("nickname", nickname)
        }.toString()
        val json = post("api/platform/cred", body) ?: return null
        return try { JSONObject(json) } catch (e: Exception) { null }
    }

    /** QQ 退出绑定 */
    suspend fun qqLogout(): JSONObject? {
        val json = post("api/qq/logout", "{}") ?: return null
        return try { JSONObject(json) } catch (e: Exception) { null }
    }

    /** 网易云退出绑定：走服务端专用 /api/ncm/logout 清空当前账号 ncm 凭证 */
    suspend fun ncmLogout(): JSONObject? {
        val json = post("api/ncm/logout", "{}") ?: return null
        return try { JSONObject(json) } catch (e: Exception) { null }
    }

    // ===== 酷狗概念版：扫码/手机号登录 + VIP 签到（服务端 relay 到 kugou-sidecar） =====

    suspend fun kgStatus(): JSONObject? =
        get("api/kg/status")?.let { runCatching { JSONObject(it) }.getOrNull() }

    suspend fun kgQrKey(): JSONObject? =
        post("api/kg/login/qr/key", "{}")?.let { runCatching { JSONObject(it) }.getOrNull() }

    suspend fun kgQrCreate(key: String): JSONObject? =
        post("api/kg/login/qr/create", "{\"key\":\"$key\",\"qrimg\":\"true\"}")
            ?.let { runCatching { JSONObject(it) }.getOrNull() }

    suspend fun kgQrCheck(key: String): JSONObject? =
        post("api/kg/login/qr/check", "{\"key\":\"$key\"}")
            ?.let { runCatching { JSONObject(it) }.getOrNull() }

    suspend fun kgCaptchaSent(mobile: String): JSONObject? =
        post("api/kg/captcha/sent", "{\"mobile\":\"$mobile\"}")
            ?.let { runCatching { JSONObject(it) }.getOrNull() }

    suspend fun kgLoginCellphone(mobile: String, code: String): JSONObject? =
        post("api/kg/login/cellphone", "{\"mobile\":\"$mobile\",\"code\":\"$code\"}")
            ?.let { runCatching { JSONObject(it) }.getOrNull() }

    /** 通用业务接口：path 为 module 路径，如 "youth/day/vip"、"user/vip/detail" */
    suspend fun kgBiz(path: String, params: Map<String, String> = emptyMap()): JSONObject? {
        if (params.isEmpty()) {
            return get("api/kg/biz/$path")?.let { runCatching { JSONObject(it) }.getOrNull() }
        }
        val qs = params.map { (k, v) ->
            "${java.net.URLEncoder.encode(k, "UTF-8")}=${java.net.URLEncoder.encode(v, "UTF-8")}"
        }.joinToString("&")
        return get("api/kg/biz/$path?$qs")?.let { runCatching { JSONObject(it) }.getOrNull() }
    }

    /**
     * 酷狗自动签到（宽松版，供 App 启动/设置开关调用）：
     * claim 通过(或 131001/20028 已领取)即视为已签，随后尝试升级概念版，失败不打扰。
     * 返回是否本次完成签到。
     */
    /** 自动签到结果：0=未登录酷狗跳过, 1=签到成功(新领), 2=今日已签, -1=失败 */
    suspend fun kgAutoSignInDetailed(): Pair<Int, String> {
        // 先确认酷狗已登录
        val st = kgStatus() ?: return -1 to "未获取到酷狗登录状态"
        if (!st.optBoolean("loggedIn", false)) return 0 to "未登录酷狗，跳过自动签到"
        val cal = java.util.Calendar.getInstance()
        val day = String.format(java.util.Locale.US, "%04d-%02d-%02d",
            cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH))
        val doneCodes = setOf(20028, 20033, 131001, 20030, 130012)
        fun isOk(j: JSONObject?): Boolean = j != null &&
            (j.optInt("status", -1) == 1 || j.optInt("error_code", Int.MIN_VALUE) == 0 ||
             j.optInt("error_code", Int.MIN_VALUE) in doneCodes)
        // 完整签到流程（对齐 SP/手动签到）：先上报听歌(写日历) → 领当天VIP → 升级概念版
        val listen = runCatching { kgBiz("youth/listen/song") }.getOrNull()
        val listenOk = isOk(listen)
        val claim = runCatching { kgBiz("youth/day/vip", mapOf("receive_day" to day)) }.getOrNull()
        val claimOk = isOk(claim)
        if (!listenOk && !claimOk) {
            val c = claim?.optInt("error_code", Int.MIN_VALUE) ?: Int.MIN_VALUE
            val msg = claim?.optString("error_msg", "") ?: ""
            return -1 to (msg.ifEmpty { "签到失败($c)" })
        }
        // 判断是否"今日已签"（两步都返回已领码且无新的 status=1）
        val newClaim = claim?.optInt("status", -1) == 1 || claim?.optInt("error_code", Int.MIN_VALUE) == 0
        val newListen = listen?.optInt("status", -1) == 1 || listen?.optInt("error_code", Int.MIN_VALUE) == 0
        var upgraded = false
        val up = runCatching { kgBiz("youth/day/vip/upgrade") }.getOrNull()
        if (up != null) {
            val uc = up.optInt("error_code", Int.MIN_VALUE)
            upgraded = up.optInt("status", -1) == 1 || uc == 0 || uc in doneCodes
        }
        if (!newClaim && !newListen) return 2 to "今日已签到"
        return 1 to (if (upgraded) "今日自动签到已完成，概念版会员已到账" else "今日自动签到已完成")
    }

    suspend fun kgAutoSignIn(): Boolean = kgAutoSignInDetailed().first > 0

    /** 同步平台歌单到资料库，返回 count */
    suspend fun syncPlaylists(platform: String): JSONObject? {
        val json = post("api/playlists/sync-ext", "{\"platform\":\"$platform\"}") ?: return null
        return try { JSONObject(json) } catch (e: Exception) { null }
    }

    /** 推荐分区（登录后完整） */
    suspend fun recommend(fresh: Boolean = true): List<Pair<String, List<Song>>> {
        // fresh=1：每次进 App 强制服务器按当前口味重算推荐，不用旧的缓存列表
        val json = get(if (fresh) "api/recommend?fresh=1" else "api/recommend") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("sections") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = o.optString("title", "")
                title to parseSongsFromArray(o.optJSONArray("items"))
            }
        } catch (e: Exception) { emptyList() }
    }

    /** 解析单首歌曲 JSONObject（供导入歌单等场景使用） */
    fun parseSongObject(o: org.json.JSONObject): Song {
        val artists = mutableListOf<String>()
        o.optJSONArray("artists")?.let { ja -> for (k in 0 until ja.length()) artists.add(ja.optString(k)) }
        return Song(
            platform = o.optString("platform", "qq"), songId = o.optString("songId", ""),
            name = o.optString("name", ""), artists = artists, album = o.optString("album", ""),
            cover = o.optString("cover", ""), duration = o.optLong("duration", 0)
        )
    }

    private fun parseSongsFromArray(arr: org.json.JSONArray?): List<Song> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            parseSongObject(o)
        }
    }

    /** 热歌榜 */
    suspend fun hot(): List<Song> = parseSongs(get("api/hot"))

    /** 你的资料库搜索（对齐网页 api/library/search?q=&limit=，需登录，搜收藏/歌单/历史） */
    suspend fun librarySearch(query: String, limit: Int = 120): List<Song> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        return parseSongs(get("api/library/search?q=$q&limit=$limit"))
    }

    /** 搜索（全平台或指定平台） */
    suspend fun search(query: String, platform: String = "qq", limit: Int = 60): List<Song> {
        val q = java.net.URLEncoder.encode(query, "UTF-8")
        return parseSongs(get("api/search?q=$q&platform=$platform&limit=$limit"))
    }

    private fun parseSongs(json: String?): List<Song> {
        if (json == null) return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("items") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val artists = mutableListOf<String>()
                o.optJSONArray("artists")?.let { ja -> for (k in 0 until ja.length()) artists.add(ja.optString(k)) }
                Song(
                    platform = o.optString("platform", "qq"),
                    songId = o.optString("songId", ""),
                    mid = o.optString("mid", null),
                    name = o.optString("name", ""),
                    artists = artists,
                    album = o.optString("album", ""),
                    albumId = o.optString("albumId", null),
                    cover = o.optString("cover", ""),
                    duration = o.optLong("duration", 0),
                    fee = o.optInt("fee", 0)
                )
            }
        } catch (e: Exception) { emptyList() }
    }

    /** 管理员标识解析：兼容 isRoot/is_root/root/admin 字段与 true/1/"1" 多种值格式。 */
    private fun parseIsRoot(o: JSONObject): Boolean {
        for (key in listOf("isRoot", "is_root", "root", "admin", "isAdmin", "is_admin")) {
            if (!o.has(key)) continue
            return when (val v = o.get(key)) {
                is Boolean -> v
                is Number -> v.toInt() != 0
                is String -> v.equals("true", true) || v == "1" || v.equals("yes", true)
                else -> false
            }
        }
        return false
    }

    /** 当前账户信息（网页 api/me） */
    suspend fun me(): MeInfo {
        val json = get("api/me") ?: return MeInfo()
        return try {
            val o = JSONObject(json)
            val plats = mutableMapOf<String, PlatformLogin>()
            val pObj = o.optJSONObject("platforms")
            if (pObj != null) {
                val keys = pObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val p = pObj.optJSONObject(k) ?: continue
                    val prof = p.optJSONObject("profile")
                    plats[k] = PlatformLogin(
                        loggedIn = p.optBoolean("loggedIn", false),
                        nickname = prof?.optString("nickname", "") ?: "",
                        avatar = prof?.optString("avatar", "") ?: "",
                        vipType = prof?.optInt("vipType", 0) ?: 0
                    )
                }
            }
            MeInfo(
                username = o.optString("username", ""),
                nickname = o.optString("nickname", ""),
                avatar = o.optString("avatar", ""),
                isRoot = parseIsRoot(o),
                platforms = plats
            )
        } catch (e: Exception) { MeInfo() }
    }

    /**
     * 修改账号资料（网页 api/profile，三端通用）。
     * @param nickname 新昵称；null = 不改
     * @param avatarData 新头像 dataURL（image/...;base64,...）或图片 URL；null = 不改
     * @return Pair(成功?, 服务器返回的 nickname/avatar)；失败返回 (false, msg)
     */
    suspend fun updateProfile(nickname: String?, avatarData: String?): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        return@withContext try {
            val obj = org.json.JSONObject()
            if (nickname != null) obj.put("nickname", nickname)
            if (avatarData != null) obj.put("avatar", avatarData)
            val text = post("api/profile", obj.toString())
            if (text == null) Result.failure(Exception("网络异常"))
            else {
                val j = org.json.JSONObject(text)
                if (j.optInt("code", -1) == 0) {
                    Result.success(j.optString("nickname", nickname ?: "") to j.optString("avatar", avatarData ?: ""))
                } else Result.failure(Exception(j.optString("msg", "保存失败")))
            }
        } catch (e: Exception) { Result.failure(e) }
    }

    /** 管理员上传 APK（base64），返回 (是否成功, 消息/URL)。 */
    suspend fun uploadApk(fileName: String, base64: String, version: String, versionCode: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            try {
                val obj = org.json.JSONObject().apply {
                    put("fileName", fileName); put("base64", base64)
                    put("version", version); put("versionCode", versionCode)
                }
                val body = obj.toString().toRequestBody("application/json".toMediaTypeOrNull())
                val req = Request.Builder().url(BASE + "api/admin/upload-apk")
                    .header("X-PM-Token", token).post(body).build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val j = org.json.JSONObject(text)
                    val ok = j.optInt("code", -1) == 0
                    val msg = if (ok) j.optString("url", "上传成功") else j.optString("msg", "上传失败")
                    ok to msg
                }
            } catch (e: Exception) { false to ("上传失败：${e.message}") }
        }

    /** 管理员保存版本发布配置（强制更新/更新日志/公告） */
    suspend fun saveRelease(force: Boolean, changelog: String, notice: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            try {
                val obj = org.json.JSONObject().apply {
                    put("force", force); put("changelog", changelog); put("notice", notice)
                }
                val r = post("api/release", obj.toString())
                val j = org.json.JSONObject(r ?: "{}")
                val ok = j.optInt("code", -1) == 0
                ok to j.optString("msg", "")
            } catch (e: Exception) { false to e.message.orEmpty() }
        }

    /** 版本信息（网页 api/version）。pkg=当前应用包名，服务端据此返回对应包名的安装包：
     *  QQ 包名(com.tencent.qqmusic)→QQ 版 APK，peace 包名(com.peace.nativeapp)→peace 版 APK。 */
    suspend fun version(pkg: String = ""): VersionInfo {
        val path = if (pkg.isEmpty()) "api/version" else "api/version?pkg=" + java.net.URLEncoder.encode(pkg, "UTF-8")
        val json = get(path) ?: return VersionInfo()
        return try {
            val o = JSONObject(json)
            VersionInfo(
                version = o.optString("version", ""),
                codeNum = o.optInt("codeNum", 0),
                size = o.optLong("size", 0),
                url = o.optString("url", ""),
                changelog = o.optString("changelog", ""),
                force = o.optBoolean("force", false),
                ts = o.optLong("ts", 0).let { if (it in 1 until 100_000_000_000L) it * 1000L else it }
            )
        } catch (e: Exception) { VersionInfo() }
    }

    fun downloadUrl(url: String): String = url

    /** 公告列表（管理员） */
    suspend fun notices(): org.json.JSONArray {
        val json = get("api/notice/list") ?: return org.json.JSONArray()
        return try { JSONObject(json).optJSONArray("items") ?: org.json.JSONArray() }
        catch (e: Exception) { org.json.JSONArray() }
    }

    /** 发布公告（管理员） */
    suspend fun postNotice(title: String, content: String): String? =
        post("api/notice", "{\"title\":\"$title\",\"content\":\"$content\"}")

    /** 我的歌单列表 */
    suspend fun playlists(): List<Playlist> {
        val json = get("api/playlists") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("items") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Playlist(
                    id = o.optString("id", ""),
                    name = o.optString("name", ""),
                    cover = o.optString("cover", ""),
                    count = o.optInt("count", 0),
                    trackCount = o.optInt("trackCount", 0),
                    creator = o.optString("creator", ""),
                    platform = o.optString("platform", "ncm"),
                    pinned = o.optBoolean("pinned", false)
                )
            }
        } catch (e: Exception) { emptyList() }
    }

    /** 首页精选歌单（网易云官方精选歌单广场，真实数据） */
    suspend fun featuredPlaylists(): List<Playlist> {
        val json = get("api/featured-playlists") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("items") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Playlist(
                    id = o.optString("id", ""), name = o.optString("name", ""),
                    cover = o.optString("cover", ""),
                    trackCount = o.optInt("trackCount", 0),
                    platform = o.optString("platform", "ncm")
                )
            }
        } catch (e: Exception) { emptyList() }
    }

    /** 实时榜单（倾听 /api/charts，QQ+网易云混合） */
    suspend fun charts(): List<RealtimeChart> {
        val json = get("api/charts") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("items") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val songs = parseSongsFromArray(o.optJSONArray("songs"))
                if (songs.isEmpty()) return@mapNotNull null
                RealtimeChart(
                    o.optString("id", ""), o.optString("name", ""),
                    o.optString("subtitle", ""), songs
                )
            }
        } catch (e: Exception) { emptyList() }
    }

    /** 置顶/取消置顶歌单 */
    suspend fun pinPlaylist(id: String, pinned: Boolean): String? =
        post("api/playlists/pin", "{\"id\":\"$id\",\"pinned\":$pinned}")

    /** 删除歌单导入记录 */
    suspend fun deletePlaylist(id: String): String? =
        request("api/playlists?id=" + java.net.URLEncoder.encode(id, "UTF-8"), "__DELETE__")

    /** 立即同步全部歌单（网易云+QQ） */
    suspend fun syncPlaylists(): String? = post("api/playlists/sync", "{}")
    suspend fun syncQqPlaylists(): String? = post("api/playlists/sync-qq", "{}")

    /** 导入/刷新单个歌单：返回歌单详情 */
    suspend fun importPlaylist(id: String): String? =
        post("api/playlists", "{\"input\":\"$id\"}")

    /** 导入歌单（带平台）：返回 {code, msg, playlist:{name,creator,tracks}} */
    suspend fun importPlaylistV2(input: String, platform: String): org.json.JSONObject? {
        val json = org.json.JSONObject().put("input", input).put("platform", platform).toString()
        val text = post("api/playlists", json) ?: return null
        return runCatching { org.json.JSONObject(text) }.getOrNull()
    }

    /** 歌单详情曲目：返回 {playlist:{id,name,trackCount,tracks:[...]}}，tracks 嵌套在 playlist 内。
     *  对齐网页：若已存曲目少于 trackCount，自动 POST 重新拉全量。 */
    suspend fun playlistDetail(id: String): List<Song> {
        val text = get("api/playlists/detail?id=" + java.net.URLEncoder.encode(id, "UTF-8")) ?: return emptyList()
        var tracks = runCatching {
            val o = JSONObject(text)
            val pl = o.optJSONObject("playlist") ?: o
            parseSongsFromArray(pl.optJSONArray("tracks") ?: pl.optJSONArray("items"))
        }.getOrDefault(emptyList())
        val trackCount = runCatching {
            val o = JSONObject(text)
            val pl = o.optJSONObject("playlist") ?: o
            pl.optInt("trackCount", pl.optInt("count", 0))
        }.getOrDefault(0)
        // 存的曲目少于标称数量 → 自动重新同步全量（网页同款：解决旧版只存10首的遗留）
        if (trackCount > tracks.size) {
            val refreshed = runCatching {
                val r = JSONObject(post("api/playlists", "{\"input\":\"$id\"}") ?: "{}")
                val pl = r.optJSONObject("playlist") ?: r
                parseSongsFromArray(pl.optJSONArray("tracks") ?: pl.optJSONArray("items"))
            }.getOrDefault(emptyList())
            if (refreshed.size > tracks.size) tracks = refreshed
        }
        return tracks
    }

    /**
     * 获取播放地址（对齐网页端换档兜底）：
     * 服务器上游按「歌+档位」间歇风控，无损以上档位某档失败/降级成 MP3 时，
     * 依次尝试其他真 FLAC 档位，直到拿到 type=flac，避免"选母带却播 320k MP3"。
     */
    suspend fun play(platform: String, songId: String, name: String, artist: String, level: String = "lossless"): PlayResult? {
        // 无损及以上档位（含母带/HiRes/环绕声）：要求真 FLAC，失败换档兜底
        val wantLossless = level in setOf("lossless", "flac", "hires", "hres", "jymaster", "master", "atmos", "sky", "luxury", "flac24bit")
        // 换档顺序：用户所选优先，随后各真 FLAC 档（对齐服务器 tryOrder）
        val tryOrder = if (wantLossless) {
            (listOf(level) + listOf("flac", "jymaster", "atmos", "hires", "lossless")).distinct()
        } else listOf(level)

        var lastResult: PlayResult? = null
        for (lv in tryOrder) {
            val q = java.net.URLEncoder.encode(name, "UTF-8")
            val a = java.net.URLEncoder.encode(artist, "UTF-8")
            val json = get("api/play?platform=$platform&songId=${java.net.URLEncoder.encode(songId, "UTF-8")}&name=$q&artist=$a&level=$lv")
                ?: continue
            val r = try {
                val o = JSONObject(json)
                PlayResult(
                    url = o.optString("url", null).takeIf { it.isNotEmpty() },
                    level = o.optString("level", null),
                    type = o.optString("type", null),
                    size = o.optLong("size", 0L),
                    levelLabel = o.optString("levelLabel", null),
                    format = o.optString("format", null),
                    cover = o.optString("cover", null),
                    error = o.optString("error", null),
                )
            } catch (e: Exception) { null } ?: continue
            lastResult = r
            if (r.url == null) continue
            // 目标是 FLAC：拿到 flac 就返回；否则换下一档
            if (!wantLossless) return r
            if (r.type.equals("flac", ignoreCase = true) || r.url.endsWith(".flac", ignoreCase = true)) return r
        }
        return lastResult
    }

    /** 歌单详情（榜单） */
    suspend fun playlist(id: String): List<Song> {
        return parseSongs(get("api/playlist?id=$id"))
    }

    /** 我的收藏 */
    suspend fun favorites(): List<Song> = parseSongs(get("api/favorites"))

    /** 检查单曲是否已收藏（对齐网页 api/favorites/check） */
    suspend fun favoriteCheck(song: Song): Boolean {
        val text = get("api/favorites/check?platform=${song.platform}&songId=" +
            java.net.URLEncoder.encode(song.songId, "UTF-8")) ?: return false
        return try {
            val o = JSONObject(text)
            o.optBoolean("fav", o.optBoolean("favorite", o.optBoolean("isFav", false)))
        } catch (e: Exception) { false }
    }

    /** 添加收藏（对齐网页 POST api/favorites，body 为歌曲完整信息） */
    suspend fun favoriteAdd(song: Song): Boolean {
        val body = JSONObject().apply {
            put("platform", song.platform)
            put("songId", song.songId)
            put("name", song.name)
            put("artists", org.json.JSONArray(song.artists))
            put("album", song.album)
            put("cover", song.cover)
            put("duration", song.duration)
            put("fee", song.fee)
            put("mid", song.mid ?: "")
        }.toString()
        return post("api/favorites", body) != null
    }

    /** 取消收藏（对齐网页 DELETE api/favorites?platform=&songId=） */
    suspend fun favoriteRemove(song: Song): Boolean {
        return post("api/favorites?platform=${song.platform}&songId=" +
            java.net.URLEncoder.encode(song.songId, "UTF-8"), "__DELETE__") != null
    }

    /** 播放历史 */
    suspend fun history(): List<Song> = parseSongs(get("api/history/list"))

    /** 上报播放历史（对齐网页 api/history POST），搜索点进去播放的歌曲同步服务器 */
    suspend fun recordHistory(song: Song) {
        val body = org.json.JSONObject().apply {
            put("platform", song.platform); put("songId", song.songId)
            put("name", song.name); put("artists", org.json.JSONArray(song.artists))
            put("album", song.album); put("cover", song.cover)
            put("duration", song.duration); put("fee", song.fee); put("mid", song.mid ?: "")
        }.toString()
        runCatching { post("api/history", body) }
    }

    /** 图片代理（封面） */

    /** 评论（网易云）：返回 (总数, 热评+最新合并去重) */
    suspend fun comments(platform: String, songId: String, mid: String = ""): Pair<Int, List<com.peace.nativeapp.data.Comment>> {
        val path = "api/comments?platform=$platform&songId=" +
            java.net.URLEncoder.encode(songId, "UTF-8") + "&songMid=" +
            java.net.URLEncoder.encode(mid, "UTF-8")
        val json = get(path) ?: return 0 to emptyList()
        return try {
            val o = JSONObject(json)
            val total = o.optInt("total", 0)
            val seen = HashSet<String>()
            val list = mutableListOf<com.peace.nativeapp.data.Comment>()
            fun collect(arr: org.json.JSONArray?) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val c = arr.optJSONObject(i) ?: continue
                    val id = c.optString("commentId", c.optString("content", ""))
                    if (!seen.add(id)) continue
                    list.add(com.peace.nativeapp.data.Comment(
                        commentId = id,
                        user = c.optString("user", "云村民"),
                        avatar = c.optString("avatar", ""),
                        content = c.optString("content", ""),
                        time = c.optLong("time", 0),
                        likedCount = c.optInt("likedCount", 0),
                        isVip = c.optBoolean("isVip", false),
                        replyContent = c.optString("replyContent", ""),
                        replyUser = c.optString("replyUser", "")
                    ))
                }
            }
            collect(o.optJSONArray("hot"))
            collect(o.optJSONArray("items"))
            total to list
        } catch (e: Exception) { 0 to emptyList() }
    }

    /**
     * 封面加载地址：直连原始图床。
     * 实测网站 /api/img 代理单张要 6~15 秒，原始图床仅 0.05 秒（快 40 倍），
     * 且网易云/QQ/酷我图床直连均返回 200、无防盗链。封面 URL 本身来自用户各自的
     * 推荐/收藏数据，直连只加快显示，不影响任何个性化数据逻辑。
     */
    /**
     * 封面 URL 规整：酷我/酷狗搜索返回的是缩略图（酷我 wmvpic/324、酷狗 stdmusic/150），
     * 直接显示在搜索结果/专辑/播放页会糊。这两个图床的尺寸段可直接替换放大，
     * 实测酷我支持 500、酷狗支持 500，均返回高清图。其它平台原样返回。
     *
     * 列表/缩略图统一走这里（size=500，省流量）。
     */
    fun imageUrl(url: String): String = sizedCoverUrl(url, 500)

    /**
     * 播放页大图 / 流光背景专用高清封面。
     * 服务端返回的酷狗封面是 stdmusic/400（实测 500x500 在 3x 屏播放页约 300dp≈900px 会糊），
     * 图床实测 stdmusic / singerimg 均支持到 1000、2000，这里统一提到 1000（1000x1000 足够清晰）。
     * 仅播放页使用，列表小图仍走 imageUrl(500) 避免全列表下载大图。
     */
    fun hdCoverUrl(url: String): String = sizedCoverUrl(url, 1000)

    /** 按指定尺寸档位重写酷狗/酷我图床 URL；其它平台原样返回。 */
    private fun sizedCoverUrl(url: String, size: Int): String {
        if (url.isEmpty()) return url
        // 酷狗 stdmusic / custom / singerimg 自建封面：尺寸段 → size
        // （singerimg 用于纯音乐/歌手图，之前遗漏导致这类封面一直糊）
        for (seg in arrayOf("/stdmusic/", "/custom/", "/singerimg/")) {
            val re = Regex("(" + Regex.escape(seg) + ")(\\d+)(/)")
            val changed = re.replace(url) { m -> m.groupValues[1] + size + m.groupValues[3] }
            if (changed != url) return changed
        }
        // 酷我 wmvpic：/wmvpic/324/ → /wmvpic/{size}/
        val kw = Regex("(/wmvpic/)(\\d+)(/)").replace(url) { m ->
            m.groupValues[1] + size + m.groupValues[3]
        }
        if (kw != url) return kw
        // 占位符兜底：{size} → size
        if (url.contains("{size}")) return url.replace("{size}", size.toString())
        return url
    }
    /** 网站图片代理（备用：个别图床直连失败时可回退；canvas 取色同源也可用） */
    fun imageProxyUrl(url: String): String = BASE + "api/img?url=" + java.net.URLEncoder.encode(url, "UTF-8")

    /** 艺人头像（网页 api/artist/avatar） */
    suspend fun artistAvatar(name: String): String? {
        val text = get("api/artist/avatar?name=" + java.net.URLEncoder.encode(name, "UTF-8")) ?: return null
        return runCatching { org.json.JSONObject(text).optString("cover").takeIf { it.isNotEmpty() } }.getOrNull()
    }

    /** 专辑详情（网页 api/album?platform=&albumId=），返回该专辑歌曲 */
    suspend fun albumDetail(platform: String, albumId: String): List<Song> {
        if (albumId.isEmpty()) return emptyList()
        val text = get("api/album?platform=$platform&albumId=" +
            java.net.URLEncoder.encode(albumId, "UTF-8")) ?: return emptyList()
        return runCatching {
            val o = org.json.JSONObject(text)
            parseSongsFromArray(o.optJSONArray("songs"))
        }.getOrDefault(emptyList())
    }

    /**
     * 歌词（网页 api/lyric）：返回 lrc / yrc / tlyric(翻译) / cover。
     * 传 platform/songId/artist 让服务器 lyricSmart 按平台+歌手精确匹配，
     * 避免同名翻唱（如网易云独占《错位时空》匹配到 QQ 翻唱版歌词）。
     */
    suspend fun lyric(
        name: String,
        platform: String = "ncm",
        songId: String = "",
        artist: String = "",
    ): LyricData {
        val q = StringBuilder("api/lyric?name=" + java.net.URLEncoder.encode(name, "UTF-8"))
        q.append("&platform=").append(java.net.URLEncoder.encode(platform, "UTF-8"))
        if (songId.isNotEmpty()) q.append("&songId=").append(java.net.URLEncoder.encode(songId, "UTF-8"))
        if (artist.isNotEmpty()) q.append("&artist=").append(java.net.URLEncoder.encode(artist, "UTF-8"))
        val text = get(q.toString()) ?: return LyricData()
        return runCatching {
            val j = org.json.JSONObject(text)
            LyricData(
                lrc = j.optString("lrc"),
                yrc = j.optString("yrc"),
                tlyric = j.optString("tlyric"),
                roma = j.optString("roma"),
                cover = j.optString("cover"),
                source = j.optString("source"),
                ruby = j.optString("ruby"),
            )
        }.getOrDefault(LyricData())
    }

    /** 从缓存解析收藏（按当前用户隔离） */
    fun cachedFavorites(): List<Song> = parseSongs(cached("api/favorites"))
    /** 从缓存解析最近播放（按当前用户隔离） */
    fun cachedHistory(): List<Song> = parseSongs(cached("api/history/list"))

    /** 从缓存解析热歌（离线/慢网秒开） */
    fun cachedHot(): List<Song> = parseSongs(cached("api/hot"))
    /** 从缓存解析推荐分区（按当前用户隔离） */
    fun cachedRecommend(): List<Pair<String, List<Song>>> {
        val json = cached("api/recommend") ?: return emptyList()
        return try {
            val arr = JSONObject(json).optJSONArray("sections") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                o.optString("title", "") to parseSongsFromArray(o.optJSONArray("items"))
            }
        } catch (e: Exception) { emptyList() }
    }
}
