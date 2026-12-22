package com.peace.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.KugouHomeRepository
import com.peace.nativeapp.data.NeteaseProfileRepository
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 私人电台二级页（对齐 SP 图三）：
 * 大标题「私人电台」+ 副标题「随心聆听」+ 「播放 / 随机播放」两按钮 + 分隔线 + 歌曲列表。
 * 酷狗：本机 so /personal/fm；网易云：Kasumi 同款本地 /api/v1/radio/get。两平台共用此页。
 */
@Composable
fun PersonalFmPage(
    initialSongs: List<Song>,
    isKugou: Boolean,
    onBack: () -> Unit,
    onPlayList: (List<Song>, Song) -> Unit,
    onPlay: (Song) -> Unit = {},
    onAddNext: (Song) -> Unit = {},
    onFav: (Song) -> Unit = {},
    onArtist: (Song) -> Unit = {},
    onShare: (Song) -> Unit = {},
    currentKey: String = "",
    onUpdateFm: (List<Song>) -> Unit = {}
) {
    // 单一真相源：列表以共享状态 initialSongs（= ViewModel.fmSongs）为准，
    // 累加/换一批后通过 onUpdateFm 写回并落盘，退出重进保留、首页卡片实时跟随。
    val songs = initialSongs
    var loading by remember { mutableStateOf(false) }
    // 三点菜单（复用首页 SongMoreMenu，图二同款）
    var songMenu by remember { mutableStateOf<SongMenuState?>(null) }
    val fg = appFg()
    val sub = appSub()
    val isDark = com.peace.nativeapp.theme.currentIsDark.value

    if (songMenu != null) {
        val st = songMenu!!
        SongMoreMenu(
            state = st,
            onPlay = { songMenu = null; onPlay(st.song) },
            onAddNext = { songMenu = null; onAddNext(st.song) },
            onFav = { songMenu = null; onFav(st.song) },
            onArtist = { songMenu = null; onArtist(st.song) },
            onShare = { songMenu = null; onShare(st.song) },
            onDismiss = { songMenu = null }
        )
    }

    LaunchedEffect(Unit) {
        // 入口列表偏少时后台累加到几十首，对齐 SP 电台长度；写回共享状态并落盘。
        // 用 Unit 而非 initialSongs 作 key：避免每次列表更新都重复触发累加。
        if (songs.size < 20 && !loading) {
            loading = true
            val more = withContext(Dispatchers.IO) {
                if (isKugou) KugouHomeRepository.personalFmFeed()
                else NeteaseProfileRepository.loadRadioSongs()
            }
            if (more.isNotEmpty()) onUpdateFm(more)
            loading = false
        }
    }

    fun shufflePlay() {
        // 随机播放：把当前电台池整体洗牌，从随机一首开始播放整池（不重新拉接口、不累加）
        if (songs.isEmpty()) return
        val shuffled = songs.shuffled()
        onPlayList(shuffled, shuffled.first())
    }

    Column(Modifier.fillMaxSize().background(appBg())) {
        // 顶部返回（与其它二级页统一：ic_back_web 左箭头图标）
        Box(Modifier.fillMaxWidth().statusBarsPadding().height(52.dp)) {
            Box(
                Modifier.align(Alignment.CenterStart).padding(start = 16.dp)
                    .size(40.dp).clip(CircleShape)
                    .background(if (isDark) Color(0xFF2A2A30) else Color(0xFFF2F2F4))
                    .clickable { Haptics.tick(); onBack() },
                Alignment.Center
            ) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.peace.nativeapp.R.drawable.ic_back_web),
                    contentDescription = "返回",
                    modifier = Modifier.size(20.dp),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(fg)
                )
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().weight(1f),
            contentPadding = PaddingValues(bottom = 120.dp)
        ) {
            item {
                Column(Modifier.padding(horizontal = 22.dp)) {
                    Text("私人电台", color = fg, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("随心聆听", color = sub, fontSize = 15.sp)
                    Spacer(Modifier.height(22.dp))
                    Row {
                        FmActionButton("播放", com.peace.nativeapp.R.drawable.ic_apple_play, Modifier.weight(1f)) {
                            songs.firstOrNull()?.let { onPlayList(songs, it) }
                        }
                        Spacer(Modifier.width(14.dp))
                        FmActionButton("随机播放", com.peace.nativeapp.R.drawable.mode_shuffle, Modifier.weight(1f)) { shufflePlay() }
                    }
                    Spacer(Modifier.height(16.dp))
                    Box(Modifier.fillMaxWidth().height(0.5.dp).background(sub.copy(0.18f)))
                }
            }
            if (songs.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), Alignment.Center) {
                        Text(if (loading) "加载中…" else "暂无推荐，稍后重试", color = sub, fontSize = 15.sp)
                    }
                }
            }
            itemsIndexed(songs, key = { i, s -> s.key.ifEmpty { "${s.songId}_$i" } }) { i, song ->
                val favKeys by com.peace.nativeapp.data.FavBridge.keys.collectAsState()
                var btnPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
                Row(
                    Modifier.fillMaxWidth().clickable { onPlayList(songs, song) }
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
                        contentDescription = null,
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A30)),
                        contentScale = ContentScale.Crop,
                        placeholder = androidx.compose.ui.res.painterResource(com.peace.nativeapp.R.mipmap.ic_launcher),
                        error = androidx.compose.ui.res.painterResource(com.peace.nativeapp.R.mipmap.ic_launcher)
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(song.name, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Spacer(Modifier.height(4.dp))
                        Text(song.artistText, color = sub, fontSize = 13.sp, maxLines = 1)
                    }
                    Box(Modifier.onGloballyPositioned { coords ->
                        val p = coords.positionInWindow()
                        btnPos = androidx.compose.ui.geometry.Offset(p.x + coords.size.width, p.y + coords.size.height)
                    }) {
                        Text("⋮", color = sub, fontSize = 20.sp,
                            modifier = Modifier.clickable {
                                songMenu = SongMenuState(
                                    song, favKeys.contains(song.key),
                                    currentKey.isNotEmpty() && song.key == currentKey,
                                    btnPos.x, btnPos.y
                                )
                            }.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun FmActionButton(label: String, iconRes: Int, modifier: Modifier, onClick: () -> Unit) {
    val isDark = com.peace.nativeapp.theme.currentIsDark.value
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(14.dp))
            .background(if (isDark) Color(0xFF2A2A30) else Color(0xFFEDEDF0))
            .clickable { onClick() },
        Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(iconRes),
                contentDescription = null,
                tint = appFg(),
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(label, color = appFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        }
    }
}
