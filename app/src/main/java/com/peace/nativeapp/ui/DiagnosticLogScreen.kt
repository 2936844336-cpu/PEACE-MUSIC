package com.peace.nativeapp.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.R
import com.peace.nativeapp.player.PlaybackDiag
import com.peace.nativeapp.theme.DarkBg
import com.peace.nativeapp.theme.LightBg
import com.peace.nativeapp.theme.currentIsDark
import kotlinx.coroutines.delay

/**
 * 通知栏按钮诊断日志页。
 * 用户在通知栏点播放/暂停/上下首后，进入此页即可看到整条命令链路的日志，
 * 点「复制全部」粘贴发给开发者，无需 adb logcat。
 */
@Composable
fun DiagnosticLogScreen(onBack: () -> Unit) {
    val isDark = currentIsDark.value
    val bg = if (isDark) DarkBg else LightBg
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    val appCtx = LocalContext.current

    var logText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        while (true) {
            logText = PlaybackDiag.dump()
            delay(800L)
        }
    }

    fun copyAll() {
        val text = PlaybackDiag.dump()
        if (text.isBlank()) {
            Toast.makeText(appCtx, "暂无日志，请先去通知栏点几下按钮", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val cb = appCtx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cb.setPrimaryClip(ClipData.newPlainText("PEACE_MUSIC_诊断日志", text))
            Toast.makeText(appCtx, "已复制 ${text.lines().size} 行，粘贴发给开发者即可", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(appCtx, "复制失败：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                .clickable(onClick = onBack), Alignment.Center) {
                androidx.compose.material3.Icon(painterResource(R.drawable.ic_back_web), "返回",
                    Modifier.size(20.dp), tint = fg)
            }
            Spacer(Modifier.width(12.dp))
            Text("通知栏按钮诊断", color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Text("使用方法：先点下面的「清空」→ 打开通知栏播放卡片，依次点播放/暂停、上一首、下一首 → 回到这里，日志会自动出现 → 点「复制全部」发给开发者。",
                color = fg2, fontSize = 13.sp, lineHeight = 19.sp,
                modifier = Modifier.padding(bottom = 12.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip("刷新", fg, card) { logText = PlaybackDiag.dump() }
                ActionChip("复制全部", Color(0xFFFF3B30), card) { copyAll() }
                ActionChip("清空", fg2, card) { PlaybackDiag.clear(); logText = "" }
            }

            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(card).padding(14.dp)) {
                if (logText.isBlank()) {
                    Text("（暂无日志）\n\n去通知栏点几下播放按钮，日志会自动显示在这里。",
                        color = fg2, fontSize = 13.sp, lineHeight = 19.sp)
                } else {
                    Text(logText, color = fg, fontSize = 11.sp, lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ActionChip(label: String, color: Color, card: Color, onClick: () -> Unit) {
    Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(card)
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp))
}
