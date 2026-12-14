package com.peace.nativeapp.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.R
import com.peace.nativeapp.theme.AppleBlue
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

val TABS = listOf("home", "discover", "radio", "library", "search")
val TAB_LABELS = listOf("主页", "新发现", "广播", "资料库", "搜索")
val TAB_ICONS = listOf(
    R.drawable.ic_dock_home, R.drawable.ic_dock_discover, R.drawable.ic_dock_radio,
    R.drawable.ic_dock_library, R.drawable.ic_dock_search
)

/**
 * dock —— 绝对居中方案：水滴是「选中 tab 格子自身的背景」，不靠任何 offset/translationX 计算。
 * 静止：选中的格子里画水滴背景 → 必然居中在图标上。
 * 拖动：临时覆盖层跟手；松手切到落点格子的背景。
 */
@Composable
fun LiquidDock(activeView: String, isDark: Boolean, onTab: (Int) -> Unit) {
    val targetIdx = TABS.indexOf(activeView).coerceAtLeast(0)
    var selectedIdx by remember { mutableIntStateOf(targetIdx) }
    LaunchedEffect(targetIdx) { if (targetIdx != selectedIdx) selectedIdx = targetIdx }

    var containerW by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val tabW = if (containerW > 0) containerW / TABS.size.toFloat() else with(density) { 60.dp.toPx() }

    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }  // 拖动时的浮点 tab 位置
    val scope = rememberCoroutineScope()
    val indColor = if (isDark) Color(0xFF48484E) else Color(0xFFE0E0E6)
    val activeTint = AppleBlue
    val idleTint = if (isDark) Color.White else Color(0xFF1A1A1A)

    Box(
        Modifier
            .fillMaxWidth()
            .height(66.dp)
            .onSizeChanged { containerW = it.width }
            .shadow(20.dp, RoundedCornerShape(33.dp))
            .clip(RoundedCornerShape(33.dp))
            .background(if (isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7))
            .border(1.dp, if (isDark) Color(0x33FFFFFF) else Color(0x22000000), RoundedCornerShape(33.dp))
            .pointerInput(tabW) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    var total = 0f
                    var lastX = down.position.x
                    var value = selectedIdx.toFloat()
                    dragging = false
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull() ?: break
                        if (!c.pressed) break
                        val dx = c.position.x - lastX
                        lastX = c.position.x
                        total += kotlin.math.abs(dx)
                        if (total > 3f) {
                            dragging = true
                            value = (value + dx / tabW).coerceIn(0f, (TABS.size - 1).toFloat())
                            dragValue = value
                            c.consume()
                        }
                    }
                    if (dragging) {
                        dragging = false
                        val idx = value.roundToInt().coerceIn(0, TABS.size - 1)
                        selectedIdx = idx
                        onTab(idx)
                    } else {
                        val idx = (down.position.x / tabW).toInt().coerceIn(0, TABS.size - 1)
                        selectedIdx = idx
                        onTab(idx)
                    }
                }
            }
    ) {
        // 5 个格子，每个格子自身承载水滴背景（选中时）——绝对居中在图标上
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            TABS.indices.forEach { i ->
                val active = i == selectedIdx
                val tint = if (active) activeTint else idleTint
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .padding(horizontal = 3.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(27.dp))
                        .background(if (active && !dragging) indColor else Color.Transparent),
                    Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Image(painterResource(TAB_ICONS[i]), TAB_LABELS[i], Modifier.size(24.dp),
                            colorFilter = ColorFilter.tint(tint))
                        Text(TAB_LABELS[i], color = tint, fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }
        // 拖动时的跟手覆盖水滴
        if (dragging) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = with(density) { (dragValue * tabW).toDp() })
                    .padding(start = 3.dp, end = 3.dp, top = 6.dp, bottom = 6.dp)
                    .fillMaxHeight()
                    .width(with(density) { tabW.toDp() })
                    .clip(RoundedCornerShape(27.dp))
                    .background(indColor)
            )
        }
    }
}
