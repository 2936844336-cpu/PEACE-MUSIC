package com.peace.nativeapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * 音源管理页：导入音源部署包(zip)或单个 js 插件，列出已装插件、启停、删除。
 * 引擎复用已验证的 LXEngine（系统 WebView/V8）。
 */
@Composable
fun LxSourceManager(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = currentIsDark.value
    val bg = if (isDark) DarkBg else LightBg
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    val accent = Color(0xFFFF3B5C)

    val lxDir = File(ctx.filesDir, "lx")
    var plugins by remember { mutableStateOf(refreshPlugins(lxDir)) }
    var enabledAll by remember { mutableStateOf(AppSettings.localSourceEnabled) }
    var importing by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var diagnosing by remember { mutableStateOf(false) }
    var diagResult by remember { mutableStateOf<String?>(null) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                try {
                    if (!lxDir.exists()) lxDir.mkdirs()
                    val name = uri.lastPathSegment ?: "import"
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: return@withContext "读取失败：无法打开文件"
                    // 用文件头 magic 判断 zip（PK\x03\x04），不依赖扩展名
                    val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
                    val looksJs = name.endsWith(".js", true) ||
                        String(bytes, 0, minOf(bytes.size, 200), Charsets.UTF_8).let {
                            it.contains("globalThis") || it.contains("EVENT_NAMES") || it.contains("lx.request")
                        }
                    when {
                        isZip -> {
                            var count = 0
                            ZipInputStream(bytes.inputStream()).use { zis ->
                                var entry = zis.nextEntry
                                while (entry != null) {
                                    if (!entry.isDirectory && entry.name.endsWith(".js", true)) {
                                        val simple = File(entry.name).name
                                        FileOutputStream(File(lxDir, simple)).use { it.write(zis.readBytes()) }
                                        count++
                                    }
                                    zis.closeEntry(); entry = zis.nextEntry
                                }
                            }
                            "已导入 $count 个音源插件"
                        }
                        looksJs -> {
                            val safe = if (name.endsWith(".js", true)) File(name).name else "lx_${System.currentTimeMillis()}.js"
                            FileOutputStream(File(lxDir, safe)).use { it.write(bytes) }
                            "已导入 1 个音源插件"
                        }
                        else -> "不支持的文件：请选 .zip 部署包或 .js 插件（识别名=$name, 大小=${bytes.size}）"
                    }
                } catch (e: Exception) { "导入失败：${e.javaClass.simpleName} ${e.message}" }
            }
            plugins = refreshPlugins(lxDir)
            // 导入成功后自动打开「启用本地音源」总开关，并强制引擎重新加载，做到"导入即用、播放不再走云端"
            if (result.startsWith("已导入")) {
                AppSettings.localSourceEnabled = true
                enabledAll = true
                try { com.peace.nativeapp.lx.LxManager.ensureLoaded(force = true) } catch (ignored: Exception) {}
            }
            importing = false
            toast = result
        }
    }

    LaunchedEffect(toast) {
        if (toast != null) {
            try {
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("音源导入结果", toast))
            } catch (ignored: Exception) {}
            kotlinx.coroutines.delay(5000); toast = null
        }
    }

    Box(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(card).clickable { onBack() }, Alignment.Center) {
                    Text("‹", color = fg, fontSize = 28.sp)
                }
                Spacer(Modifier.width(12.dp))
                Text("音源管理", color = fg, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
            Text("导入音源后，App 的搜索与播放可直接使用插件解析，不依赖云端。歌词/封面/罗马音仍走云端。",
                color = fg2, fontSize = 12.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(12.dp))

            // 总开关
            CardBox(card) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("启用本地音源", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text("开启后搜索/播放优先用已装插件", color = fg2, fontSize = 11.sp)
                    }
                    SwitchBox(enabledAll) {
                        enabledAll = !enabledAll
                        AppSettings.localSourceEnabled = enabledAll
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            // 导入按钮
            CardBox(card) {
                Row(Modifier.fillMaxWidth().clickable { pickFile.launch("*/*") }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (importing) "正在导入…" else "导入音源包", color = accent, fontSize = 15.sp)
                        Text("选择音源部署包(.zip) 或单个插件(.js)", color = fg2, fontSize = 11.sp)
                    }
                    Text("＋", color = accent, fontSize = 22.sp)
                }
            }
            Spacer(Modifier.height(12.dp))

            Text("已安装插件（${plugins.size}）", color = fg2, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
            Spacer(Modifier.height(6.dp))
            if (plugins.isEmpty()) {
                CardBox(card) {
                    Text("还没有音源插件，点上方「导入音源包」添加", color = fg2, fontSize = 13.sp,
                        modifier = Modifier.padding(16.dp))
                }
            } else {
                plugins.forEach { f ->
                    PluginToggleRow(f, card, fg, fg2, accent) { plugins = refreshPlugins(lxDir) }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
            // 诊断按钮：真实跑一次搜索+取址，把结果弹出来（可复制发我排查）
            CardBox(card) {
                Row(Modifier.fillMaxWidth().clickable {
                    if (!diagnosing) {
                        diagnosing = true
                        // 独立协程：不受页面重组/composition 取消影响，诊断跑完再更新状态
                        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                            val r = try { com.peace.nativeapp.lx.LxManager.diagnose() } catch (e: Exception) { "诊断异常：${e.message}" }
                            diagnosing = false
                            diagResult = r
                            try {
                                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("音源诊断", r))
                            } catch (ignored: Exception) {}
                        }
                    }
                }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (diagnosing) "诊断中…" else "音源诊断（搜索+播放自测）", color = accent, fontSize = 15.sp)
                        Text("点一下自测插件是否生效，结果可复制发我", color = fg2, fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        diagResult?.let { msg ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { diagResult = null }) {
                Column(Modifier.clip(RoundedCornerShape(16.dp)).background(card).padding(20.dp)) {
                    Text("音源诊断结果", color = fg, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text(msg, color = fg, fontSize = 12.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(8.dp))
                    Text("（已复制到剪贴板）", color = fg2, fontSize = 11.sp)
                    Spacer(Modifier.height(14.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent)
                        .clickable { diagResult = null }.padding(vertical = 12.dp), Alignment.Center) {
                        Text("确定", color = Color.White, fontSize = 14.sp)
                    }
                }
            }
        }
        toast?.let { msg ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { toast = null }) {
                Column(Modifier.clip(RoundedCornerShape(16.dp)).background(card).padding(20.dp)) {
                    Text("导入结果", color = fg, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Text(msg, color = fg, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(16.dp))
                    Text("（已复制到剪贴板）", color = fg2, fontSize = 11.sp)
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(accent)
                        .clickable { toast = null }.padding(vertical = 12.dp), Alignment.Center) {
                        Text("确定", color = Color.White, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

private fun refreshPlugins(dir: File): List<File> =
    dir.takeIf { it.exists() }?.listFiles()?.filter { it.isFile && it.name.endsWith(".js", true) }?.sortedBy { it.name } ?: emptyList()

@Composable
private fun CardBox(color: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(color).padding(vertical = 4.dp), content = content)
}

/** 单个插件行：开关用自身局部状态驱动，点击必定即时刷新，同时把停用集合写入偏好供引擎读取。 */
@Composable
private fun PluginToggleRow(f: File, card: Color, fg: Color, fg2: Color, accent: Color, onDeleted: () -> Unit) {
    var enabled by remember(f.name) {
        mutableStateOf(f.name !in AppSettings.disabledLxPlugins.split(",").filter { it.isNotBlank() })
    }
    CardBox(card) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(f.name, color = if (enabled) fg else fg2, fontSize = 14.sp, maxLines = 1)
                Text("${f.length() / 1024} KB", color = fg2, fontSize = 11.sp)
            }
            SwitchBox(enabled) {
                enabled = !enabled
                val cur = AppSettings.disabledLxPlugins.split(",").filter { it.isNotBlank() }.toMutableSet()
                if (enabled) cur.remove(f.name) else cur.add(f.name)
                AppSettings.disabledLxPlugins = cur.joinToString(",")
            }
            Spacer(Modifier.width(8.dp))
            Text("✕", color = accent, fontSize = 16.sp, modifier = Modifier.clickable {
                f.delete()
                onDeleted()
            })
        }
    }
}

@Composable
private fun SwitchBox(checked: Boolean, onToggle: () -> Unit) {
    Box(Modifier.size(width = 50.dp, height = 30.dp).clip(RoundedCornerShape(15.dp))
        .background(if (checked) Color(0xFFFF3B30) else Color(0xFF787880).copy(0.4f)).clickable { onToggle() }) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(Color.White)
            .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart).padding(2.dp))
    }
}
