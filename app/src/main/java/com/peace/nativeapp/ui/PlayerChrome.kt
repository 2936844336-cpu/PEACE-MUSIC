package com.peace.nativeapp.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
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
    progress: Float = 0.02f,
    durationMs: Long = 0L,
    onSeek: (Float) -> Unit = {},
    lyrics: List<com.peace.nativeapp.data.LyricLine> = emptyList(),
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
                onPick = { picked -> onNext() }, durationMs = durationMs, onSeek = onSeek, lyrics = lyrics,
                onReorder = onReorder, playProgress = progress, qualityLevel = qualityLevel, lyricSize = lyricSize,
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
                    .padding(bottom = dockBottomPadding() + lerp(0f, 4f, cp).dp)
                    .graphicsLayer { alpha = chromeVisible }
            ) {
                // ===== 同一个 mini 组件随 foldP 连续形变：大条缩小成胶囊、移到两按钮中间 =====
                // 宽度收窄 + 高度变矮，内容（下一首/歌手/副标题）随 foldP 淡出，封面保持正方形不压扁
                Box(
                    Modifier
                        .fillMaxWidth()
                        // 展开态也留左右边距：对齐 SP/Apple Music，mini 明显比 dock 窄
                        .padding(horizontal = lerp(20f, 54f, cp).dp)
                        // 迷你播放器高度统一 48dp（展开/折叠一致），折叠圆钮也 48dp → 三者齐平
                        .height(48.dp)
                        .onGloballyPositioned { c ->
                            val p = c.positionInWindow()
                            miniBounds = Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
                        }
                ) {
                    GlassMiniBar(song, playing, backdrop, foldP = cp, sheet = sheet,
                        onOpen = onOpenPlayer, onTogglePlay = onTogglePlay, onNext = onNext,
                        onEmpty = { onTab(0) })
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
                compactButtonSize = 48.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = dockBottomPadding() + lerp(0f, 4f, cp).dp)
                    .graphicsLayer { alpha = chromeVisible }
            )
        }
    }
}

/**
 * 折叠态胶囊 mini：46dp 高（与两端圆钮直径一致 → 三者齐平）。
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
            .height(48.dp)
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
        Row(Modifier.fillMaxSize().padding(start = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            // 封面：固定 34dp 正方形，Crop 不变形，离左边框留 12dp 不贴边
            if (song != null && song.cover.isNotEmpty()) {
                AsyncImage(model = ApiClient.imageUrl(song.cover), contentDescription = "封面",
                    modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop,
                    placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
            } else {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A30)),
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
                Text(song?.artistText ?: "PEACE MUSIC", color = Color(0xFFB0B0B8), fontSize = 9.sp, maxLines = 1)
            }
            Spacer(Modifier.width(4.dp))
            Image(painterResource(if (playing) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play),
                "播放", Modifier.size(26.dp).clickable { haptic(); if (song != null) onTogglePlay() else onEmpty() },
                colorFilter = ColorFilter.tint(Color.White))
        }
    }
}

/** 玻璃 mini 胶囊（完整态）；上滑展开播放页 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun GlassMiniBar(
    song: Song?, playing: Boolean, backdrop: Backdrop, foldP: Float = 0f,
    sheet: SheetState? = null,
    onOpen: () -> Unit, onTogglePlay: () -> Unit, onNext: () -> Unit, onEmpty: () -> Unit
) {
    val haptic = rememberHaptic()
    val tick = rememberTick()
    val barHeight = 48.dp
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
                // 关闭液态玻璃 → 磨砂：仅模糊
                blur(12f.dp.toPx())
            }
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(barHeight)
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
            val coverS = lerp(36f, 34f, foldP).dp
            if (song != null && song.cover.isNotEmpty()) {
                AsyncImage(model = ApiClient.imageUrl(song.cover), contentDescription = "封面",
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
                Text(if (song != null && song.name.isNotEmpty()) song.name else "点击播放音乐",
                    color = textC, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                Text(song?.artistText ?: "PEACE MUSIC", color = subC, fontSize = 11.sp, maxLines = 1)
            }
            Image(painterResource(if (playing) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play),
                "播放", Modifier.size(lerp(32f, 28f, foldP).dp).clickable { haptic(); if (song != null) onTogglePlay() else onEmpty() },
                colorFilter = ColorFilter.tint(textC))
            // 下一首：折叠时收起（宽度+alpha 渐变到 0）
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
    durationMs: Long = 0L, onSeek: (Float) -> Unit = {},
    lyrics: List<com.peace.nativeapp.data.LyricLine> = emptyList(),
    onReorder: (Int, Int) -> Unit = { _, _ -> },
    playProgress: Float = 0f,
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

    Box(Modifier.fillMaxSize().onGloballyPositioned { screen = it.size }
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
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = ((panelP - 0.15f) / 0.4f).coerceIn(0f, 1f)
            }) {
                WebPlayerContent(
                    song = song, playing = playing, c1 = c1, c2 = c2, backdrop = backdrop,
                    progress = playProgress, durationMs = if (durationMs > 0) durationMs else song.duration,
                    onDismiss = onDismiss, onTogglePlay = onTogglePlay,
                    onPrev = onPrev, onNext = onNext, onSeek = onSeek, queue = queue, lyrics = lyrics,
                    onReorder = onReorder, qualityLevel = qualityLevel, lyricSize = lyricSize,
                    onQualityChange = onQualityChange, onLyricSizeChange = onLyricSizeChange,
                    onSpeedChange = onSpeedChange, onSleep = onSleep, onEqChange = onEqChange,
                    audioBadge = audioBadge
                )
            }
        }
    }
}
