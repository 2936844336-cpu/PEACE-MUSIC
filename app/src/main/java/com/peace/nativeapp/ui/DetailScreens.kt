package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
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
import com.peace.nativeapp.theme.appCard
import com.peace.nativeapp.theme.appChip
import com.peace.nativeapp.theme.DarkSurface
import com.peace.nativeapp.theme.currentIsDark

/**
 * 统二级页 —— 半屏覆盖（底部留黑给 dock/mini），样式对齐网页端：
 * 左箭头返回 + 居中标题 + 搜索框(放大镜) + 2 列专辑大图网格。
 * 主页/新发现/广播/资料库各板块共用此页。
 */
@Composable
fun ListPageScreen(
    title: String,
    subtitle: String,
    songs: List<Song>,
    onBack: () -> Unit,
    onPlay: (Song) -> Unit,
    albumMode: Boolean = false,
    currentKey: String = "",
    isPlaying: Boolean = false
) {
    Column(
        Modifier.fillMaxSize().background(appBg())
            .statusBarsPadding()
    ) {
        val isDark = currentIsDark.value
        val tick = rememberTick()
        var searchQuery by remember { mutableStateOf("") }
        val filteredSongs = remember(searchQuery, songs) {
            if (searchQuery.isBlank()) songs
            else songs.filter {
                it.name.contains(searchQuery, true) || it.artistText.contains(searchQuery, true) ||
                    it.album.contains(searchQuery, true)
            }
        }
        // 顶部：左箭头返回 + 居中标题
        Box(
            Modifier.fillMaxWidth().height(52.dp)
        ) {
            Box(
                Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
                    .size(40.dp).clip(CircleShape)
                    .background(if (isDark) Color(0xFF2A2A30) else Color.White)
                    .clickable { tick(); onBack() },
                Alignment.Center
            ) {
                Image(
                    painterResource(R.drawable.ic_back_web), "返回",
                    Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(if (isDark) Color.White else Color(0xFF1A1A1A))
                )
            }
            Text(
                title, color = appFg(), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center)
                    .padding(horizontal = 64.dp)
                    .basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500)
            )
        }

        // 搜索框：可真实输入，回车/输入即过滤列表；光标为竖线提示正在输入。
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
                .height(46.dp).clip(RoundedCornerShape(23.dp))
                .background(if (isDark) Color(0xFF2A2A2E) else Color.White)
                .border(1.dp, if (isDark) Color.White.copy(0.08f) else Color(0xFFD8D8DE), RoundedCornerShape(23.dp)),
            Alignment.CenterStart
        ) {
            Image(
                painterResource(R.drawable.ic_dock_search), "搜索",
                Modifier.padding(start = 16.dp).size(20.dp),
                colorFilter = ColorFilter.tint(if (isDark) Color(0xFF9A9AA0) else Color(0xFF8A8A90))
            )
            BasicTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                singleLine = true,
                cursorBrush = SolidColor(androidx.compose.material3.MaterialTheme.colorScheme.primary),
                textStyle = TextStyle(color = appFg(), fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth().padding(start = 46.dp, end = 16.dp),
                decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth(), Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text("搜索歌单内歌曲、歌手", color = if (isDark) Color(0xFF9A9AA0) else Color(0xFF8A8A90), fontSize = 14.sp)
                        }
                        inner()
                    }
                }
            )
        }

        // 2 列专辑大图网格
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 120.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)
        ) {
            itemsIndexed(songs) { _, song ->
                DetailAlbumCard(song, onPlay, albumMode, currentKey, isPlaying)
            }
        }
    }
}

@Composable
private fun DetailAlbumCard(song: Song, onPlay: (Song) -> Unit, albumMode: Boolean = false,
                            currentKey: String = "", isPlaying: Boolean = false) {
    val click = rememberHaptic()
    Column(Modifier.clickable { click(); onPlay(song) }.spPressScale()) {
        Box {
        AsyncImage(
            model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A30)),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher),
            error = painterResource(R.mipmap.ic_launcher)
        )
        com.peace.nativeapp.ui.PlayingBadge(
            visible = isPlaying && song.key == currentKey,
            modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
        )
        }
        Spacer(Modifier.height(7.dp))
        Text(if (albumMode && song.album.isNotEmpty()) song.album else song.name,
            color = appFg(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        Text(song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
    }
}
