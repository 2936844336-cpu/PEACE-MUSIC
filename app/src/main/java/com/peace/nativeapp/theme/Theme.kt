package com.peace.nativeapp.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.foundation.isSystemInDarkTheme
import com.peace.nativeapp.data.AppSettings
import com.peace.nativeapp.liquid.LocalIsDark

val AppleBlue = Color(0xFF007AFF)
val DarkBg = Color(0xFF000000)
val DarkSurface = Color(0xFF1C1C1E)
val LightBg = Color(0xFFF2F2F7)
val LightSurface = Color(0xFFFFFFFF)

/** 当前是否深色（由 PeaceTheme 每次重组时刷新，供非 Composable 处读取） */
var currentIsDark = mutableStateOf(true)

/** 当前是否液态玻璃（关=磨砂）；供各玻璃组件读取 */
var currentLiquidGlass = mutableStateOf(true)

private val darkScheme = darkColorScheme(
    primary = AppleBlue,
    background = DarkBg,
    surface = DarkSurface,
    onBackground = Color.White,
    onSurface = Color.White
)
private val lightScheme = lightColorScheme(
    primary = AppleBlue,
    background = LightBg,
    surface = LightSurface,
    onBackground = Color(0xFF1A1A1A),
    onSurface = Color(0xFF1A1A1A)
)

/**
 * 空的点击反馈 Node：不画波纹，只保证组件内容照常绘制。
 * 必须是 class（每次 create() 返回新实例）——Compose 规定一个 Node 实例
 * 只能附着到一个组件上，复用单例会在第二次点击时崩溃。
 */
private class NoRippleNode : Modifier.Node(), DrawModifierNode {
    override fun ContentDrawScope.draw() {
        drawContent()
    }
}

/** 全局无涟漪 Indication —— 用新版 IndicationNodeFactory 替换 Material 默认波纹 */
private object NoRippleIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): androidx.compose.ui.node.DelegatableNode = NoRippleNode()
    override fun hashCode(): Int = 0
    override fun equals(other: Any?): Boolean = other === this
}

/** 切换主题后调用，触发全 App 重组 */
val themeEpoch = mutableStateOf(0)
fun refreshTheme() { themeEpoch.value++ }

/** 主题色快捷函数（读 currentIsDark，随重组更新） */
fun appBg(): Color = if (currentIsDark.value) DarkBg else LightBg
fun appCard(): Color = if (currentIsDark.value) DarkSurface else LightSurface
fun appFg(): Color = if (currentIsDark.value) Color.White else Color(0xFF1A1A1A)
fun appSub(): Color = if (currentIsDark.value) Color(0xFF9A9AA0) else Color(0xFF6E6E73)
fun appChip(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFE5E5EA)

/** 弹窗/对话框专用配色（随主题切换），供更新弹窗、后台引导、下载弹窗等复用。 */
fun dlgCard(): Color = if (currentIsDark.value) Color(0xFF1C1C1E) else Color.White
fun dlgBg(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFF7F7F9)
fun dlgChip(): Color = if (currentIsDark.value) Color(0xFF2A2A30) else Color(0xFFF2F2F7)
fun dlgFg(): Color = if (currentIsDark.value) Color.White else Color(0xFF1A1A1A)
fun dlgFg2(): Color = if (currentIsDark.value) Color(0xFFC8C8CE) else Color(0xFF3A3A40)
fun dlgSub(): Color = if (currentIsDark.value) Color(0xFF9A9AA0) else Color(0xFF8A8A90)
fun dlgDivider(): Color = if (currentIsDark.value) Color(0xFF2C2C2E) else Color(0xFFECECF0)

/**
 * 给显式构造 TextStyle 的组件（TextField 等不继承 LocalTextStyle 的场景）用：
 * 返回带全局字体的 TextStyle 基础。跟随字体切换开关。
 */
fun appFontFamilyNow(): androidx.compose.ui.text.font.FontFamily? =
    if (AppSettings.useSystemFont) null else AppFontFamily

@Composable
fun PeaceTheme(content: @Composable () -> Unit) {
    // 读取 epoch 保证设置切换后重算
    themeEpoch.value
    val systemDark = isSystemInDarkTheme()
    val isDark = when (AppSettings.themeMode) {
        "深色" -> true
        "浅色" -> false
        else -> systemDark // 跟随系统
    }
    currentIsDark.value = isDark
    currentLiquidGlass.value = AppSettings.liquidGlass
    // 字体切换：themeEpoch 变化（设置页开关触发）会重组到此，读取最新开关值
    val useSystemFont = AppSettings.useSystemFont
    val typography = if (useSystemFont) androidx.compose.material3.Typography() else AppTypography
    val appFont = if (useSystemFont) null else AppFontFamily

    MaterialTheme(
        colorScheme = if (isDark) darkScheme else lightScheme,
        typography = typography,
    ) {
        CompositionLocalProvider(
            LocalIndication provides NoRippleIndication,
            LocalIsDark provides isDark,
            // 强制全局默认字体为苹方+假名适配：所有 Text 未显式指定 fontFamily 时都走这里，
            // 覆盖系统默认（OPPO Sans 等），解决"字体没生效"问题。
            androidx.compose.material3.LocalTextStyle provides androidx.compose.ui.text.TextStyle(
                fontFamily = appFont,
                color = Color.Unspecified,
            )
        ) {
            content()
        }
    }
}
