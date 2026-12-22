package com.peace.nativeapp.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.peace.nativeapp.R
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.theme.*

private val ModeAccent = Color(0xFFFF3B30)

/**
 * 用户界面（SP 同款可视化深浅切换页）。
 *
 * - 顶部两张迷你手机预览图（浅色/深色），用 Canvas 即时绘制，选中项下方显示红色对勾圆点；
 * - 「自动跟随系统」开关打开时两张图变淡并禁点，选中态跟随系统当前模式；
 * - 取值沿用 PEACE 的 AppSettings.themeMode："跟随系统" / "深色" / "浅色"，切换后 refreshTheme() 立即生效；
 * - 外观细节（苹方字体 / 液态玻璃）一并收纳进来，让主设置页更干净（聚合收纳）。
 */
@Composable
fun UserInterfacePage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val isDark = currentIsDark.value
    val bg = if (isDark) DarkBg else LightBg
    val card = if (isDark) Color(0xFF1C1C1E) else Color.White
    val fg = if (isDark) Color.White else Color(0xFF1A1A1A)
    val fg2 = if (isDark) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
    val chip = if (isDark) Color(0xFF2A2A30) else Color(0xFFE5E5EA)
    val divider = if (isDark) Color(0xFF2C2C2E) else Color(0xFFECECF0)
    val systemDark = isSystemInDarkTheme()

    var themeMode by remember { mutableStateOf(AppSettings.themeMode) }
    var useSystemFont by remember { mutableStateOf(AppSettings.useSystemFont) }
    var liquid by remember { mutableStateOf(AppSettings.liquidGlass) }
    var flowBg by remember { mutableStateOf(AppSettings.flowBackground) }

    fun applyMode(mode: String) {
        themeMode = mode
        AppSettings.themeMode = mode
        refreshTheme()
    }

    Column(Modifier.fillMaxSize().background(bg).statusBarsPadding()) {
        // SP 风格：圆形返回按钮
        Box(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                .size(40.dp).clip(CircleShape).background(chip)
                .clickable { Haptics.tick(ctx); onBack() },
            Alignment.Center
        ) {
            Image(
                painterResource(R.drawable.ic_back_web), "返回", Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(fg)
            )
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp)
        ) {
            // SP 风格大标题
            Text(
                "用户界面", color = fg, fontSize = 34.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )

            // 主题卡：深浅可视化 + 自动跟随系统
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(18.dp)).background(card)
            ) {
                ColorModeOptions(
                    currentProvider = { themeMode },
                    systemDark = systemDark,
                    fg = fg, fg2 = fg2,
                    onPick = { mode -> Haptics.click(ctx); applyMode(mode) }
                )
                Spacer(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(0.5.dp).background(divider))
                SwitchRow(
                    name = "自动跟随系统",
                    checked = themeMode == "跟随系统",
                    fg = fg, fg2 = fg2
                ) {
                    Haptics.click(ctx)
                    if (themeMode == "跟随系统") {
                        applyMode(if (systemDark) "深色" else "浅色")
                    } else {
                        applyMode("跟随系统")
                    }
                }
            }

            // 外观细节收纳到本页，主设置页只留一个入口
            Text(
                "显示与材质", color = fg2, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp)
            )
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(18.dp)).background(card)
            ) {
                SwitchRow(
                    name = "苹方字体（内置）",
                    sub = "开=苹方+日文假名适配，关=系统默认字体",
                    checked = !useSystemFont,
                    fg = fg, fg2 = fg2
                ) {
                    useSystemFont = !useSystemFont
                    AppSettings.useSystemFont = useSystemFont
                    refreshTheme()
                }
                Spacer(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(0.5.dp).background(divider))
                SwitchRow(
                    name = "液态玻璃效果",
                    sub = "折射背后内容，关闭则为混色磨砂",
                    checked = liquid,
                    fg = fg, fg2 = fg2
                ) {
                    liquid = !liquid
                    AppSettings.liquidGlass = liquid
                    refreshTheme()
                }
                Spacer(Modifier.fillMaxWidth().padding(horizontal = 18.dp).height(0.5.dp).background(divider))
                SwitchRow(
                    name = "流光动态背景",
                    sub = "播放页封面流动渐变，关闭则静止显示封面（更省电）",
                    checked = flowBg,
                    fg = fg, fg2 = fg2
                ) {
                    flowBg = !flowBg
                    AppSettings.flowBackground = flowBg
                    Haptics.click(ctx)
                }
            }

            // 桌面图标：SP 同款 App 内选图标（黑色 Apple Music / 原白底黑音符）
            Text(
                "桌面图标", color = fg2, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp)
            )
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(18.dp)).background(card)
            ) {
                LauncherIconOptions(fg = fg, fg2 = fg2) { key ->
                    Haptics.click(ctx)
                    com.peace.nativeapp.data.LauncherIconManager.switch(ctx, key)
                }
            }
            Text(
                "切换后桌面图标会重新生成，个别机型需回到桌面或重启生效",
                color = fg2, fontSize = 11.sp,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp).padding(top = 8.dp)
            )
        }
    }
}

/** 桌面图标选择：黑色 Apple / 原图标 / 白色 Apple / 粉Apple / 粉Apple暗色 / 经典白 / 经典黑，选中下方红色对勾。 */
@Composable
private fun LauncherIconOptions(fg: Color, fg2: Color, onPick: (String) -> Unit) {
    val ctx = LocalContext.current
    var current by remember { mutableStateOf(com.peace.nativeapp.data.LauncherIconManager.current(ctx)) }
    val options = listOf(
        Triple("black", "黑色 Apple", R.drawable.ic_preview_black),
        Triple("original", "原图标", R.drawable.ic_preview_original),
        Triple("white", "白色 Apple", R.drawable.ic_preview_original),
        Triple("pink", "粉Apple", R.drawable.ic_preview_pink),
        Triple("pink_dark", "粉Apple暗色", R.drawable.ic_preview_pink_dark),
        Triple("classic_white", "经典白", R.drawable.ic_preview_classic_white),
        Triple("classic_black", "经典黑", R.drawable.ic_preview_classic_black),
    )
    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
        options.chunked(4).forEach { rowItems ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowItems.forEach { (key, label, iconRes) ->
                    IconChoice(
                        key = key, label = label, selected = current == key,
                        iconRes = iconRes, fg = fg, fg2 = fg2
                    ) { k -> current = k; onPick(k) }
                }
            }
        }
    }
}

@Composable
private fun IconChoice(
    key: String, label: String, selected: Boolean, iconRes: Int,
    fg: Color, fg2: Color, onPick: (String) -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(role = Role.RadioButton) { onPick(key) },
    ) {
        Image(
            painterResource(iconRes), label,
            Modifier.size(78.dp).clip(RoundedCornerShape(18.dp))
        )
        Spacer(Modifier.height(12.dp))
        Text(label, color = if (selected) fg else fg2, fontSize = 13.sp, maxLines = 1)
        Spacer(Modifier.height(10.dp))
        ModeRadioDot(selected = selected)
    }
}

/** 深浅二选一：两张迷你手机预览 + 选中对勾，自动模式下变淡并禁点。 */
@Composable
private fun ColorModeOptions(
    currentProvider: () -> String,
    systemDark: Boolean,
    fg: Color, fg2: Color,
    onPick: (String) -> Unit,
) {
    val mode = currentProvider()
    val isAuto = mode == "跟随系统"
    val effectiveLight = when (mode) {
        "深色" -> false
        "浅色" -> true
        else -> !systemDark
    }
    val alpha by animateFloatAsState(
        targetValue = if (isAuto) 0.55f else 1f,
        animationSpec = tween(200),
        label = "colorModeAlpha"
    )
    Row(
        Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 12.dp)
            .graphicsLayer { this.alpha = alpha },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PhonePreview(
            isDarkPreview = false, selected = effectiveLight, enabled = !isAuto,
            label = "浅色", fg = fg, fg2 = fg2, onClick = { onPick("浅色") }
        )
        Spacer(Modifier.width(64.dp))
        PhonePreview(
            isDarkPreview = true, selected = !effectiveLight, enabled = !isAuto,
            label = "深色", fg = fg, fg2 = fg2, onClick = { onPick("深色") }
        )
    }
}

/** Canvas 绘制的迷你手机界面预览（浅色/深色配色），选中下方画对勾圆点。 */
@Composable
private fun PhonePreview(
    isDarkPreview: Boolean,
    selected: Boolean,
    enabled: Boolean,
    label: String,
    fg: Color,
    fg2: Color,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(enabled = enabled, role = Role.RadioButton) { onClick() },
    ) {
        Canvas(Modifier.size(72.dp, 148.dp)) {
            val w = size.width
            val h = size.height
            val frame = if (isDarkPreview) Color(0xFF3A3A3C) else Color(0xFFD6D6DC)
            val screen = if (isDarkPreview) Color(0xFF050505) else Color(0xFFF4F4F8)
            val tile1 = if (isDarkPreview) Color(0xFF2C2C2E) else Color(0xFFE2E2E8)
            val tileAccent = if (isDarkPreview) Color(0xFF5A2A2E) else Color(0xFFF0D8DC)
            val dotOff = if (isDarkPreview) Color(0xFF6A6A70) else Color(0xFFB4B4BC)
            // 机身
            drawRoundRect(frame, topLeft = Offset(0f, 0f), size = Size(w, h), cornerRadius = CornerRadius(13.dp.toPx()))
            // 屏幕
            drawRoundRect(
                screen, topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                size = Size(w - 6.dp.toPx(), h - 6.dp.toPx()), cornerRadius = CornerRadius(10.dp.toPx())
            )
            // 灵动岛
            drawRoundRect(
                frame, topLeft = Offset(w / 2 - 12.dp.toPx(), 8.dp.toPx()),
                size = Size(24.dp.toPx(), 5.dp.toPx()), cornerRadius = CornerRadius(2.5.dp.toPx())
            )
            // 两张专辑封面
            drawRoundRect(
                tile1, topLeft = Offset(9.dp.toPx(), 24.dp.toPx()),
                size = Size(24.dp.toPx(), 26.dp.toPx()), cornerRadius = CornerRadius(4.dp.toPx())
            )
            drawRoundRect(
                tileAccent, topLeft = Offset(39.dp.toPx(), 24.dp.toPx()),
                size = Size(24.dp.toPx(), 26.dp.toPx()), cornerRadius = CornerRadius(4.dp.toPx())
            )
            drawRoundRect(
                tile1, topLeft = Offset(9.dp.toPx(), 58.dp.toPx()),
                size = Size(24.dp.toPx(), 12.dp.toPx()), cornerRadius = CornerRadius(3.dp.toPx())
            )
            drawRoundRect(
                tileAccent, topLeft = Offset(39.dp.toPx(), 58.dp.toPx()),
                size = Size(24.dp.toPx(), 12.dp.toPx()), cornerRadius = CornerRadius(3.dp.toPx())
            )
            // 播放进度条
            drawRoundRect(
                dotOff, topLeft = Offset(9.dp.toPx(), 116.dp.toPx()),
                size = Size(w - 18.dp.toPx(), 3.dp.toPx()), cornerRadius = CornerRadius(1.5.dp.toPx())
            )
            // 底部导航圆点（中间红色）
            drawCircle(dotOff, radius = 2.dp.toPx(), center = Offset(w / 2 - 14.dp.toPx(), 134.dp.toPx()))
            drawCircle(ModeAccent, radius = 2.dp.toPx(), center = Offset(w / 2, 134.dp.toPx()))
            drawCircle(dotOff, radius = 2.dp.toPx(), center = Offset(w / 2 + 14.dp.toPx(), 134.dp.toPx()))
        }
        Spacer(Modifier.height(12.dp))
        Text(label, color = if (selected) fg else fg2, fontSize = 13.sp, maxLines = 1)
        Spacer(Modifier.height(10.dp))
        ModeRadioDot(selected = selected)
    }
}

/** 单选对勾圆点：选中=红色实心+白勾，未选中=灰色描边空心，尺寸一致不跳动。 */
@Composable
private fun ModeRadioDot(selected: Boolean) {
    val progress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(180),
        label = "modeRadio"
    )
    val ringColor = Color(0xFF8E8E93)
    Canvas(Modifier.size(24.dp)) {
        val radius = 10.dp.toPx()
        val stroke = 2.dp.toPx()
        drawCircle(
            color = androidx.compose.ui.graphics.lerp(ringColor, ModeAccent, progress),
            radius = radius,
            style = Stroke(width = stroke)
        )
        if (progress > 0f) {
            drawCircle(color = ModeAccent, radius = radius - stroke / 2, alpha = progress)
            val check = Path().apply {
                moveTo(7.2.dp.toPx(), 12.dp.toPx())
                lineTo(10.4.dp.toPx(), 15.2.dp.toPx())
                lineTo(16.dp.toPx(), 8.6.dp.toPx())
            }
            drawPath(check, Color.White.copy(alpha = progress), style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

@Composable
private fun SwitchRow(
    name: String,
    sub: String = "",
    checked: Boolean,
    fg: Color,
    fg2: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = fg, fontSize = 15.sp)
            if (sub.isNotEmpty()) Text(sub, color = fg2, fontSize = 11.5.sp, modifier = Modifier.padding(top = 3.dp))
        }
        SwitchThumb(checked)
    }
}

@Composable
private fun SwitchThumb(checked: Boolean) {
    Box(
        Modifier.size(width = 50.dp, height = 30.dp).clip(RoundedCornerShape(15.dp))
            .background(if (checked) ModeAccent else Color(0xFF787880).copy(0.4f))
    ) {
        Box(
            Modifier.size(26.dp).clip(CircleShape).background(Color.White)
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(2.dp)
        )
    }
}
