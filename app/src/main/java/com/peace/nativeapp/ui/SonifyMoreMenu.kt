package com.peace.nativeapp.ui

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.peace.nativeapp.R
import com.peace.nativeapp.player.EqEngine
import kotlin.math.abs
import kotlinx.coroutines.launch

sealed interface PlayMenu {
    data object Main : PlayMenu
    data object Speed : PlayMenu
    data object Sleep : PlayMenu
    data object Eq : PlayMenu
    data object LyricSize : PlayMenu
}

// 菜单跟随应用深浅模式；面板底色与文字色成对设置，避免浅模式下黑字叠在深色封面上。
private fun sonifyMenuDark(): Boolean = com.peace.nativeapp.theme.currentIsDark.value
private fun sonifyMenuFg(): Color = if (sonifyMenuDark()) Color.White else Color(0xFF1A1A1A)
private fun sonifyMenuSurface(): Color = if (sonifyMenuDark()) Color(0xFF242428) else Color(0xFFF7F7FA)

private data class MenuPlacement(
    val offset: IntOffset,
    val origin: TransformOrigin,
)

/**
 * 封面磨砂：在 CPU 上对 32x32 小图做两次盒式模糊后放大绘制。
 * 不使用 Modifier.blur / RenderEffect —— 部分机型在 Dialog 内实时模糊会渲染成纯黑块。
 */
private val sonifyBlurCache = object : LinkedHashMap<String, android.graphics.Bitmap>(4, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, android.graphics.Bitmap>): Boolean = size > 8
}

private fun sonifyBoxBlur(src: android.graphics.Bitmap): android.graphics.Bitmap {
    val small = android.graphics.Bitmap.createScaledBitmap(src, 32, 32, true)
    val w = small.width; val h = small.height
    var px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    val tmp = IntArray(w * h)
    val radius = 3
    repeat(2) {
        // 水平
        for (y in 0 until h) {
            for (x in 0 until w) {
                var a = 0; var r = 0; var g = 0; var b = 0; var n = 0
                for (k in -radius..radius) {
                    val xx = (x + k).coerceIn(0, w - 1)
                    val c = px[y * w + xx]
                    a += (c ushr 24); r += (c shr 16 and 255); g += (c shr 8 and 255); b += (c and 255); n++
                }
                tmp[y * w + x] = (a / n shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
            }
        }
        // 垂直
        for (y in 0 until h) {
            for (x in 0 until w) {
                var a = 0; var r = 0; var g = 0; var b = 0; var n = 0
                for (k in -radius..radius) {
                    val yy = (y + k).coerceIn(0, h - 1)
                    val c = tmp[yy * w + x]
                    a += (c ushr 24); r += (c shr 16 and 255); g += (c shr 8 and 255); b += (c and 255); n++
                }
                px[y * w + x] = (a / n shl 24) or (r / n shl 16) or (g / n shl 8) or (b / n)
            }
        }
    }
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    out.setPixels(px, 0, w, 0, 0, w, h)
    if (small != src) small.recycle()
    return out
}

@Composable
private fun rememberSonifyBlurredCover(url: String?): android.graphics.Bitmap? {
    val cover = rememberCoverBitmap(url)
    return remember(cover, url) {
        if (cover == null || url.isNullOrEmpty()) null
        else synchronized(sonifyBlurCache) {
            sonifyBlurCache.getOrPut(url) { sonifyBoxBlur(cover) }
        }
    }
}

/** 底部渐隐：只把已绘制内容按 alpha 渐隐（DstIn），不盖任何色块，露半行诱导下滑（Sonify ListPopup 同款）。 */
private fun Modifier.sonifyBottomFade(): Modifier = this.drawWithContent {
    drawContent()
    drawRect(
        brush = Brush.verticalGradient(
            0f to Color.White,
            0.80f to Color.White,
            1f to Color.Transparent,
            startY = 0f, endY = size.height,
        ),
        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
    )
}

/**
 * Sonify 同参数液态玻璃面板（v459）：
 * - 材质与 Sonify LiquidGlassDropdownMenu 逐值对齐：vibrancy + blur 4dp + lens(8,24)，
 *   表面色浅 White 0.5 / 深 #1C1C1E 0.5 —— 透得出流光又保证文字清晰；
 * - drawBackdrop 的全部 lambda 参数 remember 成稳定引用（kyant 按引用比较参数，
 *   内联 lambda 每次重组都会 invalidateDrawCache，真机表现为面板闪一帧空白）；
 * - 容器变换动画：fraction / originProgress 只在 graphicsLayer 内读，逐帧零重组；
 *   进场 spring(0.77,220)、退场 spring(0.85,650) + origin tween340，跑完才回调 onExited，
 *   面板朝锚点收缩的同时玻璃与内容同步淡出 —— 无重影、无回弹快照。
 * visibleHeight 非空时固定可见高度、内部滚动 + 底部渐隐（Sonify 紧凑菜单）。
 */
@Composable
fun SonifyGlassPanel(
    coverUrl: String?,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    visibleHeight: Dp? = null,
    backdrop: Backdrop? = null,
    recedeFraction: (() -> Float)? = null,
    onRecedeClick: (() -> Unit)? = null,
    visible: Boolean = true,
    onExited: () -> Unit = {},
    origin: TransformOrigin = TransformOrigin(1f, 0f),
    shrinkTarget: Offset? = null,
    morphTrigger: IntRect? = null,
    targetOffset: IntOffset = IntOffset.Zero,
    onOpen: (() -> Unit)? = null,
    triggerTint: Color? = null,
    triggerContent: (@androidx.compose.runtime.Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = remember { RoundedCornerShape(25.dp) }
    val blurred = rememberSonifyBlurredCover(coverUrl)
    val dark = sonifyMenuDark()
    val fg = sonifyMenuFg()
    val fixedHeight = visibleHeight?.let { if (it < maxHeight) it else maxHeight }

    val fraction = remember { Animatable(0f) }
    val originProgress = remember { Animatable(0f) }
    var hasOpened by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            hasOpened = true
            launch {
                fraction.animateTo(1f, spring(dampingRatio = 0.77f, stiffness = 220f, visibilityThreshold = 0.0001f))
            }
            launch {
                originProgress.animateTo(1f, spring(dampingRatio = 0.77f, stiffness = 420f, visibilityThreshold = 0.0001f))
            }
        } else if (!hasOpened) {
            fraction.snapTo(0f)
            originProgress.snapTo(0f)
            onExited()
        } else {
            val exitJob = launch {
                fraction.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 650f, visibilityThreshold = 0.0001f))
            }
            originProgress.animateTo(0f, tween(340, easing = CubicBezierEasing(0f, 0f, 0f, 1f)))
            exitJob.join()
            fraction.snapTo(0f)
            originProgress.snapTo(0f)
            onExited()
        }
    }

    // 稳定 lambda 引用（含单例 null highlight/shadow），避免逐帧重建 RenderEffect / 清绘制缓存
    val shapeProvider = remember(shape) { { shape } }
    // Sonify 默认 BarBlurEffect=false → 磨砂分支：14dp 单次模糊、无 vibrancy/lens（SP 录屏同款 iOS 磨砂感）
    val glassEffects: BackdropEffectScope.() -> Unit = remember {
        { blur(14f.dp.toPx()) }
    }
    val nullHighlight: () -> Highlight? = remember { { null } }
    val nullShadow: () -> Shadow? = remember { { null } }
    val surfaceDraw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = remember(dark) {
        { drawRect(if (dark) Color(0xFF1E1E24).copy(0.66f) else Color.White.copy(0.72f)) }
    }

    val density = LocalDensity.current
    val f = fraction.value
    val p = originProgress.value.coerceIn(0f, 1f)
    val morph = morphTrigger != null
    val panelH = fixedHeight ?: 272.dp
    val curW = if (morph) with(density) { androidx.compose.ui.unit.lerp(morphTrigger!!.width.toDp(), 216.dp, f) } else 216.dp
    val curH = if (morph) with(density) { androidx.compose.ui.unit.lerp(morphTrigger!!.height.toDp(), panelH, f) } else panelH
    val glassRamp = if (backdrop != null) (f * 5f).coerceIn(0f, 1f) else 0f

    Box(
        modifier
            .then(
                if (morph) Modifier.offset {
                    IntOffset(
                        androidx.compose.ui.util.lerp(morphTrigger!!.left, targetOffset.x, p),
                        androidx.compose.ui.util.lerp(morphTrigger.top, targetOffset.y, p),
                    )
                } else Modifier
            )
            .then(
                if (morph) Modifier.size(curW, curH)
                else Modifier.width(216.dp)
                    .then(if (fixedHeight != null) Modifier.height(fixedHeight) else Modifier.heightIn(max = maxHeight))
            )
            .graphicsLayer {
                if (!morph) {
                    val s = (0.194f + (1f - 0.194f) * fraction.value).coerceAtLeast(0.02f)
                    val pp = originProgress.value.coerceIn(0f, 1f)
                    transformOrigin = origin
                    scaleX = s
                    scaleY = s
                    val cornerX = origin.pivotFractionX * size.width
                    val cornerY = origin.pivotFractionY * size.height
                    val tx = shrinkTarget?.x ?: (size.width / 2f)
                    val ty = shrinkTarget?.y ?: (size.height / 2f)
                    val k = pp * (1f - s)
                    translationX = (tx - cornerX) * k
                    translationY = (ty - cornerY) * k
                }
            }
            .clip(shape)
            .then(if (morph) Modifier.clickable(enabled = f < 0.05f) { onOpen?.invoke() } else Modifier)
    ) {
        if (backdrop != null) {
            // 收起态/进场初段：纯色磨砂底（仅形变模式的按钮收起态需要；普通面板 f=0 时全隐，杜绝残留方框）
            if (morph) {
                // 收起态(f=0)不画底板，保持原按钮图标（自带透明圆底）外观与 28dp 大小；
                // 随展开(f 10%→20%)底板才浮出并与玻璃交叉淡入
                Box(
                    Modifier.matchParentSize()
                        .graphicsLayer {
                            alpha = ((fraction.value * 10f).coerceIn(0f, 1f) * (1f - glassRamp)).coerceIn(0f, 1f)
                        }
                        .background(if (dark) Color(0xFF1E1E24).copy(0.66f) else Color.White.copy(0.72f))
                )
            }
            // 玻璃单独一层：只让它跟材质 alpha，内容不跟着透明
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { alpha = glassRamp }
                    .drawBackdrop(
                        backdrop = backdrop,
                        shape = shapeProvider,
                        effects = glassEffects,
                        highlight = nullHighlight,
                        shadow = nullShadow,
                        onDrawSurface = surfaceDraw,
                    )
            )
        } else {
            // 无 backdrop（Dialog 回退）面板：整体随 fraction 显隐，f=0 时完全不绘制（否则 Dialog 收起态留黑色底板）
            Box(
                Modifier.matchParentSize().graphicsLayer {
                    alpha = if (morph) 1f else (fraction.value * 5f).coerceIn(0f, 1f)
                }
            ) {
                Box(Modifier.matchParentSize().background(sonifyMenuSurface().copy(if (dark) 0.94f else 0.96f)))
                if (blurred != null) {
                    Image(
                        bitmap = blurred.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize().alpha(if (dark) 0.42f else 0.22f)
                    )
                }
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            if (dark) {
                                listOf(Color(0xFF1C1C1E).copy(0.16f), Color(0xFF111114).copy(0.30f))
                            } else {
                                listOf(Color.White.copy(0.40f), Color(0xFFF2F2F7).copy(0.55f))
                            }
                        )
                    )
                )
            }
        }
        // 描边：形变模式随容器缩回按钮（按钮自身描边）；纯面板模式随退场进度淡出，杜绝残留细外框
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = if (morph) (fraction.value * 8f).coerceIn(0f, 1f) else fraction.value.coerceIn(0f, 1f) }
                .border(0.75.dp, if (dark) Color.White.copy(0.16f) else Color.Black.copy(0.08f), shape)
        )
        if (morph) {
            // 收起态图标：与铬层三点同像素；随容器长大向容器中心迁移并淡出（Sonify 同序）
            Box(
                Modifier.align(Alignment.TopEnd)
                    .size(with(density) { morphTrigger!!.width.toDp() }, with(density) { morphTrigger.height.toDp() })
                    .graphicsLayer {
                        val fv = fraction.value
                        alpha = 1f - (fv * 3f).coerceIn(0f, 1f)
                        val tw = morphTrigger!!.width.toFloat()
                        val th = morphTrigger!!.height.toFloat()
                        val cw = curW.toPx()
                        val ch = curH.toPx()
                        val p = (fv * 2.5f).coerceIn(0f, 1f)
                        translationX = p * (tw / 2f - cw / 2f)
                        translationY = p * (ch / 2f - th / 2f)
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (triggerContent != null) triggerContent() else Image(
                    painterResource(R.drawable.ic_nowplaying_more), null,
                    Modifier.size(28.dp),
                    colorFilter = ColorFilter.tint(triggerTint ?: fg),
                )
            }
        }
        Column(
            Modifier
                .then(
                    if (morph) Modifier.align(Alignment.TopEnd).requiredWidth(216.dp)
                    else Modifier.fillMaxWidth()
                )
                .then(
                    if (fixedHeight != null) {
                        Modifier.graphicsLayer {
                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                        }.sonifyBottomFade()
                    } else Modifier
                )
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp)
                .graphicsLayer {
                    alpha = ((fraction.value - 0.3f) / 0.4f).coerceIn(0f, 1f)
                    if (morph) {
                        val s = androidx.compose.ui.util.lerp(
                            morphTrigger!!.width.toFloat(), with(density) { 216.dp.toPx() }, fraction.value,
                        ) / with(density) { 216.dp.toPx() }
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(1f, 0f)
                    }
                },
            content = content,
        )
        if (recedeFraction != null) {
            // 压色在 draw scope 内读进度：不触发组合期重组
            Box(
                Modifier.matchParentSize()
                    .drawBehind { drawRect(Color.Black.copy(0.16f * recedeFraction().coerceIn(0f, 1f))) }
                    .then(
                        if (onRecedeClick != null) {
                            Modifier.pointerInput(onRecedeClick) {
                                detectTapGestures { onRecedeClick() }
                            }
                        } else Modifier
                    )
            )
        }
    }
}

/**
 * 统一弹窗外壳：音质 / 歌词显示 / 定时等独立弹窗与三点菜单共用同一套 Sonify 玻璃面板。
 * 有 backdrop 时页内覆盖实时采样流光；无 backdrop 时回退 Dialog（跨窗口无法采样）。
 */
@Composable
fun SonifyPopupShell(
    backdrop: Backdrop?,
    onDismiss: () -> Unit,
    visibleHeight: Dp? = null,
    visible: Boolean = true,
    onExited: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    var present by remember { mutableStateOf(true) }
    LaunchedEffect(visible) { if (visible) present = true }
    if (!present) return
    val body: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxH = with(LocalDensity.current) { (constraints.maxHeight * 0.82f).toDp() }
            Box(
                Modifier.fillMaxSize()
                    .background(Color.Black.copy(if (backdrop != null) 0.10f else 0f))
                    .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            )
            Box(Modifier.align(Alignment.Center)) {
                SonifyGlassPanel(
                    coverUrl = null,
                    maxHeight = maxH,
                    visibleHeight = visibleHeight,
                    backdrop = backdrop,
                    visible = visible,
                    onExited = { present = false; onExited() },
                    origin = TransformOrigin(0.5f, 0.5f),
                    content = content,
                )
            }
        }
    }
    if (backdrop != null) {
        Box(Modifier.fillMaxSize()) { body() }
    } else {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = true,
                decorFitsSystemWindows = false,
            ),
        ) { body() }
    }
}

private fun calculateMenuPlacement(
    anchor: IntRect,
    panelSize: IntSize,
    panelWidthPx: Int,
    screenWidth: Int,
    screenHeight: Int,
    horizontalMargin: Int,
    verticalMargin: Int,
    overlap: Int,
): MenuPlacement {
    val safeWidth = panelSize.width.takeIf { it > 0 } ?: panelWidthPx
    val x = (anchor.right - safeWidth).coerceIn(
        horizontalMargin,
        (screenWidth - safeWidth - horizontalMargin).coerceAtLeast(horizontalMargin)
    )
    val spaceBelow = screenHeight - anchor.bottom - verticalMargin
    val spaceAbove = anchor.top - verticalMargin
    val height = panelSize.height
    val below = height <= 0 || spaceBelow >= height || spaceBelow >= spaceAbove
    val desiredY = if (below) anchor.top - overlap else anchor.bottom - height + overlap
    val y = desiredY.coerceIn(
        verticalMargin,
        (screenHeight - height - verticalMargin).coerceAtLeast(verticalMargin)
    )
    return MenuPlacement(IntOffset(x, y), TransformOrigin(1f, if (below) 0f else 1f))
}

private fun calculateStackPlacement(
    anchor: IntRect,
    panelSize: IntSize,
    screenHeight: Int,
    verticalMargin: Int,
    gap: Int,
): MenuPlacement {
    val height = panelSize.height
    val spaceBelow = screenHeight - anchor.bottom - verticalMargin - gap
    val spaceAbove = anchor.top - verticalMargin - gap
    val below = height <= 0 || spaceBelow >= height || spaceBelow >= spaceAbove
    val desiredY = if (below) anchor.bottom + gap else anchor.top - gap - height
    val y = desiredY.coerceIn(
        verticalMargin,
        (screenHeight - height - verticalMargin).coerceAtLeast(verticalMargin)
    )
    return MenuPlacement(IntOffset(anchor.left, y), TransformOrigin(0f, if (below) 0f else 1f))
}

/**
 * Sonify 播放页三点菜单的核心交互移植：
 * 真实按钮锚点、上下翻转、25dp 封面磨砂、父级退让、二级堆叠与错峰箭头。
 * Peace Music 原有业务回调全部保留。
 */
@Composable
fun PlayerMoreMenu(
    currentLevel: String,
    lyricSize: Int,
    speed: Float,
    sleepMinutes: Int,
    eqPreset: String,
    onQuality: () -> Unit,
    onLyricSize: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onSleep: (Int) -> Unit,
    onSleepAfterSong: (Boolean) -> Unit,
    onEq: (String) -> Unit,
    onArtist: () -> Unit,
    onAlbum: () -> Unit,
    onAddPlaylist: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
    showDownload: Boolean = false,
    menuBgColor: Color? = null,
    visible: Boolean = true,
    anchorBounds: IntRect? = null,
    menuCoverUrl: String? = null,
    backdrop: Backdrop? = null,
    onExited: () -> Unit = {},
    onOpen: (() -> Unit)? = null,
    morphAnchor: IntRect? = null,
    triggerTint: Color? = null,
    triggerContent: (@androidx.compose.runtime.Composable () -> Unit)? = null,
) {
    var sub by remember { mutableStateOf<PlayMenu>(PlayMenu.Main) }
    var subShown by remember { mutableStateOf<PlayMenu>(PlayMenu.Main) }
    var subVisible by remember { mutableStateOf(false) }
    LaunchedEffect(sub) {
        if (sub != PlayMenu.Main) {
            subShown = sub
            subVisible = true
        } else {
            subVisible = false
        }
    }
    var present by remember { mutableStateOf(true) }
    var interacting by remember { mutableStateOf(visible) }
    var rootPos by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(visible) {
        if (visible) {
            sub = PlayMenu.Main
            interacting = true
        }
    }
    if (!present) return
    // 无触发矩形（Dialog 回退，如无 backdrop 的入口）：收起后完全移除，避免常驻 Dialog 留底板/挡触摸
    val hasTrigger = ((morphAnchor ?: anchorBounds)?.takeIf { it != IntRect.Zero }) != null
    if (!hasTrigger && !visible && !interacting) return
    val scrimAlpha by animateFloatAsState(
        targetValue = if (visible) 0.10f else 0f,
        animationSpec = tween(180),
        label = "sonifyScrim",
    )

    val recede = remember { Animatable(0f) }
    LaunchedEffect(sub) {
        val open = sub != PlayMenu.Main
        recede.animateTo(
            targetValue = if (open) 1f else 0f,
            animationSpec = if (open) spring(dampingRatio = 0.99f, stiffness = 195f)
            else spring(dampingRatio = 0.95f, stiffness = 987f)
        )
    }

    var speedBounds by remember { mutableStateOf(IntRect.Zero) }
    var sleepBounds by remember { mutableStateOf(IntRect.Zero) }
    var eqBounds by remember { mutableStateOf(IntRect.Zero) }
    var lyricBounds by remember { mutableStateOf(IntRect.Zero) }
    var stackAnchor by remember { mutableStateOf(IntRect.Zero) }

    val body: @Composable () -> Unit = {
        BoxWithConstraints(
            Modifier.fillMaxSize().onGloballyPositioned { rootPos = it.positionInWindow() }
        ) {
            val density = LocalDensity.current
            val screenWidth = constraints.maxWidth
            val screenHeight = constraints.maxHeight
            val horizontalMargin = with(density) { 14.dp.roundToPx() }
            val verticalMargin = with(density) { 22.dp.roundToPx() }
            val overlap = with(density) { 5.dp.roundToPx() }
            val stackGap = with(density) { 10.dp.roundToPx() }
            val panelWidthPx = with(density) { 216.dp.roundToPx() }
            val fallbackAnchor = with(density) {
                val trigger = 28.dp.roundToPx()
                IntRect(
                    left = screenWidth - 14.dp.roundToPx() - trigger,
                    top = 150.dp.roundToPx(),
                    right = screenWidth - 14.dp.roundToPx(),
                    bottom = 150.dp.roundToPx() + trigger,
                )
            }
            val triggerWindow = (morphAnchor ?: anchorBounds)?.takeIf { it != IntRect.Zero }
            val anchor = triggerWindow ?: fallbackAnchor
            val triggerLocal = triggerWindow?.let {
                IntRect(
                    it.left - rootPos.x.toInt(), it.top - rootPos.y.toInt(),
                    it.right - rootPos.x.toInt(), it.bottom - rootPos.y.toInt(),
                )
            }

            if (interacting) {
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { alpha = scrimAlpha }
                        .background(Color.Black)
                        .pointerInput(sub) {
                            detectTapGestures {
                                if (sub != PlayMenu.Main) sub = PlayMenu.Main else onDismiss()
                            }
                        }
                )
            }

            var panelSize by remember { mutableStateOf(IntSize.Zero) }
            val placementSize = if (triggerLocal != null) {
                IntSize(panelWidthPx, with(density) { 272.dp.roundToPx() })
            } else panelSize
            val panelPlacement = calculateMenuPlacement(
                anchor, placementSize, panelWidthPx, screenWidth, screenHeight,
                horizontalMargin, verticalMargin, overlap,
            )
            val belowSpace = screenHeight - anchor.top + overlap - verticalMargin
            val aboveSpace = anchor.bottom + overlap - verticalMargin
            val panelMaxHeight = with(density) {
                maxOf(belowSpace, aboveSpace).coerceAtLeast(180.dp.roundToPx()).toDp()
            }

            SonifyGlassPanel(
                coverUrl = menuCoverUrl,
                maxHeight = panelMaxHeight,
                visibleHeight = 272.dp,
                backdrop = backdrop,
                visible = visible,
                onExited = { interacting = false; sub = PlayMenu.Main; onExited() },
                origin = panelPlacement.origin,
                shrinkTarget = Offset(
                    (anchor.left + anchor.right) / 2f - panelPlacement.offset.x,
                    (anchor.top + anchor.bottom) / 2f - panelPlacement.offset.y,
                ),
                morphTrigger = triggerLocal,
                targetOffset = panelPlacement.offset,
                onOpen = onOpen,
                triggerTint = triggerTint,
                triggerContent = triggerContent,
                modifier = Modifier
                    .then(if (triggerLocal == null) Modifier.offset { panelPlacement.offset } else Modifier)
                    .onSizeChanged { panelSize = it },
                recedeFraction = { recede.value },
                onRecedeClick = if (sub != PlayMenu.Main) ({ sub = PlayMenu.Main }) else null,
            ) {
                SonifyMenuRow(iconRes = R.drawable.lib_artist, text = "前往艺人", enterOrder = 0, onClick = onArtist)
                SonifyMenuRow(iconRes = R.drawable.lib_album, text = "前往该歌曲专辑", enterOrder = 1, onClick = onAlbum)
                SonifyMenuRow(iconRes = R.drawable.ic_star, text = "添加至资料库", enterOrder = 2, onClick = onAddPlaylist)
                SonifyMenuRow(iconRes = R.drawable.menu_share, text = "分享歌曲", enterOrder = 3, onClick = onShare)
                if (showDownload) {
                    SonifyMenuRow(iconRes = R.drawable.menu_download, text = "下载歌曲", enterOrder = 4, onClick = onDownload)
                }
                SonifyMenuRow(
                    iconRes = R.drawable.menu_sfx, text = "均衡器", value = EqEngine.presetName(eqPreset),
                    expanded = sub == PlayMenu.Eq, showChevron = true, enterOrder = 5,
                    onBounds = { eqBounds = it },
                    onClick = {
                        stackAnchor = eqBounds
                        sub = if (sub == PlayMenu.Eq) PlayMenu.Main else PlayMenu.Eq
                    },
                )
                SonifyMenuRow(
                    iconRes = R.drawable.menu_speed, text = "倍速播放", value = "${speed}x",
                    expanded = sub == PlayMenu.Speed, showChevron = true, enterOrder = 6,
                    onBounds = { speedBounds = it },
                    onClick = {
                        stackAnchor = speedBounds
                        sub = if (sub == PlayMenu.Speed) PlayMenu.Main else PlayMenu.Speed
                    },
                )
                SonifyMenuRow(
                    iconRes = R.drawable.menu_sleep, text = "定时关闭",
                    value = if (sleepMinutes > 0) "${sleepMinutes}分钟" else "关闭",
                    expanded = sub == PlayMenu.Sleep, showChevron = true, enterOrder = 7,
                    onBounds = { sleepBounds = it },
                    onClick = {
                        stackAnchor = sleepBounds
                        sub = if (sub == PlayMenu.Sleep) PlayMenu.Main else PlayMenu.Sleep
                    },
                )
                SonifyMenuRow(
                    iconRes = R.drawable.menu_lyric, text = "歌词字号", value = "${lyricSize}sp",
                    expanded = sub == PlayMenu.LyricSize, showChevron = true, enterOrder = 8,
                    onBounds = { lyricBounds = it },
                    onClick = {
                        stackAnchor = lyricBounds
                        sub = if (sub == PlayMenu.LyricSize) PlayMenu.Main else PlayMenu.LyricSize
                    },
                )
                SonifyMenuRow(
                    iconRes = R.drawable.menu_quality, text = "音质",
                    value = qualityShortName(currentLevel), enterOrder = 9, onClick = onQuality,
                )
            }

            if (subShown != PlayMenu.Main) {
                var subPanelSize by remember(subShown) { mutableStateOf(IntSize.Zero) }
                val actualStackAnchor = if (stackAnchor == IntRect.Zero) anchor else stackAnchor
                val stackPlacement = calculateStackPlacement(
                    actualStackAnchor, subPanelSize, screenHeight, verticalMargin, stackGap
                )
                val stackBelowSpace = screenHeight - actualStackAnchor.bottom - stackGap - verticalMargin
                val stackAboveSpace = actualStackAnchor.top - stackGap - verticalMargin
                val stackMaxHeight = with(density) {
                    maxOf(stackBelowSpace, stackAboveSpace).coerceAtLeast(160.dp.roundToPx()).toDp()
                }

                SonifyGlassPanel(
                    coverUrl = menuCoverUrl,
                    maxHeight = stackMaxHeight,
                    visibleHeight = 272.dp,
                    backdrop = backdrop,
                    visible = subVisible,
                    onExited = { subShown = PlayMenu.Main },
                    origin = stackPlacement.origin,
                    shrinkTarget = Offset(
                        (actualStackAnchor.left + actualStackAnchor.right) / 2f - stackPlacement.offset.x,
                        (actualStackAnchor.top + actualStackAnchor.bottom) / 2f - stackPlacement.offset.y,
                    ),
                    modifier = Modifier
                        .offset { stackPlacement.offset }
                        .onSizeChanged { subPanelSize = it },
                ) {
                    when (subShown) {
                        PlayMenu.Speed -> {
                            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f).forEach { option ->
                                SonifyMenuRow(text = "${option}x", selected = abs(option - speed) < 0.01f) {
                                    onSpeed(option)
                                    onDismiss()
                                }
                            }
                        }
                        PlayMenu.Eq -> {
                            SonifyMenuRow(text = "原音", selected = eqPreset == "原音") {
                                onEq("原音")
                                onDismiss()
                            }
                            EqEngine.presetNames().filter { it.first != "原音" }.forEach { (id, name) ->
                                SonifyMenuRow(text = name, selected = id == eqPreset) {
                                    onEq(id)
                                    onDismiss()
                                }
                            }
                        }
                        PlayMenu.LyricSize -> {
                            var localSize by remember(lyricSize) { mutableIntStateOf(lyricSize) }
                            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
                                Text("歌词字号  ${localSize}sp", color = sonifyMenuFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(8.dp))
                                androidx.compose.material3.Slider(
                                    value = localSize.toFloat(),
                                    onValueChange = { localSize = it.toInt() },
                                    onValueChangeFinished = { onLyricSize(localSize) },
                                    valueRange = 16f..40f,
                                    colors = androidx.compose.material3.SliderDefaults.colors(
                                        activeTrackColor = GLASS_ACCENT, thumbColor = GLASS_ACCENT
                                    ),
                                )
                            }
                            listOf(17, 21, 25, 29, 34).forEach { size ->
                                SonifyMenuRow(text = "${size}sp", selected = localSize == size) {
                                    localSize = size
                                    onLyricSize(size)
                                    onDismiss()
                                }
                            }
                        }
                        PlayMenu.Sleep -> {
                            var custom by remember { mutableIntStateOf(if (sleepMinutes in 1..240) sleepMinutes else 30) }
                            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("自定义", color = sonifyMenuFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    Text("${custom} 分钟", color = sonifyMenuFg().copy(0.6f), fontSize = 13.sp)
                                }
                                androidx.compose.material3.Slider(
                                    value = custom.toFloat(),
                                    onValueChange = { custom = it.toInt() },
                                    valueRange = 1f..240f,
                                    colors = androidx.compose.material3.SliderDefaults.colors(
                                        activeTrackColor = sonifyMenuFg(), thumbColor = sonifyMenuFg()
                                    ),
                                )
                                Row(
                                    Modifier.fillMaxWidth().clickable { onSleep(custom); onDismiss() }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("应用自定义", color = GLASS_ACCENT, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Image(
                                        painterResource(R.drawable.ic_chevron_right), null, Modifier.size(14.dp),
                                        colorFilter = ColorFilter.tint(sonifyMenuFg().copy(0.45f)),
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("播完当前歌曲后暂停", color = sonifyMenuFg(), fontSize = 13.sp)
                                    var after by remember { mutableStateOf(com.peace.nativeapp.data.AppSettings.sleepAfterSong) }
                                    Switch(
                                        checked = after,
                                        onCheckedChange = {
                                            after = it
                                            com.peace.nativeapp.data.AppSettings.sleepAfterSong = it
                                            onSleepAfterSong(it)
                                        },
                                        colors = SwitchDefaults.colors(checkedTrackColor = GLASS_ACCENT),
                                    )
                                }
                            }
                            listOf(0, 5, 10, 15, 30, 45, 60).forEach { minutes ->
                                SonifyMenuRow(
                                    text = if (minutes == 0) "关闭" else "$minutes 分钟",
                                    selected = minutes == sleepMinutes,
                                ) {
                                    onSleep(minutes)
                                    onDismiss()
                                }
                            }
                        }
                        PlayMenu.Main -> Unit
                    }
                }
            }
        }
    }
    if (backdrop != null) {
        // 页内覆盖层：与播放页同窗口，backdrop 才能实时采样流光层（Dialog 跨窗口无法采样）。
        Box(Modifier.fillMaxSize()) { body() }
    } else {
        Dialog(
            onDismissRequest = { if (sub != PlayMenu.Main) sub = PlayMenu.Main else onDismiss() },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = true,
                decorFitsSystemWindows = false,
            ),
        ) { body() }
    }
}

@Composable
private fun SonifyMenuRow(
    text: String,
    modifier: Modifier = Modifier,
    iconRes: Int? = null,
    value: String = "",
    selected: Boolean = false,
    expanded: Boolean = false,
    showChevron: Boolean = false,
    enterOrder: Int = 0,
    onBounds: ((IntRect) -> Unit)? = null,
    onClick: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "sonifyRowPress",
    )
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (enterOrder > 0) kotlinx.coroutines.delay(enterOrder * 22L)
        entered = true
    }
    val entry by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 300f),
        label = "sonifyRowEnter",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) -90f else 0f,
        animationSpec = spring(dampingRatio = 0.95f, stiffness = if (expanded) 987f else 439f),
        label = "sonifyChevron",
    )
    val fg = sonifyMenuFg()
    val boundsModifier = if (onBounds != null) {
        Modifier.onGloballyPositioned { coordinates ->
            val position = coordinates.positionInWindow()
            onBounds(
                IntRect(
                    position.x.toInt(), position.y.toInt(),
                    (position.x + coordinates.size.width).toInt(),
                    (position.y + coordinates.size.height).toInt(),
                )
            )
        }
    } else Modifier

    Row(
        modifier.then(boundsModifier).fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                // 面板统一负责透明度；菜单行始终可见，只保留 Sonify 的错峰位移，避免空黑面板。
                alpha = 1f
                translationY = (1f - entry) * -12f
            }
            .clip(RoundedCornerShape(17.dp))
            .background(
                when {
                    pressed -> fg.copy(0.14f)
                    selected -> if (sonifyMenuDark()) Color.White.copy(0.14f) else Color.White.copy(0.60f)
                    else -> Color.Transparent
                }
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        val consumed = tryAwaitRelease()
                        pressed = false
                        if (consumed) onClick()
                    }
                )
            }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Image(
                painterResource(iconRes), null, Modifier.size(21.dp),
                colorFilter = ColorFilter.tint(fg.copy(0.88f)),
            )
            Spacer(Modifier.width(12.dp))
        }
        Text(
            text = text,
            color = fg,
            fontSize = 15.6.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (value.isNotEmpty()) {
            Text(value, color = fg.copy(0.58f), fontSize = 12.5.sp, maxLines = 1)
            Spacer(Modifier.width(6.dp))
        }
        if (showChevron) {
            Image(
                painterResource(R.drawable.ic_chevron_right), null,
                Modifier.size(13.dp).graphicsLayer { rotationZ = chevronRotation },
                colorFilter = ColorFilter.tint(fg.copy(0.42f)),
            )
        }
        if (selected) {
            Image(
                painterResource(R.drawable.ic_checkmark), null, Modifier.size(19.dp),
                colorFilter = ColorFilter.tint(GLASS_ACCENT),
            )
        }
    }
}
