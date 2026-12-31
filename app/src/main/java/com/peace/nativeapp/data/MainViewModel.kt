package com.peace.nativeapp.data

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    // 歌词加载中：切歌先清空旧歌词并显示加载态，避免闪现上一首歌词
    private val _lyricLoading = MutableStateFlow(false)
    val lyricLoading: StateFlow<Boolean> = _lyricLoading.asStateFlow()
    // 歌词请求序号：快速切歌时只接受最后一次请求的结果，防止旧歌歌词覆盖新歌
    private var lyricReqSeq = 0

    /**
     * 统一歌词加载：每首歌初次播放都向服务器请求，带序号防止并发竞态覆盖。
     * 优先 yrc 逐字、回退 lrc 整行，翻译 tlyric 一并解析（对齐网页端）。
     * 支持传 platform 强制不走某些平台内部缓存；name 为空直接清空。
     */
    private fun loadLyric(song: com.peace.nativeapp.data.Song) {
        val seq = ++lyricReqSeq
        // 切歌第一帧就清掉上一首歌词，进入加载态；杜绝"先显示旧歌词，加载完才换"的闪现
        _lyrics.value = emptyList()
        com.peace.nativeapp.player.PlaybackService.updateVivoIslandLyrics(null, null)
        if (song.name.isBlank()) { _lyricLoading.value = false; return }
        // 本地音乐：用联网补全时缓存的歌词（LRC），不再重复请求服务器
        if (song.isLocal && song.localLyric.isNotBlank()) {
            val parsedLocal = com.peace.nativeapp.data.LyricParser.parse(song.localLyric)
            _lyrics.value = parsedLocal
            _lyricLoading.value = false
            com.peace.nativeapp.player.PlayerController.setLockLyricData(parsedLocal, song)
            return
        }
        _lyricLoading.value = true
        val forceCloud = AppSettings.forceCloudRomaji  // 强制云端音源：只用服务器音译，废弃本地转换
        viewModelScope.launch {
            // 用 finally 保证任何提前 return（含旧请求作废）都能关掉加载态
            try {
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
                // 用【完整歌名 + 原始 platform+songId】请求：服务端能用精确 songId 直接调音源，
                // 拿到同源的歌词+译文+roma，成功率最高。
                var fetched = ApiClient.lyric(song.name, song.platform, song.songId, song.artistText)
                com.peace.nativeapp.player.PlaybackDiag.log("LYRIC", "req name=${song.name} plat=${song.platform} sid=${song.songId} src=${fetched.source} len=${(fetched.yrc + fetched.lrc).length}")
                if (seq != lyricReqSeq) return@launch
                // 完全没歌词 → 用【完整歌名】QQ 再试（绝不用去掉括号的纯歌名，否则"なら"会搜到《光るなら》）
                if (fetched.yrc.isBlank() && fetched.lrc.isBlank()) {
                    fetched = ApiClient.lyric(song.name, "qq", "", song.artistText)
                    if (seq != lyricReqSeq) return@launch
                }
                data = fetched
                com.peace.nativeapp.data.LyricCache.save(cacheKey, data)
                // 完整引擎兜底：服务端双源都拿不到歌词时，走 cloud-lyric-engine（QQ音乐 + LRCLIB）
                if (fetched.yrc.isBlank() && fetched.lrc.isBlank()) {
                    val cloud = com.peace.nativeapp.data.LyricProviderAdapter.fetchBest(song.name, song.artistText)
                    if (cloud != null && seq == lyricReqSeq) {
                        val lines = cloud.second
                        if (lines.isNotEmpty()) {
                            _lyrics.value = lines
                            com.peace.nativeapp.player.PlayerController.setLockLyricData(lines, song)
                            return@launch
                        }
                    }
                }
            }

            // 【云端罗马音补取】日文主歌词缺 roma 时补一次。
            // 教训（390/392 两次回归的根因）：
            //   ① 绝不能用去掉括号的纯歌名模糊搜（"なら"→搜到《光るなら》等错歌）；
            //   ② 绝不能"网易云优先+时间轴 ratio 校验"——网易云 roma 时间轴与酷狗逐字歌词
            //      对不上（实测 ratio 仅 0.17~0.38），会把服务端本来正确的酷狗 roma 丢弃/替换，
            //      导致"酷狗歌一个罗马音都没有"。
            // 现在回到最稳逻辑：服务端返回的 roma 本身就是对的（酷狗 KRC/QQ QRC 自带逐音节音译，
            // 时间轴与歌词精准对齐），优先直接用；只有确实为空时，才用【完整歌名 + 同源QQ】补一次，
            // 有就合并、没有就算了（交给本地兜底），不做任何会误伤的校验。
            var cur = data ?: com.peace.nativeapp.data.LyricData()
            val mainRaw = if (cur.yrc.isNotBlank()) cur.yrc else cur.lrc
            if ((cur.roma.isBlank() || cur.ruby.isBlank()) && isJapanese(mainRaw) && song.name.length >= 2) {
                // 只读补取 roma/ruby，绝不覆盖已拿到的主歌词/译文（避免逐字/译文串位）。
                // 【教训】之前只补 QQ，但大量日文歌 QQ 不返回 roma（实测《明日、僕は君に
                // 会いに行く。/ワカバ》QQ roma=0），而酷狗完整歌名返回 cloud 逐音节音译 +
                // kuromoji ruby（汉字读音）——补不到就走本地转换器，汉字不转（"埋 me ki re"）。
                // 按覆盖率补：酷狗（cloud roma + ruby 覆盖最广）→ QQ → 网易云，全用【完整歌名】
                // （不去括号，避免"なら"搜到《光るなら》错歌）。roma 和 ruby 分别补齐、互不覆盖。
                for (rp in listOf("kugou", "qq", "ncm")) {
                    val retry = ApiClient.lyric(song.name, rp, "", song.artistText)
                    if (seq != lyricReqSeq) return@launch
                    var changed = false
                    if (cur.roma.isBlank() && retry.roma.isNotBlank()) { cur = cur.copy(roma = retry.roma); changed = true }
                    if (cur.ruby.isBlank() && retry.ruby.isNotBlank()) { cur = cur.copy(ruby = retry.ruby); changed = true }
                    if (changed) {
                        com.peace.nativeapp.data.LyricCache.save(cacheKey, cur)
                        com.peace.nativeapp.player.PlaybackDiag.log("LYRIC", "ROMA-FETCH name=${song.name} via=$rp roma=${retry.roma.length} ruby=${retry.ruby.length}")
                    }
                    if (cur.roma.isNotBlank() && cur.ruby.isNotBlank()) break
                }
            }
            data = cur

            val raw = if (cur.yrc.isNotBlank()) cur.yrc else cur.lrc
            // 本地兜底【永远开启】：云端 roma 会先挂到对应行；只有某行没挂上时，本地转换
            // 才补空缺（不会覆盖云端已挂上的读音）。彻底杜绝"云端挂不上+forceCloud 开→
            // 两头都没有→罗马音全消失"。forceCloud 只影响"是否允许本地转换"的语义保留，
            // 但即便开着也强制兜底——用户诉求第一优先是"必须能看到罗马音"。
            val parsed = com.peace.nativeapp.data.LyricParser.parse(raw, cur.tlyric, cur.roma, allowLocalRomaji = true, ruby = cur.ruby)
            if (seq == lyricReqSeq) _lyrics.value = parsed
            // 同步给播放控制器，供锁屏歌词按播放进度推送当前行
            if (seq == lyricReqSeq) com.peace.nativeapp.player.PlayerController.setLockLyricData(parsed, song)
            } finally {
                // 仅最后一次请求负责关闭加载态，避免旧请求提前 return 误关新歌的加载态
                if (seq == lyricReqSeq) _lyricLoading.value = false
            }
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
        // 酷狗本机登录（Sonify so）：凭证/设备指纹都在本机，用它取酷狗播放地址，绕开服务端机房IP风控
        if (song.platform == "kugou" || song.platform == "lx_kugou") {
            val kgHash = song.songId.split("|")[0]
            if (kgHash.isNotBlank()) {
                val kgLv = when (com.peace.nativeapp.ui.qualityLevelFor(_qualityLevel.value, "kugou")) {
                    "flac", "lossless", "hires", "jymaster" -> "flac"
                    "320", "exhigh" -> "320"
                    else -> "128"
                }
                val soUrl = try {
                    yos.music.player.native.KugouApiService.resolvePlayUrl(kgHash, kgLv)
                } catch (e: Exception) { null }
                if (!soUrl.isNullOrEmpty()) return soUrl to _qualityLevel.value
            }
        }
        // 导入本地音源后，播放只用音源解析，绝不回退云端（用户策略：导入音源 → 播放不走云端）
        // 不预判断 hasPlugins（首次加载前为 false），直接尝试，内部会 ensureLoaded
        if (com.peace.nativeapp.data.AppSettings.localSourceEnabled) {
            val localUrl = try {
                if (song.platform.startsWith("lx_"))
                    com.peace.nativeapp.lx.LxManager.resolveUrl(song, _qualityLevel.value)
                else {
                    // 云端搜到的歌有准确 songId：优先内置星海按 ID 精确取原唱（服务端同款，支持VIP完整版），
                    // 不遍历那十多个按名搜索的插件（其中一个错误解析就会返回翻唱/错歌）。
                    // 按 ID 取不到时，才退回插件按名搜索兜底。
                    val byId = com.peace.nativeapp.lx.LxManager.resolveById(song.platform, song.songId, _qualityLevel.value, song.name, song.artistText)
                    if (!byId.isNullOrEmpty()) byId
                    else com.peace.nativeapp.lx.LxManager.resolveByKeyword(song.name, song.artistText, _qualityLevel.value)
                }
            } catch (e: Exception) { null }
            // 本地音源解析成功 → 用本地；失败 → 直接返回空，由上层提示"音源未匹配"，不再走云端
            return if (!localUrl.isNullOrEmpty()) localUrl to _qualityLevel.value else "" to _qualityLevel.value
        }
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
        // 会员音源兜底：本平台（含服务端）取不到时，按已有会员优先级
        // [绿钻>酷狗>网易云] 跨平台找同名同歌手歌曲播放（歌手严格一致，不串翻唱；
        // 酷狗与 QQ 同腾讯曲库优先，网易云无版权会出翻唱，排最后）。
        // 本平台有会员的歌在前面已用本平台官方接口精确取址，这里只处理"本平台无会员/取不到"的情况。
        if (AppSettings.vipFallbackEnabled) {
            val fallback = try {
                com.peace.nativeapp.data.VipFallbackResolver.resolve(song, desired)
            } catch (e: Exception) { null }
            if (!fallback.isNullOrEmpty()) return fallback to desired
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
    // 首页私人电台歌曲池：SP 同款，酷狗走本机 /personal/fm，网易云走本地每日推荐
    private val _fmSongs = MutableStateFlow<List<Song>>(emptyList())
    val fmSongs: StateFlow<List<Song>> = _fmSongs.asStateFlow()

    /**
     * 更新私人电台列表：合并去重后写入共享状态并落盘。
     * 首页卡片与二级页共用 _fmSongs，写这里即可让两处同步；落盘保证退出重进保留。
     */
    fun updateFmSongs(platform: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        // 平台护栏：只接受「当前首页平台」的数据。切换平台后，旧平台的在途异步请求
        // 回来时 platform 已不匹配，直接丢弃——避免切到网易云却混进酷狗歌（音质只有无损、
        // 没有超清母带）。这是电台串台的根因修复。
        if (platform != AppSettings.homePlatform) return
        val merged = LinkedHashMap<String, Song>()
        _fmSongs.value.filter { it.platform == platform }.forEach { merged[it.key] = it }
        songs.filter { it.platform == platform }.forEach { merged[it.key] = it }  // 同平台新数据覆盖同 key 去重
        val list = merged.values.toList()
        _fmSongs.value = list
        FmRadioStore.save(platform, list)
    }

    /** 冷启动从本机恢复电台列表（无网络也能秒显，避免回到旧数据）。 */
    private fun restoreFmSongs() {
        val platform = AppSettings.homePlatform
        val cached = FmRadioStore.load(platform).filter { it.platform == platform }
        if (cached.isNotEmpty()) _fmSongs.value = cached
    }

    /**
     * 电台「更新一批」：重启 APP / 下拉刷新时按当前平台拉一批新歌，
     * 合并去重追加到现有池（不冲掉已累加的列表），写回共享状态并落盘。
     * 用户不再需要手动「换一批」按钮——按钮改为随机播放当前池。
     */
    fun refreshFm() {
        viewModelScope.launch {
            val platform = AppSettings.homePlatform
            val fresh = withContext(Dispatchers.IO) {
                try {
                    if (platform == "kugou") KugouHomeRepository.personalFmFeed()
                    else NeteaseProfileRepository.loadRadioSongs()
                } catch (e: Exception) { emptyList() }
            }
            updateFmSongs(platform, fresh)
        }
    }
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
        // vivo 原子岛：收藏切换与媒体库列表点播回调（非挂起入口，同步建立队列后异步解析 URL）。
        com.peace.nativeapp.player.VivoIslandBridge.onFavoriteToggle = { song, cb ->
            toggleFavorite(song) { ok -> cb(ok) }
        }
        com.peace.nativeapp.player.VivoIslandBridge.onPlayList = { listId, index ->
            val list = when (listId) {
                com.peace.nativeapp.player.VivoIslandProtocol.FAVORITE_LIST_ID -> _favorites.value
                com.peace.nativeapp.player.VivoIslandProtocol.LOCAL_LIST_ID ->
                    com.peace.nativeapp.player.VivoIslandBridge.localSongs()
                else -> emptyList()
            }
            if (index in list.indices) playInQueue(list, index)
        }
        viewModelScope.launch {
            _favorites.collect { com.peace.nativeapp.player.VivoIslandBridge.updateFavorites(it) }
        }
        // App 启动时按当前网络（WLAN/移动数据）应用默认音质档位（全平台通用）。
        // 之后用户手动切换的档位会保持，直到下次启动或再次修改默认音质。
        _qualityLevel.value = AppSettings.applyDefaultQualityByNetwork()
        // 恢复本机持久化的私人电台列表（退出重进保留、首页卡片实时跟随）
        restoreFmSongs()
        // App 重启后恢复上次播放歌曲的显示 + 静默准备好播放源（迷你播放器不再空白，
        // 且点播放按钮能立即续播；不自动出声）。
        // 若播放服务已在运行（如点通知栏从后台回前台、Activity 被重建），绝不重置队列/进度：
        // prepareQueuePaused 会 setMediaItems 并把播放位置清零，正在播放的歌会被打断。
        val playerAlive = com.peace.nativeapp.player.PlayerController.hasController() &&
            com.peace.nativeapp.player.PlayerController.queue.value.isNotEmpty()
        restoreLastSong()?.let { s ->
            if (!playerAlive) {
                _currentSong.value = s
                viewModelScope.launch {
                    // 解析可播放 URL（自动降级），预置媒体项但不播放。
                    com.peace.nativeapp.player.PlayerController.prepareQueuePaused(listOf(s), 0) { song ->
                        resolvePlayable(song).first.ifEmpty { null }
                    }
                    // 恢复的歌曲也要立刻向服务器请求歌词，否则播放页一直"暂无歌词"
                    // 放在 prepareQueuePaused 之后，让原子岛歌词 trackId 对上预置队列索引。
                    loadLyric(s)
                }
                // 恢复时也应用智能音效
                applySmartEq(s)
            }
        }
        // 把"需要补相似歌曲"回调接上（PlayerController 侧也可主动触发，双保险）
        com.peace.nativeapp.player.PlayerController.onNeedSimilar = { addSimilar() }
        // 关闭自动续播：清空由自动续播补进来的相似歌曲（保留用户自己的队列）
        com.peace.nativeapp.player.PlayerController.onClearSimilar = { clearAutoAdded() }
        // 【智能换源】播放失败时按 VIP 可用性优先级为同一首歌换其它平台音源（Alive smart_source_switch）
        com.peace.nativeapp.player.PlayerController.altSourceResolver = { song, tried ->
            val (url, platform) = com.peace.nativeapp.data.VipFallbackResolver.resolveWithSource(
                song, _qualityLevel.value, tried
            )
            url to platform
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
                        // 【已撤销 v10 的切歌清空】清空歌词会让 LyricsView 卸载重建，
                        // positionState 用切歌瞬间的旧进度初始化，导致歌词被锚定到底部不再跟随（回归根因）。
                        // 回到昨天验证正常的写法：不清空，歌词组件保持存在、进度连续更新。
                        // 每次切到新歌都向服务器请求歌词（带序号防旧结果覆盖）
                        loadLyric(s)
                        // 智能音效：按当前歌曲曲风自动匹配 EQ
                        applySmartEq(s)
                    }
                    // 【自动续播】开关打开时，播到倒数第2首就自动追加相似歌曲（与随机独立、可共存）。
                    // addSimilar 内部 distinctBy 去重、只加没听过的；限定"到队尾才补"，避免每切一首都狂加。
                    if (com.peace.nativeapp.player.PlayerController.autoContinue.value && list.isNotEmpty() && idx >= list.size - 2) {
                        addSimilar()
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
            // 重启 APP 时更新一批私人电台新歌（合并去重，保留已累加列表）
            refreshFm()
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
            // 本机歌单（网易云/酷狗）：置顶状态存本地 MMKV，不走服务端
            if (com.peace.nativeapp.data.KugouLocalPlaylists.playlists.value.any { it.id == id }) {
                com.peace.nativeapp.data.KugouLocalPlaylists.setPinned(id, pinned)
                return@launch
            }
            if (com.peace.nativeapp.data.NeteaseLocalPlaylists.playlists.value.any { it.id == id }) {
                com.peace.nativeapp.data.NeteaseLocalPlaylists.setPinned(id, pinned)
                return@launch
            }
            // 云端歌单（QQ 等）：走服务端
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
            var kgCount = 0
            var failed = 0
            var succeeded = 0
            var ncmError = ""
            var qqError = ""
            // 网易云：本机 cookie 登录时走本机 eapi（服务端已无网易云凭证）。
            // 只刷歌单列表（fetchTracks=false）秒级完成；曲目在打开歌单时按需拉取，避免逐单拉全量导致分钟级卡顿。
            if (com.peace.nativeapp.data.NeteaseLocalApi.isLoggedIn()) {
                try {
                    ncmCount = com.peace.nativeapp.data.NeteaseLocalPlaylists.sync(fetchTracks = false)
                    succeeded++
                } catch (e: Exception) {
                    failed++
                    ncmError = e.message ?: "本机同步失败"
                }
            } else {
                // 未本机登录：兼容走服务端（旧账号体系）
                try {
                    val r1 = ApiClient.syncPlaylists()
                    val code = try { org.json.JSONObject(r1).optInt("code", -1) } catch (e: Exception) { -1 }
                    if (r1 != null && code == 0) {
                        succeeded++
                        ncmCount = org.json.JSONObject(r1).optInt("count", 0)
                    } else failed++
                } catch (e: Exception) { failed++ }
            }
            // QQ：绿钻曲库走服务端（本机无 QQ 登录能力）
            try {
                val r2 = ApiClient.syncQqPlaylists()
                if (r2 != null) {
                    val jo = try { org.json.JSONObject(r2) } catch (e: Exception) { null }
                    val code = jo?.optInt("code", -1) ?: -1
                    if (code == 0) {
                        succeeded++
                        qqCount = jo?.optInt("count", 0) ?: 0
                    } else {
                        failed++
                        qqError = jo?.optString("msg", "")?.takeIf { it.isNotBlank() } ?: "同步失败"
                    }
                } else failed++
            } catch (e: Exception) {
                failed++
                qqError = e.message ?: "网络异常"
            }
            // 酷狗概念版：走本机 so（与资料库酷狗板块同源），不再走服务端（服务端已无酷狗凭证）。
            // 未登录静默跳过，不计失败。只刷列表秒级完成。
            if (yos.music.player.native.KugouApiService.isLoggedIn()) {
                try {
                    kgCount = com.peace.nativeapp.data.KugouLocalPlaylists.sync(fetchTracks = false)
                    succeeded++
                } catch (e: Exception) {
                    failed++
                }
            }
            // 拉云端歌单并按资料库页完全一致的规则合并，得到真实展示总数（避免 99 vs 116 不一致）
            val cloud = runCatching { ApiClient.playlists() }.getOrDefault(emptyList())
            val local = com.peace.nativeapp.data.NeteaseLocalPlaylists.playlists.value +
                        com.peace.nativeapp.data.KugouLocalPlaylists.playlists.value
            val merged = local + cloud.filter { cp -> local.none { it.id == cp.id } }
            _playlists.value = merged
            _syncing.value = false
            val total = merged.size
            _libToast.value = buildString {
                append("同步完成：成功 $succeeded 个平台")
                if (failed > 0) append("、失败 $failed 个平台")
                append("，共 $total 个歌单")
                if (ncmCount > 0) append("（网易云 $ncmCount）")
                if (qqCount > 0) append("（QQ $qqCount）")
                if (kgCount > 0) append("（酷狗 $kgCount）")
                if (ncmError.isNotBlank()) append(" · 网易云：$ncmError")
                if (qqError.isNotBlank()) append(" · QQ：$qqError")
            }
        }
    }

    /** 打开歌单详情 */
    fun openPlaylist(id: String, name: String, platformName: String) {
        // 酷狗【本机】歌单：本地缓存读取 + 本机 so 播放，不经云端
        if (com.peace.nativeapp.data.KugouLocalPlaylists.playlists.value.any { it.id == id && it.platform == "kugou" }) {
            openKugouLocalPlaylist(id, name)
            return
        }
        // 网易云【本机】歌单：本机 cookie eapi 同步到本地，优先读本地缓存，不经云端
        if (com.peace.nativeapp.data.NeteaseLocalPlaylists.playlists.value.any { it.id == id && it.platform == "ncm" }) {
            openNcmLocalPlaylist(id, name)
            return
        }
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

    /** 打开酷狗【本机】歌单：优先读 MMKV 缓存；缓存为空（几百首歌单同步未完成/失败）时实时从本机 so 拉一次，全程不经云端。 */
    fun openKugouLocalPlaylist(id: String, name: String) {
        val cached = com.peace.nativeapp.data.KugouLocalPlaylists.songsFor(id)
        if (cached.isNotEmpty()) {
            _detailPage.value = Triple(name, "酷狗概念版 · ${cached.size} 首（本机）", cached)
            return
        }
        // 缓存空：显示加载中，实时从 so 拉全量后填充
        _detailPage.value = Triple(name, "酷狗概念版 · 加载中…（本机）", emptyList())
        viewModelScope.launch {
            val fresh = com.peace.nativeapp.data.KugouLocalPlaylists.refreshTracks(id)
            if (_detailPage.value?.first == name) {
                _detailPage.value = Triple(name, "酷狗概念版 · ${fresh.size} 首（本机）", fresh)
            }
        }
    }

    /** 打开网易云【本机】歌单：优先读 MMKV 缓存；缓存为空时实时从本机 eapi 拉一次，全程不经云端。 */
    fun openNcmLocalPlaylist(id: String, name: String) {
        val cached = com.peace.nativeapp.data.NeteaseLocalPlaylists.songsFor(id)
        if (cached.isNotEmpty()) {
            _detailPage.value = Triple(name, "网易云 · ${cached.size} 首（本机）", cached)
            return
        }
        _detailPage.value = Triple(name, "网易云 · 加载中…（本机）", emptyList())
        viewModelScope.launch {
            val fresh = com.peace.nativeapp.data.NeteaseLocalPlaylists.refreshTracks(id)
            if (_detailPage.value?.first == name) {
                _detailPage.value = Triple(name, "网易云 · ${fresh.size} 首（本机）", fresh)
            }
        }
    }

    /** 打开在线歌单（首页精选歌单等，直接走平台接口拉曲目，不经本地资料库） */
    fun openOnlinePlaylist(id: String, name: String, platformName: String) {
        _detailPage.value = Triple(name, "$platformName · 加载中…", emptyList())
        viewModelScope.launch {
            // 酷狗社区歌单：走本机 so /playlist/track/all?global_collection_id=，不经服务端
            val songs = if (platformName == "酷狗概念版") {
                KugouHomeRepository.communityPlaylistSongs(id)
            } else {
                ApiClient.playlist(id)
            }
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

    /**
     * 首页平台切换（网易云↔酷狗）：清空上一个平台的派生首页数据，再按新平台重新加载。
     * loadCharts() 内部有 if(empty) 幂等保护（防冷启动封面二次跳变），不清空会导致
     * 切换后新平台数据被旧数据挡住、只能重启 APP 才更新。这里显式清空后再加载即可实时生效。
     */
    fun switchHomePlatform() {
        _vipRecommend.value = emptyList()
        _featuredPlaylists.value = emptyList()
        _newSongs.value = emptyList()
        _newAlbums.value = emptyList()
        _charts.value = emptyList()
        _realtimeCharts.value = emptyList()
        _fmSongs.value = emptyList()
        // 恢复目标平台已落盘的电台列表；没有缓存则 loadCharts 会按新平台重新拉
        restoreFmSongs()
        loadHot()
        loadRecommend()
        loadCharts()
        // 切到新平台后更新一批该平台电台新歌
        refreshFm()
    }

    fun loadCharts() {
        viewModelScope.launch {
            val isKugou = AppSettings.homePlatform == "kugou"
            // 网易云模式：只保留 ncm；酷狗模式：不过滤（下面走 so）
            fun List<Song>.byPlatform(): List<Song> =
                if (isKugou) this else filter { it.platform == "ncm" }

            if (isKugou) {
                // ===== 酷狗概念版：全部走本机 so 实时数据 =====
                val daily = KugouHomeRepository.dailyRecommend()
                val vip = KugouHomeRepository.vipRecommend()
                var kgCharts = KugouHomeRepository.allCharts()
                if (kgCharts.isEmpty()) {
                    // 榜单接口解析不到时，用本机 so 的真实分区兜底，确保「新发现」页有酷狗概念版专属内容
                    val buckets = mutableListOf<Triple<String, String, List<Song>>>()
                    if (daily.isNotEmpty()) buckets += Triple("每日推荐", "酷狗概念版 · 每日推荐", daily)
                    if (vip.isNotEmpty()) buckets += Triple("酷狗热歌", "酷狗概念版 · 热门推荐", vip)
                    val niche = KugouHomeRepository.nicheTreasure()
                    if (niche.isNotEmpty()) buckets += Triple("小众宝藏", "酷狗概念版 · 小众宝藏", niche)
                    kgCharts = buckets
                }
                if (kgCharts.isNotEmpty()) {
                    _realtimeCharts.value = kgCharts.map {
                        com.peace.nativeapp.data.RealtimeChart("", it.first, it.second, it.third)
                    }
                    _charts.value = kgCharts
                }
                // 幂等写入：首屏数据一旦确定就不再被冷启动的第二次 loadCharts 覆盖，杜绝大卡封面二次跳变
                if (vip.isNotEmpty() && _vipRecommend.value.isEmpty()) _vipRecommend.value = vip
                if (daily.isNotEmpty()) {
                    _newSongs.value = daily
                    _newAlbums.value = daily
                }
                // 酷狗概念版：精选歌单 = SP 同款社区随机热榜歌单（本机 /top/playlist），不再用自建歌单
                launch {
                    val community = KugouHomeRepository.communityPlaylists()
                    if (community.isNotEmpty()) _featuredPlaylists.value = community
                }
                // 酷狗概念版：私人电台 = SP 同款本机 /personal/fm 实时数据
                // 仅在无本机缓存时拉全量并落盘；已有缓存则保留，避免首批5首冲掉已累加的几十首
                launch {
                    if (_fmSongs.value.isEmpty()) {
                        val fm = try { KugouHomeRepository.personalFmFeed() } catch (e: Exception) { emptyList() }
                        updateFmSongs("kugou", fm)
                    }
                }
                return@launch
            }

            // ===== 网易云模式：服务端数据，剔除 QQ 混合 =====
            val result = mutableListOf<Triple<String, String, List<Song>>>()
            val ids = listOf("3778678" to "热歌榜", "19723756" to "飙升榜", "3779629" to "新歌榜")
            ids.forEach { (id, name) ->
                val songs = ApiClient.playlist(id).byPlatform()
                if (songs.isNotEmpty()) {
                    result.add(Triple(name, id, songs))
                    // 首页真实数据：新歌榜→新歌精选
                    if (id == "3779629") _newSongs.value = songs
                }
            }
            _charts.value = result
            // 专属精选推荐 VIP 大卡：数据源换成 Kasumi 同款「每日推荐」
            // （网易云官方 /api/v3/discovery/recommend/songs，匿名真实，每天按口味更新）。
            // 替换掉原服务端 api/recommend 源；失败才回退到服务端数据。严格只留 ncm。
            launch {
                // 幂等：冷启动 loadCharts 会被调用两次（init + MainActivity LaunchedEffect），
                // 只有第一次写入生效，避免每日推荐封面被第二次请求二次替换造成闪跳。
                if (_vipRecommend.value.isNotEmpty()) return@launch
                val kasumiDaily = try {
                    NeteaseProfileRepository.loadDailyRecommend().map { it.first }
                        .filter { it.platform == "ncm" }
                } catch (e: Exception) { emptyList() }
                if (kasumiDaily.isNotEmpty()) {
                    _vipRecommend.value = kasumiDaily
                } else {
                    val rec = ApiClient.recommend(fresh = true)
                    val daily = rec.firstOrNull()?.second.orEmpty()
                    val fallback = (daily.ifEmpty { rec.flatMap { it.second } })
                        .filter { it.platform == "ncm" }
                    if (fallback.isNotEmpty()) _vipRecommend.value = fallback
                }
            }
            launch {
                _newAlbums.value = ApiClient.recommend(fresh = true)
                    .flatMap { it.second }.filter { it.platform == "ncm" }
                    .ifEmpty { _newSongs.value }
            }
            // 首页精选歌单：本地 /api/toplist 真实榜单（带真实 trackCount 100/200 与封面），
            // 替换服务端 featured-playlists（无数量字段导致显示「0 首」）。失败才回退服务端。
            launch {
                val localPl = try { NeteaseProfileRepository.loadHomePlaylists() } catch (e: Exception) { emptyList() }
                if (localPl.isNotEmpty()) {
                    _featuredPlaylists.value = localPl
                } else {
                    val remote = ApiClient.featuredPlaylists()
                    if (remote.isNotEmpty()) _featuredPlaylists.value = remote
                }
            }
            // 首页实时榜单：Kasumi 同款本地 /api/toplist，真实实时榜单；失败回退服务端
            launch {
                val localTop = try { NeteaseProfileRepository.loadToplists() } catch (e: Exception) { emptyList() }
                if (localTop.isNotEmpty()) {
                    _charts.value = localTop
                    // localTop 语义已统一为 (name, id, songs)；RealtimeChart 构造为 (id, name, subtitle, songs)，注意对齐顺序
                    _realtimeCharts.value = localTop.map {
                        com.peace.nativeapp.data.RealtimeChart(it.second, it.first, "网易云 · 实时榜单", it.third)
                    }
                } else {
                    _realtimeCharts.value = ApiClient.charts().map {
                        it.copy(songs = it.songs.filter { s -> s.platform == "ncm" })
                    }.filter { it.songs.isNotEmpty() }
                }
            }
            // 网易云私人电台：本地每日推荐（一次约30首）。仅在无本机缓存时拉全量并落盘；
            // 已有缓存则保留，避免冷启动用新一批冲掉用户已累加/换过的列表。
            launch {
                if (_fmSongs.value.isEmpty()) {
                    val fm = try { NeteaseProfileRepository.loadRadioSongs() } catch (e: Exception) { emptyList() }
                    updateFmSongs("ncm", fm)
                }
            }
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
            if (AppSettings.homePlatform == "kugou") {
                // 酷狗：每日推荐 + 小众宝藏，两个分区实时走本机 so
                val secs = mutableListOf<Pair<String, List<Song>>>()
                val daily = KugouHomeRepository.dailyRecommend()
                if (daily.isNotEmpty()) secs += "每日推荐" to daily
                val niche = KugouHomeRepository.nicheTreasure()
                if (niche.isNotEmpty()) secs += "小众宝藏佳作" to niche
                if (secs.isNotEmpty()) {
                    _recSections.value = secs
                    return@launch
                }
            }
            val secs = ApiClient.recommend()
            // 网易云模式：每个分区剔除 QQ，只留 ncm
            val ncmSecs = secs.map { it.first to it.second.filter { s -> s.platform == "ncm" } }
                .filter { it.second.isNotEmpty() }.toMutableList()
            // 首页「每日推荐」跟随当前账号：用登录态个性化歌曲替换首个分区，公共数据仅作兜底
            val personal = try { NeteaseProfileRepository.loadPersonalizedSongs() } catch (e: Exception) { emptyList() }
            if (personal.isNotEmpty()) {
                val title = ncmSecs.firstOrNull()?.first ?: "每日推荐"
                val idx = if (ncmSecs.isNotEmpty()) 0 else -1
                if (idx >= 0) ncmSecs[idx] = title to personal
                else ncmSecs.add("每日推荐" to personal)
            }
            _recSections.value = ncmSecs
        }
    }

    fun loadHot() {
        viewModelScope.launch {
            _loading.value = true
            // 首页平台分流：酷狗走本机 so 实时数据；网易云只保留服务端数据里的 ncm，剔除 QQ 混合
            if (AppSettings.homePlatform == "kugou") {
                val kg = KugouHomeRepository.vipRecommend()
                if (kg.isNotEmpty()) {
                    _hotSongs.value = kg
                    _loading.value = false
                    return@launch
                }
                // 酷狗接口失败：留空由 UI 兜底，不回落到混合数据
                _hotSongs.value = emptyList()
                _loading.value = false
                return@launch
            }
            var songs = ApiClient.hot()
            // hot 失败/超时：用实时推荐分区兜底（fresh=1），避免首页永久"加载中"
            if (songs.isEmpty()) {
                val secs = ApiClient.recommend(fresh = true)
                songs = secs.flatMap { it.second }.distinctBy { it.key }
            }
            // 网易云模式：严格只留 ncm，绝不回落混合数据（QQ 不掺杂）
            val ncm = songs.filter { it.platform == "ncm" }
            _hotSongs.value = ncm
            _loading.value = false
        }
    }

    fun search(query: String, platform: String = "qq") {
        if (query.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            // 导入本地音源后：搜索也走插件（插件内部过滤翻唱、复刻服务端策略），
            // 保证搜到的是干净的原唱结果，播放再按 songId 精确取址。
            val local = if (com.peace.nativeapp.data.AppSettings.localSourceEnabled) {
                try { com.peace.nativeapp.lx.LxManager.search(query) } catch (e: Exception) { emptyList() }
            } else emptyList()
            _searchResults.value = if (local.isNotEmpty()) local
                else try { ApiClient.search(query, platform) } catch (e: Exception) { emptyList() }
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
        com.peace.nativeapp.player.PlayerController.playQueue(list, index) { s -> s.localUri.ifEmpty { null } }
        loadLyric(song)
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

    /** 自动续播补进来的歌曲 key，用于关闭续播时精准清除（不动用户自己的队列） */
    private val autoAddedKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** 自动续播：拉取推荐歌曲追加到当前播放队列（不打断当前播放） */
    fun addSimilar(onDone: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            val sections = ApiClient.recommend()
            val songs = sections.flatMap { it.second }.distinctBy { it.key }.take(30)
            com.peace.nativeapp.player.PlayerController.addToQueue(songs) { n ->
                // 记录真正被追加的歌，供关闭自动续播时清除
                songs.forEach { autoAddedKeys.add(it.key) }
                onDone?.invoke(n)
            }
        }
    }

    /**
     * 关闭自动续播：从播放队列里移除所有"自动补进来"的相似歌曲，恢复用户原始队列。
     * 正在播放的歌即使属于自动补歌也保留（避免播放中断），只在切到别的歌后这些 key 才彻底消失。
     */
    fun clearAutoAdded() {
        if (autoAddedKeys.isEmpty()) return
        val cur = com.peace.nativeapp.player.PlayerController.queue.value
        val currentKey = _currentSong.value?.key
        val filtered = cur.filter { it.key !in autoAddedKeys || it.key == currentKey }
        autoAddedKeys.clear()
        com.peace.nativeapp.player.PlayerController.setQueuePreservingCurrent(filtered)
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
        // 智能音效：点歌即按曲风自动匹配（collect 因 key 相同会跳过，这里必调）
        applySmartEq(song)
        com.peace.nativeapp.player.PlayerController.playQueue(list, index) { s ->
            // 按目标档位解析，缺档位自动降级，返回实际播放档位
            val (url, _) = resolvePlayable(s)
            if (url.isNotEmpty()) {
                probeAudio(url, s)
                url
            } else {
                // 明确可操作的提示（不再静默卡住）
                _libToast.value = if (com.peace.nativeapp.data.AppSettings.localSourceEnabled)
                    "「${s.name}」本地音源未解析到播放地址（已关闭云端播放）。可换 / 补充音源插件后重试。"
                else {
                    val plat = when (s.platform) {
                        "qq" -> "QQ音乐（已尝试用你登录的网易云/酷狗会员兜底仍失败；可在对应App开通会员）"
                        "ncm" -> "网易云音乐（已尝试会员兜底仍失败；非黑胶VIP仅30秒试听）"
                        "kugou" -> {
                            val why = try { yos.music.player.native.KugouApiService.lastResolveError } catch (e: Exception) { "" }
                            if (why.isNotBlank()) "酷狗取址失败：$why" else "酷狗（需概念版VIP登录）"
                        }
                        else -> s.platform
                    }
                    "「${s.name}」暂无可播放源：$plat。可导入音源或在对应App登录会员。"
                }
                null
            }
        }
        // 每首歌初次点击播放都向服务器请求歌词（带序号防旧结果覆盖）。
        // 放在 playQueue 之后：_currentIndex 已同步更新，原子岛歌词的 mediaId 才能对上当前项。
        loadLyric(song)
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
