package com.peace.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import androidx.compose.ui.platform.LocalContext
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.liquid.LiquidCompactNavigationButton
import com.peace.nativeapp.liquid.ios27GlassEdge
import com.peace.nativeapp.theme.AppleBlue
import com.peace.nativeapp.theme.appChip

private val MiniGlassNoHighlight: () -> Highlight? = { null }

/**
 * 播放页抽屉进度（Sonify offsetY 同款）：0=收起 mini，1=展开全屏。
 * - 拖拽时 snapTo 跟手（抽屉实时跟随手指）；
 * - 松手/状态切换时 animateTo 吸附端点（带阻尼回弹）。
 */
class SheetState(private val scope: CoroutineScope) {
    val anim = Animatable(0f)
    val progress: Float get() = anim.value.coerceIn(0f, 1f)
    private var job: Job? = null

    /** 跟手：相对变化量 */
    fun dragBy(delta: Float) {
        job?.cancel()
        val next = (anim.value + delta).coerceIn(0f, 1f)
        scope.launch { anim.snapTo(next) }
    }

    /** 松手吸附到目标 */
    fun animateTo(target: Boolean, fromVelocity: Float = 0f) {
        job?.cancel()
        val to = if (target) 1f else 0f
        job = scope.launch {
            anim.animateTo(to, spring(dampingRatio = 0.86f, stiffness = 320f, visibilityThreshold = 0.001f),
                initialVelocity = fromVelocity)
        }
    }
}

@Composable
private fun rememberSheetState(): SheetState {
    val scope = rememberCoroutineScope()
    return remember(scope) { SheetState(scope) }
}

/**
 * 从封面 URL 取主色（SP 同款取色渐变抽屉）。取不到时回落到深灰。
 */
@Composable
private fun rememberCoverTint(url: String?): Color {
    val context = LocalContext.current
    var tint by remember(url) { mutableStateOf(Color(0xFF2A3038)) }
    LaunchedEffect(url) {
        if (url.isNullOrEmpty()) return@LaunchedEffect
        val color = withContext(Dispatchers.IO) {
            try {
                val req = ImageRequest.Builder(context).data(url).build()
                val drawable = context.imageLoader.execute(req).drawable
                val bitmap = (drawable as? BitmapDrawable)?.bitmap
                if (bitmap != null) {
                    val p = Palette.from(bitmap.copy(Bitmap.Config.ARGB_8888, false)).generate()
                    val swatch = p.getDarkVibrantSwatch() ?: p.getVibrantSwatch()
                        ?: p.getDominantSwatch() ?: p.getDarkMutedSwatch()
                    if (swatch != null) Color(swatch.getRgb()) else null
                } else null
            } catch (e: Exception) { null }
        }
        if (color != null) tint = color
    }
    return tint
}

/**
 * 底部播放 chrome —— 折叠动画 1:1 使用 Sonify 原版组件：
 *  · BottomNavigator：dock 折叠 placeWithLayer 连续形变（Sonify 原码）。
 *  · CompactBottomNavigation：两端圆钮从 tab 位置飞到屏幕两端（Sonify 原码）。
 *  · chromeProgress 来自 BottomChromeState 的 Animatable（Sonify 同款可逆时钟）。
 *  · 播放页：液态玻璃面板从底部连续生长铺满（对应录屏展开动画）。
 */
@Composable
fun PlayerChrome(
    song: Song?,
    playing: Boolean,
    activeView: String,
    backdrop: Backdrop,
    playerOpen: Boolean,
    chromeState: BottomChromeState,
    onTab: (Int) -> Unit,
    onOpenPlayer: () -> Unit,
    onClosePlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit,
    queue: List<Song> = emptyList(),
    progressState: androidx.compose.runtime.State<Float>,
    durationState: androidx.compose.runtime.State<Long>,
    onSeek: (Float) -> Unit = {},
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
    val density = LocalDensity.current
    val sheet = rememberSheetState()
    // playerOpen 变化 → 吸附展开/收起。注意：不要把 song 放进 key！
    // 连续点歌时 song 会变三次，若以 song 为 key 会反复触发 animateTo 导致播放页"弹三次"。
    LaunchedEffect(playerOpen) {
        sheet.animateTo(playerOpen)
    }
    // 无歌曲时强制收起（单独 effect，只触发一次）
    LaunchedEffect(song == null) {
        if (song == null) sheet.animateTo(false)
    }
    val playerP = if (song == null) 0f else sheet.progress

    // mini 与 dock 的 window bounds（Sonify 折叠定位锚点）
    var miniBounds by remember { mutableStateOf<Rect?>(null) }
    var navBounds by remember { mutableStateOf<Rect?>(null) }
    val chromeProgress: () -> Float = { chromeState.progress }
    val selected = TABS.indexOf(activeView).coerceAtLeast(0)
    val navItems = remember {
        TABS.indices.map { NavItem(TAB_LABELS[it], TAB_ICONS[it]) }
    }

    Box(Modifier.fillMaxSize()) {
        // ===== 全屏播放页：面板从底部生长 =====
        if (playerP > 0.001f && song != null) {
            GrowingPlayerPanel(song, playing, playerP, miniBounds, backdrop, sheet, queue,
                onDismiss = onClosePlayer, onTogglePlay = onTogglePlay, onNext = onNext, onPrev = onPrev,
                onPick = { picked -> onNext() }, durationState = durationState, onSeek = onSeek, lyrics = lyrics,
                lyricLoading = lyricLoading,
                onReorder = onReorder, playProgressState = progressState, qualityLevel = qualityLevel, lyricSize = lyricSize,
                onQualityChange = onQualityChange, onLyricSizeChange = onLyricSizeChange,
                onSpeedChange = onSpeedChange, onSleep = onSleep, onEqChange = onEqChange,
                audioBadge = audioBadge)
        }

        val chromeVisible = 1f - playerP
        if (chromeVisible > 0.001f) {
            val cp = chromeState.progress
            val originIdx = TABS.indexOf(activeView).coerceAtLeast(0)

            // ===== mini + dock 同一 Column（BottomCenter）：mini 在上、dock 在下 =====
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = dockBottomPadding())
                    .graphicsLayer { alpha = chromeVisible }
            ) {
                // ===== 同一个 mini 组件随 foldP 连续形变：大条缩小成胶囊、移到两按钮中间 =====
                // 宽度收窄 + 高度变矮，内容（下一首/歌手/副标题）随 foldP 淡出，封面保持正方形不压扁
                Box(
                    Modifier
                        .fillMaxWidth()
                        // 展开态 mini 与 dock 等宽（padding 0）；折叠态收窄到两圆钮中间
                        .padding(horizontal = lerp(0f, 54f, cp).dp)
                        // 迷你播放器：展开态 48dp，折叠态收缩到 44dp → 与两端圆钮齐平
                        .height(lerp(48f, 44f, cp).dp)
                        .onGloballyPositioned { c ->
                            val p = c.positionInWindow()
                            miniBounds = Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
                        }
                ) {
                    GlassMiniBar(song, playing, backdrop, foldP = cp, sheet = sheet, queue = queue,
                        onOpen = onOpenPlayer, onTogglePlay = onTogglePlay, onNext = onNext,
                        onPrev = onPrev, onEmpty = { onTab(0) })
                }
                Spacer(Modifier.height(lerp(5f, 0f, cp).dp))

                // Sonify 原版 dock：chromeProgress 驱动 placeWithLayer 连续缩放平移到 mini 位置并淡出
                // 布局高度也随 foldP 收缩到 0 → mini 自然下沉到两按钮那一行（实现"下沉"这一步）
                // 不 clip：dock 按压放大 + 水滴高亮会超出此 Box 边界，clip 会把右侧/边缘切平。
                Box(Modifier.fillMaxWidth().height(lerp(64f, 1f, cp).dp).onGloballyPositioned { c ->
                    val p = c.positionInWindow()
                    navBounds = Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
                }) {
                    BottomNavigator(
                        initialIndex = selected,
                        externalIndex = { selected },
                        onIndexChange = { idx -> chromeState.setCollapsed(false); onTab(idx) },
                        onTabReselected = {},
                        items = navItems,
                        modifier = Modifier.fillMaxWidth(),
                        backdrop = backdrop,
                        chromeProgress = chromeProgress,
                        compactTargetBounds = { miniBounds },
                        onExpandedNavigationBounds = { navBounds = it }
                    )
                }
            }

            // ===== Sonify 原版圆钮：从原 tab slot 位置连续飞到屏幕两端 =====
            CompactBottomNavigation(
                items = navItems,
                backdrop = backdrop,
                chromeProgress = chromeProgress,
                compactOriginIndex = { originIdx },
                compactRightIndex = { TABS.lastIndex },
                selectedIndex = { selected },
                onCompactSelected = { idx -> chromeState.setCollapsed(false); onTab(idx) },
                expandedNavigationBounds = { navBounds },
                compactButtonSize = 44.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = dockBottomPadding())
                    .graphicsLayer { alpha = chromeVisible }
            )
        }
    }
}

/**
 * 折叠态胶囊 mini：44dp 高（与两端圆钮直径一致 → 三者齐平）。
 * 封面固定正方形 Crop 不压扁；歌名 basicMarquee 滚动显示不全；右侧小播放钮。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CompactMiniCapsule(
    song: Song?, playing: Boolean, backdrop: Backdrop, sheet: SheetState? = null,
    onOpen: () -> Unit, onTogglePlay: () -> Unit, onEmpty: () -> Unit
) {
    val haptic = rememberHaptic()
    val tick = rememberTick()
    val surfaceDraw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit =
        remember { { drawRect(Color(0xFF1C1C1E).copy(0.5f)) } }
    val glassShadow: () -> Shadow? = remember { { Shadow.Default } }
    val effects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            vibrancy()
            blur(4f.dp.toPx())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) lens(16f.dp.toPx(), 32f.dp.toPx())
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .pointerInput(sheet, onOpen) {
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dy -> if (dy < 0f) sheet?.dragBy(-dy / 1400f) },
                    onDragEnd = {
                        if (sheet != null) {
                            val willOpen = sheet.progress > 0.18f
                            sheet.animateTo(willOpen)
                            if (willOpen) onOpen()
                        } else if (song != null) onOpen()
                    }
                )
            }
            .drawBackdrop(backdrop = backdrop, shape = { Capsule() }, effects = effects,
                highlight = MiniGlassNoHighlight, shadow = glassShadow, onDrawSurface = surfaceDraw)
            .then(Modifier.ios27GlassEdge(shape = { Capsule() }, drawSurfaceShading = true))
            .clickable { tick(); if (song != null) onOpen() else onEmpty() }
    ) {
        Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // 封面：固定 30dp 正方形，Crop 不变形，离左边框留 14dp 不贴边
            if (song != null && song.cover.isNotEmpty()) {
                AsyncImage(model = ApiClient.imageUrl(song.cover), contentDescription = "封面",
                    modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop,
                    placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
            } else {
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A30)),
                    contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_apple_mp_play), "音乐",
                        Modifier.size(20.dp), colorFilter = ColorFilter.tint(Color(0xFF8A8A90)))
                }
            }
            Spacer(Modifier.width(8.dp))
            // 歌名：basicMarquee 滚动（显示不全时自动横向滚动），歌手固定小字
            Column(Modifier.weight(1f)) {
                Text(
                    if (song != null && song.name.isNotEmpty()) song.name else "点击播放音乐",
                    color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500)
                )
                Text(song?.artistText ?: "Peace Music", color = Color(0xFFB0B0B8), fontSize = 9.sp, maxLines = 1)
            }
            Spacer(Modifier.width(4.dp))
            Image(painterResource(if (playing) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play),
                "播放", Modifier.size(22.dp).clickable { haptic(); if (song != null) onTogglePlay() else onEmpty() },
                colorFilter = ColorFilter.tint(Color.White))
        }
    }
}

/**
 * 玻璃 mini 胶囊（完整态）—— 对齐 AliveSmusic / Aura 的实现：
 *  · 内容用普通 Row 直接显示当前歌曲（封面 / 歌名 / 歌手），始终可见；
 *  · 单个 pointerInput + awaitTouchSlopOrCancellation 判定轴向：
 *    横滑 = 跟手位移切歌（左滑上一首、右滑下一首），纵滑(上) = 展开播放页；
 *    两种手势互斥、不抢事件，解决"概率不生效"。
 *  · 切歌动画对齐 AliveSmusic：旧歌飞出 26% 条宽 → 切歌 → 从 18% 处滑入复位。
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GlassMiniBar(
    song: Song?, playing: Boolean, backdrop: Backdrop, foldP: Float = 0f,
    sheet: SheetState? = null,
    queue: List<Song> = emptyList(),
    onOpen: () -> Unit, onTogglePlay: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit,
    onEmpty: () -> Unit
) {
    val haptic = rememberHaptic()
    val tick = rememberTick()
    val barHeight = lerp(48f, 44f, foldP).dp
    val isLight = !com.peace.nativeapp.liquid.isFlamingoInDarkMode()
    val liquid = com.peace.nativeapp.theme.currentLiquidGlass.value
    val textC = if (isLight) Color(0xFF1A1A1A) else Color.White
    val subC = if (isLight) Color(0xFF6A6A70) else Color(0xFFB0B0B8)
    val surfaceDraw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit =
        remember(isLight) {
            { drawRect((if (isLight) Color.White else Color(0xFF1C1C1E)).copy(if (liquid) 0.5f else 0.82f)) }
        }
    val glassShadow: () -> Shadow? = remember { { Shadow.Default } }
    val effects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember(liquid) {
        {
            if (liquid) {
                vibrancy()
                blur(4f.dp.toPx())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) lens(16f.dp.toPx(), 32f.dp.toPx())
            } else {
                blur(12f.dp.toPx())
            }
        }
    }

    var shownSong by remember { mutableStateOf(song) }
    var barWidth by remember { mutableStateOf(1f) }
    var axis by remember { mutableStateOf(0) }           // 0 未定 / 1 横滑 / 2 上滑
    var settling by remember { mutableStateOf(false) }   // 动画接管中，屏蔽新手势
    var lastSwipeAt by remember { mutableStateOf(0L) }
    val scope = rememberCoroutineScope()
    val thresholdPx = 42.dp

    // ===== AliveSmusic 迷你条切歌动画（扒 PlayerHost.kt 608-632 原版逻辑）=====
    // 直接跟手：horizontalOffset += delta.x；松手过阈值 → 飞出26%宽 → 切歌 → 从18%滑入复位。
    // 不过阈值 → spring 回弹。整条不动、无模糊、无 3D 翻转（那是我之前自己发挥，方向与 Alive 相反）。
    val miniSwipe = remember { Animatable(0f) }          // 切歌动画位移(px)
    var dragOffset by remember { mutableFloatStateOf(0f) } // 跟手位移(px)
    val totalShift = miniSwipe.value + dragOffset
    // Alive miniAlpha：最低 0.55，绝不到 0（不透出主页）
    val miniAlpha = (1f - kotlin.math.abs(totalShift) / barWidth.coerceAtLeast(1f) * 0.35f).coerceIn(0.55f, 1f)
    // 切歌幅度：原来按条宽 26%/18% 飞出≈96dp（近 3 个封面宽），观感太大。
    // 按用户手画的竖线幅度改为固定小值（约一个封面多一点）：滑过阈值后只小幅飞出再弹回。
    val swipeFlyPx = with(LocalDensity.current) { 52.dp.toPx() }
    val swipeInPx = with(LocalDensity.current) { 30.dp.toPx() }

    // 外部换歌（按钮/点歌）→ 直接同步显示
    LaunchedEffect(song?.key) {
        shownSong = song
    }

    fun commitSwipe(dir: Int) { // dir: 1 下一首(右滑) / -1 上一首(左滑)
        lastSwipeAt = android.os.SystemClock.elapsedRealtime()
        settling = true
        haptic()
        scope.launch {
            try {
                val off = dragOffset
                miniSwipe.snapTo(off)
                dragOffset = 0f
                // 小幅飞出（固定 52dp，约一个封面宽）→ 切歌 → 从 30dp 处滑入复位。
                // 不再用 26% 条宽（≈96dp）的大幅飞出，观感更接近用户手画的"一点点"。
                miniSwipe.animateTo(dir.toFloat() * swipeFlyPx, tween(220, easing = FastOutSlowInEasing))
                if (dir > 0) onNext() else onPrev()
                miniSwipe.snapTo(dir.toFloat() * swipeInPx)
                miniSwipe.animateTo(0f, tween(240, easing = FastOutSlowInEasing))
            } finally {
                dragOffset = 0f
                miniSwipe.snapTo(0f)
                settling = false
                axis = 0
            }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(barHeight)
            .onGloballyPositioned { barWidth = it.size.width.toFloat().coerceAtLeast(1f) }
            // 单一手势入口：touchSlop 判定轴向，横/纵互斥不抢事件（AliveSmusic 同款）
            .pointerInput(sheet, onOpen) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var a = 0
                    var initial = Offset.Zero
                    val slop = awaitTouchSlopOrCancellation(down.id) { change, delta ->
                        a = when {
                            kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y) -> 1
                            delta.y < 0f -> 2
                            else -> 0
                        }
                        if (a != 0) {
                            initial = delta
                            change.consume()
                        }
                    } ?: return@awaitEachGesture
                    if (a == 0 || settling) return@awaitEachGesture
                    axis = a
                    dragOffset = if (a == 1) initial.x else 0f
                    var expansionProgress = 0f
                    val expandRange = 700f
                    var expandDist = -initial.y
                    if (a == 2) {
                        // touchSlop 已消费的初始位移，按相对增量补一次
                        sheet?.dragBy(((-initial.y) / expandRange).coerceIn(0f, 1f))
                        expansionProgress = (expandDist / expandRange).coerceIn(0f, 1f)
                    }
                    var done = false
                    try {
                        val released = drag(down.id) { change ->
                            if (a == 1) dragOffset = (dragOffset + change.positionChange().x)
                                .coerceIn(-barWidth * 0.9f, barWidth * 0.9f)
                            else if (a == 2) {
                                val dy = change.positionChange().y
                                expandDist = (expandDist - dy).coerceIn(0f, expandRange)
                                expansionProgress = (expandDist / expandRange).coerceIn(0f, 1f)
                                sheet?.dragBy(-dy / expandRange)   // 相对增量
                            }
                            change.consume()
                        }
                        done = true
                        if (a == 1) {
                            val off = dragOffset
                            if (released && kotlin.math.abs(off) > thresholdPx.toPx()) {
                                commitSwipe(if (off > 0f) 1 else -1)
                            } else {
                                // 未过阈值：Alive spring 回弹（跟手内容平滑弹回，不瞬跳）
                                scope.launch {
                                    miniSwipe.snapTo(off)
                                    dragOffset = 0f
                                    miniSwipe.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 300f))
                                }
                                axis = 0
                            }
                        } else {
                            val willOpen = released && expansionProgress >= 0.22f
                            scope.launch { sheet?.animateTo(willOpen) }
                            if (willOpen) onOpen()
                            axis = 0
                        }
                    } finally {
                        if (!done) { dragOffset = 0f; axis = 0 }
                    }
                }
            }
            .drawBackdrop(backdrop = backdrop, shape = { Capsule() }, effects = effects,
                highlight = MiniGlassNoHighlight, shadow = glassShadow, onDrawSurface = surfaceDraw)
            .then(Modifier.ios27GlassEdge(shape = { Capsule() }, drawSurfaceShading = true))
            .clickable {
                if (android.os.SystemClock.elapsedRealtime() - lastSwipeAt < 320L) return@clickable
                tick(); if (song != null) onOpen() else onEmpty()
            }
    ) {
        // 内容层：整行直接跟手平移（Alive PlayerHost 原版）——手指滑多少、内容移动多少，
        // 松手飞出/回弹；alpha 最低 0.55 不透主页。右侧按钮独立、不随内容移动。
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = totalShift
                    alpha = miniAlpha
                }
                .padding(start = 14.dp, end = 80.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val s = shownSong
            val coverS = lerp(36f, 34f, foldP).dp
            if (s != null && s.cover.isNotEmpty()) {
                AsyncImage(model = ApiClient.imageUrl(s.cover), contentDescription = "封面",
                    modifier = Modifier.size(coverS).clip(RoundedCornerShape(9.dp)), contentScale = ContentScale.Crop,
                    placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
            } else {
                Box(Modifier.size(coverS).clip(RoundedCornerShape(9.dp)).background(appChip()),
                    contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_apple_mp_play), "音乐",
                        Modifier.size(20.dp), colorFilter = ColorFilter.tint(subC))
                }
            }
            Spacer(Modifier.width(lerp(10f, 8f, foldP).dp))
            Column(Modifier.weight(1f)) {
                Text(if (s != null && s.name.isNotEmpty()) s.name else "点击播放音乐",
                    color = textC, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                Text(s?.artistText ?: "Peace Music", color = subC, fontSize = 11.sp, maxLines = 1)
            }
        }
        // 右侧固定控制：播放/暂停 + 下一首
        Row(
            Modifier.align(Alignment.CenterEnd).padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(painterResource(if (playing) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play),
                "播放", Modifier.size(lerp(30f, 28f, foldP).dp).clickable {
                    haptic(); if (song != null) onTogglePlay() else onEmpty()
                }, colorFilter = ColorFilter.tint(textC))
            Spacer(Modifier.width(6.dp))
            Image(painterResource(R.drawable.ic_apple_mp_next), "下一首",
                Modifier.size(22.dp).graphicsLayer {
                    alpha = 1f - foldP
                    scaleX = 1f - foldP; scaleY = 1f - foldP
                }.clickable { haptic(); onNext() }, colorFilter = ColorFilter.tint(textC))
        }
    }
}
/**
 * 全屏播放页 —— Sonify 同款「抽屉式」外壳：
 * 液态玻璃面板从 mini 矩形的四边同时扩展到屏幕四边（left/right/top/bottom 共享一条 progress），
 * 圆角从胶囊长到屏幕圆角；主页面随 progress 缩小露出背后；内容随 progress 淡入。
 * 下滑：四边同步缩回 mini，实现"抽屉关上、折叠回迷你条"。
 */
@Composable
private fun GrowingPlayerPanel(
    song: Song, playing: Boolean, progress: Float, miniRect: Rect?, backdrop: Backdrop,
    sheet: SheetState, queue: List<Song>,
    onDismiss: () -> Unit, onTogglePlay: () -> Unit, onNext: () -> Unit, onPrev: () -> Unit,
    onPick: (Song) -> Unit,
    durationState: androidx.compose.runtime.State<Long>, onSeek: (Float) -> Unit = {},
    lyrics: List<com.peace.nativeapp.data.LyricLine> = emptyList(),
    lyricLoading: Boolean = false,
    onReorder: (Int, Int) -> Unit = { _, _ -> },
    playProgressState: androidx.compose.runtime.State<Float>,
    qualityLevel: String = "lossless",
    lyricSize: Int = 25,
    onQualityChange: (String) -> Unit = {},
    onLyricSizeChange: (Int) -> Unit = {},
    onSpeedChange: (Float) -> Unit = {},
    onSleep: (Int) -> Unit = {},
    onEqChange: (String) -> Unit = {},
    audioBadge: String = "",
) {
    val density = LocalDensity.current
    val hapticFull = rememberHaptic()
    val coverModel = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null
    val p = progress.coerceIn(0f, 1f)
    val (c1, c2) = rememberCoverColors(coverModel)
    val panelP = p
    val panelRadius = lerp(20f, 0f, panelP).dp

    var screen by remember { mutableStateOf(IntSize.Zero) }
    val startRect = miniRect ?: Rect(
        screen.width * 0.03f,
        screen.height - with(density) { 100.dp.toPx() },
        screen.width * 0.97f,
        screen.height - with(density) { 54.dp.toPx() }
    )

    val surfaceDraw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit =
        { drawRect(
            androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(c1, c1, c2), startY = 0f, endY = size.height),
            alpha = lerp(0.35f, 0.55f, panelP)) }
    val glassShadow: () -> Shadow? = remember { { Shadow.Default } }
    val effects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            vibrancy()
            blur(4f.dp.toPx() * (1f - panelP))
            // 移除 lens：全屏展开后边缘折射会在顶部产生一条亮线；取色背景无需镜片折射
        }
    }

    // ===== 全屏页横滑切歌（对齐 AliveSmusic 观感）=====
    // 录屏核对：Alive 切歌时【整屏和所有控件都不动】，只有内容原地淡出→淡入，非常自然。
    // 之前的整屏 translateX 平移 + 模糊是生硬感的根源，已废弃。
    // 这里用跟手位移只做"轻微跟随"的淡出，松手过阈值后：内容淡出→切歌→淡入，屏幕始终不移动。
    var dragX by remember { mutableFloatStateOf(0f) }          // 跟手位移(px)，仅用于算淡出，不做平移
    var fullWidth by remember { mutableStateOf(1f) }           // 屏宽(px)
    var trackAxis by remember { mutableStateOf(0) }            // 0 未定 / 1 横滑 / 2 纵滑
    var settlingSwipe by remember { mutableStateOf(false) }    // 动画接管中，屏蔽新手势
    val swipeScope = rememberCoroutineScope()
    val trackThreshold = with(LocalDensity.current) { 56.dp.toPx() }  // Alive 切歌阈值 56dp
    // 跟手阶段：内容保持不透明（绝不淡到透出主页），屏幕不平移。
    // 用户明确"不要做透明"——Alive 全屏切歌整屏和控件都不动、也不透明穿透，
    // 只靠封面/歌词自身过渡。这里直接用 WebPlayerContent 内部过渡，外层 alpha 恒为 1。
    val swipeAlpha = 1f

    fun commitFullSwipe(dir: Int) { // dir 1 下一首(右滑) / -1 上一首(左滑)
        settlingSwipe = true
        hapticFull()
        swipeScope.launch {
            try {
                // 整屏不动、不透明：直接切歌，靠播放页内容自身的淡入淡出过渡（自然、不闪主页）。
                if (dir > 0) onNext() else onPrev()
            } finally {
                dragX = 0f
                settlingSwipe = false
                trackAxis = 0
            }
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { screen = it.size; fullWidth = it.size.width.toFloat().coerceAtLeast(1f) }
        // 横滑切歌手势：touchSlop 判定轴向，横向消费并切歌；纵向不消费、放行给下方收起手势
        .pointerInput(onNext, onPrev) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var axis = 0
                var initX = 0f
                val slop = awaitTouchSlopOrCancellation(down.id) { change, delta ->
                    axis = when {
                        kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y) && panelP > 0.9f -> 1  // 展开态才横滑切歌
                        kotlin.math.abs(delta.y) >= kotlin.math.abs(delta.x) -> 2
                        else -> 0
                    }
                    if (axis == 1) { initX = delta.x; change.consume() }
                } ?: return@awaitEachGesture
                if (axis != 1 || settlingSwipe) return@awaitEachGesture
                trackAxis = 1
                dragX = initX
                var done = false
                try {
                    val released = drag(down.id) { change ->
                        dragX = (dragX + change.positionChange().x).coerceIn(-fullWidth * 0.9f, fullWidth * 0.9f)
                        change.consume()
                    }
                    done = true
                    val off = dragX
                    if (released && kotlin.math.abs(off) > trackThreshold) {
                        // 与迷你条统一：右滑(off>0)下一首，左滑上一首
                        commitFullSwipe(if (off > 0f) 1 else -1)
                    } else {
                        dragX = 0f
                        trackAxis = 0
                    }
                } finally {
                    if (!done) { dragX = 0f; trackAxis = 0 }
                }
            }
        }
        .pointerInput(onDismiss) {
            detectVerticalDragGestures(
                onVerticalDrag = { _, dy -> if (dy > 0) sheet.dragBy(-dy / 1400f) },
                onDragEnd = {
                    val stay = sheet.progress > 0.82f
                    sheet.animateTo(stay)
                    if (!stay) onDismiss()
                }
            )
        }
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f * panelP)))

        // 抽屉式液态玻璃外壳：四边从 mini 同步扩展；内容用网页端 1:1 播放页
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val w = constraints.maxWidth
                    val h = constraints.maxHeight
                    val pp = panelP
                    val left = lerp(startRect.left, 0f, pp).coerceAtLeast(0f)
                    val right = lerp(screen.width - startRect.right, 0f, pp).coerceAtLeast(0f)
                    val top = lerp(startRect.top, 0f, pp).coerceAtLeast(0f)
                    val bottom = lerp(screen.height - startRect.bottom, 0f, pp).coerceAtLeast(0f)
                    val iw = (w - left - right).coerceAtLeast(1f).toInt()
                    val ih = (h - top - bottom).coerceAtLeast(1f).toInt()
                    val placeable = measurable.measure(Constraints.fixed(iw, ih))
                    layout(w, h) { placeable.placeRelative(left.toInt(), top.toInt()) }
                }
                .drawBackdrop(
                    backdrop = backdrop, shape = { RoundedCornerShape(panelRadius) },
                    effects = effects, highlight = { null }, shadow = glassShadow, onDrawSurface = surfaceDraw
                )
                .then(Modifier.ios27GlassEdge(
                    shape = { RoundedCornerShape(panelRadius) },
                    // 全屏展开(panelP→1)时禁用玻璃边缘高光/内阴影，避免顶部出现一条随取色变亮的细线；
                    // 收起为 mini 条时保留边缘描边。阈值 0.92 保证展开动画末段即消失。
                    enabled = { panelP < 0.92f },
                    drawSurfaceShading = true
                ))
                .clip(RoundedCornerShape(panelRadius))
        ) {
            // AliveSmusic 全屏切歌：整屏/控件完全不动，只有内容原地淡出→淡入（DEFAULT 动画）。
            // 不再整屏 translateX 平移、不再模糊——那种"整屏跟着滑"正是生硬感的来源。
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = ((panelP - 0.15f) / 0.4f).coerceIn(0f, 1f) * swipeAlpha
            }) {
                WebPlayerContent(
                    song = song, playing = playing, c1 = c1, c2 = c2, backdrop = backdrop,
                    progressState = playProgressState, durationState = durationState,
                    onDismiss = onDismiss, onTogglePlay = onTogglePlay,
                    onPrev = onPrev, onNext = onNext, onSeek = onSeek, queue = queue, lyrics = lyrics,
                    lyricLoading = lyricLoading,
                    onReorder = onReorder, qualityLevel = qualityLevel, lyricSize = lyricSize,
                    onQualityChange = onQualityChange, onLyricSizeChange = onLyricSizeChange,
                    onSpeedChange = onSpeedChange, onSleep = onSleep, onEqChange = onEqChange,
                    audioBadge = audioBadge
                )
            }
        }
    }
}
