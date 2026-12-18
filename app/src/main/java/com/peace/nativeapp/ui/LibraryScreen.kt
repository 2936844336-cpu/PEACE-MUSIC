package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Playlist
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.DarkBg
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.appChip
import com.peace.nativeapp.theme.appCard

data class AlbumGroup(val album: String, val artist: String, val songs: List<Song>)

fun groupAlbums(songs: List<Song>): List<AlbumGroup> {
    val map = LinkedHashMap<String, AlbumGroup>()
    songs.forEach { s ->
        val key = "${s.album.ifEmpty { s.name }}|${s.artistText}"
        val g = map[key]
        if (g == null) map[key] = AlbumGroup(s.album.ifEmpty { s.name }, s.artistText, listOf(s))
        else map[key] = g.copy(songs = g.songs + s)
    }
    return map.values.toList()
}

/**
 * 资料库页 —— 对齐网页端 libPage：
 * 顶部标题 + 排序/更多圆钮；6 行分类入口；导入网易/QQ歌单 + 立即同步；
 * 我的歌单（双列，置顶/刷新/删除）；最近添加（收藏歌曲双列网格）。
 */
@Composable
fun LibraryScreen(
    favorites: List<Song>,
    history: List<Song>,
    playlists: List<Playlist> = emptyList(),
    onPlay: (Song) -> Unit,
    onOpenAlbum: (String, String, List<Song>) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit = {},
    onOpenPlaylistsAll: () -> Unit = {},
    onPinPlaylist: (Playlist) -> Unit = {},
    onDeletePlaylist: (Playlist) -> Unit = {},
    onRefreshPlaylist: (Playlist) -> Unit = {},
    onSyncPlaylists: () -> Unit = {},
    onImportPlaylist: () -> Unit = {},
    onOpenCategory: (String, List<Song>) -> Unit = { _, _ -> },
    onOpenLibPage: (String) -> Unit = {},
    sortNewestFirst: Boolean = true,
    onToggleSort: () -> Unit = {},
    syncing: Boolean = false,
    toast: String = "",
    onMore: () -> Unit = {},
    loggedIn: Boolean = true
) {
    val scroll = rememberScrollState()
    val groups = groupAlbums(favorites)
    // 置顶歌单排前，再按排序方向：最新收藏在前 / 最早收藏在前（服务器列表默认最新在前）。
    // 关键：资料库顶部只显示前 2 张卡片，若置顶歌单全是网易云的，QQ 置顶就会被挤掉看不到。
    // 因此置顶区按平台分组、每个平台各取一个（网易云/QQ 都能露出），再补齐到前列。
    val sortedPlaylists = remember(playlists, sortNewestFirst) {
        val pinned = playlists.filter { it.pinned }
        val normal = playlists.filter { !it.pinned }
        // 置顶：按平台分组，轮流取（ncm / qq / 其他），保证跨平台置顶都能显示
        val byPlatform = pinned.groupBy { it.platform }
        val order = listOf("qq", "ncm") + byPlatform.keys.filter { it != "qq" && it != "ncm" }.sorted()
        val interleaved = mutableListOf<com.peace.nativeapp.data.Playlist>()
        var idx = 0
        while (interleaved.size < pinned.size) {
            var added = false
            for (p in order) {
                val list = byPlatform[p] ?: continue
                if (idx < list.size) { interleaved.add(list[idx]); added = true }
            }
            if (!added) break
            idx++
        }
        val pinnedOrdered = interleaved
        // 置顶始终排在最前；排序方向只作用于非置顶部分
        val normalOrdered = if (sortNewestFirst) normal else normal.reversed()
        pinnedOrdered + normalOrdered
    }

    Column(
        Modifier.fillMaxSize().background(appBg()).overScrollVertical().verticalScroll(scroll)
            .statusBarsPadding().padding(bottom = 96.dp)
    ) {
        // 标题栏：右侧给全局悬浮三点按钮留出空间，筛选按钮左移避免被覆盖
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("资料库", color = appFg(), fontSize = 30.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            CircleBtn(R.drawable.lib_sort, "排序", onToggleSort)
            Spacer(Modifier.width(10.dp))
            PageMoreButton(onClick = onMore)
        }

        if (!loggedIn) {
            Text("登录后查看你的资料库", color = Color(0xFF7A7A80), fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp))
        }

        // 6 行分类入口（对齐网页：每行之间细分割线）
        Column(Modifier.padding(horizontal = 20.dp)) {
            LibRow(R.drawable.lib_playlist, "我的歌单", if (playlists.isNotEmpty()) "${playlists.size} 个" else "") { onOpenLibPage("playlists") }
            LibRow(R.drawable.lib_artist, "艺人", "") { onOpenLibPage("artists") }
            LibRow(R.drawable.lib_album, "专辑", if (groups.isNotEmpty()) "${groups.size} 张" else "") { onOpenLibPage("albums") }
            LibRow(R.drawable.lib_song, "歌曲", if (favorites.isNotEmpty()) "${favorites.size} 首" else "") { onOpenCategory("歌曲", favorites) }
            LibRow(R.drawable.lib_rec, "专属推荐", "") { onOpenLibPage("recs") }
            LibRow(R.drawable.lib_local, "本地音乐", "") { onOpenLibPage("local") }
            // 导入网易/QQ歌单 + 立即同步
            Row(Modifier.fillMaxWidth().height(52.dp).clickable { onImportPlaylist() }, verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.lib_import), null, Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(Color(0xFFFF3B5C)))
                Spacer(Modifier.width(14.dp))
                Text("导入网易/QQ/酷狗歌单", color = appFg(), fontSize = 14.sp, modifier = Modifier.weight(1f))
                Box(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFFF3B5C)).clickable(enabled = !syncing) { onSyncPlaylists() }
                    .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.lib_sync), null, Modifier.size(15.dp),
                            colorFilter = ColorFilter.tint(Color.White))
                        Spacer(Modifier.width(4.dp))
                        Text(if (syncing) "同步中…" else "立即同步", color = appFg(),
                            fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 我的歌单
        if (sortedPlaylists.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("我的歌单", color = appFg(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).clickable { onOpenLibPage("playlists") })
                Text("全部 ${sortedPlaylists.size} ›", color = appSub(), fontSize = 12.sp,
                    modifier = Modifier.clickable { onOpenLibPage("allplaylists") })
            }
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                sortedPlaylists.take(2).chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { pl -> Box(Modifier.weight(1f)) { PlaylistCard(pl,
                            onOpen = { onOpenPlaylist(pl) },
                            onPin = { onPinPlaylist(pl) },
                            onRefresh = { onRefreshPlaylist(pl) },
                            onDelete = { onDeletePlaylist(pl) }) } }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 最近添加（收藏歌曲，2 列网格）
        Text("最近添加", color = appFg(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        if (favorites.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(180.dp), Alignment.Center) {
                Text("收藏歌曲后显示在这里", color = Color(0xFF7A7A80), fontSize = 14.sp)
            }
        } else {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                groups.take(60).chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { g -> Box(Modifier.weight(1f)) {
                            Column(Modifier.clickable { onOpenAlbum(g.album, g.artist, g.songs) }.spPressScale()) {
                                AsyncImage(
                                    model = g.songs.firstOrNull()?.cover?.let { ApiClient.imageUrl(it) },
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF2A2A30)),
                                    contentScale = ContentScale.Crop,
                                    placeholder = painterResource(R.mipmap.ic_launcher),
                                    error = painterResource(R.mipmap.ic_launcher))
                                Spacer(Modifier.height(5.dp))
                                Text(g.album, color = appFg(), fontSize = 13.sp, maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                                Text(g.artist, color = appSub(), fontSize = 11.sp, maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                            }
                        } }
                        // 单数时补一个等宽空格，避免最后一张被 weight(1f) 撑满整行
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // 同步结果由系统 Toast 弹出（见 MainActivity），此处不再内联占位
    }
}

@Composable
private fun CircleBtn(res: Int, desc: String, onClick: () -> Unit) {
    val isDark = com.peace.nativeapp.theme.currentIsDark.value
    Box(Modifier.size(38.dp).clip(CircleShape)
        .background(if (isDark) Color(0xFF1C1C1E) else Color(0xFFEDEDF0))
        .clickable(onClick = onClick), Alignment.Center) {
        Image(painterResource(res), desc, Modifier.size(20.dp),
            colorFilter = ColorFilter.tint(if (isDark) Color.White.copy(0.9f) else Color(0xFF1A1A1A)))
    }
}

@Composable
private fun LibRow(icon: Int, label: String, count: String, onClick: () -> Unit) {
    val isDark = com.peace.nativeapp.theme.currentIsDark.value
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(icon), null, Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(if (isDark) Color.White.copy(0.92f) else Color(0xFF1A1A1A)))
            Spacer(Modifier.width(14.dp))
            Text(label, color = appFg(), fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (count.isNotEmpty()) Text(count, color = appSub(), fontSize = 13.sp)
        }
        // 网页端分类行之间的细分割线
        Box(Modifier.fillMaxWidth().height(0.5.dp)
            .background(if (isDark) Color.White.copy(0.09f) else Color.Black.copy(0.08f)))
    }
}

@Composable
private fun PlaylistCard(pl: Playlist, onOpen: () -> Unit, onPin: () -> Unit, onRefresh: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF2A2A30))) {
            AsyncImage(
                model = pl.cover.let { if (it.isNotEmpty()) ApiClient.imageUrl(it) else null },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                placeholder = painterResource(R.mipmap.ic_launcher),
                error = painterResource(R.mipmap.ic_launcher))
            // 顶部三个工具圆钮：置顶 / 刷新 / 删除
            Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ToolDot(if (pl.pinned) R.drawable.pl_pin else R.drawable.pl_pin, pl.pinned, onPin)
                ToolDot(R.drawable.lib_sync, false, onRefresh)
                ToolDot(R.drawable.pl_delete, false, onDelete)
            }
            // 平台角标
            Box(Modifier.align(Alignment.BottomStart).padding(6.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(if (pl.platform == "qq") Color(0xFF12B7F5) else Color(0xFFE60026))
                .padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text(pl.platformName, color = appFg(), fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            if (pl.pinned) {
                Box(Modifier.align(Alignment.BottomEnd).padding(6.dp)
                    .clip(RoundedCornerShape(4.dp)).background(Color.Black.copy(0.5f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)) {
                    Text("置顶", color = appFg(), fontSize = 9.sp)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(pl.name, color = appFg(), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        Text("${pl.trackNum} 首" + if (pl.creator.isNotEmpty()) " · ${pl.creator}" else "",
            color = appSub(), fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun ToolDot(res: Int, active: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(26.dp).clip(CircleShape).background(Color.Black.copy(0.45f))
        .clickable(onClick = onClick), Alignment.Center) {
        Image(painterResource(res), null, Modifier.size(15.dp),
            colorFilter = ColorFilter.tint(if (active) Color(0xFFFFD34D) else Color.White))
    }
}
