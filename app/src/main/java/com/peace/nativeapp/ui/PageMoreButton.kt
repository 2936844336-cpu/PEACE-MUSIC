package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.peace.nativeapp.R

/**
 * 一级页标题栏右上角的三点按钮 —— 直接嵌在各页面标题 Row 内，
 * 随页面内容一起滚动（滑下去即消失），不再全局悬浮常驻。
 * 五个一级页统一使用，位置完全一致（与标题同一水平线、右上角）。
 */
@Composable
fun PageMoreButton(onClick: () -> Unit) {
    val isDark = com.peace.nativeapp.theme.currentIsDark.value
    Box(
        Modifier.size(38.dp).clip(CircleShape)
            .background(if (isDark) androidx.compose.ui.graphics.Color(0xFF2A2A30)
                        else androidx.compose.ui.graphics.Color(0xFFEDEDF0))
            .clickable { onClick() },
        Alignment.Center
    ) {
        Image(
            painterResource(R.drawable.ic_more_dots_vert), "更多",
            Modifier.size(22.dp),
            colorFilter = ColorFilter.tint(com.peace.nativeapp.theme.appFg())
        )
    }
}
