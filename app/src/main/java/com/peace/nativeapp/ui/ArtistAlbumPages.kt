package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.currentIsDark

/**
 * 艺人详情页（对齐网页版）：头像+名字+操作 + 歌曲排行 + 代表专辑 + 横滑专辑/单曲/歌单等分区。
 */
@Composable
fun ArtistPage(
    name: String,
    songs: List<Song>,
    onBack: () -> Unit,
    onPlay: (Song) -> Unit,
    onPlayAll: (List<Song>) -> Unit,
    onOpenAlbum: (Song) -> Unit,
    onShare: () -> Unit = {},
) {
    val fg = appFg()
    val sub = appSub()
    val cover = songs.firstOrNull()?.cover?.let { ApiClient.imageUrl(it) }
    // 按专辑分组
    val albums = remember(songs) {
        val map = linkedMapOf<String, MutableList<Song>>()
        songs.forEach { s ->
            val key = s.album.ifBlank { "单曲" }
            map.getOrPut(key) { mutableListOf() }.add(s)
        }
        map.toList()
    }
    var fav by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(appBg()).statusBarsPadding()) {
        // 顶部栏：返回 / 分享 / 更多
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.padding(start = 16.dp).size(40.dp).clip(CircleShape)
                .background(if (currentIsDark.value) Color(0xFF2A2A30) else Color.White)
                .clickable { onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(fg))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(40.dp).clip(CircleShape)
                .background(if (currentIsDark.value) Color(0xFF2A2A30) else Color.White)
                .clickable { onShare() }, Alignment.Center) {
                Image(painterResource(R.drawable.menu_share), "分享", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(fg))
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.padding(end = 16.dp).size(40.dp).clip(CircleShape), Alignment.Center) {
                Text("⋯", color = fg, fontSize = 24.sp)
            }
        }

        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 100.dp)) {
            // 头像 + 名字 + 操作
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (cover != null) {
                    AsyncImage(model = cover, contentDescription = "艺人头像",
                        modifier = Modifier.size(96.dp).clip(CircleShape).background(fg.copy(0.08f)),
                        contentScale = ContentScale.Crop,
                        placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
                } else {
                    Box(Modifier.size(96.dp).clip(CircleShape).background(fg.copy(0.1f)), Alignment.Center) {
                        Text(name.take(1), color = fg, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(name, color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                    ArtistActionIcon(R.drawable.mode_shuffle, "随机播放", fg) { if (songs.isNotEmpty()) onPlayAll(songs.shuffled()) }
                    Box(Modifier.size(56.dp).clip(CircleShape).background(Color(0xFF0A84FF))
                        .clickable { if (songs.isNotEmpty()) onPlayAll(songs) }, Alignment.Center) {
                        Image(painterResource(R.drawable.ic_apple_play), "播放", Modifier.size(28.dp),
                            colorFilter = ColorFilter.tint(Color.White))
                    }
                    ArtistActionIcon(if (fav) R.drawable.ic_star else R.drawable.ic_star_outline, "收藏", fg) { fav = !fav }
                }
            }

            // 歌曲排行（前5首）
            if (songs.isNotEmpty()) {
                SectionTitle("歌曲排行", fg) {}
                songs.take(5).forEachIndexed { i, s ->
                    RankRow(i + 1, s, fg, sub) { onPlay(s) }
                }
            }

            // 代表专辑（前2张）
            if (albums.isNotEmpty()) {
                SectionTitle("代表专辑", fg) {}
                albums.take(2).forEach { (albumName, list) ->
                    FeaturedAlbum(albumName, name, list.firstOrNull()?.cover, fg, sub) { onOpenAlbum(list.first()) }
                }
            }

            // 横滑分区
            AlbumCardRow("专辑", albums.map { it.first to (it.second.firstOrNull()?.cover ?: "") }, fg, sub, onOpenAlbum, songs)
            AlbumCardRow("单曲与 EP", albums.filter { it.second.size <= 2 }.map { it.first to (it.second.firstOrNull()?.cover ?: "") }, fg, sub, onOpenAlbum, songs)
            val live = albums.filter { Regex("现场|live|演唱会", RegexOption.IGNORE_CASE).containsMatchIn(it.first) }
                .ifEmpty { albums.drop(2) }
            AlbumCardRow("现场专辑", live.map { it.first to (it.second.firstOrNull()?.cover ?: "") }, fg, sub, onOpenAlbum, songs)
            AlbumCardRow("合辑", albums.drop(3).map { it.first to (it.second.firstOrNull()?.cover ?: "") }, fg, sub, onOpenAlbum, songs)
            Spacer(Modifier.height(40.dp))
        }
    }
}

@Composable
private fun ArtistActionIcon(icon: Int, desc: String, fg: Color, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape)
        .background(if (currentIsDark.value) Color.White.copy(0.12f) else Color.Black.copy(0.06f))
        .clickable { onClick() }, Alignment.Center) {
        Image(painterResource(icon), desc, Modifier.size(24.dp), colorFilter = ColorFilter.tint(fg))
    }
}

@Composable
private fun SectionTitle(title: String, fg: Color, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = fg, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.weight(1f))
        Text("›", color = fg.copy(0.4f), fontSize = 22.sp, modifier = Modifier.clickable { onMore() })
    }
}

@Composable
private fun RankRow(idx: Int, song: Song, fg: Color, sub: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 20.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("$idx", color = sub, fontSize = 15.sp, modifier = Modifier.width(24.dp), textAlign = TextAlign.Center)
        val c = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) }
        AsyncImage(model = c, contentDescription = null,
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(fg.copy(0.08f)),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(song.artistText, color = sub, fontSize = 12.sp, maxLines = 1)
        }
    }
}

@Composable
private fun FeaturedAlbum(name: String, artist: String, cover: String?, fg: Color, sub: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(12.dp)).background(fg.copy(0.05f))
        .clickable { onClick() }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model = cover?.let { ApiClient.imageUrl(it) }, contentDescription = null,
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(8.dp)).background(fg.copy(0.08f)),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
        Spacer(Modifier.width(12.dp))
        Column {
            Text(name, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("$artist · 专辑", color = sub, fontSize = 12.sp)
        }
    }
}

@Composable
private fun AlbumCardRow(
    title: String,
    items: List<Pair<String, String>>,
    fg: Color, sub: Color,
    onOpen: (Song) -> Unit,
    allSongs: List<Song>,
) {
    if (items.isEmpty()) return
    SectionTitle(title, fg) {}
    LazyRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items.size) { i ->
            val (albumName, cover) = items[i]
            Column(Modifier.width(110.dp).clickable {
                allSongs.firstOrNull { it.album == albumName }?.let { onOpen(it) }
            }) {
                AsyncImage(model = cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) }, contentDescription = null,
                    modifier = Modifier.size(110.dp).clip(RoundedCornerShape(8.dp)).background(fg.copy(0.08f)),
                    contentScale = ContentScale.Crop,
                    placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
                Spacer(Modifier.height(6.dp))
                Text(albumName, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(title, color = sub, fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

/**
 * 专辑详情页（对齐网页版）：封面 + 专辑名 + 艺人 + 播放/分享/下载 + 歌曲列表。
 */
@Composable
fun AlbumPage(
    albumName: String,
    artist: String,
    songs: List<Song>,
    onBack: () -> Unit,
    onPlay: (Song) -> Unit,
    onPlayAll: (List<Song>) -> Unit,
    onShare: () -> Unit = {},
    onDownload: () -> Unit = {},
) {
    val fg = appFg()
    val sub = appSub()
    // 专辑封面：遍历歌曲取首个非空 cover（首个可能无封面，但同专辑其它曲有），
    // 避免只取第一首导致封面加载不出来、一直显示占位音符。
    val cover = songs.asSequence().mapNotNull { it.cover?.takeIf { c -> c.isNotEmpty() } }
        .firstOrNull()?.let { ApiClient.imageUrl(it) }
    Column(Modifier.fillMaxSize().background(appBg()).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.padding(start = 16.dp).size(40.dp).clip(CircleShape)
                .background(if (currentIsDark.value) Color(0xFF2A2A30) else Color.White)
                .clickable { onBack() }, Alignment.Center) {
                Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(fg))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(40.dp).clip(CircleShape).clickable { onShare() }, Alignment.Center) {
                Image(painterResource(R.drawable.menu_share), "分享", Modifier.size(21.dp), colorFilter = ColorFilter.tint(fg))
            }
            Box(Modifier.padding(end = 16.dp).size(40.dp).clip(CircleShape), Alignment.Center) {
                Text("⋯", color = fg, fontSize = 24.sp)
            }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 100.dp)) {
            // 封面
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), Alignment.Center) {
                AsyncImage(model = cover, contentDescription = "专辑封面",
                    modifier = Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).background(fg.copy(0.08f)),
                    contentScale = ContentScale.Crop,
                    placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(albumName, color = fg, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, textAlign = TextAlign.Center,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                Spacer(Modifier.height(4.dp))
                Text(artist, color = sub, fontSize = 13.sp)
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape)
                        .background(if (currentIsDark.value) Color.White.copy(0.12f) else Color.Black.copy(0.06f))
                        .clickable { if (songs.isNotEmpty()) onPlayAll(songs.shuffled()) }, Alignment.Center) {
                        Image(painterResource(R.drawable.mode_shuffle), "随机", Modifier.size(22.dp), colorFilter = ColorFilter.tint(fg))
                    }
                    Box(Modifier.width(140.dp).height(44.dp).clip(RoundedCornerShape(22.dp))
                        .background(Color(0xFF0A84FF)).clickable { if (songs.isNotEmpty()) onPlayAll(songs) },
                        Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(painterResource(R.drawable.ic_apple_play), "播放", Modifier.size(18.dp),
                                colorFilter = ColorFilter.tint(Color.White))
                            Spacer(Modifier.width(6.dp))
                            Text("播放", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape)
                        .background(if (currentIsDark.value) Color.White.copy(0.12f) else Color.Black.copy(0.06f))
                        .clickable { onDownload() }, Alignment.Center) {
                        Image(painterResource(R.drawable.menu_download), "下载", Modifier.size(22.dp), colorFilter = ColorFilter.tint(fg))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // 歌曲列表
            songs.forEachIndexed { i, s ->
                Row(Modifier.fillMaxWidth().clickable { onPlay(s) }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = sub, fontSize = 14.sp, modifier = Modifier.width(24.dp), textAlign = TextAlign.Center)
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(s.artistText, color = sub, fontSize = 12.sp, maxLines = 1)
                    }
                    Text("⋯", color = sub, fontSize = 20.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}
