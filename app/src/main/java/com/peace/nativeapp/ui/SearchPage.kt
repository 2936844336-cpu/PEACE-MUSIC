package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 搜索平台：对齐网页「选择音乐平台」弹窗，含咪咕，共 8 个 */
data class SearchPlatform(val key: String, val name: String, val color: Color, val badge: String, val iconRes: Int)
val SEARCH_PLATFORMS = listOf(
    SearchPlatform("ncm", "网易云音乐", Color(0xFFE60026), "网", R.drawable.ic_plat_ncm),
    SearchPlatform("qq", "QQ音乐", Color(0xFF31C27C), "Q", R.drawable.ic_plat_qq),
    SearchPlatform("kugou", "酷狗音乐", Color(0xFF1E9FFF), "狗", R.drawable.ic_plat_kugou),
    SearchPlatform("kuwo", "酷我音乐", Color(0xFFFF6A00), "酷", R.drawable.ic_plat_kuwo),
    SearchPlatform("qishui", "汽水音乐", Color(0xFF00C2B8), "汽", R.drawable.ic_plat_qishui),
    SearchPlatform("bodian", "波点音乐", Color(0xFFFF3B6B), "波", R.drawable.ic_plat_bodian),
    SearchPlatform("migu", "咪咕音乐", Color(0xFFE60012), "咪", R.drawable.ic_plat_migu),
    SearchPlatform("joox", "JOOX", Color(0xFFFF9500), "J", R.drawable.ic_plat_joox),
)

/** 最近搜索歌曲存取（对齐网页 pm_search_songs_v2，最多 20 条） */
private fun loadRecentSongs(): List<Song> = runCatching {
    val arr = JSONArray(AppSettings.recentSearchSongs)
    (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        Song(platform = o.optString("platform", "qq"), songId = o.optString("songId", ""),
            name = o.optString("name", ""), cover = o.optString("cover", ""),
            album = o.optString("album", ""),
            artists = runCatching { val a = o.getJSONArray("artists"); (0 until a.length()).map { a.getString(it) } }.getOrDefault(emptyList()))
    }
}.getOrDefault(emptyList())
private fun saveRecentSong(song: Song) {
    val cur = loadRecentSongs().filterNot { it.songId == song.songId && it.platform == song.platform }.toMutableList()
    cur.add(0, song)
    val arr = JSONArray()
    cur.take(20).forEach { s ->
        arr.put(JSONObject().apply {
            put("platform", s.platform); put("songId", s.songId); put("name", s.name)
            put("cover", s.cover); put("album", s.album)
            put("artists", JSONArray(s.artists))
        })
    }
    AppSettings.recentSearchSongs = arr.toString()
}
private fun clearRecentSongs() { AppSettings.recentSearchSongs = "[]" }

/**
 * 搜索二级页 —— 1:1 对齐网页 enhance.js renderRecent / renderResults：
 * 返回 + 搜索框（回车搜索）+ 平台tab/你的资料库 + [搜索建议3行 + 艺人卡 + 歌曲列表] + 最近搜索(本地歌曲历史)
 * 每首歌右侧三点 → 复用播放页 PlayerMoreMenu；歌手名/艺人卡 → 艺人页。
 */
@Composable
fun SearchPage(
    currentKey: String,
    onBack: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onOpenArtist: (String, String) -> Unit,
) {
    val text = appFg(); val sub = appSub(); val card = appCard()
    var query by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf(AppSettings.searchPlatform) }
    var lastPlatform by remember { mutableStateOf(AppSettings.searchPlatform) }
    var tabLibrary by remember { mutableStateOf(false) }
    var showPlatMenu by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<Song>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var recent by remember { mutableStateOf(loadRecentSongs()) }
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var menuVisible by remember { mutableStateOf(false) }
    var dlSong by remember { mutableStateOf<Song?>(null) }
    val shareCtx = androidx.compose.ui.platform.LocalContext.current
    var showRecentMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val platName = SEARCH_PLATFORMS.firstOrNull { it.key == platform }?.name ?: "网易云音乐"

    fun doSearch(q: String) {
        val kw = q.trim()
        if (kw.isEmpty()) return
        query = kw
        loading = true; searched = true
        scope.launch(Dispatchers.Main) {
            // 导入本地音源并开启后：搜索也走插件（插件酷狗优先取原唱、过滤翻唱）
            val local = if (platform != "library" && com.peace.nativeapp.data.AppSettings.localSourceEnabled) {
                runCatching { com.peace.nativeapp.lx.LxManager.search(kw) }.getOrDefault(emptyList())
            } else emptyList()
            val list = if (local.isNotEmpty()) local else runCatching {
                if (platform == "library") ApiClient.librarySearch(kw) else ApiClient.search(kw, platform, 30)
            }.getOrDefault(emptyList())
            results = list
            loading = false
        }
    }

    Box(Modifier.fillMaxSize().background(appBg())) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // 顶栏：返回 + 搜索框
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(card).clickable { Haptics.tick(); onBack() }, Alignment.Center) {
                    Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(18.dp),
                        colorFilter = ColorFilter.tint(text))
                }
                Spacer(Modifier.width(8.dp))
                val isDark = com.peace.nativeapp.theme.currentIsDark.value
                val strokeCol = if (isDark) Color.White.copy(0.28f) else Color(0xFFC8C8CE)
                val fillCol = if (isDark) Color(0xFF2A2A30) else Color(0xFFF2F2F7)
                val iconCol = if (isDark) Color.White.copy(0.5f) else Color(0xFFAEABB4)
                // 用独立 Box + 居中的提示 Text，避开 Material TextField placeholder 在此字体下的纵向裁切
                Box(
                    Modifier.weight(1f).height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(fillCol)
                        .border(1.dp, strokeCol, RoundedCornerShape(12.dp))
                ) {
                    TextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text("") },
                        leadingIcon = { Image(painterResource(R.drawable.ic_dock_search), "搜索",
                            Modifier.size(18.dp), colorFilter = ColorFilter.tint(iconCol)) },
                        modifier = Modifier.fillMaxSize(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedTextColor = text, unfocusedTextColor = text,
                            cursorColor = AppleBlue, focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )
                    if (query.isEmpty()) {
                        Text(
                            "艺人、歌曲、歌词以及更多内容",
                            color = iconCol, fontSize = 14.sp, maxLines = 1,
                            modifier = Modifier.align(Alignment.CenterStart).padding(start = 46.dp)
                        )
                    }
                }
            }
            // 两个 tab
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(44.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().clickable {
                    // 只在从资料库切回来时恢复上次平台；当前已是平台页时保持用户当前选择的平台，
                    // 否则一点下拉菜单就被重置回 lastPlatform（bug：选了酷狗再点菜单跳回旧平台）
                    tabLibrary = false
                    if (platform == "library") platform = lastPlatform
                    showPlatMenu = true
                    if (query.isNotBlank()) doSearch(query)
                },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(platName, color = if (!tabLibrary) AppleBlue else sub, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Image(painterResource(R.drawable.ic_chevron_down), "展开平台",
                            Modifier.size(15.dp).padding(start = 2.dp), colorFilter = ColorFilter.tint(if (!tabLibrary) AppleBlue else sub))
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (!tabLibrary) AppleBlue else Color.Transparent))
                }
                Column(Modifier.weight(1f).fillMaxHeight().clickable {
                    if (!tabLibrary) lastPlatform = platform
                    tabLibrary = true; platform = "library"; showPlatMenu = false
                    if (query.isNotBlank()) doSearch(query)
                },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Text("你的资料库", color = if (tabLibrary) AppleBlue else sub, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Box(Modifier.fillMaxWidth().height(2.dp).background(if (tabLibrary) AppleBlue else Color.Transparent))
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(sub.copy(0.15f)))

            // 内容区：全屏铺到屏幕底部（含 dock 后面），dock 半透明悬浮其上；
            // 不在容器上加底部 padding（否则内容被挤上去、留白越来越大），
            // 改为在列表末尾加一个留白项，保证最后一条结果能滚到 dock 之上。
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    searched -> {
                        when {
                            loading -> Text("搜索中…", color = sub, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
                            results.isEmpty() -> Text(if (platform == "library") "资料库里没有找到相关歌曲（收藏/歌单/历史）" else "没有找到相关结果",
                                color = sub, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
                            else -> {
                                LazyColumn(Modifier.fillMaxSize()) {
                                    if (platform != "library") {
                                        itemsIndexed(listOf(query, "$query 歌曲", "$query 演唱会")) { _, t ->
                                            SuggestRow(t, onSearch = { doSearch(it) })
                                        }
                                        val artist = results.firstOrNull()?.artists?.firstOrNull() ?: ""
                                        if (artist.isNotEmpty()) {
                                            item { ArtistCard(artist, results.firstOrNull()?.cover ?: "") { onOpenArtist(artist, results.firstOrNull()?.platform ?: "qq") } }
                                        }
                                    }
                                    itemsIndexed(results) { _, s ->
                                        SongRow(s, s.key == currentKey,
                                            onPlay = { saveRecentSong(s); onPlay(s, results); recent = loadRecentSongs() },
                                            onArtist = { onOpenArtist(s.artistText.split(" / ").first(), s.platform) },
                                            onMore = { menuSong = s; menuVisible = true })
                                    }
                                    // 最后一条结果之后的留白：让最后一条能滚到 dock 之上（对齐首页列表效果）
                                    item { Spacer(Modifier.fillMaxWidth().height(110.dp)) }
                                }
                            }
                        }
                    }
                    else -> {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            Row(Modifier.fillMaxWidth().padding(20.dp, 16.dp, 20.dp, 8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("最近搜索", color = text, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f))
                                Box(Modifier.size(30.dp).clip(CircleShape).clickable { showRecentMenu = true }, Alignment.Center) {
                                    Text("⋮", color = sub, fontSize = 20.sp)
                                }
                            }
                            if (recent.isEmpty()) {
                                Text("暂无搜索记录", color = sub, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
                            } else {
                                recent.forEach { s ->
                                    SongRow(s, s.key == currentKey,
                                        onPlay = { onPlay(s, recent) },
                                        onArtist = { onOpenArtist(s.artistText.split(" / ").first(), s.platform) },
                                        onMore = { menuSong = s; menuVisible = true })
                                }
                            }
                            // 底部留白：确保滚到最后一项时不被 dock+迷你播放器遮挡
                            Spacer(Modifier.fillMaxWidth().height(110.dp))
                        }
                    }
                }

                // 平台选择弹窗（窄条限高可下翻）
                if (showPlatMenu) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.4f)).clickable { showPlatMenu = false }) {
                        Column(Modifier.padding(start = 16.dp, top = 8.dp).width(220.dp).heightIn(max = 330.dp)
                            .clip(RoundedCornerShape(14.dp)).background(card).padding(6.dp)
                            .clickable(enabled = false) {}) {
                            Text("选择音乐平台", color = sub, fontSize = 12.sp, modifier = Modifier.padding(10.dp, 6.dp))
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                SEARCH_PLATFORMS.forEach { p ->
                                    Row(Modifier.fillMaxWidth().clickable {
                                        platform = p.key; lastPlatform = p.key
                                        AppSettings.searchPlatform = p.key; showPlatMenu = false
                                        if (query.isNotBlank()) doSearch(query)
                                    }.padding(8.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        PlatformIcon(p.key, p.color, Modifier.size(26.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(p.name, color = text, fontSize = 14.sp, maxLines = 1)
                                        if (p.key == platform) { Spacer(Modifier.width(6.dp)); Text("✓", color = AppleBlue, fontSize = 16.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // 最近搜索三点菜单：清除全部
    if (showRecentMenu) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showRecentMenu = false },
            title = { Text("最近搜索", color = text) },
            text = { Text("清除全部搜索记录？", color = sub) },
            confirmButton = { TextButtonCompat("清除") { clearRecentSongs(); recent = emptyList(); showRecentMenu = false } },
            dismissButton = { TextButtonCompat("取消") { showRecentMenu = false } }
        )
    }

    // 歌曲三点菜单：复用播放页 PlayerMoreMenu
    menuSong?.let { song ->
        PlayerMoreMenu(
            currentLevel = "lossless", lyricSize = AppSettings.lyricSize,
            speed = AppSettings.playbackSpeed, sleepMinutes = 0, eqPreset = AppSettings.eqPresetState.value,
            onQuality = {}, onLyricSize = {}, onSpeed = {}, onSleep = {}, onSleepAfterSong = {}, onEq = {},
            onArtist = { menuVisible = false; onOpenArtist(song.artistText.split(" / ").first(), song.platform) },
            onAlbum = { menuVisible = false }, onAddPlaylist = { menuVisible = false },
            onShare = {
                val s = song
                kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    val url = com.peace.nativeapp.data.ApiClient.shareUrl(s)
                    val text = "正在听 ${s.name} - ${s.artistText} · Peace Music" + (if (!url.isNullOrEmpty()) "\n$url" else "")
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, text)
                    }
                    runCatching { shareCtx.startActivity(android.content.Intent.createChooser(send, "分享歌曲")) }
                }
                menuVisible = false
            },
            onDownload = { menuVisible = false; dlSong = song }, onDismiss = { menuVisible = false },
            visible = menuVisible, onExited = { menuSong = null },
        )
    }
    dlSong?.let { com.peace.nativeapp.ui.DownloadSheet(song = it, onDismiss = { dlSong = null }) }
}

@Composable private fun TextButtonCompat(label: String, onClick: () -> Unit) {
    Text(label, color = AppleBlue, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onClick() }.padding(8.dp))
}

@Composable
private fun SuggestRow(text: String, onSearch: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onSearch(text) }.padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_dock_search), "搜索", Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(appSub()))
        Spacer(Modifier.width(14.dp))
        Text(text, color = appFg(), fontSize = 15.sp)
    }
    DividerCompat()
}

@Composable
private fun ArtistCard(name: String, cover: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(16.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(appCard()), Alignment.Center) {
            if (cover.isNotEmpty()) AsyncImage(model = ApiClient.imageUrl(cover), contentDescription = null,
                Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Spacer(Modifier.width(12.dp))
        Column { Text(name, color = appFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium); Text("艺人", color = appSub(), fontSize = 12.sp) }
    }
    DividerCompat()
}

@Composable
private fun SongRow(song: Song, playing: Boolean, onPlay: () -> Unit, onArtist: () -> Unit, onMore: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().clickable { onPlay() }.padding(12.dp, 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(appCard()), Alignment.Center) {
                if (song.cover.isNotEmpty()) AsyncImage(model = ApiClient.imageUrl(song.cover), contentDescription = null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                if (playing) PlayingBadge(true, Modifier.align(Alignment.BottomEnd).padding(2.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(song.name, color = appFg(), fontSize = 15.sp, maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(song.artistText.split(" / ").first(), color = appSub(), fontSize = 12.sp, maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500)
                            .clickable { onArtist() })
                    Text(" · " + song.album, color = appSub(), fontSize = 12.sp, maxLines = 1,
                        modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                }
            }
            Box(Modifier.size(32.dp).clickable { Haptics.tick(); onMore() }, Alignment.Center) {
                Text("⋮", color = appSub(), fontSize = 18.sp)
            }
        }
        DividerCompat()
    }
}

@Composable private fun DividerCompat() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(appSub().copy(0.12f)))
}

/** 音乐平台 Logo：直接用网页同源的矢量图标（品牌色圆底 + 白色特征图形）。 */
@Composable
internal fun PlatformIcon(platformKey: String, color: Color, modifier: Modifier = Modifier) {
    val iconRes = SEARCH_PLATFORMS.firstOrNull { it.key == platformKey }?.iconRes ?: R.drawable.ic_plat_ncm
    Box(modifier.clip(CircleShape).background(color), Alignment.Center) {
        Image(painterResource(iconRes), platformKey, Modifier.fillMaxSize(0.62f))
    }
}
