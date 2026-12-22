package com.peace.nativeapp.player

import java.util.concurrent.CopyOnWriteArrayList

/**
 * 交叉淡化处理器实例注册表（主副播放器各持一个独立实例）。
 *
 * 与 VocalSepManager 同样的模式：RenderersFactory 每次 buildAudioSink 都会新建一个
 * CrossfadeProcessor（主播放器一次、副播放器一次），按注册顺序区分：
 *  - 第一个 = 主播放器处理器；最后一个 = 刚构建的副播放器处理器。
 * 扶正（promote）后移除最旧的一个（旧主即将释放），副的位置自然成为新主。
 *
 * 这样 DualPlayerCrossfadeController 就能对这些【真实挂在音频链上的处理器】施加
 * fadeIn/fadeOut，而不是无效的 ExoPlayer.volume。
 */
object FadeProcessorRegistry {
    private val processors = CopyOnWriteArrayList<CrossfadeProcessor>()

    /** 由 buildAudioSink 调用，注册新建的处理器。 */
    fun attach(p: CrossfadeProcessor) {
        processors.add(p)
    }

    fun detach(p: CrossfadeProcessor) {
        processors.remove(p)
    }

    /** 主播放器处理器（最早注册、仍存活的那个）。 */
    fun primary(): CrossfadeProcessor? = processors.firstOrNull()

    /** 副播放器处理器（最近注册的那个）。 */
    fun secondary(): CrossfadeProcessor? = processors.lastOrNull()

    /** 副播放器释放后注销其处理器（副总是最后注册）。 */
    fun releaseSecondary() {
        if (processors.size > 1) {
            runCatching { processors.removeAt(processors.size - 1) }
        }
    }

    /** 扶正后注销旧主处理器（最旧注册项），副处理器成为新主。 */
    fun promoteSecondaryToPrimary() {
        if (processors.size > 1) {
            runCatching { processors.removeAt(0) }
        }
    }

    fun clearAll() {
        processors.clear()
    }

    fun count(): Int = processors.size
}
