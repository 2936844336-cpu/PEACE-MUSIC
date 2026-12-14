package com.peace.nativeapp.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import com.peace.nativeapp.R

/**
 * 网站特意调校的苹方字体（内置子集）：作者已把日文假名整合进同一字体，
 * 汉字 + 假名同源，混排时 baseline / 字面完全统一，根治"假名汉字高低不齐（歪）"。
 * 单字体 measure 不存在跨字体度量冲突，无需手工平移字形。
 */
val AppFontFamily = FontFamily(
    Font(R.font.pingfang_sc),   // 调校版苹方：15009汉字 + 189假名 + 拉丁，同源混排
)


/** 全局 Typography：把默认字体换成苹方，所有未显式指定 fontFamily 的 Text 自动生效 */
val AppTypography = Typography().let { base ->
    base.copy(
        displayLarge = base.displayLarge.copy(fontFamily = AppFontFamily),
        displayMedium = base.displayMedium.copy(fontFamily = AppFontFamily),
        displaySmall = base.displaySmall.copy(fontFamily = AppFontFamily),
        headlineLarge = base.headlineLarge.copy(fontFamily = AppFontFamily),
        headlineMedium = base.headlineMedium.copy(fontFamily = AppFontFamily),
        headlineSmall = base.headlineSmall.copy(fontFamily = AppFontFamily),
        titleLarge = base.titleLarge.copy(fontFamily = AppFontFamily),
        titleMedium = base.titleMedium.copy(fontFamily = AppFontFamily),
        titleSmall = base.titleSmall.copy(fontFamily = AppFontFamily),
        bodyLarge = base.bodyLarge.copy(fontFamily = AppFontFamily),
        bodyMedium = base.bodyMedium.copy(fontFamily = AppFontFamily),
        bodySmall = base.bodySmall.copy(fontFamily = AppFontFamily),
        labelLarge = base.labelLarge.copy(fontFamily = AppFontFamily),
        labelMedium = base.labelMedium.copy(fontFamily = AppFontFamily),
        labelSmall = base.labelSmall.copy(fontFamily = AppFontFamily),
    )
}
