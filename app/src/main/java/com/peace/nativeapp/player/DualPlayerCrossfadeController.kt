package com.peace.nativeapp.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

/**
 * 真·双播放器「歌词时间轴对齐」交叉淡化控制器。
 *
 * 【v429 · 用户定义的目标效果】
 *   歌曲 A：…唱完末句人声 ─(尾奏)─> [结束]
 *                          ▲ triggerPos = 末句人声结束 + 1s
 *                          │<──── fadeMs ────>│
 *   歌曲 B： [冗长前奏] [前奏最后 fadeMs 渐入] ──> [第一句歌词开唱！音量=100%]
 *                          ▲ seekTo(entryPos = 首句 - fadeMs)
 *
 * 两边【同时开始、fadeMs 相同】，于是 B 第一句开唱的瞬间 = A 完全淡出的瞬间，
 * 人声绝不重叠、也绝不出现"尾奏静音了还在空等"或"切到前奏开头报错"。
 *
 * 流程：
 *  A) 预缓冲：异步解析 URL + 取下一首歌词锚点 → 算 entryPos/fadeMs →
 *     setMediaItems(items, next, entryPos) 直接定位切入点、prepare、静音暂停待命。
 *  B) 触发：当前曲走到「末句人声结束 +1s」且副播放器 STATE_READY 时，
 *     同时启动主歌 fadeOut + 副歌 fadeIn（墙钟包络；processor 增益 + volume 双通道）。
 *  C) fadeMs 到：无条件扶正副播放器，不再死等 isPlaying。
 */
class DualPlayerCrossfadeController(private val host: Host) {
    interface Host {
        fun primary(): ExoPlayer?
        /** 构建与主播放器同配置的新 ExoPlayer（独立音频处理链）。 */
        fun buildSecondary(): ExoPlayer
        /** 异步确保 nextIndex 起 URL 就绪，返回队列 MediaItem 快照；null=失败。 */
        suspend fun prepareQueue(nextIndex: Int): List<MediaItem>?
        /** 取下一首歌词混音锚点（首句人声开始 / 末句人声结束）；null=无歌词。 */
        suspend fun nextMixPoints(nextIndex: Int): SongMixPoints?
        /** 是否启用「智能跳过冗长前奏」设置开关。 */
        fun skipLongIntro(): Boolean
        fun nextIndex(curr: Int): Int
        fun enabled(): Boolean
        fun durationMs(): Int
        /** 0=等功率 1=线性 2=平滑 */
        fun curve(): Int
        fun currentMixOut(): Long?
        fun currentNextIntroEnd(): Long?
        /** 当前曲末句人声结束时间（ms，已过滤元数据行）；null=无歌词/未知。 */
        fun lastLyricEndMs(): Long?
        fun structureLog(): String
        fun requestStructure(currentIndex: Int)
        /** 扶正副播放器为新主（含 MediaSession 重绑、AI 处理器身份搬迁、释放旧主）。 */
        fun promote(newPrimary: ExoPlayer)
        /** 副播放器放弃预缓冲时清理（含 AI 处理器注销）。 */
        fun releaseSecondary(sec: ExoPlayer)
        fun setCrossfading(active: Boolean)
        fun log(msg: String)
    }

    private enum class Phase { IDLE, PREBUFFERING, CROSSFADING }
    private var phase = Phase.IDLE
    private var phaseSinceMs = 0L

    private var secondary: ExoPlayer? = null
    private var prebufferedNextIndex = C.INDEX_UNSET
    /** 已为哪首开始预缓冲，避免同一首重复 build */
    private var preparedForIndex = C.INDEX_UNSET
    private var fadeJob: Runnable? = null

    /** 下一首的切入点（首句 - fadeMs），副播放器 prepare 时直接定位到这里。 */
    private var plannedEntryMs = 0L
    /** 实际渐入/渐出时长 = 切入点 → 首句歌词 的距离；无歌词时回退 cfgMs。 */
    private var plannedFadeMs = 0L

    val isCrossfading: Boolean get() = phase != Phase.IDLE

    fun start() {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_MS)
    }

    fun release() {
        handler.removeCallbacks(tick)
        cancelFade()
        releaseSecondarySafe()
        phase = Phase.IDLE
        phaseSinceMs = 0L
        preparedForIndex = C.INDEX_UNSET
        prebufferedNextIndex = C.INDEX_UNSET
        plannedEntryMs = 0L
        plannedFadeMs = 0L
        FadeProcessorRegistry.primary()?.clear()
        host.setCrossfading(false)
    }

    /** 用户手动切歌/拖进度：中止整个双播放器流程。 */
    fun abort(reason: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) abortNow(reason)
        else handler.post { abortNow(reason) }
    }

    private val tick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, TICK_MS)
            runCatching { step() }.onFailure { host.log("DUAL tick fail: $it") }
        }
    }

    private fun step() {
        val p = host.primary() ?: return
        if (phase == Phase.CROSSFADING) {
            // 看门狗：淡化态异常滞留强制复位，避免音量卡在中间
            if (phaseSinceMs > 0 && SystemClock.elapsedRealtime() - phaseSinceMs > PHASE_TIMEOUT_MS) {
                host.log("DUAL PHASE_STUCK crossfading -> abort")
                abortNow("watchdog")
            }
            return
        }
        if (phase == Phase.PREBUFFERING) return // 等待副播放器就绪
        if (!host.enabled() || !p.isPlaying) return
        if (p.repeatMode == Player.REPEAT_MODE_ONE) return
        if (p.duration == C.TIME_UNSET || p.duration <= 0) return
        val curr = p.currentMediaItemIndex
        if (curr < 0 || p.mediaItemCount < 2) return

        val pos = p.currentPosition
        val dur = p.duration
        val cfgMs = host.durationMs().toLong().coerceAtLeast(3000L)

        // ── 1) 预缓冲窗口：曲尾前尽早准备副播放器（解析 URL + 取歌词 + 定位切入点）──
        if (preparedForIndex != curr) {
            // 留足 20+ 秒：歌词可能要联网（4.5s 超时）+ URL 解析 + 缓冲 to entryPos。
            val safeLead = maxOf(cfgMs + 18_000L, 22_000L)
            val triggerPre = (dur - safeLead).coerceAtLeast(1000L)
            if (pos >= triggerPre && pos < dur) {
                preparedForIndex = curr
                beginPrebuffer(curr)
            }
            return
        }

        // ── 2) 交叉淡化触发点：当前曲「末句人声结束 + 1s」──
        // 人声唱完即切入，自动避开最后几秒纯器乐/静音尾奏。
        // 与「结束前 fadeMs」取 min：保证淡出恰好在曲尾前完成，不会淡到一半歌就没了。
        // 保护：切点不早于歌曲中点；无歌词回退 dur-fadeMs。
        val fadeForTrigger = if (plannedFadeMs > 0) plannedFadeMs else cfgMs
        val defaultTrigger = (dur - fadeForTrigger).coerceAtLeast(1000L)
        val lyricEnd = host.lastLyricEndMs()
        val triggerFade = if (lyricEnd != null && lyricEnd > 0 && dur > 10_000L) {
            val lyricTrigger = (lyricEnd + 1000L).coerceAtLeast(dur / 2)
            minOf(defaultTrigger, lyricTrigger).coerceAtLeast(1000L)
        } else {
            defaultTrigger
        }
        if (pos < triggerFade - 200L) return

        val sec = secondary
        if (sec == null || prebufferedNextIndex != host.nextIndex(curr)) {
            host.log("DUAL skip fade: secondary not ready (sec=${sec != null})")
            preparedForIndex = C.INDEX_UNSET
            releaseSecondarySafe()
            return
        }
        // 【v432 根除】删除对 sec.isPlaying 的软门控。真机日志证明：静音+刚seek的副播放器
        // isPlaying 长期为 false，导致从 dur-fade 一路 return 到 dur-2500，淡化被推迟到曲尾
        // 最后 2.5s 才触发、包络根本跑不完 → 主歌播完 → 从头硬切。现在按正常触发点直接淡化，
        // 副播放器边缓冲边淡入，不再等这个不可靠的标志。
        host.log("DUAL trigger fade secPlaying=${sec.isPlaying} state=${sec.playbackState} pos=$pos dur=$dur")
        startCrossfade(p, sec)
    }

    /**
     * 预缓冲：解析 URL → 取下一首歌词锚点 → 算 entryPos/fadeMs →
     * 建副播放器并【直接定位到切入点】prepare，静音暂停待命。
     */
    private fun beginPrebuffer(curr: Int) {
        val next = host.nextIndex(curr)
        if (next == curr) { host.log("DUAL prebuffer skip: next==curr"); return }
        host.requestStructure(curr)
        phase = Phase.PREBUFFERING
        phaseSinceMs = SystemClock.elapsedRealtime()
        host.log("DUAL PREBUFFER begin curr=$curr next=$next ${host.structureLog()}")
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            val items = try {
                host.prepareQueue(next)
            } catch (t: Throwable) {
                host.log("DUAL prepareQueue fail: ${t.message}")
                null
            }
            if (!isActive || phase != Phase.PREBUFFERING) return@launch
            if (items.isNullOrEmpty() || next >= items.size) {
                host.log("DUAL prebuffer abort: no items/snapshot")
                resetPrebuffer()
                return@launch
            }
            val nextUri = items[next].localConfiguration?.uri
            if (nextUri == null || nextUri == android.net.Uri.EMPTY || nextUri.toString().isBlank()) {
                host.log("DUAL prebuffer abort: next URL still empty")
                resetPrebuffer()
                return@launch
            }

            val cfgMs = host.durationMs().toLong().coerceAtLeast(3000L)
            val leadInMs = min(cfgMs, LEAD_IN_MS).coerceAtLeast(1500L) // 前奏最后 N 秒渐入
            val mix = try { host.nextMixPoints(next) } catch (t: Throwable) {
                host.log("DUAL nextMixPoints fail: ${t.message}")
                null
            }
            val firstVocal = mix?.firstVocalStartMs
            val skipLongIntro = try { host.skipLongIntro() } catch (_: Throwable) { true }

            // 长前奏保护：仅当前奏 > 阈值 且开关开启时跳过；否则从 0 开始渐入。
            val entryMs = if (
                firstVocal != null && firstVocal > leadInMs &&
                skipLongIntro && firstVocal > INTRO_SKIP_THRESHOLD_MS
            ) {
                firstVocal - leadInMs
            } else 0L

            // 渐入时长 = 切入点 → 第一句人声；这样第一句开唱时增益刚好到 1。
            // 无歌词/前奏不足时回退 cfgMs。
            val fadeMs = if (firstVocal != null && firstVocal > 1500L) {
                (firstVocal - entryMs).coerceIn(1500L, 8000L)
            } else {
                cfgMs.coerceIn(1500L, 8000L)
            }
            plannedEntryMs = entryMs
            plannedFadeMs = fadeMs
            host.log(
                "DUAL mix-point firstVocal=$firstVocal entry=$entryMs fade=$fadeMs " +
                    "skipIntro=$skipLongIntro lead=$leadInMs"
            )

            val sec = try {
                host.buildSecondary().apply {
                    // 【关键】直接定位到切入点，而不是 0 —— 跳过冗长前奏。
                    setMediaItems(items, next, entryMs)
                    repeatMode = Player.REPEAT_MODE_OFF // 副播放器不自动往后走
                    shuffleModeEnabled = false
                    volume = 0f
                    // 【v433 根除】不再静音提前起播。真机日志证实：静音起播约 5 秒后副播放器
                    // 从 BUFFERING(2) 掉回 IDLE(1)，淡化触发时无媒体可播 → 扶正后暂停。
                    // 改为停在切入点 prepare 待命（seek 触发该位置缓冲），触发时再 play 立即出声。
                    playWhenReady = false
                    prepare()
                    if (entryMs > 0L) seekTo(entryMs)
                }
            } catch (t: Throwable) {
                host.log("DUAL buildSecondary fail: ${t.message}")
                null
            }
            if (!isActive) { sec?.let { host.releaseSecondary(it) }; resetPrebuffer(); return@launch }
            if (sec == null) {
                resetPrebuffer()
                return@launch
            }
            // 淡入包络先 Arm 到"静音"（墙钟起点放在很远未来 => gain≈0），
            // 真正触发时再 fadeIn(fadeMs) 校准起点。
            try { FadeProcessorRegistry.secondary()?.fadeIn(60_000, host.curve()) } catch (_: Throwable) {}
            secondary = sec
            prebufferedNextIndex = next
            phase = Phase.IDLE // 回到 IDLE，继续 tick 等触发（preparedForIndex 记住已完成）
            phaseSinceMs = 0L
            host.log("DUAL PREBUFFER READY next=$next entry=$entryMs state=${sec.playbackState} uri=${nextUri}")
        }
    }

    /** 交叉淡化启动：两台播放器同时出声，增益双通道冗余。 */
    private fun startCrossfade(main: ExoPlayer, sec: ExoPlayer) {
        phase = Phase.CROSSFADING
        phaseSinceMs = SystemClock.elapsedRealtime()
        host.setCrossfading(true)
        val duration = (if (plannedFadeMs > 0) plannedFadeMs else host.durationMs().toLong())
            .coerceIn(1500L, 8000L).toInt()
        val curve = host.curve()
        host.log("DUAL CROSSFADE START dur=$duration entry=$plannedEntryMs curve=$curve ${host.structureLog()}")

        val outProc = FadeProcessorRegistry.primary()
        val inProc = FadeProcessorRegistry.secondary()
        if (outProc == null || inProc == null) {
            host.log("DUAL skip fade: fade processors missing (out=${outProc != null} in=${inProc != null})")
            phase = Phase.IDLE
            phaseSinceMs = 0L
            preparedForIndex = C.INDEX_UNSET
            restoreMainVolume(main)
            releaseSecondarySafe()
            host.setCrossfading(false)
            return
        }

        // 精确保证副播放器停在切入点（setMediaItems 已定位；若被 seek 冲掉则归位）。
        // seek 会触发 onFlush，但墙钟包络 + volume 双通道都不依赖帧计数，安全。
        val curPos = try { sec.currentPosition } catch (_: Throwable) { -1L }
        if (curPos < 0 || kotlin.math.abs(curPos - plannedEntryMs) > 400L) {
            runCatching { sec.seekTo(plannedEntryMs) }
        }
        // 从静音起播，解除增益即出声；不提前 play 跑过头。
        runCatching { sec.volume = 0f }

        // 【v433】不再等 isPlaying、不再 abort。IDLE 状态下只调 play() 不够——
        // 必须同时置 playWhenReady=true，否则ExoPlayer停在 IDLE 不出声。
        runCatching { sec.playWhenReady = true }
        runCatching { sec.play() }
        host.log("DUAL force play secPlaying=${sec.isPlaying} state=${sec.playbackState}")
        armAndRun(main, sec, outProc, inProc, duration, curve)
    }

    /** 从这一刻起同时挂包络（墙钟），并启动定时扶正。 */
    private fun armAndRun(
        main: ExoPlayer, sec: ExoPlayer,
        outProc: CrossfadeProcessor, inProc: CrossfadeProcessor,
        duration: Int, curve: Int
    ) {
        // 两条通道：PCM 增益（主）+ volume（保底），都以墙钟包络推进。
        outProc.fadeOut(duration, curve)   // 当前歌：1→0
        inProc.fadeIn(duration, curve)     // 下一首：0→1
        val start = SystemClock.elapsedRealtime()
        main.volume = 1f
        sec.volume = 0f
        host.log("DUAL FADE armed out/in dur=$duration curve=$curve secPlaying=${sec.isPlaying}")

        val ramp = object : Runnable {
            override fun run() {
                if (phase != Phase.CROSSFADING) return
                val t = ((SystemClock.elapsedRealtime() - start).toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                val mv = cosf(t, curve)
                val sv = sinf(t, curve)
                runCatching { main.volume = mv }
                runCatching { sec.volume = sv }
                // 【v433 保活】副播放器刚 play 后可能滞后进入 READY，重叠窗口内持续催播，
                // 一旦缓冲好立即以当前增益出声，避免"主歌淡出、副歌无声"的空档。
                if (t < 0.9f && !sec.isPlaying) {
                    runCatching { sec.playWhenReady = true }
                    runCatching { sec.play() }
                }
                if (t >= 1f) {
                    host.log("DUAL FADE ramp done outGain=${outProc.currentGain()} inGain=${inProc.currentGain()}")
                    finishCrossfade(main, sec)
                    return
                }
                handler.postDelayed(this, 15L)
            }
        }
        fadeJob = ramp
        handler.postDelayed(ramp, 15L)
    }

    private fun finishCrossfade(main: ExoPlayer, sec: ExoPlayer) {
        cancelFade()
        host.log("DUAL CROSSFADE DONE -> promote secPlaying=${sec.isPlaying}")
        // 扶正后副播放器满增益直通：清掉淡入包络、音量恢复 1。
        try { FadeProcessorRegistry.secondary()?.clear() } catch (_: Throwable) {}
        runCatching { sec.volume = 1f }
        try {
            host.promote(sec) // 内部会释放旧主 main 并转移处理器注册
            secondary = null
        } catch (t: Throwable) {
            host.log("DUAL promote fail: ${t.message}")
        }
        // 【v433 关键】扶正后必须显式续播。真机视频证实：副播放器重叠期 isPlaying=false，
        // promote 换成新的 ForwardingPlayer 后仍停在暂停态（播放三角、进度 0）。
        // 这里强制 playWhenReady+play，并延迟补一次覆盖"会话重绑瞬间被 pause"的机型。
        runCatching { sec.playWhenReady = true }
        runCatching { sec.play() }
        handler.postDelayed({
            if (!sec.isPlaying) {
                host.log("DUAL re-play after promote state=${sec.playbackState}")
                runCatching { sec.playWhenReady = true }
                runCatching { sec.play() }
            }
        }, 300L)
        phase = Phase.IDLE
        phaseSinceMs = 0L
        preparedForIndex = C.INDEX_UNSET
        prebufferedNextIndex = C.INDEX_UNSET
        plannedEntryMs = 0L
        plannedFadeMs = 0L
        host.setCrossfading(false)
    }

    private fun restoreMainVolume(main: ExoPlayer) {
        runCatching { main.volume = 1f }
        try { FadeProcessorRegistry.primary()?.clear() } catch (_: Throwable) {}
        try { FadeProcessorRegistry.secondary()?.clear() } catch (_: Throwable) {}
    }

    private fun cosf(t: Float, curve: Int): Float = when (curve) {
        1 -> 1f - t
        2 -> 1f - t * t * (3f - 2f * t)
        else -> kotlin.math.cos(t * kotlin.math.PI.toFloat() / 2f)
    }

    private fun sinf(t: Float, curve: Int): Float = when (curve) {
        1 -> t
        2 -> t * t * (3f - 2f * t)
        else -> kotlin.math.sin(t * kotlin.math.PI.toFloat() / 2f)
    }

    private fun cancelFade() {
        fadeJob?.let { handler.removeCallbacks(it) }
        fadeJob = null
    }

    private fun releaseSecondarySafe() {
        secondary?.let { host.releaseSecondary(it) }
        secondary = null
        prebufferedNextIndex = C.INDEX_UNSET
        plannedEntryMs = 0L
        plannedFadeMs = 0L
    }

    /** 预缓冲失败：回到 IDLE 并允许下一 tick 重试（否则 preparedForIndex 卡死 → 永不淡化）。 */
    private fun resetPrebuffer() {
        phase = Phase.IDLE
        phaseSinceMs = 0L
        preparedForIndex = C.INDEX_UNSET
        prebufferedNextIndex = C.INDEX_UNSET
        plannedEntryMs = 0L
        plannedFadeMs = 0L
    }

    private fun abortNow(reason: String) {
        cancelFade()
        if (secondary != null) {
            host.log("DUAL ABORT $reason: release secondary")
            releaseSecondarySafe()
        }
        // 中止淡化：主副处理器都恢复直通，音量回满，绝不留下"卡在中间音量"的残留
        try { FadeProcessorRegistry.secondary()?.clear() } catch (_: Throwable) {}
        try { FadeProcessorRegistry.primary()?.clear() } catch (_: Throwable) {}
        runCatching { host.primary()?.volume = 1f }
        phase = Phase.IDLE
        phaseSinceMs = 0L
        preparedForIndex = C.INDEX_UNSET
        host.setCrossfading(false)
    }

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val TICK_MS = 100L
        private const val PHASE_TIMEOUT_MS = 15_000L
        /** 前奏最后多少毫秒用于渐入（用户方案 leadInMs=4000）。 */
        private const val LEAD_IN_MS = 4000L
        /** 前奏超过该阈值才执行跳过（用户建议 8 秒保护）。 */
        private const val INTRO_SKIP_THRESHOLD_MS = 8000L
    }
}
