package com.peace.nativeapp.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.view.View
import android.view.ViewTreeObserver

/**
 * 底部导航条让位：贴合手势条，参考 SP(kasumi) 的贴底观感。
 * - 有小白条/三键导航：用真实 inset，再叠加很小的贴底留白
 * - 隐藏小白条：inset=0，用 6dp 基线兜底，避免 dock 贴死屏幕底边
 */
@Composable
fun dockBottomPadding(): Dp {
    val context = LocalContext.current
    val density = LocalDensity.current
    val insetPx = remember(context) {
        androidx.compose.runtime.mutableIntStateOf(0)
    }
    DisposableEffect(context) {
        val view = (context as? android.app.Activity)?.window?.decorView?.rootView
        fun update() {
            if (view == null) return
            val insets = ViewCompat.getRootWindowInsets(view)
            insetPx.intValue = insets?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
        }
        update()
        var listener: View.OnAttachStateChangeListener? = null
        if (view != null) {
            listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { update() }
                override fun onViewDetachedFromWindow(v: View) {}
            }
            view.addOnAttachStateChangeListener(listener)
            val layoutListener = object : ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() { update() }
            }
            view.viewTreeObserver?.addOnGlobalLayoutListener(layoutListener)
        }
        onDispose {
            if (view != null && listener != null) view.removeOnAttachStateChangeListener(listener)
        }
    }
    val real = with(density) { insetPx.intValue.toDp() }
    // 有手势条：直接用真实 inset，dock 贴合手势条上方（不再多垫 20dp）；
    // 有手势条：用真实 inset，贴合手势条上方（保持下移效果）；
    // 隐藏小白条 / inset 过小：用 16dp 下限兜底，避免 dock 与折叠迷你条贴死屏幕底、歌名被裁切。
    return maxOf(real, 16.dp)
}

/** Modifier 版本：给 dock 容器加底部让位 */
@Composable
fun Modifier.dockBottomPaddingModifier(): Modifier =
    this.padding(bottom = dockBottomPadding())
