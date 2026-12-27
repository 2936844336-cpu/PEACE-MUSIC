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
        // 全局崩溃捕获：堆栈写到文件 + 写一份到 Download + 拉起崩溃显示页，方便定位机型相关闪退
        try {
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            val appCtx = applicationContext
            Thread.setDefaultUncaughtExceptionHandler { t, e ->
                val sw = java.io.StringWriter()
                e.printStackTrace(java.io.PrintWriter(sw))
                val text = sw.toString()
                try {
                    java.io.FileOutputStream(java.io.File(cacheDir, "crash.log"), false)
                        .use { it.write(text.toByteArray()) }
                    // 用户可访问：Download/peace_crash.log
                    val dl = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS)
                    if (dl != null) {
                        if (!dl.exists()) dl.mkdirs()
                        java.io.FileOutputStream(java.io.File(dl, "peace_crash.log"), false)
                            .use { it.write(text.toByteArray()) }
                    }
                } catch (_: Exception) {}
                try {
                    val intent = android.content.Intent(appCtx, com.peace.nativeapp.CrashActivity::class.java)
                    intent.putExtra("crash", text.take(12000))
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    appCtx.startActivity(intent)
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
        com.peace.nativeapp.lx.LxManager.init(this)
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
        // 系统媒体通知/媒体面板点击进来：标记待展开播放页（此时 AppRoot 尚未组合，用标志位等待）
        handleOpenPlayerIntent(intent)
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

    /** 系统媒体通知点击（SINGLE_TOP 复用实例时走 onNewIntent），标记展开播放页 */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleOpenPlayerIntent(intent)
    }

    private fun handleOpenPlayerIntent(intent: android.content.Intent?) {
        if (intent?.action == com.peace.nativeapp.player.PlaybackService.ACTION_OPEN_PLAYER) {
            com.peace.nativeapp.ui.NavBridge.openPlayerFromNotification()
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot(vm: MainViewModel = viewModel(), onReplayOnboarding: () -> Unit = {}) {
    val hot by vm.hotSongs.collectAsState()
    val results by vm.searchResults.collectAsState()
    val loading by vm.loading.collectAsState()
    val currentView by vm.currentView.collectAsState()
    val currentSong by vm.currentSong.collectAsState()
    val playing by vm.playerPlaying.collectAsState()
    // 播放进度是 80ms 级高频状态：这里只保留 State 引用，不在根页面读取 value。
    // value 的实际读取下沉到播放控件/歌词，避免每次走表都让整棵 AppRoot 参与重组。
    val playerPosState = vm.playerPosition.collectAsState()
    val playerDurState = vm.playerDuration.collectAsState()
    val playerQueue by vm.playerQueue.collectAsState()
    val lyrics by vm.lyrics.collectAsState()
    val lyricLoading by vm.lyricLoading.collectAsState()
    val qualityLevel by vm.qualityLevel.collectAsState()
    val audioBadge by vm.audioBadge.collectAsState()
    val lyricSize by vm.lyricSize.collectAsState()
    val playProgressState = remember {
        derivedStateOf {
            val duration = playerDurState.value
            if (duration > 0) {
                (playerPosState.value.toFloat() / duration).coerceIn(0f, 1f)
            } else 0f
        }
    }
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
    // 真实听歌时长累计：播放中每秒累加（Kasumi 同款本地统计，供听歌报告使用）
    androidx.compose.runtime.LaunchedEffect(playing) {
        if (playing) {
            while (true) {
                kotlinx.coroutines.delay(1000)
                if (!playing) break
                com.peace.nativeapp.data.ListenTimeTracker.tick(1000L)
            }
        }
    }
    // 收藏桥接：把服务器收藏集合同步给播放页/歌词页/播放列表的星星，点击星星走服务器同步
    androidx.compose.runtime.LaunchedEffect(favorites) {
        com.peace.nativeapp.data.FavBridge.updateFrom(favorites)
        com.peace.nativeapp.player.VivoIslandBridge.updateFavorites(favorites)
    }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.peace.nativeapp.data.FavBridge.onToggle = { song -> vm.toggleFavorite(song) }
        com.peace.nativeapp.ui.NavBridge.registerOpenPlayerHandler { vm.openPlayer() }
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
    // 首页下拉刷新状态（放在 refreshHome 之前声明，保证局部引用顺序正确）
    var homeRefreshing by remember { mutableStateOf(false) }
    val homeRefreshScope = androidx.compose.runtime.rememberCoroutineScope()

    // 首页平台切换（设置里改 homePlatform）后，立即清空旧平台数据并按新平台重拉首页全部数据源。
    // 只在平台真正变化时触发；冷启动首次组合不重复加载（init 已加载过，避免封面二次跳变）。
    val homePlatform = com.peace.nativeapp.data.AppSettings.homePlatformState.value
    var lastHomePlatform by remember { mutableStateOf(homePlatform) }
    androidx.compose.runtime.LaunchedEffect(homePlatform) {
        if (lastHomePlatform != homePlatform) {
            lastHomePlatform = homePlatform
            vm.switchHomePlatform()
        }
    }
    // 下拉刷新：重新拉取首页全部数据源，转圈至少展示 ~700ms  spinner 才收起
    fun refreshHome() {
        if (homeRefreshing) return
        homeRefreshing = true
        homeRefreshScope.launch {
            vm.loadHot()
            vm.loadRecommend()
            vm.loadCharts()
            // 下拉刷新时更新一批私人电台新歌（合并去重，不冲掉已累加列表）
            vm.refreshFm()
            kotlinx.coroutines.delay(750)
            homeRefreshing = false
        }
    }
    // 每次进入资料库页实时重拉：网页端新加的歌/收藏变动都能同步到 App
    androidx.compose.runtime.LaunchedEffect(currentView) {
        if (currentView == "library") vm.loadLibrary()
    }
    val history by vm.history.collectAsState()
    val cloudPlaylists by vm.playlists.collectAsState()
    // 酷狗、网易云歌单走本机（本机 so / 本机 cookie eapi）存在本地 MMKV，合并进资料库展示；QQ 仍走云端。
    val kugouLocalPlaylists by com.peace.nativeapp.data.KugouLocalPlaylists.playlists.collectAsState()
    val ncmLocalPlaylists by com.peace.nativeapp.data.NeteaseLocalPlaylists.playlists.collectAsState()
    // 本机歌单优先（同 id 覆盖云端旧记录），避免服务端残留的过期网易云歌单盖住本机新同步的数据
    val localPlaylists = ncmLocalPlaylists + kugouLocalPlaylists
    val playlists = localPlaylists + cloudPlaylists.filter { cp -> localPlaylists.none { it.id == cp.id } }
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
    val fmSongs by vm.fmSongs.collectAsState()
    val artistPage by vm.artistPage.collectAsState()
    val albumPage by vm.albumPage.collectAsState()
    // 页面关闭后的 150–190ms 退出动画仍使用最后一份数据，避免空状态闪变或崩溃。
    val detailMotion = rememberLastNonNull(detail)
    val artistMotion = rememberLastNonNull(artistPage)
    val albumMotion = rememberLastNonNull(albumPage)
    val me by vm.me.collectAsState()
    val loggedIn by vm.loggedIn.collectAsState()
    // 酷狗每日签到完成弹窗（每日首次打开 app 签到成功后弹一次）
    var showKugouSignDialog by remember { mutableStateOf(false) }
    var kugouSignDialogText by remember { mutableStateOf("") }
    // 打开 App 自动签到：每天首次打开执行一次，签到结果用弹窗明确提示。
    // 不依赖 loggedIn 这个异步 Compose 状态（启动瞬间为 false 会导致漏签），直接读持久化 token。
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!com.peace.nativeapp.data.AppSettings.kugouAutoSignIn) return@LaunchedEffect
        if (com.peace.nativeapp.data.ApiClient.token.isEmpty()) return@LaunchedEffect // PEACE 未登录
        val cal = java.util.Calendar.getInstance()
        val today = String.format(java.util.Locale.US, "%04d-%02d-%02d",
            cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH))
        if (com.peace.nativeapp.data.AppSettings.kgAutoSignDate == today) return@LaunchedEffect // 今天已执行
        kotlinx.coroutines.delay(2000) // 让首页与凭证就绪
        val kgOn = try { com.peace.nativeapp.data.ApiClient.kgStatus()?.optBoolean("loggedIn", false) == true } catch (e: Exception) { false }
        if (!kgOn) return@LaunchedEffect // 酷狗未登录静默跳过，不记日期便于登录后补签
        try {
            val result = com.peace.nativeapp.data.ApiClient.kgAutoSignInDetailed()
            // 只要真正发起过签到（成功/今日已签/失败）就记当天日期，避免同日反复请求
            if (result.first >= 0) com.peace.nativeapp.data.AppSettings.kgAutoSignDate = today
            // 签到成功（新签 / 今日已签）弹一次"酷狗每日签到完成"；失败静默，不打扰。
            if (result.first >= 0) {
                kugouSignDialogText = "酷狗每日签到完成"
                showKugouSignDialog = true
            }
        } catch (e: Exception) {
            android.util.Log.w("PEACE_AutoSign", "自动签到异常：${e.message}")
        }
    }
    val libPage by vm.libPage.collectAsState()
    val libPageMotion = rememberLastNonNull(libPage)
    val artistAvatars by vm.artistAvatars.collectAsState()
    var sortNewestFirst by remember { mutableStateOf(true) }

    var showMore by remember { mutableStateOf(false) }
    var showSearchPage by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAccount by remember { mutableStateOf(false) }
    var showNeteaseProfile by remember { mutableStateOf(false) }
    var showFmDetail by remember { mutableStateOf(false) }
    var pendingNcmBind by remember { mutableStateOf<String?>(null) }
    var showAbout by remember { mutableStateOf(false) }
    var showAck by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    var licenseAssetPath by remember { mutableStateOf<String?>(null) }
    var licenseTitle by remember { mutableStateOf("") }
    val licenseAssetMotion = rememberLastNonNull(licenseAssetPath)
    var showBackgroundGuide by remember { mutableStateOf(false) }
    var showLxManager by remember { mutableStateOf(false) }
    var showDataStorage by remember { mutableStateOf(false) }
    var showDiagLog by remember { mutableStateOf(false) }
    var showUserInterface by remember { mutableStateOf(false) }
    var showTenBandEq by remember { mutableStateOf(false) }
    var showAutoMix by remember { mutableStateOf(false) }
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
    androidx.activity.compose.BackHandler(enabled = licenseAssetPath != null) { licenseAssetPath = null }
    androidx.activity.compose.BackHandler(enabled = showLicenses && licenseAssetPath == null) { showLicenses = false }
    androidx.activity.compose.BackHandler(enabled = showAck && !showLicenses && licenseAssetPath == null) { showAck = false }
    androidx.activity.compose.BackHandler(enabled = showAbout && !showAck && !showLicenses && licenseAssetPath == null) { showAbout = false }
    androidx.activity.compose.BackHandler(enabled = showSettings && !showAbout && !showAck && !showLicenses &&
        licenseAssetPath == null && !showLxManager && !showDataStorage && !showDiagLog &&
        !showUserInterface && !showTenBandEq && !showAutoMix && !showAccount && !showNeteaseProfile && !showFmDetail) { showSettings = false }
    androidx.activity.compose.BackHandler(enabled = showTenBandEq) { showTenBandEq = false }
    androidx.activity.compose.BackHandler(enabled = showAutoMix) { showAutoMix = false }
    androidx.activity.compose.BackHandler(enabled = showLxManager) { showLxManager = false }
    androidx.activity.compose.BackHandler(enabled = showDataStorage) { showDataStorage = false }
    androidx.activity.compose.BackHandler(enabled = showDiagLog) { showDiagLog = false }
    androidx.activity.compose.BackHandler(enabled = showUserInterface) { showUserInterface = false }
    androidx.activity.compose.BackHandler(enabled = showNeteaseProfile) { showNeteaseProfile = false }
    androidx.activity.compose.BackHandler(enabled = showFmDetail) { showFmDetail = false }
    androidx.activity.compose.BackHandler(enabled = showAccount && !showNeteaseProfile) { showAccount = false }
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

    Box(Modifier.fillMaxSize().globalClickHaptics()) {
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
                    onMore = { com.peace.nativeapp.ui.Haptics.click(appCtx); showMore = true },
                    isKugou = com.peace.nativeapp.data.AppSettings.homePlatform == "kugou"
                )
                "radio" -> RadioScreen(
                    stations = listOf(
                        Station("fav", "私人电台", "根据你的收藏随机播放",
                            favorites.firstOrNull()?.cover?.takeIf { it.isNotBlank() }
                                ?: charts.firstOrNull()?.third?.firstOrNull()?.cover ?: ""),
                        // 封面取该电台榜单第一首歌的封面；先按 id 匹配，未命中再按榜单名兜底（本地 toplist id 可能与固定值不同）
                        Station("3778678", "热歌电台", "全网最热 Top100",
                            (charts.find { it.second == "3778678" } ?: charts.find { it.first == "热歌榜" })?.third?.firstOrNull()?.cover ?: ""),
                        Station("19723756", "飙升电台", "正在飙升的新声音",
                            (charts.find { it.second == "19723756" } ?: charts.find { it.first == "飙升榜" })?.third?.firstOrNull()?.cover ?: ""),
                        Station("3779629", "新歌电台", "最新首发推荐",
                            (charts.find { it.second == "3779629" } ?: charts.find { it.first == "新歌榜" })?.third?.firstOrNull()?.cover ?: "")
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
                    backdrop = backdrop,
                    recSections = recSections.map { HomeSection(it.first, it.second) },
                    history = history, favorites = favorites, hotSongs = hot,
                    charts = realtimeCharts.map { HomeChart(it.name, it.subtitle, it.songs) },
                    fmSongs = fmSongs,
                    onOpenFmDetail = { showFmDetail = true },
                    playlists = featuredPlaylists.ifEmpty { playlists },
                    onOpenChart = { title, songs -> vm.openDetail(title, "实时榜单", songs) },
                    vipRecommend = vipRecommend,
                    newSongs = newSongs,
                    newAlbums = newAlbums,
                    onPlay = { vm.playSong(it) },
                    onPlayList = { list, song -> vm.playListFrom(list, song) },
                    onOpenSection = { title, songs -> vm.openDetail(title, "", songs) },
                    onOpenPlaylist = { pl -> vm.openOnlinePlaylist(pl.id, pl.name, pl.platformName) },
                    onTogglePlay = { vm.togglePlay() },
                    onAddNext = { s -> com.peace.nativeapp.player.PlayerController.addNext(s) },
                    onArtist = { s -> vm.openArtist(s.artistText, s.platform) },
                    onShare = { s ->
                        updateScope.launch {
                            val url = com.peace.nativeapp.data.ApiClient.shareUrl(s)
                            val text = "正在听 ${s.name} - ${s.artistText} · Peace Music" + (if (!url.isNullOrEmpty()) "\n$url" else "")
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
                    onOpenRadio = { name, songs -> vm.openDetail(name, "私人电台", songs) },
                    isRefreshing = homeRefreshing,
                    onRefresh = { refreshHome() }
                )
            }
            } // AnimatedContent

        // 搜索二级页与其他二级页共用 Sonify 风格全局转场。
        SpPageTransition(visible = showSearchPage && currentView == "search") {
            com.peace.nativeapp.ui.SearchPage(
                currentKey = currentSong?.key ?: "",
                onBack = { showSearchPage = false },
                onPlay = { song, list -> vm.playListFrom(list, song) },
                onOpenArtist = { name, plat -> com.peace.nativeapp.ui.NavBridge.openArtist(name, plat) }
            )
        }

        SpPageTransition(visible = showSettings) {
            SettingsScreen(
                onBack = { showSettings = false },
                onAccount = { showAccount = true },
                onAbout = { showAbout = true },
                onDebugConsole = {
                    if (com.peace.nativeapp.liquid.DebugTuning.ENABLED) {
                        com.peace.nativeapp.liquid.DebugTuning.sheetOpen = true
                    }
                },
                onUserInterface = { showUserInterface = true },
                onBackgroundSettings = { showBackgroundGuide = true },
                onLxManager = { showLxManager = true },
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
                },
                onDataStorage = { showDataStorage = true },
                onDiagLog = { showDiagLog = true },
                onTenBandEq = { showTenBandEq = true },
                onAutoMix = { showAutoMix = true }
            )
        }
        SpPageTransition(visible = showTenBandEq) {
            com.peace.nativeapp.ui.TenBandEqScreen(onBack = { showTenBandEq = false })
        }
        SpPageTransition(visible = showAutoMix) {
            com.peace.nativeapp.ui.AutoMixScreen(onBack = { showAutoMix = false })
        }
        SpPageTransition(visible = showDiagLog) {
            com.peace.nativeapp.ui.DiagnosticLogScreen(onBack = { showDiagLog = false })
        }
        SpPageTransition(visible = showLxManager) {
            com.peace.nativeapp.ui.LxSourceManager(onBack = { showLxManager = false })
        }
        SpPageTransition(visible = showDataStorage) {
            com.peace.nativeapp.ui.DataStorageScreen(onBack = { showDataStorage = false })
        }
        SpPageTransition(visible = showUserInterface) {
            com.peace.nativeapp.ui.UserInterfacePage(onBack = { showUserInterface = false })
        }
        SpPageTransition(visible = showAccount) {
            com.peace.nativeapp.ui.AccountPage(
                me = me,
                loggedIn = loggedIn,
                onBack = { showAccount = false },
                onLoggedIn = { vm.applyLogin(com.peace.nativeapp.data.ApiClient.token) },
                onLoggedOut = { vm.logout() },
                onProfileUpdated = { _, _ -> vm.loadMe() },
                onOpenNeteaseProfile = { showNeteaseProfile = true },
                autoBindPlatform = pendingNcmBind,
                onAutoBindConsumed = { pendingNcmBind = null }
            )
        }
        // 私人电台二级页（SP 图三样式：大标题+随心聆听+播放/随机播放+歌曲列表）
        SpPageTransition(visible = showFmDetail) {
            com.peace.nativeapp.ui.PersonalFmPage(
                initialSongs = fmSongs,
                isKugou = com.peace.nativeapp.data.AppSettings.homePlatform == "kugou",
                onUpdateFm = { list ->
                    vm.updateFmSongs(com.peace.nativeapp.data.AppSettings.homePlatform, list)
                },
                onBack = { showFmDetail = false },
                onPlayList = { list, s -> vm.playListFrom(list, s) },
                onPlay = { s -> vm.playSong(s) },
                onAddNext = { s -> com.peace.nativeapp.player.PlayerController.addNext(s) },
                onFav = { s ->
                    com.peace.nativeapp.data.FavBridge.toggle(s)
                    android.widget.Toast.makeText(appCtx, "已更新资料库", android.widget.Toast.LENGTH_SHORT).show()
                },
                onArtist = { s -> vm.openArtist(s.artistText, s.platform) },
                onShare = { s ->
                    updateScope.launch {
                        val url = com.peace.nativeapp.data.ApiClient.shareUrl(s)
                        val text = "正在听 ${s.name} - ${s.artistText} · Peace Music" + (if (!url.isNullOrEmpty()) "\n$url" else "")
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, text)
                        }
                        runCatching { appCtx.startActivity(android.content.Intent.createChooser(send, "分享歌曲")) }
                    }
                },
                currentKey = currentSong?.key ?: ""
            )
        }
        SpPageTransition(visible = showNeteaseProfile) {
            com.peace.nativeapp.ui.NeteaseProfilePage(
                onBack = { showNeteaseProfile = false },
                onPlay = { s -> vm.playSong(s) },
                // 退出网易云登录：清本机 MMKV 凭证 → 关报告页 → 回账号页自动弹扫码登录
                onLogout = {
                    com.peace.nativeapp.data.NeteaseLocalApi.clearLogin()
                    com.peace.nativeapp.data.NeteaseLocalPlaylists.clear()  // 清本机歌单缓存，避免串号
                    showNeteaseProfile = false
                    showAccount = true
                    pendingNcmBind = "ncm"
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { vm.loadMe() }
                    }
                }
            )
        }

        // 关于 / 致谢：与账号页同层渲染（在 dock/mini 之下），dock 与迷你播放器常驻显示。
        // 三级页直接覆盖弹出：去掉 !showSettings，点关于立即显示、盖在设置页之上。
        SpPageTransition(visible = showAbout && !showAccount) {
            com.peace.nativeapp.ui.AboutPage(
                onBack = { showAbout = false },
                onAck = { showAck = true },
                onLicenses = { showLicenses = true },
                onReplayGuide = { showAbout = false; onReplayOnboarding() },
                onCheckUpdate = {
                    updateScope.launch {
                        val v = ApiClient.version(com.peace.nativeapp.BuildConfig.APPLICATION_ID)
                        val localCode = try {
                            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).longVersionCode.toInt()
                        } catch (e: Exception) { 0 }
                        updateInfo = v
                        updateUpToDate = v.codeNum <= localCode || v.version.isEmpty()
                    }
                }
            )
            SpPageTransition(visible = showAck) {
                com.peace.nativeapp.ui.AckPage(onBack = { showAck = false })
            }
            SpPageTransition(visible = showLicenses) {
                com.peace.nativeapp.ui.LicensePage(
                    onBack = { showLicenses = false },
                    onOpenLicense = { asset, title ->
                        licenseAssetPath = asset; licenseTitle = title
                    }
                )
                SpPageTransition(visible = licenseAssetPath != null) {
                    com.peace.nativeapp.ui.LicenseTextPage(
                        asset = licenseAssetMotion ?: licenseAssetPath.orEmpty(), title = licenseTitle,
                        onBack = { licenseAssetPath = null }
                    )
                }
            }
        }

        // ===== 所有二级页统一渲染在 dock/mini 之下（与账号页同层）：dock 与迷你播放器常驻 =====

        // 艺人页 / 专辑页：不再盖在播放页之上。打开时先收起播放页，二级页在 dock 之下显示。
        SpPageTransition(visible = artistPage != null && !playerVisible) {
            com.peace.nativeapp.ui.ArtistPage(
                name = artistMotion!!.first, songs = artistMotion!!.second,
                onBack = { vm.closeArtist() },
                onPlay = { vm.playSong(it) },
                onPlayAll = { list -> if (list.isNotEmpty()) vm.playListFrom(list, list.first()) },
                onOpenAlbum = { s -> vm.closeArtist(); vm.openAlbum(s.album, s.artistText, s.platform, s.albumId ?: "") },
                onShare = {}
            )
        }
        SpPageTransition(visible = albumPage != null && !playerVisible) {
            com.peace.nativeapp.ui.AlbumPage(
                albumName = albumMotion!!.first, artist = albumMotion!!.second, songs = albumMotion!!.third,
                onBack = { vm.closeAlbum() },
                onPlay = { vm.playListFrom(albumMotion!!.third, it) },
                onPlayAll = { list -> if (list.isNotEmpty()) vm.playListFrom(list, list.first()) },
                onShare = {}, onDownload = {}
            )
        }

        // 列表二级页与其他页面共用同一套全局转场，返回时也保留退出动画。
        SpPageTransition(visible = detail != null && !playerVisible) {
            ListPageScreen(
                title = detailMotion!!.first, subtitle = detailMotion!!.second,
                songs = if (sortNewestFirst) detailMotion!!.third else detailMotion!!.third.reversed(),
                onBack = { vm.closeDetail() },
                onPlay = { vm.playListFrom(if (sortNewestFirst) detailMotion!!.third else detailMotion!!.third.reversed(), it) },
                currentKey = currentSong?.key ?: "", isPlaying = playing
            )
        }

        // 资料库专用二级页同样使用全局统一转场。
        SpPageTransition(visible = libPage != null && !playerVisible) {
            when (libPageMotion) {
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



        // 顶栏玻璃遮罩已按需求移除（不做实时录屏采样），避免 backdrop 首帧二次采样引发的机型闪退。
        // 底部 chrome 仍保留 backdrop 采集，mini/dock 液态玻璃不受影响。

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
                    showLicenses = false
                    licenseAssetPath = null
                    showSearchPage = false
                    showMore = false
                    showUserInterface = false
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
                progressState = playProgressState,
                durationState = playerDurState,
                onSeek = { vm.seekTo(it) },
                lyrics = lyrics,
                lyricLoading = lyricLoading,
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
        // 酷狗每日签到完成弹窗（每天首次打开 app 签到成功后弹一次）
        if (showKugouSignDialog) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showKugouSignDialog = false },
                title = { androidx.compose.material3.Text("签到成功") },
                text = { androidx.compose.material3.Text(kugouSignDialogText) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { showKugouSignDialog = false }) {
                        androidx.compose.material3.Text("知道了")
                    }
                }
            )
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
