package com.peace.nativeapp.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.data.SongDownloader
import kotlinx.coroutines.launch

/** 下载在弹窗关闭后继续：用应用级 scope，不随 Dialog dispose 取消 */
private val DownloadScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main
)

private data class DlQuality(val level: String, val name: String, val sub: String, val tag: String = "")

private val DL_NCM = listOf(
    DlQuality("standard", "标准", "MP3 · 标准"),
    DlQuality("exhigh", "高品", "MP3 · 超高"),
    DlQuality("lossless", "无损", "FLAC · 无损"),
    DlQuality("hires", "高解析度无损", "FLAC · Hi-Res"),
    DlQuality("luxury", "高清臻音", "FLAC · 至臻音质", "AI升频"),
    DlQuality("atmos", "沉浸环绕声", "FLAC · 至臻全景声"),
    DlQuality("jymaster", "超清母带", "FLAC · 至臻母带", "AI升频"),
)
private val DL_QQ = listOf(
    DlQuality("128", "标准", "MP3 · 标准"),
    DlQuality("320", "高品", "MP3 · 超高"),
    DlQuality("flac", "无损", "FLAC · 无损"),
    DlQuality("hires", "臻品音质", "FLAC · 至臻音质", "AI升频"),
    DlQuality("atmos", "臻品全景声", "FLAC · 至臻全景声"),
    DlQuality("jymaster", "臻品母带", "FLAC · 至臻母带", "AI升频"),
)

/**
 * 下载歌曲弹窗（对齐网页下载流程）：
 * 1) 选音质 → 2) 探测真实格式 → 3) 流式下载到 Downloads/PEACE-Music → 实时进度弹窗。
 */
@Composable
fun DownloadSheet(song: Song, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val isNcm = song.platform == "ncm"
    val qualities = if (isNcm) DL_NCM else DL_QQ
    var selected by remember { mutableStateOf(if (isNcm) "exhigh" else "320") }

    var phase by remember { mutableStateOf(0) } // 0 选音质 1 下载中 2 完成/失败
    var progress by remember { mutableFloatStateOf(0f) }
    var resultMsg by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }
    var showMobileConfirm by remember { mutableStateOf(false) }

    fun startDownload() {
        phase = 1; progress = 0f
        DownloadScope.launch {
            // 探测真实格式
            val ext = ApiClient.downloadInfo(song, selected) ?: run {
                // 探测失败按默认映射继续
                if (selected in listOf("lossless","flac","hires","hres","jymaster","master","luxury","atmos")) "flac"
                else if (selected == "sky") "m4a" else "mp3"
            }
            val safeName = "${song.artistText.ifEmpty { "未知艺人" }} - ${song.name}"
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val fileName = "$safeName.$ext"
            val url = ApiClient.downloadUrl(song, selected)
            val ok = SongDownloader.download(ctx, url, ApiClient.token, fileName) { progress = it }
            success = ok
            val dest = com.peace.nativeapp.data.AppSettings.downloadDirName.ifEmpty { "下载/PEACE-Music" }
            resultMsg = if (ok) "已保存到 $dest" else "下载失败，请检查网络或音源"
            phase = 2
        }
    }

    // 点击下载：若关闭了“允许按流量下载”且当前非 WiFi，先弹确认框
    fun requestDownload() {
        val onCellular = com.peace.nativeapp.data.NetworkUtil.isCellular(ctx)
        if (!com.peace.nativeapp.data.AppSettings.mobileDownload && onCellular) {
            showMobileConfirm = true
        } else {
            startDownload()
        }
    }

    Dialog(onDismissRequest = { if (phase != 1) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.45f))
            .clickable(enabled = phase != 1) { onDismiss() }, Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 32.dp)
                    .clip(RoundedCornerShape(20.dp)).background(com.peace.nativeapp.theme.appCard())
                    .padding(20.dp)
                    .clickable(enabled = false) {}
            ) {
                when (phase) {
                    0 -> {
                        Text("下载音质", color = com.peace.nativeapp.theme.appFg(), fontSize = 18.sp,
                            fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("${song.name} · ${song.artistText}", color = com.peace.nativeapp.theme.appSub(), fontSize = 12.sp,
                            maxLines = 1)
                        Spacer(Modifier.height(12.dp))
                        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                            qualities.forEach { q ->
                                val on = q.level == selected
                                Row(
                                    Modifier.fillMaxWidth().clickable { selected = q.level }
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (on) Color(0xFFFF3B5C).copy(0.12f) else Color.Transparent)
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(q.name, color = if (on) Color(0xFFFF3B5C) else com.peace.nativeapp.theme.appFg(),
                                                fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                            if (q.tag.isNotEmpty()) {
                                                Spacer(Modifier.width(6.dp))
                                                Text(q.tag, color = Color(0xFFFF9500), fontSize = 10.sp)
                                            }
                                        }
                                        Spacer(Modifier.height(3.dp))
                                        Text(q.sub, color = com.peace.nativeapp.theme.appSub(), fontSize = 12.sp)
                                    }
                                    if (on) Text("✓", color = Color(0xFFFF3B5C), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row {
                            Box(Modifier.clip(RoundedCornerShape(12.dp))
                                .background(com.peace.nativeapp.theme.appChip())
                                .clickable { onDismiss() }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                                Text("取消", color = com.peace.nativeapp.theme.appSub(), fontSize = 14.sp)
                            }
                            Spacer(Modifier.width(12.dp))
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFFF3B5C))
                                .clickable { requestDownload() }.padding(vertical = 12.dp), Alignment.Center) {
                                Text("确认下载", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    1 -> {
                        Text("正在下载", color = com.peace.nativeapp.theme.appFg(), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("${song.name} · ${qualities.find { it.level == selected }?.name}",
                            color = com.peace.nativeapp.theme.appSub(), fontSize = 12.sp, maxLines = 1)
                        Spacer(Modifier.height(20.dp))
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp)
                            .clip(RoundedCornerShape(3.dp)), color = Color(0xFFFF3B5C),
                            trackColor = com.peace.nativeapp.theme.appChip())
                        Spacer(Modifier.height(10.dp))
                        Text("${(progress * 100).toInt()}%", color = com.peace.nativeapp.theme.appFg(),
                            fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.CenterHorizontally))
                        Spacer(Modifier.height(14.dp))
                        Text("可在后台继续下载，完成后到 下载/PEACE-Music 查看",
                            color = com.peace.nativeapp.theme.appSub(), fontSize = 12.sp,
                            modifier = Modifier.align(Alignment.CenterHorizontally))
                        Spacer(Modifier.height(16.dp))
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(com.peace.nativeapp.theme.appChip())
                            .clickable { onDismiss() }.padding(vertical = 12.dp), Alignment.Center) {
                            Text("后台下载", color = com.peace.nativeapp.theme.appFg(), fontSize = 14.sp,
                                fontWeight = FontWeight.Bold)
                        }
                    }
                    2 -> {
                        Text(if (success) "下载完成" else "下载失败", color = com.peace.nativeapp.theme.appFg(),
                            fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text(resultMsg, color = com.peace.nativeapp.theme.appSub(), fontSize = 13.sp)
                        Spacer(Modifier.height(20.dp))
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFFF3B5C)).clickable { onDismiss() }.padding(vertical = 12.dp), Alignment.Center) {
                            Text("完成", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 非 WiFi 下载确认：关闭“允许按流量下载”时点下载先弹此层
            if (showMobileConfirm) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable(enabled = false) {},
                    Alignment.Center) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 40.dp)
                            .clip(RoundedCornerShape(20.dp)).background(com.peace.nativeapp.theme.appCard())
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("流量下载提醒", color = com.peace.nativeapp.theme.appFg(),
                            fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text("当前为非 WiFi 网络，继续下载将消耗移动流量。是否继续？",
                            color = com.peace.nativeapp.theme.appSub(), fontSize = 13.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Spacer(Modifier.height(18.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(com.peace.nativeapp.theme.appChip())
                                .clickable { showMobileConfirm = false; onDismiss() }.padding(vertical = 12.dp),
                                Alignment.Center) {
                                Text("不了谢谢", color = com.peace.nativeapp.theme.appFg(),
                                    fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFFFF3B5C))
                                .clickable { showMobileConfirm = false; startDownload() }.padding(vertical = 12.dp),
                                Alignment.Center) {
                                Text("继续下载", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
