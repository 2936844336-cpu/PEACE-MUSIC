package com.peace.nativeapp.ui

import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsAnchor
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.LyricsFade
import com.mocharealm.accompanist.lyrics.ui.composable.lyrics.KaraokeLyricsView
import com.mocharealm.accompanist.lyrics.ui.composable.list.rememberLyricsLazyListState
import com.mocharealm.accompanist.lyrics.ui.motion.LyricsMotionProfile
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 网页端 1:1 播放页内容。
 * 背景：封面取色纯色渐变（c1 0%→c1 52%→c2 100%），不再是封面大图模糊。
 * 封面模式 / 歌词模式（点封面切换），歌词可滑动 + 随播放自动滚动 + 沉浸式。
 * 底部三个面板：三点菜单 / 历史记录(全屏) / 评论。
 */
@Composable
fun WebPlayerContent(
    song: Song,
    playing: Boolean,
    c1: Color,
    c2: Color,
    backdrop: com.kyant.backdrop.Backdrop,
    progressState: State<Float>,
    durationState: State<Long>,
    onDismiss: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    queue: List<Song> = emptyList(),
    lyrics: List<com.peace.nativeapp.data.LyricLine> = emptyList(),
    lyricLoading: Boolean = false,
    onReorder: (Int, Int) -> Unit = { _, _ -> },
    qualityLevel: String = "lossless",
    lyricSize: Int = 25,
    onQualityChange: (String) -> Unit = {},
    onLyricSizeChange: (Int) -> Unit = {},
    onSpeedChange: (Float) -> Unit = {},
    onSleep: (Int) -> Unit = {},
    onEqChange: (String) -> Unit = {},
    audioBadge: String = "",
) {
    var lyricMode by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var moreAnchorBounds by remember { mutableStateOf(androidx.compose.ui.unit.IntRect.Zero) }
    var mainMoreBounds by remember { mutableStateOf(androidx.compose.ui.unit.IntRect.Zero) }
    var showQuality by remember { mutableStateOf(false) }
    var showDownload by remember { mutableStateOf(false) }
    var showArtistEntry by remember { mutableStateOf(false) }
    var currentSleepMinutes by remember { mutableIntStateOf(0) }
    var showQueue by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    var showAudioOutput by remember { mutableStateOf(false) }
    // 当前音频输出设备（蓝牙连接时投屏按钮变耳机图标 + 名字）
    val ctxNow = androidx.compose.ui.platform.LocalContext.current
    val activeOutput = rememberActiveOutput(ctxNow)
    // 收藏状态：从服务器收藏集合实时派生（与网页端/资料库同步）
    val favKeys by com.peace.nativeapp.data.FavBridge.keys.collectAsState()
    val isFav = favKeys.contains(song.key)
    // 发音/翻译开关：持久化到 AppSettings，跨歌曲/重启保持；可观察状态供菜单与歌词实时联动
    val showTranslation by com.peace.nativeapp.data.AppSettings.showTranslationState
    val showPhonetic by com.peace.nativeapp.data.AppSettings.showPhoneticState
    var showLyricMenu by remember { mutableStateOf(false) } // 翻译按钮的二级菜单（发音/翻译/字号）
    var lyricMenuPresent by remember { mutableStateOf(false) }
    var qualityPresent by remember { mutableStateOf(false) }
    LaunchedEffect(showLyricMenu) { if (showLyricMenu) lyricMenuPresent = true }
    LaunchedEffect(showQuality) { if (showQuality) qualityPresent = true }
    // 播放页大图用高清档（酷狗 stdmusic 400→1000），避免 500x500 在 3x 屏被拉糊；
    // 列表/缩略图仍走 imageUrl(500) 省流量。
    val coverModel = if (song.cover.isNotEmpty()) ApiClient.hdCoverUrl(song.cover) else null
    // 渐进式加载：高清图下载期间先用「低清 500 档」的内存缓存图占位（列表页已加载过，缓存命中），
    // 下载完成后 crossfade 覆盖。这样切进播放页不会先闪一下 ic_launcher 音符占位图。
    val lowCoverModel = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null
    val coverImageRequest = remember(coverModel, lowCoverModel, ctxNow) {
        if (coverModel != null) {
            coil.request.ImageRequest.Builder(ctxNow)
                .data(coverModel)
                .placeholderMemoryCacheKey(lowCoverModel) // 复用低清缓存当占位，消除空窗
                .crossfade(true)
                .build()
        } else null
    }
    // 占位改为中性淡色（而非音符图标）：冷启动低清也没缓存时不露难看的音符；真失败才显示 error 图
    val neutralPlaceholder = remember { androidx.compose.ui.graphics.painter.ColorPainter(Color.White.copy(0.08f)) }

    // 复刻 Sonify：歌词页播放中约 2 秒后隐藏控制 UI，进入全屏沉浸歌词；任意交互恢复并重新计时
    var controlsVisible by remember { mutableStateOf(true) }
    var lastInteraction by remember { mutableLongStateOf(0L) }
    // 是否正在拖动音轨分离音量条。拖动期间冻结自动隐藏计时——用户明确要求：
    // 「调节音量时先不进全屏歌词，调节完了再进」。松手后才恢复 2 秒隐藏计时。
    var vocalDragging by remember { mutableStateOf(false) }
    fun revealControls() { controlsVisible = true; lastInteraction = System.currentTimeMillis() }
    LaunchedEffect(lyricMode, playing, controlsVisible, lastInteraction, vocalDragging) {
        if (lyricMode && playing && controlsVisible && !vocalDragging) {
            kotlinx.coroutines.delay(2000)
            // delay 期间可能开始拖动，需再次确认未被拖动才真正隐藏
            if (!vocalDragging) controlsVisible = false
        }
    }
    LaunchedEffect(lyricMode, playing) {
        if (!lyricMode || !playing) controlsVisible = true
    }
    // 切歌/进入时重置
    LaunchedEffect(song.id) { controlsVisible = true; lyricMode = false }

    // 三点菜单打开时振动（覆盖所有 showMenu=true 的入口：歌名行/歌词页/播放列表页）
    val menuCtx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(showMenu) {
        if (showMenu) Haptics.click(menuCtx)
    }

    // Apple Music 风格流光动态背景：直接复用封面图，三层反向旋转 + 过饱和 + 模糊，
    // 全部在后台小画布完成，UI 线程只放大 blit；暂停时冻结时钟省电。无素材依赖。
    // 由「设置 > 用户界面 > 流光动态背景」开关实时控制；关闭时不下载封面、恢复静态渐变，更省电。
    val flowEnabled by com.peace.nativeapp.data.AppSettings.flowBackgroundState
    // 流光背景用低清 500 档（列表页已缓存、秒出），不用高清 coverModel——
    // 流光会被降采样到 256px 再铺满，用 1000 档不但浪费，还要二次下载造成进入时空窗闪烁。
    // 关闭时传 null：rememberCoverBitmap 内部跳过下载，不产生网络开销。
    val flowCover = rememberCoverBitmap(if (flowEnabled) lowCoverModel else null)
    // 菜单实时玻璃采样层：只包裹流光+内容，菜单覆盖层在其外，避免 backdrop 自引用。
    val menuBackdrop = rememberLayerBackdrop()
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().layerBackdrop(menuBackdrop)) {
        if (flowEnabled) {
            AppleFlowBackground(
                coverBitmap = flowCover,
                c1 = c1,
                c2 = c2,
                animate = playing,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // 关闭流光：静止显示模糊封面（无动画），叠取色渐变保证白字可读。
            // AsyncImage 复用 Coil 内存缓存（封面在页面里已加载），不额外下载。
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c1, c1, c2))))
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel, contentDescription = null,
                    modifier = Modifier.fillMaxSize().blur(48.dp).graphicsLayer { alpha = 0.55f },
                    contentScale = ContentScale.Crop
                )
            }
            Box(Modifier.fillMaxSize().background(Color.Black.copy(0.18f)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                Color.Black.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.30f)
            ))))
        }
        // #nowplaying 容器：与播放列表面板同一水平线（去掉多余的顶部占位）
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 22.dp)
            .padding(top = 14.dp, bottom = 8.dp)) {
            // ===== SP 同款共享元素方案：封面大图 ↔ 顶栏小图 是同一张图 morph，歌名行也是共享元素 =====
            // 用 AnimatedContent + sharedElement，避免"两套图/两套歌名行"在过渡中间态串位。
            Box(Modifier.weight(1f, fill = true).fillMaxWidth()) {
                androidx.compose.animation.SharedTransitionLayout(Modifier.fillMaxSize()) {
                val coverTransform = BoundsTransform { initial, target ->
                    if (target.width > initial.width) {
                        androidx.compose.animation.core.snap()  // 小→大：瞬间（返回播放页不飞）
                    } else {
                        spring<androidx.compose.ui.geometry.Rect>(0.96f, 400f)  // 大→小：spring morph
                    }
                }
                androidx.compose.animation.AnimatedContent(
                    targetState = lyricMode,
                    transitionSpec = {
                        if (targetState) {
                            // 进入歌词：封面页旧内容（尤其底部 24sp 大歌名行）必须【立即】消失，
                            // 否则它挂在屏幕底部慢慢淡出，看起来就是"顶部歌名的重影闪在底部"。
                            // 封面大→小的平滑 morph 完全由 sharedElement 的 boundsTransform 负责，
                            // 与这里的淡出时长无关，因此用 snap 不会影响形变动画。
                            fadeIn(animationSpec = snap()) togetherWith fadeOut(animationSpec = snap())
                        } else {
                            fadeIn(animationSpec = snap()) togetherWith fadeOut(animationSpec = snap())
                        }
                    },
                    label = "coverMorph"
                ) { isLyric ->
                    with(this@SharedTransitionLayout) {
                        with(this@AnimatedContent) {
                            if (!isLyric) {
                                // 封面模式：大图 + 歌名行（共享元素起点）
                                Column(Modifier.fillMaxSize()) {
                                    val bigMetrics = com.peace.nativeapp.ui.LargeScreen.metrics()
                                    // 封面大小【跟随播放状态】（扒 SP 录屏）：播放中放大到 1.18，暂停恢复 1.0。
                                    val coverScale by animateFloatAsState(
                                        targetValue = if (playing) 1.18f else 1f,
                                        animationSpec = spring(0.8f, 500f),
                                        label = "coverScale")
                                    Box(Modifier.weight(1f, fill = true).fillMaxWidth().padding(top = 18.dp, bottom = 20.dp),
                                        contentAlignment = Alignment.Center) {
                                        // [COVERFADE] sharedElement 挂到稳定 Box 上保持 morph；
                                        // 内部用 Crossfade 按歌曲切换做旧封面淡出→新封面淡入，消除切歌硬切闪一下。
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .sharedElement(
                                                    rememberSharedContentState("playerCover"),
                                                    this@AnimatedContent, boundsTransform = coverTransform)
                                                .graphicsLayer {
                                                    scaleX = coverScale; scaleY = coverScale
                                                }
                                                .size(bigMetrics.coverSize)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(Color.White.copy(0.08f))
                                                .clickable { lyricMode = true }
                                        ) {
                                            Crossfade(
                                                targetState = song.cover,
                                                animationSpec = tween(300),
                                                label = "coverSwapBig"
                                            ) { coverUrl ->
                                                AsyncImage(
                                                    model = if (coverUrl.isNotEmpty()) coil.request.ImageRequest.Builder(ctxNow)
                                                        .data(ApiClient.hdCoverUrl(coverUrl))
                                                        .placeholderMemoryCacheKey(ApiClient.imageUrl(coverUrl))
                                                        .build() else null,
                                                    contentDescription = "封面",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop,
                                                    placeholder = neutralPlaceholder, error = painterResource(R.mipmap.ic_launcher))
                                            }
                                        }
                                    }
                                    MetaRowShared(song, isFav, { com.peace.nativeapp.data.FavBridge.toggle(song) },
                                        { showMenu = true }, this@AnimatedContent,
                                        onArtist = { showArtistEntry = true },
                                        hideMore = true,
                                        onMoreBounds = { moreAnchorBounds = it; mainMoreBounds = it })
                                }
                            } else {
                                // 歌词模式：顶部小图（共享元素终点，同一张图 morph）+ 歌名行 + 歌词
                                Column(Modifier.fillMaxSize()) {
                                    Row(
                                        Modifier.fillMaxWidth().height(52.dp)
                                            .clickable { revealControls() },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // [COVERFADE] 歌词页顶部小图同样做封面交叉过渡，保持 morph。
                                        Box(
                                            modifier = Modifier
                                                .sharedElement(
                                                    rememberSharedContentState("playerCover"),
                                                    this@AnimatedContent, boundsTransform = coverTransform)
                                                .size(52.dp).clip(RoundedCornerShape(8.dp))
                                                .clickable { lyricMode = false }
                                        ) {
                                            Crossfade(
                                                targetState = song.cover,
                                                animationSpec = tween(300),
                                                label = "coverSwapSmall"
                                            ) { coverUrl ->
                                                AsyncImage(
                                                    model = if (coverUrl.isNotEmpty()) coil.request.ImageRequest.Builder(ctxNow)
                                                        .data(ApiClient.hdCoverUrl(coverUrl))
                                                        .placeholderMemoryCacheKey(ApiClient.imageUrl(coverUrl))
                                                        .build() else null,
                                                    contentDescription = "返回播放页",
                                                    modifier = Modifier.fillMaxSize(),
                                                    contentScale = ContentScale.Crop,
                                                    placeholder = neutralPlaceholder, error = painterResource(R.mipmap.ic_launcher))
                                            }
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(song.name, color = Color.White, fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold, maxLines = 1,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                                            Text(song.artistText, color = Color.White.copy(0.6f), fontSize = 12.5.sp, maxLines = 1,
                                                modifier = Modifier.clickable { showArtistEntry = true })
                                        }
                                        FavStar(isFav) { com.peace.nativeapp.data.FavBridge.toggle(song) }
                                        Spacer(Modifier.width(8.dp))
                                        CircleIcon(
                                            R.drawable.ic_nowplaying_more, "更多",
                                            onBounds = { mainMoreBounds = it; moreAnchorBounds = it },
                                            hidden = true,
                                        ) { showMenu = true }
                                    }
                                    Box(Modifier.weight(1f, fill = true).fillMaxWidth()) {
                                        LyricsView(
                                            lyrics = lyrics,
                                            loading = lyricLoading,
                                            onSeek = onSeek,
                                            totalDurationMs = durationState.value.takeIf { it > 0 } ?: song.duration,
                                            playing = playing,
                                            showTranslation = showTranslation,
                                            showPhonetic = showPhonetic,
                                            lyricSize = lyricSize,
                                                onInteract = { revealControls() },
                                                // 反方向：下滑（手指往下、往上翻歌词）显示控件；上滑隐藏
                                                onScrollUp = { controlsVisible = false },
                                                onScrollDown = { revealControls() },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
                // ===== 歌词模式：控件覆盖层 =====
                // 歌词区(Box151)全屏且高度恒定 → 不闪、满屏歌词；歌词自身 bottomFade 在控件区淡出 →
                // 不透视、无背景遮罩层、无色差；控件 alpha 淡出，enabled=false 隐藏时不误触。
                if (lyricMode) {
                    val ctrlAlpha by androidx.compose.animation.core.animateFloatAsState(
                        targetValue = if (controlsVisible) 1f else 0f,
                        animationSpec = tween(200), label = "ctrlAlpha")
                    Column(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                            .graphicsLayer { alpha = ctrlAlpha }
                    ) {
                        // 翻译按钮（左）与人声分离控件（右）对称排列，均随 controlsVisible 显隐。
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            if (com.peace.nativeapp.data.LyricParser.hasLyricDecorations(lyrics)) {
                                TransBubbleButton(on = showTranslation || showPhonetic) {
                                    showLyricMenu = true; revealControls()
                                }
                            } else {
                                Spacer(Modifier.size(40.dp))
                            }
                            com.peace.nativeapp.ui.VocalSlider(
                                onDragState = { dragging -> vocalDragging = dragging }
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        WithPlaybackProgress(progressState, durationState, song.duration) { progress, durationMs ->
                            PlayerControls(playing, progress, durationMs, onTogglePlay, onPrev, onNext, onSeek,
                                onLyrics = { lyricMode = !lyricMode },
                                onQueue = { showQueue = true },
                                onCast = { showAudioOutput = true; revealControls() }, activeOutput = activeOutput,
                                currentLevel = qualityLevel, onQualityClick = { showQuality = true; revealControls() },
                                audioBadge = audioBadge, enabled = controlsVisible,
                                lyricsOn = lyricMode && !showQueue, queueOn = showQueue)
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }
            // 封面模式：控件占布局，歌名行 MetaRowShared 自然落在控件上方，恢复原播放页布局
            if (!lyricMode) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(14.dp))
                    WithPlaybackProgress(progressState, durationState, song.duration) { progress, durationMs ->
                        PlayerControls(playing, progress, durationMs, onTogglePlay, onPrev, onNext, onSeek,
                            onLyrics = { lyricMode = true },
                            onQueue = { showQueue = true },
                            onCast = { showAudioOutput = true }, activeOutput = activeOutput,
                            currentLevel = qualityLevel, onQualityClick = { showQuality = true; revealControls() },
                            audioBadge = audioBadge,
                            lyricsOn = lyricMode && !showQueue, queueOn = showQueue)
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
            }
        }

        // ===== 面板层 =====
        PlayerMoreMenu(
                currentLevel = qualityLevel,
                lyricSize = lyricSize,
                speed = com.peace.nativeapp.data.AppSettings.playbackSpeed,
                sleepMinutes = currentSleepMinutes,
                menuBgColor = c1,
                eqPreset = com.peace.nativeapp.data.AppSettings.eqPresetState.value,
                onQuality = { showMenu = false; showQuality = true },
                onLyricSize = { onLyricSizeChange(it) },
                onSpeed = { onSpeedChange(it) },
                onSleep = { m -> currentSleepMinutes = m; onSleep(m) },
                onSleepAfterSong = { com.peace.nativeapp.data.AppSettings.sleepAfterSong = it },
                onEq = { onEqChange(it) },
                onArtist = { showMenu = false; com.peace.nativeapp.ui.NavBridge.openArtist(song.artistText, song.platform) },
                onAlbum = { showMenu = false; com.peace.nativeapp.ui.NavBridge.openAlbum(song) },
                onAddPlaylist = {
                    com.peace.nativeapp.data.FavBridge.toggle(song)
                    toast(menuCtx, if (isFav) "已从资料库移除" else "已添加到资料库")
                    showMenu = false
                },
                onShare = {
                    // 对齐网页：请求服务器生成歌曲短链，分享文本带链接
                    kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        val url = com.peace.nativeapp.data.ApiClient.shareUrl(song)
                        val shareText = "正在听 ${song.name} - ${song.artistText} · Peace Music" +
                            (if (!url.isNullOrEmpty()) "\n$url" else "")
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                        }
                        runCatching { menuCtx.startActivity(android.content.Intent.createChooser(send, "分享歌曲")) }
                    }
                },
                onDownload = { showMenu = false; showDownload = true },
                onDismiss = { showMenu = false },
                showDownload = com.peace.nativeapp.data.AppSettings.downloadEnabled,
                visible = showMenu,
                anchorBounds = moreAnchorBounds.takeIf { it != androidx.compose.ui.unit.IntRect.Zero },
                morphAnchor = mainMoreBounds.takeIf { it != androidx.compose.ui.unit.IntRect.Zero },
                onOpen = { showMenu = true },
                triggerTint = Color.White,
                menuCoverUrl = if (song.cover.isNotEmpty()) com.peace.nativeapp.data.ApiClient.imageUrl(song.cover) else null,
                backdrop = menuBackdrop,
            )
        if (lyricMenuPresent) {
            com.peace.nativeapp.ui.LyricDisplayMenu(
                showPhonetic = showPhonetic,
                showTranslation = showTranslation,
                lyricSize = lyricSize,
                // 音译与翻译为独立开关，可同时显示（对齐 SP「显示音译/罗马音：与翻译同时显示」）。
                onTogglePhonetic = {
                    com.peace.nativeapp.data.AppSettings.showPhonetic = !showPhonetic
                    revealControls()
                },
                onToggleTranslation = {
                    com.peace.nativeapp.data.AppSettings.showTranslation = !showTranslation
                    revealControls()
                },
                onLyricSize = { onLyricSizeChange(it) },
                onDismiss = { showLyricMenu = false },
                backdrop = menuBackdrop,
                visible = showLyricMenu,
                onExited = { lyricMenuPresent = false },
            )
        }
        if (showDownload) {
            com.peace.nativeapp.ui.DownloadSheet(song = song, onDismiss = { showDownload = false })
        }
        if (qualityPresent) QualityMenuCard(
            currentLevel = qualityLevel,
            onSelect = { onQualityChange(it.key); showQuality = false },
            onDismiss = { showQuality = false },
            backdrop = menuBackdrop,
            visible = showQuality,
            onExited = { qualityPresent = false },
        )
        if (showArtistEntry) {
            com.peace.nativeapp.ui.ArtistEntrySheet(
                artist = song.artistText,
                album = song.album.ifEmpty { song.name },
                artistCover = song.cover,
                albumCover = song.cover,
                onArtist = { showArtistEntry = false; com.peace.nativeapp.ui.NavBridge.openArtist(song.artistText, song.platform) },
                onAlbum = { showArtistEntry = false; com.peace.nativeapp.ui.NavBridge.openAlbum(song) },
                onDismiss = { showArtistEntry = false },
            )
        }
        if (showQueue) WithPlaybackProgress(progressState, durationState, song.duration) { progress, durationMs ->
            HistoryPanel(song, playing, queue, c1, c2,
                progress = progress, durationMs = durationMs, onSeek = onSeek,
                onDismiss = { showQueue = false }, onTogglePlay = onTogglePlay,
                onPrev = onPrev, onNext = onNext, onOpenLyrics = { showQueue = false; lyricMode = true },
                onReorder = onReorder, currentLevel = qualityLevel, audioBadge = audioBadge,
                onAddSimilar = { com.peace.nativeapp.ui.NavBridge.addSimilar() },
                onMore = { bounds -> moreAnchorBounds = bounds; mainMoreBounds = bounds; showMenu = true })
        }
        if (showComments) CommentsPanel(song, c1, c2, onDismiss = { showComments = false })
        if (showAudioOutput) AudioOutputSheet(
            songName = song.name, artist = song.artistText, coverUrl = coverModel,
            c1 = c1, c2 = c2, playing = playing, onDismiss = { showAudioOutput = false },
        )
    }
}

/**
 * 高频播放进度只在这个局部作用域读取。
 * 根页面、封面、动态背景和工具栏不再跟随 80ms 走表重组；时长未返回时沿用歌曲元数据。
 */
@Composable
private fun WithPlaybackProgress(
    progressState: State<Float>,
    durationState: State<Long>,
    fallbackDurationMs: Long,
    content: @Composable (progress: Float, durationMs: Long) -> Unit,
) {
    val progress by progressState
    val reportedDuration by durationState
    val durationMs = if (reportedDuration > 0) reportedDuration else fallbackDurationMs
    content(progress, durationMs)
}

/** 翻译开关按钮：SP 同款"气泡带文/A"图标（on 实心底 / off 描边底）。 */
@Composable
private fun TransBubbleButton(on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tick = rememberTick()
    // 两态都用同一 SP 半透明图标（自带 0.68 alpha 磨砂底，能透出背景色）；
    // 仅用 tint 区分：on=纯白高亮，off=灰色半透明，避免 off 状态发灰不透明。
    Image(
        painter = painterResource(R.drawable.ic_translate_sp_on),
        contentDescription = "切换歌词翻译",
        modifier = modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { tick(); onClick() },
        colorFilter = if (on) null
                      else androidx.compose.ui.graphics.ColorFilter.tint(Color.White.copy(0.55f)),
    )
}

/**
 * 全屏沉浸逐字歌词（对齐网页端 lwOn + Sonify）：
 *  - YRC 逐字：暗底 + 到点柔和点亮（单字渐入 260ms），已唱行整行全亮
 *  - 平滑滚动：当前行锚点定位到视口偏上（~18%），换句 tween 跟随，首帧瞬移
 *  - 邻行轻微虚化/降透明，突出当前行
 *  - 逐字扫光时钟下沉到「当前行」Canvas 内部（60Hz 只重绘当前行，不重组整列表）
 */
@Composable
private fun LyricsView(
    lyrics: List<com.peace.nativeapp.data.LyricLine>,
    loading: Boolean = false,
    onSeek: (Float) -> Unit,
    totalDurationMs: Long,
    playing: Boolean = true,
    showTranslation: Boolean = true,
    showPhonetic: Boolean = false,
    lyricSize: Int = 25,
    onInteract: () -> Unit = {},
    onScrollUp: () -> Unit = {},
    onScrollDown: () -> Unit = {},
) {
    if (lyrics.isEmpty()) {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (loading) {
                // 切歌加载中：静态提示，避免误以为没歌词 / 闪现上一首歌词
                Text("歌词加载中…", color = Color.White.copy(0.5f), fontSize = 15.sp)
            } else {
                Text("暂无歌词", color = Color.White.copy(0.4f), fontSize = 16.sp)
            }
        }
        return
    }

    // 歌词数据 → SyncedLyrics。发音/译文开关变化时重建。
    val synced = remember(lyrics, showTranslation, showPhonetic) {
        lyrics.toSyncedLyrics(showTranslation = showTranslation, showPhonetic = showPhonetic)
    }
    val listState = rememberLyricsLazyListState()
    val bigM = com.peace.nativeapp.ui.LargeScreen.metrics()

    // 关键：歌词库要求 currentPosition 读取【Compose state】才会触发时间线刷新，
    // 直接读播放器 getter 会导致歌词卡住不动。用 state 承载位置，播放中每帧推进。
    var positionState by remember { mutableIntStateOf(com.peace.nativeapp.player.PlayerController.currentPositionMs().toInt()) }
    // 关键修复：App 退到后台再回来，歌词库的自动跟随(auto-follow)会被挂起，
    // 导致当前行不再滚到顶部锚点（截图：高亮行掉到屏幕下方）。
    // 监听生命周期 ON_RESUME：刷新播放器真实进度 + 调用库的 resumeAutoScroll 重新锚定当前行。
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = object : androidx.lifecycle.LifecycleEventObserver {
            override fun onStateChanged(source: androidx.lifecycle.LifecycleOwner, event: androidx.lifecycle.Lifecycle.Event) {
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                    val pos = com.peace.nativeapp.player.PlayerController.currentPositionMs().coerceAtLeast(0).toInt()
                    positionState = pos
                    val idx = synced.getCurrentFirstHighlightLineIndexByTime(pos)
                    // 库签名 resumeAutoScroll(clickPositionMs?, targetIndex?)；index<0 会抛异常，
                    // 找不到高亮行时传 null 让库按当前进度自动定位（库的无参形式）。
                    val safeIdx = if (idx >= 0) idx else null
                    val start = if (idx >= 0) synced.lines.getOrNull(idx)?.start else null
                    listState.resumeAutoScroll(start, safeIdx)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(playing) {
        while (isActive) {
            positionState = com.peace.nativeapp.player.PlayerController.currentPositionMs().coerceAtLeast(0).toInt()
            if (playing) withFrameNanos { } else delay(120)
        }
    }

    // 字号随调节即时生效（库排版器按 TextStyle 正确计算行高，放大不叠加）
    // 关键：歌词库用 Canvas 直接绘制，不走全局 LocalTextStyle，必须显式传 fontFamily，
    // 否则整行歌词回退系统字体（OPPO Sans）。跟随设置页的字体切换开关。
    val lyricFont = com.peace.nativeapp.theme.appFontFamilyNow()
    // 严格对齐 Sonify：主行（normal）不带 lineHeight，副行（译文/音译）必须带明确 lineHeight
    // + compact LineHeightStyle，库才会为副行分配高度并绘制（否则副行高度为 0 不显示）。
    val compactLineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
        androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
        androidx.compose.ui.text.style.LineHeightStyle.Trim.None)
    val mainStyle = TextStyle(
        fontSize = lyricSize.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        textAlign = TextAlign.Start,
        fontFamily = lyricFont,
    )
    val transFs = (lyricSize - 9).coerceAtLeast(11)
    val transStyle = TextStyle(
        fontSize = transFs.sp,
        lineHeight = (transFs * 1.25f).sp,
        lineHeightStyle = compactLineHeightStyle,
        fontWeight = FontWeight.Medium,
        color = Color.White.copy(0.72f),
        textAlign = TextAlign.Start,
        fontFamily = lyricFont,
    )
    // 发音行（日语罗马音/粤语拼音/韩语罗马音）
    val phoneticFs = (lyricSize - 10).coerceAtLeast(10)
    val phoneticStyle = TextStyle(
        fontSize = phoneticFs.sp,
        lineHeight = (phoneticFs * 1.2f).sp,
        lineHeightStyle = compactLineHeightStyle,
        fontWeight = FontWeight.Normal,
        color = Color(0xFFFFD98A).copy(0.9f),
        textAlign = TextAlign.Start,
        fontFamily = lyricFont,
    )

    KaraokeLyricsView(
        listState = listState,
        lyrics = synced,
        currentPosition = { positionState },
        onLineClicked = { line ->
            if (totalDurationMs > 0) onSeek(line.start.toFloat() / totalDurationMs)
            onInteract()
        },
        // 不在按下时显示控件：下滑翻歌词时按下瞬间不应闪现控件，
        // 方向由外层 pointerInput 判定；点击跳转显示由 onLineClicked 负责。
        onLinePressed = {},
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                // 按滑动方向控制控件（反方向）：下滑（手指往下）显示控件，
                // 上滑（手指往上）隐藏控件。按下本身不显示。
                // requireUnconsumed=false 保证歌词库内部消费滚动后父层仍收到事件；不 consume、不拦截。
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDy = 0f
                    var decided = false
                    val slop = 12f
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change != null && change.pressed) {
                            totalDy += change.position.y - change.previousPosition.y
                            if (!decided && kotlin.math.abs(totalDy) >= slop) {
                                decided = true
                                // y 增大=手指下滑→显示；y 减小=手指上滑→隐藏
                                if (totalDy < 0f) onScrollUp() else onScrollDown()
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        normalLineTextStyle = mainStyle,
        translationTextStyle = transStyle,
        phoneticTextStyle = phoneticStyle,
        textColor = Color.White,
        // iOS 动效（对齐 Sonify）：锚点 12%、邻行景深虚化、HDR 泛光关闭走 SDR
        // 固定锚点：距歌词视口顶部固定距离。控件显隐导致歌词区高度变化时当前行不跳位
        anchor = LyricsAnchor.Fixed(bigM.lyricAnchor),
        topFade = LyricsFade.ToAnchor(bigM.topFade),
        bottomFade = LyricsFade.Range(15f / 19f, 1f,
            alphaStops = listOf(1f, 0.262f, 0.124f, 0.032f, 0f)),
        useBlurEffect = true,
        blurDelta = 2.5f,
        maxBlurRadius = 9f,
        // 译文+罗马音已按开关拼进 translation（见 toSyncedLyrics），固定 true 让拼好的两行显示。
        // 若传 showTranslation，关翻译时库会隐藏整个 translation 通道，罗马音也跟着没了。
        showTranslation = true,
        showPhonetic = false,
        // 关键（对齐 Sonify）：库用 sceneCacheKey 缓存歌词预处理结果。若 key 不变，
        // 切换翻译/发音开关后库仍用旧缓存，副行不刷新（罗马音一直不显示）。
        // 把开关/字号/歌词纳入 key，强制切换时重建 scene。
        sceneCacheKey = "tr${showTranslation}_ph${showPhonetic}_sz${lyricSize}_${lyrics.hashCode()}",
        itemSpacing = 22.dp,
        scrollAnimationSpec = tween(650, easing = FastOutSlowInEasing),
        blendMode = androidx.compose.ui.graphics.BlendMode.SrcOver,
        motionProfile = LyricsMotionProfile.Kasumi,
        // 底部留白：让最后一句歌词也能滚动到顶部锚点（对齐 SP：末尾留一个视口的高度）。
        // 太小会导致最后几句停在下半屏不再自动上移；只在滚到底时生效，不影响中间行定位。
        bottomContentPadding = 300.dp,
    )
}

@Composable
private fun MetaRow(song: Song, coverModel: String?, isFav: Boolean, onFav: () -> Unit, onMore: () -> Unit, onArtist: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(song.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500, initialDelayMillis = 1200))
            Text(song.artistText, color = Color.White.copy(0.62f), fontSize = 16.sp, maxLines = 1,
                modifier = Modifier.clickable { onArtist() })
        }
        Spacer(Modifier.width(12.dp))
        FavStar(isFav, onFav)
        Spacer(Modifier.width(12.dp))
        CircleIcon(R.drawable.ic_nowplaying_more, "更多", onClick = onMore)
    }
}

@Composable
private fun FavStar(on: Boolean, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    // 完全对齐 SP：直接用图标自带圆底的 drawable，28dp，不另画圆底/不放大
    Image(painterResource(if (on) R.drawable.ic_nowplaying_favorited else R.drawable.ic_nowplaying_favorite), "收藏",
        Modifier.size(28.dp).clickable { haptic(); onClick() },
        colorFilter = ColorFilter.tint(Color.White))
}

@Composable
private fun CircleIcon(
    res: Int,
    desc: String,
    onBounds: ((androidx.compose.ui.unit.IntRect) -> Unit)? = null,
    hidden: Boolean = false,
    onClick: () -> Unit,
) {
    val tick = rememberTick()
    val boundsModifier = if (onBounds != null) {
        Modifier.onGloballyPositioned { coordinates ->
            val position = coordinates.positionInWindow()
            onBounds(
                androidx.compose.ui.unit.IntRect(
                    position.x.toInt(), position.y.toInt(),
                    (position.x + coordinates.size.width).toInt(),
                    (position.y + coordinates.size.height).toInt(),
                )
            )
        }
    } else Modifier
    // 完全对齐 SP：三点图标自带圆底，28dp，与收藏星同源同尺寸
    // hidden：形变模式下视觉按钮由菜单覆盖层的收起态绘制（同像素），这里只保留占位与锚点上报
    Image(painterResource(res), desc,
        Modifier.size(28.dp).then(boundsModifier)
            .then(if (hidden) Modifier.alpha(0f) else Modifier.clickable { tick(); onClick() }),
        colorFilter = ColorFilter.tint(Color.White))
}

@Composable
private fun SeekRow(progress: Float, durationMs: Long, onSeek: (Float) -> Unit,
                    currentLevel: String = "lossless", onQualityClick: () -> Unit = {},
                    audioBadge: String = "", enabled: Boolean = true) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(0f) }
    val shown = if (dragging) dragFraction else progress
    // 已缓冲进度：ExoPlayer bufferedPosition / duration，画在灰轨与播放亮段之间（主流 app 的暗影加载段）
    val bufferedMs by com.peace.nativeapp.player.PlayerController.buffered.collectAsState()
    val bufferedFraction: Float = if (durationMs > 0) (bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    // 进度条手势区：可视条 7dp 居中，外面包一层共 22dp 的触摸区方便点按；
    // 但真正生效严格限制在中间 ±11dp 内 —— 手指落到下方音质胶囊行时不响应，修复误触。
    val touchHalf = 11.dp
    Box(Modifier.fillMaxWidth().height(touchHalf * 2)
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectHorizontalDragGestures(
                onDragStart = { dragging = true },
                onHorizontalDrag = { change, _ ->
                    change.consume()
                    // 拖动期间只做本地预览，不调用 onSeek —— 避免上层 progress 与拖动值
                    // 相互打架导致时间数字反复跳变、底部胶囊行跟着闪动。松手时才 seek 一次。
                    dragFraction = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                },
                onDragEnd = { if (dragging) { dragging = false; onSeek(dragFraction) } },
                onDragCancel = { dragging = false }
            )
        }
        // 点击定位：仅当落点在进度条中心附近的 ±11dp 内才 seek，点下方胶囊行不触发。
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val halfPx = touchHalf.toPx()
            detectTapGestures { offset ->
                if (offset.y in size.height / 2f - halfPx..size.height / 2f + halfPx) {
                    val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    onSeek(fraction)
                }
            }
        },
        contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp))
            .background(Color.White.copy(0.18f))) {
            // 缓冲暗影段：比灰轨(0.18)明显更亮、比播放段(0.85)暗，直观显示已预缓冲的音频区间。
            // v402 修正：旧值 0.14 比灰轨还暗导致看不见；现提到 0.42，缓冲进度清晰可见。
            if (bufferedFraction > shown) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(bufferedFraction)
                    .background(Color.White.copy(0.42f)))
            }
            Box(Modifier.fillMaxHeight().fillMaxWidth(shown.coerceIn(0.02f, 1f))
                .background(Color.White.copy(0.85f)))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime((durationMs * shown).toLong()), color = Color.White.copy(0.55f), fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (com.peace.nativeapp.data.AppSettings.qualityBadge) {
                val showDetector = com.peace.nativeapp.data.AppSettings.showQualityDetector
                if (showDetector) {
                    // 音质检测开启：档位 + 实时检测徽标一起显示（隐藏波浪图标）
                    QualityChip(qualityShortName(currentLevel), onClick = if (enabled) onQualityClick else null)
                    QualityChip(audioBadge.ifEmpty {
                        QUALITY_OPTIONS.firstOrNull { it.key == currentLevel }?.sub?.replace("FLAC · ", "") ?: "FLAC"
                    })
                } else {
                    // 音质检测关闭：单个胶囊居中；无损/Hi-Res/母带/沉浸环绕声带 SP 波浪图标，标准/高品无图标
                    val hiQuality = currentLevel in setOf("lossless", "hires", "master", "atmos")
                    if (hiQuality) {
                        QualityChipWithIcon(qualityShortName(currentLevel), onClick = if (enabled) onQualityClick else null)
                    } else {
                        QualityChip(qualityShortName(currentLevel), onClick = if (enabled) onQualityClick else null)
                    }
                }
            }
        }
        Text("-" + formatTime((durationMs - (durationMs * shown).toLong()).coerceAtLeast(0)),
            color = Color.White.copy(0.55f), fontSize = 12.sp)
    }
}

/**
 * 公共底部播放控件 —— 播放页 / 歌词页 / 历史记录页 完全共用同一个控件：
 * 进度条 + 时间 + 音质胶囊 + 上一首/播放/下一首 + 评论/投屏/列表，高度与网页 CSS 一致。
 */
@Composable
fun PlayerControls(
    playing: Boolean,
    progress: Float,
    durationMs: Long,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Float) -> Unit,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onCast: () -> Unit = {},
    activeOutput: OutputDevice? = null,
    playListLabel: String = "播放列表",
    currentLevel: String = "lossless",
    onQualityClick: () -> Unit = {},
    audioBadge: String = "",
    enabled: Boolean = true,
    lyricsOn: Boolean = false,
    queueOn: Boolean = false,
) {
    val haptic = rememberHaptic()
    val tick = rememberTick()
    // 切歌解析地址期间显示加载态，避免"点播放还是上首歌"的困惑
    val buffering by com.peace.nativeapp.player.PlayerController.buffering.collectAsState()
    // .np-seek margin-top:8px
    SeekRow(progress, durationMs, onSeek, currentLevel = currentLevel, onQualityClick = onQualityClick,
        audioBadge = audioBadge, enabled = enabled)
    // .np-controls padding:10px 8px 6px；button 80×72；svg 36px
    // 播放/上下首：对齐 SP TransportButton —— ripple(bounded=false) 无界圆形涟漪 + 震动
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 23.dp, bottom = 6.dp)
        .height(72.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        TransportRing(DpSize(80.dp, 72.dp), enabled, { haptic(); onPrev() }) {
            Image(painterResource(R.drawable.ic_apple_prev), "上一首",
                Modifier.size(width = 46.dp, height = 39.dp), colorFilter = ColorFilter.tint(Color.White))
        }
        TransportRing(DpSize(80.dp, 72.dp), enabled, {
            haptic()
            if (!buffering) onTogglePlay()
        }) {
            if (buffering) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(34.dp), color = Color.White,
                    strokeWidth = 3.dp)
            } else {
                Image(painterResource(if (playing) R.drawable.ic_apple_pause else R.drawable.ic_apple_play), "播放",
                    Modifier.size(38.dp), colorFilter = ColorFilter.tint(Color.White))
            }
        }
        TransportRing(DpSize(80.dp, 72.dp), enabled, { haptic(); onNext() }) {
            Image(painterResource(R.drawable.ic_apple_next), "下一首",
                Modifier.size(width = 46.dp, height = 39.dp), colorFilter = ColorFilter.tint(Color.White))
        }
    }
    // 底部三图标：歌词/列表按下时浮出小方底衬（贴合图标，仅大一圈）；中间投屏不做底衬，只保留点击弹出动画
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically) {
        PillEntryBox(DpSize(40.dp, 40.dp), enabled, isOn = lyricsOn, { tick(); onLyrics() }) {
            Image(painterResource(R.drawable.ic_comment_web), "歌词",
                Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.White.copy(0.78f)))
        }
        // 投屏/耳机：纯图标无底衬，点击触发音频输出面板弹出
        Box(Modifier.size(DpSize(112.dp, 46.dp)).clickable(
            enabled = enabled,
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = { tick(); onCast() },
        ), contentAlignment = Alignment.Center) {
            if (activeOutput != null) CastButtonContent(activeOutput)
            else Image(painterResource(R.drawable.ic_cast), "投屏",
                Modifier.size(26.dp), colorFilter = ColorFilter.tint(Color.White.copy(0.78f)))
        }
        PillEntryBox(DpSize(40.dp, 40.dp), enabled, isOn = queueOn, { tick(); onQueue() }) {
            Image(painterResource(R.drawable.ic_queue_list), playListLabel,
                Modifier.size(24.dp), colorFilter = ColorFilter.tint(Color.White.copy(0.78f)))
        }
    }
    // 底部三图标距手势条留白
    Spacer(Modifier.height(14.dp))
}

/**
 * 播放/上一首/下一首外壳 —— 对齐 SP 的圆形按压反馈，但尺寸收敛：
 * 按下时在图标背后画一个固定直径的圆（约 72dp，比图标大一圈），淡入淡出，不会像无界涟漪那样扩散得很大。
 * 震动由调用处 haptic() 触发；enabled=false 时不响应。
 */
@Composable
private fun TransportRing(
    size: androidx.compose.ui.unit.DpSize,
    enabled: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val ringAlpha by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(140),
        label = "transportRingAlpha",
    )
    Box(
        Modifier.size(size)
            .drawBehind {
                if (ringAlpha > 0f) {
                    drawCircle(
                        color = Color.White.copy(alpha = 0.16f * ringAlpha),
                        radius = 36.dp.toPx(),
                        center = center,
                    )
                }
            }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/**
 * 底部歌词/列表入口 —— toggle 方形底衬：
 * isOn=true 时长驻圆角矩形方形底衬（点一下变方并保持），再点一下 isOn=false 底衬消失。
 * clickable(indication = null) 去掉默认白色圆形涟漪；enabled=false 时不响应。
 */
@Composable
private fun PillEntryBox(
    size: androidx.compose.ui.unit.DpSize,
    enabled: Boolean,
    isOn: Boolean,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scrimAlpha by animateFloatAsState(
        targetValue = if (isOn) 0.30f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "pillEntryScrim",
    )
    Box(
        Modifier.size(size)
            .clip(RoundedCornerShape(9.dp))
            .drawBehind {
                if (scrimAlpha > 0f) drawRect(Color.White.copy(alpha = scrimAlpha))
            }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun QualityChip(text: String, onClick: (() -> Unit)? = null) {
    // 网页 .np-quality：font 11px / padding 3px 12px / radius=高度一半 → 扁胶囊，宽度随字数自适应
    Box(Modifier.height(22.dp).clip(RoundedCornerShape(percent = 50)).background(Color.White.copy(0.18f))
        .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
        .padding(horizontal = 12.dp), Alignment.Center) {
        Text(text, color = Color.White.copy(0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp, maxLines = 1)
    }
}

/** 音质胶囊（带 SP 无损波浪图标）：音质检测关闭时使用，图标在左、档位文字在右 */
@Composable
private fun QualityChipWithIcon(text: String, onClick: (() -> Unit)? = null) {
    Box(Modifier.height(22.dp).clip(RoundedCornerShape(percent = 50)).background(Color.White.copy(0.18f))
        .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
        .padding(horizontal = 12.dp), Alignment.Center) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Image(painterResource(R.drawable.ic_quality_lossless), "无损",
                Modifier.height(9.dp).width(14.dp),
                colorFilter = ColorFilter.tint(Color.White.copy(0.45f)))
            Spacer(Modifier.width(5.dp))
            Text(text, color = Color.White.copy(0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp, maxLines = 1)
        }
    }
}


@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
private fun SharedTransitionScope.MetaRowShared(
    song: Song, isFav: Boolean, onFav: () -> Unit, onMore: () -> Unit,
    animatedScope: androidx.compose.animation.AnimatedVisibilityScope,
    onArtist: () -> Unit = {},
    onMoreBounds: ((androidx.compose.ui.unit.IntRect) -> Unit)? = null,
    hideMore: Boolean = false,
) {
    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(song.name, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500, initialDelayMillis = 1200))
            Text(song.artistText, color = Color.White.copy(0.62f), fontSize = 16.sp, maxLines = 1,
                modifier = Modifier.clickable { onArtist() })
        }
        Spacer(Modifier.width(12.dp))
        FavStar(isFav, onFav)
        Spacer(Modifier.width(12.dp))
        CircleIcon(R.drawable.ic_nowplaying_more, "更多", onBounds = onMoreBounds, hidden = hideMore, onClick = onMore)
    }
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

private fun toast(ctx: android.content.Context, msg: String) {
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
}

/**
 * SP 同款音轨分离控件（视觉对齐 Sonify VocalSeparationPill）：
 *  - 收起态：40dp 方形玻璃图标，与翻译按钮对称；
 *  - 展开态：竖向音量条，白色水位自底部生长，图标在水位内用 DstOut 镂空；
 *  - 双极性三段：中点(0.5)=原声→收起方图标；往下=去伴奏只留人声；往上=去人声只留伴奏。
 * 仅随控件显隐（由父级 ctrlAlpha 控制），全屏歌词隐藏控件时本控件一并隐藏。
 */
@Composable
fun VocalSlider(
    modifier: Modifier = Modifier,
    onDragState: (Boolean) -> Unit = {},
) {
    val boxW = 40.dp          // 收起态方形边长（与翻译按钮一致）
    val heightOff = 40.dp     // 收起态高度 = 方形
    val heightOn = 96.dp      // 展开态音量条高度
    val iconSize = 28.dp
    val iconBottomPad = 3.dp
    val centerEps = 0.04f     // 距中点此范围内视为"原声/关闭"

    var dragging by remember { mutableStateOf(false) }
    var strength by remember { mutableFloatStateOf(
        com.peace.nativeapp.data.AppSettings.vocalMixStrength
    ) }
    // 展开/收起是独立状态：调节（拖动）过程中音量条始终显示，不会因经过中点而收起；
    // 只有明确点击方图标才收起。
    var expanded by remember { mutableStateOf(
        kotlin.math.abs(strength - 0.5f) > centerEps
    ) }
    // 展开态水位 = strength（0..1），自底部生长；中点有一条刻度线标示"原声"。
    val fillFraction by animateFloatAsState(
        targetValue = strength.coerceIn(0f, 1f),
        animationSpec = if (dragging) snap() else spring(dampingRatio = 0.7f, stiffness = 700f),
        label = "vocalFill"
    )
    val collapsed = !expanded
    val pillH by animateDpAsState(if (collapsed) heightOff else heightOn, label = "vocalH")

    fun commit(v: Float) {
        strength = v.coerceIn(0f, 1f)
        com.peace.nativeapp.data.AppSettings.vocalMixStrength = strength
    }
    // 松手只结束拖动，绝不自动收起音量条；通知父级解除"调节中"冻结，
    // 并从这一刻重新开始 2 秒计时——即"调节完再进全屏歌词"。
    fun settle() {
        dragging = false
        onDragState(false)
    }
    // 组件移除/切歌时兜底解除冻结，避免 vocalDragging 卡在 true 导致控件永不隐藏
    DisposableEffect(Unit) {
        onDispose { onDragState(false) }
    }

    val iconDesc = when {
        collapsed -> "音轨分离（点击展开）"
        strength < 0.5f -> "只保留人声 · 去伴奏 ${((0.5f - strength) * 200).toInt()}%"
        else -> "只保留伴奏 · 去人声 ${((strength - 0.5f) * 200).toInt()}%"
    }

    Box(modifier) {
        Box(
            Modifier.size(boxW, pillH)
                .clip(RoundedCornerShape(if (collapsed) 10.dp else boxW / 2))
                .graphicsLayer {
                    compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                }
                .drawBehind {
                    // 底衬与翻译按钮严格统一：收起态 0.40 半透明白（= ic_translate_sp_on 的 fillAlpha 0.40），
                    // 叠在下方已模糊的歌词背景上即为毛玻璃质感；图标再挖空透背景，整块观感与翻译完全一致。
                    // 展开态 0.16 玻璃底让白色水位清晰可见。
                    drawRect(Color.White.copy(alpha = if (collapsed) 0.40f else 0.16f))
                    if (!collapsed && fillFraction > 0f) {
                        val fillPx = size.height * fillFraction
                        drawRect(
                            color = Color.White,
                            topLeft = Offset(0f, size.height - fillPx),
                            size = androidx.compose.ui.geometry.Size(size.width, fillPx)
                        )
                        // 中点"原声"刻度线
                        val midY = size.height * 0.5f
                        drawLine(
                            color = Color(0xFF123A63).copy(alpha = 0.35f),
                            start = Offset(size.width * 0.18f, midY),
                            end = Offset(size.width * 0.82f, midY),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true; expanded = true; onDragState(true) },
                        onVerticalDrag = { change, dy ->
                            change.consume()
                            // 上拖(dy<0)→strength 增大→去人声；下拖(dy>0)→去伴奏
                            val span = heightOn.toPx().coerceAtLeast(1f)
                            commit(strength - dy / span)
                        },
                        onDragEnd = { settle() },
                        onDragCancel = { settle() }
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (!dragging) {
                        if (collapsed) {
                            // 收起态点击→仅展开音量条，水位保持当前值（默认中点=原声）。
                            // 不再自动跳到 0.72 偏大档——那会让用户觉得"默认就这么大"，
                            // 且被写入持久化后切歌重建读到它，表现为"一切歌又变多"。
                            expanded = true
                        } else {
                            // 展开态点击→回原声并收起方图标
                            commit(0.5f)
                            expanded = false
                        }
                    }
                },
            contentAlignment = if (collapsed) Alignment.Center else Alignment.BottomCenter
        ) {
            // 收起态图标垂直居中（对齐翻译按钮），展开态贴底落在水位里。
            val effBottomPad = if (collapsed) 0.dp else iconBottomPad
            Box(Modifier.padding(bottom = effBottomPad).size(iconSize)) {
                if (collapsed) {
                    // 收起态：与翻译按钮完全一致的"挖空透背景"图标。
                    // 翻译 drawable 用 evenOdd 把图标从 0.68 白底挖空（透出背景色 → 图标呈深蓝灰）；
                    // 这里用 DstOut 在离屏层把图标从同一块 0.68 白底挖掉，观感/透明度完全统一。
                    androidx.compose.material3.Icon(
                        painter = painterResource(R.drawable.ic_vocal_separation),
                        contentDescription = iconDesc,
                        modifier = Modifier.fillMaxSize().drawWithContent {
                            val paint = androidx.compose.ui.graphics.Paint().apply {
                                blendMode = androidx.compose.ui.graphics.BlendMode.DstOut
                            }
                            drawContext.canvas.saveLayer(
                                androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height),
                                paint
                            )
                            this@drawWithContent.drawContent()
                            drawContext.canvas.restore()
                        },
                        tint = Color.White
                    )
                } else {
                    // 展开态：深色图标打底；在"浸水区"用 DstOut 挖空换成白色水位效果。
                    val iconTint = Color(0xFF123A63)
                    androidx.compose.material3.Icon(
                        painter = painterResource(R.drawable.ic_vocal_separation),
                        contentDescription = iconDesc,
                        modifier = Modifier.fillMaxSize(),
                        tint = iconTint
                    )
                    if (fillFraction > 0f) {
                        androidx.compose.material3.Icon(
                            painter = painterResource(R.drawable.ic_vocal_separation),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize().drawWithContent {
                                val fillPx = size.height * fillFraction
                                val iconTopFromPill = (pillH.toPx() - iconBottomPad.toPx() - iconSize.toPx())
                                val holeTop = (iconTopFromPill + iconSize.toPx() - fillPx).coerceAtLeast(0f)
                                    .coerceAtMost(size.height)
                                if (holeTop < size.height) {
                                    clipRect(top = holeTop) {
                                        val paint = androidx.compose.ui.graphics.Paint().apply {
                                            blendMode = androidx.compose.ui.graphics.BlendMode.DstOut
                                        }
                                        drawContext.canvas.saveLayer(
                                            androidx.compose.ui.geometry.Rect(0f, holeTop, size.width, size.height),
                                            paint
                                        )
                                        this@drawWithContent.drawContent()
                                        drawContext.canvas.restore()
                                    }
                                }
                            },
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}
