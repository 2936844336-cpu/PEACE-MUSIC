package com.peace.nativeapp

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.MainViewModel
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.PeaceTheme
import com.peace.nativeapp.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // 全局崩溃捕获：把堆栈写到文件，方便定位机型相关闪退（不影响正常运行）
        try {
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                try {
                    val sw = java.io.StringWriter()
                    e.printStackTrace(java.io.PrintWriter(sw))
                    java.io.FileOutputStream(
                        java.io.File(cacheDir, "crash.log"), false
                    ).use { it.write(sw.toString().toByteArray()) }
                } catch (_: Exception) {}
                prev?.uncaughtException(t, e)
            }
        } catch (_: Exception) {}
        // 沉浸式状态栏/导航栏：内容绘制到系统栏背后，状态栏透明、图标浅色（深色主题）
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // 初始化网站数据客户端：恢复登录态 + 启用本地缓存（与网页端同源同机制）
        ApiClient.init(this)
        com.peace.nativeapp.data.AppSettings.init(this)
        com.peace.nativeapp.data.LyricCache.init(this)
        com.peace.nativeapp.data.LocalMusicEngine.bindContext(this)
        com.peace.nativeapp.ui.Haptics.init(this)
        com.peace.nativeapp.player.PlayerController.init(this)
        // Android 13+ 通知权限（媒体播放前台通知必需）
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                this, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        // 关闭系统给手势导航条自动加的对比度遮罩，让播放页取色背景真正铺满到底部小白条
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContent {
            com.peace.nativeapp.theme.PeaceTheme {
                var showOnboard by androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(!com.peace.nativeapp.data.AppSettings.onboardingDone)
                }
                if (showOnboard) {
                    com.peace.nativeapp.ui.OnboardingScreen(onFinish = { showOnboard = false })
                } else {
                    AppRoot(onReplayOnboarding = { showOnboard = true })
                }
            }
        }
    }
}

@Composable
private fun AppRoot(vm: MainViewModel = viewModel(), onReplayOnboarding: () -> Unit = {}) {
    val hot by vm.hotSongs.collectAsState()
    val results by vm.searchResults.collectAsState()
    val loading by vm.loading.collectAsState()
    val currentView by vm.currentView.collectAsState()
    val currentSong by vm.currentSong.collectAsState()
    val playing by vm.playerPlaying.collectAsState()
    val playerPos by vm.playerPosition.collectAsState()
    val playerDur by vm.playerDuration.collectAsState()
    val playerQueue by vm.playerQueue.collectAsState()
    val lyrics by vm.lyrics.collectAsState()
    val qualityLevel by vm.qualityLevel.collectAsState()
    val audioBadge by vm.audioBadge.collectAsState()
    val lyricSize by vm.lyricSize.collectAsState()
    val playProgress: Float = if (playerDur > 0) (playerPos.toFloat() / playerDur).coerceIn(0f, 1f) else 0f
    val playerVisible by vm.playerVisible.collectAsState()
    val recSections by vm.recSections.collectAsState()
    val charts by vm.charts.collectAsState()
    val featuredPlaylists by vm.featuredPlaylists.collectAsState()
    val realtimeCharts by vm.realtimeCharts.collectAsState()
    val vipRecommend by vm.vipRecommend.collectAsState()
    val newSongs by vm.newSongs.collectAsState()
    val newAlbums by vm.newAlbums.collectAsState()
    val fmPlayingStation by vm.fmPlayingStation.collectAsState()
    val favorites by vm.favorites.collectAsState()
    // 收藏桥接：把服务器收藏集合同步给播放页/歌词页/播放列表的星星，点击星星走服务器同步
    androidx.compose.runtime.LaunchedEffect(favorites) {
        com.peace.nativeapp.data.FavBridge.updateFrom(favorites)
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.peace.nativeapp.data.FavBridge.onToggle = { song -> vm.toggleFavorite(song) }
        com.peace.nativeapp.ui.NavBridge.onOpenArtist = { name, platform ->
            // 从播放页点歌手：先收起全屏播放页，艺人页在 dock 之下正常弹出
            vm.closePlayer(); vm.openArtist(name, platform)
        }
        com.peace.nativeapp.ui.NavBridge.onOpenAlbum = { s ->
            vm.closePlayer(); vm.openAlbum(s.album, s.artistText, s.platform, s.albumId ?: "")
        }
        com.peace.nativeapp.ui.NavBridge.onAddSimilar = { vm.addSimilar() }
        com.peace.nativeapp.ui.NavBridge.onPlaySong = { song, list ->
            val idx = list.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
            vm.playInQueue(list, idx)
        }
    }
    // 每次进入资料库页实时重拉：网页端新加的歌/收藏变动都能同步到 App
    androidx.compose.runtime.LaunchedEffect(currentView) {
        if (currentView == "library") vm.loadLibrary()
    }
    val history by vm.history.collectAsState()
    val playlists by vm.playlists.collectAsState()
    val syncing by vm.syncing.collectAsState()
    val libToast by vm.libToast.collectAsState()
    // 同步结果用系统 Toast 弹出（对齐网页端的明显提示），确保用户一定能看到
    val toastCtx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(libToast) {
        if (libToast.isNotBlank()) {
            android.widget.Toast.makeText(toastCtx, libToast, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val detail by vm.detailPage.collectAsState()
    val artistPage by vm.artistPage.collectAsState()
    val albumPage by vm.albumPage.collectAsState()
    val me by vm.me.collectAsState()
    val loggedIn by vm.loggedIn.collectAsState()
    val libPage by vm.libPage.collectAsState()
    val artistAvatars by vm.artistAvatars.collectAsState()
    var sortNewestFirst by remember { mutableStateOf(true) }

    var showMore by remember { mutableStateOf(false) }
    var showSearchPage by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAccount by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showAck by remember { mutableStateOf(false) }
    var showBackgroundGuide by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<com.peace.nativeapp.data.VersionInfo?>(null) }
    var updateUpToDate by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    val updateScope = androidx.compose.runtime.rememberCoroutineScope()
    val appCtx = androidx.compose.ui.platform.LocalContext.current

    // 状态栏随主题适配：浅色模式黑字、深色模式白字
    val isDark = com.peace.nativeapp.theme.currentIsDark.value
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    androidx.compose.runtime.LaunchedEffect(isDark) {
        if (activity != null) {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.isAppearanceLightStatusBars = !isDark
            controller.isAppearanceLightNavigationBars = !isDark
        }
    }

    val backdrop = rememberLayerBackdrop()
    val chromeState = rememberBottomChromeState()

    // 系统返回键：按层级返回上一级，而非直接退出
    androidx.activity.compose.BackHandler(enabled = showBackgroundGuide) { showBackgroundGuide = false }
    androidx.activity.compose.BackHandler(enabled = showAck) { showAck = false }
    androidx.activity.compose.BackHandler(enabled = showAbout && !showAck) { showAbout = false }
    androidx.activity.compose.BackHandler(enabled = showSettings && !showAbout && !showAck) { showSettings = false }
    androidx.activity.compose.BackHandler(enabled = showAccount && !showSettings) { showAccount = false }
    androidx.activity.compose.BackHandler(enabled = showSearchPage && !showSettings && !showAccount) { showSearchPage = false }
    androidx.activity.compose.BackHandler(enabled = showMore && !showSettings && !showAccount && !showSearchPage) { showMore = false }
    androidx.activity.compose.BackHandler(enabled = playerVisible && !showSettings && !showAccount && !showMore) {
        vm.closePlayer()
    }
    androidx.activity.compose.BackHandler(enabled = libPage != null && detail == null && !playerVisible && !showSettings && !showAccount && !showMore) {
        vm.closeLibPage()
    }
    androidx.activity.compose.BackHandler(enabled = detail != null && libPage == null && !playerVisible && !showSettings && !showAccount && !showMore) {
        vm.closeDetail()
    }
    androidx.activity.compose.BackHandler(enabled = currentView != "home" && detail == null && libPage == null && !playerVisible && !showSettings && !showAccount && !showMore) {
        vm.setView("home")
    }

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(backdrop).nestedScroll(bottomChromeScroll(chromeState))) {
            // 一级页与二级页同处 backdrop 采集层内，dock/mini 玻璃实时采样当前界面
            // 界面切换：柔和交叉淡化（渐变）
            androidx.compose.animation.AnimatedContent(
                targetState = currentView,
                transitionSpec = {
                    // SP AppTabsShell：四个 House 图层 alpha 交叉淡化 tween(200)，无位移无回弹
                    fadeIn(animationSpec = MotionSpecs.TabFade) togetherWith
                        fadeOut(animationSpec = MotionSpecs.TabFade)
                },
                label = "viewSwitch"
            ) { view ->
            when (view) {
                "search" -> SearchScreen(results, loading, true,
                    onSearch = { q, p -> vm.search(q, p) }, onPlay = { vm.playSong(it) },
                    onMore = { com.peace.nativeapp.ui.Haptics.click(appCtx); showMore = true },
                    onOpenSearch = { showSearchPage = true })
                "discover" -> DiscoverScreen(
                    charts = charts.map { ChartData(it.first, it.first, it.second, it.third) },
                    onPlay = { vm.playSong(it) },
                    onOpenChart = { name, songs -> vm.openDetail(name, "完整榜单", songs) },
                    onMore = { com.peace.nativeapp.ui.Haptics.click(appCtx); showMore = true }
                )
                "radio" -> RadioScreen(
                    stations = listOf(
                        Station("fav", "私人电台", "根据你的收藏随机播放", favorites.firstOrNull()?.cover ?: ""),
                        Station("3778678", "热歌电台", "全网最热 Top100", charts.find { it.second == "3778678" }?.third?.firstOrNull()?.cover ?: ""),
                        Station("19723756", "飙升电台", "正在飙升的新声音", charts.find { it.second == "19723756" }?.third?.firstOrNull()?.cover ?: ""),
                        Station("3779629", "新歌电台", "最新首发推荐", charts.find { it.second == "3779629" }?.third?.firstOrNull()?.cover ?: "")
                    ),
                    recent = history,
                    onPlayStation = { st ->
                        val songs = if (st.id == "fav") favorites else charts.find { it.second == st.id }?.third ?: hot
                        if (songs.isNotEmpty()) vm.playSong(songs.first())
                    },
                    onPlay = { vm.playSong(it) },
                    onOpenRecent = { songs -> vm.openDetail("新近内容", "", songs) },
                    onMore = { com.peace.nativeapp.ui.Haptics.click(appCtx); showMore = true }
                )
                "library" -> LibraryScreen(
                    favorites = favorites, history = history, playlists = playlists,
                    onPlay = { vm.playSong(it) },
                    onOpenAlbum = { album, artist, songs -> vm.openDetail(album, artist, songs) },
                    onOpenPlaylist = { pl -> vm.openPlaylist(pl.id, pl.name, pl.platformName) },
                    onOpenPlaylistsAll = { /* 全部歌单二级页：暂用列表占位 */ },
                    onPinPlaylist = { pl -> vm.pinPlaylist(pl.id, !pl.pinned) },
                    onDeletePlaylist = { pl -> vm.deletePlaylist(pl.id) },
                    onRefreshPlaylist = { pl -> vm.refreshPlaylist(pl.id) },
                    onSyncPlaylists = { vm.syncPlaylists() },
                    onImportPlaylist = { showImport = true },
                    onOpenCategory = { title, songs -> vm.openDetail(title, "", songs) },
                    onOpenLibPage = { page -> vm.openLibPage(page) },
                    sortNewestFirst = sortNewestFirst,
                    onToggleSort = { sortNewestFirst = !sortNewestFirst },
                    syncing = syncing,
                    toast = libToast,
                    onMore = { com.peace.nativeapp.ui.Haptics.click(appCtx); showMore = true },
                    loggedIn = loggedIn
                )
                else -> HomeScreen(
                    songs = hot, loading = loading, isDark = true,
                    recSections = recSections.map { HomeSection(it.first, it.second) },
                    history = history, favorites = favorites, hotSongs = hot,
                    charts = realtimeCharts.map { HomeChart(it.name, it.subtitle, it.songs) },
                    playlists = featuredPlaylists.ifEmpty { playlists },
                    onOpenChart = { title, songs -> vm.openDetail(title, "实时榜单", songs) },
                    vipRecommend = vipRecommend,
                    newSongs = newSongs,
                    newAlbums = newAlbums,
                    onPlay = { vm.playSong(it) },
                    onPlayList = { list, song -> vm.playListFrom(list, song) },
                    onOpenSection = { title, songs -> vm.openDetail(title, "", songs) },
                    onOpenPlaylist = { pl -> vm.openPlaylist(pl.id, pl.name, pl.platformName) },
                    onTogglePlay = { vm.togglePlay() },
                    onAddNext = { s -> com.peace.nativeapp.player.PlayerController.addNext(s) },
                    onArtist = { s -> vm.openArtist(s.artistText, s.platform) },
                    onShare = { s ->
                        updateScope.launch {
                            val url = com.peace.nativeapp.data.ApiClient.shareUrl(s)
                            val text = "正在听 ${s.name} - ${s.artistText} · PEACE MUSIC" + (if (!url.isNullOrEmpty()) "\n$url" else "")
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, text)
                            }
                            runCatching { appCtx.startActivity(android.content.Intent.createChooser(send, "分享歌曲")) }
                        }
                    },
                    onMore = { com.peace.nativeapp.ui.Haptics.click(appCtx); showMore = true },
                    currentKey = currentSong?.key ?: "",
                    currentSong = currentSong,
                    isPlaying = playing,
                    loggedIn = loggedIn,
                    fmPlayingStation = fmPlayingStation,
                    onSelectStation = { vm.setFmPlayingStation(it) },
                    onOpenRadio = { name, songs -> vm.openDetail(name, "私人电台", songs) }
                )
            }
            } // AnimatedContent

        // 搜索二级页（全屏覆盖，对齐网页搜索页）：SP 风格柔和淡入 + 轻微缩放
        androidx.compose.animation.AnimatedVisibility(
            visible = showSearchPage && currentView == "search",
            enter = androidx.compose.animation.fadeIn(animationSpec = androidx.compose.animation.core.tween(220)) +
                androidx.compose.animation.scaleIn(
                    animationSpec = androidx.compose.animation.core.tween(260), initialScale = 0.97f),
            exit = androidx.compose.animation.fadeOut(animationSpec = androidx.compose.animation.core.tween(160)) +
                androidx.compose.animation.scaleOut(
                    animationSpec = androidx.compose.animation.core.tween(180), targetScale = 0.98f)
        ) {
            com.peace.nativeapp.ui.SearchPage(
                currentKey = currentSong?.key ?: "",
                onBack = { showSearchPage = false },
                onPlay = { song, list -> vm.playListFrom(list, song) },
                onOpenArtist = { name, plat -> com.peace.nativeapp.ui.NavBridge.openArtist(name, plat) }
            )
        }

        if (showSettings) {
            SettingsScreen(
                onBack = { showSettings = false },
                onAccount = { showSettings = false; showAccount = true },
                onAbout = { showAbout = true },
                onDebugConsole = {
                    if (com.peace.nativeapp.liquid.DebugTuning.ENABLED) {
                        com.peace.nativeapp.liquid.DebugTuning.sheetOpen = true
                    }
                },
                onCheckUpdate = {
                    updateScope.launch {
                        val v = ApiClient.version()
                        val localCode = try {
                            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).longVersionCode.toInt()
                        } catch (e: Exception) { 0 }
                        updateInfo = v
                        updateUpToDate = v.codeNum <= localCode || v.version.isEmpty()
                    }
                },
                onBackgroundSettings = { showBackgroundGuide = true },
                onDefaultQualityApplied = { vm.applyDefaultQualityNow() },
                onClearCache = {
                    com.peace.nativeapp.data.LyricCache.clearAll()
                    ApiClient.clearCache()
                    try {
                        coil.ImageLoader(appCtx).let { il ->
                            il.memoryCache?.clear()
                            il.diskCache?.clear()
                        }
                    } catch (_: Exception) {}
                    android.widget.Toast.makeText(appCtx, "缓存已清理", android.widget.Toast.LENGTH_SHORT).show()
                }
            )
        }
        if (showAccount) {
            com.peace.nativeapp.ui.AccountPage(
                me = me,
                loggedIn = loggedIn,
                onBack = { showAccount = false },
                onLoggedIn = { vm.applyLogin(com.peace.nativeapp.data.ApiClient.token) },
                onLoggedOut = { vm.logout() },
                onProfileUpdated = { _, _ -> vm.loadMe() }
            )
        }

        // 关于 / 致谢：与账号页同层渲染（在 dock/mini 之下），dock 与迷你播放器常驻显示。
        // 三级页直接覆盖弹出：去掉 !showSettings，点关于立即显示、盖在设置页之上。
        if (showAbout && !showAccount) {
            com.peace.nativeapp.ui.AboutPage(
                onBack = { showAbout = false },
                onAck = { showAck = true },
                onReplayGuide = { showAbout = false; onReplayOnboarding() }
            )
            if (showAck) {
                com.peace.nativeapp.ui.AckPage(onBack = { showAck = false })
            }
        }

        // ===== 所有二级页统一渲染在 dock/mini 之下（与账号页同层）：dock 与迷你播放器常驻 =====

        // 艺人页 / 专辑页：不再盖在播放页之上。打开时先收起播放页，二级页在 dock 之下显示。
        if (artistPage != null && !playerVisible) {
            com.peace.nativeapp.ui.ArtistPage(
                name = artistPage!!.first, songs = artistPage!!.second,
                onBack = { vm.closeArtist() },
                onPlay = { vm.playSong(it) },
                onPlayAll = { list -> if (list.isNotEmpty()) vm.playListFrom(list, list.first()) },
                onOpenAlbum = { s -> vm.closeArtist(); vm.openAlbum(s.album, s.artistText, s.platform, s.albumId ?: "") },
                onShare = {}
            )
        }
        if (albumPage != null && !playerVisible) {
            com.peace.nativeapp.ui.AlbumPage(
                albumName = albumPage!!.first, artist = albumPage!!.second, songs = albumPage!!.third,
                onBack = { vm.closeAlbum() },
                onPlay = { vm.playListFrom(albumPage!!.third, it) },
                onPlayAll = { list -> if (list.isNotEmpty()) vm.playListFrom(list, list.first()) },
                onShare = {}, onDownload = {}
            )
        }

        // 列表二级页：淡入 + 轻微右滑入
        if (detail != null && !playerVisible) {
            androidx.compose.animation.AnimatedVisibility(
                visible = true,
                enter = fadeIn(animationSpec = androidx.compose.animation.core.tween(240)) +
                    slideInHorizontally(animationSpec = androidx.compose.animation.core.tween(260)) { it / 14 },
                exit = fadeOut(animationSpec = androidx.compose.animation.core.tween(180)) +
                    slideOutHorizontally(animationSpec = androidx.compose.animation.core.tween(200)) { it / 14 }
            ) {
                ListPageScreen(
                    title = detail!!.first, subtitle = detail!!.second,
                    songs = if (sortNewestFirst) detail!!.third else detail!!.third.reversed(),
                    onBack = { vm.closeDetail() },
                    onPlay = { vm.playListFrom(if (sortNewestFirst) detail!!.third else detail!!.third.reversed(), it) },
                    currentKey = currentSong?.key ?: "", isPlaying = playing
                )
            }
        }

        // 资料库专用二级页：柔和淡入 + 轻微缩放
        androidx.compose.animation.AnimatedVisibility(
            visible = libPage != null && !playerVisible,
            enter = androidx.compose.animation.fadeIn(animationSpec = androidx.compose.animation.core.tween(220)) +
                androidx.compose.animation.scaleIn(animationSpec = androidx.compose.animation.core.tween(260), initialScale = 0.97f),
            exit = androidx.compose.animation.fadeOut(animationSpec = androidx.compose.animation.core.tween(160)) +
                androidx.compose.animation.scaleOut(animationSpec = androidx.compose.animation.core.tween(180), targetScale = 0.98f)
        ) {
            when (libPage) {
                    "playlists" -> MyPlaylistsScreen(
                        playlists = playlists, onBack = { vm.closeLibPage() },
                        onOpenPlaylist = { pl -> vm.closeLibPage(); vm.openPlaylist(pl.id, pl.name, pl.platformName) },
                        onPin = { pl -> vm.pinPlaylist(pl.id, !pl.pinned) },
                        onRefresh = { pl -> vm.refreshPlaylist(pl.id) },
                        onDelete = { pl -> vm.deletePlaylist(pl.id) },
                        onSync = { vm.syncPlaylists() }
                    )
                    "artists" -> ArtistsScreen(
                        artists = vm.artists(), avatarMap = artistAvatars,
                        onBack = { vm.closeLibPage() },
                        onOpenArtist = { name -> vm.closeLibPage(); vm.search(name, "qq") },
                        onAvatar = { name -> vm.loadArtistAvatar(name) }
                    )
                    "albums" -> ListPageScreen(
                        title = "专辑", subtitle = "${favorites.distinctBy { it.album }.size} 张专辑",
                        songs = favorites.distinctBy { it.album }, albumMode = true,
                        onBack = { vm.closeLibPage() },
                        onPlay = { vm.playListFrom(favorites.distinctBy { it.album }, it) },
                        currentKey = currentSong?.key ?: "", isPlaying = playing
                    )
                    "recs" -> {
                        LaunchedEffect(Unit) { vm.syncPlaylists() }
                        ListPageScreen(
                            title = "专属推荐", subtitle = "服务器同步中…",
                            songs = hot, onBack = { vm.closeLibPage() }, onPlay = { vm.playListFrom(hot, it) },
                            currentKey = currentSong?.key ?: "", isPlaying = playing
                        )
                    }
                    "local" -> LocalMusicScreen(
                        onBack = { vm.closeLibPage() },
                        onPlayLocal = { tracks, idx -> vm.playLocalTracks(tracks, idx) },
                    )
                    "allplaylists" -> AllPlaylistsScreen(
                        playlists = playlists, onBack = { vm.closeLibPage() },
                        onOpenPlaylist = { pl -> vm.closeLibPage(); vm.openPlaylist(pl.id, pl.name, pl.platformName) },
                        onPin = { pl -> vm.pinPlaylist(pl.id, !pl.pinned) },
                        onRefresh = { pl -> vm.refreshPlaylist(pl.id) },
                        onDelete = { pl -> vm.deletePlaylist(pl.id) },
                        onSync = { vm.syncPlaylists() }, syncing = syncing
                    )
            }
        }

        }



        // 底部 chrome：mini + dock 折叠 + 播放页共享元素形变（常驻显示）
        if (true) {
        PlayerChrome(
                song = currentSong,
                playing = playing,
                activeView = currentView,
                backdrop = backdrop,
                playerOpen = playerVisible,
                chromeState = chromeState,
                onTab = { idx ->
                    // dock tab 优先级最高：强制清空所有二级/三级页与弹层，直接切到目标一级页
                    com.peace.nativeapp.ui.Haptics.click(appCtx)
                    showSettings = false
                    showAccount = false
                    showAbout = false
                    showAck = false
                    showSearchPage = false
                    showMore = false
                    showBackgroundGuide = false
                    showImport = false
                    updateInfo = null
                    vm.closeDetail()
                    vm.closeLibPage()
                    vm.closeArtist()
                    vm.closeAlbum()
                    vm.closePlayer()
                    vm.setView(TABS[idx])
                },
                onOpenPlayer = { vm.openPlayer() },
                onClosePlayer = { vm.closePlayer() },
                onTogglePlay = { vm.togglePlay() },
                onNext = { vm.nextSong() },
                onPrev = { vm.prevSong() },
                queue = playerQueue.ifEmpty { (favorites + history).distinctBy { it.key } },
                progress = playProgress,
                durationMs = playerDur,
                onSeek = { vm.seekTo(it) },
                lyrics = lyrics,
                onReorder = { from, to -> vm.moveQueueItem(from, to) },
                qualityLevel = qualityLevel,
                lyricSize = lyricSize,
                onQualityChange = { lv -> vm.changeQuality(lv) },
                onLyricSizeChange = { sz -> vm.setLyricSize(sz) },
                onSpeedChange = { sp -> vm.setSpeed(sp) },
                onSleep = { min -> vm.setSleep(min) },
                onEqChange = { p -> vm.setEq(p) },
                audioBadge = audioBadge
            )
        }

        // 二级页已统一移到 dock/mini 之下（见 backdrop 采集层内），dock 与迷你播放器常驻显示。

        // 三点菜单 / 设置 / 账户
        if (showMore && !showSettings && !showAccount) {
            MoreMenuSheet(
                onDismiss = { showMore = false },
                onSettings = { showMore = false; vm.loadMe(); showSettings = true },
                onAccount = { showMore = false; vm.loadMe(); showAccount = true }
            )
        }
        // 后台播放设置引导（机型检测 + 跳系统设置）
        if (showBackgroundGuide) {
            com.peace.nativeapp.ui.BackgroundPlayGuide(onDismiss = { showBackgroundGuide = false })
        }
        // 检查更新弹窗（检测后对比版本，不再直接下载）
        updateInfo?.let { vi ->
            val localVer = try {
                appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: ""
            } catch (e: Exception) { "" }
            com.peace.nativeapp.ui.UpdateDialog(
                info = vi,
                currentVersion = localVer,
                upToDate = updateUpToDate,
                onDismiss = { updateInfo = null }
            )
        }
        if (showImport) {
            ImportPlaylistSheet(
                onDismiss = { showImport = false },
                onImported = { title, songs ->
                    showImport = false
                    vm.loadPlaylists()
                    if (songs.isNotEmpty()) vm.openDetail(title, "${songs.size} 首", songs)
                }
            )
        }

        // 调试调控台（仅 debug 包可用）：渲染在最上层
        if (com.peace.nativeapp.liquid.DebugTuning.ENABLED) {
            com.peace.nativeapp.liquid.DebugConsoleSheet(
                onDismiss = { com.peace.nativeapp.liquid.DebugTuning.sheetOpen = false }
            )
        }
    }
}
