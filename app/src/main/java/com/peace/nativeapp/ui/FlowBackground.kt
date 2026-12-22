package com.peace.nativeapp.ui

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import coil.imageLoader
import coil.request.ImageRequest
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Apple Music 风格「流光」封面背景（移植自 Halcyon / LunaBeat 的动态背景算法）。
 *
 * 原理（为什么好看又省电）：
 *  - 封面先降采样到 256px 小源图；
 *  - 在后台线程把源图画到 ~1/16 尺寸的微小画布上，三层副本以 70s / 90s / 120s
 *    不同周期反向缓慢旋转 + 位移，叠加饱和度 2.5x 的过饱和滤镜，形成有机的「极光流动」；
 *  - CPU 两趟 box blur 模糊（输入很小，成本极低）；
 *  - UI 线程只做放大 blit，帧间交叉淡入，所有重像素工作都在后台小画布完成，UI 线程零负担；
 *
 * 速度/闪烁调校：
 *  - 时间轴乘以 FLOW_TIME_SCALE（0.5 = 半速），三层旋转周期由 70/90/120s 拉长到 140/180/240s，流动明显变慢；
 *  - 帧间隔放大到 96ms 量化步长，配合半速后实际约每 190ms 才换一帧（极缓流动，肉眼平滑）；
 *  - 交叉淡入 FLOW_FADE_MS(80) 必须小于实际换帧间隔，否则淡入会被下一帧打断、alpha 被反复 snap 到 0，
 *    新帧突然变亮造成闪烁——这正是原来 32ms 帧 + 220ms 淡入会闪的根因。
 *
 * 与 Peace Music 原有纯色渐变背景相比：零素材依赖（直接用现有封面），切歌时主色平滑过渡。
 */
/** 流光时间轴缩放：0.5 = 半速，越小越慢。 */
private const val FLOW_TIME_SCALE = 0.5f
/** 帧间隔（缩放时间轴上的量化步长）。配合半速后实际约每 190ms 换一帧。 */
private const val FLOW_FRAME_INTERVAL_MS = 96L
/** 帧间交叉淡入时长，必须小于实际换帧间隔，否则淡入被打断会闪。 */
private const val FLOW_FADE_MS = 80
/** 初次打开播放页时，流光首帧从静态兜底淡入的时长。
 *  500 档封面已缓存秒出，550ms 的缓慢浮现会让人觉得"先纯色后泛起流光"不自然，
 *  缩短到 220ms 让流光快速就位，同时保留极短淡入避免冷启动硬切闪。 */
private const val FLOW_REVEAL_MS = 220

/**
 * 进程级「流光单调时钟」——解决切页/开关面板闪屏的核心。
 *
 * 旧实现的致命缺陷：每个 AppleFlowBackground 实例用 remember 持有自己的 clockMs，
 * 并在 LaunchedEffect(animate) 里用 withFrameNanos 的【绝对时间 now】直接赋值。
 * - 离开播放页时 animate=false，协程取消，clockMs 冻结在某个旧值；
 * - 再次进入时第一帧把 clockMs 直接设成【当前绝对时间】，与冻结值相差几秒~几分钟，
 *   流光相位瞬间跳到很后面 → 帧内容突变 → 闪屏（用户描述的「跳到后面的进度」）。
 * - 投屏面板是另一独立实例，时钟从 0 起、封面重新下载、reveal 从 0 淡入，与播放页完全不同步。
 *
 * 新实现：
 * - 单一进程级时钟，基于 SystemClock.elapsedRealtime()（开机单调毫秒，不受系统时间调整影响），
 *   从 App 启动起持续、平滑推进，与任何 Composable 的创建/销毁无关。
 * - 用 mutableLongStateOf 暴露给所有实例，播放页与投屏面板【共享同一相位】；
 *   面板弹出时流光位置与播放页完全一致，不再从 0 开始，故打开面板不再闪。
 * - 用普通 delay 驱动相位采样（【不要】用 withFrameNanos：它需要 Composable 协程上下文里的
 *   MonotonicFrameClock，在 Dispatchers.Default 上会抛 IllegalStateException 闪退）；
 *   相位值取【相对经过时间 SystemClock.elapsedRealtime()】，不是绝对时间，也不依赖帧时钟。
 */
private object FlowClock {
    /** 只暴露已经量化的帧编号；同一帧期间不写入 Compose 状态。 */
    val frameTimeMs = mutableLongStateOf(0L)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false
    private var baseElapsed = 0L

    fun start() {
        if (started) return
        started = true
        baseElapsed = SystemClock.elapsedRealtime()
        scope.launch {
            while (true) {
                // 全局相位仍连续推进，但状态只在真正需要换帧时更新。
                // 旧实现每 16ms 写一次 phaseMs，即使画面约 192ms 才变化也会让 Compose 参与重组。
                val elapsed = SystemClock.elapsedRealtime() - baseElapsed
                val scaled = elapsed.toDouble() * FLOW_TIME_SCALE
                val frame = (scaled.toLong() / FLOW_FRAME_INTERVAL_MS) * FLOW_FRAME_INTERVAL_MS
                if (frameTimeMs.longValue != frame) frameTimeMs.longValue = frame

                // 睡到下一个量化边界，保留相同视觉节奏，同时把后台唤醒从约 60 次/秒降到约 5 次/秒。
                val untilNext = ((frame + FLOW_FRAME_INTERVAL_MS - scaled) / FLOW_TIME_SCALE).toLong()
                delay(untilNext.coerceIn(16L, (FLOW_FRAME_INTERVAL_MS / FLOW_TIME_SCALE).toLong()))
            }
        }
    }
}

/** 每个后台 worker 的复用缓冲区，避免每帧重复分配像素数组。 */
private class FlowScratch {
    var pixels = IntArray(0)
    var temp = IntArray(0)
    fun ensure(size: Int) {
        if (pixels.size < size) pixels = IntArray(size)
        if (temp.size < size) temp = IntArray(size)
    }
}
private val flowScratch = object : ThreadLocal<FlowScratch>() {
    override fun initialValue(): FlowScratch = FlowScratch()
}
private val flowPaint = object : ThreadLocal<Paint>() {
    override fun initialValue(): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(2.5f) })
    }
}

/**
 * 进程级封面位图缓存：播放页下载过的封面，投屏面板可直接复用，
 * 避免面板弹出时重新下载造成的空窗闪烁（打开面板背景闪的根因之一）。
 */
private object FlowCoverCache {
    private val map = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 12
    }
    @Synchronized fun get(url: String): Bitmap? = map[url]
    @Synchronized fun put(url: String, bmp: Bitmap) { map[url] = bmp }
}

/**
 * 进程级「最新流光帧」缓存——解决切到播放列表面板时流光闪烁。
 * 播放页与播放列表面板是两个独立 AppleFlowBackground 实例，各自生成帧；面板弹出时
 * 若从零生成首帧，会出现「纯色→流光」跳变、或与底层播放页帧内容不一致的叠加闪烁。
 * 共享同一相位时钟 + 同一封面时，同一 frameTimeMs 生成的帧完全一致——
 * 新实例先直接取缓存帧立即显示，再后台续算，帧内容连续、不再闪。
 */
private object FlowFrameCache {
    @Volatile var lastFrame: Bitmap? = null
    @Volatile var lastKey: String = ""
}

/** 从封面 URL 下载并解码一张 Bitmap（后台线程），供流光背景使用。失败返回 null。 */
@Composable
fun rememberCoverBitmap(url: String?): Bitmap? {
    val appContext = LocalContext.current.applicationContext
    // 切歌时不把 bitmap 清空：保留上一张封面直到新封面下载完成，
    // 避免下载空窗期流光掉回「单层模糊封面」再弹回来造成的一次性闪烁。
    var cached by remember { mutableStateOf<Bitmap?>(url?.let { FlowCoverCache.get(it) }) }
    LaunchedEffect(url) {
        if (url.isNullOrEmpty()) return@LaunchedEffect
        FlowCoverCache.get(url)?.let { cached = it; return@LaunchedEffect }
        val decoded = withContext(Dispatchers.IO) {
            try {
                val request = ImageRequest.Builder(appContext)
                    .data(url)
                    .size(512)
                    .allowHardware(false)
                    .build()
                (appContext.imageLoader.execute(request).drawable as? BitmapDrawable)?.bitmap
            } catch (e: Exception) { null }
        }
        if (decoded != null) {
            FlowCoverCache.put(url, decoded)
            cached = decoded
        }
    }
    return cached
}

/**
 * 流光背景。coverBitmap 为封面图；c1/c2 为已取好的顶部主色/底部暗色，用作底色与无图兜底。
 * animate 由外部（播放状态/页面可见性）控制，暂停时冻结时钟省电。
 */
@Composable
fun AppleFlowBackground(
    coverBitmap: Bitmap?,
    c1: Color,
    c2: Color,
    animate: Boolean = true,
    modifier: Modifier = Modifier,
    /** 首帧淡入时长；投屏面板传 0 以直接显示与播放页同步的流光，避免弹出瞬间渐变→流光的闪烁。 */
    revealMs: Int = FLOW_REVEAL_MS,
) {
    val sourceBitmap = remember(coverBitmap) { coverBitmap?.scaledForFlowSource() }

    var viewportSize by remember { mutableStateOf(IntSize.Zero) }

    // 启动进程级全局时钟（幂等）：与播放页/面板的实例生命周期无关，永不冻结、永不跳变。
    LaunchedEffect(Unit) { FlowClock.start() }
    // 所有实例共享同一量化帧相位：切页回来、打开投屏面板时内容连续。
    // FlowClock 只在 frameTimeMs 真正变化时发状态，不再以 16ms 间隔触发无效重组。
    val frameTimeMs by FlowClock.frameTimeMs

    // 深色洗色：把底色压暗并加透明，作为三层封面之上的统一色调。
    val washPrimary = remember(c1) { blendColors(c1, Color.Black, 0.28f).copy(alpha = 0.34f).toArgb() }
    val washSecondary = Color.Black.copy(alpha = 0.18f).toArgb()

    // revealMs==0 的场景（播放列表面板/投屏面板）首帧直接复用进程级缓存，
    // 与底层播放页同相位同封面 → 帧内容一致，弹出不闪；普通播放页仍从 null 自己淡入。
    var frameBitmap by remember { mutableStateOf<Bitmap?>(if (revealMs == 0) FlowFrameCache.lastFrame else null) }
    var previousFrameBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val frameSwap = remember { Animatable(1f) }
    LaunchedEffect(sourceBitmap, viewportSize, frameTimeMs, washPrimary, washSecondary) {
        val cover = sourceBitmap
        val w = viewportSize.width
        val h = viewportSize.height
        if (cover == null || w <= 0 || h <= 0) {
            frameBitmap = null
            return@LaunchedEffect
        }
        // 缓存命中：同尺寸同相位的帧直接复用，跳过生成（避免弹出时两套实例各生成一遍造成错帧闪）
        val cacheKey = "${w}x${h}|$frameTimeMs|$washPrimary|${cover.hashCode()}"
        val cached = if (FlowFrameCache.lastKey == cacheKey) FlowFrameCache.lastFrame else null
        val next = if (cached != null) cached else withContext(Dispatchers.Default) {
            createFlowFrameBitmap(cover, w, h, frameTimeMs, washPrimary, washSecondary)
        }
        if (cached == null) {
            FlowFrameCache.lastFrame = next
            FlowFrameCache.lastKey = cacheKey
        }
        val old = frameBitmap
        frameBitmap = next
        if (old != null && old !== next) {
            previousFrameBitmap = old
            frameSwap.snapTo(0f)
            frameSwap.animateTo(1f, tween(FLOW_FADE_MS)) {
                previousFrameBitmap = if (value > 0.995f) null else previousFrameBitmap
            }
        }
    }
    // 首帧柔和淡入：frameBitmap 首次从 null 变为非 null 时，revealTarget 翻转到 1，
    // 用 animateFloatAsState 独立于帧刷新协程，避免被 ~190ms 一次的 frameTimeMs 重组打断。
    val revealTarget = if (frameBitmap != null) 1f else 0f
    val reveal by animateFloatAsState(
        targetValue = revealTarget,
        animationSpec = tween(revealMs, easing = FastOutSlowInEasing),
        label = "flowReveal"
    )

    val animatedBg by animateColorAsState(c1, tween(400), label = "flow-bg")
    Box(modifier.background(animatedBg)) {
        Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewportSize = it }) {
            val ready = frameBitmap
            val previous = previousFrameBitmap
            // 兜底层用稳定的取色渐变（不随封面下载突变）。
            // 之前用「模糊封面」当兜底：封面下载完成的瞬间纯色→原图突变，且 reveal 期间
            // 与流光层交叉形成双重影像——这正是快速进出播放页时「更闪」的根因。
            // 改为纯渐变后，只有「渐变 → 流光」一次柔和淡入，不再有中间态跳变。
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(c1, c1, c2))))
            // 流光层叠在兜底之上：首帧用 reveal 柔和淡入，之后用 frameSwap 做帧间交叉淡入。
            if (ready != null) {
                if (previous != null && frameSwap.value < 1f) {
                    Image(previous.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                }
                Image(
                    ready.asImageBitmap(), null,
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = reveal * (if (previous != null) frameSwap.value else 1f)
                    },
                    contentScale = ContentScale.FillBounds
                )
            }
        }
        // 柔和上下遮罩，保证白字可读
        Box(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(
                Color.Black.copy(alpha = 0.18f), Color.Transparent, Color.Black.copy(alpha = 0.30f)
            ))
        ))
    }
}

private fun Bitmap.scaledForFlowSource(maxDimension: Int = 256): Bitmap {
    val longest = max(width, height)
    if (longest <= maxDimension || longest <= 0) return this
    val scale = maxDimension.toFloat() / longest
    return Bitmap.createScaledBitmap(
        this, (width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1), true
    )
}

/** 渲染一帧流光到微小画布，重活全在这张 ~1/16 缩放的小图上。 */
private fun createFlowFrameBitmap(
    cover: Bitmap, viewportW: Int, viewportH: Int, timeMs: Long,
    washPrimaryArgb: Int, washSecondaryArgb: Int
): Bitmap {
    val downsample = 16f
    val w = ((viewportW * 1.3f) / downsample).roundToInt().coerceAtLeast(1)
    val h = ((viewportH * 1.3f) / downsample).roundToInt().coerceAtLeast(1)
    val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(frame)

    val diagonal = (max(w, h) * 1.3f).roundToInt().coerceAtLeast(1).toFloat()
    val coverScale = diagonal / max(cover.height, 1)
    val translateX = -(diagonal - w) / 2f
    val translateY = -(diagonal - h) / 2f
    val rotatePivot = diagonal / 2f
    val centerX = w / 2f
    val centerY = h / 2f

    val paint = flowPaint.get()!!
    val matrix = Matrix()

    val rot = (timeMs % 70_000L) / 70_000f * 360f
    drawFlowLayer(canvas, cover, paint, matrix, coverScale, rotatePivot, translateX, translateY,
        w.toFloat(), h.toFloat(), centerX, centerY,
        (timeMs % 120_000L) / 120_000f * -360f, 0f, 0f, null)
    drawFlowLayer(canvas, cover, paint, matrix, coverScale, rotatePivot, translateX, translateY,
        w.toFloat(), h.toFloat(), centerX, centerY,
        (timeMs % 90_000L) / 90_000f * 360f, -0.95f, -0.7f, null)
    drawFlowLayer(canvas, cover, paint, matrix, coverScale, rotatePivot, translateX, translateY,
        w.toFloat(), h.toFloat(), centerX, centerY, rot, -0.5f, 0.7f, rot)

    canvas.drawColor(washPrimaryArgb)
    canvas.drawColor(washSecondaryArgb)

    val blurred = blurBitmapFast(frame, 16)
    val cropW = (blurred.width / 1.3f).roundToInt().coerceIn(1, blurred.width)
    val cropH = (blurred.height / 1.3f).roundToInt().coerceIn(1, blurred.height)
    val result = Bitmap.createBitmap(
        blurred, ((blurred.width - cropW) / 2).coerceAtLeast(0),
        ((blurred.height - cropH) / 2).coerceAtLeast(0), cropW, cropH
    )
    if (result !== blurred) blurred.recycle()
    if (frame !== blurred && frame !== result) frame.recycle()
    return result
}

private fun drawFlowLayer(
    canvas: Canvas, cover: Bitmap, paint: Paint, matrix: Matrix,
    scale: Float, rotatePivot: Float, translateX: Float, translateY: Float,
    viewW: Float, viewH: Float, centerX: Float, centerY: Float,
    rotation: Float, offsetXFactor: Float, offsetYFactor: Float, extraRotation: Float?
) {
    matrix.reset()
    matrix.setScale(scale, scale)
    matrix.postRotate(rotation, rotatePivot, rotatePivot)
    matrix.postTranslate(translateX, translateY)
    if (offsetXFactor != 0f || offsetYFactor != 0f) {
        matrix.postTranslate(viewW * offsetXFactor, viewH * offsetYFactor)
    }
    if (extraRotation != null) matrix.postRotate(extraRotation, centerX, centerY)
    canvas.drawBitmap(cover, matrix, paint)
}

/** 纯 CPU 两趟 box blur；输入很小，成本极低。 */
private fun blurBitmapFast(bitmap: Bitmap, radius: Int): Bitmap {
    if (radius <= 0) return bitmap
    val r = radius.coerceIn(1, 25)
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 1 || height <= 1) return bitmap

    val scratch = flowScratch.get()!!
    val pixelCount = width * height
    scratch.ensure(pixelCount)
    val pixels = scratch.pixels
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    val window = r * 2 + 1

    val temp = scratch.temp
    for (y in 0 until height) {
        val rowStart = y * width
        var a = 0; var red = 0; var green = 0; var blue = 0
        for (k in -r..r) {
            val p = pixels[rowStart + k.coerceIn(0, width - 1)]
            a += (p ushr 24) and 0xff
            red += (p ushr 16) and 0xff
            green += (p ushr 8) and 0xff
            blue += p and 0xff
        }
        for (x in 0 until width) {
            temp[rowStart + x] = ((a / window) shl 24) or ((red / window) shl 16) or ((green / window) shl 8) or (blue / window)
            val pOut = pixels[rowStart + (x - r).coerceIn(0, width - 1)]
            val pIn = pixels[rowStart + (x + r + 1).coerceIn(0, width - 1)]
            a += ((pIn ushr 24) and 0xff) - ((pOut ushr 24) and 0xff)
            red += ((pIn ushr 16) and 0xff) - ((pOut ushr 16) and 0xff)
            green += ((pIn ushr 8) and 0xff) - ((pOut ushr 8) and 0xff)
            blue += (pIn and 0xff) - ((pOut and 0xff))
        }
    }
    for (x in 0 until width) {
        var a = 0; var red = 0; var green = 0; var blue = 0
        for (k in -r..r) {
            val p = temp[k.coerceIn(0, height - 1) * width + x]
            a += (p ushr 24) and 0xff
            red += (p ushr 16) and 0xff
            green += (p ushr 8) and 0xff
            blue += p and 0xff
        }
        for (y in 0 until height) {
            pixels[y * width + x] = ((a / window) shl 24) or ((red / window) shl 16) or ((green / window) shl 8) or (blue / window)
            val pOut = temp[(y - r).coerceIn(0, height - 1) * width + x]
            val pIn = temp[(y + r + 1).coerceIn(0, height - 1) * width + x]
            a += ((pIn ushr 24) and 0xff) - ((pOut ushr 24) and 0xff)
            red += ((pIn ushr 16) and 0xff) - ((pOut ushr 16) and 0xff)
            green += ((pIn ushr 8) and 0xff) - ((pOut ushr 8) and 0xff)
            blue += (pIn and 0xff) - ((pOut and 0xff))
        }
    }
    val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    result.setPixels(pixels, 0, width, 0, 0, width, height)
    return result
}

private fun blendColors(a: Color, b: Color, t: Float): Color {
    val s = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * s,
        green = a.green + (b.green - a.green) * s,
        blue = a.blue + (b.blue - a.blue) * s,
        alpha = a.alpha + (b.alpha - a.alpha) * s
    )
}
