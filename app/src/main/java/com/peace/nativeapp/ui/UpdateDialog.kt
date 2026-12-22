package com.peace.nativeapp.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApkInstaller
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.VersionInfo
import com.peace.nativeapp.theme.appCard
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.currentIsDark
import kotlinx.coroutines.launch

private val UpdateRed = Color(0xFFFF3B5C)
/** 更新弹窗局部颜色：随全局深色主题切换。 */
private fun udCard() = appCard()
private fun udFg() = appFg()
private fun udSub() = appSub()
private fun udChip(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFF2F2F7)
private fun udLogBg(): Color = if (currentIsDark.value) Color(0xFF1C1C1E) else Color(0xFFF7F7F9)

/** 解析 changelog（分号/换行分隔） */
private fun parseLog(changelog: String): List<String> =
    changelog.split('；', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

/**
 * 检查更新弹窗（图二）：版本号对比 + 更新项列表 + 大小/日期 + 稍后/立即更新。
 * @param upToDate 已是最新（显示不同文案）
 */
@Composable
fun UpdateDialog(
    info: VersionInfo,
    currentVersion: String,
    upToDate: Boolean,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var failMsg by remember { mutableStateOf("") }

    val lines = remember { parseLog(info.changelog) }
    val sizeMB = if (info.size > 0) String.format("%.1f", info.size / 1048576f) + " MB" else ""
    val dateStr = if (info.ts > 0) {
        // 兼容服务端秒级/毫秒级时间戳：小于 1e11 视为秒
        val ms = if (info.ts < 100_000_000_000L) info.ts * 1000L else info.ts
        java.text.SimpleDateFormat("yyyy/MM/dd", java.util.Locale.getDefault())
            .format(java.util.Date(ms))
    } else ""

    Dialog(onDismissRequest = { if (!downloading && !info.force) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f))
            .clickable(enabled = false) {}, Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 34.dp)
                    .heightIn(max = 620.dp)
                    .verticalScroll(rememberScrollState())
                    .clip(RoundedCornerShape(24.dp)).background(udCard()).padding(22.dp)
                    .clickable(enabled = false) {}
            ) {
                // 关闭按钮
                Box(Modifier.align(Alignment.End).size(28.dp).clip(CircleShape).background(udChip())
                    .clickable(enabled = !info.force) { onDismiss() }, Alignment.Center) {
                    Text("✕", color = udSub(), fontSize = 14.sp)
                }
                // 图标
                Image(painterResource(R.mipmap.ic_launcher), "Peace Music",
                    Modifier.align(Alignment.CenterHorizontally).size(72.dp).clip(RoundedCornerShape(18.dp)),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                Spacer(Modifier.height(10.dp))
                Text("Peace Music", color = udSub(), fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(6.dp))
                Text(if (upToDate) "已是最新版本" else "发现新版本", color = udFg(),
                    fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.height(14.dp))
                // 版本号（纵向堆叠，防止超长版本名被挤成竖排）
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("当前 v$currentVersion", color = udSub(), fontSize = 14.sp,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!upToDate) {
                        Spacer(Modifier.height(6.dp))
                        Text("↓", color = udSub(), fontSize = 16.sp)
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.clip(RoundedCornerShape(16.dp)).background(UpdateRed)
                            .padding(horizontal = 16.dp, vertical = 7.dp)) {
                            Text("新版 v${info.version}", color = Color.White, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // 更新项徽章
                Box(Modifier.align(Alignment.CenterHorizontally).clip(RoundedCornerShape(12.dp))
                    .background(UpdateRed.copy(0.1f)).padding(horizontal = 12.dp, vertical = 5.dp)) {
                    Text(if (upToDate) "当前已是最新" else "${lines.size} 项更新", color = UpdateRed,
                        fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(14.dp))
                // 更新日志卡片
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(udLogBg())
                    .padding(14.dp)) {
                    Column(Modifier.fillMaxWidth()) {
                        val display = if (upToDate) listOf("你正在使用最新版本 Peace Music", "持续为你带来更好的音乐体验")
                                      else lines
                        display.forEach { t ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(UpdateRed)
                                    .align(Alignment.Top).padding(top = 6.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(t, color = udFg(), fontSize = 13.sp, lineHeight = 18.sp,
                                    modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(listOf(sizeMB, dateStr).filter { it.isNotEmpty() }.joinToString(" · "),
                    color = udSub(), fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally))
                if (downloading) {
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { progress }, Modifier.fillMaxWidth().height(5.dp)
                        .clip(RoundedCornerShape(3.dp)), color = UpdateRed, trackColor = udChip())
                }
                if (failMsg.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(failMsg, color = UpdateRed, fontSize = 12.sp,
                        modifier = Modifier.align(Alignment.CenterHorizontally))
                }
                Spacer(Modifier.height(18.dp))
                Row {
                    if (!upToDate && !info.force) {
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(udChip())
                            .clickable(enabled = !downloading) { onDismiss() }.padding(vertical = 13.dp), Alignment.Center) {
                            Text("稍后再说", color = udSub(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(13.dp)).background(UpdateRed)
                        .clickable(enabled = !downloading) {
                            if (upToDate) { onDismiss(); return@clickable }
                            if (info.url.isEmpty()) { failMsg = "暂无下载地址"; return@clickable }
                            downloading = true; progress = 0f
                            scope.launch {
                                val file = ApkInstaller.download(ctx, info.url, "PEACE-MUSIC-v${info.version}.apk") {
                                    progress = it
                                }
                                downloading = false
                                if (file != null) {
                                    Toast.makeText(ctx, "下载完成，开始安装", Toast.LENGTH_SHORT).show()
                                    ApkInstaller.install(ctx, file)
                                } else failMsg = "下载失败，请检查网络"
                            }
                        }.padding(vertical = 13.dp), Alignment.Center) {
                        Text(if (upToDate) "好的" else if (downloading) "下载中 ${(progress * 100).toInt()}%" else "立即更新",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
