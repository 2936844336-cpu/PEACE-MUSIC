package com.peace.nativeapp.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 会员音源优先级解析器（2026-12-18）。
 *
 * 策略（用户确认）：
 *  1) 本平台优先：歌来自哪个平台、且用户有该平台会员 → 用该平台官方接口按 ID 精确取址（最稳、不串歌）。
 *  2) 降级兜底：本平台无会员或取不到 → 按优先级 [QQ绿钻 > 酷狗 > 网易云] 依次尝试
 *     （酷狗与 QQ 同属腾讯曲库、歌曲一致，优先平替；网易云无周杰伦等版权会出翻唱，排最后），
 *     对每个候选平台用「歌名 + 歌手」搜索，歌手严格一致才替换取址（避免翻唱/现场版串音）。
 *  3) 都没有 → 返回 null，由上层给出可操作提示。
 *
 * 会员判定：
 *  - QQ 绿钻：服务端 api/me 的 platforms.qq.vipType>0（QQ 无本机登录，凭证在服务端）
 *  - 网易云：本机 NeteaseLocalApi 的 vipType>0
 *  - 酷狗概念：本机 KugouApiService.hasVipToken()
 * 所有判定失败都安全降级，不抛异常。
 */
object VipFallbackResolver {
    private const val TAG = "VipFallback"

    /**
     * 可用音源平台优先级：绿钻 > 网易云 > 酷狗。
     *
     * 判定放宽为「本机已登录」而非「必须检测到会员标志」：
     *  - 网易云 vipType 在部分登录方式（导入 Cookie / 扫码后未刷新资料）下会是 0，
     *    但用户实际是黑胶会员，eapi 取址接口带登录 Cookie 仍能拿到完整版；
     *  - 酷狗 hasVipToken 在冷启动续期完成前可能短暂为 false，但已登录态下 so 会自动续期取址。
     * 因此只要「已登录」就加入候选，能否取到 VIP 地址交给实际取址接口决定——
     * 取不到就自然返回 null 继续下一个平台，不会播错也不会卡住。
     */
    private suspend fun memberPlatforms(): List<String> = withContext(Dispatchers.IO) {
        val out = ArrayList<String>()
        // QQ（服务端凭证）：绿钻优先；只登录未开绿钻也可尝试（服务端可能给试听地址）
        runCatching {
            val me = ApiClient.me()
            val qq = me.platforms["qq"]
            if (qq != null && qq.loggedIn) out.add("qq")
        }
        // 酷狗概念版（本机已登录）—— 放在网易云前面：
        // 用户策略：酷狗和 QQ 同属腾讯曲库、歌曲完全一致，QQ 取不到时走酷狗就是同曲库平替；
        // 而网易云没有周杰伦等版权，会从网易云搜到翻唱。故兜底一律优先酷狗，绝不先走网易云。
        runCatching {
            if (yos.music.player.native.KugouApiService.isLoggedIn()) out.add("kugou")
        }
        // 网易云（本机已登录）—— 最后兜底
        runCatching {
            if (NeteaseLocalApi.isLoggedIn()) out.add("ncm")
        }
        out.distinct()
    }

    /**
     * 按会员优先级解析可播放 URL。
     * @param song 目标歌曲（含 name/artists；songId 为本平台 ID）
     * @param level 目标音质档位 key
     * @return 可播放 URL，或 null
     */
    suspend fun resolve(song: Song, level: String): String? =
        resolveWithSource(song, level, emptySet()).first

    /**
     * 智能换源（播放失败时调用，对齐 Alive 的 smart_source_switch）：
     * 按 VIP 可用性优先级，为同一首歌换一个「没有试过」的平台音源。
     *
     * @param song 目标歌曲
     * @param level 音质档位 key
     * @param skipPlatforms 已经试过/失败的平台（smartSwitchTried），不再重复
     * @return Pair(url, platform) —— url 非空表示换源成功，platform 为实际命中的平台；
     *         url 为空表示所有可用源都试过了，应交给上层跳过这首歌。
     */
    suspend fun resolveWithSource(
        song: Song,
        level: String,
        skipPlatforms: Set<String>
    ): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val members = memberPlatforms().filter { it !in skipPlatforms }
        if (members.isEmpty()) return@withContext null to null
        Log.d(TAG, "switchSource members=${members.joinToString()} skip=${skipPlatforms.joinToString()} song=${song.name}")

        // 1) 本平台优先：来源平台正好有会员且未试过 → 用本平台 ID 精确取址
        if (song.platform in members) {
            val direct = resolveById(song.platform, song, level)
            if (!direct.isNullOrEmpty()) {
                Log.d(TAG, "native platform hit: ${song.platform} -> ${song.name}")
                return@withContext direct to song.platform
            }
        }

        // 2) 降级：按会员优先级，用歌名+歌手搜索，歌手严格一致才取址
        for (plat in members) {
            if (plat == song.platform) continue // 本平台已在步骤1试过
            val url = resolveBySearch(plat, song, level)
            if (!url.isNullOrEmpty()) {
                Log.d(TAG, "fallback to $plat -> ${song.name}")
                return@withContext url to plat
            }
        }
        null to null
    }

    /** 用本平台 ID 精确取址（不搜索、不换歌）。 */
    private suspend fun resolveById(platform: String, song: Song, level: String): String? = when (platform) {
        "kugou" -> {
            val hash = song.songId.split("|")[0]
            if (hash.isBlank()) null
            else runCatching {
                yos.music.player.native.KugouApiService.resolvePlayUrl(hash, kgLevel(level))
            }.getOrNull()
        }
        "ncm" -> {
            val id = song.songId.toLongOrNull() ?: song.id
            if (id == null || id <= 0) null
            else runCatching { NeteaseLocalApi.songUrl(listOf(id), ncmLevel(level)) }.getOrNull()
        }
        "qq" -> runCatching {
            ApiClient.play("qq", song.songId, song.name, song.artistText, level)?.url
        }.getOrNull()
        else -> null
    }

    /**
     * 按歌名+歌手搜索目标平台同曲并取址。
     * 匹配两级：①歌名一致 且 歌手严格一致（最优，不串音）；
     * ②仅歌名完全一致（兜底，兼容跨平台歌手别名/feat 标注差异，优先保证能听）。
     * query 只用「歌名 + 第一位歌手」——artistText 用 " / " 拼全歌手会让搜索命中率骤降。
     */
    private suspend fun resolveBySearch(platform: String, song: Song, level: String): String? {
        val firstArtist = song.artists.firstOrNull().orEmpty()
        val query = if (firstArtist.isNotBlank()) "${song.name} $firstArtist" else song.name
        return when (platform) {
            "ncm" -> {
                var found = runCatching { NeteaseLocalApi.search(query, 20) }.getOrNull().orEmpty()
                if (found.isEmpty() && song.name.isNotBlank()) {
                    found = runCatching { NeteaseLocalApi.search(song.name, 20) }.getOrNull().orEmpty()
                }
                // ①严格：歌名一致 + 歌手一致
                var hit = found.firstOrNull { artistStrictMatch(song, it.artists) && nameLooseMatch(song.name, it.name) }
                // ②兜底：歌名完全一致
                if (hit == null) hit = found.firstOrNull { nameExactMatch(song.name, it.name) }
                if (hit == null) return null
                runCatching { NeteaseLocalApi.songUrl(listOf(hit.id), ncmLevel(level)) }.getOrNull()
            }
            "kugou" -> {
                var root = runCatching {
                    yos.music.player.native.KugouApiService.getInstance().searchSongs(query, 1, 20).getOrNull()
                }.getOrNull()
                if (root == null || root.optJSONObject("data")?.optJSONArray("lists")?.length() == 0) {
                    root = runCatching {
                        yos.music.player.native.KugouApiService.getInstance().searchSongs(song.name, 1, 20).getOrNull()
                    }.getOrNull()
                }
                val arr = root?.optJSONObject("data")?.optJSONArray("lists") ?: return null
                // ①严格
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val nm = o.optString("SongName", o.optString("songname", ""))
                    val singer = o.optString("SingerName", o.optString("singer", ""))
                    val hash = o.optString("FileHash", o.optString("hash", ""))
                    if (hash.isBlank() || !nameLooseMatch(song.name, nm)) continue
                    if (!artistStrictMatch(song, listOf(singer))) continue
                    val url = runCatching {
                        yos.music.player.native.KugouApiService.resolvePlayUrl(hash, kgLevel(level))
                    }.getOrNull()
                    if (!url.isNullOrEmpty()) return url
                }
                // ②兜底：歌名完全一致
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val nm = o.optString("SongName", o.optString("songname", ""))
                    val hash = o.optString("FileHash", o.optString("hash", ""))
                    if (hash.isBlank() || !nameExactMatch(song.name, nm)) continue
                    val url = runCatching {
                        yos.music.player.native.KugouApiService.resolvePlayUrl(hash, kgLevel(level))
                    }.getOrNull()
                    if (!url.isNullOrEmpty()) return url
                }
                null
            }
            "qq" -> {
                var found = runCatching { ApiClient.search(query, "qq", 20) }.getOrNull().orEmpty()
                if (found.isEmpty() && song.name.isNotBlank()) {
                    found = runCatching { ApiClient.search(song.name, "qq", 20) }.getOrNull().orEmpty()
                }
                var hit = found.firstOrNull { artistStrictMatch(song, it.artists) && nameLooseMatch(song.name, it.name) }
                if (hit == null) hit = found.firstOrNull { nameExactMatch(song.name, it.name) }
                if (hit == null) return null
                runCatching {
                    ApiClient.play("qq", hit.songId, hit.name, hit.artistText, level)?.url
                }.getOrNull()
            }
            else -> null
        }
    }

    /** 歌名完全一致（归一化后），用于兜底匹配。 */
    private fun nameExactMatch(a: String, b: String): Boolean {
        val na = norm(a); val nb = norm(b)
        return na.isNotBlank() && na == nb
    }

    /** 歌手严格一致：归一化后，目标歌手集合里至少有一个与原曲任一歌手完全相同。 */
    private fun artistStrictMatch(song: Song, candidates: List<String>): Boolean {
        val orig = song.artists.map { norm(it) }.filter { it.isNotBlank() }
        if (orig.isEmpty()) return false
        return candidates.any { c -> norm(c).let { n -> n.isNotBlank() && orig.contains(n) } }
    }

    private fun norm(s: String): String = s.trim()
        .replace(Regex("[（(].*?[)）]"), "")
        .replace(" ", "").replace("　", "")
        .lowercase()

    /** 歌名匹配：完全一致，或去掉括号后缀/空格后一致（允许"(原唱xxx)""(Live)"等后缀差异）。 */
    private fun nameLooseMatch(a: String, b: String): Boolean {
        val na = norm(a); val nb = norm(b)
        if (na == nb) return true
        // 去掉尾部括号内容再比（如「晴天 (原唱 周杰伦)」→「晴天」）
        val ca = na.replace(Regex("[（(].*?[)）]$"), "")
        val cb = nb.replace(Regex("[（(].*?[)）]$"), "")
        return ca.isNotBlank() && ca == cb
    }

    private fun kgLevel(level: String): String = when (level) {
        "flac", "lossless", "hires", "jymaster", "master", "atmos", "sky", "luxury" -> "flac"
        "320", "exhigh" -> "320"
        else -> "128"
    }

    private fun ncmLevel(level: String): String = when (level) {
        "jymaster", "master", "atmos", "sky", "luxury" -> "jymaster"
        "hires", "hres" -> "hires"
        "flac", "lossless" -> "lossless"
        "320", "exhigh" -> "exhigh"
        else -> "standard"
    }
}
