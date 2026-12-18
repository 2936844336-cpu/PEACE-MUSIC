package com.peace.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.palette.graphics.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * SP 同款取色：用 AndroidX Palette 从封面提取真实主色（颜色丰富、每首不同），
 * 保留真实色相/饱和度，只压暗到播放页深色背景区间，保证白字可读。
 * 返回 (c1 顶部主色, c2 底部暗色)。背景用 linear-gradient(180deg, c1 0%, c1 52%, c2 100%)。
 */
private val DEFAULT_COLORS = Pair(Color(0xFF3A4658), Color(0xFF171C26))

@Composable
fun rememberCoverColors(url: String?): Pair<Color, Color> {
    val colors = remember(url) { mutableStateOf(DEFAULT_COLORS) }
    LaunchedEffect(url) {
        if (url.isNullOrEmpty()) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) {
            try {
                val conn = URL(url).openConnection()
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.getInputStream().use { input ->
                    val bitmap = BitmapFactory.decodeStream(input)
                    if (bitmap != null) extractColors(bitmap) else null
                }
            } catch (e: Exception) { null }
        }
        if (result != null) colors.value = result
    }
    return colors.value
}

private fun extractColors(src: Bitmap): Pair<Color, Color> {
    // 与 SP 同款：用 AndroidX Palette 从封面取真实 swatch（颜色丰富、每首歌不同），
    // 不再用 HSV 桶强制压暗到固定亮度区间（那会导致只有固定几种偏暗颜色）。
    val base = try {
        val mutable = src.takeIf { !it.isRecycled && it.config != Bitmap.Config.HARDWARE }
            ?: src.copy(Bitmap.Config.ARGB_8888, false)
        val p = Palette.from(mutable).maximumColorCount(16).generate()
        // 优先鲜活色，其次主色/柔和色；保证拿到封面真实色相
        val swatch = p.vibrantSwatch
            ?: p.darkVibrantSwatch
            ?: p.dominantSwatch
            ?: p.lightVibrantSwatch
            ?: p.mutedSwatch
            ?: p.darkMutedSwatch
        swatch?.rgb
    } catch (e: Exception) { null }

    if (base == null) return DEFAULT_COLORS

    // 把取到的真实主色转成 HSL，重新映射到播放页的深色背景区间：
    // 保留色相与饱和度（颜色丰富），只压低亮度保证白字可读。
    val r = ((base shr 16) and 0xFF) / 255f
    val g = ((base shr 8) and 0xFF) / 255f
    val b2 = (base and 0xFF) / 255f
    val mx = maxOf(r, g, b2); val mn = minOf(r, g, b2)
    val d = mx - mn
    val hue6 = if (d > 0f) when (mx) {
        r -> (((g - b2) / d) % 6f + 6f) % 6f
        g -> (b2 - r) / d + 2f
        else -> (r - g) / d + 4f
    } else 0f
    val l0 = (mx + mn) / 2f
    val s0 = if (d == 0f) 0f else d / (1f - abs(2f * l0 - 1f))
    val s = min(0.85f, max(0.30f, s0 * 1.15f + 0.10f))
    // 主色亮度适中偏深，保留鲜明度；底部更暗形成渐变
    val l = min(0.42f, max(0.24f, l0 * 0.9f + 0.08f))
    val c1 = Color(hslToRgb(hue6, s, l))
    val c2 = Color(hslToRgb(hue6, s, l * 0.45f))
    return Pair(c1, c2)
}

/** HSL(h∈[0,6), s, l) → ARGB Int */
private fun hslToRgb(h: Float, s: Float, l: Float): Int {
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((h % 2f) - 1f))
    val m = l - c / 2f
    val (rf, gf, bf) = when {
        h < 1f -> Triple(c, x, 0f)
        h < 2f -> Triple(x, c, 0f)
        h < 3f -> Triple(0f, c, x)
        h < 4f -> Triple(0f, x, c)
        h < 5f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val ri = ((rf + m) * 255f).roundToInt().coerceIn(0, 255)
    val gi = ((gf + m) * 255f).roundToInt().coerceIn(0, 255)
    val bi = ((bf + m) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}
