package com.peace.nativeapp.effects

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 推荐大卡底部渐进模糊条带缓存（内存级 LRU，精简自 Sonify RecommendBlurCache）。
 */
private object VipBlurCache {
    private val mem = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    fun get(url: String): Bitmap? = synchronized(this) { mem.get(url) }
    fun put(url: String, bmp: Bitmap) = synchronized(this) { mem.put(url, bmp) }
}

/**
 * 加载封面并烘焙底部渐进模糊条带。返回 ImageBitmap，未就绪时为 null。
 * 使用 Coil 同步执行 + IO 烘焙，结果缓存内存，重复滑动零重烘。
 */
@Composable
fun rememberVipBlurStrip(url: String?): androidx.compose.ui.graphics.ImageBitmap? {
    var strip by remember(url) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(url) {
        if (url.isNullOrBlank()) { strip = null; return@LaunchedEffect }
        VipBlurCache.get(url)?.let { strip = it.asImageBitmap(); return@LaunchedEffect }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext ?: context
                val req = ImageRequest.Builder(appCtx)
                    .data(url)
                    .size(RecommendCardBlurBaker.BAKE_WIDTH_PX)
                    .allowHardware(false)
                    .build()
                val bmp = (appCtx.imageLoader.execute(req) as? SuccessResult)?.drawable?.toBitmap()
                    ?: return@runCatching null
                val baked = RecommendCardBlurBaker.bakeBottomProgressiveBlur(bmp)
                VipBlurCache.put(url, baked)
                baked
            }.getOrNull()
        }
        result?.let { strip = it.asImageBitmap() }
    }
    return strip
}

/** 显示底部渐进模糊条带（对齐卡片底部，高度 = SP 的 40.5%）。 */
@Composable
fun VipBlurStrip(
    strip: androidx.compose.ui.graphics.ImageBitmap,
    modifier: Modifier = Modifier
) {
    Image(
        bitmap = strip,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = modifier
    )
}
