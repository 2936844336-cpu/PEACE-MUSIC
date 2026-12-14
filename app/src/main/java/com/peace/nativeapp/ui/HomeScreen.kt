package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.DarkBg
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.appChip
import com.peace.nativeapp.theme.appCard

/** 首页分区 */
data class HomeSection(val title: String, val entries: List<Song>)

/**
 * 首页 —— 1:1 照网页版量取：
 * 页边距 20dp；分区标题 20sp；横滑卡片封面 131dp 正方形、间距 16dp、圆角 6dp；
 * 封面左上半透明标签（分区名）；下方歌名 14sp + 歌手 12sp。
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
    onPlay: (Song) -> Unit,
    onOpenSection: (String, List<Song>) -> Unit = { _, _ -> },
    onMore: () -> Unit = {},
    currentKey: String = "",
    isPlaying: Boolean = false,
    loggedIn: Boolean = true
) {
    val bg = appBg()
    val text = appFg()
    val sub = appSub()

    val baseSections = if (recSections.isNotEmpty()) recSections else buildDefaultSections(songs)
    // 追加本地三板块（截图的顺序：跟在服务器分区后）
    val sections = baseSections.toMutableList().apply {
        if (history.isNotEmpty()) add(HomeSection("最近播放", history))
        if (favorites.isNotEmpty()) add(HomeSection("我的收藏", favorites))
        if (hotSongs.isNotEmpty()) add(HomeSection("热歌精选", hotSongs))
    }

    LazyColumn(
        Modifier.fillMaxSize().background(bg).overScrollVertical(),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding()
                    .padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("主页", color = text, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                com.peace.nativeapp.ui.PageMoreButton(onClick = onMore)
            }
        }
        if (!loggedIn) {
            // 未登录：对齐网页 —— 只显示"为你推荐"标题 + 登录提示，无歌曲卡片
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
                    Text("为你推荐", color = text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            }
            item {
                Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                    Text("登录后开始体验个性推荐", color = sub, fontSize = 15.sp)
                }
            }
        } else if (loading && songs.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().height(200.dp), Alignment.Center) {
                    Text("加载中...", color = sub)
                }
            }
        } else {
            sections.forEach { section ->
                if (section.entries.isNotEmpty()) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenSection(section.title, section.entries) }
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(section.title, color = text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(6.dp))
                            Text("›", color = sub, fontSize = 20.sp)
                        }
                    }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            itemsIndexed(section.entries) { idx, song ->
                                HomeCard(song, section.title, onPlay, currentKey, isPlaying)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeCard(song: Song, sectionTitle: String, onPlay: (Song) -> Unit,
                     currentKey: String = "", isPlaying: Boolean = false) {
    Column(Modifier.width(131.dp).clickable { onPlay(song) }.spPressScale()) {
        Box {
            AsyncImage(
                model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
                contentDescription = null,
                modifier = Modifier.size(131.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF2A2A30)),
                contentScale = ContentScale.Crop,
                placeholder = painterResource(R.mipmap.ic_launcher),
                error = painterResource(R.mipmap.ic_launcher)
            )
            // 左上分区标签
            Text(sectionTitle, color = Color.White, fontSize = 10.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(4.dp, 2.dp))
            // 正在播放：右下角跳动条图标（对齐网页 .eq-over）
            com.peace.nativeapp.ui.PlayingBadge(
                visible = isPlaying && song.key == currentKey,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(song.name, color = appFg(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1)
    }
}

private fun buildDefaultSections(songs: List<Song>): List<HomeSection> {
    if (songs.isEmpty()) return emptyList()
    return listOf(
        HomeSection("为你推荐", songs.take(12)),
        HomeSection("时下流行", songs.drop(5).take(12)),
        HomeSection("单曲循环", songs.drop(10).take(12)),
        HomeSection("更多推荐", songs.drop(3).take(12)),
        HomeSection("热歌精选", songs.take(20))
    )
}
