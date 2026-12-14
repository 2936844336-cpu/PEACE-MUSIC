package com.peace.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
 * 网页端 extractColor 算法的 Kotlin 移植：
 * 用 HSV 桶找封面最具代表性的鲜活色，再压暗到 AM 播放器的亮度区间，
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
    val w = 32; val h = 32
    val small = Bitmap.createScaledBitmap(src, w, h, true)
    val px = IntArray(w * h)
    small.getPixels(px, 0, w, 0, 0, w, h)
    // HSV 桶：key = round(hue*2)，权重 = s*0.6 + v*0.4
    val br = HashMap<Int, FloatArray>() // key -> [r,g,b,n,w]
    for (argb in px) {
        val r = ((argb shr 16) and 0xFF) / 255f
        val g = ((argb shr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
        val v = mx
        val s = if (mx == 0f) 0f else (mx - mn) / mx
        if (v < 0.12f || (s < 0.14f && v > 0.85f)) continue
        val d = mx - mn
        val hue = when {
            d == 0f -> 0f
            mx == r -> (((g - b) / d) % 6f + 6f) % 6f
            mx == g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        val key = (hue * 2f).roundToInt()
        val wgt = s * 0.6f + v * 0.4f
        val bucket = br.getOrPut(key) { FloatArray(5) }
        bucket[0] += r; bucket[1] += g; bucket[2] += b; bucket[3] += 1f; bucket[4] += wgt
    }
    var best: FloatArray? = null
    for (v in br.values) if (best == null || v[4] > best[4]) best = v
    var r = 0.3f; var g = 0.34f; var b2 = 0.42f
    if (best != null && best[3] > 0f) {
        r = best[0] / best[3]; g = best[1] / best[3]; b2 = best[2] / best[3]
    }
    // 由均值求 hue6 / l0 / s0
    val mx = maxOf(r, g, b2); val mn = minOf(r, g, b2)
    val d = mx - mn
    val hue6 = if (d > 0f) when (mx) {
        r -> (((g - b2) / d) % 6f + 6f) % 6f
        g -> (b2 - r) / d + 2f
        else -> (r - g) / d + 4f
    } else 0f
    val l0 = (mx + mn) / 2f
    val s0 = if (mx == mn) 0f else d / (1f - abs(2f * l0 - 1f))
    var s = min(0.85f, max(0.35f, s0 * 1.25f + 0.08f))
    var l = min(0.38f, max(0.2f, l0 * 0.82f + 0.06f))
    if (hue6 in 1.05f..2.5f) l *= 0.74f
    val c1 = Color(hslToRgb(hue6, s, l))
    val c2 = Color(hslToRgb(hue6, s, l * 0.42f))
    small.recycle()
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
