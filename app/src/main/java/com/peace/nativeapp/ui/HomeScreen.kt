package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub

/** 首页分区 */
data class HomeSection(val title: String, val entries: List<Song>)

/** 榜单数据 */
data class HomeChart(val name: String, val sub: String, val songs: List<Song>)

/**
 * 首页 —— 对齐 Sonify 官方首页（home_phone.jpg）：
 * 顶部三点菜单 · 私人电台(玻璃波形首卡 + 圆形封面横滑) · 小众宝藏图文卡横滑 ·
 * 为你推荐 · 最近播放 · 排行榜方卡。数据复用现有接口。
 */
@Composable
fun HomeScreen(
    songs: List<Song>,
    loading: Boolean,
    isDark: Boolean,
    recSections: List<HomeSection> = emptyList(),
    history: List<Song> = emptyList(),
    favorites: List<Song> = emptyList(),
    hotSongs: List<Song> = emptyList(),
    charts: List<HomeChart> = emptyList(),
    onPlay: (Song) -> Unit,
    onPlayList: (List<Song>, Song) -> Unit = { list, s -> onPlay(s) },
    onOpenSection: (String, List<Song>) -> Unit = { _, _ -> },
    onOpenRadio: (String, List<Song>) -> Unit = { _, _ -> },
    onMore: () -> Unit = {},
    currentKey: String = "",
    isPlaying: Boolean = false,
    loggedIn: Boolean = true
) {
    val bg = appBg()
    val text = appFg()

    val hot = if (hotSongs.isNotEmpty()) hotSongs else songs
    val fmPool = favorites.ifEmpty { hot }
    val niche = recSections.firstOrNull()?.entries ?: hot
    val daily = recSections.getOrNull(1)?.entries ?: songs.drop(5)

    LazyColumn(
        Modifier.fillMaxSize().background(bg).overScrollVertical(),
        contentPadding = PaddingValues(bottom = 116.dp)
    ) {
        // 顶栏：大标题 + 右上三点菜单
        item {
            Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text("主页", color = text, fontSize = 34.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.CenterStart))
                Box(Modifier.size(40.dp).clip(CircleShape).background(Color(0xFF2C2C2E))
                    .clickable { onMore() }.align(Alignment.CenterEnd), Alignment.Center) {
                    Text("⋮", color = text, fontSize = 22.sp)
                }
            }
        }

        if (!loggedIn) {
            item {
                Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                    Text("登录后开始体验个性推荐", color = appSub(), fontSize = 15.sp)
                }
            }
        } else {
            // ===== 私人电台：玻璃波形首卡 + 圆形封面横滑 =====
            item { SectionHead("私人电台", onOpenRadio, "私人电台", fmPool) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 首卡：私人电台玻璃波形卡
                    item { FmGlassCard(fmPool, onPlayList) }
                    // 后续：圆形电台台
                    itemsIndexed(listOf("热歌电台", "飙升电台", "新歌电台", "私人漫游")) { i, name ->
                        val pool = when (i) {
                            0 -> hot
                            1 -> charts.getOrNull(1)?.songs ?: hot.drop(2)
                            2 -> charts.getOrNull(2)?.songs ?: hot.drop(4)
                            else -> (favorites + hot).distinctBy { it.key }
                        }
                        FmRoundStation(name, pool, onPlayList)
                    }
                }
            }

            // ===== 小众宝藏佳作：图文故事大卡横滑 =====
            if (niche.isNotEmpty()) {
                item { SectionHead("小众宝藏佳作", onOpenSection, "小众宝藏佳作", niche) }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        itemsIndexed(niche.take(6)) { i, song -> StoryCard(song, i, onPlay) }
                    }
                }
            }

            // ===== 为你推荐：横滑方卡 =====
            if (daily.isNotEmpty()) {
                item { SectionHead("为你推荐", onOpenSection, "为你推荐", daily) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(daily.take(14)) { _, song -> SquareCard(song, onPlay) }
                    }
                }
            }

            // ===== 最近播放 =====
            if (history.isNotEmpty()) {
                item { SectionHead("最近播放", onOpenSection, "最近播放", history) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(history.take(14)) { _, song -> SquareCard(song, onPlay) }
                    }
                }
            }

            // ===== 排行榜：方卡横滑（封面方图 + 名称 + 歌曲数）=====
            if (charts.isNotEmpty()) {
                item { SectionHead("排行榜", onOpenSection, "排行榜", charts.flatMap { it.songs }) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(charts.take(8)) { _, chart -> RankSquare(chart, onPlayList) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHead(
    title: String,
    onOpen: ((String, List<Song>) -> Unit)? = null,
    openKey: String = "", openList: List<Song> = emptyList()
) {
    Row(Modifier.fillMaxWidth()
        .then(if (onOpen != null) Modifier.clickable { onOpen(openKey, openList) } else Modifier)
        .padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = appFg(), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (onOpen != null) Text("›", color = appSub(), fontSize = 24.sp)
    }
}

@Composable
private fun Cover(song: Song, dpSize: androidx.compose.ui.unit.Dp, radius: androidx.compose.ui.unit.Dp = 8.dp) {
    AsyncImage(
        model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
        contentDescription = null,
        modifier = Modifier.size(dpSize).clip(RoundedCornerShape(radius)).background(Color(0xFF2A2A30)),
        contentScale = ContentScale.Crop,
        placeholder = painterResource(R.mipmap.ic_launcher),
        error = painterResource(R.mipmap.ic_launcher)
    )
}

/** 私人电台首卡：玻璃质感 + 当前歌曲名 + 波形 + 播放按钮 */
@Composable
private fun FmGlassCard(pool: List<Song>, onPlayList: (List<Song>, Song) -> Unit) {
    val song = pool.firstOrNull()
    Box(
        Modifier.size(width = 168.dp, height = 168.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF3A3A48), Color(0xFF22222A))))
            .clickable { if (song != null) onPlayList(pool, song) }
    ) {
        // 内嵌封面虚化
        if (song != null) {
            AsyncImage(
                model = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, alpha = 0.35f,
                error = painterResource(R.mipmap.ic_launcher)
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0x99000000)))))
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("♡", color = Color.White, fontSize = 12.sp)
                Spacer(Modifier.width(4.dp))
                Text("私人电台", color = Color(0xDDFFFFFF), fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(song?.name ?: "私人电台", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(song?.artistText ?: "", color = Color(0xCCFFFFFF), fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            // 波形条
            Row(Modifier.height(20.dp), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                val heights = listOf(6, 12, 8, 18, 10, 14, 7, 16, 9, 13, 6, 11, 15, 8, 12, 7, 14, 9)
                heights.forEach { h -> Box(Modifier.width(2.dp).height(h.dp).clip(RoundedCornerShape(1.dp))
                    .background(Color(0xAAFFFFFF))) }
            }
        }
        Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White)
            .align(Alignment.BottomEnd).padding(8.dp), Alignment.Center) {
            Text("▶", color = Color(0xFF1A1A1A), fontSize = 18.sp)
        }
    }
}

/** 圆形电台台 */
@Composable
private fun FmRoundStation(name: String, pool: List<Song>, onPlayList: (List<Song>, Song) -> Unit) {
    Column(Modifier.width(96.dp).clickable { if (pool.isNotEmpty()) onPlayList(pool, pool.first()) },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(96.dp).clip(CircleShape).background(Color(0xFF2A2A30))) {
            AsyncImage(
                model = pool.firstOrNull()?.cover?.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                contentDescription = null, modifier = Modifier.size(96.dp).clip(CircleShape),
                contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(name, color = appFg(), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 小众宝藏图文故事卡：左竖图 + 右文字（MUSIC STORY / 歌名 / 歌手 / 推荐） */
@Composable
private fun StoryCard(song: Song, index: Int, onPlay: (Song) -> Unit) {
    Row(Modifier.width(300.dp).height(150.dp).clip(RoundedCornerShape(12.dp))
        .background(Color(0xFF1C1C1E)).clickable { onPlay(song) }) {
        // 左竖图
        AsyncImage(
            model = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
            contentDescription = null, modifier = Modifier.width(150.dp).fillMaxHeight(),
            contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
        )
        // 右文字
        Column(Modifier.weight(1f).padding(12.dp)) {
            Text("MUSIC STORY%03d".format(index + 1), color = Color(0xFFFF6B9D),
                fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(song.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(song.artistText, color = Color(0xFFB0B0B8), fontSize = 12.sp, maxLines = 1)
            Spacer(Modifier.weight(1f))
            Text("♥ 推荐", color = Color(0xFF888890), fontSize = 11.sp)
        }
    }
}

@Composable
private fun SquareCard(song: Song, onPlay: (Song) -> Unit) {
    Column(Modifier.width(132.dp).clickable { onPlay(song) }.spPressScale()) {
        Cover(song, 132.dp)
        Spacer(Modifier.height(7.dp))
        Text(song.name, color = appFg(), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(song.artistText, color = appSub(), fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun RankSquare(chart: HomeChart, onPlayList: (List<Song>, Song) -> Unit) {
    val song = chart.songs.firstOrNull()
    Column(Modifier.width(132.dp).clickable {
        if (song != null) onPlayList(chart.songs, song)
    }.spPressScale()) {
        Box {
            AsyncImage(
                model = song?.cover?.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                contentDescription = null, modifier = Modifier.size(132.dp).clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2A30)), contentScale = ContentScale.Crop,
                error = painterResource(R.mipmap.ic_launcher)
            )
            Box(Modifier.size(132.dp).clip(RoundedCornerShape(8.dp)).background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0x99000000)))))
            Text("TOP", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
        Spacer(Modifier.height(7.dp))
        Text(chart.name, color = appFg(), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text("${chart.songs.size} 首", color = appSub(), fontSize = 11.sp)
    }
}
