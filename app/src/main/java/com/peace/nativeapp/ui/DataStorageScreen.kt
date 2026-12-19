package com.peace.nativeapp.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.R
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.data.AppStorage
import com.peace.nativeapp.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/** 音频缓存上限非线性刻度（MB，末尾 0=无限制），对齐 SP。 */
private val AUDIO_CAP_VALUES = listOf(256, 512, 1024, 2048, 5120, 10240, 20480, 51200, AppStorage.CACHE_CAP_UNLIMITED_MB)
/** 图片缓存上限非线性刻度（MB，末尾 0=无限制），对齐 SP。 */
private val IMAGE_CAP_VALUES = listOf(256, 512, 1024, 2048, 5120, 10240, AppStorage.CACHE_CAP_UNLIMITED_MB)

private fun capStopIndex(values: List<Int>, mb: Int): Int {
    if (AppStorage.isUnlimitedCapMb(mb)) {
        return values.indexOfLast { AppStorage.isUnlimitedCapMb(it) }.takeIf { it >= 0 } ?: values.lastIndex
    }
    var best = 0
    var bestDiff = Int.MAX_VALUE
    values.forEachIndexed { index, v ->
        if (AppStorage.isUnlimitedCapMb(v)) return@forEachIndexed
        val diff = abs(v - mb)
        if (diff < bestDiff) { bestDiff = diff; best = index }
    }
    return best
}

private fun formatCapStop(mb: Int, unlimitedLabel: String): String = when {
    AppStorage.isUnlimitedCapMb(mb) -> unlimitedLabel
    mb >= 1024 && mb % 1024 == 0 -> "${mb / 1024} GB"
    else -> "$mb MB"
}

/**
 * 设置 > 数据与储存 —— sp 同款缓存可视化二级页。
 *
 * 顶部用量卡（分段占比条 + 图例 + 应用/用户数据/缓存/合计四行）+
 * 缓存分类（歌词/音频/图片/其它，各显示真实大小，音频/图片附"已用/上限"）+
 * 缓存上限非线性滑块（音频/图片，下次启动生效）+ 清除全部缓存。
 * 深浅模式跟随 [currentIsDark]，与液态玻璃深浅策略同源。
 */
@Composable
fun DataStorageScreen(onBack: () -> Unit) {
    val isDark = currentIsDark.value
    val bg = if (isDark) DarkBg else LightBg
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    val primary = if (isDark) Color(0xFFFF453A) else Color(0xFFFF3B30) // 红色主题（与 App 强调色一致）
    val green = Color(0xFF00D492)
    val yellow = Color(0xFFFFB900)

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val backTick = rememberTick()

    var usage by remember { mutableStateOf<AppStorage.Usage?>(null) }
    var catSizes by remember { mutableStateOf<Map<AppStorage.Category, Long>>(emptyMap()) }
    var refreshing by remember { mutableStateOf(false) }
    var showClearAll by remember { mutableStateOf(false) }
    var pendingClear by remember { mutableStateOf<AppStorage.Category?>(null) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var audioCapMb by remember { mutableStateOf(AppSettings.audioCacheCapMb) }
    var imageCapMb by remember { mutableStateOf(AppSettings.imageCacheCapMb) }

    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            refreshing = true
            val result = withContext(Dispatchers.IO) {
                val u = AppStorage.usage(ctx)
                val sizes = AppStorage.Category.values().associateWith { AppStorage.categoryBytes(ctx, it) }
                u to sizes
            }
            usage = result.first
            catSizes = result.second
            refreshing = false
        }
    }

    LaunchedEffect(Unit) { refresh() }

    fun sizeText(bytes: Long?) = bytes?.let { AppStorage.format(ctx, it) } ?: "计算中…"
    fun capText(used: Long?, capMb: Int) = used?.let {
        val capStr = if (AppStorage.isUnlimitedCapMb(capMb)) "无限制"
                     else AppStorage.format(ctx, capMb.toLong() * 1024 * 1024)
        "${AppStorage.format(ctx, it)} / $capStr"
    } ?: "计算中…"

    Box(Modifier.fillMaxSize().background(bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // 顶栏：返回 + 标题 + 刷新圆钮
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape)
                    .background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                    .clickable { backTick(); onBack() }, Alignment.Center) {
                    Image(painterResource(R.drawable.ic_back_web), "返回", Modifier.size(20.dp),
                        colorFilter = ColorFilter.tint(fg))
                }
                Spacer(Modifier.width(12.dp))
                Text("数据与储存", color = fg, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).clip(CircleShape)
                    .background(if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA))
                    .clickable { Haptics.tick(ctx); refresh() }, Alignment.Center) {
                    Image(painterResource(R.drawable.lib_sync), "刷新", Modifier.size(20.dp),
                        colorFilter = ColorFilter.tint(fg))
                }
            }

            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 40.dp)) {
                // 用量卡
                SectionLabel("存储空间用量", fg2)
                GroupCard(card) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
                        val u = usage
                        if (u != null && u.totalBytes > 0) {
                            StorageBar(u, primary, yellow, green, card)
                            Spacer(Modifier.height(12.dp))
                            StorageLegend(primary, yellow, green, fg2)
                            Spacer(Modifier.height(10.dp))
                        }
                        StorageInfoRow("应用大小", u?.let { AppStorage.format(ctx, it.appBytes) } ?: "计算中…", fg, fg2)
                        StorageInfoRow("用户数据", u?.let { AppStorage.format(ctx, it.dataBytes) } ?: "计算中…", fg, fg2)
                        StorageInfoRow("缓存", u?.let { AppStorage.format(ctx, it.cacheBytes) } ?: "计算中…", fg, fg2)
                        StorageInfoRow("合计", u?.let { AppStorage.format(ctx, it.totalBytes) } ?: "计算中…", fg, fg, true)
                    }
                }

                // 缓存分类
                SectionLabel("缓存", fg2)
                GroupCard(card) {
                    CacheLabelItem("歌词缓存", sizeText(catSizes[AppStorage.Category.LYRIC]), fg, fg2) {
                        pendingClear = AppStorage.Category.LYRIC
                    }
                    GroupDivider(card, fg2)
                    CacheLabelItem("音频缓存", capText(catSizes[AppStorage.Category.AUDIO], audioCapMb), fg, fg2) {
                        pendingClear = AppStorage.Category.AUDIO
                    }
                    GroupDivider(card, fg2)
                    CacheLabelItem("图片缓存", capText(catSizes[AppStorage.Category.IMAGE], imageCapMb), fg, fg2) {
                        pendingClear = AppStorage.Category.IMAGE
                    }
                    GroupDivider(card, fg2)
                    CacheLabelItem("其它缓存", sizeText(catSizes[AppStorage.Category.OTHER]), fg, fg2) {
                        pendingClear = AppStorage.Category.OTHER
                    }
                    GroupDivider(card, fg2)
                    CacheLabelItem("清除缓存", "", primary, fg2, isLink = true) {
                        showClearAll = true
                    }
                }

                // 缓存上限
                SectionLabel("缓存上限", fg2)
                GroupCard(card) {
                    CapSliderRow(
                        title = "音频缓存上限", icon = R.drawable.ic_back_web,
                        values = AUDIO_CAP_VALUES, currentMb = audioCapMb,
                        fg = fg, fg2 = fg2, primary = primary, card = card,
                    ) { mb -> audioCapMb = mb; AppSettings.audioCacheCapMb = mb }
                    GroupDivider(card, fg2)
                    CapSliderRow(
                        title = "图片缓存上限", icon = R.drawable.ic_back_web,
                        values = IMAGE_CAP_VALUES, currentMb = imageCapMb,
                        fg = fg, fg2 = fg2, primary = primary, card = card,
                    ) { mb -> imageCapMb = mb; AppSettings.imageCacheCapMb = mb }
                }
                Text("更改缓存上限后，下次启动 App 生效。", color = fg2, fontSize = 12.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    textAlign = TextAlign.Center)

                // 弹性占位，避免内容贴底
                Spacer(Modifier.height(24.dp))
            }
        }

        // 分类清理确认弹窗
        val pending = pendingClear
        if (pending != null) {
            val name = when (pending) {
                AppStorage.Category.AUDIO -> "音频缓存"
                AppStorage.Category.LYRIC -> "歌词缓存"
                AppStorage.Category.IMAGE -> "图片缓存"
                else -> "其它缓存"
            }
            ConfirmDialog(isDark, card, fg, fg2, primary, "清除$name", "确定清除$name 吗？此操作不可撤销。",
                onConfirm = {
                    pendingClear = null
                    scope.launch {
                        withContext(Dispatchers.IO) { AppStorage.clearCategory(ctx, pending) }
                        refresh()
                        Toast.makeText(ctx, "已清除$name", Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { pendingClear = null })
        }
        if (showClearAll) {
            ConfirmDialog(isDark, card, fg, fg2, primary, "清除缓存", "确定清除全部缓存吗？不会删除账号、设置、歌单等数据。",
                onConfirm = {
                    showClearAll = false
                    scope.launch {
                        withContext(Dispatchers.IO) { AppStorage.clearCaches(ctx) }
                        refresh()
                        Toast.makeText(ctx, "缓存已清理", Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = { showClearAll = false })
        }
    }
}

// ---------- 复用/局部组件 ----------

@Composable
private fun SectionLabel(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp))
}

@Composable
private fun GroupCard(card: Color, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)
        .clip(RoundedCornerShape(14.dp)).background(card), content = content)
}

@Composable
private fun GroupDivider(card: Color, fg2: Color) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(0.5.dp)
        .background(fg2.copy(0.18f)))
}

@Composable
private fun StorageBar(u: AppStorage.Usage, appColor: Color, dataColor: Color, cacheColor: Color, separator: Color) {
    val total = u.totalBytes.toFloat()
    var barWidthPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val minCachePx = with(density) { 8.dp.toPx() }
    Row(Modifier.fillMaxWidth().height(16.dp).clip(RoundedCornerShape(50))
        .onSizeChanged { barWidthPx = it.width }) {
        if (u.appBytes > 0) Box(Modifier.weight(u.appBytes / total).fillMaxHeight().background(appColor))
        if (u.dataBytes > 0) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(separator))
            Box(Modifier.weight(u.dataBytes / total).fillMaxHeight().background(dataColor))
        }
        if (u.cacheBytes > 0) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(separator))
            val fraction = u.cacheBytes / total
            val w = if (barWidthPx > 0 && fraction * barWidthPx < minCachePx) minCachePx / barWidthPx else fraction
            Box(Modifier.weight(w).fillMaxHeight().background(cacheColor))
        }
    }
}

@Composable
private fun StorageLegend(appColor: Color, dataColor: Color, cacheColor: Color, fg2: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        LegendItem(appColor, "应用大小", fg2); Spacer(Modifier.width(16.dp))
        LegendItem(dataColor, "用户数据", fg2); Spacer(Modifier.width(16.dp))
        LegendItem(cacheColor, "缓存", fg2)
    }
}

@Composable
private fun LegendItem(color: Color, text: String, fg2: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, color = fg2, fontSize = 13.sp)
    }
}

@Composable
private fun StorageInfoRow(label: String, value: String, fg: Color, fg2: Color, isTotal: Boolean = false) {
    Row(Modifier.height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (isTotal) fg else fg2, fontSize = 15.sp,
            modifier = Modifier.weight(1f))
        Text(value, color = fg, fontSize = 15.sp, textAlign = TextAlign.End,
            style = TextStyle(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun CacheLabelItem(
    title: String, desc: String, fg: Color, fg2: Color,
    isLink: Boolean = false, onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null
    ) { Haptics.tick(ctx); onClick() }.padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = fg, fontSize = 15.sp)
            if (desc.isNotEmpty()) Text(desc, color = fg2, fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        }
        Text("›", color = fg2, fontSize = 18.sp)
    }
}

/**
 * 缓存上限非线性滑块：标题 + 右侧红色读数 + 离散刻度点轨道 + 首/中/尾参考刻度。
 * 手势拖动/点击刻度吸附，值变即写回 AppSettings。
 */
@Composable
private fun CapSliderRow(
    title: String,
    @Suppress("UNUSED_PARAMETER") icon: Int,
    values: List<Int>,
    currentMb: Int,
    fg: Color,
    fg2: Color,
    primary: Color,
    card: Color,
    onSelect: (Int) -> Unit,
) {
    if (values.size < 2) return
    val lastIndex = values.lastIndex
    val selectedIndex = capStopIndex(values, currentMb)
    val selectedLabel = formatCapStop(values[selectedIndex], "无限制")
    val midIndex = lastIndex / 2
    val density = LocalDensity.current
    val railH = 7.dp
    val thumbW = 24.dp
    val thumbH = 30.dp

    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = fg.copy(0.92f), fontSize = 15.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(10.dp))
            AnimatedContent(targetState = selectedLabel,
                transitionSpec = { fadeIn(tween(140)) togetherWith fadeOut(tween(110)) },
                label = "cap_value") { label ->
                Text(label, color = primary, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum"))
            }
        }
        Spacer(Modifier.height(12.dp))

        // 轨道：拇指中心沿 [0, trackWidth] 精确移动；点/拖都按位置吸附到最近档
        // 关键修复：拇指中心严格 = frac*trackWidth，idx=0 时中心落在轨道最左端，256 档一定可达。
        // currentMb 用 rememberUpdatedState 读最新值：pointerInput 的 key 只依赖 values，
        // 拖动中 onSelect 更新 currentMb 不会重启手势、不中断拖动。
        val currentMbState = rememberUpdatedState(currentMb)
        var trackWidth by remember { mutableStateOf(0) }
        Box(Modifier.fillMaxWidth().height(40.dp)
            .onSizeChanged { trackWidth = it.width }
            .pointerInput(values) {
                detectTapGestures { pos ->
                    val frac = (pos.x / trackWidth.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val idx = (frac * lastIndex).roundToInt().coerceIn(0, lastIndex)
                    if (idx != capStopIndex(values, currentMbState.value)) onSelect(values[idx])
                }
            }
            .pointerInput(values) {
                detectHorizontalDragGestures { change, _ ->
                    val frac = (change.position.x / trackWidth.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val idx = (frac * lastIndex).roundToInt().coerceIn(0, lastIndex)
                    if (idx != capStopIndex(values, currentMbState.value)) onSelect(values[idx])
                }
            }) {
            val frac = selectedIndex.toFloat() / lastIndex.toFloat()
            // 灰底轨（粗、圆角）
            Box(Modifier.fillMaxWidth().height(railH).clip(RoundedCornerShape(railH / 2))
                .background(fg2.copy(0.25f)).align(Alignment.Center))
            // 红色已填充段
            Box(Modifier.width(with(density) { (trackWidth * frac).toDp() })
                .height(railH).clip(RoundedCornerShape(railH / 2)).background(primary)
                .align(Alignment.CenterStart))
            // 白色圆角拇指（SP 同款：圆角矩形 + 柔和阴影），中心对准当前档位
            val cx = with(density) { (trackWidth * frac).toDp() }
            Box(Modifier.offset(x = cx - thumbW / 2)
                .width(thumbW).height(thumbH).clip(RoundedCornerShape(7.dp))
                .shadow(4.dp, RoundedCornerShape(7.dp)).background(Color.White)
                .align(Alignment.CenterStart))
        }

        // 一排刻度小圆点（SP 同款）：当前档红色实心，其余灰色；点击任意点直选该档（含最左 256）
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth().height(14.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            values.indices.forEach { i ->
                val active = i == selectedIndex
                Box(Modifier.size(if (active) 9.dp else 6.dp).clip(CircleShape)
                    .background(if (active) primary else fg2.copy(0.4f))
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { if (!active) onSelect(values[i]) })
            }
        }

        Spacer(Modifier.height(4.dp))
        // 首 / 中 / 尾参考标签
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CapAnchor(formatCapStop(values.first(), "无限制"), selectedIndex == 0, fg,
                Modifier.weight(1f)) { onSelect(values.first()) }
            CapAnchor(formatCapStop(values[midIndex], "无限制"), selectedIndex == midIndex, fg,
                Modifier.weight(1f), TextAlign.Center) { onSelect(values[midIndex]) }
            CapAnchor(formatCapStop(values.last(), "无限制"), selectedIndex == lastIndex, fg,
                Modifier.weight(1f), TextAlign.End) { onSelect(values.last()) }
        }
    }
}

@Composable
private fun CapAnchor(label: String, active: Boolean, fg: Color, modifier: Modifier = Modifier,
                      align: TextAlign = TextAlign.Start, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val color by animateColorAsState(fg.copy(alpha = if (active) 0.9f else 0.45f), tween(150))
    Text(label, color = color, fontSize = 11.sp, textAlign = align,
        style = TextStyle(fontFeatureSettings = "tnum"),
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null
        ) { Haptics.tick(ctx); onClick() })
}

@Composable
private fun ConfirmDialog(
    isDark: Boolean, card: Color, fg: Color, fg2: Color, primary: Color,
    title: String, message: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp)
            .clip(RoundedCornerShape(20.dp)).background(card).padding(24.dp)) {
            Text(title, color = fg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(message, color = fg2, fontSize = 14.sp)
            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Text("取消", color = fg2, fontSize = 15.sp,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { onDismiss() }.padding(horizontal = 14.dp, vertical = 8.dp))
                Spacer(Modifier.width(12.dp))
                Text("确定", color = primary, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null
                    ) { onConfirm() }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
}
