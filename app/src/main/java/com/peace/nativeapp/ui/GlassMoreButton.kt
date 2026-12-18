package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.peace.nativeapp.R
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.currentIsDark

/**
 * 首页右上角悬浮三点圆钮。
 *
 * 稳定性修复：v4.0.6 曾让本按钮用 kyant drawBackdrop 对同一个 backdrop 做首帧二次采样
 * （与顶栏 GlobalTopGlassLayer 同时采样），触发 backdrop 自引用导致部分机型启动即闪退。
 * 这里改为纯色半透明圆钮（与稳定版 PageMoreButton 同材质），保留悬浮位置与观感，但不再
 * 参与 backdrop 采样，彻底消除该崩溃路径。backdrop 参数保留仅为兼容调用点（忽略）。
 */
@Composable
fun GlassMoreButton(
    backdrop: Any? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isDark = currentIsDark.value
    val bg = if (isDark) Color(0xFF2A2A30).copy(0.72f) else Color.White.copy(0.78f)
    Box(
        modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable { onClick() },
        Alignment.Center
    ) {
        Image(
            painterResource(R.drawable.ic_more_dots_vert), "更多",
            Modifier.size(22.dp),
            colorFilter = ColorFilter.tint(appFg())
        )
    }
}
