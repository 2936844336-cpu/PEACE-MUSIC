package com.peace.nativeapp.player

import java.util.concurrent.CopyOnWriteArrayList

/**
 * HeadMixProcessor 实例注册表。与 FadeProcessorRegistry / VocalSepManager 同模式：
 * buildAudioSink 每次构建处理器时注册，主播放器取第一个（最早注册）。
 *
 * head mix 只在主播放器的音频链里生效——重叠期的声音由主处理器产生，
 * 不依赖副播放器或 ExoPlayer.volume（后者在本项目机型上不可靠）。
 */
object HeadMixRegistry {
    private val processors = CopyOnWriteArrayList<HeadMixProcessor>()

    fun attach(p: HeadMixProcessor) { processors.add(p) }
    fun detach(p: HeadMixProcessor) { processors.remove(p) }
    fun primary(): HeadMixProcessor? = processors.firstOrNull()
    fun last(): HeadMixProcessor? = processors.lastOrNull()

    /** 释放最近注册的处理器（副播放器销毁时调用）。 */
    fun releaseLast() {
        if (processors.size > 1) runCatching { processors.removeAt(processors.size - 1) }
    }

    /** 扶正后移除最旧的（旧主），新的主处理器自然成为第一个。 */
    fun promoteSecondaryToPrimary() {
        if (processors.size > 1) runCatching { processors.removeAt(0) }
    }

    fun clearAll() { processors.clear() }
    fun count(): Int = processors.size
}
