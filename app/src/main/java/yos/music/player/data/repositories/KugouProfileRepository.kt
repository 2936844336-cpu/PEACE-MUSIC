package yos.music.player.data.repositories

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import yos.music.player.data.objects.KugouProfileState
import yos.music.player.data.objects.KugouUserDetail
import yos.music.player.native.KugouApiService
import yos.music.player.native.toPlainAny

private const val KUGOU_PROFILE_AVATAR_SIZE = 400
private val KUGOU_PROFILE_AVATAR_SIZE_REGEX = Regex("/kugouicon/(\\d+)/")

/**
 * 归一化酷狗图片 URL（1:1 移植自 Sonify KugouRepository.normalizeKugouImageUrl）：
 *  - `{size}` 占位符替换为 400
 *  - 统一升级为 https（c1.kgimg.com 的 http 封面会被网络安全配置拦截）
 */
internal fun normalizeKugouImageUrl(raw: String?): String? =
    raw?.takeIf { it.isNotEmpty() }
        ?.replace("{size}", "400")
        ?.let { if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it }

/** 归一化用户头像 URL，并将酷狗小尺寸档位提升到 400。 */
internal fun normalizeKugouProfileAvatarUrl(raw: String?): String? {
    val url = normalizeKugouImageUrl(raw) ?: return null
    val match = KUGOU_PROFILE_AVATAR_SIZE_REGEX.find(url) ?: return url
    val size = match.groupValues[1].toIntOrNull() ?: return url
    if (size >= KUGOU_PROFILE_AVATAR_SIZE) return url
    return url.replaceRange(match.range, "/kugouicon/$KUGOU_PROFILE_AVATAR_SIZE/")
}

/**
 * `/user/detail` 响应 → [KugouUserDetail]（1:1 移植自 Sonify）。
 * 结构：`{ status, error_code, data: { nickname, pic|avatar|img, userid, level, ... } }`
 * 未登录 error_code=20010 / 业务失败 status!=1 → 返回 null（保留旧头像，不抹掉）。
 * 头像字段顺序：avatar → img → pic → user_pic。
 */
internal fun parseKugouUserDetail(root: Map<*, *>): KugouUserDetail? {
    fun intOrNull(v: Any?): Int? = when (v) {
        is Number -> v.toInt()
        is String -> v.toIntOrNull()
        else -> null
    }

    val errorCode = intOrNull(root["error_code"])
    if (errorCode != null && errorCode != 0) return null
    val status = intOrNull(root["status"])
    if (status != null && status != 1) return null

    val data = (root["data"] as? Map<*, *>) ?: root

    fun text(vararg keys: String): String? {
        for (key in keys) {
            val s = when (val v = data[key]) {
                is String -> v
                is Number -> v.toLong().toString()
                else -> null
            }
            if (!s.isNullOrBlank()) return s
        }
        return null
    }

    val avatar = normalizeKugouProfileAvatarUrl(text("avatar", "img", "pic", "user_pic"))
    val nickname = text("nickname", "username", "name")
    if (nickname == null && avatar == null) return null

    return KugouUserDetail(
        nickname = nickname,
        avatarUrl = avatar,
        userid = text("userid", "userId", "id"),
        level = intOrNull(data["level"])
    )
}

/**
 * 酷狗用户资料（昵称 / 头像）仓库（1:1 移植自 Sonify）。
 * 数据链：`/user/detail` → [parseKugouUserDetail] → [KugouProfileState]（可观察 + MMKV 按账号持久）。
 */
object KugouProfileRepository {

    private const val TAG = "KugouProfileRepository"
    private const val TTL_MS = 10 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var loadedAt = 0L
    private var loadedUserid: String? = null
    private var loadJob: CompletableDeferred<Unit>? = null

    /** 拉取并写入资料。失败返回 null（保留旧值，界面上"旧但正确"好过跳成字母）。 */
    suspend fun refreshProfile(): KugouUserDetail? {
        val uid = KugouApiService.userid ?: return null
        val detail = withContext(Dispatchers.IO) {
            KugouApiService.getInstance().getUserDetail()
                .getOrNull()
                ?.let { json -> runCatching { parseKugouUserDetail(toPlainAny(json) as Map<*, *>) }.getOrNull() }
        }
        if (detail != null) {
            withContext(Dispatchers.Main) {
                KugouProfileState.update(detail)
                loadedAt = System.currentTimeMillis()
                loadedUserid = uid
            }
            Log.d(TAG, "profile loaded uid=$uid hasAvatar=${detail.avatarUrl != null} nickname=${detail.nickname}")
        } else {
            Log.d(TAG, "profile unavailable uid=$uid")
        }
        return detail
    }

    /** 进页调用。TTL 内且同账号不重复请求；账号切换时强制重拉。fire-and-forget。 */
    fun ensureLoaded(force: Boolean = false) {
        if (!KugouApiService.isLoggedIn()) return
        val uid = KugouApiService.userid ?: return
        if (loadedUserid != null && loadedUserid != uid) {
            KugouProfileState.onAccountResolved(uid)
            loadedAt = 0
            loadedUserid = null
        }
        if (!force && loadedUserid == uid && System.currentTimeMillis() - loadedAt < TTL_MS) return
        synchronized(this) {
            loadJob ?: CompletableDeferred<Unit>().also { deferred ->
                loadJob = deferred
                scope.launch {
                    try { refreshProfile() } finally {
                        synchronized(this@KugouProfileRepository) { loadJob = null }
                        deferred.complete(Unit)
                    }
                }
            }
        }
    }

    /** 账号切换 / 登出时重置内存态（MMKV 按账号保留）。 */
    fun reset() {
        loadedAt = 0
        loadedUserid = null
    }
}
