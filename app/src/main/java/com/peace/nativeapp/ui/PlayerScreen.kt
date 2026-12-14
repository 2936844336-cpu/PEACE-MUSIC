package com.peace.nativeapp.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.peace.nativeapp.R
import com.peace.nativeapp.data.ApiClient
import com.peace.nativeapp.data.Song

/** 播放页：全屏渐变背景 + 大封面 + 歌曲信息 + 播放控制，下滑关闭 */
@Composable
fun PlayerScreen(
    song: Song,
    playing: Boolean,
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrev: () -> Unit
) {
    var offsetY by remember { mutableFloatStateOf(0f) }
    val coverModel = if (song.cover.isNotEmpty()) ApiClient.imageUrl(song.cover) else null

    Box(
        Modifier
            .fillMaxSize()
            .offset(y = androidx.compose.ui.unit.Dp(offsetY))
            .background(Color(0xFF121212))
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onVerticalDrag = { _, dy -> if (dy > 0) offsetY = (offsetY + dy * 0.5f).coerceAtMost(400f) },
                    onDragEnd = { if (offsetY > 150f) onClose(); offsetY = 0f }
                )
            }
    ) {
        // 模糊渐变背景
        AsyncImage(
            model = coverModel, contentDescription = null,
            modifier = Modifier.fillMaxWidth().height(420.dp).alpha(0.35f),
            contentScale = ContentScale.Crop,
            placeholder = painterResource(R.mipmap.ic_launcher),
            error = painterResource(R.mipmap.ic_launcher)
        )
        Box(
            Modifier.fillMaxWidth().height(420.dp).background(
                Brush.verticalGradient(listOf(Color.Transparent, Color(0xFF121212)))
            )
        )
        Column(
            Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(18.dp))
                        .background(Color(0x33FFFFFF)).clickable { onClose() },
                    Alignment.Center
                ) {
                    Text("∨", color = Color.White, fontSize = 20.sp)
                }
            }
            Spacer(Modifier.height(60.dp))
            AsyncImage(
                model = coverModel, contentDescription = "封面",
                modifier = Modifier.size(300.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF2A2A30)),
                contentScale = ContentScale.Crop,
                placeholder = painterResource(R.mipmap.ic_launcher),
                error = painterResource(R.mipmap.ic_launcher)
            )
            Spacer(Modifier.height(40.dp))
            Text(song.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(song.artistText, color = Color(0xFFB0B0B8), fontSize = 15.sp)
            Spacer(Modifier.height(32.dp))
            // 进度条
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x44FFFFFF)))
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0:00", color = Color(0xFF9A9AA0), fontSize = 11.sp)
                val sec = song.duration / 1000
                Text("%d:%02d".format(sec / 60, sec % 60), color = Color(0xFF9A9AA0), fontSize = 11.sp)
            }
            Spacer(Modifier.height(36.dp))
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(painterResource(R.drawable.ic_apple_mp_next), "上一首",
                    Modifier.size(36.dp).clickable { onPrev() }, colorFilter = ColorFilter.tint(Color.White))
                Image(
                    painterResource(if (playing) R.drawable.ic_apple_mp_pause else R.drawable.ic_apple_mp_play),
                    "播放", Modifier.size(72.dp).clickable { onTogglePlay() },
                    colorFilter = ColorFilter.tint(Color.White)
                )
                Image(painterResource(R.drawable.ic_apple_mp_next), "下一首",
                    Modifier.size(36.dp).clickable { onNext() }, colorFilter = ColorFilter.tint(Color.White))
            }
        }
    }
}

