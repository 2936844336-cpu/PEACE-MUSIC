package com.peace.nativeapp.liquid

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

/** 深色模式：由外部 CompositionLocal 提供，默认深色 */
val LocalIsDark = compositionLocalOf { true }

@androidx.compose.runtime.Composable
fun isFlamingoInDarkMode(): Boolean = LocalIsDark.current

val LocalGlassContentColor = staticCompositionLocalOf<Color?> { null }

/** 调试探针 stub：全开 */
object GlassProbe {
    val current = ProbeState()
    class ProbeState(
        val navContainerSample: Boolean = true,
        val navContainerGlass: Boolean = true,
        val navTabGlass: Boolean = true,
        val navContainerHighlight: Boolean = true,
        val navContainerEffects: Boolean = true,
        val navContainerShadow: Boolean = true,
        val navContainerLayer: Boolean = true
    )
}

object GlassDiagnostics {
    fun state(tag: String, detail: String) {}
}

/** SettingsLibrary stub */
object SettingsLibrary {
    const val BarBlurEffect = 8f
    const val GlassBlurScale = 1f
    const val FrostedBlurScale = 1f
    const val CustomTheme = "Dark"
}
