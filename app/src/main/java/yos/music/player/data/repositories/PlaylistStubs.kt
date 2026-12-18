package yos.music.player.data.repositories

/** PEACE 移植适配 stub：歌单变更相关，登录策略不需要。 */
class KugouRepository {
    class KugouPlayBlockedException : Exception("播放被拦截")
}
class PlaylistMutationUnknownException(msg: String) : Exception(msg)
enum class PlaylistBusinessOutcome { SUCCESS, FAILURE, UNKNOWN }
fun playlistBusinessOutcome(map: Map<*, *>): PlaylistBusinessOutcome {
    val code = map["code"] ?: return PlaylistBusinessOutcome.UNKNOWN
    val n = (code as? Number)?.toInt() ?: runCatching { code.toString().toInt() }.getOrNull() ?: return PlaylistBusinessOutcome.UNKNOWN
    return if (n in 200..299) PlaylistBusinessOutcome.SUCCESS else PlaylistBusinessOutcome.FAILURE
}
