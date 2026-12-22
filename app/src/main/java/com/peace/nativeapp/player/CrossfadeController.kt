package com.peace.nativeapp.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlin.math.min

/**
 * 平滑切歌控制器（单播放器音量淡入淡出 + Legato 式内容驱动时机）。
 *
 * 稳定骨架：单一播放器「淡出 → 切下一首 → 淡入」，不引入第二播放器（历史证明
 * 双播放器在本项目的惰性 URL / 缓存 / AI 处理器并发下会失败）。
 *
 * Legato 实时算法：淡出起点由【尾奏开始点 mixOutMs】驱动（能量包络检测），
 * 淡入时长由【下一首前奏结束点 introEndMs】约束，淡出曲线可跟随尾奏能量包络。
 * 分析结果缺失/失败时自动回退到固定窗口逻辑，绝不因分析阻塞切歌。
 */
class CrossfadeController(private val host: Host) {
    interface Host {
        fun primary(): ExoPlayer?
        /** 切下一首（走 App 队列，确保 URL 解析） */
        fun next()
        fun enabled(): Boolean
        fun durationMs(): Int
        /** 淡化曲线：0=等功率 1=线性 2=平滑 */
        fun curve(): Int
        fun log(msg: String)
        /** 请求分析当前曲尾奏 + 下一首前奏（异步；实现方回调 [submitStructure]） */
        fun requestStructure(currentIndex: Int)
        /** 当前曲/下一首的 URI，供分析器解码；返回空串表示不可用 */
        fun uriAt(index: Int): String
    }

    private enum class Phase { IDLE, FADING_OUT, FADING_IN }

    /** 一次分析结果：尾奏开始点 + 淡出包络 + 下一首前奏结束点。 */
    data class Structure(
        val forIndex: Int,
        val mixOutMs: Long?,
        val fadeOutEnvelope: FloatArray?,
        val nextIntroEndMs: Long?,
    )

    private val handler = Handler(Looper.getMainLooper())
    private var phase = Phase.IDLE
    private var heartbeat = 0
    /** 已触发淡化的曲目索引，避免一首歌内重复触发 */
    private var firedForIndex = C.INDEX_UNSET
    /** 自己发起的切歌进行中，忽略期间收到的 seek/transition 中止信号 */
    private var selfTransition = false
    private var fadeRunnable: FadeRunnable? = null
    private var waitRunnable: Runnable? = null
    /** 进入淡化态的时刻，用于看门狗：phase 异常滞留时强制复位 */
    private var phaseSinceMs = 0L

    /** 内容分析结果（按曲索引） */
    private var structure: Structure? = null
    private var requestedIndex = C.INDEX_UNSET

    val isCrossfading: Boolean get() = phase != Phase.IDLE

    fun start() {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_MS)
    }

    fun release() {
        handler.removeCallbacks(tick)
        cancelFade()
        runCatching { host.primary()?.volume = 1f }
        phase = Phase.IDLE
        phaseSinceMs = 0L
        structure = null
        requestedIndex = C.INDEX_UNSET
    }

    /** 分析器回填结构（可能来自后台线程，统一切主线程写）。 */
    fun submitStructure(s: Structure) {
        if (Looper.myLooper() == Looper.getMainLooper()) applyStructure(s)
        else handler.post { applyStructure(s) }
    }

    private fun applyStructure(s: Structure) {
        structure = s
        host.log("STRUCT idx=${s.forIndex} mixOut=${s.mixOutMs} introEnd=${s.nextIntroEndMs} env=${s.fadeOutEnvelope?.size ?: 0}")
    }

    /** 用户切歌/拖进度时中止（自己发起的切歌除外）。 */
    fun abort(reason: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) abortNow(reason)
        else handler.post { abortNow(reason) }
    }

    fun reapplyGain() {
        // 单播放器音量由淡出过程直接写入，无需额外处理
    }

    /** 一键测试：无视开关/尾奏窗口，立即对当前曲做 1.2s 淡出 + 1.2s 淡入切歌。 */
    fun testNow() {
        handler.post {
            val p = host.primary()
            host.log("TEST begin playing=${p?.isPlaying} idx=${p?.currentMediaItemIndex}")
            if (p == null || !p.isPlaying) { host.log("TEST abort not_playing"); return@post }
            if (p.duration != C.TIME_UNSET && p.duration < 6000L) {
                host.log("TEST abort too_short dur=${p.duration}")
                return@post
            }
            startFade(p, 1200L, 1200L, force = true)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, TICK_MS)
            runCatching { step() }.onFailure { host.log("tick fail: $it") }
        }
    }

    private fun step() {
        val p = host.primary() ?: return
        if (++heartbeat % 40 == 0) {
            host.log("HB phase=$phase en=${host.enabled()} play=${p.isPlaying} " +
                "idx=${p.currentMediaItemIndex}/${p.mediaItemCount} rem=${remainingWall(p)}ms dur=${p.duration} " +
                "mixOut=${structure?.mixOutMs}")
        }
        if (phase != Phase.IDLE) {
            // 看门狗：淡化态异常滞留超过上限（如切歌 URL 解析失败、runnable 被系统回收）→ 强制复位
            if (phaseSinceMs > 0L && SystemClock.elapsedRealtime() - phaseSinceMs > PHASE_TIMEOUT_MS) {
                host.log("PHASE_STUCK timeout phase=$phase -> force reset")
                finishSelf()
            }
            return
        }
        if (!host.enabled() || !p.isPlaying) return
        if (p.repeatMode == Player.REPEAT_MODE_ONE) return
        if (p.duration == C.TIME_UNSET || p.duration <= 0) return
        val idx = p.currentMediaItemIndex
        if (idx == firedForIndex) return
        if (p.mediaItemCount < 2) return

        // 触发分析（每首一次）：尾奏能量包络 + 下一首前奏包络。
        if (idx != requestedIndex) {
            requestedIndex = idx
            structure = null
            host.requestStructure(idx)
        }

        val pos = p.currentPosition
        val dur = p.duration
        val s = structure?.takeIf { it.forIndex == idx }
        val cfgMs = host.durationMs().toLong().coerceAtLeast(1000L)

        // ── 淡出时机：内容驱动（尾奏开始点）优先，回退固定窗口 ──
        val mixOut = s?.mixOutMs
        val triggerMs: Long
        val fadeOutMs: Long
        if (mixOut != null && mixOut > 0 && mixOut < dur - 1000L) {
            // 在尾奏开始点稍前一点触发，让淡出覆盖整段尾奏衰减弧；时长有界。
            val lead = min(cfgMs, 6000L)
            triggerMs = (mixOut - lead / 2).coerceAtLeast(0L)
            fadeOutMs = min(dur - triggerMs, cfgMs).coerceIn(600L, cfgMs)
            host.log("FADE_ARM_CONTENT idx=$idx mixOut=$mixOut trigger=$triggerMs fade=$fadeOutMs")
        } else {
            val window = cfgMs.coerceAtMost(dur / 3).coerceAtLeast(1000L)
            triggerMs = dur - window
            fadeOutMs = min(window, 1200L).coerceAtLeast(600L)
        }
        val rem = remainingWall(p)
        // 到达触发点（留 250ms 抖动余量）才淡出；未到则继续等。
        if (pos < triggerMs - 250L) return
        if (rem <= 0L) return

        // ── 淡入时长：内容驱动（下一首前奏结束点）约束，回退对称 ──
        val introEnd = s?.nextIntroEndMs
        val fadeInMs = if (introEnd != null && introEnd > 0) {
            min(introEnd, 1800L).coerceIn(500L, 1800L)
        } else fadeOutMs.coerceIn(500L, 1800L)

        firedForIndex = idx
        val envelope = s?.fadeOutEnvelope
        host.log("FADE_ARM idx=$idx pos=$pos trigger=$triggerMs out=$fadeOutMs in=$fadeInMs content=${mixOut != null}")
        startFade(p, fadeOutMs, fadeInMs, force = false, envelope = envelope)
    }

    private fun remainingWall(p: Player): Long {
        val d = p.duration
        if (d == C.TIME_UNSET || d <= 0) return -1L
        val speed = p.playbackParameters.speed.takeIf { it > 0f } ?: 1f
        return ((d - p.currentPosition) / speed).toLong()
    }

    /** 淡出当前曲 → 切歌 → 淡入新曲。 */
    private fun startFade(p: ExoPlayer, outMs: Long, inMs: Long, force: Boolean,
                          envelope: FloatArray? = null) {
        cancelFade()
        phase = Phase.FADING_OUT
        phaseSinceMs = SystemClock.elapsedRealtime()
        val startIdx = p.currentMediaItemIndex
        host.log("FADE_OUT start out=${outMs}ms idx=$startIdx force=$force env=${envelope?.size ?: 0}")
        val r = FadeRunnable(p, outMs, 1f, 0f, envelope) {
            if (phase != Phase.FADING_OUT) return@FadeRunnable
            host.log("FADE_OUT done idx=$startIdx -> next()")
            selfTransition = true
            host.next()
            // 等待播放器真正切到下一首（URL 解析可能异步），最多等 4 秒
            waitNext(startIdx, inMs)
        }
        fadeRunnable = r
        handler.post(r)
    }

    /** 轮询等待 currentMediaItemIndex 改变后再淡入，避免对旧曲淡入。 */
    private fun waitNext(startIdx: Int, inMs: Long) {
        var waited = 0
        val w = object : Runnable {
            override fun run() {
                val np = host.primary()
                if (np == null) { finishSelf(); return }
                if (np.currentMediaItemIndex != startIdx) {
                    beginFadeIn(np, inMs)
                } else if (waited < 4000) {
                    waited += 100
                    handler.postDelayed(this, 100L)
                } else {
                    host.log("WAIT_NEXT timeout, restore volume")
                    finishSelf()
                }
            }
        }
        waitRunnable = w
        handler.post(w)
    }

    private fun beginFadeIn(p: ExoPlayer, inMs: Long) {
        phase = Phase.FADING_IN
        phaseSinceMs = SystemClock.elapsedRealtime()
        runCatching { p.volume = 0f }
        host.log("FADE_IN start in=${inMs}ms idx=${p.currentMediaItemIndex}")
        val r = FadeRunnable(p, inMs, 0f, 1f, null) {
            if (phase != Phase.FADING_IN) return@FadeRunnable
            runCatching { p.volume = 1f }
            finishSelf()
            host.log("FADE_IN done -> IDLE")
        }
        fadeRunnable = r
        handler.post(r)
    }

    private fun finishSelf() {
        cancelFade()
        phase = Phase.IDLE
        phaseSinceMs = 0L
        firedForIndex = C.INDEX_UNSET
        requestedIndex = C.INDEX_UNSET
        structure = null
        selfTransition = false
        runCatching { host.primary()?.volume = 1f }
    }

    /** 分步把音量从 from 渐变到 to；淡出时可选跟随尾奏能量包络。 */
    private inner class FadeRunnable(
        private val p: ExoPlayer,
        private val totalMs: Long,
        private val from: Float,
        private val to: Float,
        private val envelope: FloatArray?,
        private val onDone: () -> Unit,
    ) : Runnable {
        private var elapsed = 0L
        private var last = SystemClock.elapsedRealtime()
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            elapsed += now - last
            last = now
            val t = (elapsed.toFloat() / totalMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            val s = when (host.curve()) {
                1 -> t
                2 -> t * t * (3f - 2f * t)
                else -> kotlin.math.sin(t * Math.PI.toFloat() / 2f)
            }
            var gain = from + (to - from) * s
            // 淡出跟随尾奏包络：与等功率曲线取较小值，保证单调、不超出模板、且贴住真实衰减弧。
            if (to < from && envelope != null && envelope.size >= 4) {
                val idx = (t * (envelope.size - 1)).toInt().coerceIn(0, envelope.size - 1)
                val envGain = envelope[idx]
                gain = min(gain, envGain)
            }
            runCatching { p.volume = gain }
            if (t >= 1f) onDone() else handler.postDelayed(this, FADE_STEP_MS)
        }
    }

    private fun cancelFade() {
        fadeRunnable?.let { handler.removeCallbacks(it) }
        waitRunnable?.let { handler.removeCallbacks(it) }
        fadeRunnable = null
        waitRunnable = null
    }

    private fun abortNow(reason: String) {
        if (selfTransition && (reason == "seek" || reason.startsWith("transition"))) {
            host.log("ABORT ignored (self) $reason")
            return
        }
        cancelFade()
        runCatching { host.primary()?.volume = 1f }
        phase = Phase.IDLE
        phaseSinceMs = 0L
        firedForIndex = C.INDEX_UNSET
        requestedIndex = C.INDEX_UNSET
        structure = null
        selfTransition = false
        host.log("ABORT $reason")
    }

    companion object {
        private const val TICK_MS = 150L
        private const val FADE_STEP_MS = 40L
        /** 淡化态异常滞留超时上限（含等待下一首解析）：超时强制复位，防止静音卡死 */
        private const val PHASE_TIMEOUT_MS = 9_000L
    }
}
