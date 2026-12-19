package com.peace.nativeapp.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.peace.nativeapp.R
import com.peace.nativeapp.player.EqEngine

// 玻璃菜单配色：随全局深色主题切换（原为写死浅色，导致深色模式下菜单仍是白的）。
private fun glassSurface(): Color = if (com.peace.nativeapp.theme.currentIsDark.value) Color(0xFF2C2C2E) else Color(0xFFE8E8ED)
private fun glassFg(): Color = if (com.peace.nativeapp.theme.currentIsDark.value) Color.White else Color(0xFF1A1A1A)
val GLASS_ACCENT = Color(0xFF0A84FF)

/**
 * 音质档位（统一 key，显示名与平台无关）。
 * 各平台实际 level 不同：NCM=standard/exhigh/lossless/hires/jymaster/atmos，
 * QQ=128/320/flac/hires/jymaster/atmos。存 key，请求时按平台转换。
 */
data class QualityOption(val key: String, val name: String, val sub: String, val tag: String = "") {
    fun levelFor(platform: String): String = when (key) {
        "standard" -> if (platform == "qq") "128" else "standard"
        "high" -> if (platform == "qq") "320" else "exhigh"
        "lossless" -> if (platform == "qq") "flac" else "lossless"
        "hires" -> "hires"
        "master" -> "jymaster"
        "atmos" -> "atmos"
        else -> key
    }
}

val QUALITY_OPTIONS = listOf(
    QualityOption("standard", "标准", "MP3 · 128k"),
    QualityOption("high", "高品", "MP3 · 320k"),
    QualityOption("lossless", "无损", "FLAC · 真无损"),
    QualityOption("hires", "Hi-Res", "FLAC · 高解析"),
    QualityOption("master", "超清母带", "FLAC · 至臻母带", "母带"),
    QualityOption("atmos", "沉浸环绕声", "FLAC · 全景声"),
)

fun qualityShortName(key: String): String =
    QUALITY_OPTIONS.firstOrNull { it.key == key }?.name ?: "无损"

/**
 * 音质降级顺序：从目标档位开始，逐级向下回退，直到找到有音源的档位。
 * 超清母带 → 高解析 → 无损 → 高品 → 标准。
 * 沉浸环绕声(atmos)较特殊，失败后回退到无损体系。
 */
fun qualityFallbackOrder(key: String): List<String> {
    val chain = listOf("master", "hires", "lossless", "high", "standard")
    val start = if (key == "atmos") "master" else key
    val idx = chain.indexOf(start).coerceAtLeast(0)
    return chain.drop(idx).ifEmpty { chain }
}

/** 把统一档位 key 转成指定平台的实际 level（请求服务器用） */
fun qualityLevelFor(key: String, platform: String): String =
    QUALITY_OPTIONS.firstOrNull { it.key == key }?.levelFor(platform)
        ?: if (platform == "qq") "flac" else "lossless"

/** 磨砂毛玻璃卡片：半透明磨砂面 + 亚光细边 + 柔和投影（去液态玻璃廉价感）。 */
private fun Modifier.glassCard(width: Int = 268): Modifier = this
    .width(width.dp)
    .shadow(elevation = 18.dp, shape = RoundedCornerShape(25.dp),
        ambientColor = Color.Black.copy(0.28f), spotColor = Color.Black.copy(0.22f))
    .clip(RoundedCornerShape(25.dp))
    .background(glassSurface().copy(0.76f))
    .border(0.75.dp, glassFg().copy(0.10f), RoundedCornerShape(25.dp))

/**
 * iOS 磨砂玻璃弹窗外壳：遮罩 + 弹簧进入 + 点外部关闭。
 * 内容由调用方给（主菜单/子菜单），支持级联层叠。
 */
@Composable
private fun GlassDialogShell(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    // 关键：从 false→true 的真实状态过渡才会播放进入动画；原来恒 true 直接显示终态，没有动画。
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val transition = updateTransition(targetState = entered, label = "glass")
    val scale by transition.animateFloat(
        transitionSpec = { spring(dampingRatio = 0.78f, stiffness = 240f) }, label = "scale") { if (it) 1f else 0.84f }
    val alpha by transition.animateFloat(
        transitionSpec = { tween(220, easing = FastOutSlowInEasing) }, label = "alpha") { if (it) 1f else 0f }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(0.34f * alpha))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.alpha(alpha).scale(scale), content = content)
        }
    }
}

/** 卡片顶部 grip 横条 */
@Composable
private fun Grip() {
    Box(
        Modifier.size(width = 38.dp, height = 5.dp).clip(RoundedCornerShape(3.dp))
            .background(glassFg().copy(0.2f))
    )
}

/**
 * 通用磨砂菜单行：左侧图标 + 标题 + 右侧值/箭头；选中打勾。
 * Sonify LiquidDropdownRow 视觉：17dp 圆角高亮、15.6sp Medium。
 */
@Composable
fun GlassRow(
    text: String,
    sub: String = "",
    tag: String = "",
    selected: Boolean = false,
    iconRes: Int? = null,
    value: String = "",
    chevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (selected) Color.White.copy(0.6f) else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Image(painterResource(iconRes), null, Modifier.size(20.dp),
                colorFilter = ColorFilter.tint(glassFg().copy(0.85f)))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, color = glassFg(), fontSize = 15.6.sp, fontWeight = FontWeight.Medium)
                if (tag.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFFE8C34A))
                        .padding(horizontal = 5.dp, vertical = 1.dp)) {
                        Text(tag, color = Color(0xFF614A00), fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (sub.isNotEmpty()) Text(sub, color = glassFg().copy(0.5f), fontSize = 11.5.sp)
        }
        if (value.isNotEmpty()) Text(value, color = glassFg().copy(0.5f), fontSize = 12.5.sp)
        if (chevron) {
            Spacer(Modifier.width(3.dp))
            Text("›", color = glassFg().copy(0.4f), fontSize = 18.sp)
        }
        if (selected) {
            Image(painterResource(R.drawable.ic_checkmark), null, Modifier.size(20.dp),
                colorFilter = ColorFilter.tint(GLASS_ACCENT))
        }
    }
}

/**
 * 列表底部渐隐：让最后一行文字自然淡出露半行，诱导下滑。
 * 关键修复：旧实现用「卡片底色」rect 盖在文字上，等于把底部刷成一块纯色（用户看到的黑影），
 * 文字被完全盖死。新实现改用 DstIn 遮罩，把「已绘制的文字本身」按 alpha 渐隐，
 * 不叠加任何色块——底部半行文字真实可见、逐渐变淡，而不是一块死黑。
 */
private fun Modifier.bottomFade(@Suppress("UNUSED_PARAMETER") surface: Color, threshold: Float = 0.72f): Modifier =
    this.drawWithContent {
        drawContent()
        // DstIn：用渐变的 alpha 去乘已有内容，底部内容逐渐透明，不产生任何纯色块
        drawRect(
            brush = Brush.verticalGradient(
                0f to Color.White,
                threshold to Color.White,
                1f to Color.Transparent,
                startY = 0f, endY = size.height),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/** 可滚动的子菜单列表（带底部渐隐露半行） */
@Composable
private fun ScrollRows(maxRows: Int, rowH: Int, content: @Composable ColumnScope.() -> Unit) {
    Box(
        Modifier.height((maxRows * rowH - rowH / 2).dp).fillMaxWidth().bottomFade(glassSurface())
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), content = content)
    }
}

// ==================== 音质选择（独立弹窗，从胶囊点击） ====================
@Composable
fun QualityMenuCard(currentLevel: String, onSelect: (QualityOption) -> Unit, onDismiss: () -> Unit) {
    GlassDialogShell(onDismiss) {
        // 更长更窄：宽度 232dp；去掉顶部横条；固定 5 行高度、超出可滚动，
        // 底部不裁半行、不留渐隐，只保留卡片本身的阴影。
        Column(Modifier.glassCard(width = 232).padding(vertical = 12.dp)) {
            Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(20.dp))) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    QUALITY_OPTIONS.forEach { opt ->
                        GlassRow(text = opt.name, sub = opt.sub, tag = opt.tag,
                            selected = opt.key == currentLevel) { onSelect(opt) }
                    }
                }
            }
        }
    }
}

// ==================== 播放页三点主菜单（SP 锚点定位 + 级联二级） ====================
sealed interface PlayMenu {
    data object Main : PlayMenu
    data object Speed : PlayMenu
    data object Sleep : PlayMenu
    data object Eq : PlayMenu
    data object LyricSize : PlayMenu
}

/**
 * SP 同款三点菜单：从右上角三点按钮位置向下展开（锚点定位 + spring 变形），
 * 不是屏幕居中。子菜单覆盖在主菜单上方，主菜单底部露出对应行。
 */
@Composable
fun PlayerMoreMenu(
    currentLevel: String,
    lyricSize: Int,
    speed: Float,
    sleepMinutes: Int,
    eqPreset: String,
    onQuality: () -> Unit,
    onLyricSize: (Int) -> Unit,
    onSpeed: (Float) -> Unit,
    onSleep: (Int) -> Unit,
    onSleepAfterSong: (Boolean) -> Unit,
    onEq: (String) -> Unit,
    onArtist: () -> Unit,
    onAlbum: () -> Unit,
    onAddPlaylist: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
    showDownload: Boolean = false,
    menuBgColor: Color? = null,
) {
    var sub by remember { mutableStateOf<PlayMenu>(PlayMenu.Main) }

    // 锚点定位弹窗：整屏遮罩 + 右上角对齐的菜单卡片
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true, decorFitsSystemWindows = false),
    ) {
        // 磨砂底：Dialog 是独立 window 录制不到播放页本身，用取色渐变模拟 SP 的毛玻璃背板，
        // 菜单卡片半透明叠在其上，透出的就是"糊掉的封面色"，观感接近 SP 的磨砂菜单。
        val frostedBg: Modifier = if (menuBgColor != null) {
            Modifier.background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(menuBgColor.copy(0.55f), menuBgColor.copy(0.30f), Color.Black.copy(0.45f))))
        } else Modifier
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(0.34f))
                .then(frostedBg)
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        ) {
            // 关键修复：从 false→true 的真实过渡才会播放动画；原来恒 true 直接显示终态，用户看不到任何动画。
            var entered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { entered = true }
            val transition = updateTransition(targetState = entered, label = "menuEnter")
            // SP/iOS 锚点定位展开：以右上角三点按钮为轴 scale 展开 + 从上方滑入 + 渐显，带回弹。
            val scale by transition.animateFloat(
                transitionSpec = { spring(dampingRatio = 0.72f, stiffness = 300f) }, label = "s") { if (it) 1f else 0.62f }
            val alpha by transition.animateFloat(
                transitionSpec = { tween(200, easing = FastOutSlowInEasing) }, label = "a") { if (it) 1f else 0f }
            val slide by transition.animateFloat(
                transitionSpec = { spring(dampingRatio = 0.68f, stiffness = 320f) }, label = "y") { if (it) 0f else 1f }

            val menuModifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 150.dp, end = 14.dp)
                .width(206.dp)
                .alpha(alpha)
                .graphicsLayer {
                    // 以右上角（三点按钮）为锚点展开，不是屏幕中心 —— 就是 SP 的"定位动画"
                    transformOrigin = TransformOrigin(1f, 0f)
                    scaleX = scale
                    scaleY = scale
                    translationY = slide * (-28f)
                }
                .shadow(elevation = 22.dp, shape = RoundedCornerShape(26.dp),
                    ambientColor = Color.Black.copy(0.34f), spotColor = Color.Black.copy(0.28f))
                .clip(RoundedCornerShape(26.dp))
                // 磨砂面：半透明基底 + 顶部高光渐变，透出后面的取色模糊层
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(
                    listOf(glassSurface().copy(0.86f), glassSurface().copy(0.72f))))
                .border(0.75.dp, glassFg().copy(0.16f), RoundedCornerShape(26.dp))

            // 主菜单卡片
            Column(menuModifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // 按用户画框：菜单收窄、收短到约 6 行高度，超出的项仍可上下滚动收纳。
                // 关键：只设固定高度 + verticalScroll，不加 bottomFade 渐隐遮罩，
                // 这样底部绝不会出现黑影/阴影边框；滚动到底即可看全后面几项。
                Column(Modifier.fillMaxWidth().height(288.dp).verticalScroll(rememberScrollState())) {
                    MenuRow(iconRes = R.drawable.lib_artist, text = "前往艺人", enterOrder = 0, onClick = onArtist)
                    MenuRow(iconRes = R.drawable.lib_album, text = "前往该歌曲专辑", enterOrder = 1, onClick = onAlbum)
                    MenuRow(iconRes = R.drawable.ic_star, text = "添加到资料库", enterOrder = 2, onClick = onAddPlaylist)
                    MenuRow(iconRes = R.drawable.menu_share, text = "分享歌曲", enterOrder = 3, onClick = onShare)
                    if (showDownload) MenuRow(iconRes = R.drawable.menu_download, text = "下载歌曲", enterOrder = 4, onClick = onDownload)
                    MenuRow(iconRes = R.drawable.menu_quality, text = "音质", enterOrder = 5,
                        value = qualityShortName(currentLevel) + " ›", onClick = onQuality)
                    MenuRow(iconRes = R.drawable.menu_sfx, text = "音效", enterOrder = 6,
                        value = EqEngine.presetName(eqPreset) + " ›") { sub = PlayMenu.Eq }
                    MenuRow(iconRes = R.drawable.menu_lyric, text = "歌词字号", enterOrder = 7, value = "${lyricSize} ›") { sub = PlayMenu.LyricSize }
                    MenuRow(iconRes = R.drawable.menu_speed, text = "倍速播放", enterOrder = 8, value = "${speed}x ›") { sub = PlayMenu.Speed }
                    MenuRow(iconRes = R.drawable.menu_sleep, text = "定时关闭",
                        value = (if (sleepMinutes > 0) "${sleepMinutes}分钟" else "关闭") + " ›") { sub = PlayMenu.Sleep }
                }
            }

            // 子菜单卡片：覆盖在主菜单上方偏上，主菜单底部露出对应行
            if (sub != PlayMenu.Main) {
                Column(
                    Modifier.align(Alignment.TopEnd).padding(top = 122.dp, end = 14.dp)
                        .width(206.dp).alpha(alpha).scale(scale)
                        .clip(RoundedCornerShape(24.dp)).background(glassSurface().copy(0.80f))
                        .border(0.75.dp, glassFg().copy(0.10f), RoundedCornerShape(24.dp))
                        .padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (sub) {
                        PlayMenu.Speed -> ScrollRows(4, 52) {
                            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f).forEach { s ->
                                MenuRow(text = "${s}x", selected = kotlin.math.abs(s - speed) < 0.01f) {
                                    onSpeed(s); onDismiss()
                                }
                            }
                        }
                        PlayMenu.Eq -> ScrollRows(4, 50) {
                            MenuRow(text = "原音", selected = eqPreset == "原音") { onEq("原音"); onDismiss() }
                            EqEngine.presetNames().filter { it.first != "原音" }.forEach { (id, name) ->
                                MenuRow(text = name, selected = id == eqPreset) { onEq(id); onDismiss() }
                            }
                        }
                        PlayMenu.LyricSize -> {
                            // 用局部 state 承载拖动，只有松手才提交给 VM，避免拖动过程中
                            // 每帧 _lyricSize 更新→全局重组→本 Dialog 重建导致手势中断/控件失效
                            var localSize by remember(lyricSize) { mutableIntStateOf(lyricSize) }
                            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
                                Text("歌词字号  ${localSize}sp", color = glassFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(8.dp))
                                androidx.compose.material3.Slider(
                                    value = localSize.toFloat(),
                                    onValueChange = { localSize = it.toInt() },
                                    onValueChangeFinished = { onLyricSize(localSize) },
                                    valueRange = 16f..40f,
                                    colors = androidx.compose.material3.SliderDefaults.colors(
                                        activeTrackColor = GLASS_ACCENT, thumbColor = GLASS_ACCENT))
                            }
                        }
                        PlayMenu.Sleep -> Column(Modifier.fillMaxWidth()) {
                            var custom by remember { mutableIntStateOf(if (sleepMinutes in 1..240) sleepMinutes else 30) }
                            Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("自定义", color = glassFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    Text("${custom} 分钟", color = glassFg().copy(0.6f), fontSize = 13.sp)
                                }
                                androidx.compose.material3.Slider(
                                    value = custom.toFloat(), onValueChange = { custom = it.toInt() },
                                    valueRange = 1f..240f,
                                    colors = androidx.compose.material3.SliderDefaults.colors(
                                        activeTrackColor = glassFg(), thumbColor = glassFg()))
                                Row(Modifier.fillMaxWidth().clickable { onSleep(custom); onDismiss() }.padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("应用自定义", color = GLASS_ACCENT, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    Text("›", color = glassFg().copy(0.4f), fontSize = 18.sp)
                                }
                                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("播完当前歌曲后暂停", color = glassFg(), fontSize = 14.sp)
                                    var after by remember { mutableStateOf(com.peace.nativeapp.data.AppSettings.sleepAfterSong) }
                                    Switch(checked = after, onCheckedChange = {
                                        after = it; com.peace.nativeapp.data.AppSettings.sleepAfterSong = it; onSleepAfterSong(it)
                                    }, colors = SwitchDefaults.colors(checkedTrackColor = GLASS_ACCENT))
                                }
                            }
                            ScrollRows(3, 48) {
                                listOf(0, 5, 10, 15, 30, 45, 60).forEach { m ->
                                    MenuRow(text = if (m == 0) "关闭" else "$m 分钟", selected = m == sleepMinutes) {
                                        onSleep(m); onDismiss()
                                    }
                                }
                            }
                        }
                        PlayMenu.Main -> Unit
                    }
                    Spacer(Modifier.height(4.dp))
                    MenuRow(text = "‹ 返回") { sub = PlayMenu.Main }
                }
            }
        }
    }
}

/** 菜单行（SP 风格：图标 + 文字 + 右侧值 + 选中勾） */
@Composable
private fun MenuRow(
    iconRes: Int? = null, text: String, value: String = "", selected: Boolean = false,
    enterOrder: Int = 0, onClick: () -> Unit,
) {
    // 按压反馈：按下时轻微缩小 + 加深高亮（SP 的 Q 弹手感）。
    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 600f), label = "rowPress"
    )
    // SP/iOS 菜单项依次滑入：每行按 enterOrder 延迟，从上方轻微滑入 + 渐显。
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (enterOrder > 0) kotlinx.coroutines.delay(enterOrder * 26L)
        entered = true
    }
    val entry by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 300f), label = "rowEnter"
    )
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)
            .graphicsLayer {
                scaleX = pressScale; scaleY = pressScale
                alpha = entry
                translationY = (1f - entry) * -14f
            }
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (pressed) glassFg().copy(0.14f)
                else if (selected) Color.White.copy(0.6f) else Color.Transparent
            )
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        val consumed = tryAwaitRelease()
                        pressed = false
                        if (consumed) onClick()
                    }
                )
            }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Image(painterResource(iconRes), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(glassFg().copy(0.85f)))
            Spacer(Modifier.width(12.dp))
        }
        Text(text, color = glassFg(), fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, color = glassFg().copy(0.5f), fontSize = 12.5.sp)
        if (selected) Image(painterResource(R.drawable.ic_checkmark), null, Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(GLASS_ACCENT))
    }
}

/**
 * 点击歌手名弹出的入口卡片（对齐网页版）：深色磨砂底部卡片，
 * 两项「前往艺人 / 前往专辑」，各带缩略图 + 名称 + 右箭头。
 */
@Composable
fun ArtistEntrySheet(
    artist: String,
    album: String,
    artistCover: String? = null,
    albumCover: String? = null,
    onArtist: () -> Unit,
    onAlbum: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = true, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(0.34f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } }
        ) {
            val sheetShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .clip(sheetShape)
                    .background(if (com.peace.nativeapp.theme.currentIsDark.value)
                        Color(0xFF2C2C2E).copy(0.96f) else Color(0xFFF2F2F7).copy(0.96f))
                    .padding(horizontal = 18.dp, vertical = 12.dp)
                    .padding(bottom = 22.dp)
            ) {
                Spacer(Modifier.height(10.dp))
                ArtistEntryRow(artistCover, "前往艺人", artist, onArtist)
                Spacer(Modifier.height(8.dp))
                ArtistEntryRow(albumCover, "前往专辑", album, onAlbum)
            }
        }
    }
}

@Composable
private fun ArtistEntryRow(cover: String?, title: String, sub: String, onClick: () -> Unit) {
    val fg = if (com.peace.nativeapp.theme.currentIsDark.value) Color.White else Color(0xFF1A1A1A)
    val sub2 = if (com.peace.nativeapp.theme.currentIsDark.value) Color.White.copy(0.5f) else Color(0xFF6E6E73)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (com.peace.nativeapp.theme.currentIsDark.value) Color.White.copy(0.07f) else Color.Black.copy(0.04f))
            .clickable { onClick() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val model = if (!cover.isNullOrEmpty()) com.peace.nativeapp.data.ApiClient.imageUrl(cover) else null
        coil.compose.AsyncImage(
            model = model, contentDescription = null,
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                .background(fg.copy(0.08f)),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher), error = painterResource(R.mipmap.ic_launcher))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = fg, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(sub, color = sub2, fontSize = 13.sp, maxLines = 1)
        }
        Image(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp),
            colorFilter = ColorFilter.tint(sub2))
    }
}
// ==================== 歌词显示二级菜单（发音/翻译/字号，实时切换） ====================
// 参照 Sonify/anra：点左下角翻译按钮弹出，「隐藏发音/显示发音」「隐藏翻译/显示翻译」
// 文案随开关状态实时变化，选中带勾；下方歌词大小五档单选。
// 字号档位（sp）：极小 / 小 / 常规 / 大 / 极大。

/** 把字号值归一到最接近的档位索引（0极小..4极大），供菜单勾选 */
fun lyricSizeTier(size: Int): Int = when {
    size <= 19 -> 0
    size <= 23 -> 1
    size <= 27 -> 2
    size <= 31 -> 3
    else -> 4
}

private val LYRIC_SIZE_TIERS = listOf("极小" to 17, "小" to 21, "常规" to 25, "大" to 29, "极大" to 34)

/**
 * 歌词显示二级菜单。showPhonetic/showTranslation 为当前开关，
 * 回调 onTogglePhonetic/onToggleTranslation/onLyricSize 修改后由调用方写回 AppSettings（持久化 + 实时联动歌词）。
 */
@Composable
fun LyricDisplayMenu(
    showPhonetic: Boolean,
    showTranslation: Boolean,
    lyricSize: Int,
    onTogglePhonetic: () -> Unit,
    onToggleTranslation: () -> Unit,
    onLyricSize: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    GlassDialogShell(onDismiss) {
        Column(
            Modifier.glassCard(width = 250).padding(vertical = 14.dp)
        ) {
            // 顶部 grip（对齐系统卡片）
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Grip() }
            Spacer(Modifier.height(8.dp))

            // 发音开关：开启时文案「隐藏发音」并打勾，关闭时「显示发音」
            GlassRow(
                text = if (showPhonetic) "隐藏发音" else "显示发音",
                selected = showPhonetic,
            ) { onTogglePhonetic() }
            // 翻译开关：开启时文案「隐藏翻译」并打勾，关闭时「显示翻译」
            GlassRow(
                text = if (showTranslation) "隐藏翻译" else "显示翻译",
                selected = showTranslation,
            ) { onToggleTranslation() }

            // 分隔线 + 小标题
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 9.dp)
                .height(1.dp).background(glassFg().copy(0.14f)))
            Text("歌词大小", color = glassFg().copy(0.55f), fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 2.dp))
            Spacer(Modifier.height(2.dp))

            val tier = lyricSizeTier(lyricSize)
            LYRIC_SIZE_TIERS.forEachIndexed { idx, (label, sp) ->
                GlassRow(text = label, selected = idx == tier) {
                    onLyricSize(sp)
                }
            }
        }
    }
}
