package com.peace.nativeapp.liquid

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 调试调控台：仅在 debug 构建可用（[ENABLED] 由 BuildConfig.DEBUG 决定）。
 * 参数均为 100f = 原样，滑块即时作用于玻璃渲染（读取点见各字段注释）。
 */
object DebugTuning {
    /** release 包恒为 false：调控台入口与参数覆盖彻底关闭。 */
    val ENABLED: Boolean = com.peace.nativeapp.BuildConfig.DEBUG

    // 玻璃模糊（映射 SettingsLibrary.GlassBlurScale / FrostedBlurScale）
    var blur by mutableFloatStateOf(100f)          // 0..250，100=1.0x
    var frosted by mutableFloatStateOf(100f)       // 0..250，100=1.0x
    // 材质
    var opacity by mutableFloatStateOf(50f)        // 容器表面 alpha 0..100（原样 50 → 0.5）
    var refraction by mutableFloatStateOf(100f)    // lens 折射强度倍率 0..250，100=原样
    var thickness by mutableFloatStateOf(100f)     // lens 厚度（第二参数）倍率 0..250
    var highlight by mutableFloatStateOf(100f)     // 高光强度倍率 0..250
    var pressBoost by mutableFloatStateOf(100f)    // 按压缩放倍率 0..250
    var darkBg by mutableStateOf(true)             // 深色背景（底栏同步深色）
    var selectionOpacity by mutableFloatStateOf(100f) // 选中块底板不透明度倍率

    var sheetOpen by mutableStateOf(false)

    /** 预设：0 键盘 / 1 斜线 / 2 文字 / 3 彩色 —— 只调色与背景，材质参数不动。 */
    var preset by mutableIntStateOf(0)

    fun reset() {
        blur = 100f; frosted = 100f; opacity = 50f; refraction = 100f
        thickness = 100f; highlight = 100f; pressBoost = 100f
        darkBg = true; selectionOpacity = 100f
    }

    // 供渲染读取的换算值（100f = 1.0）
    val blurScale: Float get() = blur / 100f
    val frostedScale: Float get() = frosted / 100f
    val refractionScale: Float get() = refraction / 100f
    val thicknessScale: Float get() = thickness / 100f
    val highlightScale: Float get() = highlight / 100f
    val pressScale: Float get() = pressBoost / 100f
    val surfaceAlpha: Float get() = (opacity / 100f).coerceIn(0f, 1f)
    val selectionAlpha: Float get() = (selectionOpacity / 100f).coerceIn(0f, 1f)
}

/** 调控台面板：ModalBottomSheet 风格，仿 SP 调试面板滑块。 */
@Composable
fun DebugConsoleSheet(onDismiss: () -> Unit) {
    if (!DebugTuning.sheetOpen) return
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.45f))
        .clickable(enabled = true, indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { onDismiss() }) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(if (DebugTuning.darkBg) Color(0xFF1C1C1E) else Color.White)
                .verticalScroll(scroll)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally)
                .size(width = 38.dp, height = 4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color.Gray.copy(0.5f)))
            Spacer(Modifier.height(10.dp))
            val fg = if (DebugTuning.darkBg) Color.White else Color(0xFF1A1A1A)
            val sub = if (DebugTuning.darkBg) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
            Text("玻璃调控台", color = fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("仅调试包可用 · 100 = 原样", color = sub, fontSize = 12.sp)
            Spacer(Modifier.height(12.dp))

            // 预设切换
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("键盘", "斜线", "文字", "彩色").forEachIndexed { i, label ->
                    val active = DebugTuning.preset == i
                    Box(
                        Modifier.clip(RoundedCornerShape(18.dp))
                            .background(if (active) Color(0xFF0071E3) else if (DebugTuning.darkBg) Color(0xFF2C2C2E) else Color(0xFFE9E9EE))
                            .clickable {
                                DebugTuning.preset = i
                                DebugTuning.darkBg = i != 3 // 彩色预设走浅色背景
                            }
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        Alignment.Center
                    ) { Text(label, color = if (active) Color.White else fg, fontSize = 13.sp) }
                }
            }
            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("深色背景（底栏同步深色）", color = fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(checked = DebugTuning.darkBg, onCheckedChange = { DebugTuning.darkBg = it })
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(if (DebugTuning.darkBg) Color(0xFF2C2C2E) else Color(0xFFE9E9EE))
                    .clickable { DebugTuning.reset() }
                    .padding(vertical = 12.dp), Alignment.Center
            ) { Text("恢复当前样式默认值", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
            Spacer(Modifier.height(14.dp))

            SliderRow("材质 · 模糊 blur", DebugTuning.blur, 0f..250f, fg, sub) { DebugTuning.blur = it }
            SliderRow("材质 · 表面不透明度 opacity", DebugTuning.opacity, 0f..100f, fg, sub) { DebugTuning.opacity = it }
            SliderRow("材质 · 折射 refraction（外框边缘）", DebugTuning.refraction, 0f..250f, fg, sub) { DebugTuning.refraction = it }
            SliderRow("材质 · 玻璃厚度 thickness（外框边缘）", DebugTuning.thickness, 0f..250f, fg, sub) { DebugTuning.thickness = it }
            SliderRow("材质 · 高光 highlight", DebugTuning.highlight, 0f..250f, fg, sub) { DebugTuning.highlight = it }
            SliderRow("材质 · 按压缩放 pressBoost（按住时可见）", DebugTuning.pressBoost, 0f..250f, fg, sub) { DebugTuning.pressBoost = it }
            SliderRow("选中块不透明度 selectionOpacity", DebugTuning.selectionOpacity, 0f..100f, fg, sub) { DebugTuning.selectionOpacity = it }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SliderRow(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    fg: Color, sub: Color, onChange: (Float) -> Unit
) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = fg, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(value.toInt().toString(), color = sub, fontSize = 13.sp)
        }
        Slider(
            value = value, onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF0071E3),
                activeTrackColor = Color(0xFF0071E3),
                inactiveTrackColor = sub.copy(0.35f)
            )
        )
    }
}
