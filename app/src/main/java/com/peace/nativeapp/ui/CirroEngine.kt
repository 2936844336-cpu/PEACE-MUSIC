package com.peace.nativeapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * 自研 Cirro 卡片展开转场引擎（简化自 Sonify 的 CirroNavHost，保留核心机制）。
 *
 * 核心原理：
 * 1. 卡片点击时通过 [Modifier.cirroSource] 抓取它在根容器中的矩形 [Rect] 与圆角；
 * 2. 二级页用一个自绘裁剪窗口，从该矩形按 progress 逐帧 lerp 到全屏，圆角同步收缩；
 * 3. 底层一级页按 progress 缩到 0.92x 并盖 0.6 黑幕；
 * 4. 二级页顶部下拉手势跟手驱动 progress 回退，松手按位移决定关闭或弹回。
 *
 * 内容本身不做非等比缩放（避免文字变形），只改变"可见窗口"，这正是 iOS/SP 的揭示动画质感。
 */
object CirroState {
    var source: Rect? by mutableStateOf(null)
    var corner: Float by mutableStateOf(0f)
    var hostSize: IntSize by mutableStateOf(IntSize.Zero)
    val progress = Animatable(0f)
    var gestureActive: Boolean by mutableStateOf(false)
    var lastClick: androidx.compose.ui.geometry.Offset? by mutableStateOf(null)

    fun reset() {
        source = null
        corner = 0f
    }
}

/** 记录根容器尺寸 + 最近点击位置（放在最外层 Box 上） */
fun Modifier.cirroHost(): Modifier = composed {
    this
        .onGloballyPositioned { CirroState.hostSize = it.size }
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                CirroState.lastClick = down.position
            }
        }
}

/**
 * 标记一个可打开二级页的卡片：点击时记录屏幕矩形与圆角，再执行 onClick。
 * 同时触发一次轻振动（对齐 SP 卡片点击反馈）。
 */
fun Modifier.cirroSource(
    corner: Dp = 14.dp,
    onClick: () -> Unit
): Modifier = composed {
    val density = LocalDensity.current
    val cornerPx = with(density) { corner.toPx() }
    val context = androidx.compose.ui.platform.LocalContext.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    this
        .onGloballyPositioned { coords = it }
        .clickable {
            val c = coords
            if (c != null && c.isAttached) {
                val r = c.boundsInRoot()
                if (!r.isEmpty) {
                    CirroState.source = r
                    CirroState.corner = cornerPx
                }
            }
            Haptics.tick(context)
            onClick()
        }
}

/** 底页在转场期间的缩放修饰：全屏态 1.0 → 卡片态 0.92x */
fun Modifier.cirroUnderlay(): Modifier = this.graphicsLayer {
    val p = CirroState.progress.value.coerceIn(0f, 1f)
    val s = 1f - (1f - MotionSpecs.UnderlayScale) * p
    scaleX = s
    scaleY = s
}

/** 黑幕透明度：全屏态 0 → 卡片态 ScrimAlpha */
fun cirroScrimAlpha(): Float = MotionSpecs.ScrimAlpha * (1f - CirroState.progress.value.coerceIn(0f, 1f))

/**
 * 二级页转场容器：把内容用"从卡片矩形揭示到全屏"的裁剪动画包起来，
 * 并在顶部区域支持下拉跟手返回。
 */
@Composable
fun CirroTransitionHost(
    visible: Boolean,
    onExited: () -> Unit,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val p = CirroState.progress
    val prog = p.value.coerceIn(0f, 1f)

    LaunchedEffect(visible) {
        if (visible) {
            p.animateTo(1f, MotionSpecs.CirroEnter)
        } else {
            p.animateTo(0f, MotionSpecs.CirroReturn)
            onExited()
        }
    }

    val host = CirroState.hostSize
    val src = CirroState.source
    val rect: Rect
    val radius: Float
    if (src != null && host.width > 0 && host.height > 0) {
        val t = prog
        val inv = 1f - t
        rect = Rect(
            left = src.left * inv,
            top = src.top * inv,
            right = src.right * inv + host.width.toFloat() * t,
            bottom = src.bottom * inv + host.height.toFloat() * t
        )
        radius = CirroState.corner * inv
    } else {
        // 没有精确卡片 bounds 时，用最近点击位置构造一个卡片大小的源矩形
        val click = CirroState.lastClick
        if (click != null && host.width > 0 && host.height > 0) {
            val w = (host.width * 0.46f).coerceAtMost(520f)
            val h = (host.height * 0.30f).coerceAtMost(360f)
            val cx = click.x.coerceIn(w / 2f, host.width - w / 2f)
            val cy = click.y.coerceIn(h / 2f, host.height - h / 2f)
            val t = prog
            val inv = 1f - t
            val l = (cx - w / 2f) * inv
            val tp = (cy - h / 2f) * inv
            val r = (cx + w / 2f) * inv + host.width.toFloat() * t
            val b = (cy + h / 2f) * inv + host.height.toFloat() * t
            rect = Rect(l, tp, r, b)
            radius = 28f * inv
        } else {
            rect = Rect(0f, 0f, host.width.toFloat().coerceAtLeast(1f), host.height.toFloat().coerceAtLeast(1f))
            radius = 0f
        }
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            rect = rect,
                            cornerRadius = CornerRadius(radius, radius)
                        )
                    )
                }
                clipPath(path) { this@drawWithContent.drawContent() }
            }
            .pointerInput(visible) {
                if (!visible) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (down.position.y > 140f) return@awaitEachGesture
                    var totalDy = 0f
                    do {
                        val ev = awaitPointerEvent()
                        val dy = (ev.changes.firstOrNull()?.position?.y ?: down.position.y) - down.position.y
                        totalDy = dy.coerceAtLeast(0f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val next = (1f - totalDy / h).coerceIn(0f, 1f)
                        scope.launch { p.snapTo(next) }
                        CirroState.gestureActive = true
                    } while (ev.changes.any { it.pressed })
                    CirroState.gestureActive = false
                    if (totalDy > size.height * 0.18f) {
                        scope.launch {
                            p.animateTo(0f, MotionSpecs.CirroReturn)
                            onExited()
                        }
                    } else {
                        scope.launch { p.animateTo(1f, MotionSpecs.CirroEnter) }
                    }
                }
            }
    ) {
        content()
    }
}
