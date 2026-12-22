package com.peace.nativeapp.ui

import com.cormor.overscroll.core.overScrollVertical
import androidx.compose.foundation.Image
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Playlist
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub

/** 首页分区 */
data class HomeSection(val title: String, val entries: List<Song>)
/** 榜单数据 */
data class HomeChart(val name: String, val sub: String, val songs: List<Song>)

/**
 * 首页 —— 1:1 复刻目标截图：
 * 主页标题 · 专属精选推荐(竖大卡横滑) · 私人电台(玻璃波形卡+圆台) ·
 * 每日推荐(竖列表) · 小众宝藏佳作(图文故事卡) · 精选歌单(方卡横滑) ·
 * 新歌精选(竖列表) · 本周新发行(竖列表) · 排行榜(纯色渐变方块横滑)
 */
@Composable
fun HomeScreen(
    songs: List<Song>,
    loading: Boolean,
    isDark: Boolean,
    backdrop: com.kyant.backdrop.Backdrop? = null,
    recSections: List<HomeSection> = emptyList(),
    history: List<Song> = emptyList(),
    favorites: List<Song> = emptyList(),
    hotSongs: List<Song> = emptyList(),
    charts: List<HomeChart> = emptyList(),
    playlists: List<Playlist> = emptyList(),
    vipRecommend: List<Song> = emptyList(),
    newSongs: List<Song> = emptyList(),
    newAlbums: List<Song> = emptyList(),
    onPlay: (Song) -> Unit,
    onPlayList: (List<Song>, Song) -> Unit = { list, s -> onPlay(s) },
    onOpenSection: (String, List<Song>) -> Unit = { _, _ -> },
    onOpenRadio: (String, List<Song>) -> Unit = { _, _ -> },
    fmSongs: List<Song> = emptyList(),
    onOpenFmDetail: () -> Unit = {},
    onOpenPlaylist: (Playlist) -> Unit = {},
    onOpenChart: (String, List<Song>) -> Unit = { _, _ -> },
    onTogglePlay: () -> Unit = {},
    onAddNext: (Song) -> Unit = {},
    onArtist: (Song) -> Unit = {},
    onShare: (Song) -> Unit = {},
    onMore: () -> Unit = {},
    currentKey: String = "",
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    loggedIn: Boolean = true,
    fmPlayingStation: Int = -1,
    onSelectStation: (Int) -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: () -> Unit = {}
) {
    val bg = appBg()
    val text = appFg()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    val hot = if (hotSongs.isNotEmpty()) hotSongs else songs
    // 专属精选推荐只认 VIP 专用数据源 vipRecommend，绝不再 fallback 到 recSections：
    // recSections 在冷启动会被「本地缓存→服务端→Kasumi」多次覆盖，用它兜底会导致大卡封面连闪数下。
    // vipRecommend 由 ViewModel 幂等写入一次，首帧为空时用稳定骨架占位，数据到位后一次性显示。
    val vipList = vipRecommend.take(12)
    // 私人电台：优先 SP 同款本机 /personal/fm 实时数据；无数据时才回退收藏/热歌
    val fmPool = fmSongs.ifEmpty { favorites.ifEmpty { hot } }
    val daily = recSections.firstOrNull()?.entries?.ifEmpty { hot } ?: hot
    val niche = recSections.getOrNull(1)?.entries?.ifEmpty { hot.drop(3) } ?: hot.drop(3)
    val newSongList = newSongs.ifEmpty { hot.drop(5) }
    val newAlbumList = newAlbums.ifEmpty { hot.drop(2) }

    // 全局唯一的三点菜单状态：打开新的自动替换旧的，杜绝叠加；锚点为 ⋮ 按钮屏幕坐标
    var songMenu by remember { mutableStateOf<SongMenuState?>(null) }

    // 全局唯一三点菜单：锚定按钮位置展开，同播放页玻璃材质，点外部关闭且不误触
    var menuVisible by remember { mutableStateOf(false) }
    val openSongMenu: (SongMenuState) -> Unit = { st -> songMenu = st; menuVisible = true }
    val closeSongMenu: () -> Unit = { menuVisible = false }

    // 标题栏：与其他一级页完全一致（statusBarsPadding + top22 + 30.sp + PageMoreButton），固定不随列表滚动
    // 下拉刷新只包裹列表内容，标题 Row 留在最外层固定；避免下拉时把标题一起拉动（"下滑大标题"残留）
    val homeBackdrop = rememberLayerBackdrop()
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxSize().background(bg)
            .layerBackdrop(homeBackdrop)
    ) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().statusBarsPadding()
                .padding(start = 20.dp, end = 16.dp, top = 22.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("主页", color = text, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            com.peace.nativeapp.ui.PageMoreButton(onClick = onMore)
        }
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxWidth().weight(1f)
    ) {
    LazyColumn(
        Modifier.fillMaxSize().overScrollVertical(),
        contentPadding = PaddingValues(top = 0.dp, bottom = 116.dp)
    ) {
        if (!loggedIn) {
            item {
                Box(Modifier.fillMaxWidth().height(220.dp), Alignment.Center) {
                    Text("登录后开始体验个性推荐", color = appSub(), fontSize = 15.sp)
                }
            }
        } else {
            // ===== 1. VIP 专属推荐：竖向大卡横滑 =====
            // 标题固定显示；内容区在数据到位前用稳定骨架占位，到位后一次性换成真实卡片，
            // 整个过程只有「骨架→内容」一次切换，杜绝封面反复跳变。
            item { SectionHead("专属精选推荐", if (vipList.isNotEmpty()) onOpenSection else null, "专属精选推荐", vipList) }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (vipList.isEmpty()) {
                        items(3) { VipCardSkeleton() }
                    } else {
                        itemsIndexed(vipList.take(10)) { _, song -> VipCard(song, onPlay) }
                    }
                }
            }

            // ===== 2. 私人电台：旋转唱片转盘 + 玻璃叠层 + 滑动切歌（对齐 SP）=====
            item {
                Row(Modifier.fillMaxWidth().clickable { onOpenFmDetail() }
                    .padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("私人电台", color = appFg(), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text("›", color = appSub(), fontSize = 24.sp)
                }
            }
            item { FmTurntableRail(fmPool, charts, hot, favorites, onPlayList, currentKey, currentSong, isPlaying, onTogglePlay, fmPlayingStation, onSelectStation, onOpenRadio, onOpenFmDetail) }

            // ===== 3. 每日推荐：分页竖列表（每页4首，左右滑动切换，对齐 SP）=====
            if (daily.isNotEmpty()) {
                item { SectionHead("每日推荐", onOpenSection, "每日推荐", daily) }
                item { DailyPagedList(daily, onPlay, onAddNext, onArtist, onShare, currentKey, isPlaying, onMenuOpen = openSongMenu) }
            }

            // ===== 4. 小众宝藏佳作：图文故事卡横滑 =====
            if (niche.isNotEmpty()) {
                item { SectionHead("小众宝藏佳作", onOpenSection, "小众宝藏佳作", niche) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        itemsIndexed(niche.take(6)) { i, song -> StoryCard(song, i, onPlay) }
                    }
                }
            }

            // ===== 5. 精选歌单：方卡横滑 =====
            if (playlists.isNotEmpty()) {
                item { SectionHead("精选歌单") }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(playlists.take(12)) { _, pl -> PlaylistCard(pl, onOpenPlaylist) }
                    }
                }
            }

            // ===== 6. 新歌精选：方块专辑横滑（图一样式）=====
            if (newSongList.isNotEmpty()) {
                item { SectionHead("新歌精选", onOpenSection, "新歌精选", newSongList) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(newSongList.take(12)) { _, song ->
                            AlbumReleaseCard(song, onPlay, currentKey, isPlaying)
                        }
                    }
                }
            }

            // ===== 7. Peace Music精选：可左右滑动分页列表（同每日推荐）=====
            if (newAlbumList.isNotEmpty()) {
                item { SectionHead("Peace Music精选", onOpenSection, "Peace Music精选", newAlbumList) }
                item { DailyPagedList(newAlbumList, onPlay, onAddNext, onArtist, onShare, currentKey, isPlaying, onMenuOpen = openSongMenu) }
            }

            // ===== 8. 排行榜：纯色渐变方块横滑 =====
            if (charts.isNotEmpty()) {
                item { SectionHead("排行榜") }
                item {
                    val palettes = listOf(
                        Color(0xFFFF3B5C) to Color(0xFFFF8A3D),
                        Color(0xFF7C3AED) to Color(0xFF5B21B6),
                        Color(0xFF0EA5E9) to Color(0xFF0284C7),
                        Color(0xFFF59E0B) to Color(0xFFEA580C),
                        Color(0xFF10B981) to Color(0xFF059669),
                        Color(0xFFEC4899) to Color(0xFFBE185D)
                    )
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(charts.take(8)) { i, chart ->
                            val c = palettes[i % palettes.size]
                            RankBlock(chart, c.first, c.second, onOpenChart)
                        }
                    }
                }
            }

            // ===== 最近播放：左右分页滑动列表（同每日推荐），显示更多 =====
            if (history.isNotEmpty()) {
                item { SectionHead("最近播放", onOpenSection, "最近播放", history) }
                item { DailyPagedList(history.take(20), onPlay, onAddNext, onArtist, onShare, currentKey, isPlaying, onMenuOpen = openSongMenu) }
            }
        } // else 分支结束
    } // LazyColumn content 结束
    } // PullToRefreshBox end
    } // Column end
    // 统一玻璃三点菜单：页内覆盖层实时采样首页内容，与播放页同材质同动画
    if (songMenu != null) {
        val st = songMenu!!
        SongMoreMenu(
            state = st,
            backdrop = homeBackdrop,
            visible = menuVisible,
            onExited = { songMenu = null },
            onPlay = { closeSongMenu(); onPlay(st.song) },
            onAddNext = { closeSongMenu(); onAddNext(st.song); android.widget.Toast.makeText(ctx, "已添加到下一首", android.widget.Toast.LENGTH_SHORT).show() },
            onFav = { closeSongMenu(); com.peace.nativeapp.data.FavBridge.toggle(st.song); android.widget.Toast.makeText(ctx, if (st.isFav) "已从资料库移除" else "已添加到资料库", android.widget.Toast.LENGTH_SHORT).show() },
            onArtist = { closeSongMenu(); onArtist(st.song) },
            onShare = { closeSongMenu(); onShare(st.song) },
            onDismiss = closeSongMenu,
        )
    }
    } // Box end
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

/** VIP 大卡骨架：数据到位前的稳定占位；固定尺寸，避免首帧空→有造成封面跳变 */
@Composable
private fun VipCardSkeleton() {
    Box(
        Modifier.width(240.dp).height(310.dp).clip(RoundedCornerShape(14.dp))
            .background(
                Brush.linearGradient(
                    listOf(appSub().copy(0.06f), appSub().copy(0.13f), appSub().copy(0.06f))
                )
            )
    )
}

/** VIP 竖大卡：封面 + 底部三行文字（小字副标/大字歌名/歌手） */
@Composable
private fun VipCard(song: Song, onPlay: (Song) -> Unit) {
    val coverModel = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) }
    // 完全对齐 SP RecommendCardItem：清晰封面铺满整卡 + 底部预烘焙渐进模糊条带(顶部羽化无缝) + 平滑暗化 scrim
    val strip = com.peace.nativeapp.effects.rememberVipBlurStrip(coverModel)
    Box(Modifier.width(240.dp).height(310.dp).clip(RoundedCornerShape(14.dp))
        .clickable { onPlay(song) }.spPressScale()) {
        // 1) 清晰封面铺满整卡（图片完整显示，不裁切不缩放模糊）
        AsyncImage(
            model = coverModel, contentDescription = null, modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
        )
        // 2) 底部渐进模糊条带（预烘焙 bitmap，顶端 DST_IN 羽化，与上方清晰图无缝衔接）
        if (strip != null) {
            com.peace.nativeapp.effects.VipBlurStrip(
                strip = strip,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .fillMaxHeight(com.peace.nativeapp.effects.RecommendCardBlurBaker.STRIP_TOP_FRACTION.let { 1f - it })
            )
        }
        // 3) 32 段 smoothStep 平滑暗化（底部 50% 压暗，白字清晰且保留原图色调）
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(colors = spScrimColors)))
        // 4) 文字直接浮在图上
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) {
            val subLine = when {
                song.album.isBlank() -> "精选推荐"
                song.album.equals(song.name, true) -> "单曲"
                else -> song.album
            }
            Text(subLine, color = Color.White.copy(0.55f), fontSize = 12.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Spacer(Modifier.height(3.dp))
            Text(song.name, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Spacer(Modifier.height(3.dp))
            Text(song.artistText, color = Color.White.copy(0.72f), fontSize = 13.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        }
    }
}

/** SP 同款平滑暗化 scrim：上半透明、下半 smoothStep 压暗（对齐 Home.kt 的 32 段渐变，从 50% 高度开始） */
private val spScrimColors: List<Color> = List(65) { i ->
    val p = i / 64f
    if (p < 0.5f) Color.Transparent
    else {
        val t = ((p - 0.5f) / 0.75f).coerceIn(0f, 1f)
        val mask = t * t * (3f - 2f * t)
        Color.Black.copy(alpha = 0.5f * mask)
    }
}

/** 私人电台转盘：横滑切换电台，每张卡是一张旋转唱片 + 玻璃信息叠层（对齐 SP 录屏效果） */
@Composable
private fun FmTurntableRail(
    fmPool: List<Song>, charts: List<HomeChart>, hot: List<Song>, favorites: List<Song>,
    onPlayList: (List<Song>, Song) -> Unit,
    currentKey: String, currentSong: Song?, isPlaying: Boolean, onTogglePlay: () -> Unit,
    playingStation: Int, onSelectStation: (Int) -> Unit,
    onOpenRadio: (String, List<Song>) -> Unit,
    onOpenFmDetail: () -> Unit = {}
) {
    val stations = remember(fmPool, charts, hot, favorites) {
        listOf(
            Triple("私人电台", fmPool.ifEmpty { hot }, "♡"),
            Triple("热歌电台", hot, "♫"),
            Triple("飙升电台", charts.getOrNull(1)?.songs?.ifEmpty { hot } ?: hot, "↗"),
            Triple("新歌电台", charts.getOrNull(2)?.songs?.ifEmpty { hot } ?: hot, "✦"),
            Triple("私人漫游", (favorites + hot).distinctBy { it.key }, "∞")
        )
    }
    val pagerState = rememberPagerState(pageCount = { stations.size })
    val infiniteTransition = rememberInfiniteTransition(label = "fmSpin")
    // 非播放状态不注册无限动画；旧实现即使用户没播放，也会持续驱动旋转和波形时钟。
    val spin = if (isPlaying) {
        infiniteTransition.animateFloat(
            initialValue = 0f, targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(18000, easing = LinearEasing), RepeatMode.Restart),
            label = "fmSpinAngle"
        ).value
    } else 0f
    val wavePhase = if (isPlaying) {
        infiniteTransition.animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "fmWave"
        ).value
    } else 0f
    Column {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(180.dp),
            pageSpacing = 12.dp,
            contentPadding = PaddingValues(horizontal = 20.dp)
        ) { page ->
            val (name, pool, icon) = stations[page]
            // 只有被点播放的那个电台显示播放态，其余电台保持暂停
            val pageIsPlaying = isPlaying && playingStation == page
            // 播放中的电台显示当前正在播放的歌（任何来源：电台/推荐/搜索/本地都算）；
            // 否则显示该电台代表歌。
            val song = if (pageIsPlaying) {
                currentSong ?: pool.firstOrNull { it.key == currentKey }
                ?: pool.getOrNull(page % pool.size.coerceAtLeast(1))
            } else pool.getOrNull(page % pool.size.coerceAtLeast(1))
            Box(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(
                    listOf(Color(0xFF4A3A48), Color(0xFF2A2028)),
                    listOf(Color(0xFF2A4050), Color(0xFF1C2832)),
                    listOf(Color(0xFF4A4030), Color(0xFF2C261C))
                )[page % 3]))
                // 卡片主体点击 → 私人电台打开 SP 图三同款二级页，其它台打开列表页
                .clickable { if (name == "私人电台") onOpenFmDetail() else onOpenRadio(name, pool) }) {
                // 旋转唱片（右侧露出一半）：播放中持续旋转，组合期读 spin 保证逐帧订阅
                val rotation = if (pageIsPlaying) spin else 0f
                Box(Modifier.size(180.dp).align(Alignment.CenterEnd).offset(x = 40.dp)
                    .graphicsLayer { rotationZ = rotation }
                    .clip(CircleShape)
                    .background(Color(0xFF111111))) {
                    AsyncImage(
                        model = song?.cover?.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                        contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape),
                        contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
                    )
                    // 不对称高光弧：旋转时一眼可见
                    Box(Modifier.matchParentSize().clip(CircleShape).background(
                        Brush.sweepGradient(listOf(
                            Color.Transparent, Color(0x22FFFFFF), Color.Transparent, Color(0x11000000), Color.Transparent))))
                    // 中心轴
                    Box(Modifier.size(46.dp).clip(CircleShape).background(Color(0x33000000))
                        .align(Alignment.Center), Alignment.Center) {
                        Box(Modifier.size(14.dp).clip(CircleShape).background(Color(0xCCFFFFFF)))
                    }
                }
                // 左侧玻璃信息叠层
                Box(Modifier.fillMaxWidth().background(
                    Brush.horizontalGradient(listOf(Color(0xCC141414), Color(0x66141414), Color.Transparent))))
                Column(Modifier.padding(18.dp).fillMaxHeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(icon, color = Color(0xFFFF6B9D), fontSize = 14.sp)
                        Spacer(Modifier.width(5.dp))
                        Text(name, color = Color.White, fontSize = 13.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(song?.name ?: name, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                    Text(song?.artistText ?: "", color = Color(0xCCFFFFFF), fontSize = 13.sp, maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.height(16.dp), verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        val bases = listOf(6,12,8,16,10,14,7,13,9,11)
                        bases.forEachIndexed { i, base ->
                            val h = if (pageIsPlaying) {
                                val w = (kotlin.math.sin((wavePhase + i * 0.17f) * 2f * Math.PI) + 1f) / 2f
                                (4f + w * 12f).toInt().coerceIn(3, 16)
                            } else base
                            Box(Modifier.width(2.dp).height(h.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xAAFFFFFF)))
                        }
                    }
                }
                // 播放按钮：当前页歌曲正在播放 → 显示暂停图标、点击切播放/暂停；否则显示播放
                Box(Modifier.size(42.dp).clip(CircleShape).background(Color.White)
                    .align(Alignment.BottomEnd).padding(10.dp).clickable {
                        if (pageIsPlaying) onTogglePlay()
                        else if (song != null) { onSelectStation(page); onPlayList(pool, song) }
                    }, Alignment.Center) {
                    if (pageIsPlaying) {
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF1A1A1A)))
                            Box(Modifier.size(width = 4.dp, height = 16.dp).background(Color(0xFF1A1A1A)))
                        }
                    } else {
                        Text("▶", color = Color(0xFF1A1A1A), fontSize = 17.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
            repeat(stations.size) { i ->
                Box(Modifier.size(6.dp).padding(1.dp).clip(CircleShape)
                    .background(if (pagerState.currentPage == i) Color.White else Color(0x55FFFFFF)))
            }
        }
    }
}

/** 私人电台首卡：玻璃质感 + 歌名 + 波形 + 播放按钮 */
@Composable
private fun FmGlassCard(pool: List<Song>, onPlayList: (List<Song>, Song) -> Unit) {
    val song = pool.firstOrNull()
    Box(Modifier.size(168.dp).clip(RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF4A3A48), Color(0xFF2A2028))))
        .clickable { if (song != null) onPlayList(pool, song) }) {
        if (song != null) {
            AsyncImage(
                model = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, alpha = 0.3f,
                error = painterResource(R.mipmap.ic_launcher)
            )
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0x88000000)))))
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("♡", color = Color.White, fontSize = 12.sp)
                Spacer(Modifier.width(4.dp))
                Text("私人电台", color = Color(0xDDFFFFFF), fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            Text(song?.name ?: "私人电台", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Text(song?.artistText ?: "", color = Color(0xCCFFFFFF), fontSize = 13.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.height(20.dp), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(6,12,8,18,10,14,7,16,9,13,6,11,15,8,12,7).forEach { h ->
                    Box(Modifier.width(2.dp).height(h.dp).clip(RoundedCornerShape(1.dp)).background(Color(0xAAFFFFFF)))
                }
            }
        }
        Box(Modifier.size(44.dp).clip(CircleShape).background(Color.White)
            .align(Alignment.BottomEnd).padding(8.dp), Alignment.Center) {
            Text("▶", color = Color(0xFF1A1A1A), fontSize = 18.sp)
        }
    }
}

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
        Text(name, color = appFg(), fontSize = 13.sp, maxLines = 1)
    }
}

/** 每日推荐分页竖列表：每页4首，HorizontalPager 左右滑动切换（对齐 SP DiscoveryPagedSongColumns） */
@Composable
private fun DailyPagedList(
    songs: List<Song>, onPlay: (Song) -> Unit,
    onAddNext: (Song) -> Unit, onArtist: (Song) -> Unit, onShare: (Song) -> Unit,
    currentKey: String, isPlaying: Boolean,
    onMenuOpen: (SongMenuState) -> Unit = {}
) {
    val perPage = 4
    val pageCount = (songs.size + perPage - 1) / perPage
    if (pageCount == 0) return
    val pagerState = rememberPagerState(pageCount = { pageCount })
    // 每个分页列表订阅一次收藏集合即可，避免每首歌都建立相同 StateFlow 收集器。
    val favKeys by com.peace.nativeapp.data.FavBridge.keys.collectAsState()
    Column {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().height(74.dp * perPage),
            verticalAlignment = Alignment.Top
        ) { page ->
            // 水平 padding 交给 SongListRow 内部(20dp)，这里不再叠加，避免封面/三点缩进过深
            Column(Modifier.fillMaxWidth()) {
                repeat(perPage) { row ->
                    val idx = page * perPage + row
                    if (idx < songs.size) {
                        SongListRow(
                            songs[idx], idx + 1, onPlay, onAddNext, onArtist, onShare,
                            currentKey, isPlaying, favKeys.contains(songs[idx].key), onMenuOpen
                        )
                        if (row < perPage - 1 && idx + 1 < songs.size) {
                            Box(Modifier.fillMaxWidth().padding(start = 64.dp).height(0.5.dp).background(Color(0x1AFFFFFF)))
                        }
                    }
                }
            }
        }
        // 分页指示点
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
            repeat(pageCount.coerceAtMost(10)) { i ->
                Box(Modifier.size(6.dp).padding(1.dp)
                    .clip(CircleShape)
                    .background(if (pagerState.currentPage == i) Color.White else Color(0x55FFFFFF)))
            }
        }
    }
}

/** 竖列表行：小方封面 + 歌名 + 歌手 + ⋮（三点菜单） */
@Composable
private fun SongListRow(
    song: Song, index: Int, onPlay: (Song) -> Unit,
    onAddNext: (Song) -> Unit, onArtist: (Song) -> Unit, onShare: (Song) -> Unit,
    currentKey: String, isPlaying: Boolean, isFav: Boolean,
    onMenuOpen: (SongMenuState) -> Unit = {}
) {
    var btnPos by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Row(Modifier.fillMaxWidth().clickable { onPlay(song) }.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Cover(song, 52.dp, 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.name, color = appFg(), fontSize = 15.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Spacer(Modifier.height(3.dp))
            Text(song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        }
        Box(Modifier.onGloballyPositioned { coords ->
            val p = coords.positionInWindow()
            btnPos = androidx.compose.ui.geometry.Offset(p.x + coords.size.width, p.y + coords.size.height)
        }) {
            Text("⋮", color = appSub(), fontSize = 18.sp,
                modifier = Modifier.clickable {
                    onMenuOpen(SongMenuState(song, isFav, isPlaying && song.key == currentKey, btnPos.x, btnPos.y))
                }.padding(4.dp))
        }
    }
}

/** 三点菜单锚点状态：携带歌曲与 ⋮ 按钮右下角窗口坐标(px) */
data class SongMenuState(
    val song: Song, val isFav: Boolean, val isPlayingThis: Boolean,
    val anchorX: Float, val anchorY: Float
)

/** SP 同款玻璃三点菜单（v459 页内实时玻璃 + 容器变换动画）：首页/私人电台等共用 */
@Composable
fun SongMoreMenu(
    state: SongMenuState,
    backdrop: com.kyant.backdrop.Backdrop? = null,
    visible: Boolean = true,
    onExited: () -> Unit = {},
    onPlay: () -> Unit, onAddNext: () -> Unit, onFav: () -> Unit,
    onArtist: () -> Unit, onShare: () -> Unit, onDismiss: () -> Unit
) {
    val density = LocalDensity.current
    val menuW = 216.dp
    val rowH = 44.dp
    val menuH = rowH * 5 + 16.dp
    val screenH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
    // 锚点(px)→dp；菜单往右展开、右边缘对齐 ⋮ 按钮右侧并右移一点；底部空间不足则上翻到按钮上方
    val anchorXdp = with(density) { state.anchorX.toDp() }
    val anchorYdp = with(density) { state.anchorY.toDp() }
    val x = (anchorXdp - menuW + 8.dp).coerceAtLeast(8.dp)
    val below = anchorYdp + menuH + 12.dp < screenH
    val y = if (below) anchorYdp - 44.dp else (anchorYdp - menuH - 6.dp).coerceAtLeast(8.dp)
    val fg = if (com.peace.nativeapp.theme.currentIsDark.value) Color.White else Color(0xFF1A1A1A)
    val xPx = with(density) { x.roundToPx() }
    val yPx = with(density) { y.roundToPx() }

    Box(Modifier.fillMaxSize()) {
        // 全屏遮罩：吃掉所有点击，只关闭菜单，绝不穿透误触下方列表
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(if (backdrop != null) 0.10f else 0f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        )
        SonifyGlassPanel(
            coverUrl = null,
            maxHeight = (screenH - 24.dp).coerceAtLeast(menuH),
            backdrop = backdrop,
            visible = visible,
            onExited = onExited,
            origin = androidx.compose.ui.graphics.TransformOrigin(1f, if (below) 0f else 1f),
            shrinkTarget = androidx.compose.ui.geometry.Offset(state.anchorX - xPx, state.anchorY - yPx),
            modifier = Modifier.offset { IntOffset(xPx, yPx) },
        ) {
            MenuItemRow(R.drawable.ic_apple_mp_play, if (state.isPlayingThis) "正在播放" else "立即播放", fg, onPlay, rowH)
            MenuItemRow(R.drawable.ic_next, "下一首播放", fg, onAddNext, rowH)
            MenuItemRow(R.drawable.ic_star, if (state.isFav) "从资料库移除" else "添加到资料库", fg, onFav, rowH)
            MenuItemRow(R.drawable.lib_artist, "前往艺人", fg, onArtist, rowH)
            MenuItemRow(R.drawable.menu_share, "分享歌曲", fg, onShare, rowH)
        }
    }
}

@Composable
private fun MenuItemRow(icon: Int, text: String, fg: Color, onClick: () -> Unit, height: androidx.compose.ui.unit.Dp) {
    Row(Modifier.fillMaxWidth().height(height).clickable { onClick() }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(icon), null, Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(fg.copy(0.85f)))
        Spacer(Modifier.width(12.dp))
        Text(text, color = fg, fontSize = 14.sp, maxLines = 1)
    }
}

/** 图文故事卡：左竖图 + 右 MUSIC STORY / 歌名 / 歌手 / 推荐语 */
@Composable
private fun StoryCard(song: Song, index: Int, onPlay: (Song) -> Unit) {
    Row(Modifier.width(320.dp).height(160.dp).clip(RoundedCornerShape(12.dp))
        .background(Color(0xFF1C1C1E)).clickable { onPlay(song) }) {
        AsyncImage(
            model = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
            contentDescription = null, modifier = Modifier.width(160.dp).fillMaxHeight(),
            contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
        )
        Column(Modifier.weight(1f).padding(12.dp)) {
            Text("MUSIC STORY%03d".format(index + 1), color = Color(0xFFF5C542),
                fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(song.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text(song.artistText, color = Color(0xFFB0B0B8), fontSize = 13.sp, maxLines = 1,
                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
            Spacer(Modifier.weight(1f))
            Text("♥ 推荐", color = Color(0xFF888890), fontSize = 12.sp)
        }
    }
}

/** 新歌精选方块专辑卡：正方形封面 + 歌名(粗) + 歌手，点击播放 */
@Composable
private fun AlbumReleaseCard(song: Song, onPlay: (Song) -> Unit, currentKey: String, isPlaying: Boolean) {
    Column(Modifier.width(156.dp).clickable { onPlay(song) }.spPressScale()) {
        Box(Modifier.size(156.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A30))) {
            AsyncImage(
                model = song.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
            )
            if (isPlaying && song.key == currentKey) {
                com.peace.nativeapp.ui.PlayingBadge(true, Modifier.align(Alignment.BottomEnd).padding(6.dp))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(song.name, color = appFg(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        Text(song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
    }
}

/** 精选歌单方卡：封面 + 名称 + X首 */
@Composable
private fun PlaylistCard(pl: Playlist, onClick: (Playlist) -> Unit) {
    Column(Modifier.width(150.dp).clickable { onClick(pl) }.spPressScale()) {
        Box(Modifier.size(150.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A30))) {
            AsyncImage(
                model = pl.cover.takeIf { it.isNotEmpty() }?.let { ApiClient.imageUrl(it) },
                contentDescription = null, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, error = painterResource(R.mipmap.ic_launcher)
            )
        }
        Spacer(Modifier.height(7.dp))
        Text(pl.name, color = appFg(), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, repeatDelayMillis = 1500))
        Text("${pl.trackNum} 首", color = appSub(), fontSize = 12.sp)
    }
}

/** 排行榜纯色渐变方块：白色大字标题 + 下方名称/首数 */
@Composable
private fun RankBlock(chart: HomeChart, c1: Color, c2: Color, onOpenChart: (String, List<Song>) -> Unit) {
    Column(Modifier.width(160.dp).clickable { onOpenChart(chart.name, chart.songs) }.spPressScale()) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp))
            .background(Brush.verticalGradient(listOf(c1, c2))), Alignment.Center) {
            Text(chart.name, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                lineHeight = 30.sp)
        }
        Spacer(Modifier.height(8.dp))
        Text(chart.name.replace("榜", "").ifEmpty { chart.name }, color = appFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Text("${chart.songs.size} 首 · 实时", color = appSub(), fontSize = 13.sp)
    }
}
