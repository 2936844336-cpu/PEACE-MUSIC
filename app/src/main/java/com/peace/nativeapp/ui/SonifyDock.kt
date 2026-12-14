package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.Backdrop
import com.peace.nativeapp.liquid.LiquidBottomTab
import com.peace.nativeapp.liquid.LiquidBottomTabs
import com.peace.nativeapp.theme.AppleBlue

/**
 * 照 Sonify 的完整液态玻璃 dock —— 真折射/高光/内阴影/阻尼拖拽/按压缩放。
 * 水滴跟手滑动、点击切换、居中，全部由 Sonify 的 LiquidBottomTabs 提供。
 */
@Composable
fun SonifyDock(
    activeView: String,
    backdrop: Backdrop,
    isDark: Boolean,
    onTab: (Int) -> Unit
) {
    val selected = TABS.indexOf(activeView).coerceAtLeast(0)
    LiquidBottomTabs(
        selectedTabIndex = { selected },
        onTabSelected = onTab,
        backdrop = backdrop,
        tabsCount = TABS.size,
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
    ) {
        repeat(TABS.size) { i ->
            val active = i == selected
            val tint = if (active) AppleBlue else if (isDark) Color.White else Color(0xFF1A1A1A)
            LiquidBottomTab(onClick = { onTab(i) }) {
                Image(
                    painterResource(TAB_ICONS[i]), TAB_LABELS[i],
                    Modifier.size(24.dp), colorFilter = ColorFilter.tint(tint)
                )
                Text(
                    TAB_LABELS[i], color = tint, fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
    }
}
