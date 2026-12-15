package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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

data class Station(val id: String, val name: String, val desc: String, val cover: String = "")

/** 广播页：横滑电台卡片 + 新近内容网格 */
@Composable
fun RadioScreen(
    stations: List<Station>,
    recent: List<Song>,
    onPlayStation: (Station) -> Unit,
    onPlay: (Song) -> Unit,
    onOpenRecent: (List<Song>) -> Unit = {},
    onMore: () -> Unit = {}
) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().background(appBg()).overScrollVertical().verticalScroll(scroll)
            .statusBarsPadding().padding(bottom = 96.dp)
    ) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("广播", color = appFg(), fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            com.peace.nativeapp.ui.PageMoreButton(onClick = onMore)
        }
        // 横滑电台卡片
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(stations) { st ->
                Column(Modifier.width(140.dp).clickable { onPlayStation(st) }.spPressScale()) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF2A2A30))
                    ) {
                        if (st.cover.isNotEmpty()) {
                            AsyncImage(
                                model = ApiClient.imageUrl(st.cover), contentDescription = null,
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                                placeholder = painterResource(R.mipmap.ic_launcher),
                                error = painterResource(R.mipmap.ic_launcher)
                            )
                        } else {
                            Box(Modifier.fillMaxSize(), Alignment.Center) {
                                Text("♫", color = Color.White, fontSize = 40.sp)
                            }
                        }
                        // 电台标签叠在封面半透明黑底上，固定白字不随主题
                        Text("电台", color = Color.White, fontSize = 10.sp,
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                                .clip(RoundedCornerShape(8.dp)).background(Color(0x88000000)).padding(4.dp, 2.dp))
                        Text(st.name, color = appFg(), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(st.desc, color = appSub(), fontSize = 11.sp, maxLines = 2)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        // 按 platform+songId 去重：同一首歌点多次只显示一次（服务器入库也已去重，这里双保险）
        val recentUnique = recent.distinctBy { it.key }
        Text("新近内容 ›", color = appFg(), fontSize = 19.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                .clickable { onOpenRecent(recentUnique) })
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            recentUnique.take(12).chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { song -> Box(Modifier.weight(1f)) { GridCard(song, onPlay) } }
                }
            }
        }
    }
}
