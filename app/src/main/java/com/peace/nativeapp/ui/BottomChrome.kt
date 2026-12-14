package com.peace.nativeapp.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Sonify BottomChromeState 同款可逆时钟（精简：用 Int tab index 代替 HouseId）。
 * 一个连续 progress 同时驱动 BottomNavigator（dock 折叠 placeWithLayer）和
 * CompactBottomNavigation（圆钮从 tab 位置飞到两端）——这就是 Sonify 的完整折叠动画。
 */
class BottomChromeState(private val scope: CoroutineScope) {
    private val anim = Animatable(0f)
    private var collapsed = false
    private var motion: Job? = null
    private var scrollJob: Job? = null

    /** 连续进度，供 BottomNavigator / CompactBottomNavigation 读取 */
    val progress: Float get() = anim.value.coerceIn(0f, 1f)
    val isCollapsed: Boolean get() = collapsed

    private fun retarget(to: Boolean) {
        collapsed = to
        motion?.cancel()
        val target = if (to) 1f else 0f
        motion = scope.launch {
            anim.animateTo(target, spring(dampingRatio = 1f, stiffness = 400f, visibilityThreshold = 0.001f))
        }
    }

    fun setCollapsed(value: Boolean) {
        scrollJob?.cancel()
        retarget(value)
    }

    /** 页面滚动意图：上滑折叠、下滑展开（Sonify setCollapsedFromScroll 精简版，带 cooldown） */
    fun onScrollIntent(toCollapse: Boolean) {
        scrollJob?.cancel()
        retarget(toCollapse)
        scrollJob = scope.launch {
            delay(100L) // ScrollRetargetCooldownMs
        }
    }
}

@Composable
fun rememberBottomChromeState(): BottomChromeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { BottomChromeState(scope) }
}

/**
 * 页面级 nestedScroll：首页下滑 → 折叠成胶囊；上滑 → 变回大 dock。
 * 触发后立即清零累积，保证反向手势能马上响应（不会卡在胶囊状态回不去）。
 */
fun bottomChromeScroll(state: BottomChromeState) = object : NestedScrollConnection {
    private var accum = 0f
    private val threshold = 26f
    private var lastSwitch = 0L
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        accum += available.y
        val now = System.currentTimeMillis()
        // 冷却期内只累积方向、不切换，避免一次长滑动反复横跳
        if (now - lastSwitch < 180L) return Offset.Zero
        when {
            accum < -threshold -> {          // 上滑 → 折叠成胶囊
                if (!state.isCollapsed) { state.setCollapsed(true); lastSwitch = now }
                accum = 0f
            }
            accum > threshold -> {           // 下滑 → 展开回大 dock
                if (state.isCollapsed) { state.setCollapsed(false); lastSwitch = now }
                accum = 0f
            }
        }
        return Offset.Zero
    }
}
