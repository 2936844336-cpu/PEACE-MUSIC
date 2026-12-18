package com.peace.nativeapp.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.NeteasePlayRecord
import com.peace.nativeapp.data.NeteaseProfile
import com.peace.nativeapp.data.NeteaseProfileRepository
import com.peace.nativeapp.theme.appBg
import com.peace.nativeapp.theme.appFg
import com.peace.nativeapp.theme.appSub
import com.peace.nativeapp.theme.currentIsDark
import kotlinx.coroutines.launch

private val NPRed = Color(0xFFF52549)

/**
 * 网易云音乐账号 · 听歌报告页（1:1 对齐 Kasumi 内置同款页）。
 * 数据全部来自网易云官方公开接口，真实可验证；详见 NeteaseProfileRepository。
 */
@Composable
fun NeteaseProfilePage(
    onBack: () -> Unit,
    onPlay: (com.peace.nativeapp.data.Song) -> Unit = {},
    onLogout: () -> Unit = {}
) {
    var bundle by remember { mutableStateOf<com.peace.nativeapp.data.NeteaseProfileBundle?>(null) }
    var loading by remember { mutableStateOf(true) }
    var period by remember { mutableStateOf(0) } // 0=日 1=周 2=月 3=年
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        bundle = NeteaseProfileRepository.load()
        loading = false
    }

    Column(
        Modifier.fillMaxSize().background(appBg()).statusBarsPadding()
    ) {
        // 顶栏：返回 + 大标题
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape)
                    .background(if (currentIsDark.value) Color(0xFF2C2C2E) else Color(0xFFE8E8ED))
                    .clickable { Haptics.tick(); onBack() }, Alignment.Center
            ) {
                Image(
                    painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                    colorFilter = ColorFilter.tint(appFg())
                )
            }
            Spacer(Modifier.width(14.dp))
            Text("网易云音乐账号", color = appFg(), fontSize = 27.sp, fontWeight = FontWeight.Bold)
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().weight(1f), Alignment.Center) {
                Text("正在获取网易云账号数据…", color = appSub(), fontSize = 14.sp)
            }
            return@Column
        }

        val data = bundle
        val profile = data?.profile ?: NeteaseProfile()
        val records = data?.records.orEmpty()
        val totalSongs = data?.totalSongs?.takeIf { it > 0 } ?: records.size
        val todaySeconds = data?.todaySeconds ?: 0L
        val activeDays = data?.activeDays ?: 0
        val loggedIn = data?.loggedIn ?: false

        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ===== 账号卡 =====
            AccountCard(profile, loggedIn)

            // ===== 听歌总结 =====
            Text("听歌总结", color = appFg(), fontSize = 20.sp, fontWeight = FontWeight.Bold)

            if (!loggedIn) {
                // 未绑定/未登录网易云：提示登录，且账号卡不展示固定账号
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (currentIsDark.value) Color(0xFF2A1418) else Color(0xFFFDECEF))
                        .clickable { Haptics.click(); onLogout() }
                        .padding(20.dp), Alignment.Center
                ) {
                    Text("未登录网易云 · 点此立即登录", color = NPRed, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (records.isNotEmpty() && loggedIn) {
                SummaryCoverWall(records, totalSongs, onOpenAll = { /* 二级页由外层处理 */ })
                ListeningCalendar(period, onPeriodChange = { period = it }, records = records,
                    todaySeconds = todaySeconds, activeDays = activeDays)
                RepeatSongsCard("那些反复听的歌", records.take(3), onPlay)
                if (records.size > 3) {
                    RepeatSongsCard("其他收听歌曲", records.drop(3).take(8), onPlay)
                }
                TopArtistsCard(records)
            } else if (loggedIn) {
                Box(
                    Modifier.fillMaxWidth().height(120.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White),
                    Alignment.Center
                ) {
                    Text("暂无听歌记录", color = appSub(), fontSize = 14.sp)
                }
            }

            // ===== 退出登录 =====
            Box(
                Modifier.fillMaxWidth().height(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(if (currentIsDark.value) Color(0xFF2A1418) else Color(0xFFFDECEF))
                    .clickable { Haptics.click(); onLogout() },
                Alignment.Center
            ) {
                Text("退出登录", color = NPRed, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            }
            // 底部留白：避免退出登录按钮被常驻 dock + 迷你播放器遮挡
            Spacer(Modifier.height(110.dp))
        }
    }
}

/** 账号卡：头像 + 昵称 + 签名 + 用户ID + VIP */
@Composable
private fun AccountCard(p: NeteaseProfile, loggedIn: Boolean) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White)
            .padding(vertical = 26.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val avatarModel = p.avatar.takeIf { it.isNotEmpty() && loggedIn }?.let { ApiClient.imageUrl(it) }
        Box(Modifier.size(110.dp).clip(CircleShape).background(Color(0xFF2A2A30))) {
            if (avatarModel != null) {
                AsyncImage(
                    model = avatarModel, contentDescription = "头像",
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    contentScale = ContentScale.Crop,
                    error = painterResource(R.mipmap.ic_launcher)
                )
            } else {
                Image(
                    painterResource(R.mipmap.ic_launcher), "头像",
                    Modifier.fillMaxSize().clip(CircleShape)
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            if (loggedIn) p.nickname.ifEmpty { "网易云用户" } else "未登录网易云",
            color = appFg(), fontSize = 24.sp, fontWeight = FontWeight.Bold
        )
        if (loggedIn && p.signature.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(p.signature, color = appSub(), fontSize = 14.sp)
        }
        if (loggedIn && p.userIdText.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text("用户 ID：${p.userIdText}", color = appSub(), fontSize = 13.sp)
        }
        if (loggedIn && p.vipLabel.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(p.vipLabel, color = Color(0xFFC9A063), fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** 全部收听歌曲：5 列封面拼贴墙 + 总数 + 查看全部 */
@Composable
private fun SummaryCoverWall(
    records: List<NeteasePlayRecord>,
    totalSongs: Int,
    onOpenAll: () -> Unit
) {
    val covers = records.take(25).map { it.song.cover }
    Box(
        Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(16.dp))
            .background(if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White)
            .clickable { Haptics.tick(); onOpenAll() }
    ) {
        // 5 列封面拼贴，铺满
        Column(Modifier.fillMaxSize()) {
            repeat(5) { row ->
                Row(Modifier.fillMaxWidth().weight(1f)) {
                    repeat(5) { col ->
                        val idx = row * 5 + col
                        val c = covers.getOrNull(idx)
                        Box(Modifier.weight(1f).fillMaxHeight().padding(1.dp)) {
                            if (!c.isNullOrBlank()) {
                                AsyncImage(
                                    model = ApiClient.imageUrl(c), contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                    error = painterResource(R.mipmap.ic_launcher)
                                )
                            } else {
                                Box(Modifier.fillMaxSize().background(Color(0xFF2A2A30)))
                            }
                        }
                    }
                }
            }
        }
        // 顶部渐暗，保证白字可读
        Box(
            Modifier.fillMaxSize().background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(Color(0xAA000000), Color(0x33000000), Color(0x99000000))
                )
            )
        )
        // 标题文字
        Column(Modifier.align(Alignment.TopStart).padding(16.dp)) {
            Text("全部收听歌曲", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        // 数量 + 查看全部
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text("$totalSongs 首歌曲", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("查看全部 ›", color = Color.White.copy(0.85f), fontSize = 14.sp)
        }
    }
}

/** 听歌日历：日/周/月/年 tab + 日期切换 + 时长 + 柱状图 + 已听天数 */
@Composable
private fun ListeningCalendar(
    period: Int,
    onPeriodChange: (Int) -> Unit,
    records: List<NeteasePlayRecord>,
    todaySeconds: Long,
    activeDays: Int
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White)
            .padding(16.dp)
    ) {
        // tab
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFE9E9EE))
                .padding(4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            listOf("日", "周", "月", "年").forEachIndexed { i, label ->
                Box(
                    Modifier.weight(1f).height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (period == i) (if (currentIsDark.value) Color(0xFF48484E) else Color.White) else Color.Transparent)
                        .clickable { Haptics.tick(); onPeriodChange(i) },
                    Alignment.Center
                ) {
                    Text(label, color = appFg(), fontSize = 15.sp,
                        fontWeight = if (period == i) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        // 日期区间
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text("‹", color = appSub(), fontSize = 20.sp)
            Spacer(Modifier.width(12.dp))
            val range = when (period) {
                0 -> "今日"
                1 -> "最近 7 天"
                2 -> "本月"
                else -> "今年"
            }
            Text(range, color = appFg(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(12.dp))
            Text("›", color = appSub(), fontSize = 20.sp)
        }
        Spacer(Modifier.height(20.dp))
        // 真实听歌时长（来自本地累计，Kasumi 同款本地统计口径）
        Text(
            com.peace.nativeapp.data.ListenTimeTracker.format(todaySeconds),
            color = appFg(), fontSize = 40.sp, fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text("今日听歌时长（本机真实统计）", color = appSub(), fontSize = 13.sp)
        Spacer(Modifier.height(28.dp))
        // 真实数据柱状图：以今日听歌秒数相对 1 小时的高度画柱（真实值，不编造分布）
        val ratio = (todaySeconds.coerceAtLeast(0) / 3600f).coerceIn(0.02f, 1f)
        val barLabel = when (period) {
            0 -> "今日"
            1 -> "本周"
            2 -> "本月"
            else -> "今年"
        }
        Row(
            Modifier.fillMaxWidth().height(150.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.Center
        ) {
            Box(
                Modifier.width(48.dp).height((150 * ratio).dp)
                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                    .background(NPRed)
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Text(barLabel, color = appSub(), fontSize = 11.sp)
        }
        Spacer(Modifier.height(16.dp))
        Text("已听 $activeDays 天（本机真实统计）", color = appSub(), fontSize = 13.sp)
    }
}

/** 反复听的歌 / 其他收听歌曲：首条大卡 + 后续列表行 */
@Composable
private fun RepeatSongsCard(
    heading: String,
    items: List<NeteasePlayRecord>,
    onPlay: (com.peace.nativeapp.data.Song) -> Unit
) {
    if (items.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White)
            .padding(16.dp)
    ) {
        Text(heading, color = appSub(), fontSize = 14.sp)
        Spacer(Modifier.height(14.dp))
        items.forEachIndexed { idx, rec ->
            val metric = if (rec.playCount > 0) "${rec.playCount} 次" else "指数 ${rec.score}"
            if (idx == 0) {
                // 首条大卡
                Row(
                    Modifier.fillMaxWidth().clickable { onPlay(rec.song) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverBox(rec.song.cover, 72.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(metric, color = NPRed, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(rec.song.name, color = appFg(), fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Spacer(Modifier.height(3.dp))
                        Text(rec.song.artistText, color = appSub(), fontSize = 13.sp, maxLines = 1)
                    }
                    Text(metric, color = appSub(), fontSize = 13.sp)
                }
            } else {
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(if (currentIsDark.value) Color(0xFF333338) else Color(0xFFE5E5EA)))
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth().clickable { onPlay(rec.song) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CoverBox(rec.song.cover, 52.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(rec.song.name, color = appFg(), fontSize = 15.sp, maxLines = 1)
                        Spacer(Modifier.height(3.dp))
                        Text(rec.song.artistText, color = appSub(), fontSize = 12.sp, maxLines = 1)
                    }
                    Text(metric, color = appSub(), fontSize = 13.sp)
                }
            }
        }
    }
}

/** 常听的歌手：从真实听歌记录按歌手聚合 */
@Composable
private fun TopArtistsCard(records: List<NeteasePlayRecord>) {
    val artistCount = records.map { it.song.artists.firstOrNull().orEmpty() }
        .filter { it.isNotBlank() }
        .groupingBy { it }.eachCount()
        .toList().sortedByDescending { it.second }.take(3)
    if (artistCount.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White)
            .padding(16.dp)
    ) {
        Text("常听的歌手", color = appSub(), fontSize = 14.sp)
        Spacer(Modifier.height(14.dp))
        artistCount.forEachIndexed { i, (name, cnt) ->
            if (i > 0) Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("%02d".format(i + 1), color = NPRed, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, color = appFg(), fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    Text("听过 $cnt 首", color = appSub(), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CoverBox(cover: String, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A30))) {
        if (cover.isNotBlank()) {
            AsyncImage(
                model = ApiClient.imageUrl(cover), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                error = painterResource(R.mipmap.ic_launcher)
            )
        }
    }
}
