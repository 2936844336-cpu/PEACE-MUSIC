package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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

data class ChartData(val id: String, val name: String, val desc: String, val songs: List<Song>)

/**
 * 新发现页 —— 1:1 照网页版量取：
 * 页边距 20dp；banner 宽=屏宽-40dp、圆角 12dp；榜单封面 2 列、正方形、间距 16dp。
 */
@Composable
fun DiscoverScreen(charts: List<ChartData>, onPlay: (Song) -> Unit, onOpenChart: (String, List<Song>) -> Unit,
                   onMore: () -> Unit = {}, isKugou: Boolean = false) {
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize().background(appBg()).overScrollVertical().verticalScroll(scroll)
            .statusBarsPadding().padding(bottom = 96.dp)
    ) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("新发现", color = appFg(), fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            com.peace.nativeapp.ui.PageMoreButton(onClick = onMore)
        }
        // Banner: 屏宽-40dp, 圆角12dp —— 按平台切换专属视觉与文案
        // 酷狗概念版：蓝青渐变 + 酷狗专属文案；网易云：红橙→粉紫 + "再次聆听"
        val bannerGradient = if (isKugou)
            listOf(Color(0xFF1DB7C8), Color(0xFF2E7BE6), Color(0xFF6C4FE0))
            else listOf(Color(0xFFFF3D3D), Color(0xFFFF5A7A), Color(0xFFC424C9))
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                .height(190.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Brush.horizontalGradient(bannerGradient))
                .clickable { charts.firstOrNull()?.songs?.firstOrNull()?.let(onPlay) }
                .padding(20.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Column {
                // banner 内文字统一纯白，不随深浅色模式变化（渐变底始终为深色）
                Text(if (isKugou) "酷狗概念版" else "网易云音乐", color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Text("发现好音乐", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("千万正版曲库 · 本机实时推荐，听见你的喜好。", color = Color.White, fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                Text(if (isKugou) "▶  随机播放酷狗热歌" else "▶  随机播放网易云热歌",
                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x44000000)).padding(10.dp, 6.dp))
            }
        }
        if (isKugou && charts.isEmpty()) {
            Text("酷狗概念版榜单加载中，请在设置中登录酷狗账号后重试。",
                color = appSub(), fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp))
        }
        Spacer(Modifier.height(30.dp))
        charts.forEach { chart ->
            if (chart.songs.isNotEmpty()) {
                // 分区标题 + 播放全部
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChart(chart.name, chart.songs) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(chart.name, color = appFg(), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Text("›", color = Color(0x99FFFFFF), fontSize = 20.sp)
                    Spacer(Modifier.weight(1f))
                    Text("播放全部", color = Color(0xFFFF3B5C), fontSize = 13.sp)
                }
                // 2列正方形大图封面, 间距16dp, 左右边距20dp
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    chart.songs.take(6).chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { song ->
                                Box(Modifier.weight(1f)) { GridCard(song, onPlay) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
fun GridCard(song: Song, onPlay: (Song) -> Unit) {
    Column(Modifier.clickable { onPlay(song) }.spPressScale()) {
        AsyncImage(
            model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF2A2A30)),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher),
            error = painterResource(R.mipmap.ic_launcher)
        )
        Spacer(Modifier.height(6.dp))
        Text(song.name, color = appFg(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1)
    }
}
