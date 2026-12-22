package com.peace.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.palette.graphics.Palette
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

/** 同一封面反复打开播放页时直接复用取色结果，避免重复下载、解码和 Palette 计算。 */
private object CoverColorCache {
    private val map = object : LinkedHashMap<String, Pair<Color, Color>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Color, Color>>?): Boolean = size > 24
    }

    @Synchronized fun get(url: String): Pair<Color, Color>? = map[url]
    @Synchronized fun put(url: String, colors: Pair<Color, Color>) { map[url] = colors }
}

@Composable
fun rememberCoverColors(url: String?): Pair<Color, Color> {
    val appContext = LocalContext.current.applicationContext
    val colors = remember(url) { mutableStateOf(url?.let(CoverColorCache::get) ?: DEFAULT_COLORS) }
    LaunchedEffect(url) {
        if (url.isNullOrEmpty()) return@LaunchedEffect
        CoverColorCache.get(url)?.let {
            colors.value = it
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) {
            try {
                // 走 Coil 统一内存/磁盘缓存，并让解码器直接降采样，避免重复 URLConnection 全尺寸解码。
                val request = ImageRequest.Builder(appContext)
                    .data(url)
                    .size(160)
                    .allowHardware(false)
                    .build()
                val bitmap = (appContext.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
                if (bitmap != null) extractColors(bitmap) else null
            } catch (e: Exception) { null }
        }
        if (result != null) {
            CoverColorCache.put(url, result)
            colors.value = result
        }
    }
    return colors.value
}

private fun extractColors(src: Bitmap): Pair<Color, Color> {
    // 取「主色调」：先看封面的彩色像素占比来判定是「彩色封面」还是「灰/中性封面」，
    // 再在排除近黑近白干扰色后取面积主导的主色。这样：
    //  · 灰白山脉封面（彩色占比低）→ 深灰背景，小红印章不夺主；
    //  · 黄绿色花朵封面（彩色占比高）→ 深黄绿背景，黑色西装不会把背景拉黑。
    return try {
        val base = src.takeIf { !it.isRecycled && it.config != Bitmap.Config.HARDWARE }
            ?: src.copy(Bitmap.Config.ARGB_8888, false)
        val scale = 160f / maxOf(base.width, base.height).toFloat()
        val small = if (scale < 1f) Bitmap.createScaledBitmap(
            base,
            (base.width * scale).toInt().coerceAtLeast(1),
            (base.height * scale).toInt().coerceAtLeast(1),
            true
        ) else base
        val w = small.width; val h = small.height
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)

        // 4bit/通道量化成 16³ 个桶，统计每桶像素数（面积）与颜色累加
        val cnt = IntArray(4096)
        val sr = IntArray(4096); val sg = IntArray(4096); val sb = IntArray(4096)
        var total = 0
        for (argb in px) {
            if ((argb ushr 24) < 128) continue
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            val idx = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            cnt[idx]++; sr[idx] += r; sg[idx] += g; sb[idx] += b; total++
        }
        if (total == 0) return DEFAULT_COLORS

        // 逐桶算平均色、饱和度、亮度；统计「有色彩且非近黑近白」像素占比
        val sat = FloatArray(4096); val lum = FloatArray(4096)
        var coloredArea = 0
        for (i in 0 until 4096) {
            if (cnt[i] == 0) continue
            val r = sr[i] / cnt[i]; val g = sg[i] / cnt[i]; val b = sb[i] / cnt[i]
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
            sat[i] = if (mx == 0) 0f else (mx - mn).toFloat() / mx
            lum[i] = r * 0.299f + g * 0.587f + b * 0.114f
            if (sat[i] > 0.15f && lum[i] > 35f && lum[i] < 240f) coloredArea += cnt[i]
        }
        val colorful = coloredArea.toFloat() / total > 0.10f

        var best = -1; var bestScore = -1f
        for (i in 0 until 4096) {
            if (cnt[i] == 0) continue
            if (colorful) {
                // 彩色封面：只在有色彩的非近黑近白桶里，按 面积×(0.5+饱和度) 加权取主色
                if (sat[i] <= 0.15f || lum[i] <= 35f || lum[i] >= 240f) continue
                val score = cnt[i] * (0.5f + sat[i])
                if (score > bestScore) { bestScore = score; best = i }
            } else {
                // 灰/中性封面：排除近黑近白后按面积取主色
                if (lum[i] <= 35f || lum[i] >= 245f) continue
                val score = cnt[i].toFloat()
                if (score > bestScore) { bestScore = score; best = i }
            }
        }
        if (best < 0) return DEFAULT_COLORS

        val br = sr[best] / cnt[best]
        val bg = sg[best] / cnt[best]
        val bb = sb[best] / cnt[best]

        // 转 HSL：灰封面保持低饱和，彩色封面保证饱和可见；压暗亮度到播放页背景区间。
        val (hue6, s0, _) = rgbToHsl(br, bg, bb)
        val sFinal = if (sat[best] < 0.12f) 0f else min(0.75f, max(0.35f, s0))
        val lTop = if (colorful) 0.34f else 0.32f
        val c1 = Color(hslToRgb(hue6, sFinal, lTop))
        val c2 = Color(hslToRgb(hue6, sFinal, 0.16f))
        return Pair(c1, c2)
    } catch (e: Exception) { DEFAULT_COLORS }
}

/** RGB(0..255) → HSL(h∈[0,6), s, l) */
private fun rgbToHsl(r: Int, g: Int, b: Int): Triple<Float, Float, Float> {
    val rf = r / 255f; val gf = g / 255f; val bf = b / 255f
    val mx = maxOf(rf, gf, bf); val mn = minOf(rf, gf, bf)
    val d = mx - mn
    val hue6 = if (d > 0f) when (mx) {
        rf -> (((gf - bf) / d) % 6f + 6f) % 6f
        gf -> (bf - rf) / d + 2f
        else -> (rf - gf) / d + 4f
    } else 0f
    val l = (mx + mn) / 2f
    val s = if (d == 0f) 0f else d / (1f - abs(2f * l - 1f))
    return Triple(hue6, s, l)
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
