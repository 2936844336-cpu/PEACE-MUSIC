package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.draw.alpha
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
import kotlinx.coroutines.launch
import com.kyant.backdrop.backdrops.layerBackdrop
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Platforms
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.AppleBlue
import com.peace.nativeapp.theme.DarkBg
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.appChip
import com.peace.nativeapp.theme.appCard
import com.peace.nativeapp.theme.DarkSurface

/** 类别卡片：名称 + 网页端同款彩色图片 */
data class Genre(val name: String, val imageRes: Int)

/** 网页端 search-genres 的 52 个类别（图片为之前从网页抠出的原图） */
val GENRES = listOf(
    Genre("2026年度音乐回忆", R.drawable.g_00_annual2026),
    Genre("C-Pop", R.drawable.g_01_cpop),
    Genre("国际流行", R.drawable.g_02_intl),
    Genre("国语流行", R.drawable.g_03_mandarin),
    Genre("K-Pop", R.drawable.g_04_kpop),
    Genre("粤语流行", R.drawable.g_05_cantopop),
    Genre("嘻哈说唱", R.drawable.g_06_hiphop),
    Genre("R&B", R.drawable.g_08_rnb),
    Genre("睡觉", R.drawable.g_09_sleep),
    Genre("曝光之星", R.drawable.g_10_spotlight),
    Genre("工作时间", R.drawable.g_11_workout),
    Genre("古典音乐", R.drawable.g_12_classical),
    Genre("减压", R.drawable.g_13_relax),
    Genre("空间音频", R.drawable.g_14_spatial),
    Genre("热门", R.drawable.g_15_popular),
    Genre("健身", R.drawable.g_16_fitness),
    Genre("DJ混音精选", R.drawable.g_17_dj),
    Genre("电子", R.drawable.g_18_electronic),
    Genre("另类音乐", R.drawable.g_19_alternative),
    Genre("J-Pop", R.drawable.g_20_jpop),
    Genre("日本动漫音乐", R.drawable.g_21_anime),
    Genre("亲子", R.drawable.g_22_kids),
    Genre("爵士乐", R.drawable.g_23_jazz),
    Genre("影视原声", R.drawable.g_24_soundtrack),
    Genre("排行榜", R.drawable.g_25_charts),
    Genre("怀旧", R.drawable.g_26_nostalgia),
    Genre("假期", R.drawable.g_27_holiday),
    Genre("运动", R.drawable.g_28_sports),
    Genre("乡村音乐", R.drawable.g_29_country),
    Genre("摇滚", R.drawable.g_30_rock),
    Genre("愉快", R.drawable.g_31_happy),
    Genre("通勤", R.drawable.g_32_commute),
    Genre("户外", R.drawable.g_33_outdoor),
    Genre("周末时光", R.drawable.g_34_weekend),
    Genre("舞曲", R.drawable.g_35_dance),
    Genre("励志", R.drawable.g_36_motivational),
    Genre("不插电", R.drawable.g_37_unplugged),
    Genre("就餐与下厨", R.drawable.g_38_dining),
    Genre("创作与制作", R.drawable.g_39_create),
    Genre("派对", R.drawable.g_40_party),
    Genre("家庭", R.drawable.g_41_family),
    Genre("独立音乐", R.drawable.g_42_indie),
    Genre("蓝调", R.drawable.g_43_blues),
    Genre("年代之声", R.drawable.g_44_erassound),
    Genre("2010年代", R.drawable.g_45_2010s),
    Genre("2000年代", R.drawable.g_46_2000s),
    Genre("90年代", R.drawable.g_47_90s),
    Genre("80年代", R.drawable.g_48_80s),
    Genre("70年代", R.drawable.g_49_70s),
    Genre("音乐视频", R.drawable.g_50_musicvideo),
    Genre("打游戏", R.drawable.g_51_gaming),
    Genre("拉丁音乐", R.drawable.g_52_latin)
)

/** 搜索页：网页端同款 —— 胶囊搜索框 + 平台选择 + 类别概览（2列彩色图片卡片） */
@Composable
fun SearchScreen(
    results: List<Song>,
    loading: Boolean,
    isDark: Boolean,
    onSearch: (String, String) -> Unit,
    onPlay: (Song) -> Unit,
    onMore: () -> Unit = {},
    onOpenSearch: () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf(Platforms.NETEASE) }
    var showPlatformMenu by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    val bg = appBg()
    val text = appFg()
    val sub = appSub()
    // 搜索结果（二级页）行三点：与播放页/首页同一套玻璃菜单
    var menuSong by remember { mutableStateOf<Song?>(null) }
    var menuVisible by remember { mutableStateOf(false) }
    var menuAnchor by remember { mutableStateOf(androidx.compose.ui.unit.IntRect.Zero) }
    val shareCtx = androidx.compose.ui.platform.LocalContext.current
    val searchBackdrop = com.kyant.backdrop.backdrops.rememberLayerBackdrop()

    // 背景铺满全屏（含状态栏后面），仅内容用 contentPadding 给 dock 留白；状态栏 padding 加在内容项上
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    LazyColumn(
        Modifier.fillMaxSize().background(bg).overScrollVertical()
            .layerBackdrop(searchBackdrop),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 160.dp)
    ) {
        item {
            // 与资料库/主页标题位置统一：状态栏 padding 加在标题项上，背景仍铺满全屏
            Row(Modifier.statusBarsPadding().fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("搜索", color = text, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                com.peace.nativeapp.ui.PageMoreButton(onClick = onMore)
            }
        }
        item {
            // 搜索框：网页同款长方形圆角 + 描边（浅色灰/深色白）+ 浅灰填充 + 放大镜 + 大字号
            val isDark = com.peace.nativeapp.theme.currentIsDark.value
            val strokeCol = if (isDark) Color.White.copy(0.28f) else Color(0xFFC8C8CE)
            val fillCol = if (isDark) Color(0xFF2A2A30) else Color(0xFFF2F2F7)
            val iconCol = if (isDark) Color.White.copy(0.5f) else Color(0xFFAEABB4)
            Box(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(52.dp)
                    .clip(RoundedCornerShape(12.dp)).background(fillCol)
                    .border(1.dp, strokeCol, RoundedCornerShape(12.dp))
                    .clickable { onOpenSearch() }
                    .padding(horizontal = 14.dp),
                Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.Image(
                        painterResource(R.drawable.ic_dock_search), "搜索", Modifier.size(20.dp),
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(iconCol))
                    Spacer(Modifier.width(10.dp))
                    Text("艺人、歌曲、歌词以及更多内容", color = iconCol, fontSize = 16.sp)
                }
            }
        }
        item { Spacer(Modifier.height(14.dp)) }
        if (loading) {
            item { Box(Modifier.fillMaxWidth().height(200.dp), Alignment.Center) { Text("搜索中…", color = sub) } }
        } else if (searched) {
            if (results.isEmpty()) {
                item { Box(Modifier.fillMaxWidth().height(200.dp), Alignment.Center) { Text("没有找到相关结果", color = sub) } }
            } else {
                items(results) { song ->
                    SearchSongRow(song, onPlay, menuOpen = menuSong?.key == song.key,
                        onMenu = { s, bounds ->
                            menuSong = s; menuAnchor = bounds; menuVisible = true
                        })
                }
            }
        } else {
            item {
                Text("类别概览", color = text, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(20.dp, 18.dp, 20.dp, 12.dp))
            }
            item {
                // 网页端 2 列彩色图片卡片
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    GENRES.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEach { genre ->
                                GenreCard(genre) {
                                    query = genre.name; searched = true; onSearch(genre.name, platform)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // 统一玻璃三点菜单（页内覆盖，实时采样搜索页内容）
    if (menuSong != null) {
        val s = menuSong!!
        PlayerMoreMenu(
            currentLevel = "lossless", lyricSize = com.peace.nativeapp.data.AppSettings.lyricSize,
            speed = com.peace.nativeapp.data.AppSettings.playbackSpeed, sleepMinutes = 0,
            eqPreset = com.peace.nativeapp.data.AppSettings.eqPresetState.value,
            onQuality = {}, onLyricSize = {}, onSpeed = {}, onSleep = {}, onSleepAfterSong = {}, onEq = {},
            onArtist = { menuVisible = false; com.peace.nativeapp.ui.NavBridge.openArtist(s.artistText.split(" / ").first(), s.platform) },
            onAlbum = { menuVisible = false; com.peace.nativeapp.ui.NavBridge.openAlbum(s) },
            onAddPlaylist = {
                menuVisible = false
                com.peace.nativeapp.data.FavBridge.toggle(s)
                android.widget.Toast.makeText(shareCtx, "已切换资料库收藏", android.widget.Toast.LENGTH_SHORT).show()
            },
            onShare = {
                kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    val url = com.peace.nativeapp.data.ApiClient.shareUrl(s)
                    val shareText = "正在听 ${s.name} - ${s.artistText} · Peace Music" + (if (!url.isNullOrEmpty()) "\n$url" else "")
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                    }
                    runCatching { shareCtx.startActivity(android.content.Intent.createChooser(send, "分享歌曲")) }
                }
                menuVisible = false
            },
            onDownload = { menuVisible = false },
            onDismiss = { menuVisible = false },
            visible = menuVisible,
            onExited = { menuSong = null },
            anchorBounds = menuAnchor.takeIf { it != androidx.compose.ui.unit.IntRect.Zero },
            backdrop = searchBackdrop,
            triggerTint = appSub(),
        )
    }
    } // Box end
}

@Composable
private fun RowScope.GenreCard(genre: Genre, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).aspectRatio(556f / 316f).clip(RoundedCornerShape(12.dp))
            .background(DarkSurface).clickable(onClick = onClick).spPressScale()
    ) {
        // 图片本身已带类别文字，不再叠加文字/蒙层，避免重影糊化
        Image(
            painter = painterResource(genre.imageRes), contentDescription = genre.name,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
    }
}

@Composable
private fun SearchSongRow(
    song: Song,
    onPlay: (Song) -> Unit,
    menuOpen: Boolean = false,
    onMenu: (Song, androidx.compose.ui.unit.IntRect) -> Unit = { _, _ -> },
) {
    var btnBounds by remember { mutableStateOf(androidx.compose.ui.unit.IntRect.Zero) }
    Row(Modifier.fillMaxWidth().clickable { onPlay(song) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(
            model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
            contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A30)),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher),
            error = painterResource(R.mipmap.ic_launcher)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = appFg(), fontSize = 14.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Text(song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        }
        Image(
            painterResource(R.drawable.ic_more_dots_vert), "更多",
            Modifier.size(28.dp).alpha(if (menuOpen) 0f else 1f)
                .onGloballyPositioned { coordinates ->
                    val position = coordinates.positionInWindow()
                    btnBounds = androidx.compose.ui.unit.IntRect(
                        position.x.toInt(), position.y.toInt(),
                        (position.x + coordinates.size.width).toInt(),
                        (position.y + coordinates.size.height).toInt(),
                    )
                }
                .clickable { onMenu(song, btnBounds) },
            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(appSub()),
        )
    }
}

private fun platformColor(p: String) = when (p) {
    Platforms.NETEASE -> Color(0xFFE60026)
    Platforms.QQ -> Color(0xFF31C27C)
    Platforms.KUGOU -> Color(0xFF1E9FFF)
    Platforms.KUWO -> Color(0xFFFF6A00)
    else -> Color(0xFF888888)
}
