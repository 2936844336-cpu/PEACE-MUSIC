package com.peace.nativeapp.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel : ViewModel() {
    private val _hotSongs = MutableStateFlow<List<Song>>(emptyList())
    val hotSongs: StateFlow<List<Song>> = _hotSongs.asStateFlow()

    private val _recSections = MutableStateFlow<List<Pair<String, List<Song>>>>(emptyList())
    val recSections: StateFlow<List<Pair<String, List<Song>>>> = _recSections.asStateFlow()

    private val _loggedIn = MutableStateFlow(false)
    val loggedIn: StateFlow<Boolean> = _loggedIn.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Song>>(emptyList())
    val searchResults: StateFlow<List<Song>> = _searchResults.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _currentSong = MutableStateFlow<Song?>(null)
    val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()

    private val _playing = MutableStateFlow(false)
    val playing: StateFlow<Boolean> = _playing.asStateFlow()

    private val _playUrl = MutableStateFlow<String?>(null)
    val playUrl: StateFlow<String?> = _playUrl.asStateFlow()

    // 当前歌曲歌词（逐字）
    private val _lyrics = MutableStateFlow<List<com.peace.nativeapp.data.LyricLine>>(emptyList())
    val lyrics: StateFlow<List<com.peace.nativeapp.data.LyricLine>> = _lyrics.asStateFlow()
    // 歌词请求序号：快速切歌时只接受最后一次请求的结果，防止旧歌歌词覆盖新歌
    private var lyricReqSeq = 0

    /**
     * 统一歌词加载：每首歌初次播放都向服务器请求，带序号防止并发竞态覆盖。
     * 优先 yrc 逐字、回退 lrc 整行，翻译 tlyric 一并解析（对齐网页端）。
     * 支持传 platform 强制不走某些平台内部缓存；name 为空直接清空。
     */
    private fun loadLyric(song: com.peace.nativeapp.data.Song) {
        val seq = ++lyricReqSeq
        if (song.name.isBlank()) { _lyrics.value = emptyList(); return }
        // 本地音乐：用联网补全时缓存的歌词（LRC），不再重复请求服务器
        if (song.isLocal && song.localLyric.isNotBlank()) {
            _lyrics.value = com.peace.nativeapp.data.LyricParser.parse(song.localLyric)
            return
        }
        val forceCloud = AppSettings.forceCloudRomaji  // 强制云端音源：只用服务器音译，废弃本地转换
        viewModelScope.launch {
            val cacheKey = com.peace.nativeapp.data.LyricCache.key(song.name, song.platform, song.songId, song.artistText)
            val pureName = song.name.replace(Regex("""[（(【][^）)】]*[）)】]"""), "").trim()
            // 判断歌词是否为日文（含假名）——决定是否需要 roma
            fun isJapanese(yrc: String) = yrc.contains(Regex("[ぁ-んァ-ン]"))

            // 1) 读本地缓存
            var data = com.peace.nativeapp.data.LyricCache.get(cacheKey)

            // 2) 缓存不存在，或缓存的日文歌词(yrc或lrc)没有 roma → 联网（重新）下载完整数据
            val cachedRaw = data?.let { if (it.yrc.isNotBlank()) it.yrc else it.lrc } ?: ""
            val needFetch = data == null || (isJapanese(cachedRaw) && data.roma.isBlank())
            if (needFetch) {
                // 关键：先用歌曲【原本的 platform+songId】请求。
                // 这样服务器能拿精确 songId 直接调网易云拿 romalrc（无需靠歌名/歌手模糊搜，成功率最高）。
                // 搜索结果/首页推荐里网易云音源的歌，靠这一步才能拿到网易云罗马音。
                var fetched = ApiClient.lyric(song.name, song.platform, song.songId, song.artistText)
                if (seq != lyricReqSeq) return@launch
                // 没歌词 → 纯歌名+QQ 再试
                if (fetched.yrc.isBlank() && fetched.lrc.isBlank()) {
                    fetched = ApiClient.lyric(pureName.ifBlank { song.name }, "qq", "", song.artistText)
                    if (seq != lyricReqSeq) return@launch
                }
                // 有歌词但日文没 roma → 用纯歌名+QQ 再取一次（服务器会补网易云 roma）
                if (isJapanese(if (fetched.yrc.isNotBlank()) fetched.yrc else fetched.lrc) && fetched.roma.isBlank() && pureName.length >= 2) {
                    val retry = ApiClient.lyric(pureName, "qq", "", song.artistText)
                    if (seq != lyricReqSeq) return@launch
                    if (retry.roma.isNotBlank()) fetched = fetched.copy(roma = retry.roma)
                }
                data = fetched
                com.peace.nativeapp.data.LyricCache.save(cacheKey, data)
            }

            // 缓存命中不再二次联网补 roma（避免"先 QQ 后网易云"闪一下）：
            // 缓存版本已升级 v3，里面存的就是服务器返回的最终数据（外语歌已含网易云 roma）。

            val raw = if (data.yrc.isNotBlank()) data.yrc else data.lrc
            // 允许本地兜底：forceCloud 关时一定用；forceCloud 开但云端 roma 也确实拿不到时，
            // 仍让本地转换兜底，避免"啥罗马音都没有"（用户诉求优先看到罗马音）。
            val allowLocal = !forceCloud || data.roma.isBlank()
            val parsed = com.peace.nativeapp.data.LyricParser.parse(raw, data.tlyric, data.roma, allowLocalRomaji = allowLocal)
            _lyrics.value = parsed
            // 同步给播放控制器，供锁屏歌词按播放进度推送当前行
            com.peace.nativeapp.player.PlayerController.setLockLyricData(parsed, song)
        }
    }

    fun refreshCurrentLyric() {
        _currentSong.value?.let { loadLyric(it) }
    }

    /**
     * 按目标档位解析可播放 URL，逐级降级（母带→高解析→无损→高品→标准）。
     * 返回 Pair(url, 实际档位key)；成功后把实际档位同步到 _qualityLevel，
     * 让播放页音质徽标显示真实播放的档位（而非用户原本选的、可能不存在的档位）。
     */
    private suspend fun resolvePlayable(song: com.peace.nativeapp.data.Song): Pair<String, String> {
        // 本地音乐：直接返回文件 URI，不走网络音源解析
        if (song.isLocal) return song.localUri to "local"
        val desired = _qualityLevel.value
        for (key in com.peace.nativeapp.ui.qualityFallbackOrder(desired)) {
            val level = com.peace.nativeapp.ui.qualityLevelFor(key, song.platform)
            val result = try {
                ApiClient.play(song.platform, song.songId, song.name, song.artistText, level)
            } catch (e: Exception) { null }
            if (!result?.url.isNullOrEmpty()) {
                // 降级后同步真实档位 → UI 显示无损/高品等实际播放档位
                if (key != _qualityLevel.value) {
                    _qualityLevel.value = key
                    AppSettings.currentQualityLevel = key
                }
                return result!!.url!! to key
            }
        }
        return "" to desired
    }

    // 当前播放音质档位（level），切换后请求服务器重播
    private val _qualityLevel = MutableStateFlow(AppSettings.currentQualityLevel)
    val qualityLevel: StateFlow<String> = _qualityLevel.asStateFlow()

    // 实时音质检测徽标（如 192kHz/24bit · FLAC）：从音频流头部真实解析，非写死
    private val _audioBadge = MutableStateFlow("")
    val audioBadge: StateFlow<String> = _audioBadge.asStateFlow()

    /** 探测播放 URL 的真实音频参数并更新徽标 */
    private fun probeAudio(url: String, song: com.peace.nativeapp.data.Song, force: Boolean = false) {
        if (url.isEmpty()) return
        val key = song.platform + ":" + song.name
        if (force) {
            // 切换音质后强制重新探测：清掉旧缓存，立即显示"检测中"
            AudioProbe.clear(key)
            _audioBadge.value = "检测中…"
        } else {
            // 先显示缓存，再异步刷新
            AudioProbe.cached(key)?.badge()?.let { if (it.isNotEmpty()) _audioBadge.value = it }
        }
        viewModelScope.launch {
            val info = AudioProbe.probe(url, key)
            val badge = info.badge()
            if (badge.isNotEmpty()) _audioBadge.value = badge
        }
    }

    // 全屏歌词字号（sp）
    private val _lyricSize = MutableStateFlow(AppSettings.lyricSize)
    val lyricSize: StateFlow<Int> = _lyricSize.asStateFlow()

    private val _currentView = MutableStateFlow("home")
    val currentView: StateFlow<String> = _currentView.asStateFlow()

    private val _playerVisible = MutableStateFlow(false)
    val playerVisible: StateFlow<Boolean> = _playerVisible.asStateFlow()

    // 新发现榜单
    private val _charts = MutableStateFlow<List<Triple<String, String, List<Song>>>>(emptyList())
    val charts: StateFlow<List<Triple<String, String, List<Song>>>> = _charts.asStateFlow()
    // 首页精选歌单（网易云官方精选歌单广场，真实数据）
    private val _featuredPlaylists = MutableStateFlow<List<com.peace.nativeapp.data.Playlist>>(emptyList())
    val featuredPlaylists: StateFlow<List<com.peace.nativeapp.data.Playlist>> = _featuredPlaylists.asStateFlow()
    // 首页实时榜单（倾听 /api/charts，QQ+网易云混合）
    private val _realtimeCharts = MutableStateFlow<List<com.peace.nativeapp.data.RealtimeChart>>(emptyList())
    val realtimeCharts: StateFlow<List<com.peace.nativeapp.data.RealtimeChart>> = _realtimeCharts.asStateFlow()
    // 首页专属精选推荐（网易云"私人漫游"精选歌单，真实数据）
    private val _vipRecommend = MutableStateFlow<List<Song>>(emptyList())
    val vipRecommend: StateFlow<List<Song>> = _vipRecommend.asStateFlow()
    // 首页新歌精选（网易云新歌榜 3779629，真实新歌）
    private val _newSongs = MutableStateFlow<List<Song>>(emptyList())
    val newSongs: StateFlow<List<Song>> = _newSongs.asStateFlow()
    // 首页本周新发行（网易云原创歌曲榜 2250011882，真实新发行）
    private val _newAlbums = MutableStateFlow<List<Song>>(emptyList())
    val newAlbums: StateFlow<List<Song>> = _newAlbums.asStateFlow()
    // 资料库
    private val _favorites = MutableStateFlow<List<Song>>(emptyList())
    val favorites: StateFlow<List<Song>> = _favorites.asStateFlow()
    /** 收藏变动版本号：星星点击同步成功后 +1，供播放页星星监听刷新 + 资料库实时重拉 */
    private val _favEpoch = MutableStateFlow(0)
    val favEpoch: StateFlow<Int> = _favEpoch.asStateFlow()

    fun isFavorite(song: Song): Boolean = _favorites.value.any { it.key == song.key }

    /** 切换收藏：请求网页同步（POST/DELETE），成功后本地集合即时更新并重拉资料库 */
    fun toggleFavorite(song: Song, onDone: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val wasFav = isFavorite(song)
            val ok = if (wasFav) ApiClient.favoriteRemove(song) else ApiClient.favoriteAdd(song)
            if (ok) {
                val next = _favorites.value.toMutableList()
                if (wasFav) next.removeAll { it.key == song.key }
                else if (next.none { it.key == song.key }) next.add(0, song)
                _favorites.value = next
                _favEpoch.value++
                // 后台重拉，保证与网页端完全一致（网页新加的歌也能同步到 App）
                launch { _favorites.value = ApiClient.favorites() }
            }
            onDone?.invoke(ok)
        }
    }
    private val _history = MutableStateFlow<List<Song>>(emptyList())
    val history: StateFlow<List<Song>> = _history.asStateFlow()

    // 私人电台当前播放的电台索引（-1=无）：提到 VM 层持久化，切 tab/页面重建后播放态不丢
    private val _fmPlayingStation = MutableStateFlow(-1)
    val fmPlayingStation: StateFlow<Int> = _fmPlayingStation.asStateFlow()
    fun setFmPlayingStation(i: Int) { _fmPlayingStation.value = i }
    // 当前账户信息
    private val _me = MutableStateFlow<MeInfo>(MeInfo())
    val me: StateFlow<MeInfo> = _me.asStateFlow()
    fun loadMe() { viewModelScope.launch { _me.value = ApiClient.me() } }

    /**
     * 智能音效：按当前歌曲曲风/类型自动匹配 EQ 并真正应用。
     * 抽成独立函数供点歌/切歌/恢复播放三处调用，避免被 currentSong 提前设置而跳过。
     */
    private fun applySmartEq(song: com.peace.nativeapp.data.Song) {
        if (!AppSettings.smartEq) return
        val match = com.peace.nativeapp.player.EqEngine.autoMatch(song.name, song.artistText)
        if (match.isNotEmpty()) {
            AppSettings.eqPreset = match              // 同步可观察状态 → 三点菜单/音效界面实时更新
            com.peace.nativeapp.player.PlayerController.setEq(match)  // 真正作用到 AudioSession
        }
    }

    // 我的歌单
    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    // 艺人头像缓存（名字->URL）
    private val _artistAvatars = MutableStateFlow<Map<String, String>>(emptyMap())
    val artistAvatars: StateFlow<Map<String, String>> = _artistAvatars.asStateFlow()

    /** 从收藏+历史聚合艺人（按歌曲数排序） */
    fun artists(): List<Pair<String, Int>> {
        val map = mutableMapOf<String, Int>()
        (favorites.value + history.value).distinctBy { it.key }.forEach { song ->
            song.artists.forEach { a -> map[a] = (map[a] ?: 0) + 1 }
        }
        return map.entries.sortedByDescending { it.value }.map { it.key to it.value }
    }

    fun loadArtistAvatar(name: String) {
        if (_artistAvatars.value.containsKey(name)) return
        viewModelScope.launch {
            val url = ApiClient.artistAvatar(name) ?: return@launch
            _artistAvatars.value = _artistAvatars.value + (name to url)
        }
    }

    /**
     * 资料库专用二级页：null / "playlists"(我的歌单) / "artists" / "albums" /
     * "recs"(专属推荐) / "local"(本地音乐) / "allplaylists"(全部歌单)
     */
    private val _libPage = MutableStateFlow<String?>(null)
    val libPage: StateFlow<String?> = _libPage.asStateFlow()
    fun openLibPage(page: String) { _libPage.value = page }
    fun closeLibPage() { _libPage.value = null }

    // 二级页: null=无, 否则 title+subtitle+songs
    private val _detailPage = MutableStateFlow<Triple<String, String, List<Song>>?>(null)
    val detailPage: StateFlow<Triple<String, String, List<Song>>?> = _detailPage.asStateFlow()
    // 艺人页：名字 + 该艺人歌曲（api/search 聚合）
    private val _artistPage = MutableStateFlow<Pair<String, List<Song>>?>(null)
    val artistPage: StateFlow<Pair<String, List<Song>>?> = _artistPage.asStateFlow()
    // 专辑页：专辑名 + 艺人名 + 歌曲（api/album）
    private val _albumPage = MutableStateFlow<Triple<String, String, List<Song>>?>(null)
    val albumPage: StateFlow<Triple<String, String, List<Song>>?> = _albumPage.asStateFlow()

    fun openArtist(name: String, platform: String = "qq") {
        // 立即占位打开（零延迟、层级立刻在最上），后台加载作品再填充
        _artistPage.value = name to emptyList()
        viewModelScope.launch {
            val all = ApiClient.search(name, platform, 80)
            val songs = all.filter { it.artists.any { a -> a == name || a.contains(name) || name.contains(a) } }
                .ifEmpty { all }
            if (_artistPage.value?.first == name) _artistPage.value = name to songs
        }
    }
    fun closeArtist() { _artistPage.value = null }

    fun openAlbum(album: String, artist: String, platform: String = "qq", albumId: String = "") {
        // 立即占位打开
        _albumPage.value = Triple(album, artist, emptyList())
        viewModelScope.launch {
            var songs = if (albumId.isNotEmpty()) ApiClient.albumDetail(platform, albumId) else emptyList()
            if (songs.isEmpty()) {
                songs = ApiClient.search(album, platform, 60).filter { it.album == album }.ifEmpty {
                    ApiClient.search(album, platform, 60)
                }
            }
            if (_albumPage.value?.first == album) _albumPage.value = Triple(album, artist, songs)
        }
    }
    fun closeAlbum() { _albumPage.value = null }

    /** 序列化当前歌曲到 SharedPreferences（重启后恢复迷你播放器显示）。 */
    private fun persistCurrentSong(song: Song?) {
        try {
            if (song == null) { AppSettings.lastSongJson = ""; return }
            val o = org.json.JSONObject()
            o.put("platform", song.platform); o.put("songId", song.songId)
            o.put("mid", song.mid ?: ""); o.put("name", song.name)
            o.put("artists", org.json.JSONArray(song.artists))
            o.put("album", song.album); o.put("albumId", song.albumId ?: "")
            o.put("cover", song.cover); o.put("duration", song.duration)
            o.put("fee", song.fee); o.put("mv", song.mv)
            AppSettings.lastSongJson = o.toString()
        } catch (_: Exception) {}
    }

    /** 从 SharedPreferences 恢复上次歌曲（只恢复显示，不自动播放）。 */
    private fun restoreLastSong(): Song? = try {
        val json = AppSettings.lastSongJson
        if (json.isEmpty()) null else {
            val o = org.json.JSONObject(json)
            val arr = o.optJSONArray("artists")
            val artists = if (arr != null) (0 until arr.length()).map { arr.optString(it) } else emptyList()
            Song(
                platform = o.optString("platform", "qq"),
                songId = o.optString("songId", ""),
                mid = o.optString("mid", "").takeIf { it.isNotEmpty() },
                name = o.optString("name", ""),
                artists = artists,
                album = o.optString("album", ""),
                albumId = o.optString("albumId", "").takeIf { it.isNotEmpty() },
                cover = o.optString("cover", ""),
                duration = o.optLong("duration", 0),
                fee = o.optInt("fee", 0),
                mv = o.optInt("mv", 0),
            ).takeIf { it.key.isNotBlank() && it.key != ":" }
        }
    } catch (_: Exception) { null }

    init {
        // App 启动时按当前网络（WLAN/移动数据）应用默认音质档位（全平台通用）。
        // 之后用户手动切换的档位会保持，直到下次启动或再次修改默认音质。
        _qualityLevel.value = AppSettings.applyDefaultQualityByNetwork()
        // App 重启后恢复上次播放歌曲的显示 + 静默准备好播放源（迷你播放器不再空白，
        // 且点播放按钮能立即续播；不自动出声）。
        restoreLastSong()?.let { s ->
            _currentSong.value = s
            // 恢复的歌曲也要立刻向服务器请求歌词，否则播放页一直“暂无歌词”
            loadLyric(s)
            // 恢复时也应用智能音效
            applySmartEq(s)
            viewModelScope.launch {
                // 解析可播放 URL（自动降级），预置媒体项但不播放。
                com.peace.nativeapp.player.PlayerController.prepareQueuePaused(listOf(s), 0) { song ->
                    resolvePlayable(song).first.ifEmpty { null }
                }
            }
        }
        // 切歌时同步当前歌曲 + 歌词（通知/灵动岛/播放页共用状态源）
        viewModelScope.launch {
            com.peace.nativeapp.player.PlayerController.currentIndex.collect { idx ->
                val list = com.peace.nativeapp.player.PlayerController.queue.value
                if (idx in list.indices) {
                    val s = list[idx]
                    if (_currentSong.value?.key != s.key) {
                        _currentSong.value = s
                        persistCurrentSong(s)
                        // 每次切到新歌都向服务器请求歌词（带序号防旧结果覆盖）
                        loadLyric(s)
                        // 智能音效：按当前歌曲曲风自动匹配 EQ
                        applySmartEq(s)
                    }
                }
            }
        }
        // 1) 先用本地缓存秒开（网页端同款：缓存优先、后台刷新）
        _hotSongs.value = ApiClient.cachedHot()
        _recSections.value = ApiClient.cachedRecommend()
        _favorites.value = ApiClient.cachedFavorites()
        _history.value = ApiClient.cachedHistory()
        _loggedIn.value = ApiClient.token.isNotEmpty()

        // 2) 后台刷新登录态 + 数据（不再内置任何账号；未登录也能看首页公开内容）
        viewModelScope.launch {
            loadHot()
            loadRecommend()
            loadLibrary()
            loadCharts()
            loadPlaylists()
            if (ApiClient.token.isNotEmpty()) loadMe()
        }
    }

    /** 用指定 token 完成登录：持久化、刷新登录态与全部用户数据 */
    fun applyLogin(token: String) {
        ApiClient.token = token
        _loggedIn.value = true
        viewModelScope.launch {
            loadMe()
            loadRecommend()
            loadLibrary()
            loadPlaylists()
        }
    }

    /** 退出登录：清 token 与本地用户态，清空列表 */
    fun logout() {
        ApiClient.logout()
        _loggedIn.value = false
        _me.value = com.peace.nativeapp.data.MeInfo()
        _favorites.value = emptyList()
        _history.value = emptyList()
        _playlists.value = emptyList()
    }

    fun loadPlaylists() {
        viewModelScope.launch {
            _playlists.value = ApiClient.playlists()
        }
    }

    fun pinPlaylist(id: String, pinned: Boolean) {
        viewModelScope.launch {
            ApiClient.pinPlaylist(id, pinned)
            loadPlaylists()
        }
    }
    fun deletePlaylist(id: String) {
        viewModelScope.launch {
            ApiClient.deletePlaylist(id)
            loadPlaylists()
        }
    }
    // 歌单同步状态
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()
    private val _libToast = MutableStateFlow("")
    val libToast: StateFlow<String> = _libToast.asStateFlow()

    fun syncPlaylists() {
        viewModelScope.launch {
            _syncing.value = true
            _libToast.value = ""
            var ncmCount = 0
            var qqCount = 0
            var failed = 0
            var succeeded = 0
            try {
                val r1 = ApiClient.syncPlaylists()
                if (r1 != null) {
                    succeeded++
                    ncmCount = try { org.json.JSONObject(r1).optInt("count", 0) } catch (e: Exception) { 0 }
                } else failed++
            } catch (e: Exception) { failed++ }
            try {
                val r2 = ApiClient.syncQqPlaylists()
                if (r2 != null) {
                    succeeded++
                    qqCount = try { org.json.JSONObject(r2).optInt("count", 0) } catch (e: Exception) { 0 }
                } else failed++
            } catch (e: Exception) { failed++ }
            loadPlaylists()
            _syncing.value = false
            val total = ncmCount + qqCount
            _libToast.value = buildString {
                append("同步完成：成功 $succeeded 个平台")
                if (failed > 0) append("、失败 $failed 个平台")
                append("，共 $total 个歌单")
            }
        }
    }

    /** 打开歌单详情 */
    fun openPlaylist(id: String, name: String, platformName: String) {
        // 立即显示二级页（加载中占位），避免点击后等待网络的延迟感
        _detailPage.value = Triple(name, "$platformName · 加载中…", emptyList())
        viewModelScope.launch {
            val songs = ApiClient.playlistDetail(id)
            // 只有当前仍停留在该歌单页时才更新（防止快速切换串页）
            if (_detailPage.value?.first == name) {
                _detailPage.value = Triple(name, "$platformName · ${songs.size} 首", songs)
            }
        }
    }

    /** 刷新/导入单个歌单 */
    fun refreshPlaylist(id: String) {
        viewModelScope.launch {
            ApiClient.importPlaylist(id)
            loadPlaylists()
        }
    }

    fun loadCharts() {
        viewModelScope.launch {
            val result = mutableListOf<Triple<String, String, List<Song>>>()
            val ids = listOf("3778678" to "热歌榜", "19723756" to "飙升榜", "3779629" to "新歌榜")
            ids.forEach { (id, name) ->
                val songs = ApiClient.playlist(id)
                if (songs.isNotEmpty()) {
                    result.add(Triple(name, id, songs))
                    // 首页真实数据：新歌榜→新歌精选
                    if (id == "3779629") _newSongs.value = songs
                }
            }
            _charts.value = result
            // 首页真实数据：专属精选推荐（原创榜）/ 本周新发行（新歌速递 diverse）
            launch {
                _vipRecommend.value = ApiClient.playlist("2250011882")
                    .ifEmpty { ApiClient.recommend().flatMap { it.second } }
            }
            launch {
                _newAlbums.value = ApiClient.playlist("2884035")
                    .ifEmpty { _newSongs.value }
            }
            // 首页精选歌单（真实网易云精选歌单广场）
            launch { _featuredPlaylists.value = ApiClient.featuredPlaylists() }
            // 首页实时榜单（QQ+网易云混合真实榜单）
            launch { _realtimeCharts.value = ApiClient.charts() }
        }
    }

    fun loadLibrary() {
        viewModelScope.launch {
            _favorites.value = ApiClient.favorites()
            _history.value = ApiClient.history()
        }
    }

    fun openDetail(title: String, subtitle: String, songs: List<Song>) {
        _detailPage.value = Triple(title, subtitle, songs)
    }
    fun closeDetail() { _detailPage.value = null }

    fun loadRecommend() {
        viewModelScope.launch {
            val secs = ApiClient.recommend()
            _recSections.value = secs
        }
    }

    fun loadHot() {
        viewModelScope.launch {
            _loading.value = true
            var songs = ApiClient.hot()
            // hot 失败/超时：用推荐分区的歌曲兜底，避免首页永久"加载中"
            if (songs.isEmpty()) {
                val secs = ApiClient.recommend()
                songs = secs.flatMap { it.second }.distinctBy { it.key }
            }
            _hotSongs.value = songs
            _loading.value = false
        }
    }

    fun search(query: String, platform: String = "qq") {
        if (query.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _searchResults.value = ApiClient.search(query, platform)
            _loading.value = false
        }
    }

    // 播放状态（直接来自 PlayerController，UI 与通知/灵动岛天然同步）
    val playerQueue get() = com.peace.nativeapp.player.PlayerController.queue
    val playerIndex get() = com.peace.nativeapp.player.PlayerController.currentIndex
    val playerPlaying get() = com.peace.nativeapp.player.PlayerController.playing
    val playerPosition get() = com.peace.nativeapp.player.PlayerController.position
    val playerDuration get() = com.peace.nativeapp.player.PlayerController.duration

    /**
     * 播放本地音乐列表（LocalTrack → Song，携带文件 URI 与已补全的歌词/封面）。
     * 本地歌不入服务器历史、不做音质探测与智能 EQ（无网络音源）。
     */
    fun playLocalTracks(tracks: List<com.peace.nativeapp.data.LocalTrack>, index: Int) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        val list = tracks.mapIndexed { i, t ->
            Song(
                platform = "local",
                songId = "local_${t.id}",
                mid = null,
                name = t.title,
                artists = listOf(t.artist),
                album = t.album,
                cover = t.coverUrl,
                duration = t.durationMs,
                localUri = t.uri,
                localLyric = t.lyric,
            )
        }
        val song = list[index]
        _currentSong.value = song
        persistCurrentSong(song)
        loadLyric(song)
        com.peace.nativeapp.player.PlayerController.playQueue(list, index) { s -> s.localUri.ifEmpty { null } }
    }

    /** 播放单曲（以收藏+历史为队列） */
    fun playSong(song: Song) {
        val q = (favorites.value + history.value).distinctBy { it.key }
        val list = if (q.any { it.key == song.key }) q else listOf(song)
        val idx = list.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
        playInQueue(list, idx)
    }

    /** 播放整个列表（歌单/专辑点单曲时用），同步全部歌曲到播放队列 */
    fun playListFrom(list: List<Song>, song: Song) {
        if (list.isEmpty()) { playSong(song); return }
        val idx = list.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
        playInQueue(list, idx)
    }

    /** ∞ 自动推荐：拉取推荐歌曲追加到当前播放队列（不打断当前播放） */
    fun addSimilar(onDone: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            val sections = ApiClient.recommend()
            val songs = sections.flatMap { it.second }.distinctBy { it.key }.take(30)
            com.peace.nativeapp.player.PlayerController.addToQueue(songs) { n ->
                if (n == 0) _libToast.value = "相似歌曲已在播放列表中"
                else _libToast.value = "已添加 $n 首相似歌曲到播放列表"
                onDone?.invoke(n)
            }
        }
    }

    /** 在指定队列中从 index 播放 */
    fun playInQueue(list: List<Song>, index: Int) {
        // 每次开播按当前网络（WLAN/移动数据）自动采用设置里对应的默认音质档位
        val netLevel = AppSettings.applyDefaultQualityByNetwork()
        if (_qualityLevel.value != netLevel) _qualityLevel.value = netLevel
        // 上报当前播放歌曲到服务器历史（搜索点进去/任意播放都同步）
        list.getOrNull(index)?.let { s0 -> viewModelScope.launch { ApiClient.recordHistory(s0) } }
        if (list.isEmpty() || index !in list.indices) return
        val song = list[index]
        _currentSong.value = song
        persistCurrentSong(song)
        // 每首歌初次点击播放都向服务器请求歌词（带序号防旧结果覆盖）
        loadLyric(song)
        // 智能音效：点歌即按曲风自动匹配（collect 因 key 相同会跳过，这里必调）
        applySmartEq(song)
        com.peace.nativeapp.player.PlayerController.playQueue(list, index) { s ->
            // 按目标档位解析，缺档位自动降级，返回实际播放档位
            val (url, _) = resolvePlayable(s)
            if (url.isNotEmpty()) probeAudio(url, s)
            url.ifEmpty { null }
        }
    }

    /**
     * 应用当前网络对应的默认音质并立即生效（设置页改完默认音质后调用）。
     * 更新档位状态；若当前正在播放，则用新档位重新解析音源续播。
     */
    fun applyDefaultQualityNow() {
        val level = AppSettings.applyDefaultQualityByNetwork()
        if (_qualityLevel.value != level) {
            _qualityLevel.value = level
            if (_currentSong.value != null && com.peace.nativeapp.player.PlayerController.playing.value) {
                changeQuality(level)
            }
        }
    }

    /** 切换音质：持久化 level → 用新档位重新请求服务器解析当前曲并从原进度续播 */
    fun changeQuality(level: String, onResult: (Boolean) -> Unit = {}) {
        val old = AppSettings.currentQualityLevel
        if (level == old) { onResult(true); return }
        AppSettings.currentQualityLevel = level
        _qualityLevel.value = level
        com.peace.nativeapp.player.PlayerController.reloadCurrentUrl { ok ->
            if (!ok) { // 服务器拿不到该档位 → 回滚，保持档位与实际播放一致
                AppSettings.currentQualityLevel = old
                _qualityLevel.value = old
            } else {
                // 切档成功后强制重新探测真实音频参数，实时显示该档位表现。
                _currentSong.value?.let { song ->
                    viewModelScope.launch {
                        val (u, _) = resolvePlayable(song)
                        if (u.isNotEmpty()) probeAudio(u, song, force = true)
                    }
                }
            }
            onResult(ok)
        }
    }

    /** 调整全屏歌词字号并持久化 */
    fun setLyricSize(size: Int) {
        val v = size.coerceIn(16, 40)
        AppSettings.lyricSize = v
        _lyricSize.value = v
    }

    /** 播放倍速 */
    fun setSpeed(speed: Float) {
        AppSettings.playbackSpeed = speed
        com.peace.nativeapp.player.PlayerController.setSpeed(speed)
    }

    /** 定时关闭（分钟，0=取消） */
    fun setSleep(minutes: Int) {
        com.peace.nativeapp.player.PlayerController.setSleepTimer(minutes)
    }

    /** 切换音效 EQ 预设 */
    fun setEq(preset: String) {
        AppSettings.eqPreset = preset
        com.peace.nativeapp.player.PlayerController.setEq(preset)
    }

    fun togglePlay() { com.peace.nativeapp.player.PlayerController.togglePlay() }
    fun nextSong() { com.peace.nativeapp.player.PlayerController.next() }
    fun prevSong() { com.peace.nativeapp.player.PlayerController.prev() }
    fun seekTo(f: Float) { com.peace.nativeapp.player.PlayerController.seekTo(f) }
    fun moveQueueItem(from: Int, to: Int) { com.peace.nativeapp.player.PlayerController.moveItem(from, to) }

    fun setPlaying(v: Boolean) { _playing.value = v }
    fun setView(v: String) { _currentView.value = v }
    fun openPlayer() { _playerVisible.value = true }
    fun closePlayer() { _playerVisible.value = false }

    init { instanceRef = this }

    companion object {
        private var instanceRef: MainViewModel? = null
        /** 设置页切换「强制云端音源」后调用，立即用新设置重拉当前歌曲歌词 */
        fun refreshLyricGlobal() { instanceRef?.refreshCurrentLyric() }
    }
}
