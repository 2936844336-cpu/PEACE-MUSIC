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
 * 底部导航条让位（照 Sonify）：max(真实系统底部 inset, 20dp 基线)。
 * - 有小白条/三键导航：用真实 inset（三键更大也让位）
 * - 隐藏小白条：inset=0，用 20dp 基线兜底 → dock 位置不变、不贴底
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
    return maxOf(real, 20.dp)
}

/** Modifier 版本：给 dock 容器加底部让位 */
@Composable
fun Modifier.dockBottomPaddingModifier(): Modifier =
    this.padding(bottom = dockBottomPadding())
