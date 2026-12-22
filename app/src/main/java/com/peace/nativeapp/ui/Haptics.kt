package com.peace.nativeapp.ui

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.peace.nativeapp.data.AppSettings

/**
 * SP（Sonify）同款振动反馈 —— 系统预定义效果（EFFECT_TICK / CLICK / HEAVY_CLICK）。
 *
 * 可靠性处理（针对"有时失效"）：
 * 1. 缓存 applicationContext，App 一启动即可用，不依赖某次重组；
 * 2. Vibrator 实例**不缓存**——系统服务会重建，缓存实例失效正是偶发失灵的主因，每次现取；
 * 3. 每个效果同时叠加一次 Compose HapticFeedback（系统标准反馈，走系统设置，几乎不会失效）作兜底。
 */
object Haptics {
    private var appContext: Context? = null

    // 共享节流：同一次点击里，局部 Haptics.click/tick 与全局 tap 兜底会同时触发，
    // 用 90ms 窗口合并成一次，既去重复又不吞掉人手正常连续点击。
    private const val THROTTLE_MS = 90L
    private var lastFireAt = 0L

    /** App 启动时调用一次 */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 无参版本（用全局 context） */
    fun tick() { appContext?.let { tick(it) } }
    fun click() { appContext?.let { click(it) } }
    fun heavy() { appContext?.let { heavy(it) } }

    /** 全局点击兜底振动（挂根容器，覆盖无局部反馈的界面）；与局部调用共享节流去重 */
    fun globalTap() { appContext?.let { globalTap(it) } }
    fun globalTap(context: Context) {
        if (!AppSettings.haptics) return
        vibrate(context, VibrationEffect.EFFECT_CLICK, 30L)
    }

    fun tick(context: Context) {
        if (!AppSettings.haptics) return
        vibrate(context, VibrationEffect.EFFECT_TICK, 10L)
    }

    fun click(context: Context) {
        if (!AppSettings.haptics) return
        vibrate(context, VibrationEffect.EFFECT_CLICK, 30L)
    }

    fun heavy(context: Context) {
        if (!AppSettings.haptics) return
        vibrate(context, VibrationEffect.EFFECT_HEAVY_CLICK, 45L)
    }

    private fun vibrate(context: Context, effect: Int, fallbackMs: Long) {
        // 节流去重：局部反馈 + 全局兜底在 90ms 内只真正振一次
        val now = SystemClock.elapsedRealtime()
        if (now - lastFireAt < THROTTLE_MS) return
        lastFireAt = now
        runCatching {
            val v = vibrator(context) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                v.vibrate(VibrationEffect.createPredefined(effect))
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(fallbackMs, 100))
            } else {
                @Suppress("DEPRECATION") v.vibrate(fallbackMs)
            }
        }
    }

    /** 每次现取，不缓存实例（避免系统服务重建后实例失效） */
    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
}

/** 在 Composable 里取"点击振动"lambda：Compose 标准反馈 + 系统 Vibrator 双保险 */
@Composable
fun rememberHaptic(): () -> Unit {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    return remember(context) {
        {
            if (com.peace.nativeapp.data.AppSettings.haptics) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                Haptics.click(context)
            }
        }
    }
}

/** 在 Composable 里取"轻触振动"lambda */
@Composable
fun rememberTick(): () -> Unit {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    return remember(context) {
        {
            if (com.peace.nativeapp.data.AppSettings.haptics) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                Haptics.tick(context)
            }
        }
    }
}

/** Compose 点击振动修饰 */
fun Modifier.hapticClick(enabled: Boolean = true): Modifier = composed {
    val onClickHaptic = rememberHaptic()
    if (!enabled) return@composed this
    this.clickable { onClickHaptic() }
}

/**
 * 全局点击振动兜底 —— 挂在整个界面根容器上。
 * 任何一次 tap（按下并抬起、无大幅位移）都会震一下，覆盖那些没有手动加振动的界面/按钮，
 * 彻底消除"有的界面振、有的不振"的割裂感。
 * - 与已有局部 Haptics 调用共享 90ms 节流，同一次点击只真正振一次，不会双重振动。
 * - detectTapGestures 只在真正的点击回调，滑动列表 / 拖动滑块不会误触发。
 */
fun Modifier.globalClickHaptics(): Modifier = composed {
    val context = LocalContext.current
    pointerInput(Unit) {
        detectTapGestures(
            onTap = { Haptics.globalTap(context) }
        )
    }
}
