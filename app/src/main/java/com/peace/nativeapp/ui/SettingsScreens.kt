package com.peace.nativeapp.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.data.MeInfo
import com.peace.nativeapp.data.VersionInfo
import com.peace.nativeapp.theme.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.window.DialogProperties

/** 主页三点菜单：设置 / 账户（毛玻璃小弹窗） */
@Composable
fun MoreMenuSheet(onDismiss: () -> Unit, onSettings: () -> Unit, onAccount: () -> Unit) {
    val isDark = currentIsDark.value
    val glass = if (isDark) Color(0xFF2C2C2E).copy(0.80f) else Color(0xFFFFFFFF).copy(0.78f)
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    Box(Modifier.fillMaxSize().clickable(onClick = onDismiss)) {
        Column(
            Modifier.align(Alignment.TopEnd).padding(top = 96.dp, end = 16.dp)
                .width(112.dp).clip(RoundedCornerShape(14.dp))
                .background(glass)
                .border(0.75.dp, fg.copy(0.10f), RoundedCornerShape(14.dp))
                .padding(vertical = 6.dp)
        ) {
            MenuItem("设置", fg, onSettings)
            MenuItem("账户", fg, onAccount)
        }
    }
}

@Composable
private fun MenuItem(label: String, fg: Color, onClick: () -> Unit) {
    val tick = rememberTick()
    Row(Modifier.fillMaxWidth().clickable { tick(); onClick() }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = fg, fontSize = 15.sp)
    }
}

/** 设置页 —— 对齐网页端/SP 样式 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onAccount: () -> Unit,
    onNoticeAdmin: () -> Unit = {},
    onReleaseAdmin: () -> Unit = {},
    onCheckUpdate: () -> Unit = {},
    onClearCache: () -> Unit = {},
    onAbout: () -> Unit = {},
    onBackgroundSettings: () -> Unit = {},
    onDefaultQualityApplied: () -> Unit = {},
    onDebugConsole: () -> Unit = {},
    onLxManager: () -> Unit = {},
    onDataStorage: () -> Unit = {},
    onUserInterface: () -> Unit = {},
    onDiagLog: () -> Unit = {},
    onTenBandEq: () -> Unit = {},
    onAutoMix: () -> Unit = {},
) {
    val isDark = currentIsDark.value
    val bg = if (isDark) DarkBg else LightBg
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    // 先用缓存资料初始化，头像立即显示、不再闪；后台静默刷新到最新值
    var me by remember {
        mutableStateOf(MeInfo(
            username = AppSettings.meUsername,
            nickname = AppSettings.meNickname,
            avatar = AppSettings.meAvatar,
        ))
    }
    var version by remember { mutableStateOf(VersionInfo()) }
    val appCtx = LocalContext.current
    // 连点版本号 5 次打开调试调控台（仅 debug 包有效）
    var debugTapCount by remember { mutableIntStateOf(0) }
    var lastDebugTap by remember { mutableLongStateOf(0L) }
    // 下载目录：SAF 文件夹选择器，选中后持久化 URI + 授予访问权限
    var dirName by remember { mutableStateOf(AppSettings.downloadDirName) }
    val dirLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                appCtx.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (_: Exception) {}
            AppSettings.downloadDirUri = uri.toString()
            val name = uri.lastPathSegment?.let { seg ->
                android.net.Uri.decode(seg.substringAfterLast('/', seg))
            } ?: "自定义目录"
            AppSettings.downloadDirName = name
            dirName = name
        }
    }
    // 当前 APK 真实版本（不用服务器返回值，避免显示写死的 3.3.45）
    val appVersionName = remember {
        try { appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: "-" }
        catch (e: Exception) { "-" }
    }
    val appVersionCode = remember {
        try { appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).longVersionCode.toInt() }
        catch (e: Exception) { 0 }
    }

    LaunchedEffect(Unit) {
        val fresh = ApiClient.me()
        me = fresh
        // 刷新缓存（仅当有值，避免退出登录后把缓存清空导致头像消失；退出登录会单独清）
        if (fresh.avatar.isNotEmpty() || fresh.nickname.isNotEmpty() || fresh.username.isNotEmpty()) {
            AppSettings.meAvatar = fresh.avatar
            AppSettings.meNickname = fresh.nickname
            AppSettings.meUsername = fresh.username
        }
        version = ApiClient.version(com.peace.nativeapp.BuildConfig.APPLICATION_ID)
    }

    // 开关状态（本地持久 + 触发重组）
    var liquid by remember { mutableStateOf(AppSettings.liquidGlass) }
    var useSystemFont by remember { mutableStateOf(AppSettings.useSystemFont) }
    var qualityBadge by remember { mutableStateOf(AppSettings.qualityBadge) }
    var showQualityDetector by remember { mutableStateOf(AppSettings.showQualityDetector) }
    var mobileDl by remember { mutableStateOf(AppSettings.mobileDownload) }
    var downloadOn by remember { mutableStateOf(AppSettings.downloadEnabled) }
    var autoPlay by remember { mutableStateOf(AppSettings.autoPlay) }
    var smartEq by remember { mutableStateOf(AppSettings.smartEq) }
    var forceCloudRomaji by remember { mutableStateOf(AppSettings.forceCloudRomaji) }
    var allowMultiAudio by remember { mutableStateOf(AppSettings.allowMultiAudio) }
    var lockScreenLyric by remember { mutableStateOf(AppSettings.lockScreenLyric) }
    var haptics by remember { mutableStateOf(AppSettings.haptics) }
    var themeMode by remember { mutableStateOf(AppSettings.themeMode) }
    var homePlatform by remember { mutableStateOf(AppSettings.homePlatform) }
    var homePlatformMenu by remember { mutableStateOf(false) }
    var adminNotice by remember { mutableStateOf(false) }
    var adminRelease by remember { mutableStateOf(false) }
    var showDefaultQuality by remember { mutableStateOf(false) }
    // 二级菜单：null=主设置页；否则为分类 key（播放/歌词/通用/首页音源）
    var subPage by remember { mutableStateOf<String?>(null) }
    val subTitle = when (subPage) {
        "playback" -> "播放与音质"
        "lyric" -> "歌词"
        "general" -> "通用"
        "home" -> "首页与音源"
        else -> "设置"
    }

    val backTick = rememberTick()
    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        // 顶部返回 + 标题
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                .clickable { backTick(); if (subPage != null) subPage = null else onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(fg))
            }
            Spacer(Modifier.width(12.dp))
            Text(subTitle, color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
        if (subPage == null) {
            // ===== 主设置页：分组入口 =====
            // 账户卡
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(14.dp)).background(card)
                .clickable(onClick = onAccount).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (me.avatar.isNotEmpty()) {
                    AsyncImage(model = ApiClient.imageUrl(me.avatar), contentDescription = null,
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(Color(0xFF2A2A30)),
                        contentScale = ContentScale.Crop,
                        error = painterResource(R.mipmap.ic_launcher))
                } else {
                    Box(Modifier.size(52.dp).clip(CircleShape).background(AppleBlue), Alignment.Center) {
                        Text("P", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(me.nickname.ifEmpty { me.username.ifEmpty { "未登录" } },
                        color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("账号：${me.username}", color = fg2, fontSize = 12.sp)
                    Row(Modifier.padding(top = 6.dp)) {
                        me.platforms.forEach { (k, p) ->
                            if (p.loggedIn) PlatformBadge(k, p.vipType)
                        }
                    }
                }
                Text("›", color = fg2, fontSize = 18.sp)
            }

            SectionLabel("外观", fg2)
            GroupCard(card) {
                ValueRow("用户界面", when (themeMode) {
                    "跟随系统" -> "自动 · 跟随系统"
                    "深色" -> "深色"
                    else -> "浅色"
                }, fg, fg2) { onUserInterface() }
            }

            SectionLabel("首页与音源", fg2)
            GroupCard(card) {
                ValueRow("首页与音源", when (homePlatform) { "kugou" -> "酷狗概念版"; else -> "网易云音乐" }, fg, fg2) {
                    subPage = "home"
                }
            }

            SectionLabel("播放与音质", fg2)
            GroupCard(card) {
                ValueRow("播放与音质", "音质 · 音效 · 下载", fg, fg2) { subPage = "playback" }
            }

            SectionLabel("歌词", fg2)
            GroupCard(card) {
                ValueRow("歌词", "音源 · 锁屏歌词", fg, fg2) { subPage = "lyric" }
            }

            SectionLabel("通用", fg2)
            GroupCard(card) {
                ValueRow("通用", "振动反馈 · 数据与储存", fg, fg2) { subPage = "general" }
            }

            if (me.isRoot) {
                SectionLabel("诊断", fg2)
                GroupCard(card) {
                    ValueRow("公告管理", "发布公告、查看阅读情况", fg, fg2) { adminNotice = true }
                    ValueRow("版本发布设置", "强制更新与更新日志", fg, fg2) { adminRelease = true }
                    LxEngineSelfTestRow(fg, fg2)
                }
            }

            SectionLabel("关于", fg2)
            GroupCard(card) {
                ValueRow("关于 Peace Music", "v$appVersionName", fg, fg2, onAbout)
            }

            Text("Peace Music $appVersionName ($appVersionCode)\n© 2026 Peace Music",
                color = fg2, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                    .padding(vertical = 24.dp)
                    .clickable {
                        val now = System.currentTimeMillis()
                        debugTapCount = if (now - lastDebugTap < 1500L) debugTapCount + 1 else 1
                        lastDebugTap = now
                        if (debugTapCount >= 5) { debugTapCount = 0; onDebugConsole() }
                    },
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)

        } else {
            // ===== 分类二级页 =====
            when (subPage) {
                "playback" -> {
                    SectionLabel("音质", fg2)
                    GroupCard(card) {
                        ValueRow("默认音质",
                            "WLAN ${qualityShortName(AppSettings.defaultQualityWifi)} · 流量 ${qualityShortName(AppSettings.defaultQualityMobile)}",
                            fg, fg2) { showDefaultQuality = true }
                        ToggleRow("音质标识显示", "", qualityBadge, fg, fg2) {
                            qualityBadge = !qualityBadge; AppSettings.qualityBadge = qualityBadge
                        }
                        ToggleRow("显示音质检测器", "开=档位+实时检测；关=只显示无损波浪+音质", showQualityDetector, fg, fg2) {
                            showQualityDetector = !showQualityDetector; AppSettings.showQualityDetector = showQualityDetector
                        }
                    }
                    SectionLabel("音效与播放", fg2)
                    GroupCard(card) {
                        ValueRow("十段均衡器", "31Hz~16kHz · 软件 DSP 精调", fg, fg2) { onTenBandEq() }
                        ValueRow("智能自动混音", "BeatNet 节拍分析 · 匹配节奏切歌", fg, fg2) { onAutoMix() }
                        ToggleRow("智能音效", "按歌曲曲风自动匹配 EQ", smartEq, fg, fg2) {
                            smartEq = !smartEq; AppSettings.smartEq = smartEq
                        }
                        ToggleRow("自动播放", "打开 App 时继续上次播放", autoPlay, fg, fg2) {
                            autoPlay = !autoPlay; AppSettings.autoPlay = autoPlay
                        }
                        ToggleRow("允许与其他应用同时播放", "关=其他音乐App播放时本App暂停（推荐）", allowMultiAudio, fg, fg2) {
                            allowMultiAudio = !allowMultiAudio; AppSettings.allowMultiAudio = allowMultiAudio
                            com.peace.nativeapp.player.PlayerController.refreshAudioFocus()
                        }
                    }
                    SectionLabel("下载", fg2)
                    GroupCard(card) {
                        ToggleRow("允许按流量下载", "", mobileDl, fg, fg2) {
                            mobileDl = !mobileDl; AppSettings.mobileDownload = mobileDl
                        }
                        ValueRow("下载位置", if (dirName.isNotEmpty()) dirName else "保存到设备「下载」目录", fg, fg2) {
                            dirLauncher.launch(null)
                        }
                        if (me.username == "2936844336" || me.isRoot) {
                            ToggleRow("下载功能（管理员）", "开启后所有用户播放页显示下载入口", downloadOn, fg, fg2) {
                                downloadOn = !downloadOn; AppSettings.downloadEnabled = downloadOn
                            }
                        }
                    }
                }
                "lyric" -> {
                    SectionLabel("歌词音源", fg2)
                    GroupCard(card) {
                        ToggleRow("强制云端音源", "开=只用在线标准罗马音(推荐)，关=本地转换兜底", forceCloudRomaji, fg, fg2) {
                            forceCloudRomaji = !forceCloudRomaji; AppSettings.forceCloudRomaji = forceCloudRomaji
                            com.peace.nativeapp.data.MainViewModel.refreshLyricGlobal()
                        }
                    }
                    SectionLabel("锁屏", fg2)
                    GroupCard(card) {
                        ToggleRow("锁屏歌词", "在锁屏/通知栏显示当前歌词行", lockScreenLyric, fg, fg2) {
                            lockScreenLyric = !lockScreenLyric; AppSettings.lockScreenLyric = lockScreenLyric
                            com.peace.nativeapp.player.PlayerController.refreshLockScreenLyric(lockScreenLyric)
                        }
                    }
                }
                "general" -> {
                    SectionLabel("交互", fg2)
                    GroupCard(card) {
                        ToggleRow("点击振动反馈", "按钮与卡片点击的轻振动", haptics, fg, fg2) {
                            haptics = !haptics; AppSettings.haptics = haptics
                        }
                    }
                    SectionLabel("存储", fg2)
                    GroupCard(card) {
                        ValueRow("数据与储存", "存储用量 · 分类缓存 · 上限设置", fg, fg2, onDataStorage)
                    }
                    SectionLabel("故障排查", fg2)
                    GroupCard(card) {
                        ValueRow("通知栏按钮诊断", "排查播放/上下首点击无反应", fg, fg2, onDiagLog)
                    }
                }
                "home" -> {
                    SectionLabel("首页", fg2)
                    GroupCard(card) {
                        val menuCtx = LocalContext.current
                        Box {
                            ValueRow("首页平台", when (homePlatform) { "kugou" -> "酷狗概念版"; else -> "网易云音乐" }, fg, fg2) {
                                homePlatformMenu = true
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = homePlatformMenu,
                                onDismissRequest = { homePlatformMenu = false },
                                modifier = androidx.compose.ui.Modifier.background(card)
                            ) {
                                listOf("ncm" to "网易云音乐", "kugou" to "酷狗概念版").forEach { (key, label) ->
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(label, color = if (key == homePlatform) Color(0xFFFF3B30) else fg) },
                                        onClick = {
                                            Haptics.tick(menuCtx)
                                            homePlatform = key
                                            AppSettings.homePlatform = key
                                            homePlatformMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                    SectionLabel("音源", fg2)
                    GroupCard(card) {
                        ValueRow("音源管理", "导入落雪音源 / 部署包，本地解析搜索播放", fg, fg2) { onLxManager() }
                    }
                    SectionLabel("后台", fg2)
                    GroupCard(card) {
                        ValueRow("后台播放设置", "开启自启动 / 后台运行 / 省电无限制", fg, fg2, onBackgroundSettings)
                    }
                }
            }
        }
        }

        if (adminNotice) AdminNoticeSheet(fg, fg2, card) { adminNotice = false }
        if (adminRelease) AdminReleaseSheet(version, fg, fg2, card) { adminRelease = false }
        if (showDefaultQuality) DefaultQualitySheet(isDark, card, fg, fg2,
            onApplied = onDefaultQualityApplied,
            onClose = { showDefaultQuality = false })
    }
}

@Composable
private fun AdminNoticeSheet(fg: Color, fg2: Color, card: Color, onClose: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var notices by remember { mutableStateOf<org.json.JSONArray>(org.json.JSONArray()) }
    var msg by remember { mutableStateOf("") }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) { notices = ApiClient.notices() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable(onClick = onClose)) {
        Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(24.dp)
            .clip(RoundedCornerShape(16.dp)).background(card).padding(20.dp)
            .clickable(enabled = false) {}) {
            Text("公告管理", color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Text("现有公告 ${notices.length()} 条", color = fg2, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.TextField(value = title, onValueChange = { title = it },
                placeholder = { Text("公告标题", color = fg2) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = card, unfocusedContainerColor = card,
                    focusedTextColor = fg, unfocusedTextColor = fg, cursorColor = AppleBlue,
                    focusedIndicatorColor = AppleBlue, unfocusedIndicatorColor = fg2))
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.TextField(value = content, onValueChange = { content = it },
                placeholder = { Text("公告内容", color = fg2) }, minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = card, unfocusedContainerColor = card,
                    focusedTextColor = fg, unfocusedTextColor = fg, cursorColor = AppleBlue,
                    focusedIndicatorColor = AppleBlue, unfocusedIndicatorColor = fg2))
            if (msg.isNotEmpty()) Text(msg, color = AppleBlue, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(20.dp)).background(fg2.copy(0.2f))
                    .clickable(onClick = onClose), Alignment.Center) { Text("关闭", color = fg, fontSize = 14.sp) }
                Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(20.dp)).background(AppleBlue)
                    .clickable {
                        scope.launch {
                            val r = ApiClient.postNotice(title, content)
                            msg = if (r != null) "发布成功" else "发布失败"
                        }
                    }, Alignment.Center) { Text("发布", color = Color.White, fontSize = 14.sp) }
            }
        }
    }
}

@Composable
private fun AdminReleaseSheet(version: VersionInfo, fg: Color, fg2: Color, card: Color, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var changelog by remember { mutableStateOf(version.changelog) }
    var force by remember { mutableStateOf(version.force) }
    var uploading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pendingApk by remember { mutableStateOf<Pair<String, String>?>(null) } // (文件名, base64)
    var newVersion by remember { mutableStateOf("") }
    var newCode by remember { mutableStateOf("") }
    val apkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readBytes()
                    if (bytes.size > 300 * 1024 * 1024) {
                        status = "APK 超过 300MB，无法上传"
                    } else {
                        val name = (uri.toString().substringAfterLast('/', "peace.apk")).let {
                            android.net.Uri.decode(it).ifEmpty { "peace.apk" }
                        }.let { if (it.endsWith(".apk")) it else "$it.apk" }
                        pendingApk = name to android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                        status = "已选择 ${name}（${bytes.size / 1024 / 1024}MB），点“上传 APK”开始"
                    }
                }
            } catch (e: Exception) { status = "读取文件失败：${e.message}" }
        }
    }
    fun doSaveRelease() {
        uploading = true; status = "保存中…"
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val r = ApiClient.saveRelease(force, changelog, "")
            status = if (r.first) "版本配置已保存" else "保存失败：${r.second}"
            uploading = false
        }
    }
    fun doUploadApk() {
        val apk = pendingApk
        if (apk == null) { status = "请先选择 APK 文件"; return }
        uploading = true; status = "上传中，请稍候…"
        kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val r = ApiClient.uploadApk(apk.first, apk.second,
                newVersion.ifEmpty { version.version }, newCode.ifEmpty { version.codeNum.toString() })
            status = if (r.first) "上传成功：${r.second}" else "上传失败：${r.second}"
            uploading = false
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable(onClick = onClose)) {
        Column(Modifier.align(Alignment.Center).fillMaxWidth().padding(24.dp)
            .verticalScroll(rememberScrollState())
            .clip(RoundedCornerShape(16.dp)).background(card).padding(20.dp)
            .clickable(enabled = false) {}) {
            Text("版本发布设置", color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            Text("当前服务器版本：v${version.version}（code ${version.codeNum}）", color = fg, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            // 强制更新开关
            Row(Modifier.fillMaxWidth().clickable { force = !force }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("强制更新", color = fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = force, onCheckedChange = { force = it })
            }
            // 更新日志
            Text("更新日志", color = fg2, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
            androidx.compose.material3.TextField(value = changelog, onValueChange = { changelog = it },
                modifier = Modifier.fillMaxWidth().height(100.dp),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = appChip(), unfocusedContainerColor = appChip(),
                    focusedTextColor = fg, unfocusedTextColor = fg,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp)).background(AppleBlue)
                .clickable(enabled = !uploading) { doSaveRelease() }, Alignment.Center) {
                Text("保存版本配置", color = Color.White, fontSize = 14.sp)
            }
            Spacer(Modifier.height(18.dp))
            Text("上传 APK", color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text("选择本地 APK 上传到服务器，供用户下载安装", color = fg2, fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.TextField(value = newVersion, onValueChange = { newVersion = it },
                    placeholder = { Text("版本号 v16.0", color = fg2) }, singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = androidx.compose.material3.TextFieldDefaults.colors(
                        focusedContainerColor = appChip(), unfocusedContainerColor = appChip(),
                        focusedTextColor = fg, unfocusedTextColor = fg,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                androidx.compose.material3.TextField(value = newCode, onValueChange = { newCode = it },
                    placeholder = { Text("code", color = fg2) }, singleLine = true,
                    modifier = Modifier.width(90.dp),
                    colors = androidx.compose.material3.TextFieldDefaults.colors(
                        focusedContainerColor = appChip(), unfocusedContainerColor = appChip(),
                        focusedTextColor = fg, unfocusedTextColor = fg,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp))
                .background(appChip()).clickable { apkLauncher.launch("application/vnd.android.package-archive") },
                Alignment.Center) { Text(pendingApk?.first ?: "选择 APK 文件", color = fg, fontSize = 13.sp) }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFFF3B5C))
                .clickable(enabled = !uploading && pendingApk != null) { doUploadApk() }, Alignment.Center) {
                Text(if (uploading) "处理中…" else "上传 APK", color = Color.White, fontSize = 14.sp)
            }
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text(status, color = fg2, fontSize = 12.sp)
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp)).background(appChip())
                .clickable(onClick = onClose), Alignment.Center) { Text("关闭", color = fg, fontSize = 14.sp) }
        }
    }
}

@Composable
private fun SectionLabel(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
private fun GroupCard(card: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .clip(RoundedCornerShape(14.dp)).background(card), content = content)
}

@Composable
private fun ToggleRow(name: String, sub: String, checked: Boolean, fg: Color, fg2: Color, onClick: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Row(Modifier.fillMaxWidth().clickable { Haptics.click(ctx); onClick() }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = fg, fontSize = 15.sp)
            if (sub.isNotEmpty()) Text(sub, color = fg2, fontSize = 11.5.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Toggle(checked)
    }
}

@Composable
private fun ValueRow(name: String, value: String, fg: Color, fg2: Color, onClick: () -> Unit = {}) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Row(Modifier.fillMaxWidth().clickable { Haptics.tick(ctx); onClick() }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, color = fg, fontSize = 15.sp)
        }
        Text(value, color = fg2, fontSize = 13.sp, maxLines = 1)
        Text("›", color = fg2, fontSize = 16.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun Toggle(checked: Boolean) {
    Box(Modifier.size(width = 50.dp, height = 30.dp).clip(RoundedCornerShape(15.dp))
        .background(if (checked) Color(0xFFFF3B30) else Color(0xFF787880).copy(0.4f))) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(Color.White)
            .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
            .padding(2.dp))
    }
}

@Composable
private fun PlatformBadge(platform: String, vipType: Int) {
    val (label, color) = when (platform) {
        "ncm" -> Pair(if (vipType > 0) "网易云VIP" else "网易云", Color(0xFFE60026))
        "qq" -> Pair(if (vipType > 0) "QQ绿钻" else "QQ音乐", Color(0xFF31C27C))
        else -> Pair(platform, Color(0xFF888888))
    }
    Box(Modifier.padding(end = 6.dp).clip(RoundedCornerShape(4.dp)).background(color.copy(0.18f))
        .padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(label, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}

/** 账户页（简单展示，后续可扩展登录管理） */
@Composable
fun AccountScreen(me: MeInfo, onBack: () -> Unit) {
    val isDark = currentIsDark.value
    val bg = if (isDark) DarkBg else LightBg
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val backTick = rememberTick()
    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                .clickable { backTick(); onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(fg))
            }
            Spacer(Modifier.width(12.dp))
            Text("账户", color = fg, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (me.avatar.isNotEmpty()) {
                AsyncImage(model = ApiClient.imageUrl(me.avatar), contentDescription = null,
                    modifier = Modifier.size(88.dp).clip(CircleShape), contentScale = ContentScale.Crop,
                    error = painterResource(R.mipmap.ic_launcher))
            }
            Spacer(Modifier.height(14.dp))
            Text(me.nickname.ifEmpty { "Peace Music 账户" }, color = fg, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("账号：${me.username}", color = fg.copy(0.6f), fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/**
 * 默认音质设置弹窗：WLAN / 移动数据分别选择默认档位，全平台通用。
 * 选择后立即持久化；下次启动按当前网络自动套用对应档位。
 */
@Composable
private fun DefaultQualitySheet(
    isDark: Boolean, card: Color, fg: Color, fg2: Color,
    onApplied: () -> Unit = {}, onClose: () -> Unit,
) {
    val accent = Color(0xFFFF3B5C)
    var wifiKey by remember { mutableStateOf(AppSettings.defaultQualityWifi) }
    var mobileKey by remember { mutableStateOf(AppSettings.defaultQualityMobile) }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.45f)).clickable { onClose() },
            contentAlignment = Alignment.Center) {
            Column(
                Modifier.padding(horizontal = 36.dp).clip(RoundedCornerShape(22.dp))
                    .background(card).padding(20.dp).clickable(enabled = false) {}
            ) {
                Text("默认音质", color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("按网络环境自动选择，全平台通用", color = fg2, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    item {
                        QualitySection("WLAN 网络", "连接 Wi-Fi 时使用", wifiKey, accent, fg, fg2, card) { key ->
                            wifiKey = key; AppSettings.defaultQualityWifi = key
                        }
                        Spacer(Modifier.height(14.dp))
                        QualitySection("移动数据", "使用流量时采用，更省流量", mobileKey, accent, fg, fg2, card) { key ->
                            mobileKey = key; AppSettings.defaultQualityMobile = key
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(accent)
                    .clickable { onApplied(); onClose() }.padding(vertical = 13.dp), Alignment.Center) {
                    Text("完成", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun QualitySection(
    title: String, subtitle: String, selectedKey: String, accent: Color,
    fg: Color, fg2: Color, card: Color, onSelect: (String) -> Unit,
) {
    Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    Text(subtitle, color = fg2, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
    Column(Modifier.clip(RoundedCornerShape(14.dp)).background(fg2.copy(0.10f))) {
        QUALITY_OPTIONS.forEach { opt ->
            val selected = opt.key == selectedKey
            Row(
                Modifier.fillMaxWidth().clickable { onSelect(opt.key) }
                    .background(if (selected) accent.copy(0.14f) else Color.Transparent)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(opt.name, color = if (selected) accent else fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(opt.sub, color = fg2, fontSize = 11.sp)
                }
                if (selected) {
                    Box(Modifier.size(20.dp).clip(CircleShape).background(accent), Alignment.Center) {
                        Image(painterResource(R.drawable.ic_checkmark), null, Modifier.size(13.dp),
                            colorFilter = ColorFilter.tint(Color.White))
                    }
                }
            }
        }
    }
}

/** 管理员专用：验证内置 JS 音源引擎能否加载插件并跑通 search（结果以 Toast 显示） */
@Composable
fun LxEngineSelfTestRow(fg: Color, fg2: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    ValueRow(
        if (testing) "音源引擎自检中…" else "音源引擎自检",
        "加载内置 JS 插件并搜索测试（管理员调试）", fg, fg2
    ) {
        testing = true
        scope.launch {
            val sb = StringBuilder()
            try {
                kotlinx.coroutines.withTimeout(60000) {
                // 把 assets/lx 的插件复制到缓存目录
                val dir = java.io.File(ctx.cacheDir, "lx-selftest")
                dir.mkdirs()
                val am = ctx.assets
                val names = am.list("lx") ?: emptyArray()
                sb.append("插件数:${names.size} ")
                var engine: com.peace.nativeapp.lx.LXEngine? = null
                var loaded: com.peace.nativeapp.lx.LXEngine.Plugin? = null
                try {
                    engine = com.peace.nativeapp.lx.LXEngine(ctx, dir)
                    for (n in names) {
                        val f = java.io.File(dir, n)
                        am.open("lx/$n").use { input -> java.io.FileOutputStream(f).use { out -> input.copyTo(out) } }
                        val diag = engine.loadPluginDiagnostic(f)
                        val p = diag.first
                        if (p != null && loaded == null) loaded = p
                        sb.append("${n}:${if (p != null) "OK(${p.sources.size}源:${p.sources.joinToString(",").take(30)})" else "FAIL[${diag.second.take(50)}]"} ")
                    }
                    if (loaded == null) { sb.append("| 无插件加载成功") }
                    else {
                        // 用 kw 源搜"周杰伦"
                        val r = engine.search(loaded!!, "kw", "周杰伦", 1)
                        sb.append("| search全文=${(r?.toString() ?: "null").take(150)} ")
                    }
                } finally { engine?.close() }
                }
            } catch (e: Exception) {
                sb.append("| 异常:${e.message?.take(40)}")
            }
            testing = false
            val full = sb.toString()
            try {
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("音源自检结果", full))
                android.widget.Toast.makeText(ctx, "自检完成，结果已复制，请粘贴发我", android.widget.Toast.LENGTH_LONG).show()
            } catch (e2: Exception) {
                android.widget.Toast.makeText(ctx, full.take(200), android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
}
