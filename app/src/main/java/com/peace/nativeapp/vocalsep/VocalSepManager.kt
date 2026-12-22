package com.peace.nativeapp.vocalsep

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 人声分离全局管理器（对齐 SP VocalSeparationController 的注册表模型）。
 *
 * 交叉淡化期间主/副两台播放器【同时出声】，而 TFLite Interpreter 非线程安全，
 * 因此每台播放器各自持有一份 VocalSeparationProcessor + 独立 MssEngine。
 * engineProvider() 每次调用都新建一份引擎，绝不共享。
 *
 * 全局开关/模式/占比广播给所有已注册处理器，保证主副同步。
 */
object VocalSepManager {
    /** 模型是否随包携带（UI 据此置灰开关）。 */
    val availableState = mutableStateOf(false)
    val available: Boolean get() = availableState.value

    /** 用户开关状态（可观察，UI 实时联动）。 */
    val enabledState = mutableStateOf(false)
    val enabled: Boolean get() = enabledState.value

    /** 原声含量 0..1：0=纯分轨，1=原声（等同关闭）。 */
    val ratioState = mutableStateOf(0f)
    val ratio: Float get() = ratioState.value

    /** 当前模式。 */
    val modeState = mutableStateOf(VocalSeparationMode.ACCOMPANIMENT)
    val mode: VocalSeparationMode get() = modeState.value

    private var appContext: Context? = null

    /** 所有已注册的处理器（主 + 副）。 */
    private val processors = CopyOnWriteArrayList<VocalSeparationProcessor>()

    /** Application/Service 启动时调用：探测模型是否可用。 */
    fun init(context: Context) {
        appContext = context.applicationContext
        val ctx = appContext ?: return
        CoroutineScope(Dispatchers.Main).launch {
            val present = withContext(Dispatchers.IO) {
                runCatching { VocalSepModels.isModelPresent(ctx) }.getOrDefault(false)
            }
            availableState.value = present
            VocalSepDiag.log("INIT", "model" to present)
            if (!present) {
                enabledState.value = false
                broadcastEnabled()
            }
        }
    }

    /**
     * 由 RenderersFactory 创建 sink 时注册处理器（主副各调用一次）。
     * 新处理器立即套用当前全局状态，避免注册后要点一次才生效。
     */
    fun attach(p: VocalSeparationProcessor) {
        p.setMode(mode)
        p.setRatio(ratio)
        p.setEnabled(enabled && p.isUsable())
        processors.add(p)
        VocalSepDiag.log("ATTACH", "count" to processors.size, "on" to enabled)
    }

    fun detach(p: VocalSeparationProcessor) {
        processors.remove(p)
    }

    /** 副播放器释放后移除最后注册的 processor（副播放器总是最后 attach），并释放其引擎。 */
    fun releaseLastSecondary() {
        if (processors.size > 1) {
            runCatching {
                val last = processors.removeAt(processors.size - 1)
                last.resetEngineState()
            }
        }
    }

    /**
     * 交叉淡化扶正：旧主播放器即将释放，移除其处理器注册，避免广播到已释放的 sink。
     * 副播放器成为新主，它的处理器注册保留（不清引擎状态，保持分离效果）。
     * 由于我们按身份无法区分，简单做法：移除第一个（最旧的）注册项。
     */
    fun promoteSecondaryToPrimary() {
        if (processors.size > 1) {
            runCatching { processors.removeAt(0) }
        }
        broadcastEnabled()
    }

    /** 每次调用返回【独立】引擎：主副播放器各持一份，绝不共享 Interpreter。 */
    fun engineProvider(): () -> MssEngine? = {
        val ctx = appContext
        if (ctx == null) null else runCatching {
            val model = VocalSepModels.loadModel(ctx, forceCpu = false)
            model?.let { MssEngine(it) }
        }.onFailure {
            VocalSepDiag.log("ENGINE", "result" to "load_failed", "msg" to runCatching { it.message }.getOrNull())
        }.getOrNull()
    }

    /** CPU 兜底 provider（硬件后端失败时由 processor 使用）。 */
    fun cpuFallbackProvider(): () -> MssEngine? = {
        val ctx = appContext
        if (ctx == null) null else runCatching {
            val model = VocalSepModels.loadModel(ctx, forceCpu = true)
            model?.let { MssEngine(it) }
        }.getOrNull()
    }

    fun onHardwareFallback(backend: VocalSepBackend, reason: String) {
        val ctx = appContext ?: return
        runCatching { VocalSepModels.markBackendFailed(ctx, backend, reason) }
        VocalSepDiag.log("FALLBACK", "backend" to backend.name, "reason" to reason)
    }

    private fun broadcastEnabled() {
        processors.forEach { p ->
            p.setEnabled(enabled && p.isUsable())
        }
    }

    fun setEnabled(v: Boolean) {
        enabledState.value = v
        broadcastEnabled()
    }

    fun setRatio(v: Float) {
        val c = v.coerceIn(0f, 1f)
        ratioState.value = c
        processors.forEach { it.setRatio(c) }
    }

    fun setMode(m: VocalSeparationMode) {
        modeState.value = m
        processors.forEach { it.setMode(m) }
    }

    /** 换曲/seek 时重置所有处理器的引擎状态（不动开关）。 */
    fun resetEngine() {
        processors.forEach { it.resetEngineState() }
    }

    fun release() {
        processors.forEach { runCatching { it.setEnabled(false) } }
        processors.clear()
        enabledState.value = false
        modeState.value = VocalSeparationMode.ACCOMPANIMENT
    }
}
