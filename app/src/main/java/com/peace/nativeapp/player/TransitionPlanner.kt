package com.peace.nativeapp.player

import kotlin.math.roundToLong

/**
 * 过渡规划器 —— 移植自 AliveSmusic v95 TransitionPlanner 的核心（文档 §5）。
 * 纯 Kotlin 静态函数，无 Android 依赖，便于离线验证。
 *
 * 关键不变量（文档硬约束）：
 *  - 自适应窗口下限 5s、上限 9s：太短（v94 的 1 小节 / 2.2s）会让切点音量下陷、顿一下；
 *    窗口至少 5s 才能让 head 解码与对齐在门控开始前完成。
 *  - 触发点(v449)：用末句人声+尾韵推算 contentEnd，交叉窗口覆盖【有声音的尾奏段】；无歌词退回曲尾前 overlapMs。
 *  - 下一首切入点 = 首句人声 − overlapMs（跳过冗长前奏），使首句开唱时 head 混音刚好到满增益。
 */
object TransitionPlanner {

    const val MIN_ADAPTIVE_MS = 5_000L
    const val MAX_ADAPTIVE_MS = 9_000L

    /** 尾韵余量：末句人声结束后再放一点，避免切断自然尾音。 */
    private const val OUTRO_TAIL_MS = 1_000L
    /** 仅当前奏超过该阈值才跳过，保留短前奏作为精华（文档 §四 长前奏保护）。 */
    private const val INTRO_SKIP_THRESHOLD_MS = 8_000L

    data class Plan(
        val enabled: Boolean,
        val overlapMs: Long,      // head 混入时长（= 淡出时长，等功率）
        val triggerMs: Long,      // 当前曲从该位置开始混入下一首
        val entryMs: Long,        // 下一首切入点（首句 − overlapMs），head 解码起点
        val landMs: Long,         // 交接 seek 落点（= entryMs + overlapMs = 首句）
        val reason: String,
    )

    /**
     * @param durationMs    当前曲时长
     * @param configuredMs  用户设置的过渡时长（秒*1000），固定档时使用
     * @param adaptive      true=自适应窗口（跟随歌词/时长）；false=固定 configuredMs
     * @param lastVocalEndMs 当前曲末句人声结束时间；null=未知
     * @param nextFirstVocalMs 下一首首句人声开始时间；null=未知
     * @param skipLongIntro 是否跳过冗长前奏
     */
    fun plan(
        durationMs: Long,
        configuredMs: Long,
        adaptive: Boolean,
        lastVocalEndMs: Long?,
        nextFirstVocalMs: Long?,
        skipLongIntro: Boolean = true,
        autoCueOutMs: Long? = null,
        autoCrossStartMs: Long? = null,
    ): Plan {
        if (durationMs < 8_000L) {
            return Plan(false, 0, 0, 0, 0, "too-short")
        }

        // ── 1) 内容结束点 contentEnd（v449）：末句人声 + 尾韵，才是【尾奏真正结束】的地方，
        //    不是文件时长 dur（很多歌 dur 后面是大段静音，用 dur 会导致「没声了才开始混」）。
        //    无歌词（纯音乐）时回退到 dur。
        val hasLyric = lastVocalEndMs != null && lastVocalEndMs > 0 && lastVocalEndMs < durationMs
        // 【v449】优先用 autocue 智能 cueOut（音乐真正结束点，跳过尾部静音）；回退歌词末句/dur。
        val contentEndMs = autoCueOutMs?.takeIf { it > 0 && it <= durationMs }
            ?: if (hasLyric) {
                (lastVocalEndMs!! + OUTRO_TAIL_MS).coerceIn(lastVocalEndMs, durationMs)
            } else {
                durationMs
            }

        // ── 2) 过渡时长：自适应跟随尾奏长度（末句→contentEnd 或 曲尾），落在 5..9s ──
        val outroLen = if (hasLyric) {
            (contentEndMs - lastVocalEndMs!!).coerceAtLeast(0L)
        } else {
            // 纯音乐：用曲尾前一段作为尾奏近似
            durationMs / 12L
        }
        // 【v449】overlap 优先 = autocue 尾奏长度(cueOut-crossStart)，让交叉正好覆盖尾奏；
        // clamp 到 5..9s 保证 head PCM 长度可控、切点不塌。
        val autoOutroLen = if (autoCueOutMs != null && autoCrossStartMs != null && autoCueOutMs > autoCrossStartMs)
            autoCueOutMs - autoCrossStartMs else 0L
        val effectiveOutroLen = if (autoOutroLen > 0) autoOutroLen else outroLen
        val overlapMs = if (adaptive) {
            when {
                effectiveOutroLen in 3_600L..12_000L -> effectiveOutroLen.coerceIn(MIN_ADAPTIVE_MS, MAX_ADAPTIVE_MS)
                effectiveOutroLen > 0 -> effectiveOutroLen.coerceIn(MIN_ADAPTIVE_MS, MAX_ADAPTIVE_MS)
                durationMs < 60_000L -> MIN_ADAPTIVE_MS
                else -> 7_000L
            }.coerceIn(MIN_ADAPTIVE_MS, MAX_ADAPTIVE_MS)
        } else {
            configuredMs.coerceIn(3_000L, 12_000L)
        }

        // ── 2) 下一首切入点与交接落点（v444：不跳前奏，按文档 §5.3 nextStartMs=contentStart）──
        //    旧版 intro-skip 把 land 设成「第一句人声」(如 25605ms)，尾奏只渐入前奏最后 7 秒，
        //    扶正后直接跳到第一句 —— 前奏主体全被跳过，听起来「播一下开头就跳到第一句」，不连贯。
        //    正解：从歌曲内容开头(entry=0)渐入前奏，扶正后 land=overlap 继续播前奏，整首连续不跳。
        val entryMs: Long = 0L
        val landMs: Long = overlapMs

        // ── 3) 触发点（v449）：交叉窗口覆盖【有声音的尾奏段】——
        //    终点 = contentEnd（末句人声+尾韵，尾奏真正结束处），起点 = contentEnd - overlap。
        //    这样尾奏还在响时就混下一首，不会「尾奏静音了才开始混」。
        //    无歌词（纯音乐）时 contentEnd=dur，退化为曲尾前 overlap。
        // 【v449】优先用 autocue crossStart（尾奏渐入点 = 下一首该开始混的位置）；
        // 回退 contentEnd - overlap（交叉窗口覆盖尾奏）。两者都 clamp 到合法范围。
        val triggerMs = (contentEndMs - overlapMs).coerceAtLeast(0L)
            .coerceAtMost((contentEndMs - 1_000L).coerceAtLeast(0L))

        val reason = when {
            autoCueOutMs != null && autoCrossStartMs != null -> "autocue-smart"
            lastVocalEndMs != null -> "lyric-aligned(no-intro-skip)"
            adaptive -> "adaptive-window"
            else -> "fixed-window"
        }
        return Plan(true, overlapMs, triggerMs, entryMs, landMs, reason)
    }

    /** 数值自检：等功率曲线在若干采样点无响度空洞（离线验证用）。 */
    fun equalPowerEnergy(p: Double): Double {
        val a = Math.cos(p * Math.PI / 2.0)
        val b = Math.sin(p * Math.PI / 2.0)
        return a * a + b * b
    }
}
