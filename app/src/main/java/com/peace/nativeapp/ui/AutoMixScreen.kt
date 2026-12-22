package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.R
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.theme.currentIsDark

/** BeatNet 智能自动混音设置页。 */
@Composable
fun AutoMixScreen(onBack: () -> Unit) {
    val isDark = currentIsDark.value
    val bg = if (isDark) Color(0xFF000000) else Color(0xFFF2F2F7)
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    val accent = Color(0xFF0A84FF)

    var enabled by remember { mutableStateOf(AppSettings.autoMixEnabled) }
    var duration by remember { mutableIntStateOf(AppSettings.autoMixDurationSec) }
    var curve by remember { mutableStateOf(AppSettings.autoMixFadeCurve) }
    var tempoMatch by remember { mutableStateOf(AppSettings.autoMixTempoMatching) }
    var maxTempo by remember { mutableIntStateOf(AppSettings.autoMixMaxTempoPercent) }
    var bars by remember { mutableIntStateOf(AppSettings.autoMixBars) }
    var tailBars by remember { mutableIntStateOf(AppSettings.autoMixTailBars) }

    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape)
                .background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                .clickable(onClick = onBack), Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(fg))
            }
            Spacer(Modifier.width(12.dp))
            Text("智能自动混音", color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            // 底部多留一段，避免最后一行被底部 dock/导航栏遮挡
            .navigationBarsPadding().padding(bottom = 96.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("启用 BeatNet 自动混音", color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text("分析节拍 · 匹配节奏 · 切歌平滑淡入", color = fg2, fontSize = 12.sp)
                }
                Switch(checked = enabled, onCheckedChange = {
                    enabled = it; AppSettings.autoMixEnabled = it
                }, colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White, checkedTrackColor = accent,
                    uncheckedThumbColor = Color.White, uncheckedTrackColor = Color(0xFF8E8E93)))
            }

            Spacer(Modifier.height(12.dp))
            // 【一键测试】强制在下一首做 5 秒交叉淡化，用来快速验证功能是否接通
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(accent)
                .clickable { com.peace.nativeapp.player.PlayerController.testCrossfade() }
                .padding(vertical = 14.dp), Alignment.Center) {
                Text("立即测试交叉淡化（5 秒）", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(5.dp))
            Text("播放中点此，约 5 秒内应听到两首歌重叠淡入淡出并切到下一首；若无效请到诊断日志查看 XFADE 记录。",
                color = fg2, fontSize = 11.sp)

            Spacer(Modifier.height(16.dp))
            Text("混音时长：$duration 秒", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            androidx.compose.material3.Slider(value = duration.toFloat(),
                valueRange = 3f..32f, steps = 0,
                onValueChange = { duration = it.toInt().also { v -> AppSettings.autoMixDurationSec = v } },
                colors = androidx.compose.material3.SliderDefaults.colors(activeTrackColor = accent, thumbColor = accent))

            Spacer(Modifier.height(12.dp))
            SectionLabelAM("淡化曲线", fg2)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("等功率", "平滑", "线性").forEach { name ->
                    val sel = name == curve
                    Text(name, color = if (sel) Color.White else fg, fontSize = 13.sp,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (sel) accent else Color(0x1A8E8E93))
                            .clickable { curve = name; AppSettings.autoMixFadeCurve = name }
                            .padding(vertical = 10.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("匹配节奏", color = fg, fontSize = 15.sp)
                    Text("按 BPM 对齐两曲速度", color = fg2, fontSize = 12.sp)
                }
                Switch(checked = tempoMatch, onCheckedChange = {
                    tempoMatch = it; AppSettings.autoMixTempoMatching = it
                }, colors = SwitchDefaults.colors(checkedTrackColor = accent))
            }

            Spacer(Modifier.height(12.dp))
            Text("最大变速幅度：$maxTempo%", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            androidx.compose.material3.Slider(value = maxTempo.toFloat(), valueRange = 0f..8f, steps = 0,
                onValueChange = { maxTempo = it.toInt().also { v -> AppSettings.autoMixMaxTempoPercent = v } },
                colors = androidx.compose.material3.SliderDefaults.colors(activeTrackColor = accent, thumbColor = accent))

            Spacer(Modifier.height(12.dp))
            Text("过渡小节：$bars 小节", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            androidx.compose.material3.Slider(value = bars.toFloat(), valueRange = 1f..16f, steps = 0,
                onValueChange = { bars = it.toInt().also { v -> AppSettings.autoMixBars = v } },
                colors = androidx.compose.material3.SliderDefaults.colors(activeTrackColor = accent, thumbColor = accent))

            Spacer(Modifier.height(12.dp))
            Text("跳尾奏：$tailBars 小节", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            androidx.compose.material3.Slider(value = tailBars.toFloat(), valueRange = 0f..16f, steps = 0,
                onValueChange = { tailBars = it.toInt().also { v -> AppSettings.autoMixTailBars = v } },
                colors = androidx.compose.material3.SliderDefaults.colors(activeTrackColor = accent, thumbColor = accent))

            Spacer(Modifier.height(16.dp))
            Text("由 BeatNet 节拍分析驱动：切歌前分析出 BPM 与强拍，按小节对齐、匹配节奏、跳过尾奏，并在切换处平滑淡入。分析在后台进行，不影响播放流畅度。",
                color = fg2, fontSize = 12.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionLabelAM(text: String, color: Color) {
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 2.dp, bottom = 2.dp))
}
