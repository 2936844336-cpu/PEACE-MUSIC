package com.peace.nativeapp.data

import com.tencent.mmkv.MMKV
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 网易云本地 API（完全不走自建服务器）。
 * 1:1 移植自服务端 lib/ncm.js，用 [NeteaseCrypto] 本地加密：
 *  - 扫码登录：qrCreate(unikey) → qrCheck 轮询 → Set-Cookie 取 MUSIC_U → 存本地 MMKV
 *  - 手机号登录：weapi 发送验证码 + 登录 → 存本地 cookie
 *  - 听歌接口：带本地 cookie 直连网易云官方 user/detail、play/record、recommend/songs
 * 全部凭证只保存在本机的 MMKV(ncm_local_auth)，卸载/退出即清除。
 */
object NeteaseLocalApi {
    private const val MMKV_ID = "ncm_local_auth"
    private const val K_COOKIE = "cookie"
    private const val K_UID = "uid"
    private const val K_NICK = "nickname"
    private const val K_AVATAR = "avatar"
    private const val K_VIP = "vipType"
    private const val K_DEVICE = "deviceId"
    private const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 Chrome/91.0.4472.164 NeteaseMusicDesktop/3.1.3.203419"
    private val BASES = listOf("https://interface3.music.163.com", "https://interface.music.163.com")

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    private fun store(): MMKV? = runCatching { MMKV.mmkvWithID(MMKV_ID) }.getOrNull()

    // ===== 本地凭证读写 =====
    fun currentCookie(): String? = store()?.getString(K_COOKIE, null)?.takeIf { it.contains("MUSIC_U=") }
    fun currentUid(): Long = store()?.getLong(K_UID, 0L) ?: 0L
    fun currentNickname(): String = store()?.getString(K_NICK, "") ?: ""
    fun isLoggedIn(): Boolean = currentCookie() != null

    /** 本机登录用户的会员等级（0=非会员，>0=VIP/黑胶）。用于会员音源优先级判定。 */
    fun vipType(): Int = store()?.getInt(K_VIP, 0) ?: 0

    fun clearLogin() {
        store()?.run {
            remove(K_COOKIE); remove(K_UID); remove(K_NICK); remove(K_AVATAR); remove(K_VIP)
        }
        pendingQr = null
        anonCookieCache = null
    }

    private data class HttpResult(val body: String, val setCookies: List<String>)

    private fun httpPost(url: String, body: String, headers: Map<String, String>): HttpResult = try {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        b.post(body.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))
        client.newCall(b.build()).execute().use { resp ->
            HttpResult(resp.body?.string() ?: "", resp.headers("Set-Cookie"))
        }
    } catch (e: Exception) {
        HttpResult("", emptyList())
    }

    private fun httpGet(url: String, headers: Map<String, String>): HttpResult = try {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { resp ->
            HttpResult(resp.body?.string() ?: "", resp.headers("Set-Cookie"))
        }
    } catch (e: Exception) {
        HttpResult("", emptyList())
    }

    /** eapi 登录头（服务器 eapiLogin 同款） */
    private fun loginHeaderObj(): JSONObject = JSONObject().apply {
        put("os", "pc")
        put("appver", "3.1.17.204416")
        put("osver", "Microsoft-Windows-10-Professional-build-19045-64bit")
        put("deviceId", "pyncm!")
        put("channel", "netease")
        put("versioncode", "140")
        put("mobilename", "")
        put("buildver", (System.currentTimeMillis() / 1000).toString())
        put("resolution", "1920x1080")
        put("requestId", System.currentTimeMillis().toString() + "_" + (1000..9999).random())
    }

    private fun eapiParams(path: String, payloadJson: String): String = NeteaseCrypto.eapiParams(path, payloadJson)

    /** eapi 请求（带 -462/双域名重试）。useLoginHeader=true 用于登录类接口。 */
    private fun eapiRequest(path: String, payloadJson: String, cookie: String, useLoginHeader: Boolean): HttpResult {
        val payload = if (useLoginHeader) JSONObject(payloadJson).apply {
            put("header", loginHeaderObj()); put("e_r", false)
        }.toString() else payloadJson
        val params = eapiParams(path, payload)
        val body = "params=" + URLEncoder.encode(params, "UTF-8")
        val clean = path.removePrefix("/api")
        val headers = mutableMapOf(
            "User-Agent" to UA_DESKTOP,
            "Origin" to "orpheus://orpheus",
            "Content-Type" to "application/x-www-form-urlencoded",
            "Accept" to "*/*",
            "Referer" to "https://music.163.com/"
        )
        if (cookie.isNotEmpty()) headers["Cookie"] = cookie
        var last = HttpResult("", emptyList())
        for (base in BASES) {
            last = httpPost(base + "/eapi" + clean, body, headers)
            val code = runCatching { JSONObject(last.body).optInt("code", -1) }.getOrDefault(-1)
            if (code != -462 && last.body.trim().startsWith("{")) return last
        }
        return last
    }

    /** weapi 请求（登录/验证码通道） */
    private fun weapiRequest(path: String, payload: String, cookie: String): HttpResult {
        val (params, encSecKey) = NeteaseCrypto.weapiEncrypt(payload)
        val body = "params=" + URLEncoder.encode(params, "UTF-8") + "&encSecKey=" + URLEncoder.encode(encSecKey, "UTF-8")
        val headers = mutableMapOf(
            "User-Agent" to UA_DESKTOP,
            "Origin" to "https://music.163.com",
            "Referer" to "https://music.163.com/",
            "Content-Type" to "application/x-www-form-urlencoded",
            "Accept" to "*/*"
        )
        if (cookie.isNotEmpty()) headers["Cookie"] = cookie
        return httpPost("https://music.163.com" + path, body, headers)
    }

    // ===== 游客 cookie =====
    private var anonCookieCache: String? = null
    private var anonTs = 0L
    private fun ensureAnonCookie(): String {
        val cached = anonCookieCache
        if (!cached.isNullOrEmpty() && System.currentTimeMillis() - anonTs < 20L * 24 * 3600 * 1000) return cached
        val base = NeteaseCrypto.baseCookie()
        val payload = "{\"username\":\"\",\"password\":\"\",\"rememberLogin\":\"true\",\"os\":\"pc\",\"ckId\":\"\"}"
        val r = eapiRequest("/api/register/anonimous", payload, base, false)
        val extras = mutableListOf<String>()
        val want = Regex("^(MUSIC_A_AN|MUSIC_R_TID|MUSIC_A_T|ntes_kaola_ad|_ntes_nuid|WEVNSM|WNMCID|WM_NID|WM_TID|_iuqxldmzr_|playerid)=")
        r.setCookies.joinToString(", ").split(Regex(", (?=[A-Za-z]+=)")).forEach { p ->
            val kv = p.substringBefore(";")
            if (want.containsMatchIn(kv)) extras.add(kv)
        }
        val ck = base + if (extras.isNotEmpty()) "; " + extras.joinToString("; ") else ""
        anonCookieCache = ck; anonTs = System.currentTimeMillis()
        return ck
    }

    // ===== Set-Cookie → 本地凭证 =====
    private fun parseCookies(setCookies: List<String>): Map<String, String> {
        val want = setOf("MUSIC_U", "__csrf", "MUSIC_A_T", "MUSIC_R_T", "MUSIC_SNS", "MUSIC_A_AN", "NMTID", "MUSIC_WN")
        val out = LinkedHashMap<String, String>()
        setCookies.joinToString(", ").split(Regex(", (?=[A-Za-z_][A-Za-z0-9_]*=)")).forEach { c ->
            val kv = c.substringBefore(";")
            val name = kv.substringBefore("=")
            val v = kv.substringAfter("=", "")
            if (name in want && v.isNotEmpty()) out[name] = v
        }
        return out
    }

    /** 保存登录凭证到本地 MMKV；cookie 拼成完整串（base + 关键登录 cookie） */
    private fun saveLogin(setCookies: List<String>, uid: Long, nickname: String, avatar: String, vipType: Int, tokenFallback: String = "") {
        val map = parseCookies(setCookies).toMutableMap()
        if (!map.containsKey("MUSIC_U") && tokenFallback.isNotEmpty()) map["MUSIC_U"] = tokenFallback
        val musicU = map["MUSIC_U"] ?: return
        val csrf = map["__csrf"] ?: ""
        val deviceId = store()?.getString(K_DEVICE, null)?.takeIf { it.isNotEmpty() } ?: NeteaseCrypto.randomHex(16)
        store()?.putString(K_DEVICE, deviceId)
        val nmtid = map["NMTID"] ?: NeteaseCrypto.randomHex(16)
        val base = "deviceId=$deviceId; __csrf=$csrf; NMTID=$nmtid; versioncode=1000022; appver=1.0.22; os=magicos; channel=netease"
        val extra = listOf("MUSIC_U", "MUSIC_A_T", "MUSIC_R_T", "MUSIC_SNS", "MUSIC_A_AN")
            .mapNotNull { map[it]?.let { v -> "$it=$v" } }
        val cookie = base + if (extra.isNotEmpty()) "; " + extra.joinToString("; ") else ""
        store()?.apply {
            putString(K_COOKIE, cookie)
            if (uid != 0L) putLong(K_UID, uid)
            if (nickname.isNotEmpty()) putString(K_NICK, nickname)
            if (avatar.isNotEmpty()) putString(K_AVATAR, avatar)
            putInt(K_VIP, vipType)
        }
    }

    // ===== 扫码登录 =====
    data class QrCreateResult(val code: Int, val unikey: String = "", val qrContent: String = "", val anonCookie: String = "", val msg: String = "")
    data class QrCheckResult(val code: Int, val state: String, val msg: String)

    private var pendingQr: QrCreateResult? = null

    suspend fun qrCreate(): QrCreateResult = withContext(Dispatchers.IO) {
        val anon = ensureAnonCookie()
        val r = eapiRequest("/api/login/qrcode/unikey", "{\"type\":3}", anon, true)
        val j = runCatching { JSONObject(r.body) }.getOrDefault(JSONObject())
        val uk = j.optString("unikey", "").ifEmpty {
            j.optJSONObject("data")?.optString("unikey", "") ?: ""
        }
        val result = if (uk.isNotEmpty())
            QrCreateResult(0, uk, "https://music.163.com/login?codekey=$uk", anon)
        else QrCreateResult(-1, msg = "二维码生成失败")
        pendingQr = result
        result
    }

    suspend fun qrCheck(): QrCheckResult = withContext(Dispatchers.IO) {
        val q = pendingQr ?: return@withContext QrCheckResult(800, "expired", "请重新生成二维码")
        if (q.unikey.isEmpty()) return@withContext QrCheckResult(800, "expired", "二维码无效")
        val payload = "{\"key\":\"${q.unikey}\",\"type\":3}"
        val r = eapiRequest("/api/login/qrcode/client/login", payload, q.anonCookie, true)
        val j = runCatching { JSONObject(r.body) }.getOrDefault(JSONObject())
        when (val code = j.optInt("code", -1)) {
            800 -> QrCheckResult(800, "expired", "二维码已过期")
            801 -> QrCheckResult(801, "waiting", "等待扫码")
            802 -> QrCheckResult(802, "scanned", "已扫码，请在手机上确认")
            803 -> {
                val prof = j.optJSONObject("profile") ?: j.optJSONObject("account") ?: JSONObject()
                val acc = j.optJSONObject("account")
                val uid = acc?.optLong("id", 0L)?.takeIf { it != 0L } ?: prof.optLong("userId", 0L)
                saveLogin(
                    r.setCookies, uid,
                    prof.optString("nickname", ""),
                    prof.optString("avatarUrl", "").replace("^http:".toRegex(), "https:"),
                    prof.optInt("vipType", 0)
                )
                pendingQr = null
                QrCheckResult(0, "ok", "登录成功")
            }
            else -> QrCheckResult(code, "unknown", "状态码 $code")
        }
    }

    // ===== 手机号登录（用户手机网络直连，规避服务器 IP 风控）=====
    data class PhoneResult(val code: Int, val state: String = "", val msg: String = "", val jumpUrl: String = "")

    /** 从 cookie 串里提取 __csrf，作为 weapi 登录类接口的 csrf_token */
    private fun csrfOf(cookie: String): String =
        cookie.split(";").map { it.trim() }.firstOrNull { it.startsWith("__csrf=") }
            ?.substringAfter("=")?.substringBefore(";") ?: ""

    /**
     * weapi 登录 payload 必带的设备指纹 header（pyncm/NeteaseCloudMusicApi 同款标准姿势）。
     * deviceId 必须与游客 cookie 中的一致，否则风控判定会话不一致。
     */
    private fun loginHeader(cookie: String): JSONObject {
        val h = loginHeaderObj()
        val deviceId = cookie.split(";").map { it.trim() }
            .firstOrNull { it.startsWith("deviceId=") }?.substringAfter("=")
        if (!deviceId.isNullOrEmpty()) h.put("deviceId", deviceId)
        return h
    }

    suspend fun phoneSend(phone: String): PhoneResult = withContext(Dispatchers.IO) {
        // 标准本机姿势：先用本地游客 cookie 建立会话，再带 csrf_token 发短信，
        // 避免「裸请求」被网易云风控判为异常（-462）。全程用户手机网络直连。
        val anon = ensureAnonCookie()
        val csrf = csrfOf(anon)
        // 标准 weapi 登录 payload：业务参数 + 设备指纹 header（deviceId 与游客 cookie 一致）
        val payload = JSONObject().apply {
            put("cellphone", phone)
            put("ctcode", "86")
            put("csrf_token", csrf)
            put("header", loginHeader(anon))
        }.toString()
        val r = weapiRequest("/weapi/sms/captcha/sent", payload, anon)
        val j = runCatching { JSONObject(r.body) }.getOrDefault(JSONObject())
        val code = j.optInt("code", -1)
        if (code == 200 || j.optBoolean("data", false)) PhoneResult(0, "sent", "验证码已发送")
        else {
            val msg = j.optString("msg", j.optString("message", "发送失败"))
            if (isRisk(msg) || code == -462) PhoneResult(code, "captcha", msg, "https://music.163.com/login?from=music")
            else PhoneResult(code, "error", msg)
        }
    }

    suspend fun phoneLogin(phone: String, captcha: String): PhoneResult = withContext(Dispatchers.IO) {
        // 与发送验证码共用同一份本地游客会话（deviceId/__csrf 稳定），带 csrf_token 登录
        val anon = ensureAnonCookie()
        val csrf = csrfOf(anon)
        val payload = JSONObject().apply {
            put("phone", phone)
            put("countrycode", "86")
            put("captcha", captcha)
            put("password", "")
            put("rememberLogin", true)
            put("csrf_token", csrf)
            put("header", loginHeader(anon))
        }.toString()
        val r = weapiRequest("/weapi/login/cellphone", payload, anon)
        val j = runCatching { JSONObject(r.body) }.getOrDefault(JSONObject())
        val code = j.optInt("code", -1)
        if (code == 200) {
            val prof = j.optJSONObject("profile") ?: j.optJSONObject("account") ?: JSONObject()
            val acc = j.optJSONObject("account")
            val uid = acc?.optLong("id", 0L)?.takeIf { it != 0L } ?: prof.optLong("userId", 0L)
            saveLogin(
                r.setCookies, uid,
                prof.optString("nickname", ""),
                prof.optString("avatarUrl", "").replace("^http:".toRegex(), "https:"),
                prof.optInt("vipType", 0),
                j.optString("token", "")
            )
            PhoneResult(0, "ok", "登录成功")
        } else {
            val msg = j.optString("msg", j.optString("message", "登录失败"))
            if (isRisk(msg) || code == -462) PhoneResult(code, "captcha", msg, "https://music.163.com/login?from=music")
            else PhoneResult(code, "error", msg)
        }
    }

    private fun isRisk(msg: String): Boolean =
        Regex("本人|安全验证|异常|risk|unusual|请先验证|verify", RegexOption.IGNORE_CASE).containsMatchIn(msg)

    // ===== 听歌接口（带本地 cookie 直连官方）=====
    /** 反查当前登录账号 uid（带本地 cookie）；登录时未存 uid 的降级路径用 */
    suspend fun currentAccountUid(): Long = withContext(Dispatchers.IO) {
        val r = eapiRequest("/api/w/nuser/account/get", "{}", currentCookie() ?: return@withContext 0L, true)
        val j = runCatching { JSONObject(r.body) }.getOrDefault(JSONObject())
        if (j.optInt("code", -1) != 200) return@withContext 0L
        val uid = j.optJSONObject("account")?.optLong("id", 0L)?.takeIf { it != 0L }
            ?: j.optJSONObject("profile")?.optLong("userId", 0L) ?: 0L
        if (uid != 0L) {
            val prof = j.optJSONObject("profile") ?: JSONObject()
            store()?.apply {
                putLong(K_UID, uid)
                if (prof.optString("nickname", "").isNotEmpty()) putString(K_NICK, prof.optString("nickname"))
            }
        }
        uid
    }

    /** 账号资料；返回原始 JSONObject（含 profile / listenSongs / level） */
    suspend fun userDetail(uid: Long): JSONObject? = withContext(Dispatchers.IO) {
        val ck = currentCookie() ?: return@withContext null
        val r = httpGet(
            "https://music.163.com/api/v1/user/detail/$uid",
            mapOf("Cookie" to ck, "Referer" to "https://music.163.com", "User-Agent" to UA_DESKTOP)
        )
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /** 全部听歌记录（官方上限 100 条，真实 playCount/score） */
    suspend fun playRecord(uid: Long): JSONObject? = withContext(Dispatchers.IO) {
        val ck = currentCookie() ?: return@withContext null
        val r = httpGet(
            "https://music.163.com/api/v1/play/record?uid=$uid&type=0",
            mapOf("Cookie" to ck, "Referer" to "https://music.163.com", "User-Agent" to UA_DESKTOP)
        )
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /** 每日推荐（登录态个性化） */
    suspend fun recommendSongs(): JSONObject? = withContext(Dispatchers.IO) {
        val ck = currentCookie() ?: return@withContext null
        val r = eapiRequest("/api/v3/discovery/recommend/songs", "{}", ck, false)
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /**
     * 私人电台（Kasumi 同款）：eapi /api/v1/radio/get，mode=DEFAULT & limit=24。
     * 匿名/登录态均可；返回 data[] 每项是 {song:{...}, ...}。
     */
    suspend fun radioGet(): JSONObject? = withContext(Dispatchers.IO) {
        val ck = (currentCookie() ?: "").ifEmpty { ensureAnonCookie() }
        val payload = JSONObject().apply {
            put("mode", "DEFAULT")
            put("limit", 24)
        }.toString()
        val r = eapiRequest("/api/v1/radio/get", payload, ck, false)
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /** 榜单列表（Kasumi 同款）：eapi /api/toplist，返回 data.list[]（id/name/coverImgUrl...）。 */
    suspend fun toplist(): JSONObject? = withContext(Dispatchers.IO) {
        val ck = (currentCookie() ?: "").ifEmpty { ensureAnonCookie() }
        val r = eapiRequest("/api/toplist", "{}", ck, false)
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /** 榜单详情曲目：eapi /api/v6/playlist/detail?id=&n=100 */
    suspend fun playlistDetail(id: String, n: Int = 100): JSONObject? = withContext(Dispatchers.IO) {
        val ck = (currentCookie() ?: "").ifEmpty { ensureAnonCookie() }
        val payload = JSONObject().apply {
            put("id", id)
            put("n", n)
            put("s", 0)
        }.toString()
        val r = eapiRequest("/api/v6/playlist/detail", payload, ck, false)
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /**
     * 当前登录账号的歌单列表：eapi /api/user/playlist。
     * 实测返回 code=200、字段 playlist[]（注意不是 playlists），
     * 每个含 id/name/trackCount/coverImgUrl/creator.nickname。
     * 必须带登录态 cookie 才能拿到账号私有歌单；未登录返回空。
     */
    suspend fun userPlaylists(uid: Long, limit: Int = 100): JSONObject? = withContext(Dispatchers.IO) {
        val ck = currentCookie() ?: return@withContext null
        val payload = JSONObject().apply {
            put("uid", uid)
            put("offset", 0)
            put("limit", limit)
            put("includePlayed", false)
            put("downloadCount", 0)
        }.toString()
        val r = eapiRequest("/api/user/playlist", payload, ck, false)
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /**
     * 社区公开歌单广场（非官方榜单）：eapi /api/top/playlist。
     * 返回 data.playlists[]，每个带 id/name/coverImgUrl/trackCount/creator.nickname/playCount。
     * cat=全部、order=hot，可取多个分类词汇随机，拿到社区用户创建的公开歌单。
     */
    suspend fun communityPlaylists(cat: String = "全部", limit: Int = 30, offset: Int = 0): JSONObject? = withContext(Dispatchers.IO) {
        val ck = (currentCookie() ?: "").ifEmpty { ensureAnonCookie() }
        val payload = JSONObject().apply {
            put("cat", cat)
            put("limit", limit)
            put("offset", offset)
            put("order", "hot")
            put("total", true)
        }.toString()
        val r = eapiRequest("/api/top/playlist", payload, ck, false)
        runCatching { JSONObject(r.body) }.getOrNull()
    }

    /** 搜索结果精简项：id / 歌名 / 歌手（用于跨平台会员兜底的歌手严格匹配）。 */
    data class LocalSearchSong(val id: Long, val name: String, val artists: List<String>)

    /**
     * 本机 eapi 搜索（/api/search/get，type=1 单曲）。
     * 用于会员兜底：按「歌名 + 歌手」到目标平台找同曲，歌手严格一致才替换播放。
     * 已实测 interface3/interface 双域名可用，登录后 cookie 会带上会员身份。
     */
    suspend fun search(keyword: String, limit: Int = 10): List<LocalSearchSong> = withContext(Dispatchers.IO) {
        val ck = (currentCookie() ?: "").ifEmpty { ensureAnonCookie() }
        val payload = JSONObject().apply {
            put("s", keyword)
            put("type", 1)
            put("offset", 0)
            put("limit", limit)
        }.toString()
        val r = eapiRequest("/api/search/get", payload, ck, false)
        val root = runCatching { JSONObject(r.body) }.getOrNull() ?: return@withContext emptyList()
        if (root.optInt("code", -1) != 200) return@withContext emptyList()
        val arr = root.optJSONObject("result")?.optJSONArray("songs") ?: return@withContext emptyList()
        val out = ArrayList<LocalSearchSong>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0)
            if (id <= 0) continue
            val arts = ArrayList<String>()
            o.optJSONArray("artists")?.let { ja ->
                for (k in 0 until ja.length()) ja.optJSONObject(k)?.optString("name", "")?.takeIf { it.isNotBlank() }?.let { arts.add(it) }
            }
            out += LocalSearchSong(id, o.optString("name", ""), arts)
        }
        out
    }

    /**
     * 本机 eapi 取播放地址（/api/song/enhance/player/url/v1，非 v1 前缀路径）。
     * level: standard/exhigh/lossless/hires/jymaster。带本机 cookie → 会员歌可拿到完整版地址。
     * 已实测：匿名可拿非 VIP 歌，VIP 歌需会员 cookie。
     */
    suspend fun songUrl(ids: List<Long>, level: String = "exhigh"): String? = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext null
        val ck = (currentCookie() ?: "").ifEmpty { ensureAnonCookie() }
        val idsJson = ids.joinToString(",", "[", "]")
        val payload = JSONObject().apply {
            put("ids", idsJson)
            put("level", level)
            put("encodeType", "aac")
        }.toString()
        val r = eapiRequest("/api/song/enhance/player/url/v1", payload, ck, false)
        val root = runCatching { JSONObject(r.body) }.getOrNull() ?: return@withContext null
        if (root.optInt("code", -1) != 200) return@withContext null
        val arr = root.optJSONArray("data") ?: return@withContext null
        for (i in 0 until arr.length()) {
            val url = arr.optJSONObject(i)?.optString("url", "").orEmpty()
            if (url.startsWith("http")) return@withContext url
        }
        null
    }
}
