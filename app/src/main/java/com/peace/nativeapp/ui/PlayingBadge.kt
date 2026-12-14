package com.peace.nativeapp.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 播放中动画图标（对齐网页 .eq-over）：右下角半透明黑底 + 三根白色竖条交替跳动。
 * 只在 song 正在播放时显示。
 */
@Composable
fun PlayingBadge(visible: Boolean, modifier: Modifier = Modifier) {
    if (!visible) return
    val infinite = rememberInfiniteTransition(label = "eq")
    val hs = (0..2).map { i ->
        infinite.animateFloat(
            initialValue = 0.35f, targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
                initialStartOffset = StartOffset(i * 250)
            ), label = "bar$i"
        )
    }
    Box(
        modifier
            .size(width = 20.dp, height = 18.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(Color.Black.copy(0.55f)),
        Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)) {
            hs.forEach { h ->
                Box(Modifier.width(3.dp).height((10f * h.value).dp)
                    .clip(RoundedCornerShape(1.dp)).background(Color.White))
            }
        }
    }
}
