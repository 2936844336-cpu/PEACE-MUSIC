package com.peace.nativeapp.ui

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.Capsule
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song
import com.peace.nativeapp.liquid.ios27GlassEdge
import com.peace.nativeapp.liquid.isFlamingoInDarkMode

private val MiniOnDrawBackdrop: DrawScope.(drawBackdrop: DrawScope.() -> Unit) -> Unit = { it() }
private val MiniNoHighlight: () -> Highlight? = { null }

/**
 * 迷你播放器：Sonify 同款液态玻璃胶囊（vibrancy + blur(4dp) + lens(16,32) + 立体描边高光 + 阴影）。
 * 上滑手势展开 → 交给外层播放页做共享元素形变；封面 window 坐标回传外层做形变锚点。
 */
@Composable
fun MiniPlayer(
    song: Song,
    playing: Boolean,
    backdrop: Backdrop,
    modifier: Modifier = Modifier,
    coverScale: Float = 1f,
    contentAlpha: Float = 1f,
    onCoverBounds: (Rect) -> Unit = {},
    onOpenPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit
) {
    val isLight = !isFlamingoInDarkMode()
    val textColor = if (isLight) Color(0xFF1A1A1A) else Color.White
    val subColor = if (isLight) Color(0xFF6A6A70) else Color(0xFFB0B0B8)
    val surfaceColor = if (isLight) Color.White.copy(0.5f) else Color(0xFF1C1C1E).copy(0.5f)

    val surfaceDraw: DrawScope.() -> Unit = remember(surfaceColor) { { drawRect(surfaceColor) } }
    val glassShadow: () -> Shadow? = remember { { Shadow.Default } }
    val glassEffects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            vibrancy()
            blur(4f.dp.toPx())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                lens(16f.dp.toPx(), 32f.dp.toPx())
            }
        }
    }

    // 封面的 window 坐标（共享元素形变锚点）
    val coverRect = remember { mutableStateOf<Rect?>(null) }

    Box(
        modifier
            .fillMaxWidth()
            .height(56.dp)
            .graphicsLayer { alpha = contentAlpha }
            // Initial pass 只观察不消费：上滑累计超过阈值触发展开，内部按钮点击不受影响
            .pointerInput(onOpenPlayer) {
                awaitEachGesture {
                    var up = 0f
                    var down = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.all { !it.pressed }) break
                        if (!down) { down = true; up = 0f }
                        event.changes.firstOrNull()?.let { up += -it.positionChange().y }
                    }
                    if (up > 36f) onOpenPlayer()
                }
            }
            .drawBackdrop(
                backdrop = backdrop,
                shape = { Capsule() },
                effects = glassEffects,
                highlight = MiniNoHighlight,
                shadow = glassShadow,
                onDrawBackdrop = MiniOnDrawBackdrop,
                onDrawSurface = surfaceDraw
            )
            .then(Modifier.ios27GlassEdge(shape = { Capsule() }, drawSurfaceShading = true))
            .clip(Capsule())
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 8.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AsyncImage(
                model = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null,
                contentDescription = null,
                modifier = Modifier
                    .size(42.dp)
                    .graphicsLayer {
                        val s = coverScale
                        scaleX = s; scaleY = s
                    }
                    .clip(RoundedCornerShape(9.dp))
                    .onGloballyPositioned { c ->
                        val p = c.positionInWindow()
                        val r = Rect(p.x, p.y, p.x + c.size.width, p.y + c.size.height)
                        coverRect.value = r
                        onCoverBounds(r)
                    },
                contentScale = ContentScale.Crop,
                placeholder = painterResource(R.mipmap.ic_launcher),
                error = painterResource(R.mipmap.ic_launcher)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(song.name, color = textColor, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artistText, color = subColor, fontSize = 11.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Image(
                painterResource(if (playing) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play),
                "播放", Modifier.size(40.dp), colorFilter = ColorFilter.tint(textColor)
            )
            Image(
                painterResource(R.drawable.ic_apple_mp_next), "下一首",
                Modifier.size(26.dp), colorFilter = ColorFilter.tint(textColor)
            )
        }
    }
}
