package com.peace.nativeapp.data

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

/** 歌曲模型（对齐服务器 /api/search、/api/hot 返回结构） */
@JsonClass(generateAdapter = true)
data class Song(
    @Json(name = "platform") val platform: String = "qq",
    @Json(name = "songId") val songId: String = "",
    @Json(name = "mid") val mid: String? = null,
    @Json(name = "id") val id: Long? = null,
    @Json(name = "name") val name: String = "",
    @Json(name = "artists") val artists: List<String> = emptyList(),
    @Json(name = "album") val album: String = "",
    @Json(name = "albumId") val albumId: String? = null,
    @Json(name = "cover") val cover: String = "",
    @Json(name = "duration") val duration: Long = 0,
    @Json(name = "fee") val fee: Int = 0,
    @Json(name = "mv") val mv: Int = 0,
    @Json(name = "localUri") val localUri: String = "",     // 本地音乐文件 URI（非空=本地播放，走文件直读）
    @Json(name = "localLyric") val localLyric: String = ""  // 本地音乐联网补全的歌词（LRC）
) {
    val artistText: String get() = artists.joinToString(" / ")
    val key: String get() = "$platform:$songId"
    val isLocal: Boolean get() = localUri.isNotEmpty()
}

/** 通用 API 返回 */
@JsonClass(generateAdapter = true)
data class ApiResult<T>(
    @Json(name = "code") val code: Int = -1,
    @Json(name = "items") val items: List<T>? = null,
    @Json(name = "error") val error: String? = null
)

/** /api/play 返回 */
@JsonClass(generateAdapter = true)
data class PlayResult(
    @Json(name = "url") val url: String? = null,
    @Json(name = "level") val level: String? = null,
    @Json(name = "type") val type: String? = null,
    @Json(name = "size") val size: Long = 0L,
    @Json(name = "levelLabel") val levelLabel: String? = null,
    @Json(name = "format") val format: String? = null,
    @Json(name = "cover") val cover: String? = null,
    @Json(name = "error") val error: String? = null
)

/** 平台 */
object Platforms {
    const val QQ = "qq"
    const val NETEASE = "ncm"
    const val KUWO = "kuwo"
    const val KUGOU = "kugou"
    const val MIGU = "migu"
    const val JOOX = "joox"
    val ALL = listOf(QQ, NETEASE, KUWO, KUGOU, MIGU, JOOX)
    val NAMES = mapOf(
        QQ to "QQ音乐", NETEASE to "网易云", KUWO to "酷我",
        KUGOU to "酷狗", MIGU to "咪咕", JOOX to "JOOX"
    )
}

/** 歌单（api/playlists） */
data class Playlist(
    val id: String = "",
    val name: String = "",
    val cover: String = "",
    val count: Int = 0,
    val trackCount: Int = 0,
    val creator: String = "",
    val platform: String = "ncm",
    val pinned: Boolean = false
) {
    val trackNum: Int get() = if (count > 0) count else trackCount
    val platformName: String get() = when (platform) {
        "qq" -> "QQ音乐"
        "kugou" -> "酷狗概念版"
        else -> "网易云"
    }
}

/** 账户信息（api/me） */
data class MeInfo(
    val username: String = "",
    val nickname: String = "",
    val avatar: String = "",
    val isRoot: Boolean = false,
    val platforms: Map<String, PlatformLogin> = emptyMap()
)

data class PlatformLogin(
    val loggedIn: Boolean = false,
    val nickname: String = "",
    val avatar: String = "",
    val vipType: Int = 0
)

/** 版本信息（api/version） */
data class VersionInfo(
    val version: String = "",
    val codeNum: Int = 0,
    val size: Long = 0,
    val url: String = "",
    val changelog: String = "",
    val force: Boolean = false,
    val ts: Long = 0
)

/** 评论（网易云 api/comments） */
data class Comment(
    val commentId: String = "",
    val user: String = "云村民",
    val avatar: String = "",
    val content: String = "",
    val time: Long = 0,
    val likedCount: Int = 0,
    val isVip: Boolean = false,
    val replyContent: String = "",
    val replyUser: String = ""
)
