package com.peace.nativeapp.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.shadow.Shadow
import com.peace.nativeapp.liquid.isFlamingoInDarkMode
import android.os.Build
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Comment
import com.peace.nativeapp.data.Song

/** 取色渐变背景：按组件实际高度铺满到底，避免写死像素导致底部出现纯 c2 深色边带 */
private fun coverGradient(c1: Color, c2: Color) =
    Brush.verticalGradient(listOf(c1, c1, c2))

/** 通用底部弹层容器：半透明遮罩 + 圆角面板 + 顶部把手（取色渐变背景） */
@Composable
private fun BottomSheet(c1: Color, c2: Color, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.5f)).clickable { onDismiss() })
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(coverGradient(c1, c2))
        ) {
            Box(Modifier.padding(vertical = 10.dp).align(Alignment.CenterHorizontally)
                .size(width = 38.dp, height = 4.dp).clip(RoundedCornerShape(2.dp))
                .background(Color.White.copy(0.35f)))
            content()
        }
    }
}

private data class Quad(val first: Int, val second: String, val third: String, val fourth: Boolean)

/**
 * 三点菜单 —— 磨砂玻璃小弹窗（黑=深灰实色磨砂、浅色=白磨砂），从右边缘展开动画。
 * 用 AnimatedVisibility 稳定动画，避免 Animatable 每帧重组闪屏；点外部关闭。
 */
@Composable
fun SongMenuPanel(song: Song, isFav: Boolean, c1: Color, c2: Color, backdrop: com.kyant.backdrop.Backdrop, onDismiss: () -> Unit) {
    val isLight = !isFlamingoInDarkMode()
    var speed by remember { mutableFloatStateOf(1.0f) }
    var timer by remember { mutableStateOf("关闭") }
    val items = listOf(
        Quad(R.drawable.menu_sfx, "音效", "", true),
        Quad(R.drawable.menu_lyric, "歌词字号", "", true),
        Quad(R.drawable.menu_download, "下载歌曲", "", true),
        Quad(R.drawable.menu_share, "分享歌曲", "", true),
        Quad(R.drawable.menu_speed, "倍速播放", "%.1fx".format(speed), false),
        Quad(R.drawable.menu_sleep, "定时关闭", timer, false)
    )
    // 磨砂玻璃：深色=0xFF242428 实色偏透、浅色=0xFFF2F2F7，alpha 高不显透黑
    val glassColor = if (isLight) Color(0xFFF2F2F7).copy(0.97f) else Color(0xFF242428).copy(0.96f)
    val fg = if (isLight) Color.Black else Color.White
    val borderColor = if (isLight) Color.White.copy(0.5f) else Color.White.copy(0.14f)

    Box(Modifier.fillMaxSize()) {
        // 遮罩：静态显示，避免逐帧 alpha 动画触发底层 backdrop 重新采样产生像素噪点
        Box(Modifier.fillMaxSize().background(Color.Black.copy(0.4f)).clickable { onDismiss() })
        // 小弹窗：静态定位在右上，一次性重组（scale/fade 动画会让 backdrop 每帧采样闪烁）
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = 200.dp, end = 16.dp)
                .width(226.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(glassColor)
                .border(1.dp, borderColor, RoundedCornerShape(18.dp))
                .padding(vertical = 6.dp)
        ) {
            items.forEach { (icon, label, value, hasIcon) ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        when (label) {
                            "倍速播放" -> speed = if (speed >= 2.0f) 0.5f else speed + 0.25f
                            "定时关闭" -> timer = if (timer == "关闭") "30 分钟" else "关闭"
                            else -> onDismiss()
                        }
                    }.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (hasIcon) {
                        Image(painterResource(icon), null, Modifier.size(20.dp),
                            colorFilter = ColorFilter.tint(fg.copy(0.9f)))
                        Spacer(Modifier.width(12.dp))
                    } else {
                        Spacer(Modifier.width(32.dp))
                    }
                    Text(label, color = fg, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (value.isNotEmpty()) {
                        Text(value, color = fg.copy(0.55f), fontSize = 12.sp)
                        Spacer(Modifier.width(2.dp))
                        Text("›", color = fg.copy(0.4f), fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

/** 评论面板（网易云 api/comments） */
@Composable
fun CommentsPanel(song: Song, c1: Color, c2: Color, onDismiss: () -> Unit) {
    var sort by remember { mutableStateOf("hot") }
    var total by remember { mutableIntStateOf(0) }
    var comments by remember { mutableStateOf<List<Comment>>(emptyList()) }
    var input by remember { mutableStateOf("") }

    LaunchedEffect(song.key) {
        val (t, list) = ApiClient.comments(song.platform, song.songId, song.mid ?: "")
        total = t; comments = list
    }
    val sorted = remember(sort, comments) {
        if (sort == "hot") comments.sortedByDescending { it.likedCount } else comments
    }

    BottomSheet(c1, c2, onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("评论", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
            Image(painterResource(R.drawable.ic_chevron_down), "关闭",
                Modifier.size(28.dp).clickable { onDismiss() }.graphicsLayer { rotationZ = 90f },
                colorFilter = ColorFilter.tint(Color.White.copy(0.6f)))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("评论 ($total)", color = Color.White.copy(0.8f), fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("最热", color = if (sort == "hot") Color.White else Color.White.copy(0.5f),
                    fontSize = 13.sp, fontWeight = if (sort == "hot") FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.clickable { sort = "hot" })
                Text("最新", color = if (sort == "new") Color.White else Color.White.copy(0.5f),
                    fontSize = 13.sp, fontWeight = if (sort == "new") FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.clickable { sort = "new" })
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 600.dp)
            .padding(horizontal = 20.dp)) {
            items(sorted) { c ->
                Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.user, color = Color.White.copy(0.7f), fontSize = 12.sp)
                        if (c.likedCount > 1000) {
                            Text("热评", color = Color(0xFFFF6B8A), fontSize = 10.sp,
                                modifier = Modifier.padding(start = 6.dp).clip(RoundedCornerShape(3.dp))
                                    .background(Color(0xFFFF6B8A).copy(0.15f)).padding(horizontal = 4.dp, vertical = 1.dp))
                        }
                    }
                    Text(c.content, color = Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(java.text.SimpleDateFormat("yyyy/M/d", java.util.Locale.CHINA).format(java.util.Date(c.time)),
                            color = Color.White.copy(0.4f), fontSize = 11.sp)
                        Spacer(Modifier.width(16.dp))
                        Text("♡ ${c.likedCount}", color = Color.White.copy(0.4f), fontSize = 11.sp)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(20.dp))
                .background(Color.White.copy(0.08f)), contentAlignment = Alignment.CenterStart) {
                Text(if (input.isEmpty()) "说点什么…" else input, color = Color.White.copy(0.5f),
                    fontSize = 13.sp, modifier = Modifier.padding(horizontal = 14.dp))
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFFFF3B5C))
                .clickable { if (input.isNotEmpty()) { input = "" } }.padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center) {
                Text("发送", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * 历史记录 / 播放列表 —— 全屏界面（图六）：
 * 顶部把手 → 歌曲信息(封面+收藏+更多) → 随机/循环/自动 → 历史记录标题+清除 → 列表 → 底部播放区(进度+音质+控件+三图标)。
 * 背景跟取色器走：纯色渐变，与播放页一致。
 */
@Composable
fun HistoryPanel(
    song: Song, playing: Boolean, queue: List<Song>, c1: Color, c2: Color,
    progress: Float = 0.02f, durationMs: Long = 0L, onSeek: (Float) -> Unit = {},
    onDismiss: () -> Unit, onTogglePlay: () -> Unit, onPrev: () -> Unit, onNext: () -> Unit,
    onOpenLyrics: () -> Unit,
    onReorder: (Int, Int) -> Unit = { _, _ -> },
    currentLevel: String = "lossless",
    audioBadge: String = "",
    onAddSimilar: () -> Unit = {},
    onPlaySong: (Song) -> Unit = {},
    onMore: (androidx.compose.ui.unit.IntRect) -> Unit = {},
) {
    var showClearConfirm by remember { mutableStateOf(false) }
    var moreAnchorBounds by remember { mutableStateOf(androidx.compose.ui.unit.IntRect.Zero) }
    // 三个独立开关：循环(0单曲/1列表) / 随机 / 自动续播，随机与续播可共存
    val pcMode by com.peace.nativeapp.player.PlayerController.playMode.collectAsState()
    val shuffleOn by com.peace.nativeapp.player.PlayerController.shuffle.collectAsState()
    val autoOn by com.peace.nativeapp.player.PlayerController.autoContinue.collectAsState()
    val mode = pcMode // UI: 0单曲 1列表（随机、续播另算）
    // 收藏状态：与服务器/资料库实时同步
    val favKeys by com.peace.nativeapp.data.FavBridge.keys.collectAsState()
    val isFav = favKeys.contains(song.key)
    // 流光背景复用低清 500 档（列表/播放页已缓存、秒出），避免用高清触发二次下载空窗闪烁；
    // 流光会被降采样铺满，低清足够且与底层播放页流光同源同步。
    val cover = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null
    // 封面点击返回播放页：面板缩放淡出过渡
    var closing by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    // 封面进场：从播放页大图缩小到顶部小图（scale 从 4 收到 1，左上锚点）
    val coverEnterScale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (entered) 1f else 4f,
        animationSpec = spring(dampingRatio = 0.92f, stiffness = 260f), label = "queueCoverEnter")
    val closeScale by androidx.compose.animation.core.animateFloatAsState(
        if (closing) 0.82f else 1f, label = "queueCloseScale")
    val closeAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (closing) 0f else 1f, label = "queueCloseAlpha")
    fun closeToPlayer() {
        if (closing) return
        closing = true
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            kotlinx.coroutines.delay(220); onDismiss()
        }
    }

    // 播放列表面板与播放页共享同一套流光背景：进程级全局时钟（相位连续）+ 封面进程级缓存，
    // revealMs=0 让面板弹出即显示与底层完全同步的流光，避免「纯色→流光」的淡入闪屏。
    // 关闭「流光动态背景」开关时回退到原来的取色纯色渐变，行为与播放页一致。
    val queueFlowEnabled by com.peace.nativeapp.data.AppSettings.flowBackgroundState
    val queueFlowCover = rememberCoverBitmap(if (queueFlowEnabled) cover else null)
    Box(Modifier.fillMaxSize()
        .graphicsLayer { scaleX = closeScale; scaleY = closeScale; alpha = closeAlpha }) {
        if (queueFlowEnabled) {
            AppleFlowBackground(
                coverBitmap = queueFlowCover,
                c1 = c1,
                c2 = c2,
                animate = playing,
                revealMs = 0,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(Modifier.fillMaxSize().background(coverGradient(c1, c2)))
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 22.dp).padding(top = 14.dp, bottom = 8.dp)) {
            // 顶部把手已移除（用户要求删掉小白条）
            // 歌曲信息行
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(model = cover, contentDescription = "返回播放页",
                    modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp))
                        .graphicsLayer {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                            scaleX = coverEnterScale; scaleY = coverEnterScale
                            alpha = if (entered) 1f else 0f
                        }
                        .clickable { closeToPlayer() },
                    contentScale = ContentScale.Crop,
                    placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(song.artistText, color = Color.White.copy(0.6f), fontSize = 13.sp, maxLines = 1)
                }
                    Image(painterResource(if (isFav) R.drawable.ic_nowplaying_favorited else R.drawable.ic_nowplaying_favorite), "收藏",
                        Modifier.size(28.dp).clickable { com.peace.nativeapp.data.FavBridge.toggle(song) },
                        colorFilter = ColorFilter.tint(Color.White))
                Spacer(Modifier.width(10.dp))
                Image(painterResource(R.drawable.ic_nowplaying_more), "更多",
                    Modifier.size(28.dp)
                        .onGloballyPositioned { coordinates ->
                            val position = coordinates.positionInWindow()
                            moreAnchorBounds = androidx.compose.ui.unit.IntRect(
                                position.x.toInt(), position.y.toInt(),
                                (position.x + coordinates.size.width).toInt(),
                                (position.y + coordinates.size.height).toInt(),
                            )
                        }
                        .clickable { onMore(moreAnchorBounds) },
                    colorFilter = ColorFilter.tint(Color.White))
            }
            Spacer(Modifier.height(18.dp))
            // 三个独立模式按钮：随机 / 循环(单曲↔列表) / 自动续播；随机与续播可同时亮起
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ModeButton(R.drawable.mode_shuffle, shuffleOn, Modifier.weight(1f)
                ) { com.peace.nativeapp.player.PlayerController.setShuffle(!shuffleOn) }
                // 循环与随机互斥：随机开启时循环按钮熄灭；点循环则先关随机再切单曲/列表。
                // 自动续播(∞)独立，仍可与随机共存。
                ModeButton(
                    if (mode == 0) R.drawable.mode_repeat_one else R.drawable.mode_repeat,
                    !shuffleOn, Modifier.weight(1f)
                ) {
                    if (shuffleOn) com.peace.nativeapp.player.PlayerController.setShuffle(false)
                    else com.peace.nativeapp.player.PlayerController.setPlayMode(if (mode == 0) 1 else 0)
                }
                ModeButton(R.drawable.mode_auto, autoOn, Modifier.weight(1f)) {
                    com.peace.nativeapp.player.PlayerController.setAutoContinue(!autoOn)
                }
            }
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(0.15f)))
            // 历史记录标题 + 清除
            Row(Modifier.fillMaxWidth().padding(top = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("历史记录", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text("清除", color = Color.White.copy(0.5f), fontSize = 13.sp,
                    modifier = Modifier.clickable { showClearConfirm = true }
                        .padding(vertical = 4.dp, horizontal = 6.dp))
            }
            Text(if (autoOn) "自动续播已开启 · 播到末尾自动补充相似歌曲" else "", color = Color.White.copy(0.45f), fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            // 【历史列表从当前歌排起】∞ 自动补歌会往队尾加歌、队首堆旧歌；这里只做"显示视图"
            // 切片：从当前正在播放的歌开始显示，保证列表顶部永远与正在播放的一致（切歌对得上）。
            // 纯 UI 处理——不改播放队列 / currentIndex / mediaId，绝不影响切歌更新与播放逻辑。
            val startOffset = queue.indexOfFirst { it.key == song.key }.coerceAtLeast(0)
            val displayQueue = if (startOffset > 0) queue.drop(startOffset) else queue
            // 列表
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = true)) {
                itemsIndexed(displayQueue) { index, s ->
                    val realIndex = startOffset + index
                    val density = androidx.compose.ui.platform.LocalDensity.current
                    val stepPx = with(density) { 62.dp.toPx() }
                    var dragAccum = remember { mutableStateOf(0f) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        val c = if (s.cover.isNotEmpty()) ApiClient.imageUrl(s.cover) else null
                        AsyncImage(model = c, contentDescription = null,
                            modifier = Modifier.size(46.dp).clip(RoundedCornerShape(6.dp))
                                .clickable { NavBridge.playSong(s, queue) }, contentScale = ContentScale.Crop,
                            placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).clickable { NavBridge.playSong(s, queue) }) {
                            Text(s.name, color = if (s.key == song.key) Color(0xFFFF8FA6) else Color.White,
                                fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(s.artistText, color = Color.White.copy(0.5f), fontSize = 12.sp, maxLines = 1)
                        }
                        // 拖动柄：加大命中区（48dp），独立 pointerInput，不被父行 clickable 抢占
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(0.06f))
                            .pointerInput(s.key) {
                                detectVerticalDragGestures(onDragEnd = { dragAccum.value = 0f }) { _, dy ->
                                    dragAccum.value += dy
                                    if (dragAccum.value >= stepPx) {
                                        if (realIndex < queue.size - 1) { onReorder(realIndex, realIndex + 1); Haptics.tick() }
                                        dragAccum.value -= stepPx
                                    } else if (dragAccum.value <= -stepPx) {
                                        if (realIndex > 0) { onReorder(realIndex, realIndex - 1); Haptics.tick() }
                                        dragAccum.value += stepPx
                                    }
                                }
                            }, Alignment.Center) {
                            Image(painterResource(R.drawable.ic_queue_list), "拖动排序",
                                Modifier.size(22.dp),
                                colorFilter = ColorFilter.tint(Color.White.copy(0.55f)))
                        }
                    }
                }
            }
            // 公共底部控件 —— 与播放页/歌词页完全同一个结构、同一水平线
            Spacer(Modifier.height(14.dp))
            PlayerControls(playing, progress, durationMs, onTogglePlay, onPrev, onNext, onSeek,
                onLyrics = onOpenLyrics, onQueue = onDismiss,
                currentLevel = currentLevel, audioBadge = audioBadge,
                lyricsOn = false, queueOn = true)
            Spacer(Modifier.height(16.dp))
        }

        // 清除历史/播放列表确认弹窗（对齐 SP：深色卡片 + 蓝色操作）
        if (showClearConfirm) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showClearConfirm = false },
                containerColor = Color(0xFF1C1C1E),
                title = null,
                text = {
                    Text("你确定要清除历史记录吗？", color = Color.White, fontSize = 17.sp)
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        com.peace.nativeapp.player.PlayerController.clearQueue()
                        showClearConfirm = false
                    }) {
                        Text("清除历史记录", color = Color(0xFF0A84FF), fontSize = 15.sp)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { showClearConfirm = false }) {
                        Text("取消", color = Color(0xFF0A84FF), fontSize = 15.sp)
                    }
                }
            )
        }
    }
}

@Composable
private fun RoundChip(text: String) {
    Box(Modifier.height(22.dp).clip(RoundedCornerShape(percent = 50)).background(Color.White.copy(0.18f))
        .padding(horizontal = 12.dp), Alignment.Center) {
        Text(text, color = Color.White.copy(0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun ModeButton(icon: Int, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.height(48.dp).clip(RoundedCornerShape(24.dp))
        .background(if (on) Color.White else Color.White.copy(0.14f))
        .clickable { onClick() }, contentAlignment = Alignment.Center) {
        Image(painterResource(icon), null, Modifier.size(26.dp),
            colorFilter = ColorFilter.tint(if (on) Color.Black else Color.White.copy(0.85f)))
    }
}
