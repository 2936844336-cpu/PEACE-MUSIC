package com.peace.nativeapp.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cormor.overscroll.core.overScrollVertical
import kotlinx.coroutines.launch
import com.peace.nativeapp.R
import com.peace.nativeapp.data.*
import com.peace.nativeapp.theme.*

/** 二级页通用顶部：返回 + 标题 + 副标题 */
@Composable
private fun DetailTopBar(title: String, subtitle: String = "", onBack: () -> Unit) {
    val isDark = currentIsDark.value
    val tick = rememberTick()
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape)
            .background(if (isDark) Color(0xFF2A2A30) else Color.White)
            .clickable { tick(); onBack() }, Alignment.Center) {
            Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(if (isDark) Color.White else Color(0xFF1A1A1A)))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = appFg(), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            if (subtitle.isNotEmpty()) Text(subtitle, color = appSub(), fontSize = 12.sp)
        }
    }
}

/** 二级页通用搜索框 */
@Composable
private fun DetailSearchBox(hint: String, query: String, onQuery: (String) -> Unit) {
    val isDark = currentIsDark.value
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        .height(44.dp).clip(RoundedCornerShape(22.dp))
        .background(if (isDark) Color(0xFF2A2A2E) else Color.White)
        .border(1.dp, if (isDark) Color.White.copy(0.08f) else Color(0xFFD8D8DE), RoundedCornerShape(22.dp)),
        Alignment.CenterStart) {
        Image(painterResource(R.drawable.ic_dock_search), "搜索",
            Modifier.padding(start = 14.dp).size(18.dp),
            colorFilter = ColorFilter.tint(if (isDark) Color(0xFF9A9AA0) else Color(0xFF8A8A90)))
        androidx.compose.foundation.text.BasicTextField(
            value = query, onValueChange = onQuery,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = appFg(), fontSize = 14.sp, fontFamily = com.peace.nativeapp.theme.appFontFamilyNow()),
            modifier = Modifier.fillMaxSize().padding(start = 40.dp, end = 12.dp)
                .wrapContentHeight(Alignment.CenterVertically),
            decorationBox = { inner ->
                androidx.compose.foundation.layout.Box(Modifier.fillMaxHeight(), Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(hint, color = if (isDark) Color(0xFF9A9AA0) else Color(0xFF8A8A90), fontSize = 14.sp)
                    }
                    inner()
                }
            }
        )
    }
}

/** ===== 我的歌单二级页（图一）：置顶大卡片 + 歌单列表 ===== */
@Composable
fun MyPlaylistsScreen(
    playlists: List<Playlist>,
    onBack: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPin: (Playlist) -> Unit,
    onRefresh: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit,
    onSync: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val sorted = remember(playlists) { playlists.sortedByDescending { it.pinned } }
    val shown = remember(sorted, query) {
        if (query.isBlank()) sorted else sorted.filter {
            it.name.contains(query, true) || it.creator.contains(query, true)
        }
    }
    val pinned = shown.filter { it.pinned }

    Column(Modifier.fillMaxSize().background(appBg()).overScrollVertical().verticalScroll(rememberScrollState())) {
        DetailTopBar("我的歌单", onBack = onBack)
        DetailSearchBox("在播放列表中搜索", query) { query = it }

        if (pinned.isNotEmpty()) {
            Text("置顶歌单", color = appSub(), fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pinned.take(2).forEach { pl ->
                    Box(Modifier.weight(1f)) {
                        PlaylistBigCard(pl, onOpenPlaylist, onPin, onRefresh, onDelete)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        shown.forEach { pl ->
            PlaylistListRow(pl, onOpenPlaylist)
        }
        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun PlaylistBigCard(pl: Playlist, onOpen: (Playlist) -> Unit, onPin: (Playlist) -> Unit,
                            onRefresh: (Playlist) -> Unit, onDelete: (Playlist) -> Unit) {
    val click = rememberHaptic()
    Column(Modifier.clickable { click(); onOpen(pl) }) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(appChip())) {
            AsyncImage(model = pl.cover.takeIf { it.isNotEmpty() }, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                placeholder = painterResource(R.drawable.lib_playlist), error = painterResource(R.drawable.lib_playlist))
            if (pl.pinned) {
                Box(Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFFF3B5C)).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Text("置顶", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.align(Alignment.TopEnd).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                BigTool(R.drawable.pl_pin, pl.pinned) { onPin(pl) }
                BigTool(R.drawable.lib_sync, false) { onRefresh(pl) }
                BigTool(R.drawable.pl_delete, false) { onDelete(pl) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(pl.name, color = appFg(), fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        Text("${pl.trackNum} 首${if (pl.creator.isNotEmpty()) " · ${pl.creator}" else ""}", color = appSub(), fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun BigTool(icon: Int, active: Boolean, onClick: () -> Unit) {
    val click = rememberHaptic()
    Box(Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(0.42f))
        .clickable { click(); onClick() }, Alignment.Center) {
        Image(painterResource(icon), null, Modifier.size(16.dp),
            colorFilter = ColorFilter.tint(if (active) Color(0xFFFFD60A) else Color.White))
    }
}

@Composable
private fun PlaylistListRow(pl: Playlist, onOpen: (Playlist) -> Unit) {
    val click = rememberHaptic()
    Row(Modifier.fillMaxWidth().clickable { click(); onOpen(pl) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)).background(appChip())) {
            AsyncImage(model = pl.cover.takeIf { it.isNotEmpty() }, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                error = painterResource(R.drawable.lib_playlist))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(pl.name + if (pl.pinned) " ★" else "", color = appFg(), fontSize = 14.sp, maxLines = 1)
            Text("${pl.trackNum} 首${if (pl.creator.isNotEmpty()) " · ${pl.creator}" else ""}", color = appSub(), fontSize = 12.sp, maxLines = 1)
        }
        Text("›", color = appSub(), fontSize = 20.sp)
    }
}

/** ===== 艺人二级页（图二）：圆形头像列表 ===== */
@Composable
fun ArtistsScreen(
    artists: List<Pair<String, Int>>,
    avatarMap: Map<String, String>,
    onBack: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onAvatar: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val shown = remember(artists, query) { if (query.isBlank()) artists else artists.filter { it.first.contains(query, true) } }
    Column(Modifier.fillMaxSize().background(appBg()).overScrollVertical().verticalScroll(rememberScrollState())) {
        DetailTopBar("艺人", "${artists.size} 位艺人", onBack)
        DetailSearchBox("在艺人中搜索", query) { query = it }
        shown.forEachIndexed { i, (name, count) ->
            if (i < 80 && !avatarMap.containsKey(name)) LaunchedEffect(name) { onAvatar(name) }
            ArtistRow(name, count, avatarMap[name].orEmpty(), onOpenArtist)
        }
        Spacer(Modifier.height(96.dp))
    }
}

@Composable
private fun ArtistRow(name: String, count: Int, avatar: String, onOpen: (String) -> Unit) {
    val click = rememberHaptic()
    Row(Modifier.fillMaxWidth().clickable { click(); onOpen(name) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(appChip())) {
            AsyncImage(model = avatar.takeIf { it.isNotEmpty() }, contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                error = painterResource(R.drawable.lib_artist))
        }
        Spacer(Modifier.width(14.dp))
        Text(name, color = appFg(), fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1)
        if (count > 0) Text("${count} 首", color = appSub(), fontSize = 12.sp)
    }
}

/** ===== 全部歌单二级页（图四）：2列卡片 + 平台筛选 + 立即同步 ===== */
@Composable
fun AllPlaylistsScreen(
    playlists: List<Playlist>,
    onBack: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onPin: (Playlist) -> Unit,
    onRefresh: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit,
    onSync: () -> Unit,
    syncing: Boolean
) {
    var filter by remember { mutableStateOf("all") }
    val platforms = listOf("all" to "全部", "ncm" to "网易云音乐", "qq" to "QQ音乐", "kugou" to "酷狗音乐", "kuwo" to "酷我音乐")
    // 置顶歌单始终排最前（与"我的歌单"页一致）：筛选后把 pinned 的提到前面，
    // 保证打开全部歌单页就能看到置顶的前两个歌单，而不是被随机歌单挤到后面。
    val shown = remember(playlists, filter) {
        val filtered = if (filter == "all") playlists else playlists.filter { it.platform == filter }
        filtered.sortedByDescending { it.pinned }
    }
    Column(Modifier.fillMaxSize().background(appBg())) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val tick = rememberTick()
            Box(Modifier.size(40.dp).clip(CircleShape).background(if (currentIsDark.value) Color(0xFF2A2A30) else Color.White)
                .clickable { tick(); onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(if (currentIsDark.value) Color.White else Color(0xFF1A1A1A)))
            }
            Spacer(Modifier.width(12.dp))
            Text("我的歌单", color = appFg(), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("${playlists.size} 个歌单", color = appSub(), fontSize = 12.sp)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFFFF3B5C))
                .clickable { onSync() }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(if (syncing) "同步中…" else "立即同步", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        // 平台筛选胶囊
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            platforms.take(4).forEach { (key, label) ->
                Box(Modifier.clip(RoundedCornerShape(18.dp))
                    .background(if (filter == key) AppleBlue else appChip())
                    .clickable { filter = key }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Text(label, color = if (filter == key) Color.White else appFg(), fontSize = 13.sp)
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize().overScrollVertical(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            items(shown.chunked(2)) { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { pl -> Box(Modifier.weight(1f)) { PlaylistBigCard(pl, onOpenPlaylist, onPin, onRefresh, onDelete) } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/** ===== 本地音乐二级页：扫描 + 文件夹 + 联网补封面歌词 ===== */
@Composable
fun LocalMusicScreen(onBack: () -> Unit, onPlayLocal: (List<LocalTrack>, Int) -> Unit = { _, _ -> }) {
    val ctx = LocalContext.current
    var tracks by remember { mutableStateOf(listOf<LocalTrack>()) }
    var scanned by remember { mutableStateOf(false) }
    var enriching by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(LocalMusicEngine.getFolders(ctx)) }
    var query by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    // vivo 原子岛本地曲库：扫描/补全后的曲目表同步给媒体库会话。
    LaunchedEffect(tracks) {
        com.peace.nativeapp.player.VivoIslandBridge.updateLocalTracks(tracks)
    }
    // 按歌名/歌手/专辑模糊过滤
    val shown = remember(tracks, query) {
        val q = query.trim()
        if (q.isEmpty()) tracks else tracks.filter {
            it.title.contains(q, true) || it.artist.contains(q, true) || it.album.contains(q, true)
        }
    }

    // 运行时权限：Android 13+ READ_MEDIA_AUDIO，以下 READ_EXTERNAL_STORAGE
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scope.launch { tracks = LocalMusicEngine.scan(ctx); scanned = true }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            // 持久化 URI 权限（对齐 AuraPlayer），重启后仍能读该文件夹
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val path = uri.toString()
            LocalMusicEngine.addFolder(ctx, path)
            folders = LocalMusicEngine.getFolders(ctx)
        }
    }

    LaunchedEffect(Unit) {
        val perm = if (android.os.Build.VERSION.SDK_INT >= 33)
            android.Manifest.permission.READ_MEDIA_AUDIO
        else android.Manifest.permission.READ_EXTERNAL_STORAGE
        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, perm) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            tracks = LocalMusicEngine.scan(ctx); scanned = true
        } else {
            permLauncher.launch(perm)
        }
    }

    Column(Modifier.fillMaxSize().background(appBg())) {
        DetailTopBar("本地音乐", "${tracks.size} 首", onBack)
        // 搜索框：按歌名/歌手/专辑过滤本地曲目
        DetailSearchBox("搜索本地音乐（歌名 / 歌手 / 专辑）", query) { query = it }
        // 操作按钮
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionChip("重新扫描") {
                scope.launch { tracks = LocalMusicEngine.scan(ctx); scanned = true }
            }
            ActionChip("添加文件夹") { pickFolder.launch(null) }
            ActionChip("联网补全") {
                scope.launch {
                    enriching = true
                    tracks = tracks.map { LocalMusicEngine.enrich(it) }
                    enriching = false
                }
            }
            if (folders.isNotEmpty()) ActionChip("清除文件夹") {
                LocalMusicEngine.clearFolders(ctx); folders = emptySet()
                scope.launch { tracks = LocalMusicEngine.scan(ctx) }
            }
        }
        if (enriching) {
            Text("正在联网补全封面与歌词…", color = appSub(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        if (folders.isNotEmpty()) {
            Text("自定义文件夹：${folders.size} 个", color = appSub(), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        LazyColumn(Modifier.fillMaxSize().overScrollVertical(), contentPadding = PaddingValues(bottom = 96.dp)) {
            itemsIndexed(shown) { idx, t ->
                Row(Modifier.fillMaxWidth().clickable { onPlayLocal(tracks, tracks.indexOf(t)) }
                        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(50.dp).clip(RoundedCornerShape(8.dp)).background(appChip())) {
                        // 优先用本地缓存封面（离线可用），否则用网络 URL
                        AsyncImage(model = t.coverPath.takeIf { it.isNotEmpty() }
                            ?: t.coverUrl.takeIf { it.isNotEmpty() }?.let { com.peace.nativeapp.data.ApiClient.imageUrl(it) },
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                            error = painterResource(R.drawable.lib_song))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, color = appFg(), fontSize = 14.sp, maxLines = 1)
                        Text("${t.artist}${if (t.album.isNotEmpty()) " · ${t.album}" else ""}", color = appSub(), fontSize = 12.sp, maxLines = 1)
                    }
                    if (t.lyric.isNotEmpty()) Text("词", color = AppleBlue, fontSize = 11.sp)
                }
            }
        }
        // 未选择文件夹时引导（本地音乐只扫描所选文件夹，不扫全盘）
        if (folders.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(24.dp))
                Text("🎵", fontSize = 40.sp)
                Spacer(Modifier.height(10.dp))
                Text("选择音乐文件夹", color = appFg(), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("仅扫描你选择的文件夹中的歌曲，不读取全盘。", color = appSub(), fontSize = 12.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                Box(Modifier.clip(RoundedCornerShape(20.dp)).background(Color(0xFFFF3B5C))
                    .clickable { pickFolder.launch(null) }.padding(horizontal = 22.dp, vertical = 10.dp)) {
                    Text("添加文件夹", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
        } else if (scanned && tracks.isEmpty()) {
            Text("所选文件夹里没有找到歌曲", color = appSub(), fontSize = 13.sp,
                modifier = Modifier.padding(16.dp))
        }
        if (query.isNotEmpty() && shown.isEmpty()) {
            Text("没有匹配的本地歌曲", color = appSub(), fontSize = 13.sp,
                modifier = Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    val tick = rememberTick()
    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(appChip())
        .clickable { tick(); onClick() }.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(label, color = appFg(), fontSize = 12.sp)
    }
}

/**
 * 导入歌单弹窗（对齐网页 importSheet）：网易云/QQ 平台切换 + 链接/ID 输入 + 导入按钮，
 * 直接请求服务器 api/playlists，导入后返回歌单曲目。
 */
@Composable
fun ImportPlaylistSheet(
    onDismiss: () -> Unit,
    onImported: (String, List<com.peace.nativeapp.data.Song>) -> Unit
) {
    val isDark = currentIsDark.value
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var platform by remember { mutableStateOf("ncm") }
    var input by remember { mutableStateOf("") }
    var importing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }

    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f))
        .clickable { onDismiss() }, Alignment.BottomCenter) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
            .background(if (isDark) Color(0xFF1C1C1E) else Color.White)
            .clickable(enabled = false) {}
            .statusBarsPadding().padding(20.dp)
            .navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("导入歌单", color = appFg(), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Box(Modifier.size(32.dp).clip(CircleShape).background(appChip())
                    .clickable { onDismiss() }, Alignment.Center) {
                    Text("✕", color = appSub(), fontSize = 16.sp)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ncm" to "网易云", "qq" to "QQ音乐", "kugou" to "酷狗").forEach { (key, label) ->
                    Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (platform == key) Color(0xFFFF3B5C) else appChip())
                        .clickable { platform = key }, Alignment.Center) {
                        Text(label, color = if (platform == key) Color.White else appFg(),
                            fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(when (platform) {
                "qq" -> "粘贴 QQ 音乐歌单链接或歌单 ID"
                "kugou" -> "粘贴酷狗分享链接（m.kugou.com/songlist/gcid=...）或明文编号"
                else -> "粘贴歌单链接、分享文案或歌单 ID"
            }, color = appSub(), fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
            val hint = when (platform) {
                "qq" -> "https://y.qq.com/n/ryqq/playlist/123456789 或歌单 ID"
                "kugou" -> "https://m.kugou.com/songlist/gcid=_xxxx 或 collection_3_xxx_2_0"
                else -> "https://music.163.com/playlist?id=123456789"
            }
            BasicTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(12.dp))
                    .background(appChip()).padding(14.dp),
                textStyle = androidx.compose.ui.text.TextStyle(color = appFg(), fontSize = 14.sp,
                    fontFamily = com.peace.nativeapp.theme.appFontFamilyNow()),
                decorationBox = { inner ->
                    if (input.isEmpty()) Text(hint, color = appSub().copy(0.7f), fontSize = 13.sp)
                    inner()
                }
            )
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(status, color = Color(0xFFFF3B5C), fontSize = 13.sp)
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp))
                .background(Color(0xFFFF3B5C)).clickable(enabled = !importing) {
                    if (input.isBlank()) { status = "请先粘贴歌单链接或 ID"; return@clickable }
                    importing = true; status = ""
                    scope.launch {
                        // 酷狗：本机 so 解析链接 → gcid → 拿真实曲目，不依赖服务器
                        if (platform == "kugou") {
                            val imported = runCatching {
                                com.peace.nativeapp.data.KugouHomeRepository.importFromKugouLink(input.trim())
                            }.getOrNull()
                            if (imported != null && imported.songs.isNotEmpty()) {
                                com.peace.nativeapp.ui.Haptics.heavy()
                                // 写入本机酷狗板块（持久化 + 真实歌单名），再打开详情
                                com.peace.nativeapp.data.KugouLocalPlaylists.addImportedPlaylist(
                                    imported.name, imported.songs)
                                onImported(imported.name, imported.songs)
                            } else {
                                status = "导入失败，请检查酷狗歌单链接是否正确"
                            }
                            importing = false
                            return@launch
                        }
                        val r = com.peace.nativeapp.data.ApiClient.importPlaylistV2(input.trim(), platform)
                        val code = r?.optInt("code") ?: -1
                        if (code == 0) {
                            val pl = r?.optJSONObject("playlist")
                            val name = pl?.optString("name") ?: "已导入歌单"
                            val creator = pl?.optString("creator") ?: if (platform == "qq") "QQ音乐" else "网易云"
                            val arr = pl?.optJSONArray("tracks")
                            val songs = mutableListOf<com.peace.nativeapp.data.Song>()
                            if (arr != null) for (i in 0 until arr.length()) {
                                songs += com.peace.nativeapp.data.ApiClient.parseSongObject(arr.optJSONObject(i))
                            }
                            com.peace.nativeapp.ui.Haptics.heavy()
                            onImported("$name · $creator", songs)
                        } else {
                            status = r?.optString("msg") ?: "导入失败，请检查链接"
                        }
                        importing = false
                    }
                }, Alignment.Center) {
                Text(if (importing) "导入中…" else "导入歌单", color = Color.White,
                    fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            Text("最多导入前 500 首；歌曲仍需在线解析播放。",
                color = appSub(), fontSize = 12.sp)
        }
    }
}
