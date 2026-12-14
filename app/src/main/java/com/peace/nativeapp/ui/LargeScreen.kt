package com.peace.nativeapp.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * 大屏适配（6.9 / 7.x 英寸，长屏 20:9~21:9）。
 * 以标准手机（高约 800dp、宽约 393dp）为基准，屏幕越高/越宽，适度放大封面、锚点、留白，
 * 避免大屏上封面偏小、歌词贴顶、内容挤在上半屏的问题。
 */
object LargeScreen {
    // 基准宽高（标准机 1080x2400 @2.75 ≈ 393x873dp，取常见值）
    private const val BASE_W = 393f
    private const val BASE_H = 873f

    data class Metrics(
        val coverSize: Dp,       // 播放页封面尺寸
        val lyricAnchor: Dp,     // 歌词当前行距顶锚点
        val topFade: Dp,         // 歌词顶部渐隐高度
        val artBanner: Dp,       // 关于页图标横幅高度
        val bottomSpace: Dp,     // 列表底部给 dock+mini 的留白
        val topPad: Dp,          // 页面顶部额外安全边距
    )

    @Composable
    fun metrics(): Metrics {
        val cfg = LocalConfiguration.current
        val w = cfg.screenWidthDp.toFloat()
        val h = cfg.screenHeightDp.toFloat()
        // 高度系数（限制 1.0~1.28，避免平板过度放大）
        val hf = (h / BASE_H).coerceIn(1.0f, 1.28f)
        // 宽度系数：大屏宽 (>430dp) 再给一点
        val wf = (w / BASE_W).coerceIn(1.0f, 1.15f)
        val f = min(hf, wf * 1.15f).coerceIn(1.0f, 1.28f)
        return Metrics(
            coverSize = (270f * f).dp,
            lyricAnchor = (96f * f).dp,
            topFade = (64f * f).dp,
            artBanner = (180f * f).dp,
            bottomSpace = (96f * f).dp,
            topPad = (if (h > 950f) 10f else 0f).dp,
        )
    }

    /** 是否大屏 */
    @Composable
    fun isLarge(): Boolean {
        val cfg = LocalConfiguration.current
        return cfg.screenHeightDp > 950 || cfg.screenWidthDp > 430
    }
}
