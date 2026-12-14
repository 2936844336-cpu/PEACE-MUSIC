package com.peace.nativeapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope

/**
 * Sonify（SP）动画参数集中定义 —— 从 Sonify 源码 1:1 移植的 spring/tween 规格。
 * 这样全 App 的过渡手感统一，且后续调参只改这里。
 */
object MotionSpecs {
    // ===== 主 Tab 切换：alpha 交叉淡化 tween(200)（AppTabsShell.kt）=====
    val TabFade = tween<Float>(200)

    // ===== 页面过渡统一曲线（AppleSearchField.kt SearchMorphSpec）=====
    // spring(1.2, 800, 0.001)：过阻尼起手利落、收尾极软
    val SearchMorph = spring<Float>(dampingRatio = 1.2f, stiffness = 800f, visibilityThreshold = 0.001f)

    // ===== 播放页封面↔歌词形变（NowPlaying.kt MorphFloatSpec / MorphBoundsSpec）=====
    // spring(0.96, 400, 0.0005)
    val MorphFloat = spring<Float>(dampingRatio = 0.96f, stiffness = 400f, visibilityThreshold = 0.0005f)

    // ===== Cirro 卡片展开转场（CirroNavHost.kt）=====
    // smooth(350, bounce=0) → spring(stiffness≈322, damping=1.0)
    val CirroEnter = spring<Float>(dampingRatio = 1f, stiffness = 322f, visibilityThreshold = 0.001f)
    // smooth(375) → spring(stiffness≈281, damping=1.0)
    val CirroEnterTranslation = spring<Float>(dampingRatio = 1f, stiffness = 281f, visibilityThreshold = 0.001f)
    // smooth(350, bounce=0.1) → spring(stiffness≈322, damping=0.9)，返回带轻微过冲
    val CirroReturn = spring<Float>(dampingRatio = 0.9f, stiffness = 322f, visibilityThreshold = 0.001f)
    // 底页缩放 0.92x + 黑幕 0.6（CirroCallerUnderlayScale / CirroScrimAlpha）
    const val UnderlayScale = 0.92f
    const val ScrimAlpha = 0.6f

    // ===== 普通二级页 fade（CirroNavHost plainFadeSpec）=====
    val PlainFade = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = 0.01f
    )

    // ===== 标准 NavHost slide（SharedNavHost.kt）=====
    val NavSlide = tween<Int>(300, easing = FastOutSlowInEasing)

    // ===== 卡片按压缩放（CoverArtworkEffect.kt）=====
    // 按下：spring(1.0, 438.6) 临界阻尼；松手：spring(0.5, 438.6) 欠阻尼回弹
    val CoverPress = spring<Float>(dampingRatio = 1f, stiffness = 438.6f, visibilityThreshold = 0.0001f)
    val CoverRelease = spring<Float>(dampingRatio = 0.5f, stiffness = 438.6f, visibilityThreshold = 0.0001f)
    const val CoverPressScaleDrop = 0.03f // 按下最多缩到 0.97

    // ===== 播放器展开/收起主曲线（MainActivity navSpec）=====
    val PlayerShell = spring<Float>(stiffness = 400f, dampingRatio = 1f, visibilityThreshold = 1f)

    // ===== 底栏显隐（MainActivity）=====
    val ChromeShowHide = spring<Float>(dampingRatio = 0.92f, stiffness = 420f)

    // ===== 通用位移形变（DampedDragAnimation）=====
    val DragValue = spring<Float>(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = 0.001f)
    val DragScale = spring<Float>(dampingRatio = 0.65f, stiffness = 250f, visibilityThreshold = 0.001f)

    // ===== 越界回弹（OverScroll.kt）=====
    val OverScroll = spring<Float>(dampingRatio = 0.86f, stiffness = 150f, visibilityThreshold = 0.5f)

    // ===== 下拉刷新（MochiMotions.responseSpring(0.4,1)）=====
    val PullRefresh = spring<Float>(dampingRatio = 1f, stiffness = 246.7f, visibilityThreshold = 0.0005f)

    // ===== 播放/暂停图标切换（MainActivity）=====
    const val IconMorphInitialScale = 0.3f
}

/**
 * SP 卡片按压手感（CoverArtworkEffect 简化版）：
 * 按下 → 临界阻尼缩到 0.97；松手 → 欠阻尼弹簧回弹（轻微过冲）。
 * 比 Compose 默认 ripple 更接近 iOS/SP 的实体按键反馈。
 */
@Composable
fun Modifier.spPressScale(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val scale = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    return this
        .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                scope.launch { scale.animateTo(1f - MotionSpecs.CoverPressScaleDrop, MotionSpecs.CoverPress) }
                var released = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.all { !it.pressed }) released = true
                } while (!released)
                scope.launch { scale.animateTo(1f, MotionSpecs.CoverRelease) }
            }
        }
}
