package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.R
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.player.TenBandEqualizer
import com.peace.nativeapp.player.TenBandEqProcessor
import com.peace.nativeapp.theme.currentIsDark
import kotlin.math.log10

/**
 * 十段均衡器详情页（纯软件 DSP）。
 * 滑块增益 -12..+12 dB，实时写入 [TenBandEqProcessor.State]，频响曲线用真实 biquad 系数绘制。
 */
@Composable
fun TenBandEqScreen(onBack: () -> Unit) {
    val isDark = currentIsDark.value
    val bg = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F7)
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    val accent = Color(0xFF0A84FF)

    var enabled by remember { mutableStateOf(AppSettings.tenBandEqEnabled) }
    var gains by remember { mutableStateOf(AppSettings.tenBandEqGains) }
    var presetName by remember { mutableStateOf(AppSettings.tenBandEqPreset) }

    // 任一增益变化即持久化并推给 DSP
    fun commit(newGains: FloatArray, newPreset: String) {
        gains = newGains
        presetName = newPreset
        AppSettings.tenBandEqGains = newGains
        AppSettings.tenBandEqPreset = newPreset
    }

    val presets = tenBandPresets()
    // 用 48kHz 计算一条示意频响（仅用于曲线形状，与播放采样率下形状一致）
    val curve = remember(gains) { computeResponse(gains) }

    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape)
                    .background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                    .clickable(onClick = onBack), Alignment.Center
            ) {
                Image(
                    painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(fg)
                )
            }
            Spacer(Modifier.width(12.dp))
            Text("十段均衡器", color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }

        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                // 底部多留一段，避免最后一行被底部 dock/导航栏遮挡（与全局 dock 高度对齐）
                .navigationBarsPadding().padding(bottom = 96.dp)
        ) {
            // 开关卡
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card)
                    .padding(16.dp), verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用十段均衡器", color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text("纯软件 DSP · 31Hz ~ 16kHz 十段精调", color = fg2, fontSize = 12.sp)
                }
                SwitchCompat(enabled, accent) {
                    enabled = it
                    AppSettings.tenBandEqEnabled = it
                    TenBandEqProcessor.State.setEnabled(it)
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabelCompat("频响曲线", fg2)
            // 频响曲线
            Box(
                Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(14.dp))
                    .background(card)
            ) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val grid = fg2.copy(alpha = 0.25f)
                    // 横线（0dB 中线 + ±6/±12）
                    val dbLines = listOf(12f, 6f, 0f, -6f, -12f)
                    for (db in dbLines) {
                        val y = h / 2f - (db / 15f) * (h / 2f)
                        drawLine(grid, androidx.compose.ui.geometry.Offset(0f, y),
                            androidx.compose.ui.geometry.Offset(w, y), 1.dp.toPx())
                    }
                    // 竖线（十个频点）
                    for (i in 0..9) {
                        val x = w * i / 9f
                        drawLine(grid, androidx.compose.ui.geometry.Offset(x, 0f),
                            androidx.compose.ui.geometry.Offset(x, h), 1.dp.toPx())
                    }
                    // 曲线：合成响应
                    val path = Path()
                    for (x in 0..w.toInt() step 2) {
                        val t = x / w
                        val idx = (t * (curve.size - 1)).toInt().coerceIn(0, curve.size - 1)
                        val db = curve[idx]
                        val y = h / 2f - (db / 15f) * (h / 2f)
                        if (x == 0) path.moveTo(x.toFloat(), y) else path.lineTo(x.toFloat(), y)
                    }
                    drawPath(path, accent, style = Stroke(width = 2.5.dp.toPx()))
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabelCompat("预设", fg2)
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.take(4).forEach { (name, arr) ->
                    PresetChipCompat(name, name == presetName, fg, accent, Modifier.weight(1f)) {
                        commit(arr.copyOf(), name)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.drop(4).forEach { (name, arr) ->
                    PresetChipCompat(name, name == presetName, fg, accent, Modifier.weight(1f)) {
                        commit(arr.copyOf(), name)
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            SectionLabelCompat("十段增益（-12 ~ +12 dB）", fg2)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card)
                    .padding(vertical = 16.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val freqs = TenBandEqualizer.CENTER_FREQUENCIES
                for (i in 0..9) {
                    EqBandColumnCompat(
                        freqLabel = if (freqs[i] >= 1000) "${freqs[i] / 1000}k" else "${freqs[i]}",
                        db = gains[i], accent = accent, fg2 = fg2
                    ) { newDb ->
                        val arr = gains.copyOf()
                        arr[i] = newDb
                        commit(arr, "自定义")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card)
                    .clickable { commit(FloatArray(10), "原音") }.padding(16.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text("重置为原音", color = accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 用真实 TenBandEqualizer 系数算 64 点合成频响（20Hz~20kHz 对数分布），返回 dB 数组。 */
private fun computeResponse(gains: FloatArray): FloatArray {
    return try {
        val eq = TenBandEqualizer(48000, 1)
        gains.forEachIndexed { i, g -> eq.setBandGain(i, g) }
        val n = 128
        val out = FloatArray(n)
        for (i in 0 until n) {
            val f = 20.0 * Math.pow(20000.0 / 20.0, i.toDouble() / (n - 1))
            out[i] = eq.magnitudeDbAt(f.toFloat()).coerceIn(-15f, 15f)
        }
        out
    } catch (_: Throwable) {
        FloatArray(128)
    }
}

private fun tenBandPresets(): List<Pair<String, FloatArray>> = listOf(
    "原音" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
    "流行" to floatArrayOf(-1f, 0f, 1f, 3f, 2f, 0f, -1f, -1f, 1f, 2f),
    "摇滚" to floatArrayOf(4f, 3f, 1f, -1f, -2f, 1f, 3f, 4f, 4f, 3f),
    "古典" to floatArrayOf(3f, 2f, 1f, 0f, 0f, -1f, 1f, 2f, 3f, 2f),
    "人声" to floatArrayOf(-2f, -1f, 0f, 2f, 4f, 4f, 2f, 0f, -1f, -2f),
    "重低音" to floatArrayOf(7f, 6f, 4f, 2f, 0f, -1f, 0f, 0f, 0f, 0f),
    "电子" to floatArrayOf(5f, 4f, 2f, 0f, -1f, 1f, 3f, 4f, 3f, 4f),
    "明亮" to floatArrayOf(-1f, -1f, 0f, 0f, 0f, 1f, 3f, 4f, 4f, 3f),
)

@Composable
private fun SectionLabelCompat(text: String, color: Color) {
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
}

@Composable
private fun SwitchCompat(checked: Boolean, accent: Color, onChange: (Boolean) -> Unit) {
    androidx.compose.material3.Switch(
        checked = checked,
        onCheckedChange = onChange,
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = accent,
            uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFF8E8E93)
        )
    )
}

@Composable
private fun PresetChipCompat(
    name: String, selected: Boolean, fg: Color, accent: Color,
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    Text(name, color = if (selected) Color.White else fg, fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        textAlign = TextAlign.Center,
        modifier = modifier.clip(RoundedCornerShape(10.dp))
            .background(if (selected) accent else Color(0x1A8E8E93))
            .clickable(onClick = onClick).padding(vertical = 10.dp))
}

@Composable
private fun EqBandColumnCompat(
    freqLabel: String, db: Float, accent: Color, fg2: Color, onGain: (Float) -> Unit
) {
    val maxDb = 12f
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(32.dp)) {
        Text("%+.1f".format(db), color = accent, fontSize = 10.sp)
        Box(
            Modifier.fillMaxHeight().height(150.dp).width(4.dp).clip(RoundedCornerShape(2.dp))
                .background(Color(0x338E8E93)),
            contentAlignment = Alignment.Center
        ) {
            // 中轴线
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x668E8E93)))
            // 增益指示块（可点击上/下半区 +/-1dB）
            val ratio = (db / maxDb).coerceIn(-1f, 1f)
            Box(
                Modifier.fillMaxWidth()
                    .height((kotlin.math.abs(ratio) * 70).dp.coerceAtLeast(2.dp))
                    .offset(y = (-ratio * 35).dp)
                    .clip(RoundedCornerShape(2.dp)).background(accent)
            )
            Column(Modifier.matchParentSize()) {
                Box(Modifier.weight(1f).fillMaxWidth().clickable { onGain((db + 1f).coerceAtMost(maxDb)) })
                Box(Modifier.weight(1f).fillMaxWidth().clickable { onGain((db - 1f).coerceAtLeast(-maxDb)) })
            }
        }
        Text(freqLabel, color = fg2, fontSize = 10.sp)
    }
}
