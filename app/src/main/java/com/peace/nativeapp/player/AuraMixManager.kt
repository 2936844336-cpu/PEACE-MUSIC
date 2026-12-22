package com.peace.nativeapp.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 智能混音总控 —— 严格按 AliveSmusic v95 §5/§6/§7（head PCM 主重叠 + 双播放器 helper 交接）。
 *
 * 【为什么回到 head PCM，而不是两台播放器音量对推】
 *  两台全曲播放器 cos/sin 对推（v437-v439）= 明显「渐隐渐出」，两首完整歌曲此消彼长，
 *  不像一首歌；且交叉进度靠 helper 缓冲位置驱动，seek/BUFFERING 时就卡、进度对不上。
 *  v95 的正解：重叠期的声音由【主播放器内的 HeadMixProcessor 逐样本混入下一首前奏 PCM】
 *  产生（A_tail·cos + B_head·sin，真重叠、等功率），helper 只是一台【静音连续播放】的
 *  下一首播放器，静音待命保证随时能扶正。切点处 head 已把下一首混到满增益，扶正 helper
 *  恢复音量即从下一首的 land（首句）无缝续播 —— 听感是一首歌自然过渡，不暂停、不切断。
 *
 * 【v440 关键修正（相对旧 head 版）】
 *  1) arm 时机：PCM 提前解码好，但【只在主播放器走到 trigger 才 armHead】，交叉窗口
 *     精确覆盖最后 overlap；旧版 decode 完立即 arm 导致提前混入、尾奏错乱。
 *  2) 时间轴：trigger = 曲尾 - overlap（TransitionPlanner 已修），交叉终点正好落在歌尾，
 *     尾奏不被砍，进度与尾奏严格对齐（用户反复反馈的「差几秒」）。
 *  3) helper 静音连续播放（playWhenReady=true、volume=0），过渡期不 pause、不 release；
 *     只在 trigger 点静音 seek 回 entry 对齐（用户听不到），保证扶正时正好到 land。
 *
 * 流程（tick 100ms）：IDLE → PREPARING(解码+建helper) → WAITING(等trigger) →
 *                    MIXING(head 逐帧混入) → HANDOFF(扶正) → reset。
 */
class AuraMixManager(private val host: Host) {

    interface Host {
        fun primary(): ExoPlayer?
        fun enabled(): Boolean
        fun durationMs(): Long
        fun configuredOverlapMs(): Long
        fun adaptive(): Boolean
        fun skipLongIntro(): Boolean
        fun lastVocalEndMs(): Long?
        suspend fun nextMixPoints(index: Int): SongMixPoints?
        suspend fun prepareQueue(nextIndex: Int): List<MediaItem>?
        fun nextIndex(curr: Int): Int
        /** 解码下一首 [startMs, startMs+durationMs] 的 head PCM（IO 线程）。 */
        suspend fun decodeHead(uri: String, startMs: Long, durationMs: Long): HeadPcmDecoder.Result?
        /** autocue 智能尾奏分析：解码当前歌尾段，返回 cueOut/crossStart（失败返回 null）。 */
        suspend fun analyzeOutro(): OutroAnalyzer.Cue?
        /** 装载 head PCM 并开始逐样本混入（在主播放器音频链内）。 */
        fun armHead(pcm: FloatArray, fadeMs: Long)
        /** head 交叉段是否走完（可开始扶正）。 */
        fun headFadeCompleted(): Boolean
        /** 清掉残留 head（fallback / abort 时必须，否则新歌被 gainA=0 静音）。 */
        fun clearHead()
        /** 构建静音连续播放的 helper（从 startMs 起 playWhenReady=true, volume=0）。 */
        fun prepareHelper(items: List<MediaItem>, index: Int, startMs: Long)
        fun helperReady(): Boolean
        /** trigger 点把静音 helper 拉回 entry 对齐（用户听不到）。 */
        fun realignHelper(startMs: Long)
        /** arm 时刻把 helper seek 到 entry 并静音【持续播放】（此后不再 seek，直到扶正）。 */
        fun startHelperContinuous(positionMs: Long)
        /** 文档 §6.4/§7：启动互补交接 ramp —— 主处理器输出 gate 1→0 + helper volume 0→1（同一首 B 同一位置）。 */
        fun startHandoffRamp(durationMs: Long)
        /** 扶正 helper 为稳定代理新主（swap，不 seek 主播放器）。 */
        fun promoteHelper()
        /** 释放未交接的 helper（abort 时）。 */
        fun releaseHelper()
        /** 兜底：把主播放器 seek 到 nextIndex 的 landMs 续播。 */
        fun landOnNext(items: List<MediaItem>, nextIndex: Int, landMs: Long)
        fun isUserSeeking(): Boolean
        fun log(msg: String)
    }

    private enum class Phase { IDLE, PREPARING, WAITING, MIXING, HANDOFF }
    private var phase = Phase.IDLE
    private var phaseSinceMs = 0L

    private var currIndex = C.INDEX_UNSET
    private var plan: TransitionPlanner.Plan? = null
    private var queueItems: List<MediaItem>? = null
    private var nextIndex = C.INDEX_UNSET
    /** 提前解码好的 head PCM，等 trigger 点再 arm（避免提前混入）。 */
    private var headPcm: FloatArray? = null
    private var handoffStarted = false
    private var handoffAligned = false
    private var rampStarted = false
    private var promoted = false
    /** helper 是否已在 armAt 处 seek 回 entry（等 READY 后再 arm head，保证同步起步）。 */
    private var helperRealigned = false
    private var helperRealignAtMs = 0L
    private var jobScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val isActive: Boolean get() = phase != Phase.IDLE

    fun start() {
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_MS)
    }

    fun release() {
        handler.removeCallbacks(tick)
        if (!promoted) host.releaseHelper()
        host.clearHead()
        reset()
    }

    /** 用户手动切歌/拖进度：中止混音流程。 */
    fun abort(reason: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) abortNow(reason)
        else handler.post { abortNow(reason) }
    }

    private val tick = object : Runnable {
        override fun run() {
            handler.postDelayed(this, TICK_MS)
            runCatching { step() }.onFailure { host.log("AM tick fail: $it") }
        }
    }

    private fun step() {
        val p = host.primary() ?: return
        if (phase == Phase.IDLE) {
            if (!host.enabled() || !p.isPlaying || host.isUserSeeking()) return
            if (p.repeatMode == Player.REPEAT_MODE_ONE) return
            val dur = p.duration
            if (dur == C.TIME_UNSET || dur < 8_000L) return
            val idx = p.currentMediaItemIndex
            if (idx < 0) return
            val pos = p.currentPosition
            // 提前 lead 进规划窗口：解码 head + 建 helper（留足网络/缓冲时间）。
            if (currIndex != idx) {
                val lead = host.configuredOverlapMs() + PRE_DECODE_LEAD_MS
                if (pos >= (dur - lead).coerceAtLeast(0L)) {
                    currIndex = idx
                    beginPlan(idx, dur)
                }
            }
            return
        }

        if (phase == Phase.PREPARING) {
            if (SystemClock.elapsedRealtime() - phaseSinceMs > PREPARE_TIMEOUT_MS) {
                host.log("AM prepare timeout -> abort")
                abortNow("prepare-timeout")
            }
            return
        }

        val pl = plan ?: return
        val now = SystemClock.elapsedRealtime()
        val pos = p.currentPosition

        if (phase == Phase.WAITING) {
            // 【v442】arm 提前 bridge：让 head fade 在「曲尾 - bridge」完成（此时 head 正好走到 land），
            // 主播放器还有 bridge 余量未 ENDED，不会抢先切歌。
            val armAt = pl.triggerMs - BRIDGE_MS
            if (pos >= armAt) {
                val pcm = headPcm
                if (pcm != null && pcm.isNotEmpty()) {
                    if (!helperRealigned) {
                        // ① 先把 helper seek 回 entry 静音播放，让它缓冲到 READY。
                        //    交接点之后不再 seek（用户要的「第二首一直播、不定位」）。
                        host.startHelperContinuous(pl.entryMs)
                        helperRealigned = true
                        helperRealignAtMs = now
                        phaseSinceMs = now
                        host.log("AM helper seek entry, wait READY for sync (sync-start)")
                        return
                    }
                    // ② helper READY 后【才】arm head：两者从同一时刻、同一位置(entry)起步，
                    //    避免 head 先跑、helper 缓冲晚 137ms 造成相位干涉（不和谐/卡一下）。
                    //    至少等 80ms 防止读到 seek 前的旧 READY 状态。
                    if (host.helperReady() && now - helperRealignAtMs >= 80L) {
                        host.armHead(pcm, pl.overlapMs)
                        phase = Phase.MIXING
                        phaseSinceMs = now
                        host.log("AM HEAD ARM (synced) at=$pos overlap=${pl.overlapMs} entry=${pl.entryMs}")
                        return
                    }
                    // helper 迟迟 READY 不了且主播放器已接近曲尾：走 seek 兜底，绝不静音卡死。
                    if (pos >= pl.triggerMs + pl.overlapMs - 500L) {
                        handoffStarted = true
                        host.log("AM helper not ready near song end -> seek fallback")
                        doHandoff(pl)
                        reset()
                        return
                    }
                }
            }
            if (now - phaseSinceMs > WAIT_TIMEOUT_MS) {
                host.log("AM wait watchdog -> abort")
                abortNow("wait-timeout")
            }
            return
        }

        if (phase == Phase.MIXING) {
            // 【v442】扶正时机 = head fade 完成（head 已走到 land、混到满增益），
            // helper 静音播放同样走到 land —— 两者在 land 对齐，扶正后进度=land、声音连续。
            // 因 arm 提前了 bridge，fade 完成发生在「曲尾 - bridge」，主播放器尚未 ENDED，
            // 不会抢先切歌；head 后面还有 bridge 余量兜底，helper 未 READY 也能继续等。
            if (host.headFadeCompleted() && !handoffStarted) {
                handoffStarted = true
                phase = Phase.HANDOFF
                phaseSinceMs = now
                host.log("AM head fade done -> handoff pos=$pos helperReady=${host.helperReady()} land=${pl.landMs}")
                return
            }
            if (now - phaseSinceMs > pl.overlapMs + MIX_TIMEOUT_MS) {
                host.log("AM mix watchdog -> fallback")
                handoffStarted = true
                doHandoff(pl)
                reset()
            }
            return
        }

        if (phase == Phase.HANDOFF && !promoted) {
            if (!rampStarted) {
                // 【v447】helper 已从 arm 起静音连续播放到 land 附近，交接点不再 seek。
                // 启动互补 ramp：主输出 gate 1→0 + helper 0→1，
                //    两者都从 land 播同一首 B，相加恒为 1 → 无硬切、渐入渐出平滑。
                if (host.helperReady()) {
                    rampStarted = true
                    phaseSinceMs = now
                    host.startHandoffRamp(HANDOFF_RAMP_MS)
                    host.log("AM handoff RAMP start ${HANDOFF_RAMP_MS}ms (gate 1→0 / helper 0→1, no-seek)")
                } else if (now - phaseSinceMs > HELPER_FALLBACK_MS) {
                    promoted = true
                    host.log("AM handoff helper not ready -> seek fallback")
                    doHandoff(pl)
                    reset()
                }
                return
            }
            // ③ ramp 完成（墙钟兜底）：helper 已满音量、gate 已淡出，扶正无缝。
            if (now - phaseSinceMs >= HANDOFF_RAMP_MS + RAMP_MARGIN_MS) {
                promoted = true
                host.log("AM handoff ramp done -> promote helper at land")
                // 【v450】不在这里同步 clearHead：promoteHelper 是异步 post，此刻 primary 仍是旧主，
                // 同步 clear 会把旧主 gate 从 0 复位成 1、mix 清空变直通 → A 尾奏满音量与 helper(B) 叠加
                // = 破音 + 卡顿窗口。promoteSecondary 内已做 registry 搬迁，旧主随 release 销毁，无需 clear。
                host.promoteHelper()
                reset()
                return
            }
            // 看门狗：ramp 异常滞留强制兜底，绝不卡死。
            if (now - phaseSinceMs > HANDOFF_RAMP_MS + HELPER_FALLBACK_MS) {
                promoted = true
                host.log("AM handoff ramp watchdog -> promote anyway")
                // 【v450】同上，watchdog 扶正也不同步 clearHead（避免旧主 gate 复位破音）。
                host.promoteHelper()
                reset()
            }
        }
    }

    /** 规划：队列快照 + 时间轴 + 提前解码 head + 建静音 helper。 */
    private fun beginPlan(curr: Int, dur: Long) {
        val next = host.nextIndex(curr)
        if (next == curr) { host.log("AM skip: next==curr"); currIndex = C.INDEX_UNSET; return }
        nextIndex = next
        phase = Phase.PREPARING
        phaseSinceMs = SystemClock.elapsedRealtime()
        host.log("AM PLAN begin curr=$curr next=$next dur=$dur")

        jobScope.launch {
            val items = runCatching { host.prepareQueue(next) }.getOrNull()
            if (!isActive || phase != Phase.PREPARING) return@launch
            if (items.isNullOrEmpty() || next >= items.size) {
                host.log("AM abort: no items/url"); abortNow("no-items"); return@launch
            }
            val uriStr = items[next].localConfiguration?.uri?.toString()
            if (uriStr.isNullOrBlank()) {
                host.log("AM abort: next url empty"); abortNow("no-url"); return@launch
            }

            val mix = runCatching { host.nextMixPoints(next) }.getOrNull()
            // 【v449 autocue】智能识别尾奏结束点/渐入点（纯音乐/有歌词通用），失败回退歌词末句。
            val autoCue = runCatching { host.analyzeOutro() }.getOrNull()
            if (autoCue != null) {
                host.log("AM autocue cueOut=${autoCue.cueOutMs} crossStart=${autoCue.crossStartMs} integ=${"%.1f".format(autoCue.integratedDb)}")
            }
            val pl = TransitionPlanner.plan(
                durationMs = dur,
                configuredMs = host.configuredOverlapMs(),
                adaptive = host.adaptive(),
                lastVocalEndMs = host.lastVocalEndMs(),
                nextFirstVocalMs = mix?.firstVocalStartMs,
                skipLongIntro = host.skipLongIntro(),
                autoCueOutMs = autoCue?.cueOutMs,
                autoCrossStartMs = autoCue?.crossStartMs,
            )
            if (!pl.enabled) { host.log("AM abort: plan disabled (${pl.reason})"); abortNow("plan-off"); return@launch }
            plan = pl
            queueItems = items
            host.log("AM plan overlap=${pl.overlapMs} trigger=${pl.triggerMs} entry=${pl.entryMs} land=${pl.landMs} reason=${pl.reason}")

            // 解码 head（entry 起 overlap + 桥接余量），先存好，等 trigger 再 arm。
            val decodeMs = pl.overlapMs + BRIDGE_MS
            val decoded = runCatching { host.decodeHead(uriStr, pl.entryMs, decodeMs) }.getOrNull()
            if (!isActive || phase != Phase.PREPARING) return@launch
            if (decoded == null || decoded.frames <= 0) {
                host.log("AM abort: head decode failed"); abortNow("decode-fail"); return@launch
            }
            headPcm = decoded.pcm
            host.log("AM head decoded frames=${decoded.frames} rate=${decoded.sampleRate} ch=${decoded.channels} (armed at trigger)")

            // 静音连续播放的 helper：从 entry 起 playWhenReady=true、volume=0，
            // 缓冲真实推进，随时可扶正；过渡期不 pause / 不 release（用户要求不切断）。
            host.prepareHelper(items, next, pl.entryMs)
            phase = Phase.WAITING
            phaseSinceMs = SystemClock.elapsedRealtime()
        }
    }

    /** 兜底：helper/head 不可用时回退 seek 落地（旧 v85 路径）。必须清 head。 */
    private fun doHandoff(pl: TransitionPlanner.Plan) {
        val items = queueItems
        if (items != null) {
            host.log("AM fallback landOnNext -> index=$nextIndex pos=${pl.landMs}")
            host.landOnNext(items, nextIndex, pl.landMs)
            // seek 落地后必须清 head mix，否则 HeadMixProcessor 停在 gainA=0，新歌全程静音。
            handler.postDelayed({ host.clearHead() }, 200L)
        } else {
            host.log("AM handoff no queue -> abort")
        }
    }

    private fun abortNow(reason: String) {
        if (phase == Phase.IDLE) return
        host.log("AM ABORT $reason")
        if (!promoted) host.releaseHelper()
        host.clearHead()
        reset()
    }

    private fun reset() {
        phase = Phase.IDLE
        phaseSinceMs = 0L
        currIndex = C.INDEX_UNSET
        nextIndex = C.INDEX_UNSET
        plan = null
        queueItems = null
        headPcm = null
        handoffStarted = false
        handoffAligned = false
        rampStarted = false
        promoted = false
        helperRealigned = false
        helperRealignAtMs = 0L
    }

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        private const val TICK_MS = 100L
        /** 提前多久解码 head + 建 helper（含歌词联网 + 解码 + 缓冲）。 */
        private const val PRE_DECODE_LEAD_MS = 30_000L
        private const val PREPARE_TIMEOUT_MS = 20_000L
        private const val WAIT_TIMEOUT_MS = 40_000L
        /** head 桥接段：给 helper 缓冲/扶正争取时间。 */
        private const val BRIDGE_MS = 2_500L
        /** mix 态看门狗（overlap 之外的兜底）。 */
        private const val MIX_TIMEOUT_MS = 6_000L
        /** head fade 完成后等 helper READY 的最长时间；超时回退 seek。 */
        private const val HELPER_FALLBACK_MS = 2_200L
        /** 文档 §7 gateStart 提前量参考（v442 改由 bridge 保证提前，不再直接用）。 */
        private const val HANDOFF_LEAD_MS = 760L
        /** 文档 §7 HANDOFF_RAMP_MS：互补交接 ramp 时长（gate 1→0 / helper 0→1）。 */
        private const val HANDOFF_RAMP_MS = 900L
        private const val RAMP_MARGIN_MS = 60L
    }
}
