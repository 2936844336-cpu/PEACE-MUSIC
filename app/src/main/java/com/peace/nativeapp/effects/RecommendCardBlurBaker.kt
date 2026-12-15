package com.peace.nativeapp.effects

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 推荐大卡底部渐进模糊烘焙器（移植自 Sonify RecommendCardBlurBaker 的 CPU fallback，全版本兼容）。
 *
 * 顶层封面保持原生锐度；仅在底部 [STRIP_TOP_FRACTION]..1 区间烘焙渐进模糊条带，
 * 顶端用 DST_IN 羽化，与清晰封面无缝衔接 —— 这正是 SP 推荐卡的真实做法。
 */
internal object RecommendCardBlurBaker {
    const val BAKE_WIDTH_PX = 330
    const val BAKE_HEIGHT_PX = 444

    // 模糊从 62.5% 开始到 100%，条带从 59.5% 裁到底（底部 40.5%）
    private const val BLUR_START_FRACTION = 0.625f
    private const val BLUR_END_FRACTION = 1.00f
    const val STRIP_TOP_FRACTION = 0.595f
    private const val STRIP_FADE_FRACTION = 0.07f
    private const val BLUR_POWER = 1.5f
    private const val MAX_BLUR_RADIUS_PX = 48f

    fun bakeBottomProgressiveBlur(src: Bitmap): Bitmap {
        val widthPx = BAKE_WIDTH_PX
        val heightPx = BAKE_HEIGHT_PX
        val out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        drawCenterCroppedCover(canvas, src, widthPx, heightPx)
        val pixels = IntArray(widthPx * heightPx)
        out.getPixels(pixels, 0, widthPx, 0, 0, widthPx, heightPx)
        applyVerticalSmoothPyramidBlurPixels(
            pixels = pixels,
            widthPx = widthPx,
            heightPx = heightPx,
            blurStartY = heightPx * BLUR_START_FRACTION,
            blurEndY = heightPx * BLUR_END_FRACTION,
            maxBlurRadiusPx = MAX_BLUR_RADIUS_PX,
            blurPower = BLUR_POWER
        )
        out.setPixels(pixels, 0, widthPx, 0, 0, widthPx, heightPx)

        val stripTopPx = (heightPx * STRIP_TOP_FRACTION).roundToInt().coerceIn(0, heightPx - 1)
        val stripHeightPx = (heightPx - stripTopPx).coerceAtLeast(1)
        val strip = Bitmap.createBitmap(out, 0, stripTopPx, widthPx, stripHeightPx)
        return applyTopEdgeFeather(strip)
    }

    private fun drawCenterCroppedCover(
        canvas: Canvas, src: Bitmap, targetWidthPx: Int, targetHeightPx: Int
    ) {
        val sw = src.width.coerceAtLeast(1)
        val sh = src.height.coerceAtLeast(1)
        val tw = targetWidthPx.toFloat().coerceAtLeast(1f)
        val th = targetHeightPx.toFloat().coerceAtLeast(1f)
        val scale = maxOf(tw / sw, th / sh)
        val dw = sw * scale
        val dh = sh * scale
        val cropOffsetX = (tw - dw) / 2f
        val cropOffsetY = (th - dh) / 2f
        val srcLeft = ceil(((-cropOffsetX) / dw * sw).coerceIn(0f, sw.toFloat())).toInt().coerceIn(0, sw - 1)
        val srcRight = floor(((tw - cropOffsetX) / dw * sw).coerceIn(0f, sw.toFloat())).toInt().coerceIn(srcLeft + 1, sw)
        val srcTop = ceil(((-cropOffsetY) / dh * sh).coerceIn(0f, sh.toFloat())).toInt().coerceIn(0, sh - 1)
        val srcBottom = floor(((th - cropOffsetY) / dh * sh).coerceIn(0f, sh.toFloat())).toInt().coerceIn(srcTop + 1, sh)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(src, Rect(srcLeft, srcTop, srcRight, srcBottom), RectF(0f, 0f, tw, th), paint)
    }

    private fun applyTopEdgeFeather(strip: Bitmap): Bitmap {
        val out = if (strip.isMutable) strip else {
            val copy = runCatching { strip.copy(Bitmap.Config.ARGB_8888, true) }.getOrNull() ?: return strip
            copy
        }
        val fadeHeight = (out.height * STRIP_FADE_FRACTION).coerceAtLeast(4f)
        val canvas = Canvas(out)
        val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, fadeHeight,
                0x00FFFFFF, 0xFFFFFFFF.toInt(),
                android.graphics.Shader.TileMode.CLAMP
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        canvas.drawRect(0f, 0f, out.width.toFloat(), fadeHeight, fadePaint)
        fadePaint.xfermode = null
        fadePaint.shader = null
        return out
    }
}
